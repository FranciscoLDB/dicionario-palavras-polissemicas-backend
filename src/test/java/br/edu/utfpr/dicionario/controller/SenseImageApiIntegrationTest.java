package br.edu.utfpr.dicionario.controller;

import br.edu.utfpr.dicionario.DynamoDbIntegrationTest;
import br.edu.utfpr.dicionario.model.Role;
import br.edu.utfpr.dicionario.model.User;
import br.edu.utfpr.dicionario.model.UserStatus;
import br.edu.utfpr.dicionario.repository.ContributionRepository;
import br.edu.utfpr.dicionario.repository.TablesInitializer;
import br.edu.utfpr.dicionario.repository.UserRepository;
import br.edu.utfpr.dicionario.service.MasterSeedService;
import br.edu.utfpr.dicionario.service.UploadStorage;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * RF-ADM-02 de specs/contribuicoes.md: imagem do sentido enviada pela equipe (MinIO no lugar
 * do S3), usada no cadastro, na edição e na aprovação, e apagada quando sai do sentido.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class SenseImageApiIntegrationTest extends DynamoDbIntegrationTest {

    private static final String PASSWORD = "SenhaForte123";
    private static final String VIDEO = "https://youtu.be/abc123DEF45";
    private static final byte[] PNG = "imagem-png-de-teste".getBytes();
    private static final byte[] WEBP = "outra-imagem-webp".getBytes();

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private TablesInitializer tablesInitializer;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private MasterSeedService masterSeedService;
    @Autowired
    private ContributionRepository contributionRepository;
    @Autowired
    private UploadStorage storage;
    @Autowired
    private PasswordEncoder passwordEncoder;
    @Autowired
    private DynamoDbClient dynamoDbClient;
    @Value("${app.dynamodb.words-table}")
    private String wordsTable;

    private final HttpClient http = HttpClient.newHttpClient();
    private final Random random = new Random();
    private final List<String> criadas = new CopyOnWriteArrayList<>();
    private String passwordHash;
    private User admin;
    private String adminToken;
    /** Excluir palavra ou sentido é só do MASTER (o mesmo dos outros testes; o banco é compartilhado). */
    private String masterToken;

    @BeforeAll
    void preparar() throws Exception {
        tablesInitializer.createIfMissing();
        passwordHash = passwordEncoder.encode(PASSWORD);
        admin = novoUsuario(Role.ADMIN);
        adminToken = token(admin);
        masterSeedService.createIfMissing("Master", "master@teste.local", PASSWORD);
        masterToken = token(userRepository.findByEmail("master@teste.local").orElseThrow());
    }

    @AfterAll
    void limpar() {
        criadas.forEach(wordId -> dynamoDbClient.deleteItem(r -> r.tableName(wordsTable)
                .key(Map.of("wordId", AttributeValue.fromS(wordId)))));
    }

    // ---------- Apoio ----------

    private User novoUsuario(Role role) {
        User user = new User();
        user.setUserId(UUID.randomUUID().toString());
        user.setEmail("imagem-" + user.getUserId() + "@teste.local");
        user.setName("Pessoa " + role);
        user.setPasswordHash(passwordHash);
        user.setRole(role);
        user.setEmailVerified(true);
        user.setStatus(UserStatus.ACTIVE);
        assertTrue(userRepository.create(user));
        return user;
    }

    private String token(User user) throws Exception {
        String body = mockMvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\": \"" + user.getEmail() + "\", \"password\": \"" + PASSWORD + "\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.accessToken");
    }

    private ResultActions como(String token, MockHttpServletRequestBuilder request, String json) throws Exception {
        if (json != null) {
            request.contentType(MediaType.APPLICATION_JSON).content(json);
        }
        return mockMvc.perform(request.header(HttpHeaders.AUTHORIZATION, "Bearer " + token));
    }

    private String termoNovo() {
        StringBuilder sb = new StringBuilder("Imagem");
        for (int i = 0; i < 10; i++) {
            sb.append((char) ('a' + random.nextInt(26)));
        }
        criadas.add(sb.toString().toLowerCase());
        return sb.toString();
    }

    private String prepararEnvio(String token, String tipo, long tamanho) throws Exception {
        return como(token, post("/api/admin/uploads/image"),
                "{\"contentType\": \"" + tipo + "\", \"sizeBytes\": " + tamanho + "}")
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
    }

    private int enviarArquivo(String url, String tipo, byte[] conteudo) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                .header("Content-Type", tipo)
                .PUT(HttpRequest.BodyPublishers.ofByteArray(conteudo))
                .build();
        return http.send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
    }

    /** Envia uma imagem e devolve a chave a usar como imageKey. */
    private String imagemEnviada(String token, String tipo, byte[] conteudo) throws Exception {
        String resposta = prepararEnvio(token, tipo, conteudo.length);
        assertEquals(200, enviarArquivo(JsonPath.read(resposta, "$.uploadUrl"), tipo, conteudo));
        return JsonPath.read(resposta, "$.key");
    }

    private HttpResponse<byte[]> baixar(String url) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create(url)).build(), HttpResponse.BodyHandlers.ofByteArray());
    }

    private String corpoSentido(long version, String imageKey) {
        return """
                {"version": %d, "title": "Sentido com imagem", "explanation": "Explicação simples do sentido.",
                 "youtubeVideo": "%s", "imageKey": %s}
                """.formatted(version, VIDEO, imageKey == null ? "null" : "\"" + imageKey + "\"");
    }

    private String detalheAdmin(String wordId) throws Exception {
        return como(adminToken, get("/api/admin/words/" + wordId), null)
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
    }

    private long versao(String wordId) throws Exception {
        return ((Number) JsonPath.read(detalheAdmin(wordId), "$.version")).longValue();
    }

    private String imageKeyGravada(String wordId, String senseId) {
        AttributeValue value = contributionRepository.findWord(wordId).orElseThrow()
                .get("senses").m().get(senseId).m().get("imageKey");
        return value == null ? null : value.s();
    }

    /** Cria a palavra pelo cadastro direto e devolve o id do sentido. */
    private String criarPalavra(String term, String imageKey) throws Exception {
        String json = """
                {"term": "%s", "title": "Sentido com imagem", "explanation": "Explicação simples do sentido.",
                 "youtubeVideo": "%s", "imageKey": %s}
                """.formatted(term, VIDEO, imageKey == null ? "null" : "\"" + imageKey + "\"");
        String body = como(adminToken, post("/api/admin/words"), json)
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.senses[0].senseId");
    }

    // ---------- Endereço de envio ----------

    @Test
    void enderecoDeEnvioSoParaAdminEComTipoETamanhoValidos() throws Exception {
        String corpo = "{\"contentType\": \"image/png\", \"sizeBytes\": 1000}";
        mockMvc.perform(post("/api/admin/uploads/image").contentType(MediaType.APPLICATION_JSON).content(corpo))
                .andExpect(status().isUnauthorized());
        como(token(novoUsuario(Role.USER)), post("/api/admin/uploads/image"), corpo)
                .andExpect(status().isForbidden());

        for (String invalido : new String[]{
                "{\"contentType\": \"image/gif\", \"sizeBytes\": 1000}",
                "{\"contentType\": \"video/mp4\", \"sizeBytes\": 1000}",
                "{\"contentType\": \"image/png\", \"sizeBytes\": 2097153}",
                "{\"contentType\": \"image/png\", \"sizeBytes\": 0}",
                "{\"contentType\": \"image/png\"}"}) {
            como(adminToken, post("/api/admin/uploads/image"), invalido).andExpect(status().isBadRequest());
        }
        for (String tipo : new String[]{"image/webp", "image/png", "image/jpeg"}) {
            String resposta = prepararEnvio(adminToken, tipo, 1000);
            String key = JsonPath.read(resposta, "$.key");
            assertTrue(key.startsWith("incoming/" + admin.getUserId() + "/img-"), key);
            assertEquals(tipo, JsonPath.read(resposta, "$.headers['Content-Type']"));
        }
    }

    // ---------- Cadastro e edição ----------

    @Test
    void cadastroPublicaAImagemEEdicaoTrocaERetira() throws Exception {
        String incoming = imagemEnviada(adminToken, "image/png", PNG);
        String term = termoNovo();
        String wordId = term.toLowerCase();
        String senseId = criarPalavra(term, incoming);

        String chave = imageKeyGravada(wordId, senseId);
        assertTrue(chave.matches("img/[0-9a-f-]{36}\\.png"), chave);
        assertTrue(storage.describe(incoming).isEmpty());

        // A consulta pública entrega o endereço e a imagem abre com o tipo certo.
        String publico = mockMvc.perform(get("/api/words/" + wordId))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String url = JsonPath.read(publico, "$.senses[0].imageUrl");
        assertTrue(url.endsWith("/" + chave), url);
        HttpResponse<byte[]> imagem = baixar(url);
        assertEquals(200, imagem.statusCode());
        assertArrayEquals(PNG, imagem.body());
        assertEquals("image/png", imagem.headers().firstValue("Content-Type").orElse(""));
        assertTrue(imagem.headers().firstValue("Cache-Control").orElse("").contains("immutable"));

        // O portal recebe a chave (para reenviar) e o endereço (para exibir).
        String detalhe = detalheAdmin(wordId);
        assertEquals(chave, JsonPath.read(detalhe, "$.senses[0].imageKey"));
        assertEquals(url, JsonPath.read(detalhe, "$.senses[0].imageUrl"));

        // Reenviar a chave gravada mantém a mesma imagem.
        como(adminToken, put("/api/admin/words/" + wordId + "/senses/" + senseId),
                corpoSentido(versao(wordId), chave)).andExpect(status().isOk());
        assertEquals(chave, imageKeyGravada(wordId, senseId));
        assertEquals(200, baixar(url).statusCode());

        // Imagem nova: a anterior é apagada.
        String nova = imagemEnviada(adminToken, "image/webp", WEBP);
        como(adminToken, put("/api/admin/words/" + wordId + "/senses/" + senseId),
                corpoSentido(versao(wordId), nova)).andExpect(status().isOk());
        String chaveNova = imageKeyGravada(wordId, senseId);
        assertTrue(chaveNova.endsWith(".webp"), chaveNova);
        assertNotEquals(200, baixar(url).statusCode());
        String urlNova = JsonPath.read(detalheAdmin(wordId), "$.senses[0].imageUrl");
        assertArrayEquals(WEBP, baixar(urlNova).body());

        // Sem imageKey no PUT: o sentido fica sem imagem e o arquivo sai do bucket.
        como(adminToken, put("/api/admin/words/" + wordId + "/senses/" + senseId),
                corpoSentido(versao(wordId), null)).andExpect(status().isOk());
        assertNull(imageKeyGravada(wordId, senseId));
        assertNotEquals(200, baixar(urlNova).statusCode());
    }

    @Test
    void removerSentidoEPalavraApagaAsImagens() throws Exception {
        String term = termoNovo();
        String wordId = term.toLowerCase();
        String primeiro = criarPalavra(term, imagemEnviada(adminToken, "image/jpeg", PNG));
        String body = como(adminToken, post("/api/admin/words/" + wordId + "/senses"),
                corpoSentido(versao(wordId), imagemEnviada(adminToken, "image/png", PNG)))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        List<String> urls = JsonPath.read(body, "$.senses[*].imageUrl");
        assertEquals(2, urls.size());
        for (String url : urls) {
            assertEquals(200, baixar(url).statusCode());
        }
        List<String> doPrimeiro = JsonPath.read(detalheAdmin(wordId),
                "$.senses[?(@.senseId == '" + primeiro + "')].imageUrl");
        String url1 = doPrimeiro.get(0);

        como(masterToken, delete("/api/admin/words/" + wordId + "/senses/" + primeiro)
                .param("version", Long.toString(versao(wordId))), null).andExpect(status().isNoContent());
        assertNotEquals(200, baixar(url1).statusCode());

        como(masterToken, delete("/api/admin/words/" + wordId).param("version", Long.toString(versao(wordId))), null)
                .andExpect(status().isNoContent());
        for (String url : urls) {
            assertNotEquals(200, baixar(url).statusCode());
        }
    }

    @Test
    void imagemInvalidaERecusadaSemGravarNada() throws Exception {
        User outroAdmin = novoUsuario(Role.ADMIN);
        String doOutro = imagemEnviada(token(outroAdmin), "image/png", PNG);
        String naoEnviada = JsonPath.read(prepararEnvio(adminToken, "image/png", 10), "$.key");

        String term = termoNovo();
        String wordId = term.toLowerCase();
        String senseId = criarPalavra(term, null);
        String deOutroSentido = imageKeyGravada(wordId, senseId); // nulo: sentido sem imagem
        assertNull(deOutroSentido);

        for (String invalida : new String[]{doOutro, naoEnviada, "img/00000000-0000-0000-0000-000000000000.png",
                "incoming/" + admin.getUserId() + "/../x.png", "qualquer-coisa"}) {
            como(adminToken, put("/api/admin/words/" + wordId + "/senses/" + senseId),
                    corpoSentido(versao(wordId), invalida)).andExpect(status().isBadRequest());
        }
        assertNull(imageKeyGravada(wordId, senseId));
        // A imagem do outro admin continua onde estava.
        assertTrue(storage.describe(doOutro).isPresent());
    }

    // ---------- Aprovação ----------

    @Test
    void aprovarSugestaoComImagemEnviadaPelaEquipe() throws Exception {
        String token = token(novoUsuario(Role.USER));
        String term = termoNovo();
        String wordId = term.toLowerCase();
        String sugestao = """
                {"term": "%s", "title": "Sentido sugerido", "explanation": "Explicação simples do sentido.",
                 "mode": "RECORDING_REQUEST"}
                """.formatted(term);
        String senseId = JsonPath.read(como(token, post("/api/contributions"), sugestao)
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.senseId");

        // Versão desatualizada: nada é gravado (a cópia feita para a tentativa é descartada).
        String primeira = imagemEnviada(adminToken, "image/png", PNG);
        como(adminToken, post("/api/admin/words/" + wordId + "/senses/" + senseId + "/approve"),
                "{\"version\": 999, \"youtubeVideo\": \"" + VIDEO + "\", \"imageKey\": \"" + primeira + "\"}")
                .andExpect(status().isConflict());
        assertNull(imageKeyGravada(wordId, senseId));

        String body = como(adminToken, post("/api/admin/words/" + wordId + "/senses/" + senseId + "/approve"),
                "{\"version\": " + versao(wordId) + ", \"youtubeVideo\": \"" + VIDEO + "\", \"imageKey\": \""
                        + primeira + "\"}")
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String chave = imageKeyGravada(wordId, senseId);
        assertTrue(chave.startsWith("img/"), chave);
        assertTrue(storage.describe(primeira).isEmpty());
        String url = JsonPath.read(body, "$.senses[0].imageUrl");
        assertArrayEquals(PNG, baixar(url).body());

        String publico = mockMvc.perform(get("/api/words/" + wordId))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertEquals(url, JsonPath.read(publico, "$.senses[0].imageUrl"));
        assertFalse(publico.contains("incoming/"));
    }
}

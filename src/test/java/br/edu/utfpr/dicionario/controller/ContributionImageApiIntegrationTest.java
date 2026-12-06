package br.edu.utfpr.dicionario.controller;

import br.edu.utfpr.dicionario.DynamoDbIntegrationTest;
import br.edu.utfpr.dicionario.model.Role;
import br.edu.utfpr.dicionario.model.User;
import br.edu.utfpr.dicionario.model.UserStatus;
import br.edu.utfpr.dicionario.repository.ContributionRepository;
import br.edu.utfpr.dicionario.repository.TablesInitializer;
import br.edu.utfpr.dicionario.repository.UserRepository;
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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Imagem de apoio enviada pelo colaborador junto com a sugestão: guardada em privado até a
 * decisão, publicada só se a moderação a usar (na aprovação ou na edição do sentido) e apagada
 * depois da decisão. Também cobre a edição pela moderação sem mudar o status.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ContributionImageApiIntegrationTest extends DynamoDbIntegrationTest {

    private static final String PASSWORD = "SenhaForte123";
    private static final String VIDEO = "https://youtu.be/abc123DEF45";
    private static final byte[] PNG = "imagem-do-colaborador".getBytes();

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private TablesInitializer tablesInitializer;
    @Autowired
    private UserRepository userRepository;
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
    private String adminToken;

    @BeforeAll
    void preparar() throws Exception {
        tablesInitializer.createIfMissing();
        passwordHash = passwordEncoder.encode(PASSWORD);
        adminToken = token(novoUsuario(Role.ADMIN));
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
        user.setEmail("img-" + user.getUserId() + "@teste.local");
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

    private String prepararEnvio(String token, String kind, String tipo, long tamanho) throws Exception {
        return como(token, post("/api/contributions/uploads"),
                "{\"kind\": \"" + kind + "\", \"contentType\": \"" + tipo + "\", \"sizeBytes\": " + tamanho + "}")
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
    }

    private String enviado(String token, String kind, String tipo, byte[] conteudo) throws Exception {
        String resposta = prepararEnvio(token, kind, tipo, conteudo.length);
        HttpRequest request = HttpRequest.newBuilder(URI.create(JsonPath.read(resposta, "$.uploadUrl")))
                .header("Content-Type", tipo)
                .PUT(HttpRequest.BodyPublishers.ofByteArray(conteudo))
                .build();
        assertEquals(200, http.send(request, HttpResponse.BodyHandlers.discarding()).statusCode());
        return JsonPath.read(resposta, "$.key");
    }

    private String imagemEnviada(String token) throws Exception {
        return enviado(token, "IMAGE", "image/png", PNG);
    }

    private String corpoSugestao(String term, String imageKey) {
        return """
                {"term": "%s", "title": "Sentido com imagem", "explanation": "Explicação simples do sentido.",
                 "mode": "RECORDING_REQUEST", "imageKey": %s}
                """.formatted(term, imageKey == null ? "null" : "\"" + imageKey + "\"");
    }

    /** Envia a sugestão com imagem e devolve {wordId, senseId}. */
    private String[] sugestaoComImagem(String token) throws Exception {
        String term = termoNovo();
        String body = como(token, post("/api/contributions"), corpoSugestao(term, imagemEnviada(token)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return new String[]{term.toLowerCase(), JsonPath.read(body, "$.senseId")};
    }

    private Map<String, AttributeValue> sentido(String wordId, String senseId) {
        return contributionRepository.findWord(wordId).orElseThrow().get("senses").m().get(senseId).m();
    }

    private String imagemDaSugestao(String wordId, String senseId) {
        AttributeValue key = sentido(wordId, senseId).get("contribution").m().get("imageKey");
        return key == null ? null : key.s();
    }

    private long versao(String wordId) throws Exception {
        String body = como(adminToken, get("/api/admin/words/" + wordId), null).andReturn().getResponse().getContentAsString();
        return ((Number) JsonPath.read(body, "$.version")).longValue();
    }

    private HttpResponse<byte[]> baixar(String url) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create(url)).build(), HttpResponse.BodyHandlers.ofByteArray());
    }

    /** Corpo do PUT do sentido (edição sem mudar o status). */
    private String corpoEdicao(long version, String title, String imageKey) {
        return """
                {"version": %d, "title": "%s", "explanation": "Explicação corrigida pela equipe.",
                 "source": "COLABORADOR", %s "order": 1}
                """.formatted(version, title, imageKey == null ? "" : "\"imageKey\": \"" + imageKey + "\",");
    }

    // ---------- Envio ----------

    @Test
    void enderecoDeEnvioDeImagemComTipoETamanhoValidos() throws Exception {
        User user = novoUsuario(Role.USER);
        String token = token(user);
        for (String invalido : new String[]{
                "{\"kind\": \"IMAGE\", \"contentType\": \"image/gif\", \"sizeBytes\": 1000}",
                "{\"kind\": \"IMAGE\", \"contentType\": \"image/png\", \"sizeBytes\": 2097153}",
                "{\"kind\": \"IMAGE\", \"contentType\": \"image/png\", \"sizeBytes\": 0}",
                "{\"kind\": \"AUDIO\", \"contentType\": \"image/png\", \"sizeBytes\": 1000}"}) {
            como(token, post("/api/contributions/uploads"), invalido).andExpect(status().isBadRequest());
        }
        for (String tipo : new String[]{"image/webp", "image/png", "image/jpeg"}) {
            String key = JsonPath.read(prepararEnvio(token, "IMAGE", tipo, 1000), "$.key");
            assertTrue(key.startsWith("incoming/" + user.getUserId() + "/img-"), key);
        }
    }

    @Test
    void sugestaoComImagemGuardaEmPrivadoEMostraSoParaAModeracao() throws Exception {
        String token = token(novoUsuario(Role.USER));
        String incoming = imagemEnviada(token);
        String term = termoNovo();
        String wordId = term.toLowerCase();
        String senseId = JsonPath.read(como(token, post("/api/contributions"), corpoSugestao(term, incoming))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.senseId");

        String guardada = imagemDaSugestao(wordId, senseId);
        assertEquals("contributions/" + wordId + "/" + senseId + "/image.png", guardada);
        assertTrue(storage.describe(incoming).isEmpty());
        // Ainda não é a imagem do sentido.
        assertFalse(sentido(wordId, senseId).containsKey("imageKey"));

        String detalhe = como(adminToken, get("/api/admin/words/" + wordId), null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.senses[0].contribution.imageKey").value(guardada))
                .andExpect(jsonPath("$.senses[0].imageUrl").doesNotExist())
                .andReturn().getResponse().getContentAsString();
        HttpResponse<byte[]> imagem = baixar(JsonPath.read(detalhe, "$.senses[0].contribution.imageUrl"));
        assertEquals(200, imagem.statusCode());
        assertArrayEquals(PNG, imagem.body());

        String minhas = como(token, get("/api/contributions/mine"), null).andReturn().getResponse().getContentAsString();
        assertFalse(minhas.contains("image.png") || minhas.contains("X-Amz"));
    }

    @Test
    void sugestaoComImagemInvalidaERecusadaSemGravarNada() throws Exception {
        String tokenOutro = token(novoUsuario(Role.USER));
        String token = token(novoUsuario(Role.USER));
        String term = termoNovo();
        String[] invalidas = {
                imagemEnviada(tokenOutro),                                              // de outra pessoa
                JsonPath.read(prepararEnvio(token, "IMAGE", "image/png", 10), "$.key"), // não enviada
                enviado(token, "VIDEO", "video/mp4", "video".getBytes()),               // é um vídeo
                "contributions/x/y/image.png"                                           // fora da área de envio
        };
        for (String key : invalidas) {
            como(token, post("/api/contributions"), corpoSugestao(term, key)).andExpect(status().isBadRequest());
        }
        assertTrue(contributionRepository.findWord(term.toLowerCase()).isEmpty());
    }

    // ---------- Edição sem mudar o status ----------

    @Test
    void edicaoPelaModeracaoMantemOStatusEPodePublicarAImagemDaSugestao() throws Exception {
        String[] ids = sugestaoComImagem(token(novoUsuario(Role.USER)));
        String wordId = ids[0];
        String senseId = ids[1];
        String guardada = imagemDaSugestao(wordId, senseId);
        String rota = "/api/admin/words/" + wordId + "/senses/" + senseId;

        // Corrige só o texto: continua pendente e a imagem da sugestão continua guardada.
        como(adminToken, put(rota), corpoEdicao(versao(wordId), "Título corrigido", null))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.senses[0].status").value("PENDING"))
                .andExpect(jsonPath("$.senses[0].title").value("Título corrigido"))
                .andExpect(jsonPath("$.senses[0].contribution.submittedBy").isNotEmpty())
                .andExpect(jsonPath("$.pendingCount").value(1))
                .andExpect(jsonPath("$.publishedCount").value(0));
        assertTrue(storage.describe(guardada).isPresent());

        // Usa a imagem da sugestão: vira a imagem do sentido, ainda pendente.
        String body = como(adminToken, put(rota), corpoEdicao(versao(wordId), "Título corrigido", guardada))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.senses[0].status").value("PENDING"))
                .andExpect(jsonPath("$.senses[0].contribution.imageKey").doesNotExist())
                .andReturn().getResponse().getContentAsString();
        String publicada = JsonPath.read(body, "$.senses[0].imageKey");
        assertTrue(publicada.startsWith("img/") && publicada.endsWith(".png"), publicada);
        HttpResponse<byte[]> imagem = baixar(JsonPath.read(body, "$.senses[0].imageUrl"));
        assertEquals(200, imagem.statusCode());
        assertArrayEquals(PNG, imagem.body());
        assertTrue(storage.describe(guardada).isEmpty());

        // A chave da sugestão já foi usada: não serve de novo.
        como(adminToken, put(rota), corpoEdicao(versao(wordId), "Outro título", guardada))
                .andExpect(status().isBadRequest());

        // Aprovar depois mantém a imagem escolhida.
        como(adminToken, post(rota + "/approve"),
                "{\"version\": " + versao(wordId) + ", \"youtubeVideo\": \"" + VIDEO + "\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.senses[0].status").value("APPROVED"))
                .andExpect(jsonPath("$.senses[0].imageKey").value(publicada));
    }

    // ---------- Decisão ----------

    @Test
    void aprovarComAImagemDaSugestaoPublicaEApagaOEnvio() throws Exception {
        String[] ids = sugestaoComImagem(token(novoUsuario(Role.USER)));
        String wordId = ids[0];
        String senseId = ids[1];
        String guardada = imagemDaSugestao(wordId, senseId);

        String body = como(adminToken, post("/api/admin/words/" + wordId + "/senses/" + senseId + "/approve"),
                "{\"version\": " + versao(wordId) + ", \"youtubeVideo\": \"" + VIDEO + "\", \"imageKey\": \""
                        + guardada + "\"}")
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        String publicada = JsonPath.read(body, "$.senses[0].imageKey");
        assertTrue(publicada.startsWith("img/"), publicada);
        assertEquals(200, baixar(JsonPath.read(body, "$.senses[0].imageUrl")).statusCode());
        assertTrue(storage.describe(guardada).isEmpty());
        assertNull(imagemDaSugestao(wordId, senseId));

        // Na consulta pública, a imagem aparece com o sentido.
        mockMvc.perform(get("/api/words/" + wordId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.senses[0].imageUrl").value((String) JsonPath.read(body, "$.senses[0].imageUrl")));
    }

    @Test
    void aprovarSemAImagemOuRejeitarApagamAImagemDaSugestao() throws Exception {
        String token = token(novoUsuario(Role.USER));

        String[] aprovada = sugestaoComImagem(token);
        String guardadaAprovada = imagemDaSugestao(aprovada[0], aprovada[1]);
        como(adminToken, post("/api/admin/words/" + aprovada[0] + "/senses/" + aprovada[1] + "/approve"),
                "{\"version\": " + versao(aprovada[0]) + ", \"youtubeVideo\": \"" + VIDEO + "\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.senses[0].imageKey").doesNotExist());
        assertTrue(storage.describe(guardadaAprovada).isEmpty());
        assertNull(imagemDaSugestao(aprovada[0], aprovada[1]));

        String[] gravada = sugestaoComImagem(token);
        String guardadaGravada = imagemDaSugestao(gravada[0], gravada[1]);
        // Marcar para gravação mantém a imagem.
        como(adminToken, post("/api/admin/words/" + gravada[0] + "/senses/" + gravada[1] + "/start-recording"),
                "{\"version\": " + versao(gravada[0]) + "}").andExpect(status().isOk());
        assertTrue(storage.describe(guardadaGravada).isPresent());

        String[] rejeitada = sugestaoComImagem(token);
        String guardadaRejeitada = imagemDaSugestao(rejeitada[0], rejeitada[1]);
        como(adminToken, post("/api/admin/words/" + rejeitada[0] + "/senses/" + rejeitada[1] + "/reject"),
                "{\"version\": " + versao(rejeitada[0]) + ", \"reviewNote\": \"Imagem sem relação.\"}")
                .andExpect(status().isOk());
        assertTrue(storage.describe(guardadaRejeitada).isEmpty());
        assertNotEquals(null, sentido(rejeitada[0], rejeitada[1]).get("contribution"));
        assertNull(imagemDaSugestao(rejeitada[0], rejeitada[1]));
    }
}

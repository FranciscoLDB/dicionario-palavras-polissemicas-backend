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
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Fase 4 de specs/contribuicoes.md: envio do vídeo direto ao armazenamento (MinIO no lugar
 * do S3), sugestão com vídeo, vídeo na moderação e exclusão depois da decisão.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class VideoContributionApiIntegrationTest extends DynamoDbIntegrationTest {

    private static final String PASSWORD = "SenhaForte123";
    private static final String VIDEO = "https://youtu.be/abc123DEF45";
    private static final byte[] CONTEUDO = "conteudo-de-video-de-teste".getBytes();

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
    private String adminToken;
    /** Excluir palavra ou sentido é só do MASTER (o mesmo dos outros testes; o banco é compartilhado). */
    private String masterToken;

    @BeforeAll
    void preparar() throws Exception {
        tablesInitializer.createIfMissing();
        passwordHash = passwordEncoder.encode(PASSWORD);
        adminToken = token(novoUsuario(Role.ADMIN, true));
        masterSeedService.createIfMissing("Master", "master@teste.local", PASSWORD);
        masterToken = token(userRepository.findByEmail("master@teste.local").orElseThrow());
    }

    @AfterAll
    void limpar() {
        criadas.forEach(wordId -> dynamoDbClient.deleteItem(r -> r.tableName(wordsTable)
                .key(Map.of("wordId", AttributeValue.fromS(wordId)))));
    }

    // ---------- Apoio ----------

    private User novoUsuario(Role role, boolean verificado) {
        User user = new User();
        user.setUserId(UUID.randomUUID().toString());
        user.setEmail("video-" + user.getUserId() + "@teste.local");
        user.setName("Pessoa " + role);
        user.setPasswordHash(passwordHash);
        user.setRole(role);
        user.setEmailVerified(verificado);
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
        StringBuilder sb = new StringBuilder("Video");
        for (int i = 0; i < 10; i++) {
            sb.append((char) ('a' + random.nextInt(26)));
        }
        criadas.add(sb.toString().toLowerCase());
        return sb.toString();
    }

    /** Pede o endereço de envio e devolve o corpo da resposta. */
    private String prepararEnvio(String token, String tipo, long tamanho) throws Exception {
        return como(token, post("/api/contributions/uploads"),
                "{\"kind\": \"VIDEO\", \"contentType\": \"" + tipo + "\", \"sizeBytes\": " + tamanho + "}")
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

    /** Envia um vídeo de teste e devolve a chave dele. */
    private String videoEnviado(String token) throws Exception {
        String resposta = prepararEnvio(token, "video/mp4", CONTEUDO.length);
        assertEquals(200, enviarArquivo(JsonPath.read(resposta, "$.uploadUrl"), "video/mp4", CONTEUDO));
        return JsonPath.read(resposta, "$.key");
    }

    private String corpoSugestao(String term, String videoKey, boolean aceite) {
        return """
                {"term": "%s", "title": "Sentido com vídeo", "explanation": "Explicação simples do sentido.",
                 "mode": "VIDEO_UPLOAD", "videoKey": %s, "consentAccepted": %s, "consentVersion": "2026-11"}
                """.formatted(term, videoKey == null ? "null" : "\"" + videoKey + "\"", aceite);
    }

    private Map<String, AttributeValue> sentido(String wordId, String senseId) {
        return contributionRepository.findWord(wordId).orElseThrow().get("senses").m().get(senseId).m();
    }

    private long versao(String wordId) throws Exception {
        String body = como(adminToken, get("/api/admin/words/" + wordId), null).andReturn().getResponse().getContentAsString();
        return ((Number) JsonPath.read(body, "$.version")).longValue();
    }

    // ---------- Endereço de envio ----------

    @Test
    void enderecoDeEnvioSoParaQuemPodeSugerirEComTipoETamanhoValidos() throws Exception {
        String corpo = "{\"kind\": \"VIDEO\", \"contentType\": \"video/mp4\", \"sizeBytes\": 1000}";
        mockMvc.perform(post("/api/contributions/uploads").contentType(MediaType.APPLICATION_JSON).content(corpo))
                .andExpect(status().isUnauthorized());
        como(token(novoUsuario(Role.USER, false)), post("/api/contributions/uploads"), corpo)
                .andExpect(status().isForbidden());

        User user = novoUsuario(Role.USER, true);
        String token = token(user);
        for (String invalido : new String[]{
                "{\"kind\": \"VIDEO\", \"contentType\": \"image/png\", \"sizeBytes\": 1000}",
                "{\"kind\": \"VIDEO\", \"contentType\": \"video/mp4\", \"sizeBytes\": 104857601}",
                "{\"kind\": \"VIDEO\", \"contentType\": \"video/mp4\", \"sizeBytes\": 0}",
                "{\"kind\": \"VIDEO\", \"contentType\": \"video/mp4\"}",
                "{\"kind\": \"IMAGE\", \"contentType\": \"video/mp4\", \"sizeBytes\": 1000}"}) {
            como(token, post("/api/contributions/uploads"), invalido).andExpect(status().isBadRequest());
        }

        for (String tipo : new String[]{"video/mp4", "video/quicktime", "video/webm"}) {
            String resposta = prepararEnvio(token, tipo, 1000);
            String key = JsonPath.read(resposta, "$.key");
            assertTrue(key.startsWith("incoming/" + user.getUserId() + "/"), key);
            assertEquals(tipo, JsonPath.read(resposta, "$.headers['Content-Type']"));
            assertTrue(((String) JsonPath.read(resposta, "$.uploadUrl")).contains("X-Amz-Signature"));
        }
    }

    @Test
    void envioComTipoOuTamanhoDiferenteDoDeclaradoERecusado() throws Exception {
        String token = token(novoUsuario(Role.USER, true));
        String resposta = prepararEnvio(token, "video/mp4", CONTEUDO.length);
        String url = JsonPath.read(resposta, "$.uploadUrl");

        assertNotEquals(200, enviarArquivo(url, "video/webm", CONTEUDO));
        assertNotEquals(200, enviarArquivo(url, "video/mp4", "outro tamanho".getBytes()));
        assertTrue(storage.describe(JsonPath.read(resposta, "$.key")).isEmpty());
    }

    // ---------- Sugestão com vídeo ----------

    @Test
    void sugestaoComVideoGuardaOArquivoEOAceiteDoTermo() throws Exception {
        String token = token(novoUsuario(Role.USER, true));
        String incoming = videoEnviado(token);
        String term = termoNovo();
        String wordId = term.toLowerCase();

        String body = como(token, post("/api/contributions"), corpoSugestao(term, incoming, true))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        String senseId = JsonPath.read(body, "$.senseId");

        Map<String, AttributeValue> contribution = sentido(wordId, senseId).get("contribution").m();
        String finalKey = contribution.get("videoKey").s();
        assertEquals("contributions/" + wordId + "/" + senseId + "/video.mp4", finalKey);
        assertEquals("VIDEO_UPLOAD", contribution.get("mode").s());
        assertEquals("2026-11", contribution.get("consentVersion").s());
        assertTrue(contribution.containsKey("consentAcceptedAt"));
        // O arquivo foi movido: existe no lugar definitivo e não mais na área de passagem.
        assertEquals(CONTEUDO.length, storage.describe(finalKey).orElseThrow().size());
        assertTrue(storage.describe(incoming).isEmpty());

        // O moderador assiste pelo endereço temporário.
        String detalhe = como(adminToken, get("/api/admin/words/" + wordId), null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.senses[0].contribution.mode").value("VIDEO_UPLOAD"))
                .andExpect(jsonPath("$.senses[0].contribution.consentVersion").value("2026-11"))
                .andReturn().getResponse().getContentAsString();
        String videoUrl = JsonPath.read(detalhe, "$.senses[0].contribution.videoUrl");
        HttpResponse<byte[]> video = http.send(HttpRequest.newBuilder(URI.create(videoUrl)).build(),
                HttpResponse.BodyHandlers.ofByteArray());
        assertEquals(200, video.statusCode());
        assertArrayEquals(CONTEUDO, video.body());

        // Nada sobre o arquivo sai para o colaborador nem para o público.
        String minhas = como(token, get("/api/contributions/mine"), null).andReturn().getResponse().getContentAsString();
        assertFalse(minhas.contains("video.mp4") || minhas.contains("X-Amz"));
    }

    @Test
    void sugestaoComVideoInvalidoERecusadaSemGravarNada() throws Exception {
        User dono = novoUsuario(Role.USER, true);
        String tokenDono = token(dono);
        String token = token(novoUsuario(Role.USER, true));
        String doOutro = videoEnviado(tokenDono);
        String naoEnviado = JsonPath.read(prepararEnvio(token, "video/mp4", 10), "$.key");
        String proprio = videoEnviado(token);
        String term = termoNovo();

        String[] invalidos = {
                corpoSugestao(term, null, true),                          // sem vídeo
                corpoSugestao(term, proprio, false),                      // sem aceite do termo
                corpoSugestao(term, doOutro, true),                       // vídeo de outra pessoa
                corpoSugestao(term, naoEnviado, true),                    // endereço pedido, arquivo não enviado
                corpoSugestao(term, "contributions/x/y/video.mp4", true) // chave fora da área de envio
        };
        for (String json : invalidos) {
            como(token, post("/api/contributions"), json).andExpect(status().isBadRequest());
        }
        assertTrue(contributionRepository.findWord(term.toLowerCase()).isEmpty());
        // O vídeo de outra pessoa continua onde estava.
        assertTrue(storage.describe(doOutro).isPresent());
    }

    // ---------- Depois da decisão ----------

    @Test
    void aprovarApagaOVideoEMantemORegistroDoAceite() throws Exception {
        String token = token(novoUsuario(Role.USER, true));
        String term = termoNovo();
        String wordId = term.toLowerCase();
        String senseId = JsonPath.read(como(token, post("/api/contributions"),
                corpoSugestao(term, videoEnviado(token), true)).andReturn().getResponse().getContentAsString(), "$.senseId");
        String finalKey = sentido(wordId, senseId).get("contribution").m().get("videoKey").s();

        // Marcar para gravação mantém o vídeo.
        como(adminToken, post("/api/admin/words/" + wordId + "/senses/" + senseId + "/start-recording"),
                "{\"version\": " + versao(wordId) + "}").andExpect(status().isOk());
        assertTrue(storage.describe(finalKey).isPresent());

        como(adminToken, post("/api/admin/words/" + wordId + "/senses/" + senseId + "/approve"),
                "{\"version\": " + versao(wordId) + ", \"youtubeVideo\": \"" + VIDEO + "\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.senses[0].contribution.videoUrl").doesNotExist())
                .andExpect(jsonPath("$.senses[0].contribution.consentAcceptedAt").isNotEmpty());

        assertTrue(storage.describe(finalKey).isEmpty());
        Map<String, AttributeValue> contribution = sentido(wordId, senseId).get("contribution").m();
        assertFalse(contribution.containsKey("videoKey"));
        assertTrue(contribution.containsKey("consentAcceptedAt"));
        assertEquals("submittedBy", contribution.keySet().stream().filter("submittedBy"::equals).findFirst().orElse(""));
    }

    @Test
    void rejeitarERemoverSentidoTambemApagamOVideo() throws Exception {
        String token = token(novoUsuario(Role.USER, true));

        String term = termoNovo();
        String wordId = term.toLowerCase();
        String senseId = JsonPath.read(como(token, post("/api/contributions"),
                corpoSugestao(term, videoEnviado(token), true)).andReturn().getResponse().getContentAsString(), "$.senseId");
        String finalKey = sentido(wordId, senseId).get("contribution").m().get("videoKey").s();
        como(adminToken, post("/api/admin/words/" + wordId + "/senses/" + senseId + "/reject"),
                "{\"version\": " + versao(wordId) + ", \"reviewNote\": \"Vídeo sem o sinal.\"}")
                .andExpect(status().isOk());
        assertTrue(storage.describe(finalKey).isEmpty());

        String outro = termoNovo();
        String outroId = outro.toLowerCase();
        String outroSentido = JsonPath.read(como(token, post("/api/contributions"),
                corpoSugestao(outro, videoEnviado(token), true)).andReturn().getResponse().getContentAsString(), "$.senseId");
        String outraChave = sentido(outroId, outroSentido).get("contribution").m().get("videoKey").s();
        como(masterToken, delete("/api/admin/words/" + outroId + "/senses/" + outroSentido)
                .param("version", Long.toString(versao(outroId))), null)
                .andExpect(status().isNoContent());
        assertTrue(storage.describe(outraChave).isEmpty());
    }
}

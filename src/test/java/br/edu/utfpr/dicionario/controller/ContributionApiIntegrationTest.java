package br.edu.utfpr.dicionario.controller;

import br.edu.utfpr.dicionario.DynamoDbIntegrationTest;
import br.edu.utfpr.dicionario.RecordingEmailSender;
import br.edu.utfpr.dicionario.model.Role;
import br.edu.utfpr.dicionario.model.User;
import br.edu.utfpr.dicionario.model.UserStatus;
import br.edu.utfpr.dicionario.repository.ContributionRepository;
import br.edu.utfpr.dicionario.repository.TablesInitializer;
import br.edu.utfpr.dicionario.repository.UserRepository;
import br.edu.utfpr.dicionario.service.SeedService;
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
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Fase 1 de specs/contribuicoes.md: sugestão por texto e "minhas contribuições". */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ContributionApiIntegrationTest extends DynamoDbIntegrationTest {

    private static final String PASSWORD = "SenhaForte123";

    /** Palavra publicada só para estes testes; removida no fim (o banco de teste é compartilhado). */
    private static final String PUBLISHED_WORD = """
            [{"term": "Manga", "senses": [
                {"senseId": "s1", "title": "Fruta", "explanation": "x", "example": "x",
                 "source": "EQUIPE", "status": "APPROVED"}]}]
            """;

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private TablesInitializer tablesInitializer;
    @Autowired
    private SeedService seedService;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private ContributionRepository contributionRepository;
    @Autowired
    private PasswordEncoder passwordEncoder;
    @Autowired
    private RecordingEmailSender emails;
    @Autowired
    private DynamoDbClient dynamoDbClient;
    @Value("${app.dynamodb.words-table}")
    private String wordsTable;

    private final Random random = new Random();
    private String passwordHash;

    @BeforeAll
    void preparar() throws Exception {
        tablesInitializer.createIfMissing();
        passwordHash = passwordEncoder.encode(PASSWORD);
        seedService.load(new ByteArrayInputStream(PUBLISHED_WORD.getBytes(StandardCharsets.UTF_8)));
    }

    @AfterAll
    void limpar() {
        dynamoDbClient.deleteItem(r -> r.tableName(wordsTable)
                .key(Map.of("wordId", AttributeValue.fromS("manga"))));
    }

    // ---------- Apoio ----------

    private User novoUsuario(boolean verificado) {
        User user = new User();
        user.setUserId(UUID.randomUUID().toString());
        user.setEmail("colab-" + user.getUserId() + "@teste.local");
        user.setName("Colaborador Teste");
        user.setPasswordHash(passwordHash);
        user.setRole(Role.USER);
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

    /** Termo só com letras, diferente a cada chamada. */
    private String termoNovo() {
        StringBuilder sb = new StringBuilder("Teste");
        for (int i = 0; i < 10; i++) {
            sb.append((char) ('a' + random.nextInt(26)));
        }
        return sb.toString();
    }

    private static String corpo(String term, String title) {
        return """
                {"term": "%s", "title": "%s",
                 "explanation": "Explicação simples do sentido sugerido.",
                 "example": "Frase de exemplo.", "grammaticalClass": "substantivo",
                 "mode": "RECORDING_REQUEST"}
                """.formatted(term, title);
    }

    private ResultActions sugerir(String token, String json) throws Exception {
        var request = post("/api/contributions").contentType(MediaType.APPLICATION_JSON).content(json);
        if (token != null) {
            request.header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
        }
        return mockMvc.perform(request);
    }

    private Map<String, AttributeValue> palavraNoBanco(String wordId) {
        return contributionRepository.findWord(wordId).orElseThrow();
    }

    // ---------- Quem pode sugerir ----------

    @Test
    void visitanteRecebe401() throws Exception {
        sugerir(null, corpo(termoNovo(), "Sentido")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/contributions/mine")).andExpect(status().isUnauthorized());
    }

    @Test
    void usuarioNaoVerificadoRecebe403() throws Exception {
        String term = termoNovo();
        sugerir(token(novoUsuario(false)), corpo(term, "Sentido")).andExpect(status().isForbidden());
        assertTrue(contributionRepository.findWord(term.toLowerCase()).isEmpty());
    }

    // ---------- Campos opcionais ----------

    @Test
    void classeGramaticalEhOpcional() throws Exception {
        String token = token(novoUsuario(true));
        String semCampo = """
                {"term": "%s", "title": "Sem classe",
                 "explanation": "Explicação simples do sentido sugerido.",
                 "mode": "RECORDING_REQUEST"}
                """;
        String vazio = """
                {"term": "%s", "title": "Classe vazia",
                 "explanation": "Explicação simples do sentido sugerido.",
                 "grammaticalClass": "  ", "mode": "RECORDING_REQUEST"}
                """;
        for (String modelo : List.of(semCampo, vazio)) {
            String term = termoNovo();
            String resposta = sugerir(token, modelo.formatted(term))
                    .andExpect(status().isCreated())
                    .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
            String senseId = JsonPath.read(resposta, "$.senseId");
            Map<String, AttributeValue> sentido =
                    palavraNoBanco(term.toLowerCase()).get("senses").m().get(senseId).m();
            assertFalse(sentido.containsKey("grammaticalClass"));
        }
    }

    // ---------- Link do YouTube ----------

    @Test
    void sugestaoComLinkDoYoutubeGuardaOIdEFicaPendente() throws Exception {
        String token = token(novoUsuario(true));
        String term = termoNovo();
        String resposta = sugerir(token, """
                {"term": "%s", "title": "Com link",
                 "explanation": "Explicação simples do sentido sugerido.",
                 "mode": "YOUTUBE_LINK", "youtubeVideo": "https://youtu.be/dQw4w9WgXcQ?t=3",
                 "consentAccepted": true}
                """.formatted(term))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        String senseId = JsonPath.read(resposta, "$.senseId");
        Map<String, AttributeValue> sentido =
                palavraNoBanco(term.toLowerCase()).get("senses").m().get(senseId).m();
        assertEquals("dQw4w9WgXcQ", sentido.get("youtubeVideoId").s());
        assertEquals("PENDING", sentido.get("status").s());
        Map<String, AttributeValue> contribuicao = sentido.get("contribution").m();
        assertEquals("YOUTUBE_LINK", contribuicao.get("mode").s());
        assertTrue(contribuicao.containsKey("consentAcceptedAt"));
        assertFalse(contribuicao.containsKey("videoKey"));
        // Pendente: a palavra não aparece no site público.
        mockMvc.perform(get("/api/words/" + term.toLowerCase())).andExpect(status().isNotFound());
    }

    @Test
    void linkDoYoutubeInvalidoOuSemTermoDaErro400() throws Exception {
        String token = token(novoUsuario(true));
        String modelo = """
                {"term": "%s", "title": "Com link",
                 "explanation": "Explicação simples do sentido sugerido.",
                 "mode": "YOUTUBE_LINK", "youtubeVideo": "%s", "consentAccepted": %s}
                """;
        sugerir(token, modelo.formatted(termoNovo(), "https://vimeo.com/123", "true"))
                .andExpect(status().isBadRequest());
        sugerir(token, modelo.formatted(termoNovo(), "dQw4w9WgXcQ", "false"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void contaBloqueadaRecebe403MesmoComTokenValido() throws Exception {
        User user = novoUsuario(true);
        String token = token(user);
        userRepository.updateRoleAndStatus(user.getUserId(), Role.USER, UserStatus.BLOCKED);

        String term = termoNovo();
        sugerir(token, corpo(term, "Sentido")).andExpect(status().isForbidden());
        assertTrue(contributionRepository.findWord(term.toLowerCase()).isEmpty());
    }

    // ---------- Sugestão ----------

    @Test
    void sugestaoDePalavraNovaFicaPendenteEForaDoSitePublico() throws Exception {
        User user = novoUsuario(true);
        String term = termoNovo();
        String wordId = term.toLowerCase();

        String body = sugerir(token(user), corpo(term, "Primeiro sentido"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.wordId").value(wordId))
                .andExpect(jsonPath("$.senseId").isNotEmpty())
                .andExpect(jsonPath("$.type").value("NEW_WORD"))
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andReturn().getResponse().getContentAsString();
        String senseId = JsonPath.read(body, "$.senseId");

        Map<String, AttributeValue> word = palavraNoBanco(wordId);
        assertEquals(term, word.get("term").s());
        assertEquals("0", word.get("publishedCount").n());
        assertEquals("1", word.get("pendingCount").n());
        assertEquals("PENDING", word.get("moderationQueue").s());
        assertEquals("t", word.get("firstLetter").s());
        Map<String, AttributeValue> sense = word.get("senses").m().get(senseId).m();
        assertEquals("PENDING", sense.get("status").s());
        assertEquals("COLABORADOR", sense.get("source").s());
        assertEquals("1", sense.get("order").n());
        Map<String, AttributeValue> contribution = sense.get("contribution").m();
        assertEquals(user.getUserId(), contribution.get("submittedBy").s());
        assertEquals(user.getEmail(), contribution.get("contactEmail").s());
        assertEquals("NEW_WORD", contribution.get("type").s());
        assertEquals("RECORDING_REQUEST", contribution.get("mode").s());

        // Para o público, a palavra não existe.
        mockMvc.perform(get("/api/words/" + wordId)).andExpect(status().isNotFound());
        mockMvc.perform(get("/api/words").param("letter", "t"))
                .andExpect(jsonPath("$.items[*].wordId", not(hasItem(wordId))));

        assertEquals(List.of(term + " | Primeiro sentido"), emails.contributionsReceivedFor(user.getEmail()));
    }

    @Test
    void sugestaoParaPalavraPublicadaNaoMudaOQueOPublicoVe() throws Exception {
        User user = novoUsuario(true);

        String body = sugerir(token(user), corpo("manga", "Parte da roupa"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.wordId").value("manga"))
                .andExpect(jsonPath("$.type").value("NEW_SENSE"))
                .andReturn().getResponse().getContentAsString();
        String senseId = JsonPath.read(body, "$.senseId");

        Map<String, AttributeValue> word = palavraNoBanco("manga");
        assertEquals("1", word.get("publishedCount").n());
        assertTrue(Integer.parseInt(word.get("pendingCount").n()) >= 1);
        assertEquals("PENDING", word.get("moderationQueue").s());
        assertEquals("Manga", word.get("term").s(), "a grafia de exibição da palavra não muda");
        assertTrue(Integer.parseInt(word.get("senses").m().get(senseId).m().get("order").n()) >= 2);
        // O sentido publicado continua inteiro.
        assertEquals("APPROVED", word.get("senses").m().get("s1").m().get("status").s());

        mockMvc.perform(get("/api/words/manga"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.senses[*].title", contains("Fruta")));
        // O e-mail usa a grafia já cadastrada da palavra.
        assertEquals(List.of("Manga | Parte da roupa"), emails.contributionsReceivedFor(user.getEmail()));
    }

    @Test
    void expressaoComVariasPalavrasViraWordIdComHifen() throws Exception {
        String sufixo = termoNovo().substring(5);
        sugerir(token(novoUsuario(true)), corpo("  Pé de   " + sufixo + " ", "Sentido da expressão"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.wordId").value("pe-de-" + sufixo));
        Map<String, AttributeValue> word = palavraNoBanco("pe-de-" + sufixo);
        assertEquals("Pé de " + sufixo, word.get("term").s());
        assertEquals("pe de " + sufixo, word.get("normalizedTerm").s());
    }

    @Test
    void duasSugestoesSimultaneasParaAMesmaPalavraFicamGravadas() throws Exception {
        String term = termoNovo();
        String tokenA = token(novoUsuario(true));
        String tokenB = token(novoUsuario(true));

        CountDownLatch largada = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Callable<Integer> a = () -> {
                largada.await();
                return sugerir(tokenA, corpo(term, "Sentido A")).andReturn().getResponse().getStatus();
            };
            Callable<Integer> b = () -> {
                largada.await();
                return sugerir(tokenB, corpo(term, "Sentido B")).andReturn().getResponse().getStatus();
            };
            Future<Integer> fa = pool.submit(a);
            Future<Integer> fb = pool.submit(b);
            largada.countDown();
            assertEquals(201, fa.get());
            assertEquals(201, fb.get());
        } finally {
            pool.shutdownNow();
        }

        Map<String, AttributeValue> word = palavraNoBanco(term.toLowerCase());
        assertEquals("2", word.get("pendingCount").n());
        assertEquals(2, word.get("senses").m().size());
    }

    @Test
    void decimaPrimeiraContribuicaoEmAbertoRecebe429() throws Exception {
        String token = token(novoUsuario(true));
        for (int i = 0; i < 10; i++) {
            sugerir(token, corpo(termoNovo(), "Sentido")).andExpect(status().isCreated());
        }
        String term = termoNovo();
        sugerir(token, corpo(term, "Sentido")).andExpect(status().isTooManyRequests());
        assertTrue(contributionRepository.findWord(term.toLowerCase()).isEmpty());
    }

    @Test
    void falhaNoEmailNaoDesfazASugestao() throws Exception {
        User user = novoUsuario(true);
        String term = termoNovo();
        emails.failContributionEmails(true);
        try {
            sugerir(token(user), corpo(term, "Sentido")).andExpect(status().isCreated());
        } finally {
            emails.failContributionEmails(false);
        }
        assertEquals("1", palavraNoBanco(term.toLowerCase()).get("pendingCount").n());
        assertTrue(emails.contributionsReceivedFor(user.getEmail()).isEmpty());
    }

    // ---------- Validação ----------

    @Test
    void dadosInvalidosRetornam400() throws Exception {
        String token = token(novoUsuario(true));
        String ok = termoNovo();
        String[] invalidos = {
                corpo("3D", "Sentido"),                                   // não começa com letra
                corpo("palavra!", "Sentido"),                             // símbolo
                corpo("um dois tres quatro cinco seis", "Sentido"),       // mais de 5 palavras
                corpo("a".repeat(61), "Sentido"),                         // termo longo
                corpo(ok, "ab"),                                          // título curto
                "{\"term\": \"" + ok + "\", \"title\": \"Sentido\", \"explanation\": \"curta\", \"mode\": \"RECORDING_REQUEST\"}",
                "{\"term\": \"" + ok + "\", \"title\": \"Sentido\", \"explanation\": \"Explicação válida aqui.\"}", // sem modo
                "{\"title\": \"Sentido\", \"explanation\": \"Explicação válida aqui.\", \"mode\": \"RECORDING_REQUEST\"}", // sem termo
                corpo(ok, "Sentido").replace("RECORDING_REQUEST", "VIDEO_UPLOAD") // vídeo: fase 4
        };
        for (String json : invalidos) {
            sugerir(token, json).andExpect(status().isBadRequest());
        }
        assertTrue(contributionRepository.findWord(ok.toLowerCase()).isEmpty());
    }

    @Test
    void camposDeControleEnviadosPeloClienteSaoIgnorados() throws Exception {
        User user = novoUsuario(true);
        String term = termoNovo();
        String json = corpo(term, "Sentido").replaceFirst("\\{",
                "{\"status\": \"APPROVED\", \"source\": \"EQUIPE\", \"type\": \"NEW_SENSE\", "
                        + "\"submittedBy\": \"outro\", \"senseId\": \"s1\", ");
        String body = sugerir(token(user), json).andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.type").value("NEW_WORD"))
                .andReturn().getResponse().getContentAsString();
        String senseId = JsonPath.read(body, "$.senseId");
        assertFalse("s1".equals(senseId));

        Map<String, AttributeValue> sense = palavraNoBanco(term.toLowerCase()).get("senses").m().get(senseId).m();
        assertEquals("COLABORADOR", sense.get("source").s());
        assertEquals(user.getUserId(), sense.get("contribution").m().get("submittedBy").s());
    }

    // ---------- Minhas contribuições ----------

    @Test
    void minhasContribuicoesListaDaMaisRecenteParaAMaisAntiga() throws Exception {
        User user = novoUsuario(true);
        String token = token(user);
        String primeiro = termoNovo();
        String segundo = termoNovo();
        sugerir(token, corpo(primeiro, "Sentido um")).andExpect(status().isCreated());
        sugerir(token, corpo(segundo, "Sentido dois")).andExpect(status().isCreated());
        // Contribuição de outra pessoa não aparece.
        sugerir(token(novoUsuario(true)), corpo(termoNovo(), "De outra pessoa")).andExpect(status().isCreated());

        String body = mockMvc.perform(get("/api/contributions/mine").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[*].wordId", contains(segundo.toLowerCase(), primeiro.toLowerCase())))
                .andExpect(jsonPath("$.items[0].term").value(segundo))
                .andExpect(jsonPath("$.items[0].title").value("Sentido dois"))
                .andExpect(jsonPath("$.items[0].type").value("NEW_WORD"))
                .andExpect(jsonPath("$.items[0].mode").value("RECORDING_REQUEST"))
                .andExpect(jsonPath("$.items[0].status").value("PENDING"))
                .andExpect(jsonPath("$.items[0].submittedAt").isNotEmpty())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        for (String proibido : new String[]{"reviewedBy", "submittedBy", "contactEmail", "videoKey", "passwordHash"}) {
            assertFalse(body.contains(proibido), "campo proibido em minhas contribuições: " + proibido);
        }

        // A lista de referências fica no usuário, na ordem de envio.
        User salvo = userRepository.findById(user.getUserId()).orElseThrow();
        assertEquals(2, salvo.getContributions().size());
        assertEquals(primeiro.toLowerCase(), salvo.getContributions().get(0).getWordId());
        assertNull(JsonPath.<List<Object>>read(body, "$.items[*].reviewNote").stream().findAny().orElse(null));
    }

    @Test
    void quemNuncaContribuiuRecebeListaVazia() throws Exception {
        mockMvc.perform(get("/api/contributions/mine")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token(novoUsuario(true))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isEmpty());
    }
}

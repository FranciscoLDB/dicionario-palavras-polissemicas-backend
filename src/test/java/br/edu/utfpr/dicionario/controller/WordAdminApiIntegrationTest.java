package br.edu.utfpr.dicionario.controller;

import br.edu.utfpr.dicionario.DynamoDbIntegrationTest;
import br.edu.utfpr.dicionario.model.Role;
import br.edu.utfpr.dicionario.model.User;
import br.edu.utfpr.dicionario.model.UserStatus;
import br.edu.utfpr.dicionario.repository.ContributionRepository;
import br.edu.utfpr.dicionario.repository.TablesInitializer;
import br.edu.utfpr.dicionario.repository.UserRepository;
import br.edu.utfpr.dicionario.service.MasterSeedService;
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

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Fase 3 de specs/contribuicoes.md: cadastro direto de palavras e sentidos pela equipe. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class WordAdminApiIntegrationTest extends DynamoDbIntegrationTest {

    private static final String PASSWORD = "SenhaForte123";
    private static final String VIDEO = "https://youtu.be/abc123DEF45";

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
    private PasswordEncoder passwordEncoder;
    @Autowired
    private DynamoDbClient dynamoDbClient;
    @Value("${app.dynamodb.words-table}")
    private String wordsTable;

    private final Random random = new Random();
    private final List<String> criadas = new CopyOnWriteArrayList<>();
    private String passwordHash;
    private String adminToken;
    /** Excluir palavra ou sentido é só do MASTER (o mesmo dos outros testes; o banco é compartilhado). */
    private String masterToken;
    private User admin;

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
        user.setEmail(role.name().toLowerCase() + "-" + user.getUserId() + "@teste.local");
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

    private String termoNovo() {
        StringBuilder sb = new StringBuilder("Cad");
        for (int i = 0; i < 10; i++) {
            sb.append((char) ('a' + random.nextInt(26)));
        }
        String term = sb.toString();
        criadas.add(term.toLowerCase());
        return term;
    }

    private ResultActions como(String token, MockHttpServletRequestBuilder request) throws Exception {
        return mockMvc.perform(request.header(HttpHeaders.AUTHORIZATION, "Bearer " + token));
    }

    private ResultActions json(String token, MockHttpServletRequestBuilder request, String body) throws Exception {
        return como(token, request.contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private static String sentido(String title, String extra) {
        return "\"title\": \"" + title + "\", \"explanation\": \"Explicação simples do sentido.\""
                + (extra.isEmpty() ? "" : ", " + extra);
    }

    /** Cria a palavra com um sentido e devolve o corpo da resposta. */
    private String criar(String term, String title) throws Exception {
        return json(adminToken, post("/api/admin/words"),
                "{\"term\": \"" + term + "\", " + sentido(title, "\"youtubeVideo\": \"" + VIDEO + "\"") + "}")
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    private long versao(String wordId) throws Exception {
        String body = como(adminToken, get("/api/admin/words/" + wordId)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return ((Number) JsonPath.read(body, "$.version")).longValue();
    }

    private String sugerir(String term) throws Exception {
        User autor = novoUsuario(Role.USER);
        String body = json(token(autor), post("/api/contributions"),
                "{\"term\": \"" + term + "\", " + sentido("Sugestão", "\"mode\": \"RECORDING_REQUEST\"") + "}")
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.senseId");
    }

    // ---------- Permissão ----------

    @Test
    void usuarioComumNaoCadastra() throws Exception {
        String userToken = token(novoUsuario(Role.USER));
        String term = termoNovo();
        json(userToken, post("/api/admin/words"),
                "{\"term\": \"" + term + "\", " + sentido("Sentido", "\"youtubeVideo\": \"" + VIDEO + "\"") + "}")
                .andExpect(status().isForbidden());
        assertTrue(contributionRepository.findWord(term.toLowerCase()).isEmpty());

        criar(term, "Sentido");
        String wordId = term.toLowerCase();
        long v = versao(wordId);
        json(userToken, post("/api/admin/words/" + wordId + "/senses"),
                "{\"version\": " + v + ", " + sentido("Outro", "\"youtubeVideo\": \"" + VIDEO + "\"") + "}")
                .andExpect(status().isForbidden());
        json(userToken, patch("/api/admin/words/" + wordId), "{\"version\": " + v + ", \"term\": \"" + term + "\"}")
                .andExpect(status().isForbidden());
        como(userToken, delete("/api/admin/words/" + wordId).param("version", Long.toString(v)))
                .andExpect(status().isForbidden());
        assertEquals(v, versao(wordId));
    }

    // ---------- Criar palavra ----------

    @Test
    void criarPalavraPublicaNaHora() throws Exception {
        String term = termoNovo();
        String wordId = term.toLowerCase();
        json(adminToken, post("/api/admin/words"),
                "{\"term\": \"" + term + "\", " + sentido("Primeiro sentido",
                        "\"example\": \"Frase.\", \"category\": \"Cotidiano\", "
                                + "\"youtubeVideo\": \"" + VIDEO + "\", \"source\": \"INES\", "
                                + "\"imageKey\": \"https://placehold.co/10x10.png\"") + "}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.wordId").value(wordId))
                .andExpect(jsonPath("$.publishedCount").value(1))
                .andExpect(jsonPath("$.pendingCount").value(0))
                .andExpect(jsonPath("$.version").value(1))
                .andExpect(jsonPath("$.senses[0].status").value("APPROVED"))
                .andExpect(jsonPath("$.senses[0].source").value("INES"))
                .andExpect(jsonPath("$.senses[0].category").value("Cotidiano"))
                .andExpect(jsonPath("$.senses[0].order").value(1))
                .andExpect(jsonPath("$.senses[0].youtubeVideoId").value("abc123DEF45"))
                .andExpect(jsonPath("$.senses[0].reviewedBy").value(admin.getUserId()))
                .andExpect(jsonPath("$.senses[0].contribution").doesNotExist());

        mockMvc.perform(get("/api/words/" + wordId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.senses[0].title").value("Primeiro sentido"))
                .andExpect(jsonPath("$.senses[0].category").value("Cotidiano"))
                .andExpect(jsonPath("$.senses[0].imageUrl").value("https://placehold.co/10x10.png"));
        mockMvc.perform(get("/api/words").param("letter", "c"))
                .andExpect(jsonPath("$.items[*].wordId", hasItem(wordId)));
    }

    @Test
    void criarPalavraValidaOsDados() throws Exception {
        String term = termoNovo();
        String[] invalidos = {
                "{\"term\": \"" + term + "\", " + sentido("Sentido", "") + "}",                     // sem vídeo
                "{\"term\": \"" + term + "\", " + sentido("Sentido", "\"youtubeVideo\": \"https://vimeo.com/1\"") + "}",
                "{\"term\": \"3D\", " + sentido("Sentido", "\"youtubeVideo\": \"" + VIDEO + "\"") + "}",
                "{\"term\": \"" + term + "\", " + sentido("ab", "\"youtubeVideo\": \"" + VIDEO + "\"") + "}",
                "{\"term\": \"" + term + "\", " + sentido("Sentido",
                        "\"youtubeVideo\": \"" + VIDEO + "\", \"source\": \"COLABORADOR\"") + "}",
                "{\"term\": \"" + term + "\", " + sentido("Sentido",
                        "\"youtubeVideo\": \"" + VIDEO + "\", \"order\": 0") + "}",
                "{\"term\": \"" + term + "\", " + sentido("Sentido",
                        "\"youtubeVideo\": \"" + VIDEO + "\", \"category\": \"" + "x".repeat(51) + "\"") + "}"
        };
        for (String body : invalidos) {
            json(adminToken, post("/api/admin/words"), body).andExpect(status().isBadRequest());
        }
        assertTrue(contributionRepository.findWord(term.toLowerCase()).isEmpty());
    }

    @Test
    void criarPalavraQueJaExisteRetorna409() throws Exception {
        String term = termoNovo();
        criar(term, "Sentido");
        json(adminToken, post("/api/admin/words"),
                "{\"term\": \"" + term.toUpperCase() + "\", " + sentido("Outro", "\"youtubeVideo\": \"" + VIDEO + "\"") + "}")
                .andExpect(status().isConflict());

        // Também quando a palavra só existe por causa de uma sugestão pendente.
        String sugerida = termoNovo();
        sugerir(sugerida);
        json(adminToken, post("/api/admin/words"),
                "{\"term\": \"" + sugerida + "\", " + sentido("Sentido", "\"youtubeVideo\": \"" + VIDEO + "\"") + "}")
                .andExpect(status().isConflict());
    }

    // ---------- Sentidos ----------

    @Test
    void acrescentarSentidoEntraNoFimEPublica() throws Exception {
        String term = termoNovo();
        String wordId = term.toLowerCase();
        criar(term, "Primeiro");

        json(adminToken, post("/api/admin/words/" + wordId + "/senses"),
                "{\"version\": " + versao(wordId) + ", " + sentido("Segundo", "\"youtubeVideo\": \"abc123DEF45\"") + "}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.publishedCount").value(2))
                .andExpect(jsonPath("$.version").value(2))
                .andExpect(jsonPath("$.senses[*].title", contains("Primeiro", "Segundo")))
                .andExpect(jsonPath("$.senses[1].order").value(2))
                .andExpect(jsonPath("$.senses[1].source").value("EQUIPE"));

        mockMvc.perform(get("/api/words/" + wordId))
                .andExpect(jsonPath("$.senses[*].title", contains("Primeiro", "Segundo")));
    }

    @Test
    void acrescentarSentidoExigeVersaoAtualEVideo() throws Exception {
        String term = termoNovo();
        String wordId = term.toLowerCase();
        criar(term, "Primeiro");
        long v = versao(wordId);

        json(adminToken, post("/api/admin/words/" + wordId + "/senses"),
                "{" + sentido("Sem versão", "\"youtubeVideo\": \"" + VIDEO + "\"") + "}")
                .andExpect(status().isBadRequest());
        json(adminToken, post("/api/admin/words/" + wordId + "/senses"),
                "{\"version\": " + v + ", " + sentido("Sem vídeo", "") + "}")
                .andExpect(status().isBadRequest());
        json(adminToken, post("/api/admin/words/" + wordId + "/senses"),
                "{\"version\": " + (v + 5) + ", " + sentido("Versão errada", "\"youtubeVideo\": \"" + VIDEO + "\"") + "}")
                .andExpect(status().isConflict());
        json(adminToken, post("/api/admin/words/nao-existe-" + UUID.randomUUID() + "/senses"),
                "{\"version\": 1, " + sentido("Sentido", "\"youtubeVideo\": \"" + VIDEO + "\"") + "}")
                .andExpect(status().isNotFound());
        assertEquals(v, versao(wordId));
    }

    @Test
    void editarSentidoTrocaOConteudoEMantemStatusEContribuicao() throws Exception {
        String term = termoNovo();
        String wordId = term.toLowerCase();
        String senseId = sugerir(term);
        // Aprova a sugestão pela moderação para ter um sentido aprovado com dados de contribuição.
        json(adminToken, post("/api/admin/words/" + wordId + "/senses/" + senseId + "/approve"),
                "{\"version\": " + versao(wordId) + ", \"youtubeVideo\": \"" + VIDEO + "\", \"imageKey\": \"https://placehold.co/20x20.png\"}")
                .andExpect(status().isOk());

        json(adminToken, put("/api/admin/words/" + wordId + "/senses/" + senseId),
                "{\"version\": " + versao(wordId) + ", " + sentido("Título novo",
                        "\"youtubeVideo\": \"https://www.youtube.com/watch?v=zzz123ZZZ99\", \"order\": 5") + "}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.senses[0].title").value("Título novo"))
                .andExpect(jsonPath("$.senses[0].youtubeVideoId").value("zzz123ZZZ99"))
                .andExpect(jsonPath("$.senses[0].order").value(5))
                .andExpect(jsonPath("$.senses[0].status").value("APPROVED"))
                .andExpect(jsonPath("$.senses[0].source").value("COLABORADOR"))
                // PUT substitui: o exemplo e a imagem não enviados foram apagados
                .andExpect(jsonPath("$.senses[0].example").doesNotExist())
                .andExpect(jsonPath("$.senses[0].imageKey").doesNotExist())
                .andExpect(jsonPath("$.senses[0].contribution.type").value("NEW_WORD"))
                .andExpect(jsonPath("$.publishedCount").value(1));

        // Sentido aprovado não pode perder o vídeo.
        json(adminToken, put("/api/admin/words/" + wordId + "/senses/" + senseId),
                "{\"version\": " + versao(wordId) + ", " + sentido("Sem vídeo", "") + "}")
                .andExpect(status().isBadRequest());
        json(adminToken, put("/api/admin/words/" + wordId + "/senses/nao-existe"),
                "{\"version\": " + versao(wordId) + ", " + sentido("X x x", "\"youtubeVideo\": \"" + VIDEO + "\"") + "}")
                .andExpect(status().isNotFound());

        // "Minhas contribuições" do autor mostra o título editado.
        Map<String, AttributeValue> sense = contributionRepository.findWord(wordId).orElseThrow()
                .get("senses").m().get(senseId).m();
        assertTrue(sense.containsKey("contribution"));
        assertTrue(sense.containsKey("reviewedBy"));
    }

    @Test
    void editarSentidoPendenteNaoPrecisaDeVideoENaoPublica() throws Exception {
        String term = termoNovo();
        String wordId = term.toLowerCase();
        String senseId = sugerir(term);
        json(adminToken, put("/api/admin/words/" + wordId + "/senses/" + senseId),
                "{\"version\": " + versao(wordId) + ", " + sentido("Texto revisado", "") + "}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.senses[0].status").value("PENDING"))
                .andExpect(jsonPath("$.pendingCount").value(1))
                .andExpect(jsonPath("$.publishedCount").value(0));
        assertEquals("PENDING", contributionRepository.findWord(wordId).orElseThrow().get("moderationQueue").s());
        mockMvc.perform(get("/api/words/" + wordId)).andExpect(status().isNotFound());
    }

    @Test
    void removerSentidoAjustaContadoresEAFila() throws Exception {
        String term = termoNovo();
        String wordId = term.toLowerCase();
        criar(term, "Publicado");
        String pendente = sugerir(term);
        assertEquals("PENDING", contributionRepository.findWord(wordId).orElseThrow().get("moderationQueue").s());

        como(masterToken, delete("/api/admin/words/" + wordId + "/senses/" + pendente)
                .param("version", Long.toString(versao(wordId))))
                .andExpect(status().isNoContent());

        Map<String, AttributeValue> word = contributionRepository.findWord(wordId).orElseThrow();
        assertEquals("1", word.get("publishedCount").n());
        assertEquals("0", word.get("pendingCount").n());
        assertFalse(word.containsKey("moderationQueue"), "sem pendência, a palavra sai da fila");
        assertEquals(1, word.get("senses").m().size());

        como(masterToken, delete("/api/admin/words/" + wordId + "/senses/" + pendente)
                .param("version", Long.toString(versao(wordId))))
                .andExpect(status().isNotFound());
        como(masterToken, delete("/api/admin/words/" + wordId + "/senses/" + pendente))
                .andExpect(status().isBadRequest());
    }

    @Test
    void removerOUltimoSentidoRemoveAPalavra() throws Exception {
        String term = termoNovo();
        String wordId = term.toLowerCase();
        String body = criar(term, "Único");
        String senseId = JsonPath.read(body, "$.senses[0].senseId");

        como(masterToken, delete("/api/admin/words/" + wordId + "/senses/" + senseId)
                .param("version", Long.toString(versao(wordId))))
                .andExpect(status().isNoContent());
        assertTrue(contributionRepository.findWord(wordId).isEmpty());
        mockMvc.perform(get("/api/words/" + wordId)).andExpect(status().isNotFound());
    }

    @Test
    void soOMasterExcluiSentidoEPalavra() throws Exception {
        String term = termoNovo();
        String wordId = term.toLowerCase();
        String senseId = JsonPath.read(criar(term, "Publicado"), "$.senses[0].senseId");
        long v = versao(wordId);

        como(adminToken, delete("/api/admin/words/" + wordId + "/senses/" + senseId)
                .param("version", Long.toString(v)))
                .andExpect(status().isForbidden());
        como(adminToken, delete("/api/admin/words/" + wordId).param("version", Long.toString(v)))
                .andExpect(status().isForbidden());
        assertEquals(v, versao(wordId));
    }

    @Test
    void masterExcluiSentidoEmGravacao() throws Exception {
        String term = termoNovo();
        String wordId = term.toLowerCase();
        criar(term, "Publicado");
        String gravando = sugerir(term);
        json(adminToken, post("/api/admin/words/" + wordId + "/senses/" + gravando + "/start-recording"),
                "{\"version\": " + versao(wordId) + "}")
                .andExpect(status().isOk());

        como(masterToken, delete("/api/admin/words/" + wordId + "/senses/" + gravando)
                .param("version", Long.toString(versao(wordId))))
                .andExpect(status().isNoContent());

        Map<String, AttributeValue> word = contributionRepository.findWord(wordId).orElseThrow();
        assertEquals(1, word.get("senses").m().size());
        assertEquals("0", word.get("pendingCount").n());
        assertFalse(word.containsKey("moderationQueue"));
    }

    // ---------- Grafia e remoção da palavra ----------

    @Test
    void corrigirGrafiaSoSeONormalizadoContinuaIgual() throws Exception {
        String sufixo = termoNovo().substring(3);
        String wordId = "acao" + sufixo;
        criadas.add(wordId);
        criar("Acao" + sufixo, "Sentido");

        json(adminToken, patch("/api/admin/words/" + wordId),
                "{\"version\": " + versao(wordId) + ", \"term\": \"Ação" + sufixo + "\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.term").value("Ação" + sufixo))
                .andExpect(jsonPath("$.version").value(2));
        mockMvc.perform(get("/api/words/" + wordId)).andExpect(jsonPath("$.term").value("Ação" + sufixo));

        json(adminToken, patch("/api/admin/words/" + wordId),
                "{\"version\": " + versao(wordId) + ", \"term\": \"Outra" + sufixo + "\"}")
                .andExpect(status().isBadRequest());
        json(adminToken, patch("/api/admin/words/" + wordId),
                "{\"version\": 1, \"term\": \"Acao" + sufixo + "\"}")
                .andExpect(status().isConflict());
    }

    @Test
    void removerPalavraSoSemSugestaoEmAberto() throws Exception {
        String term = termoNovo();
        String wordId = term.toLowerCase();
        criar(term, "Publicado");
        String pendente = sugerir(term);

        como(masterToken, delete("/api/admin/words/" + wordId).param("version", Long.toString(versao(wordId))))
                .andExpect(status().isConflict());

        json(adminToken, post("/api/admin/words/" + wordId + "/senses/" + pendente + "/reject"),
                "{\"version\": " + versao(wordId) + ", \"reviewNote\": \"Fora do escopo.\"}")
                .andExpect(status().isOk());
        long v = versao(wordId);
        como(masterToken, delete("/api/admin/words/" + wordId).param("version", Long.toString(v - 1)))
                .andExpect(status().isConflict());
        como(masterToken, delete("/api/admin/words/" + wordId).param("version", Long.toString(v)))
                .andExpect(status().isNoContent());

        assertTrue(contributionRepository.findWord(wordId).isEmpty());
        mockMvc.perform(get("/api/words/" + wordId)).andExpect(status().isNotFound());
        mockMvc.perform(get("/api/words").param("letter", "c"))
                .andExpect(jsonPath("$.items[*].wordId", not(hasItem(wordId))));
    }
}

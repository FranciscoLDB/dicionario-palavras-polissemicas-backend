package br.edu.utfpr.dicionario.controller;

import br.edu.utfpr.dicionario.DynamoDbIntegrationTest;
import br.edu.utfpr.dicionario.RecordingEmailSender;
import br.edu.utfpr.dicionario.model.Role;
import br.edu.utfpr.dicionario.model.User;
import br.edu.utfpr.dicionario.model.UserStatus;
import br.edu.utfpr.dicionario.repository.ContributionRepository;
import br.edu.utfpr.dicionario.repository.TablesInitializer;
import br.edu.utfpr.dicionario.repository.UserRepository;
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

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.hamcrest.Matchers.contains;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Fase 2 de specs/contribuicoes.md: fila de moderação e decisões. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ModerationApiIntegrationTest extends DynamoDbIntegrationTest {

    private static final String PASSWORD = "SenhaForte123";
    private static final String VIDEO = "https://youtu.be/abc123DEF45";

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private TablesInitializer tablesInitializer;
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
    /** Palavras criadas aqui; removidas no fim porque o banco de teste é compartilhado. */
    private final List<String> criadas = new CopyOnWriteArrayList<>();
    private String passwordHash;
    private String adminToken;
    private User admin;

    @BeforeAll
    void preparar() throws Exception {
        tablesInitializer.createIfMissing();
        passwordHash = passwordEncoder.encode(PASSWORD);
        admin = novoUsuario(Role.ADMIN);
        adminToken = token(admin);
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
        StringBuilder sb = new StringBuilder("Moder");
        for (int i = 0; i < 10; i++) {
            sb.append((char) ('a' + random.nextInt(26)));
        }
        return sb.toString();
    }

    /** Uma sugestão feita por um colaborador novo. */
    private record Sugestao(User autor, String autorToken, String term, String wordId, String senseId) {
    }

    private Sugestao sugerir(String term, String title) throws Exception {
        User autor = novoUsuario(Role.USER);
        return sugerir(autor, token(autor), term, title);
    }

    private Sugestao sugerir(User autor, String autorToken, String term, String title) throws Exception {
        String json = """
                {"term": "%s", "title": "%s", "explanation": "Explicação simples do sentido sugerido.",
                 "example": "Frase de exemplo.", "mode": "RECORDING_REQUEST"}
                """.formatted(term, title);
        String body = mockMvc.perform(post("/api/contributions").contentType(MediaType.APPLICATION_JSON)
                        .content(json).header(HttpHeaders.AUTHORIZATION, "Bearer " + autorToken))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        String wordId = JsonPath.read(body, "$.wordId");
        if (!criadas.contains(wordId)) {
            criadas.add(wordId);
        }
        return new Sugestao(autor, autorToken, term, wordId, JsonPath.read(body, "$.senseId"));
    }

    private ResultActions comoAdmin(org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder request)
            throws Exception {
        return mockMvc.perform(request.header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken));
    }

    private long versao(String wordId) throws Exception {
        String body = comoAdmin(get("/api/admin/words/" + wordId)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return ((Number) JsonPath.read(body, "$.version")).longValue();
    }

    private ResultActions acao(String token, Sugestao s, String acao, String json) throws Exception {
        return mockMvc.perform(post("/api/admin/words/" + s.wordId() + "/senses/" + s.senseId() + "/" + acao)
                .contentType(MediaType.APPLICATION_JSON).content(json)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token));
    }

    private ResultActions aprovar(Sugestao s) throws Exception {
        return acao(adminToken, s, "approve",
                "{\"version\": " + versao(s.wordId()) + ", \"youtubeVideo\": \"" + VIDEO + "\"}");
    }

    private ResultActions rejeitar(Sugestao s, String motivo) throws Exception {
        return acao(adminToken, s, "reject",
                "{\"version\": " + versao(s.wordId()) + ", \"reviewNote\": \"" + motivo + "\"}");
    }

    private ResultActions marcarParaGravacao(Sugestao s) throws Exception {
        return acao(adminToken, s, "start-recording", "{\"version\": " + versao(s.wordId()) + "}");
    }

    /** Percorre a fila inteira, de 2 em 2, e devolve os wordIds na ordem. */
    private List<String> filaCompleta() throws Exception {
        List<String> ids = new ArrayList<>();
        String cursor = null;
        do {
            var request = get("/api/admin/moderation").param("limit", "2");
            if (cursor != null) {
                request.param("cursor", cursor);
            }
            String body = comoAdmin(request).andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
            ids.addAll(JsonPath.<List<String>>read(body, "$.items[*].wordId"));
            cursor = JsonPath.read(body, "$.nextCursor");
        } while (cursor != null);
        return ids;
    }

    private Map<String, AttributeValue> palavraNoBanco(String wordId) {
        return contributionRepository.findWord(wordId).orElseThrow();
    }

    // ---------- Quem pode moderar ----------

    @Test
    void rotasDeModeracaoExigemPerfilDeAdmin() throws Exception {
        Sugestao s = sugerir(termoNovo(), "Sentido");
        String corpo = "{\"version\": 1, \"youtubeVideo\": \"" + VIDEO + "\", \"reviewNote\": \"motivo qualquer\"}";

        mockMvc.perform(get("/api/admin/moderation")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/admin/moderation").header(HttpHeaders.AUTHORIZATION, "Bearer " + s.autorToken()))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/admin/words/" + s.wordId()).header(HttpHeaders.AUTHORIZATION, "Bearer " + s.autorToken()))
                .andExpect(status().isForbidden());
        for (String a : new String[]{"start-recording", "approve", "reject"}) {
            acao(s.autorToken(), s, a, corpo).andExpect(status().isForbidden());
        }
        assertEquals("PENDING", palavraNoBanco(s.wordId()).get("senses").m().get(s.senseId()).m().get("status").s());
    }

    @Test
    void adminBloqueadoPerdeOAcessoMesmoComTokenValido() throws Exception {
        User outroAdmin = novoUsuario(Role.ADMIN);
        String token = token(outroAdmin);
        mockMvc.perform(get("/api/admin/moderation").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk());

        userRepository.updateRoleAndStatus(outroAdmin.getUserId(), Role.ADMIN, UserStatus.BLOCKED);
        mockMvc.perform(get("/api/admin/moderation").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isForbidden());
    }

    // ---------- Fila e detalhe ----------

    @Test
    void filaListaAPalavraComPendenciaAteAUltimaDecisao() throws Exception {
        Sugestao a = sugerir(termoNovo(), "Sentido A");
        Sugestao b = sugerir(a.term(), "Sentido B");

        List<String> fila = filaCompleta();
        assertTrue(fila.contains(a.wordId()));
        assertEquals(fila.size(), new HashSet<>(fila).size(), "a paginação não pode repetir palavras");

        comoAdmin(get("/api/admin/moderation").param("limit", "50"))
                .andExpect(jsonPath("$.items[?(@.wordId == '" + a.wordId() + "')].pendingCount", contains(2)))
                .andExpect(jsonPath("$.items[?(@.wordId == '" + a.wordId() + "')].term", contains(a.term())));

        rejeitar(a, "Sentido repetido.").andExpect(status().isOk())
                .andExpect(jsonPath("$.pendingCount").value(1));
        assertTrue(filaCompleta().contains(a.wordId()), "ainda há um sentido em aberto");

        rejeitar(b, "Sentido repetido.").andExpect(status().isOk())
                .andExpect(jsonPath("$.pendingCount").value(0));
        assertFalse(filaCompleta().contains(a.wordId()));
        assertFalse(palavraNoBanco(a.wordId()).containsKey("moderationQueue"));
    }

    @Test
    void filaRecusaLimiteECursorInvalidos() throws Exception {
        comoAdmin(get("/api/admin/moderation").param("limit", "0")).andExpect(status().isBadRequest());
        comoAdmin(get("/api/admin/moderation").param("limit", "51")).andExpect(status().isBadRequest());
        comoAdmin(get("/api/admin/moderation").param("cursor", "nao-e-um-cursor")).andExpect(status().isBadRequest());
    }

    private int[] resumo() throws Exception {
        String body = comoAdmin(get("/api/admin/moderation/summary")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        return new int[]{JsonPath.read(body, "$.pending"), JsonPath.read(body, "$.inRecording"),
                JsonPath.read(body, "$.approved"), JsonPath.read(body, "$.rejected")};
    }

    /** Percorre a lista inteira de um status, de 2 em 2, e devolve os senseIds na ordem. */
    private List<String> sentidosCom(String situacao) throws Exception {
        List<String> ids = new ArrayList<>();
        String cursor = null;
        do {
            var request = get("/api/admin/moderation/senses").param("status", situacao).param("limit", "2");
            if (cursor != null) {
                request.param("cursor", cursor);
            }
            String body = comoAdmin(request).andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
            ids.addAll(JsonPath.<List<String>>read(body, "$.items[*].senseId"));
            cursor = JsonPath.read(body, "$.nextCursor");
        } while (cursor != null);
        return ids;
    }

    @Test
    void abasSeparamOsSentidosSugeridosPorStatus() throws Exception {
        int[] antes = resumo();
        Sugestao primeira = sugerir(termoNovo(), "Sentido aberto antigo");
        Sugestao gravacao = sugerir(termoNovo(), "Sentido em gravação");
        Sugestao aprovada = sugerir(termoNovo(), "Sentido aprovado");
        Sugestao rejeitada = sugerir(termoNovo(), "Sentido rejeitado");
        Sugestao ultima = sugerir(termoNovo(), "Sentido aberto novo");

        assertEquals(antes[0] + 5, resumo()[0]);

        marcarParaGravacao(gravacao).andExpect(status().isOk());
        aprovar(aprovada).andExpect(status().isOk());
        rejeitar(rejeitada, "Sentido repetido.").andExpect(status().isOk());

        int[] depois = resumo();
        assertEquals(antes[0] + 2, depois[0]);
        assertEquals(antes[1] + 1, depois[1]);
        assertEquals(antes[2] + 1, depois[2]);
        assertEquals(antes[3] + 1, depois[3]);

        List<String> pendentes = sentidosCom("PENDING");
        assertTrue(pendentes.indexOf(primeira.senseId()) >= 0);
        assertTrue(pendentes.indexOf(primeira.senseId()) < pendentes.indexOf(ultima.senseId()),
                "pendentes vêm do envio mais antigo para o mais novo");
        assertEquals(pendentes.size(), new HashSet<>(pendentes).size(), "a paginação não pode repetir sentidos");
        assertFalse(pendentes.contains(gravacao.senseId()));

        assertTrue(sentidosCom("in_recording").contains(gravacao.senseId()));
        List<String> aprovados = sentidosCom("APPROVED");
        assertTrue(aprovados.contains(aprovada.senseId()));
        assertFalse(aprovados.contains(rejeitada.senseId()));
        assertTrue(sentidosCom("REJECTED").contains(rejeitada.senseId()));

        comoAdmin(get("/api/admin/moderation/senses").param("status", "REJECTED").param("limit", "50"))
                .andExpect(jsonPath("$.items[?(@.senseId == '" + rejeitada.senseId() + "')].term",
                        contains(rejeitada.term())))
                .andExpect(jsonPath("$.items[?(@.senseId == '" + rejeitada.senseId() + "')].submitterName",
                        contains(rejeitada.autor().getName())))
                .andExpect(jsonPath("$.items[?(@.senseId == '" + rejeitada.senseId() + "')].status",
                        contains("REJECTED")));
    }

    @Test
    void publicadasIncluemSentidosSemSugestao() throws Exception {
        int publicadosAntes = resumo()[2];
        String term = termoNovo();
        String body = comoAdmin(post("/api/admin/words").contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"term": "%s", "title": "Cadastro da equipe",
                                 "explanation": "Sentido cadastrado direto, sem sugestão.",
                                 "youtubeVideo": "%s", "source": "INES"}
                                """.formatted(term, VIDEO)))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        String wordId = JsonPath.read(body, "$.wordId");
        String senseId = JsonPath.read(body, "$.senses[0].senseId");
        criadas.add(wordId);

        assertEquals(publicadosAntes + 1, resumo()[2]);
        assertTrue(sentidosCom("APPROVED").contains(senseId));
        comoAdmin(get("/api/admin/moderation/senses").param("status", "APPROVED").param("limit", "50"))
                .andExpect(status().isOk());
        List<String> todos = sentidosCom("APPROVED");
        assertEquals(todos.size(), new HashSet<>(todos).size(), "a paginação não pode repetir sentidos");

        // Sem quem sugeriu: a origem vem em source.
        String pagina = "";
        String cursor = null;
        do {
            var request = get("/api/admin/moderation/senses").param("status", "APPROVED").param("limit", "50");
            if (cursor != null) {
                request.param("cursor", cursor);
            }
            String b = comoAdmin(request).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
            if (JsonPath.<List<?>>read(b, "$.items[?(@.senseId == '" + senseId + "')]").size() == 1) {
                pagina = b;
            }
            cursor = JsonPath.read(b, "$.nextCursor");
        } while (cursor != null);
        assertEquals(List.of("INES"), JsonPath.read(pagina, "$.items[?(@.senseId == '" + senseId + "')].source"));
        assertEquals(java.util.Collections.singletonList(null),
                JsonPath.read(pagina, "$.items[?(@.senseId == '" + senseId + "')].submitterName"));
    }

    @Test
    void buscaFiltraPelaPalavraOuPeloNomeDoSentido() throws Exception {
        Sugestao s = sugerir(termoNovo(), "Pássaro azulado");
        aprovar(s).andExpect(status().isOk());

        // Pelo trecho da palavra, sem diferenciar maiúsculas.
        String porPalavra = comoAdmin(get("/api/admin/moderation/senses").param("status", "APPROVED")
                        .param("q", s.term().substring(0, 9).toUpperCase()).param("limit", "50"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertEquals(List.of(s.senseId()), JsonPath.read(porPalavra, "$.items[*].senseId"));

        // Pelo nome do sentido, sem acento.
        String porSentido = comoAdmin(get("/api/admin/moderation/senses").param("status", "APPROVED")
                        .param("q", "passaro azul").param("limit", "50"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertTrue(JsonPath.<List<String>>read(porSentido, "$.items[*].senseId").contains(s.senseId()));

        comoAdmin(get("/api/admin/moderation/senses").param("status", "APPROVED")
                        .param("q", "nada-parecido-com-isso"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items").isEmpty());
        comoAdmin(get("/api/admin/moderation/senses").param("status", "APPROVED").param("q", "x".repeat(81)))
                .andExpect(status().isBadRequest());
    }

    @Test
    void abasRecusamParametrosInvalidos() throws Exception {
        comoAdmin(get("/api/admin/moderation/senses")).andExpect(status().isBadRequest());
        comoAdmin(get("/api/admin/moderation/senses").param("status", "OUTRO")).andExpect(status().isBadRequest());
        comoAdmin(get("/api/admin/moderation/senses").param("status", "APPROVED").param("limit", "0"))
                .andExpect(status().isBadRequest());
        comoAdmin(get("/api/admin/moderation/senses").param("status", "APPROVED").param("cursor", "-1"))
                .andExpect(status().isBadRequest());
        Sugestao s = sugerir(termoNovo(), "Sentido");
        mockMvc.perform(get("/api/admin/moderation/summary").header(HttpHeaders.AUTHORIZATION, "Bearer " + s.autorToken()))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/admin/moderation/senses").param("status", "PENDING")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + s.autorToken()))
                .andExpect(status().isForbidden());
    }

    @Test
    void detalheMostraOSentidoPendenteComOsDadosDaContribuicao() throws Exception {
        Sugestao s = sugerir(termoNovo(), "Sentido para analisar");

        comoAdmin(get("/api/admin/words/" + s.wordId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.wordId").value(s.wordId()))
                .andExpect(jsonPath("$.term").value(s.term()))
                .andExpect(jsonPath("$.publishedCount").value(0))
                .andExpect(jsonPath("$.pendingCount").value(1))
                .andExpect(jsonPath("$.version").value(1))
                .andExpect(jsonPath("$.senses[0].senseId").value(s.senseId()))
                .andExpect(jsonPath("$.senses[0].status").value("PENDING"))
                .andExpect(jsonPath("$.senses[0].title").value("Sentido para analisar"))
                .andExpect(jsonPath("$.senses[0].contribution.submittedBy").value(s.autor().getUserId()))
                .andExpect(jsonPath("$.senses[0].contribution.submitterName").value(s.autor().getName()))
                .andExpect(jsonPath("$.senses[0].contribution.contactEmail").value(s.autor().getEmail()))
                .andExpect(jsonPath("$.senses[0].contribution.type").value("NEW_WORD"));

        comoAdmin(get("/api/admin/words/palavra-que-nao-existe")).andExpect(status().isNotFound());
    }

    // ---------- Decisões ----------

    @Test
    void marcarParaGravacaoMantemNaFilaEAvisaOColaborador() throws Exception {
        Sugestao s = sugerir(termoNovo(), "Sentido a gravar");

        marcarParaGravacao(s).andExpect(status().isOk())
                .andExpect(jsonPath("$.senses[0].status").value("IN_RECORDING"))
                .andExpect(jsonPath("$.senses[0].reviewedBy").value(admin.getUserId()))
                .andExpect(jsonPath("$.pendingCount").value(1))
                .andExpect(jsonPath("$.publishedCount").value(0))
                .andExpect(jsonPath("$.version").value(2));
        assertTrue(filaCompleta().contains(s.wordId()));
        assertEquals(List.of("IN_RECORDING | " + s.term() + " | Sentido a gravar"),
                emails.contributionStatusFor(s.autor().getEmail()));

        // Só vale a partir de PENDING.
        marcarParaGravacao(s).andExpect(status().isConflict());
        // Em gravação não pode ser rejeitado: segue para a aprovação (ou é excluído pelo MASTER).
        rejeitar(s, "Mudei de ideia.").andExpect(status().isConflict());
        // Continua fora do site público.
        mockMvc.perform(get("/api/words/" + s.wordId())).andExpect(status().isNotFound());
    }

    @Test
    void aprovarPublicaOSentidoComOVideoEAsCorrecoes() throws Exception {
        Sugestao s = sugerir(termoNovo(), "Titulo com erro");
        marcarParaGravacao(s).andExpect(status().isOk());

        String json = """
                {"version": %d, "youtubeVideo": "https://www.youtube.com/watch?v=abc123DEF45&t=10s",
                 "title": "Título corrigido", "explanation": "Explicação revisada pela equipe.",
                 "reviewNote": "Texto ajustado."}
                """.formatted(versao(s.wordId()));
        acao(adminToken, s, "approve", json).andExpect(status().isOk())
                .andExpect(jsonPath("$.publishedCount").value(1))
                .andExpect(jsonPath("$.pendingCount").value(0))
                .andExpect(jsonPath("$.senses[0].status").value("APPROVED"))
                .andExpect(jsonPath("$.senses[0].youtubeVideoId").value("abc123DEF45"))
                .andExpect(jsonPath("$.senses[0].title").value("Título corrigido"))
                .andExpect(jsonPath("$.senses[0].example").value("Frase de exemplo."))
                // o bloco de contribuição continua intacto depois da moderação
                .andExpect(jsonPath("$.senses[0].contribution.submittedBy").value(s.autor().getUserId()))
                .andExpect(jsonPath("$.senses[0].contribution.contactEmail").value(s.autor().getEmail()));

        // Agora aparece no site público, sem dados de moderação.
        String publico = mockMvc.perform(get("/api/words/" + s.wordId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.senses[0].title").value("Título corrigido"))
                .andExpect(jsonPath("$.senses[0].explanation").value("Explicação revisada pela equipe."))
                .andExpect(jsonPath("$.senses[0].youtubeVideoId").value("abc123DEF45"))
                .andExpect(jsonPath("$.senses[0].source").value("COLABORADOR"))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        for (String proibido : new String[]{"contribution", "reviewNote", "reviewedBy", "contactEmail"}) {
            assertFalse(publico.contains(proibido), "campo proibido no site público: " + proibido);
        }

        assertFalse(filaCompleta().contains(s.wordId()));
        assertFalse(palavraNoBanco(s.wordId()).containsKey("moderationQueue"));
        assertEquals(List.of("IN_RECORDING | " + s.term() + " | Titulo com erro",
                        "APPROVED | " + s.term() + " | Título corrigido | Texto ajustado."),
                emails.contributionStatusFor(s.autor().getEmail()));

        // "Minhas contribuições" reflete a decisão.
        mockMvc.perform(get("/api/contributions/mine").header(HttpHeaders.AUTHORIZATION, "Bearer " + s.autorToken()))
                .andExpect(jsonPath("$.items[0].status").value("APPROVED"))
                .andExpect(jsonPath("$.items[0].title").value("Título corrigido"))
                .andExpect(jsonPath("$.items[0].reviewedAt").isNotEmpty());

        // Decisão final: não dá para aprovar nem rejeitar de novo.
        aprovar(s).andExpect(status().isConflict());
        rejeitar(s, "Mudei de ideia.").andExpect(status().isConflict());
    }

    @Test
    void aprovarUmDeDoisSentidosMantemAPalavraNaFila() throws Exception {
        Sugestao a = sugerir(termoNovo(), "Sentido A");
        Sugestao b = sugerir(a.term(), "Sentido B");

        aprovar(a).andExpect(status().isOk())
                .andExpect(jsonPath("$.publishedCount").value(1))
                .andExpect(jsonPath("$.pendingCount").value(1));
        assertTrue(filaCompleta().contains(a.wordId()));
        // O público vê só o aprovado.
        mockMvc.perform(get("/api/words/" + a.wordId()))
                .andExpect(jsonPath("$.senses[*].title", contains("Sentido A")));
        assertEquals("PENDING", palavraNoBanco(b.wordId()).get("senses").m().get(b.senseId()).m().get("status").s());
    }

    @Test
    void aprovarExigeVideoDoYoutube() throws Exception {
        Sugestao s = sugerir(termoNovo(), "Sentido");
        long v = versao(s.wordId());
        acao(adminToken, s, "approve", "{\"version\": " + v + "}").andExpect(status().isBadRequest());
        acao(adminToken, s, "approve", "{\"version\": " + v + ", \"youtubeVideo\": \"https://vimeo.com/123\"}")
                .andExpect(status().isBadRequest());
        // Correção de texto fora do limite também barra.
        acao(adminToken, s, "approve",
                "{\"version\": " + v + ", \"youtubeVideo\": \"" + VIDEO + "\", \"title\": \"ab\"}")
                .andExpect(status().isBadRequest());
        assertEquals("PENDING", palavraNoBanco(s.wordId()).get("senses").m().get(s.senseId()).m().get("status").s());
        mockMvc.perform(get("/api/words/" + s.wordId())).andExpect(status().isNotFound());
    }

    @Test
    void rejeitarExigeMotivoEMostraParaOColaborador() throws Exception {
        Sugestao s = sugerir(termoNovo(), "Sentido recusado");
        long v = versao(s.wordId());
        acao(adminToken, s, "reject", "{\"version\": " + v + "}").andExpect(status().isBadRequest());
        acao(adminToken, s, "reject", "{\"version\": " + v + ", \"reviewNote\": \"  ab \"}")
                .andExpect(status().isBadRequest());

        rejeitar(s, "Já existe um sentido igual.").andExpect(status().isOk())
                .andExpect(jsonPath("$.senses[0].status").value("REJECTED"))
                .andExpect(jsonPath("$.senses[0].reviewNote").value("Já existe um sentido igual."))
                .andExpect(jsonPath("$.publishedCount").value(0))
                .andExpect(jsonPath("$.pendingCount").value(0));

        mockMvc.perform(get("/api/contributions/mine").header(HttpHeaders.AUTHORIZATION, "Bearer " + s.autorToken()))
                .andExpect(jsonPath("$.items[0].status").value("REJECTED"))
                .andExpect(jsonPath("$.items[0].reviewNote").value("Já existe um sentido igual."));
        assertEquals(List.of("REJECTED | " + s.term() + " | Sentido recusado | Já existe um sentido igual."),
                emails.contributionStatusFor(s.autor().getEmail()));
        mockMvc.perform(get("/api/words/" + s.wordId())).andExpect(status().isNotFound());
    }

    @Test
    void sugestaoRejeitadaLiberaOLimiteDoColaborador() throws Exception {
        User autor = novoUsuario(Role.USER);
        String autorToken = token(autor);
        Sugestao primeira = sugerir(autor, autorToken, termoNovo(), "Sentido");
        for (int i = 0; i < 9; i++) {
            sugerir(autor, autorToken, termoNovo(), "Sentido");
        }
        String corpo = "{\"term\": \"%s\", \"title\": \"Sentido\", \"explanation\": \"Explicação simples.\", "
                + "\"mode\": \"RECORDING_REQUEST\"}";
        mockMvc.perform(post("/api/contributions").contentType(MediaType.APPLICATION_JSON)
                        .content(corpo.formatted(termoNovo())).header(HttpHeaders.AUTHORIZATION, "Bearer " + autorToken))
                .andExpect(status().isTooManyRequests());

        rejeitar(primeira, "Fora do escopo.").andExpect(status().isOk());
        sugerir(autor, autorToken, termoNovo(), "Agora cabe");
    }

    // ---------- Versão e itens inexistentes ----------

    @Test
    void versaoAntigaOuAusenteERecusada() throws Exception {
        Sugestao s = sugerir(termoNovo(), "Sentido");
        long antiga = versao(s.wordId());
        // Outra sugestão para a mesma palavra muda a versão.
        sugerir(s.term(), "Outro sentido");

        acao(adminToken, s, "approve", "{\"version\": " + antiga + ", \"youtubeVideo\": \"" + VIDEO + "\"}")
                .andExpect(status().isConflict());
        acao(adminToken, s, "reject", "{\"version\": " + antiga + ", \"reviewNote\": \"Motivo válido.\"}")
                .andExpect(status().isConflict());
        acao(adminToken, s, "approve", "{\"youtubeVideo\": \"" + VIDEO + "\"}").andExpect(status().isBadRequest());
        assertEquals("PENDING", palavraNoBanco(s.wordId()).get("senses").m().get(s.senseId()).m().get("status").s());

        // Com a versão atual, funciona.
        aprovar(s).andExpect(status().isOk());
    }

    @Test
    void palavraOuSentidoInexistenteRetorna404() throws Exception {
        Sugestao s = sugerir(termoNovo(), "Sentido");
        String corpo = "{\"version\": 1, \"reviewNote\": \"Motivo válido.\"}";
        comoAdmin(post("/api/admin/words/" + s.wordId() + "/senses/nao-existe/reject")
                .contentType(MediaType.APPLICATION_JSON).content(corpo)).andExpect(status().isNotFound());
        comoAdmin(post("/api/admin/words/palavra-que-nao-existe/senses/" + s.senseId() + "/reject")
                .contentType(MediaType.APPLICATION_JSON).content(corpo)).andExpect(status().isNotFound());
    }

    // ---------- E-mail ----------

    @Test
    void falhaNoEmailNaoDesfazADecisao() throws Exception {
        Sugestao s = sugerir(termoNovo(), "Sentido");
        emails.failContributionEmails(true);
        try {
            rejeitar(s, "Motivo qualquer.").andExpect(status().isOk());
        } finally {
            emails.failContributionEmails(false);
        }
        assertEquals("REJECTED", palavraNoBanco(s.wordId()).get("senses").m().get(s.senseId()).m().get("status").s());
        assertTrue(emails.contributionStatusFor(s.autor().getEmail()).isEmpty());
        assertNull(palavraNoBanco(s.wordId()).get("moderationQueue"));
    }

    @Test
    void decisaoDeUmAdminNaoApareceComoDeOutro() throws Exception {
        Sugestao s = sugerir(termoNovo(), "Sentido");
        User outroAdmin = novoUsuario(Role.ADMIN);
        acao(token(outroAdmin), s, "reject",
                "{\"version\": " + versao(s.wordId()) + ", \"reviewNote\": \"Motivo válido.\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.senses[0].reviewedBy").value(outroAdmin.getUserId()));
        Set<String> campos = palavraNoBanco(s.wordId()).keySet();
        assertTrue(campos.contains("updatedBy"));
        assertEquals(outroAdmin.getUserId(), palavraNoBanco(s.wordId()).get("updatedBy").s());
    }
}

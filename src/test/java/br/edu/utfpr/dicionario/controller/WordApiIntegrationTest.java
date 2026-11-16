package br.edu.utfpr.dicionario.controller;

import br.edu.utfpr.dicionario.DynamoDbIntegrationTest;
import br.edu.utfpr.dicionario.repository.TablesInitializer;
import br.edu.utfpr.dicionario.service.SeedService;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.startsWith;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Critérios de aceitação de specs/palavras.md.
 * Dados: o seed real (pena, banco, folha, rede) mais duas palavras só de teste.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class WordApiIntegrationTest extends DynamoDbIntegrationTest {

    /** "Bala" só tem sentido pendente (não pode aparecer); "Bateria" completa a letra b. */
    private static final String EXTRA_WORDS = """
            [
              {"term": "Bala", "senses": [
                {"senseId": "s1", "title": "Doce", "explanation": "x", "example": "x",
                 "source": "COLABORADOR", "status": "PENDING"}]},
              {"term": "Bateria", "senses": [
                {"senseId": "s1", "title": "Instrumento musical", "explanation": "x", "example": "x",
                 "source": "EQUIPE", "status": "APPROVED"}]}
            ]
            """;

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private TablesInitializer tablesInitializer;
    @Autowired
    private SeedService seedService;

    @BeforeAll
    void carregarDados() throws Exception {
        tablesInitializer.createIfMissing();
        try (InputStream seed = Files.newInputStream(Path.of("seed/words.json"))) {
            assertEquals(new SeedService.Result(4, 0), seedService.load(seed));
        }
        seedService.load(new ByteArrayInputStream(EXTRA_WORDS.getBytes(StandardCharsets.UTF_8)));
    }

    // ---------- Listagem ----------

    @Test
    void listaPalavrasPublicadasDaLetraEmOrdemAlfabetica() throws Exception {
        mockMvc.perform(get("/api/words").param("letter", "b"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[*].wordId", contains("banco", "bateria")))
                .andExpect(jsonPath("$.items[0].term").value("Banco"))
                .andExpect(jsonPath("$.items[0].senseCount").value(2))
                .andExpect(jsonPath("$.nextCursor").doesNotExist());
    }

    @Test
    void letraMaiusculaRetornaOMesmo() throws Exception {
        mockMvc.perform(get("/api/words").param("letter", "B"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[*].wordId", contains("banco", "bateria")));
    }

    @Test
    void letraInvalidaOuAusenteRetorna400() throws Exception {
        for (String letter : new String[]{"1", "ab", "", "ç"}) {
            mockMvc.perform(get("/api/words").param("letter", letter))
                    .andExpect(status().isBadRequest())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
        }
        mockMvc.perform(get("/api/words")).andExpect(status().isBadRequest());
    }

    @Test
    void letraSemPalavrasRetornaListaVazia() throws Exception {
        mockMvc.perform(get("/api/words").param("letter", "z"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items", empty()));
    }

    @Test
    void paginaComCursor() throws Exception {
        // "bala" (pendente) vem antes de "banco" no índice e precisa ser pulada.
        String primeira = mockMvc.perform(get("/api/words").param("letter", "b").param("limit", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[*].wordId", contains("banco")))
                .andReturn().getResponse().getContentAsString();
        String cursor = JsonPath.read(primeira, "$.nextCursor");

        mockMvc.perform(get("/api/words").param("letter", "b").param("limit", "1").param("cursor", cursor))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[*].wordId", contains("bateria")));
    }

    @Test
    void cursorOuLimiteInvalidoRetorna400() throws Exception {
        mockMvc.perform(get("/api/words").param("letter", "b").param("cursor", "nao-e-um-cursor"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/words").param("letter", "b").param("limit", "0"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/words").param("letter", "b").param("limit", "101"))
                .andExpect(status().isBadRequest());
    }

    // ---------- Detalhe ----------

    @Test
    void detalheTrazSoSentidosAprovadosNaOrdem() throws Exception {
        String body = mockMvc.perform(get("/api/words/banco"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.wordId").value("banco"))
                .andExpect(jsonPath("$.term").value("Banco"))
                // s3 (banco de dados) está PENDING e não pode aparecer
                .andExpect(jsonPath("$.senses[*].senseId", contains("s1", "s2")))
                .andExpect(jsonPath("$.senses[0].title").value("Instituição financeira"))
                .andExpect(jsonPath("$.senses[0].youtubeVideoId").value("jNQXAC9IVRw"))
                .andExpect(jsonPath("$.senses[0].imageUrl", startsWith("https://placehold.co/")))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        for (String proibido : new String[]{"status", "contribution", "reviewNote", "reviewedBy", "reviewedAt",
                "pendingCount", "moderationQueue", "version", "updatedBy", "Banco de dados"}) {
            assertFalse(body.contains(proibido), "resposta não deveria conter: " + proibido);
        }
    }

    @Test
    void detalheAceitaMaiusculas() throws Exception {
        mockMvc.perform(get("/api/words/BANCO"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.wordId").value("banco"));
    }

    @Test
    void palavraInexistenteRetorna404() throws Exception {
        mockMvc.perform(get("/api/words/naoexiste"))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
    }

    @Test
    void palavraSoComSentidoPendenteNaoAparece() throws Exception {
        mockMvc.perform(get("/api/words/bala")).andExpect(status().isNotFound());
        mockMvc.perform(get("/api/words").param("letter", "b"))
                .andExpect(jsonPath("$.items[*].wordId", not(hasItem("bala"))));
        mockMvc.perform(get("/api/words/search").param("q", "bala"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[*].wordId", not(hasItem("bala"))));
    }

    // ---------- Busca ----------

    @Test
    void buscaComErroDeDigitacao() throws Exception {
        mockMvc.perform(get("/api/words/search").param("q", "bamco"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.query").value("bamco"))
                .andExpect(jsonPath("$.items[0].wordId").value("banco"))
                .andExpect(jsonPath("$.items[0].term").value("Banco"))
                .andExpect(jsonPath("$.items[0].match").value("SIMILAR"));
    }

    @Test
    void buscaPorPrefixoEPorTermoExato() throws Exception {
        mockMvc.perform(get("/api/words/search").param("q", "ban"))
                .andExpect(jsonPath("$.items[0].wordId").value("banco"))
                .andExpect(jsonPath("$.items[0].match").value("PREFIX"));
        mockMvc.perform(get("/api/words/search").param("q", "BANCO"))
                .andExpect(jsonPath("$.items[0].wordId").value("banco"))
                .andExpect(jsonPath("$.items[0].match").value("EXACT"));
    }

    @Test
    void buscaCurtaOuAusenteRetorna400() throws Exception {
        mockMvc.perform(get("/api/words/search").param("q", "a")).andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/words/search").param("q", "   ")).andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/words/search")).andExpect(status().isBadRequest());
    }

    // ---------- Seed ----------

    @Test
    void seedPodeRodarDeNovoSemDuplicar() throws Exception {
        try (InputStream seed = Files.newInputStream(Path.of("seed/words.json"))) {
            assertEquals(new SeedService.Result(0, 4), seedService.load(seed));
        }
        mockMvc.perform(get("/api/words/banco"))
                .andExpect(jsonPath("$.senses[*].senseId", contains("s1", "s2")));
    }
}

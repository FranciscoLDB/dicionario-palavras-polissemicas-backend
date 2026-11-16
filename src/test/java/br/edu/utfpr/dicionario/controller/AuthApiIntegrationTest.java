package br.edu.utfpr.dicionario.controller;

import br.edu.utfpr.dicionario.DynamoDbIntegrationTest;
import br.edu.utfpr.dicionario.model.Role;
import br.edu.utfpr.dicionario.model.User;
import br.edu.utfpr.dicionario.model.UserStatus;
import br.edu.utfpr.dicionario.repository.TablesInitializer;
import br.edu.utfpr.dicionario.repository.UserRepository;
import br.edu.utfpr.dicionario.service.MasterSeedService;
import br.edu.utfpr.dicionario.service.MasterSeedService.Outcome;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Fase 1 de specs/autenticacao.md: login, usuário atual, proteção das rotas e seed do MASTER. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class AuthApiIntegrationTest extends DynamoDbIntegrationTest {

    private static final String MASTER_EMAIL = "master@teste.local";
    private static final String MASTER_PASSWORD = "SenhaForte123";
    private static final String BLOCKED_EMAIL = "bloqueado@teste.local";

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private TablesInitializer tablesInitializer;
    @Autowired
    private MasterSeedService masterSeedService;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private PasswordEncoder passwordEncoder;

    @BeforeAll
    void criarUsuarios() {
        tablesInitializer.createIfMissing();
        // Outra classe de teste pode ter criado o MASTER antes (o banco de teste é compartilhado)
        assertNotEquals(Outcome.EMAIL_IN_USE,
                masterSeedService.createIfMissing("Master", MASTER_EMAIL, MASTER_PASSWORD));

        User blocked = new User();
        blocked.setUserId("u-bloqueado");
        blocked.setEmail(BLOCKED_EMAIL);
        blocked.setName("Bloqueado");
        blocked.setPasswordHash(passwordEncoder.encode(MASTER_PASSWORD));
        blocked.setRole(Role.USER);
        blocked.setEmailVerified(true);
        blocked.setStatus(UserStatus.BLOCKED);
        assertTrue(userRepository.create(blocked));
    }

    private ResultActions login(String email, String password) throws Exception {
        return mockMvc.perform(post("/api/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\": \"" + email + "\", \"password\": \"" + password + "\"}"));
    }

    private String accessToken() throws Exception {
        String body = login(MASTER_EMAIL, MASTER_PASSWORD).andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.accessToken");
    }

    // ---------- Login ----------

    @Test
    void loginCorretoDevolveTokenEDadosDoUsuario() throws Exception {
        String body = login(MASTER_EMAIL, MASTER_PASSWORD)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken").isNotEmpty())
                .andExpect(jsonPath("$.tokenType").value("Bearer"))
                .andExpect(jsonPath("$.expiresIn").value(900))
                .andExpect(jsonPath("$.user.email").value(MASTER_EMAIL))
                .andExpect(jsonPath("$.user.role").value("MASTER"))
                .andExpect(jsonPath("$.user.emailVerified").value(true))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        assertFalse(body.contains("passwordHash"), "o hash da senha não pode sair da API");
        assertFalse(body.contains(MASTER_PASSWORD));
    }

    @Test
    void emailELidoSemDiferenciarMaiusculasOuEspacos() throws Exception {
        login("  MASTER@Teste.Local ", MASTER_PASSWORD).andExpect(status().isOk());
    }

    @Test
    void senhaErradaEEmailInexistenteDaoAMesmaResposta() throws Exception {
        String senhaErrada = login(MASTER_EMAIL, "SenhaErrada999")
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.detail").value("E-mail ou senha inválidos."))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        String emailInexistente = login("ninguem@teste.local", MASTER_PASSWORD)
                .andExpect(status().isUnauthorized())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        assertEquals(senhaErrada, emailInexistente);
    }

    @Test
    void usuarioBloqueadoNaoLoga() throws Exception {
        login(BLOCKED_EMAIL, MASTER_PASSWORD).andExpect(status().isForbidden());
        // Com a senha errada a resposta é a genérica, sem revelar que a conta existe
        login(BLOCKED_EMAIL, "SenhaErrada999").andExpect(status().isUnauthorized());
    }

    @Test
    void loginSemCamposObrigatoriosRetorna400() throws Exception {
        mockMvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest());
        login("", "").andExpect(status().isBadRequest());
    }

    // ---------- Usuário atual ----------

    @Test
    void meDevolveOUsuarioDoToken() throws Exception {
        mockMvc.perform(get("/api/auth/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value(MASTER_EMAIL))
                .andExpect(jsonPath("$.name").value("Master"))
                .andExpect(jsonPath("$.role").value("MASTER"))
                .andExpect(jsonPath("$.passwordHash").doesNotExist());
    }

    @Test
    void meSemTokenOuComTokenInvalidoRetorna401() throws Exception {
        mockMvc.perform(get("/api/auth/me"))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.detail").value("Autenticação necessária."));
        mockMvc.perform(get("/api/auth/me").header(HttpHeaders.AUTHORIZATION, "Bearer token-inventado"))
                .andExpect(status().isUnauthorized());
        String adulterado = accessToken() + "x";
        mockMvc.perform(get("/api/auth/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + adulterado))
                .andExpect(status().isUnauthorized());
    }

    // ---------- Proteção das rotas ----------

    @Test
    void rotasPublicasContinuamSemLogin() throws Exception {
        mockMvc.perform(get("/api/health")).andExpect(status().isOk());
        mockMvc.perform(get("/api/words").param("letter", "z")).andExpect(status().isOk());
        mockMvc.perform(get("/api/words/search").param("q", "zz")).andExpect(status().isOk());
    }

    @Test
    void rotaNaoListadaComoPublicaExigeLogin() throws Exception {
        mockMvc.perform(get("/api/admin/qualquer-coisa")).andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/words")).andExpect(status().isUnauthorized());
    }

    // ---------- Senha e seed ----------

    @Test
    void senhaEGuardadaComoHashBCrypt() {
        User master = userRepository.findByEmail(MASTER_EMAIL).orElseThrow();

        assertNotEquals(MASTER_PASSWORD, master.getPasswordHash());
        assertTrue(master.getPasswordHash().startsWith("$2"), "deveria ser um hash BCrypt");
        assertTrue(passwordEncoder.matches(MASTER_PASSWORD, master.getPasswordHash()));
    }

    @Test
    void seedNaoCriaSegundoMaster() {
        assertEquals(Outcome.ALREADY_EXISTS,
                masterSeedService.createIfMissing("Outro", "outro@teste.local", MASTER_PASSWORD));
        assertTrue(userRepository.findByEmail("outro@teste.local").isEmpty());
    }

    @Test
    void seedRecusaSenhaFraca() {
        assertThrows(IllegalArgumentException.class,
                () -> masterSeedService.createIfMissing("Master", MASTER_EMAIL, "fraca"));
    }

    @Test
    void emailNaoPodeSerCadastradoDuasVezes() {
        User duplicado = new User();
        duplicado.setUserId("u-duplicado");
        duplicado.setEmail(MASTER_EMAIL);
        duplicado.setRole(Role.USER);

        assertFalse(userRepository.create(duplicado));
        assertTrue(userRepository.findById("u-duplicado").isEmpty(), "nada pode ser gravado se o e-mail já existe");
    }
}

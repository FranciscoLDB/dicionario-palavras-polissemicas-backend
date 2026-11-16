package br.edu.utfpr.dicionario.controller;

import br.edu.utfpr.dicionario.DynamoDbIntegrationTest;
import br.edu.utfpr.dicionario.model.Role;
import br.edu.utfpr.dicionario.model.User;
import br.edu.utfpr.dicionario.model.UserStatus;
import br.edu.utfpr.dicionario.repository.TablesInitializer;
import br.edu.utfpr.dicionario.repository.TokenRepository;
import br.edu.utfpr.dicionario.repository.UserRepository;
import br.edu.utfpr.dicionario.util.TokenHasher;
import com.jayway.jsonpath.JsonPath;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;

import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.cookie;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Fase 2 de specs/autenticacao.md: refresh com rotação, logout e bloqueio por tentativas. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class SessionApiIntegrationTest extends DynamoDbIntegrationTest {

    private static final String PASSWORD = "SenhaForte123";
    private static final String COOKIE = "refreshToken";

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private TablesInitializer tablesInitializer;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private TokenRepository tokenRepository;
    @Autowired
    private PasswordEncoder passwordEncoder;

    private String passwordHash;

    @BeforeAll
    void prepararTabelas() {
        tablesInitializer.createIfMissing();
        passwordHash = passwordEncoder.encode(PASSWORD);
    }

    /** Cada teste usa um usuário próprio, para um não interferir no outro. */
    private User novoUsuario() {
        User user = new User();
        user.setUserId(UUID.randomUUID().toString());
        user.setEmail("sessao-" + user.getUserId() + "@teste.local");
        user.setName("Usuário de teste");
        user.setPasswordHash(passwordHash);
        user.setRole(Role.USER);
        user.setEmailVerified(false);
        user.setStatus(UserStatus.ACTIVE);
        assertTrue(userRepository.create(user));
        return user;
    }

    private ResultActions login(User user, String password) throws Exception {
        return mockMvc.perform(post("/api/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\": \"" + user.getEmail() + "\", \"password\": \"" + password + "\"}"));
    }

    private String loginERetornaRefresh(User user) throws Exception {
        return login(user, PASSWORD).andExpect(status().isOk())
                .andReturn().getResponse().getCookie(COOKIE).getValue();
    }

    private ResultActions refresh(String refreshToken) throws Exception {
        return mockMvc.perform(post("/api/auth/refresh").cookie(new Cookie(COOKIE, refreshToken)));
    }

    // ---------- Cookie ----------

    @Test
    void loginDefineOCookieDeRefreshComOsAtributosDeSeguranca() throws Exception {
        String setCookie = login(novoUsuario(), PASSWORD)
                .andExpect(status().isOk())
                .andExpect(cookie().httpOnly(COOKIE, true))
                .andExpect(cookie().secure(COOKIE, true))
                .andExpect(cookie().path(COOKIE, "/api/auth"))
                .andExpect(cookie().maxAge(COOKIE, 7 * 24 * 60 * 60))
                .andExpect(jsonPath("$.refreshToken").doesNotExist())
                .andReturn().getResponse().getHeader(HttpHeaders.SET_COOKIE);

        assertTrue(setCookie.contains("SameSite=Strict"), setCookie);
    }

    @Test
    void refreshTokenEGuardadoSomenteComoHash() throws Exception {
        String refreshToken = loginERetornaRefresh(novoUsuario());

        assertTrue(tokenRepository.findByHash(refreshToken).isEmpty(), "o token puro não pode estar no banco");
        assertTrue(tokenRepository.findByHash(TokenHasher.sha256(refreshToken)).isPresent());
    }

    // ---------- Refresh ----------

    @Test
    void refreshDevolveNovoParETrocaOCookie() throws Exception {
        User user = novoUsuario();
        String primeiro = loginERetornaRefresh(user);

        MvcResult result = refresh(primeiro)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken").isNotEmpty())
                .andExpect(jsonPath("$.user.userId").value(user.getUserId()))
                .andReturn();
        String segundo = result.getResponse().getCookie(COOKIE).getValue();
        assertNotEquals(primeiro, segundo);

        // O access token novo funciona
        String accessToken = JsonPath.read(result.getResponse().getContentAsString(), "$.accessToken");
        mockMvc.perform(get("/api/auth/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken))
                .andExpect(status().isOk());
        // E o refresh novo também
        refresh(segundo).andExpect(status().isOk());
    }

    @Test
    void reusarRefreshAntigoRevogaTodasAsSessoes() throws Exception {
        User user = novoUsuario();
        String roubado = loginERetornaRefresh(user);
        String outroAparelho = loginERetornaRefresh(user);
        String atual = refresh(roubado).andExpect(status().isOk())
                .andReturn().getResponse().getCookie(COOKIE).getValue();

        // Alguém apresenta de novo o token que já foi trocado
        refresh(roubado).andExpect(status().isUnauthorized());

        // Nenhuma sessão do usuário sobrevive, nem a de outro aparelho
        refresh(atual).andExpect(status().isUnauthorized());
        refresh(outroAparelho).andExpect(status().isUnauthorized());
        // Mas ele consegue logar de novo
        login(user, PASSWORD).andExpect(status().isOk());
    }

    @Test
    void refreshSemCookieOuComValorInventadoRetorna401() throws Exception {
        mockMvc.perform(post("/api/auth/refresh")).andExpect(status().isUnauthorized());
        refresh("valor-inventado").andExpect(status().isUnauthorized());
    }

    @Test
    void refreshRefleteMudancasDoUsuario() throws Exception {
        User user = novoUsuario();
        String refreshToken = loginERetornaRefresh(user);
        user.setEmailVerified(true);
        userRepository.save(user);

        refresh(refreshToken)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.user.emailVerified").value(true));
    }

    @Test
    void usuarioBloqueadoNaoRenovaASessao() throws Exception {
        User user = novoUsuario();
        String refreshToken = loginERetornaRefresh(user);
        String outroAparelho = loginERetornaRefresh(user);
        user.setStatus(UserStatus.BLOCKED);
        userRepository.save(user);

        refresh(refreshToken).andExpect(status().isUnauthorized());
        refresh(outroAparelho).andExpect(status().isUnauthorized());
    }

    // ---------- Logout ----------

    @Test
    void logoutInvalidaORefreshEApagaOCookie() throws Exception {
        String refreshToken = loginERetornaRefresh(novoUsuario());

        mockMvc.perform(post("/api/auth/logout").cookie(new Cookie(COOKIE, refreshToken)))
                .andExpect(status().isNoContent())
                .andExpect(cookie().maxAge(COOKIE, 0))
                .andExpect(cookie().value(COOKIE, ""));

        refresh(refreshToken).andExpect(status().isUnauthorized());
    }

    @Test
    void logoutSemCookieNaoFalha() throws Exception {
        mockMvc.perform(post("/api/auth/logout")).andExpect(status().isNoContent());
    }

    // ---------- Bloqueio por tentativas ----------

    @Test
    void cincoFalhasBloqueiamPorQuinzeMinutos() throws Exception {
        User user = novoUsuario();
        for (int i = 0; i < 5; i++) {
            login(user, "SenhaErrada999").andExpect(status().isUnauthorized());
        }

        // Bloqueado mesmo com a senha certa
        login(user, PASSWORD).andExpect(status().isLocked());

        Instant lockedUntil = Instant.parse(userRepository.findById(user.getUserId()).orElseThrow().getLockedUntil());
        long minutos = java.time.Duration.between(Instant.now(), lockedUntil).toMinutes();
        assertTrue(minutos >= 14 && minutos <= 15, "bloqueio deveria durar 15 min, durou " + minutos);
    }

    @Test
    void depoisDoPrazoOLoginVoltaEAContagemZera() throws Exception {
        User user = novoUsuario();
        for (int i = 0; i < 5; i++) {
            login(user, "SenhaErrada999");
        }
        login(user, PASSWORD).andExpect(status().isLocked());

        // Simula a passagem dos 15 minutos
        userRepository.lockUntil(user.getUserId(), Instant.now().minusSeconds(1).toString());

        login(user, PASSWORD).andExpect(status().isOk());
        User depois = userRepository.findById(user.getUserId()).orElseThrow();
        assertNull(depois.getLockedUntil());
        assertEquals(0, depois.getFailedLogins());
    }

    @Test
    void loginCorretoZeraAContagemDeFalhas() throws Exception {
        User user = novoUsuario();
        for (int i = 0; i < 4; i++) {
            login(user, "SenhaErrada999").andExpect(status().isUnauthorized());
        }
        login(user, PASSWORD).andExpect(status().isOk());

        // Mais 4 falhas não bloqueiam, porque a contagem recomeçou
        for (int i = 0; i < 4; i++) {
            login(user, "SenhaErrada999").andExpect(status().isUnauthorized());
        }
        login(user, PASSWORD).andExpect(status().isOk());
        assertFalse(userRepository.findById(user.getUserId()).orElseThrow().getLockedUntil() != null);
    }
}

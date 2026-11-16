package br.edu.utfpr.dicionario.controller;

import br.edu.utfpr.dicionario.DynamoDbIntegrationTest;
import br.edu.utfpr.dicionario.RecordingEmailSender;
import br.edu.utfpr.dicionario.model.Role;
import br.edu.utfpr.dicionario.model.Token;
import br.edu.utfpr.dicionario.model.TokenType;
import br.edu.utfpr.dicionario.model.User;
import br.edu.utfpr.dicionario.repository.TablesInitializer;
import br.edu.utfpr.dicionario.repository.TokenRepository;
import br.edu.utfpr.dicionario.repository.UserRepository;
import br.edu.utfpr.dicionario.util.TokenHasher;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Fase 3 de specs/autenticacao.md: cadastro público e verificação de e-mail. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class RegistrationApiIntegrationTest extends DynamoDbIntegrationTest {

    private static final String PASSWORD = "SenhaForte123";

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private TablesInitializer tablesInitializer;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private TokenRepository tokenRepository;
    @Autowired
    private RecordingEmailSender emails;

    @BeforeAll
    void prepararTabelas() {
        tablesInitializer.createIfMissing();
    }

    private static String novoEmail() {
        return "cadastro-" + UUID.randomUUID() + "@teste.local";
    }

    private ResultActions postJson(String path, String json) throws Exception {
        return mockMvc.perform(post(path)
                .contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private ResultActions register(String name, String email, String password) throws Exception {
        return postJson("/api/auth/register",
                "{\"name\": \"" + name + "\", \"email\": \"" + email + "\", \"password\": \"" + password + "\"}");
    }

    private ResultActions verify(String token) throws Exception {
        return postJson("/api/auth/verify-email", "{\"token\": \"" + token + "\"}");
    }

    private String loginERetornaAccessToken(String email) throws Exception {
        String body = postJson("/api/auth/login", "{\"email\": \"" + email + "\", \"password\": \"" + PASSWORD + "\"}")
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.accessToken");
    }

    private ResultActions resend(String accessToken) throws Exception {
        return mockMvc.perform(post("/api/auth/resend-verification")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken));
    }

    // ---------- Cadastro ----------

    @Test
    void cadastroCriaUsuarioNaoVerificadoEEnviaOLink() throws Exception {
        String email = novoEmail();

        String body = register("Maria Silva", email, PASSWORD)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.userId").isNotEmpty())
                .andExpect(jsonPath("$.name").value("Maria Silva"))
                .andExpect(jsonPath("$.email").value(email))
                .andExpect(jsonPath("$.role").value("USER"))
                .andExpect(jsonPath("$.emailVerified").value(false))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertFalse(body.contains("passwordHash") || body.contains(PASSWORD));

        User saved = userRepository.findByEmail(email).orElseThrow();
        assertTrue(saved.getPasswordHash().startsWith("$2"), "senha deveria estar em BCrypt");
        assertEquals(1, emails.linksFor(email).size());
        assertTrue(emails.linksFor(email).get(0).contains("/verificar-email?token="));
    }

    @Test
    void perfilEnviadoPeloClienteEIgnorado() throws Exception {
        String email = novoEmail();

        postJson("/api/auth/register", "{\"name\": \"Esperto\", \"email\": \"" + email
                + "\", \"password\": \"" + PASSWORD + "\", \"role\": \"ADMIN\", \"emailVerified\": true}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.role").value("USER"))
                .andExpect(jsonPath("$.emailVerified").value(false));

        User saved = userRepository.findByEmail(email).orElseThrow();
        assertEquals(Role.USER, saved.getRole());
        assertFalse(saved.isVerified());
    }

    @Test
    void emailENormalizadoEDuplicadoRetorna409() throws Exception {
        String email = novoEmail();
        register("Primeiro", "  " + email.toUpperCase() + " ", PASSWORD)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.email").value(email));

        register("Segundo", email, PASSWORD).andExpect(status().isConflict());
        register("Terceiro", email.toUpperCase(), PASSWORD).andExpect(status().isConflict());
    }

    @Test
    void dadosInvalidosRetornam400() throws Exception {
        register("Nome", novoEmail(), "curta1").andExpect(status().isBadRequest());
        register("Nome", novoEmail(), "somenteletras").andExpect(status().isBadRequest());
        register("Nome", novoEmail(), "1234567890").andExpect(status().isBadRequest());
        register("Nome", "isto-nao-e-email", PASSWORD).andExpect(status().isBadRequest());
        register("", novoEmail(), PASSWORD).andExpect(status().isBadRequest());
        postJson("/api/auth/register", "{}").andExpect(status().isBadRequest());
    }

    @Test
    void usuarioNaoVerificadoConsegueLogar() throws Exception {
        String email = novoEmail();
        register("Nome", email, PASSWORD).andExpect(status().isCreated());

        postJson("/api/auth/login", "{\"email\": \"" + email + "\", \"password\": \"" + PASSWORD + "\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.user.emailVerified").value(false));
    }

    // ---------- Verificação ----------

    @Test
    void linkVerificaOEmailEValeUmaVezSo() throws Exception {
        String email = novoEmail();
        register("Nome", email, PASSWORD).andExpect(status().isCreated());
        String token = emails.lastTokenFor(email);

        verify(token).andExpect(status().isNoContent());

        assertTrue(userRepository.findByEmail(email).orElseThrow().isVerified());
        postJson("/api/auth/login", "{\"email\": \"" + email + "\", \"password\": \"" + PASSWORD + "\"}")
                .andExpect(jsonPath("$.user.emailVerified").value(true));
        // O mesmo link não funciona de novo
        verify(token).andExpect(status().isBadRequest());
    }

    @Test
    void tokenDeVerificacaoEGuardadoComoHash() throws Exception {
        String email = novoEmail();
        register("Nome", email, PASSWORD).andExpect(status().isCreated());
        String token = emails.lastTokenFor(email);

        assertTrue(tokenRepository.findByHash(token).isEmpty());
        assertEquals(TokenType.EMAIL_VERIFY,
                tokenRepository.findByHash(TokenHasher.sha256(token)).orElseThrow().getType());
    }

    @Test
    void tokenInventadoVencidoOuDeOutroTipoRetorna400() throws Exception {
        verify("token-inventado").andExpect(status().isBadRequest());
        postJson("/api/auth/verify-email", "{}").andExpect(status().isBadRequest());

        String email = novoEmail();
        register("Nome", email, PASSWORD).andExpect(status().isCreated());
        String userId = userRepository.findByEmail(email).orElseThrow().getUserId();

        String vencido = "token-vencido-" + UUID.randomUUID();
        tokenRepository.save(token(vencido, TokenType.EMAIL_VERIFY, userId, Instant.now().minusSeconds(60)));
        verify(vencido).andExpect(status().isBadRequest());

        // Um refresh token não serve para verificar e-mail
        String refresh = "refresh-" + UUID.randomUUID();
        tokenRepository.save(token(refresh, TokenType.REFRESH, userId, Instant.now().plusSeconds(3600)));
        verify(refresh).andExpect(status().isBadRequest());

        assertFalse(userRepository.findByEmail(email).orElseThrow().isVerified());
    }

    private static Token token(String raw, TokenType type, String userId, Instant expiresAt) {
        Token token = new Token();
        token.setTokenHash(TokenHasher.sha256(raw));
        token.setType(type);
        token.setUserId(userId);
        token.setExpiresAt(expiresAt.getEpochSecond());
        token.setRevoked(false);
        return token;
    }

    // ---------- Reenvio ----------

    @Test
    void reenvioExigeLoginEMandaUmLinkNovoQueFunciona() throws Exception {
        mockMvc.perform(post("/api/auth/resend-verification")).andExpect(status().isUnauthorized());

        String email = novoEmail();
        register("Nome", email, PASSWORD).andExpect(status().isCreated());
        String primeiro = emails.lastTokenFor(email);

        resend(loginERetornaAccessToken(email)).andExpect(status().isNoContent());

        assertEquals(2, emails.linksFor(email).size());
        String segundo = emails.lastTokenFor(email);
        assertFalse(primeiro.equals(segundo));
        verify(segundo).andExpect(status().isNoContent());
    }

    @Test
    void reenvioELimitadoATresPorHora() throws Exception {
        String email = novoEmail();
        register("Nome", email, PASSWORD).andExpect(status().isCreated());
        String accessToken = loginERetornaAccessToken(email);

        for (int i = 0; i < 3; i++) {
            resend(accessToken).andExpect(status().isNoContent());
        }
        resend(accessToken).andExpect(status().isTooManyRequests());
        // 1 do cadastro + 3 reenvios; o quarto não foi enviado
        assertEquals(4, emails.linksFor(email).size());

        // Passada a hora, volta a funcionar
        String userId = userRepository.findByEmail(email).orElseThrow().getUserId();
        userRepository.setVerificationWindow(userId, Instant.now().minusSeconds(3601).toString(), 3);
        resend(accessToken).andExpect(status().isNoContent());
    }

    @Test
    void reenvioParaEmailJaVerificadoRetorna409() throws Exception {
        String email = novoEmail();
        register("Nome", email, PASSWORD).andExpect(status().isCreated());
        verify(emails.lastTokenFor(email)).andExpect(status().isNoContent());

        resend(loginERetornaAccessToken(email)).andExpect(status().isConflict());
    }
}

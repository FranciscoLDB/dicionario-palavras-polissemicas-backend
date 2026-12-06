package br.edu.utfpr.dicionario.controller;

import br.edu.utfpr.dicionario.DynamoDbIntegrationTest;
import br.edu.utfpr.dicionario.model.Role;
import br.edu.utfpr.dicionario.model.User;
import br.edu.utfpr.dicionario.model.UserStatus;
import br.edu.utfpr.dicionario.repository.TablesInitializer;
import br.edu.utfpr.dicionario.repository.UserRepository;
import br.edu.utfpr.dicionario.service.MasterSeedService;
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
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Fase 4 de specs/autenticacao.md: gestão de usuários, só para o MASTER. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class AdminApiIntegrationTest extends DynamoDbIntegrationTest {

    // Os mesmos dados do MASTER usados em AuthApiIntegrationTest (o banco de teste é compartilhado)
    private static final String MASTER_EMAIL = "master@teste.local";
    private static final String PASSWORD = "SenhaForte123";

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

    private String passwordHash;
    private String masterToken;
    private String masterId;

    @BeforeAll
    void preparar() throws Exception {
        tablesInitializer.createIfMissing();
        masterSeedService.createIfMissing("Master", MASTER_EMAIL, PASSWORD);
        passwordHash = passwordEncoder.encode(PASSWORD);
        masterToken = accessToken(MASTER_EMAIL);
        masterId = userRepository.findByEmail(MASTER_EMAIL).orElseThrow().getUserId();
    }

    private User novo(Role role) {
        User user = new User();
        user.setUserId(UUID.randomUUID().toString());
        user.setEmail(role.name().toLowerCase() + "-" + user.getUserId() + "@teste.local");
        user.setName("Teste " + role);
        user.setPasswordHash(passwordHash);
        user.setRole(role);
        user.setEmailVerified(true);
        user.setStatus(UserStatus.ACTIVE);
        assertTrue(userRepository.create(user));
        return user;
    }

    private MvcResult login(String email) throws Exception {
        return mockMvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\": \"" + email + "\", \"password\": \"" + PASSWORD + "\"}")).andReturn();
    }

    private String accessToken(String email) throws Exception {
        MvcResult result = login(email);
        assertEquals(200, result.getResponse().getStatus());
        return JsonPath.read(result.getResponse().getContentAsString(), "$.accessToken");
    }

    private ResultActions as(String token, MockHttpServletRequestBuilder request) throws Exception {
        return mockMvc.perform(request.header(HttpHeaders.AUTHORIZATION, "Bearer " + token));
    }

    private ResultActions patchUser(String token, String userId, String json) throws Exception {
        return as(token, patch("/api/admin/users/" + userId).contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private ResultActions createAdmin(String token, String email, String password) throws Exception {
        return as(token, post("/api/admin/admins").contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\": \"Novo Admin\", \"email\": \"" + email + "\", \"password\": \"" + password + "\"}"));
    }

    private static String novoEmail() {
        return "novo-admin-" + UUID.randomUUID() + "@teste.local";
    }

    // ---------- Quem entra no portal ----------

    @Test
    void portalExigeLoginEPerfilDeAdmin() throws Exception {
        mockMvc.perform(get("/api/admin/users").param("role", "USER")).andExpect(status().isUnauthorized());

        String userToken = accessToken(novo(Role.USER).getEmail());
        as(userToken, get("/api/admin/users").param("role", "USER")).andExpect(status().isForbidden());
        createAdmin(userToken, novoEmail(), PASSWORD).andExpect(status().isForbidden());
    }

    @Test
    void adminBloqueadoPerdeOAcessoMesmoComTokenAindaValido() throws Exception {
        User admin = novo(Role.ADMIN);
        String adminToken = accessToken(admin.getEmail());
        as(adminToken, get("/api/admin/moderation/summary")).andExpect(status().isOk());

        patchUser(masterToken, admin.getUserId(), "{\"status\": \"BLOCKED\"}").andExpect(status().isOk());

        as(adminToken, get("/api/admin/moderation/summary")).andExpect(status().isForbidden());
    }

    @Test
    void adminNaoTemAcessoAGestaoDeUsuarios() throws Exception {
        User user = novo(Role.USER);
        User outroAdmin = novo(Role.ADMIN);
        String adminToken = accessToken(novo(Role.ADMIN).getEmail());

        as(adminToken, get("/api/admin/users").param("role", "USER")).andExpect(status().isForbidden());
        as(adminToken, get("/api/admin/users").param("role", "ADMIN")).andExpect(status().isForbidden());
        patchUser(adminToken, user.getUserId(), "{\"status\": \"BLOCKED\"}").andExpect(status().isForbidden());
        patchUser(adminToken, outroAdmin.getUserId(), "{\"status\": \"BLOCKED\"}").andExpect(status().isForbidden());
        patchUser(adminToken, masterId, "{\"status\": \"BLOCKED\"}").andExpect(status().isForbidden());
        createAdmin(adminToken, novoEmail(), PASSWORD).andExpect(status().isForbidden());
        as(adminToken, delete("/api/admin/admins/" + outroAdmin.getUserId())).andExpect(status().isForbidden());

        assertEquals(UserStatus.ACTIVE, userRepository.findById(user.getUserId()).orElseThrow().getStatus());
        assertTrue(userRepository.findById(outroAdmin.getUserId()).isPresent());
    }

    // ---------- Listagem ----------

    @Test
    void masterListaUsuariosEAdmins() throws Exception {
        User user = novo(Role.USER);
        User admin = novo(Role.ADMIN);

        String body = as(masterToken, get("/api/admin/users").param("role", "USER"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].userId", hasItem(user.getUserId())))
                .andExpect(jsonPath("$[*].userId", not(hasItem(admin.getUserId()))))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertFalse(body.contains("passwordHash") || body.contains("EMAIL#"));

        as(masterToken, get("/api/admin/users").param("role", "ADMIN"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].userId", hasItem(admin.getUserId())));
        as(masterToken, get("/api/admin/users")).andExpect(status().isBadRequest());
        as(masterToken, get("/api/admin/users").param("role", "CHEFE")).andExpect(status().isBadRequest());
    }

    // ---------- Criar admin ----------

    @Test
    void soOMasterCriaAdmin() throws Exception {
        String adminToken = accessToken(novo(Role.ADMIN).getEmail());
        createAdmin(adminToken, novoEmail(), PASSWORD).andExpect(status().isForbidden());

        String email = novoEmail();
        createAdmin(masterToken, "  " + email.toUpperCase() + " ", PASSWORD)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.email").value(email))
                .andExpect(jsonPath("$.role").value("ADMIN"))
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.emailVerified").value(true));

        // O novo admin loga e entra na moderação
        as(accessToken(email), get("/api/admin/moderation/summary")).andExpect(status().isOk());
        assertEquals(masterId, userRepository.findByEmail(email).orElseThrow().getCreatedBy());
    }

    @Test
    void criarAdminValidaEmailDuplicadoESenha() throws Exception {
        String email = novoEmail();
        createAdmin(masterToken, email, PASSWORD).andExpect(status().isCreated());

        createAdmin(masterToken, email, PASSWORD).andExpect(status().isConflict());
        createAdmin(masterToken, novoEmail(), "fraca").andExpect(status().isBadRequest());
        createAdmin(masterToken, "nao-e-email", PASSWORD).andExpect(status().isBadRequest());
    }

    // ---------- Bloquear ----------

    @Test
    void masterBloqueiaEDesbloqueiaUsuarioEAsSessoesCaem() throws Exception {
        User user = novo(Role.USER);
        Cookie refresh = login(user.getEmail()).getResponse().getCookie("refreshToken");

        patchUser(masterToken, user.getUserId(), "{\"status\": \"BLOCKED\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("BLOCKED"));

        mockMvc.perform(post("/api/auth/refresh").cookie(refresh)).andExpect(status().isUnauthorized());
        assertEquals(403, login(user.getEmail()).getResponse().getStatus());

        patchUser(masterToken, user.getUserId(), "{\"status\": \"ACTIVE\"}").andExpect(status().isOk());
        assertEquals(200, login(user.getEmail()).getResponse().getStatus());
    }

    // ---------- Mudar perfil ----------

    @Test
    void soOMasterMudaPerfil() throws Exception {
        User user = novo(Role.USER);
        String adminToken = accessToken(novo(Role.ADMIN).getEmail());

        patchUser(adminToken, user.getUserId(), "{\"role\": \"ADMIN\"}").andExpect(status().isForbidden());
        assertEquals(Role.USER, userRepository.findById(user.getUserId()).orElseThrow().getRole());

        patchUser(masterToken, user.getUserId(), "{\"role\": \"ADMIN\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.role").value("ADMIN"));
        // O promovido precisa logar de novo para o perfil entrar no token
        as(accessToken(user.getEmail()), get("/api/admin/moderation/summary")).andExpect(status().isOk());
    }

    @Test
    void masterNaoPodeSerAlteradoNemAtribuido() throws Exception {
        User admin = novo(Role.ADMIN);

        patchUser(masterToken, admin.getUserId(), "{\"role\": \"MASTER\"}").andExpect(status().isBadRequest());
        patchUser(masterToken, masterId, "{\"role\": \"ADMIN\"}").andExpect(status().isForbidden());
        patchUser(masterToken, masterId, "{\"status\": \"BLOCKED\"}").andExpect(status().isForbidden());
        as(masterToken, delete("/api/admin/admins/" + masterId)).andExpect(status().isForbidden());

        User master = userRepository.findById(masterId).orElseThrow();
        assertEquals(Role.MASTER, master.getRole());
        assertEquals(UserStatus.ACTIVE, master.getStatus());
    }

    @Test
    void alteracaoInvalidaRetorna400Ou404() throws Exception {
        User user = novo(Role.USER);

        patchUser(masterToken, user.getUserId(), "{}").andExpect(status().isBadRequest());
        patchUser(masterToken, user.getUserId(), "{\"status\": \"SUSPENSO\"}").andExpect(status().isBadRequest());
        patchUser(masterToken, UUID.randomUUID().toString(), "{\"status\": \"BLOCKED\"}")
                .andExpect(status().isNotFound());
        // Um item de reserva de e-mail não é um usuário: a tentativa é recusada e nada muda
        patchUser(masterToken, "EMAIL%23" + user.getEmail(), "{\"status\": \"BLOCKED\"}")
                .andExpect(status().is4xxClientError());
        assertEquals(user.getUserId(), userRepository.findByEmail(user.getEmail()).orElseThrow().getUserId());
    }

    // ---------- Remover admin ----------

    @Test
    void soOMasterRemoveAdminEOEmailFicaLivre() throws Exception {
        User admin = novo(Role.ADMIN);
        Cookie refresh = login(admin.getEmail()).getResponse().getCookie("refreshToken");
        String outroAdminToken = accessToken(novo(Role.ADMIN).getEmail());

        as(outroAdminToken, delete("/api/admin/admins/" + admin.getUserId())).andExpect(status().isForbidden());
        as(masterToken, delete("/api/admin/admins/" + admin.getUserId())).andExpect(status().isNoContent());

        assertTrue(userRepository.findById(admin.getUserId()).isEmpty());
        assertEquals(401, login(admin.getEmail()).getResponse().getStatus());
        mockMvc.perform(post("/api/auth/refresh").cookie(refresh)).andExpect(status().isUnauthorized());
        // O e-mail pode ser usado de novo
        createAdmin(masterToken, admin.getEmail(), PASSWORD).andExpect(status().isCreated());
    }

    @Test
    void rotaDeRemoverAdminNaoRemoveUsuarioComum() throws Exception {
        User user = novo(Role.USER);

        as(masterToken, delete("/api/admin/admins/" + user.getUserId())).andExpect(status().isNotFound());
        as(masterToken, delete("/api/admin/admins/" + UUID.randomUUID())).andExpect(status().isNotFound());

        assertTrue(userRepository.findById(user.getUserId()).isPresent());
    }
}

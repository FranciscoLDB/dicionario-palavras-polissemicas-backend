package br.edu.utfpr.dicionario.service;

import br.edu.utfpr.dicionario.dto.AdminUserResponse;
import br.edu.utfpr.dicionario.model.Role;
import br.edu.utfpr.dicionario.model.User;
import br.edu.utfpr.dicionario.model.UserStatus;
import br.edu.utfpr.dicionario.repository.UserRepository;
import br.edu.utfpr.dicionario.util.PasswordPolicy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

/**
 * Gestão de usuários pelo portal de administração (RF-AUTH-08 e RF-AUTH-09).
 *
 * Regras:
 * - Só o MASTER gerencia usuários: lista, bloqueia e desbloqueia USER e ADMIN, cria e remove
 *   ADMIN e muda perfis (USER/ADMIN). ADMIN não tem acesso a nada disto.
 * - Ninguém altera, bloqueia ou remove o MASTER pela API.
 */
@Service
public class AdminService {

    private static final Logger log = LoggerFactory.getLogger(AdminService.class);

    private final UserRepository users;
    private final RefreshTokenService refreshTokens;
    private final PasswordEncoder passwordEncoder;
    private final Clock clock;

    public AdminService(UserRepository users, RefreshTokenService refreshTokens,
                        PasswordEncoder passwordEncoder, Clock clock) {
        this.users = users;
        this.refreshTokens = refreshTokens;
        this.passwordEncoder = passwordEncoder;
        this.clock = clock;
    }

    public List<AdminUserResponse> list(String actorId, Role role) {
        requireMaster(actorId);
        return users.findByRole(role).stream()
                .sorted(Comparator.comparing(User::getName, String.CASE_INSENSITIVE_ORDER))
                .map(AdminUserResponse::from)
                .toList();
    }

    public AdminUserResponse createAdmin(String actorId, String name, String email, String password) {
        User actor = requireMaster(actorId);
        if (!PasswordPolicy.isValid(password)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, PasswordPolicy.DESCRIPTION);
        }

        User admin = new User();
        admin.setUserId(UUID.randomUUID().toString());
        admin.setEmail(email);
        admin.setName(name);
        admin.setPasswordHash(passwordEncoder.encode(password));
        admin.setRole(Role.ADMIN);
        // Conta criada pelo MASTER para alguém de confiança: não passa pela verificação de e-mail.
        admin.setEmailVerified(true);
        admin.setStatus(UserStatus.ACTIVE);
        admin.setFailedLogins(0);
        admin.setCreatedAt(clock.instant().toString());
        admin.setCreatedBy(actor.getUserId());

        if (!users.create(admin)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Este e-mail já está cadastrado.");
        }
        log.info("Administrador criado (userId={}, por={})", admin.getUserId(), actor.getUserId());
        return AdminUserResponse.from(admin);
    }

    public AdminUserResponse update(String actorId, String targetId, UserStatus newStatus, Role newRole) {
        User actor = requireMaster(actorId);
        if (newStatus == null && newRole == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Informe 'status' ou 'role'.");
        }
        if (newRole == Role.MASTER) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "O perfil MASTER não pode ser atribuído.");
        }
        User target = requireTarget(targetId);
        requireNotMaster(target);

        boolean roleChanged = newRole != null && newRole != target.getRole();
        boolean statusChanged = newStatus != null && newStatus != target.getStatus();
        if (roleChanged) {
            target.setRole(newRole);
        }
        if (statusChanged) {
            target.setStatus(newStatus);
        }
        if (roleChanged || statusChanged) {
            users.updateRoleAndStatus(target.getUserId(), target.getRole(), target.getStatus());
            // Derruba as sessões: o bloqueio vale já, e o novo perfil entra no próximo login.
            if (roleChanged || target.getStatus() == UserStatus.BLOCKED) {
                refreshTokens.revokeAllOfUser(target.getUserId());
            }
            log.info("Usuário alterado (userId={}, role={}, status={}, por={})",
                    target.getUserId(), target.getRole(), target.getStatus(), actor.getUserId());
        }
        return AdminUserResponse.from(target);
    }

    public void deleteAdmin(String actorId, String targetId) {
        User actor = requireMaster(actorId);
        User target = requireTarget(targetId);
        requireNotMaster(target);
        if (target.getRole() != Role.ADMIN) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Administrador não encontrado.");
        }
        refreshTokens.revokeAllOfUser(target.getUserId());
        users.delete(target);
        log.info("Administrador removido (userId={}, por={})", target.getUserId(), actor.getUserId());
    }

    /**
     * Relê do banco quem está agindo, em vez de confiar no access token, e exige o MASTER ativo.
     */
    private User requireMaster(String actorId) {
        return users.findById(actorId)
                .filter(u -> u.getStatus() == UserStatus.ACTIVE && u.getRole() == Role.MASTER)
                .orElseThrow(AdminService::forbidden);
    }

    private User requireTarget(String targetId) {
        return users.findById(targetId)
                // Ids de usuário são UUIDs; isto impede alcançar os itens de reserva de e-mail.
                .filter(u -> u.getRole() != null)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Usuário não encontrado."));
    }

    private static void requireNotMaster(User target) {
        if (target.getRole() == Role.MASTER) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "O MASTER não pode ser alterado pela API.");
        }
    }

    private static ResponseStatusException forbidden() {
        return new ResponseStatusException(HttpStatus.FORBIDDEN, "Você não tem permissão para esta ação.");
    }
}

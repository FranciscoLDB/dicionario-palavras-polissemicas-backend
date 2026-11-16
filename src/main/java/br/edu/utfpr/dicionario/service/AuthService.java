package br.edu.utfpr.dicionario.service;

import br.edu.utfpr.dicionario.dto.LoginResponse;
import br.edu.utfpr.dicionario.dto.UserResponse;
import br.edu.utfpr.dicionario.model.User;
import br.edu.utfpr.dicionario.model.UserStatus;
import br.edu.utfpr.dicionario.repository.UserRepository;
import br.edu.utfpr.dicionario.util.EmailNormalizer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

@Service
public class AuthService {

    static final int MAX_FAILED_LOGINS = 5;
    static final Duration LOCK_DURATION = Duration.ofMinutes(15);

    private static final Logger log = LoggerFactory.getLogger(AuthService.class);

    /** Resposta para o cliente e o refresh token que vai no cookie (nunca no corpo). */
    public record Session(LoginResponse response, String refreshToken) {
    }

    private final UserRepository users;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final RefreshTokenService refreshTokens;
    private final Clock clock;
    /** Hash de uma senha qualquer, para gastar o mesmo tempo quando o e-mail não existe. */
    private final String dummyHash;

    public AuthService(UserRepository users, PasswordEncoder passwordEncoder, JwtService jwtService,
                       RefreshTokenService refreshTokens, Clock clock) {
        this.users = users;
        this.passwordEncoder = passwordEncoder;
        this.jwtService = jwtService;
        this.refreshTokens = refreshTokens;
        this.clock = clock;
        this.dummyHash = passwordEncoder.encode("senha-que-ninguem-usa");
    }

    public Session login(String email, String password) {
        Optional<User> found = users.findByEmail(EmailNormalizer.normalize(email));

        if (found.filter(this::isLocked).isPresent()) {
            log.info("Login recusado: conta em bloqueio temporário (userId={})", found.get().getUserId());
            throw new ResponseStatusException(HttpStatus.LOCKED,
                    "Muitas tentativas de login. Tente de novo em alguns minutos.");
        }

        // A mesma resposta e o mesmo custo para "e-mail não existe" e "senha errada":
        // quem tenta adivinhar não descobre quais e-mails têm conta.
        boolean passwordOk = passwordEncoder.matches(password, found.map(User::getPasswordHash).orElse(dummyHash));
        if (found.isEmpty() || !passwordOk) {
            found.ifPresent(this::registerFailure);
            log.info("Login recusado: credenciais inválidas{}",
                    found.map(u -> " (userId=" + u.getUserId() + ")").orElse(""));
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "E-mail ou senha inválidos.");
        }

        User user = found.get();
        if (user.getStatus() == UserStatus.BLOCKED) {
            log.info("Login recusado: conta bloqueada (userId={})", user.getUserId());
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Conta bloqueada. Fale com a administração.");
        }

        if (hasFailures(user)) {
            users.clearLoginFailures(user.getUserId());
        }
        log.info("Login realizado (userId={}, role={})", user.getUserId(), user.getRole());
        return newSession(user);
    }

    /**
     * Troca o refresh token por um novo par (rotação). Os dados do usuário são relidos
     * do banco, então mudanças de perfil ou de e-mail verificado entram no novo token.
     */
    public Session refresh(String refreshToken) {
        String userId = refreshTokens.consume(refreshToken).orElseThrow(AuthService::invalidSession);
        User user = users.findById(userId).orElseThrow(AuthService::invalidSession);
        if (user.getStatus() == UserStatus.BLOCKED) {
            refreshTokens.revokeAllOfUser(userId);
            throw invalidSession();
        }
        return newSession(user);
    }

    public void logout(String refreshToken) {
        refreshTokens.revoke(refreshToken);
    }

    /** Dados atuais do usuário, lidos do banco (o token pode estar defasado em até 15 minutos). */
    public UserResponse me(String userId) {
        return users.findById(userId)
                .filter(u -> u.getStatus() != UserStatus.BLOCKED)
                .map(UserResponse::from)
                .orElseThrow(AuthService::invalidSession);
    }

    private Session newSession(User user) {
        LoginResponse response = new LoginResponse(jwtService.issue(user), "Bearer",
                JwtService.ACCESS_TOKEN_TTL.toSeconds(), UserResponse.from(user));
        return new Session(response, refreshTokens.issue(user.getUserId()));
    }

    private void registerFailure(User user) {
        if (users.incrementFailedLogins(user.getUserId()) >= MAX_FAILED_LOGINS) {
            users.lockUntil(user.getUserId(), clock.instant().plus(LOCK_DURATION).toString());
            log.warn("Conta bloqueada por {} min após {} falhas de login (userId={})",
                    LOCK_DURATION.toMinutes(), MAX_FAILED_LOGINS, user.getUserId());
        }
    }

    private boolean isLocked(User user) {
        return user.getLockedUntil() != null && Instant.parse(user.getLockedUntil()).isAfter(clock.instant());
    }

    private static boolean hasFailures(User user) {
        return user.getLockedUntil() != null || (user.getFailedLogins() != null && user.getFailedLogins() > 0);
    }

    private static ResponseStatusException invalidSession() {
        return new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Sessão inválida. Faça login novamente.");
    }
}

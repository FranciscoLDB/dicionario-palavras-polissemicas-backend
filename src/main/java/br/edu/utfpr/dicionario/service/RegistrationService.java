package br.edu.utfpr.dicionario.service;

import br.edu.utfpr.dicionario.dto.UserResponse;
import br.edu.utfpr.dicionario.model.Role;
import br.edu.utfpr.dicionario.model.Token;
import br.edu.utfpr.dicionario.model.TokenType;
import br.edu.utfpr.dicionario.model.User;
import br.edu.utfpr.dicionario.model.UserStatus;
import br.edu.utfpr.dicionario.repository.TokenRepository;
import br.edu.utfpr.dicionario.repository.UserRepository;
import br.edu.utfpr.dicionario.util.EmailNormalizer;
import br.edu.utfpr.dicionario.util.PasswordPolicy;
import br.edu.utfpr.dicionario.util.SecureTokens;
import br.edu.utfpr.dicionario.util.TokenHasher;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

/** Cadastro público e verificação de e-mail (RF-AUTH-01 e RF-AUTH-02). */
@Service
public class RegistrationService {

    static final Duration VERIFICATION_TTL = Duration.ofHours(24);
    static final int MAX_RESENDS_PER_WINDOW = 3;
    static final Duration RESEND_WINDOW = Duration.ofHours(1);

    private static final Logger log = LoggerFactory.getLogger(RegistrationService.class);

    private final UserRepository users;
    private final TokenRepository tokens;
    private final PasswordEncoder passwordEncoder;
    private final EmailSender emailSender;
    private final Clock clock;
    private final String frontendUrl;

    public RegistrationService(UserRepository users, TokenRepository tokens, PasswordEncoder passwordEncoder,
                               EmailSender emailSender, Clock clock,
                               @Value("${app.frontend-url}") String frontendUrl) {
        this.users = users;
        this.tokens = tokens;
        this.passwordEncoder = passwordEncoder;
        this.emailSender = emailSender;
        this.clock = clock;
        this.frontendUrl = frontendUrl.replaceAll("/+$", "");
    }

    /** Cria sempre um USER não verificado; o perfil nunca vem do cliente. */
    public UserResponse register(String name, String email, String password) {
        if (!PasswordPolicy.isValid(password)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, PasswordPolicy.DESCRIPTION);
        }

        User user = new User();
        user.setUserId(UUID.randomUUID().toString());
        user.setEmail(EmailNormalizer.normalize(email));
        user.setName(name.strip());
        user.setPasswordHash(passwordEncoder.encode(password));
        user.setRole(Role.USER);
        user.setEmailVerified(false);
        user.setStatus(UserStatus.ACTIVE);
        user.setFailedLogins(0);
        user.setCreatedAt(clock.instant().toString());
        user.setCreatedBy("self");

        if (!users.create(user)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Este e-mail já está cadastrado.");
        }
        log.info("Conta criada (userId={})", user.getUserId());
        sendVerification(user);
        return UserResponse.from(user);
    }

    /** Confirma o e-mail a partir do token do link. Cada token vale uma vez. */
    public void verifyEmail(String rawToken) {
        String hash = TokenHasher.sha256(rawToken);
        Token token = tokens.findByHash(hash)
                .filter(t -> t.getType() == TokenType.EMAIL_VERIFY)
                .orElseThrow(RegistrationService::invalidLink);

        if (!tokens.revokeIfActive(hash) || token.getExpiresAt() <= clock.instant().getEpochSecond()) {
            throw invalidLink();
        }
        users.markEmailVerified(token.getUserId());
        log.info("E-mail verificado (userId={})", token.getUserId());
    }

    /** Reenvia o link para o usuário logado, no máximo 3 vezes por hora. */
    public void resendVerification(String userId) {
        User user = users.findById(userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Sessão inválida."));
        if (user.isVerified()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Este e-mail já foi verificado.");
        }

        Instant now = clock.instant();
        boolean windowOpen = user.getVerificationWindowStart() != null
                && Instant.parse(user.getVerificationWindowStart()).plus(RESEND_WINDOW).isAfter(now);
        int sentInWindow = windowOpen && user.getVerificationSentCount() != null ? user.getVerificationSentCount() : 0;
        if (sentInWindow >= MAX_RESENDS_PER_WINDOW) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS,
                    "Muitos reenvios. Tente de novo em uma hora.");
        }
        users.setVerificationWindow(userId,
                windowOpen ? user.getVerificationWindowStart() : now.toString(), sentInWindow + 1);
        sendVerification(user);
    }

    private void sendVerification(User user) {
        String rawToken = SecureTokens.random();
        Instant now = clock.instant();
        Token token = new Token();
        token.setTokenHash(TokenHasher.sha256(rawToken));
        token.setType(TokenType.EMAIL_VERIFY);
        token.setUserId(user.getUserId());
        token.setExpiresAt(now.plus(VERIFICATION_TTL).getEpochSecond());
        token.setRevoked(false);
        token.setCreatedAt(now.toString());
        tokens.save(token);

        try {
            emailSender.sendVerification(user.getEmail(), user.getName(),
                    frontendUrl + "/verificar-email?token=" + rawToken);
        } catch (RuntimeException e) {
            // A conta já existe; a pessoa pode pedir o reenvio depois de logar.
            log.error("Falha ao enviar e-mail de verificação (userId={}): {}", user.getUserId(), e.toString());
        }
    }

    private static ResponseStatusException invalidLink() {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST,
                "Link de verificação inválido ou vencido. Peça um novo.");
    }
}

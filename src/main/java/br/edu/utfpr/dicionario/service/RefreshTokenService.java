package br.edu.utfpr.dicionario.service;

import br.edu.utfpr.dicionario.model.Token;
import br.edu.utfpr.dicionario.model.TokenType;
import br.edu.utfpr.dicionario.repository.TokenRepository;
import br.edu.utfpr.dicionario.util.TokenHasher;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Optional;

/**
 * Refresh tokens: 32 bytes aleatórios, válidos por 7 dias, de uso único.
 * No banco fica só o SHA-256; o valor real existe apenas no cookie do navegador.
 */
@Service
public class RefreshTokenService {

    public static final Duration TTL = Duration.ofDays(7);
    private static final int TOKEN_BYTES = 32;

    private static final Logger log = LoggerFactory.getLogger(RefreshTokenService.class);

    private final TokenRepository tokens;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();

    public RefreshTokenService(TokenRepository tokens, Clock clock) {
        this.tokens = tokens;
        this.clock = clock;
    }

    /** Cria um token para o usuário e devolve o valor que vai para o cookie. */
    public String issue(String userId) {
        byte[] bytes = new byte[TOKEN_BYTES];
        random.nextBytes(bytes);
        String rawToken = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);

        Instant now = clock.instant();
        Token token = new Token();
        token.setTokenHash(TokenHasher.sha256(rawToken));
        token.setType(TokenType.REFRESH);
        token.setUserId(userId);
        token.setExpiresAt(now.plus(TTL).getEpochSecond());
        token.setRevoked(false);
        token.setCreatedAt(now.toString());
        tokens.save(token);
        return rawToken;
    }

    /**
     * Consome o token (uso único) e devolve o dono dele.
     * Se o token já tinha sido usado, alguém pode tê-lo copiado: todas as sessões
     * do usuário são revogadas e ele precisa logar de novo.
     *
     * @return o userId, ou vazio se o token não vale mais
     */
    public Optional<String> consume(String rawToken) {
        if (rawToken == null || rawToken.isBlank()) {
            return Optional.empty();
        }
        String hash = TokenHasher.sha256(rawToken);
        Optional<Token> found = tokens.findByHash(hash).filter(t -> t.getType() == TokenType.REFRESH);
        if (found.isEmpty()) {
            return Optional.empty();
        }
        Token token = found.get();

        if (!tokens.revokeIfActive(hash)) {
            log.warn("Refresh token reutilizado: revogando todas as sessões (userId={})", token.getUserId());
            tokens.revokeAllOfUser(token.getUserId());
            return Optional.empty();
        }
        if (token.getExpiresAt() <= clock.instant().getEpochSecond()) {
            return Optional.empty();
        }
        return Optional.of(token.getUserId());
    }

    /** Logout: invalida só este token. Não faz nada se ele não existe ou já foi revogado. */
    public void revoke(String rawToken) {
        if (rawToken != null && !rawToken.isBlank()) {
            tokens.revokeIfActive(TokenHasher.sha256(rawToken));
        }
    }

    public void revokeAllOfUser(String userId) {
        tokens.revokeAllOfUser(userId);
    }
}

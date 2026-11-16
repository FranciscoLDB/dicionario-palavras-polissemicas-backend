package br.edu.utfpr.dicionario.service;

import br.edu.utfpr.dicionario.model.Role;
import br.edu.utfpr.dicionario.model.User;
import br.edu.utfpr.dicionario.security.AuthenticatedUser;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.Optional;

/** Emite e valida o access token (JWT HS256, 15 minutos). */
@Service
public class JwtService {

    public static final Duration ACCESS_TOKEN_TTL = Duration.ofMinutes(15);
    static final String ISSUER = "dicionario-api";
    static final int MIN_SECRET_BYTES = 32;

    private static final String CLAIM_ROLE = "role";
    private static final String CLAIM_EMAIL_VERIFIED = "emailVerified";

    private final SecretKey key;
    private final Clock clock;

    @Autowired
    public JwtService(JwtSecretSource secretSource, Clock clock) {
        this(secretSource.get(), clock);
    }

    public JwtService(String secret, Clock clock) {
        byte[] bytes = secret.getBytes(StandardCharsets.UTF_8);
        if (bytes.length < MIN_SECRET_BYTES) {
            throw new IllegalStateException("Segredo do JWT ausente ou curto: são necessários pelo menos "
                    + MIN_SECRET_BYTES + " caracteres.");
        }
        this.key = Keys.hmacShaKeyFor(bytes);
        this.clock = clock;
    }

    public String issue(User user) {
        Instant now = clock.instant();
        return Jwts.builder()
                .issuer(ISSUER)
                .subject(user.getUserId())
                .claim(CLAIM_ROLE, user.getRole().name())
                .claim(CLAIM_EMAIL_VERIFIED, user.isVerified())
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plus(ACCESS_TOKEN_TTL)))
                .signWith(key, Jwts.SIG.HS256)
                .compact();
    }

    /** Vazio se o token for inválido, adulterado, de outro emissor ou estiver vencido. */
    public Optional<AuthenticatedUser> parse(String token) {
        try {
            Claims claims = Jwts.parser()
                    .verifyWith(key)
                    .requireIssuer(ISSUER)
                    .clock(() -> Date.from(clock.instant()))
                    .build()
                    .parseSignedClaims(token)
                    .getPayload();
            return Optional.of(new AuthenticatedUser(
                    claims.getSubject(),
                    Role.valueOf(claims.get(CLAIM_ROLE, String.class)),
                    Boolean.TRUE.equals(claims.get(CLAIM_EMAIL_VERIFIED, Boolean.class))));
        } catch (JwtException | IllegalArgumentException | NullPointerException e) {
            return Optional.empty();
        }
    }
}

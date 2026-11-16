package br.edu.utfpr.dicionario.service;

import br.edu.utfpr.dicionario.model.Role;
import br.edu.utfpr.dicionario.model.User;
import br.edu.utfpr.dicionario.security.AuthenticatedUser;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JwtServiceTest {

    private static final String SECRET = "um-segredo-de-teste-com-mais-de-32-caracteres";
    private static final Instant NOW = Instant.parse("2026-11-16T12:00:00Z");

    private static JwtService serviceAt(String secret, Instant instant) {
        return new JwtService(secret, Clock.fixed(instant, ZoneOffset.UTC));
    }

    private static User user() {
        User user = new User();
        user.setUserId("u-1");
        user.setRole(Role.ADMIN);
        user.setEmailVerified(true);
        return user;
    }

    @Test
    void tokenEmitidoVoltaComOsMesmosDados() {
        JwtService jwt = serviceAt(SECRET, NOW);

        Optional<AuthenticatedUser> parsed = jwt.parse(jwt.issue(user()));

        assertEquals(Optional.of(new AuthenticatedUser("u-1", Role.ADMIN, true)), parsed);
    }

    @Test
    void tokenValeAteQuinzeMinutos() {
        String token = serviceAt(SECRET, NOW).issue(user());

        assertTrue(serviceAt(SECRET, NOW.plus(Duration.ofMinutes(14))).parse(token).isPresent());
        assertTrue(serviceAt(SECRET, NOW.plus(Duration.ofMinutes(16))).parse(token).isEmpty());
    }

    @Test
    void tokenAssinadoComOutroSegredoERecusado() {
        String token = serviceAt("outro-segredo-tambem-com-mais-de-32-caracteres", NOW).issue(user());

        assertTrue(serviceAt(SECRET, NOW).parse(token).isEmpty());
    }

    @Test
    void tokenAdulteradoOuMalFormadoERecusado() {
        JwtService jwt = serviceAt(SECRET, NOW);
        String token = jwt.issue(user());
        String[] partes = token.split("\\.");
        // Troca o conteúdo mantendo a assinatura original
        String adulterado = partes[0] + "." + partes[1].substring(0, partes[1].length() - 2) + "AA." + partes[2];

        assertTrue(jwt.parse(adulterado).isEmpty());
        assertTrue(jwt.parse("isto-nao-e-um-token").isEmpty());
        assertTrue(jwt.parse("").isEmpty());
    }

    @Test
    void segredoCurtoOuAusenteImpedeAInicializacao() {
        assertThrows(IllegalStateException.class, () -> serviceAt("curto", NOW));
        assertThrows(IllegalStateException.class, () -> serviceAt("", NOW));
    }
}

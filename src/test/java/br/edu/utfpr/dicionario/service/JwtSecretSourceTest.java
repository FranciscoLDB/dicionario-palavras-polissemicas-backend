package br.edu.utfpr.dicionario.service;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JwtSecretSourceTest {

    /** Substitui a chamada real ao SSM e registra o que foi pedido. */
    private static class FakeSource extends JwtSecretSource {
        final List<String> requested = new ArrayList<>();

        FakeSource(String secret, String parameterName) {
            super(secret, parameterName, "us-east-2");
        }

        @Override
        protected String fetchFromParameterStore(String name) {
            requested.add(name);
            return "segredo-vindo-do-ssm";
        }
    }

    @Test
    void variavelDeAmbienteTemPrioridadeENaoConsultaOSsm() {
        FakeSource source = new FakeSource("segredo-local", "/tcc/jwt");

        assertEquals("segredo-local", source.get());
        assertTrue(source.requested.isEmpty());
    }

    @Test
    void semVariavelLeOParametroDoSsm() {
        FakeSource source = new FakeSource("", "/tcc-dicionario/dev/jwt-secret");

        assertEquals("segredo-vindo-do-ssm", source.get());
        assertEquals(List.of("/tcc-dicionario/dev/jwt-secret"), source.requested);
    }

    @Test
    void semNenhumaConfiguracaoFalhaComMensagemClara() {
        IllegalStateException e = assertThrows(IllegalStateException.class, () -> new FakeSource("", "").get());

        assertTrue(e.getMessage().contains("JWT_SECRET"));
    }
}

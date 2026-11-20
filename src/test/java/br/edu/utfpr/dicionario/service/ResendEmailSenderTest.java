package br.edu.utfpr.dicionario.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Envio pelo Resend contra um servidor HTTP local que faz o papel da API. */
class ResendEmailSenderTest {

    private static final String LINK = "https://exemplo.cloudfront.net/verificar-email?token=abc123";
    private static final String KEY = "re_teste_123";

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final AtomicReference<String> corpo = new AtomicReference<>();
    private final AtomicReference<String> autorizacao = new AtomicReference<>();
    private final AtomicReference<String> tipo = new AtomicReference<>();
    private volatile int status = 200;
    private volatile String resposta = "{\"id\":\"e-1\"}";
    private HttpServer servidor;

    @BeforeEach
    void subirServidor() throws IOException {
        servidor = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        servidor.createContext("/emails", troca -> {
            corpo.set(new String(troca.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            autorizacao.set(troca.getRequestHeaders().getFirst("Authorization"));
            tipo.set(troca.getRequestHeaders().getFirst("Content-Type"));
            byte[] bytes = resposta.getBytes(StandardCharsets.UTF_8);
            troca.sendResponseHeaders(status, bytes.length);
            troca.getResponseBody().write(bytes);
            troca.close();
        });
        servidor.start();
    }

    @AfterEach
    void pararServidor() {
        servidor.stop(0);
    }

    private ResendEmailSender remetente(String from) {
        URI endpoint = URI.create("http://127.0.0.1:" + servidor.getAddress().getPort() + "/emails");
        return new ResendEmailSender(HttpClient.newHttpClient(), objectMapper, endpoint, KEY, from);
    }

    @Test
    void enviaComChaveRemetenteDestinatarioELink() throws IOException {
        remetente("Dicionário <nao-responda@exemplo.com>").sendVerification("maria@exemplo.com", "Maria", LINK);

        assertEquals("Bearer " + KEY, autorizacao.get());
        assertTrue(tipo.get().startsWith("application/json"));
        JsonNode json = objectMapper.readTree(corpo.get());
        assertEquals("Dicionário <nao-responda@exemplo.com>", json.get("from").asText());
        assertEquals("maria@exemplo.com", json.get("to").get(0).asText());
        assertEquals(1, json.get("to").size());
        assertTrue(json.get("subject").asText().contains("Confirme seu e-mail"));
        assertTrue(json.get("text").asText().contains(LINK));
        assertTrue(json.get("html").asText().contains("href=\"" + LINK + "\""));
    }

    @Test
    void dadosDoUsuarioSaoEscapadosNoHtml() throws IOException {
        remetente("nao-responda@exemplo.com")
                .sendContributionStatus("x@exemplo.com", "<b>Ana</b>", "Banco", "<script>x</script>", "REJECTED", "Já existe");

        JsonNode json = objectMapper.readTree(corpo.get());
        String html = json.get("html").asText();
        assertFalse(html.contains("<script>"));
        assertTrue(html.contains("&lt;script&gt;"));
        assertTrue(json.get("subject").asText().startsWith("Sua sugestão não foi aprovada"));
        assertTrue(json.get("text").asText().contains("Motivo: Já existe"));
    }

    @Test
    void recusaDoResendViraExcecaoSemExporAChave() {
        status = 403;
        resposta = "{\"statusCode\":403,\"name\":\"validation_error\",\"message\":\"You can only send testing emails to your own email address.\"}";

        IllegalStateException erro = assertThrows(IllegalStateException.class,
                () -> remetente("onboarding@resend.dev").sendVerification("x@exemplo.com", "X", LINK));
        assertTrue(erro.getMessage().contains("HTTP 403"));
        assertTrue(erro.getMessage().contains("only send testing emails"));
        assertFalse(erro.getMessage().contains(KEY));
    }

    @Test
    void semRemetenteOuSemChaveNaoInicia() {
        URI endpoint = URI.create("http://127.0.0.1:1/emails");
        assertThrows(IllegalStateException.class,
                () -> new ResendEmailSender(HttpClient.newHttpClient(), objectMapper, endpoint, KEY, ""));
        assertThrows(IllegalStateException.class,
                () -> new ResendEmailSender(HttpClient.newHttpClient(), objectMapper, endpoint, "", "a@b.com"));
    }
}

package br.edu.utfpr.dicionario.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.ssm.SsmClient;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;

/**
 * Envio pelo Resend (https://resend.com), pela API HTTP. Ativo quando EMAIL_PROVIDER=resend.
 * <p>
 * A chave da API vem de:
 * - desenvolvimento local: variável RESEND_API_KEY;
 * - AWS: parâmetro SecureString do SSM indicado por RESEND_API_KEY_PARAMETER, lido uma vez
 *   na inicialização (como o segredo do JWT). A chave nunca fica no código nem em log.
 * <p>
 * O Resend só envia de um domínio verificado na conta. Sem domínio, o remetente
 * "onboarding@resend.dev" entrega apenas para o e-mail do dono da conta do Resend.
 */
@Component
@ConditionalOnProperty(name = "app.email.provider", havingValue = "resend")
public class ResendEmailSender extends TemplatedEmailSender {

    static final String DEFAULT_ENDPOINT = "https://api.resend.com/emails";
    private static final Duration TIMEOUT = Duration.ofSeconds(10);
    /** Trecho máximo da resposta de erro guardado na exceção (o Resend devolve JSON curto). */
    private static final int ERROR_BODY_MAX = 300;

    private final HttpClient http;
    private final ObjectMapper objectMapper;
    private final URI endpoint;
    private final String apiKey;
    private final String from;

    @Autowired
    public ResendEmailSender(ObjectMapper objectMapper,
                             @Value("${app.email.from:}") String from,
                             @Value("${app.email.resend.api-key:}") String apiKey,
                             @Value("${app.email.resend.api-key-parameter:}") String apiKeyParameter,
                             @Value("${app.aws.region}") String region) {
        this(HttpClient.newBuilder().connectTimeout(TIMEOUT).build(), objectMapper, URI.create(DEFAULT_ENDPOINT),
                resolveApiKey(apiKey, apiKeyParameter, region), from);
    }

    ResendEmailSender(HttpClient http, ObjectMapper objectMapper, URI endpoint, String apiKey, String from) {
        if (from == null || from.isBlank()) {
            throw new IllegalStateException("Remetente não configurado: defina EMAIL_FROM.");
        }
        if (apiKey == null || apiKey.isBlank()) {
            throw new IllegalStateException(
                    "Chave do Resend não configurada: defina RESEND_API_KEY (local) ou RESEND_API_KEY_PARAMETER (AWS).");
        }
        this.http = http;
        this.objectMapper = objectMapper;
        this.endpoint = endpoint;
        this.apiKey = apiKey;
        this.from = from;
    }

    private static String resolveApiKey(String apiKey, String parameterName, String region) {
        if (!apiKey.isBlank() || parameterName.isBlank()) {
            return apiKey;
        }
        try (SsmClient ssm = SsmClient.builder()
                .region(Region.of(region))
                .httpClient(UrlConnectionHttpClient.create())
                .build()) {
            return ssm.getParameter(r -> r.name(parameterName).withDecryption(true)).parameter().value();
        }
    }

    @Override
    protected void send(String toEmail, String subject, String text, String html) {
        String body;
        try {
            body = objectMapper.writeValueAsString(Map.of(
                    "from", from,
                    "to", List.of(toEmail),
                    "subject", subject,
                    "text", text,
                    "html", html));
        } catch (IOException e) {
            throw new IllegalStateException("Falha ao montar o e-mail", e);
        }
        HttpRequest request = HttpRequest.newBuilder(endpoint)
                .timeout(TIMEOUT)
                .header("Authorization", "Bearer " + apiKey)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();

        HttpResponse<String> response;
        try {
            response = http.send(request, HttpResponse.BodyHandlers.ofString());
        } catch (IOException e) {
            throw new IllegalStateException("Resend indisponível: " + e.getMessage(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Envio interrompido", e);
        }
        if (response.statusCode() / 100 != 2) {
            String detail = response.body() == null ? "" : response.body();
            if (detail.length() > ERROR_BODY_MAX) {
                detail = detail.substring(0, ERROR_BODY_MAX);
            }
            throw new IllegalStateException("Resend recusou o envio (HTTP " + response.statusCode() + "): " + detail);
        }
    }
}

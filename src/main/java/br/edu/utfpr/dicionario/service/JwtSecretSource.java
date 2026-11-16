package br.edu.utfpr.dicionario.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.ssm.SsmClient;

/**
 * De onde vem o segredo que assina os tokens:
 * - desenvolvimento local e testes: variável JWT_SECRET;
 * - AWS: parâmetro SecureString do SSM Parameter Store, indicado por JWT_SECRET_PARAMETER.
 * O segredo nunca fica no código nem no template.
 */
@Component
public class JwtSecretSource {

    private final String secret;
    private final String parameterName;
    private final String region;

    public JwtSecretSource(@Value("${app.jwt.secret:}") String secret,
                           @Value("${app.jwt.secret-parameter:}") String parameterName,
                           @Value("${app.aws.region}") String region) {
        this.secret = secret;
        this.parameterName = parameterName;
        this.region = region;
    }

    public String get() {
        if (!secret.isBlank()) {
            return secret;
        }
        if (parameterName.isBlank()) {
            throw new IllegalStateException(
                    "Segredo do JWT não configurado: defina JWT_SECRET (local) ou JWT_SECRET_PARAMETER (AWS).");
        }
        return fetchFromParameterStore(parameterName);
    }

    /** Uma única leitura, na inicialização. Separado em método para os testes substituírem. */
    protected String fetchFromParameterStore(String name) {
        try (SsmClient ssm = SsmClient.builder()
                .region(Region.of(region))
                .httpClient(UrlConnectionHttpClient.create())
                .build()) {
            return ssm.getParameter(r -> r.name(name).withDecryption(true)).parameter().value();
        }
    }
}

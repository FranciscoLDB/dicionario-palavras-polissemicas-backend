package br.edu.utfpr.dicionario.service;

import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.ssm.SsmClient;

/** Leitura de segredos do SSM Parameter Store (SecureString), feita uma vez na inicialização. */
final class ParameterStore {

    private ParameterStore() {
    }

    /**
     * O segredo vem da variável local quando ela está preenchida; senão, do parâmetro do SSM.
     * Devolve vazio se nenhum dos dois estiver configurado (quem chama decide se é erro).
     */
    static String secret(String localValue, String parameterName, String region) {
        if (localValue != null && !localValue.isBlank()) {
            return localValue;
        }
        if (parameterName == null || parameterName.isBlank()) {
            return "";
        }
        try (SsmClient ssm = SsmClient.builder()
                .region(Region.of(region))
                .httpClient(UrlConnectionHttpClient.create())
                .build()) {
            return ssm.getParameter(r -> r.name(parameterName).withDecryption(true)).parameter().value();
        }
    }
}

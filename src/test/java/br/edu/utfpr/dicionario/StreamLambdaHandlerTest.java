package br.edu.utfpr.dicionario;

import com.amazonaws.serverless.proxy.internal.testutils.AwsProxyRequestBuilder;
import com.amazonaws.serverless.proxy.internal.testutils.MockLambdaContext;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Simula o evento que o API Gateway (HTTP API v2) envia ao Lambda, sem precisar da AWS. */
class StreamLambdaHandlerTest {

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void healthPeloHandlerDoLambda() throws Exception {
        InputStream evento = new AwsProxyRequestBuilder("/api/health", "GET").toHttpApiV2RequestStream();
        ByteArrayOutputStream saida = new ByteArrayOutputStream();

        new StreamLambdaHandler().handleRequest(evento, saida, new MockLambdaContext());

        JsonNode resposta = mapper.readTree(saida.toByteArray());
        assertEquals(200, resposta.get("statusCode").asInt());
        assertEquals("ok", mapper.readTree(resposta.get("body").asText()).get("status").asText());
    }
}

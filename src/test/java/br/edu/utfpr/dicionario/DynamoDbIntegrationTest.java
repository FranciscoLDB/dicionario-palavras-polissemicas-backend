package br.edu.utfpr.dicionario;

import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.GenericContainer;

/**
 * Base dos testes de integração: a aplicação inteira contra um DynamoDB Local em contêiner.
 * O contêiner e o contexto do Spring são compartilhados entre as classes de teste.
 * Sem Docker os testes são pulados, não falham (o sam build roda os testes).
 */
@SpringBootTest
@AutoConfigureMockMvc
@EnabledIf("br.edu.utfpr.dicionario.DynamoDbIntegrationTest#dockerDisponivel")
public abstract class DynamoDbIntegrationTest {

    private static final GenericContainer<?> DYNAMODB = new GenericContainer<>("amazon/dynamodb-local:latest")
            .withExposedPorts(8000)
            .withCommand("-jar", "DynamoDBLocal.jar", "-inMemory", "-sharedDb");

    public static boolean dockerDisponivel() {
        try {
            return DockerClientFactory.instance().isDockerAvailable();
        } catch (Throwable e) {
            return false;
        }
    }

    @DynamicPropertySource
    static void dynamoProperties(DynamicPropertyRegistry registry) {
        // O contêiner sobe quando o Spring pede o endereço; o Testcontainers o remove ao fim dos testes.
        registry.add("app.dynamodb.endpoint", () -> {
            DYNAMODB.start();
            return "http://" + DYNAMODB.getHost() + ":" + DYNAMODB.getMappedPort(8000);
        });
        registry.add("app.dynamodb.words-table", () -> "words-test");
        registry.add("app.dynamodb.users-table", () -> "users-test");
        registry.add("app.dynamodb.tokens-table", () -> "tokens-test");
    }
}

package br.edu.utfpr.dicionario;

import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.containers.wait.strategy.WaitAllStrategy;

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

    /**
     * MinIO no lugar do S3. A imagem oficial (minio/minio) saiu do Docker Hub; a da Bitnami
     * (congelada em bitnamilegacy) é a mesma MinIO e valida as assinaturas como o S3.
     * Essa imagem sobe a MinIO, configura, para e sobe de novo: esperar só a saúde pode pegar
     * a primeira subida, e a aplicação não cria os buckets. Por isso espera o fim da configuração.
     */
    private static final GenericContainer<?> MINIO = new GenericContainer<>("bitnamilegacy/minio:latest")
            .withExposedPorts(9000)
            .withEnv("MINIO_ROOT_USER", "minioadmin")
            .withEnv("MINIO_ROOT_PASSWORD", "minioadmin")
            .waitingFor(new WaitAllStrategy()
                    .withStrategy(Wait.forLogMessage(".*MinIO setup finished.*", 1))
                    .withStrategy(Wait.forHttp("/minio/health/ready").forPort(9000)));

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
        // MinIO no lugar do S3 (bucket de vídeos enviados); o bucket é criado pela própria aplicação.
        registry.add("app.storage.endpoint", () -> {
            MINIO.start();
            return "http://" + MINIO.getHost() + ":" + MINIO.getMappedPort(9000);
        });
        registry.add("app.storage.uploads-bucket", () -> "uploads-test");
        registry.add("app.storage.images-bucket", () -> "images-test");
        // Imagens lidas direto do MinIO (leitura anônima no bucket), como o CloudFront faz na AWS.
        registry.add("app.images-base-url", () -> {
            MINIO.start();
            return "http://" + MINIO.getHost() + ":" + MINIO.getMappedPort(9000) + "/images-test";
        });
        registry.add("app.dynamodb.words-table", () -> "words-test");
        registry.add("app.dynamodb.users-table", () -> "users-test");
        registry.add("app.dynamodb.tokens-table", () -> "tokens-test");
    }
}

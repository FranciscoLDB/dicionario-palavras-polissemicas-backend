package br.edu.utfpr.dicionario.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3ClientBuilder;
import software.amazon.awssdk.services.s3.S3Configuration;
import software.amazon.awssdk.services.s3.model.CORSRule;
import software.amazon.awssdk.services.s3.model.NoSuchBucketException;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

import java.net.URI;
import java.util.List;

/**
 * Clientes do S3 para o bucket de envios e o de imagens.
 * <p>
 * Sem endpoint configurado, usa o S3 da AWS com as credenciais do ambiente (a role no
 * Lambda). Com endpoint, aponta para o MinIO do desenvolvimento local ou dos testes, com
 * endereços no estilo de caminho (http://localhost:9000/bucket/chave) e credenciais fixas.
 */
@Configuration
public class StorageConfig {

    private static final Logger log = LoggerFactory.getLogger(StorageConfig.class);

    private final String region;
    private final String endpoint;
    private final String accessKey;
    private final String secretKey;

    public StorageConfig(@Value("${app.aws.region}") String region,
                         @Value("${app.storage.endpoint:}") String endpoint,
                         @Value("${app.storage.access-key:minioadmin}") String accessKey,
                         @Value("${app.storage.secret-key:minioadmin}") String secretKey) {
        this.region = region;
        this.endpoint = endpoint;
        this.accessKey = accessKey;
        this.secretKey = secretKey;
    }

    private boolean local() {
        return !endpoint.isBlank();
    }

    @Bean
    public S3Client s3Client() {
        S3ClientBuilder builder = S3Client.builder()
                .region(Region.of(region))
                .httpClient(UrlConnectionHttpClient.create());
        if (local()) {
            builder.endpointOverride(URI.create(endpoint))
                    .forcePathStyle(true)
                    .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create(accessKey, secretKey)));
        }
        return builder.build();
    }

    @Bean
    public S3Presigner s3Presigner() {
        S3Presigner.Builder builder = S3Presigner.builder().region(Region.of(region));
        if (local()) {
            builder.endpointOverride(URI.create(endpoint))
                    .serviceConfiguration(S3Configuration.builder().pathStyleAccessEnabled(true).build())
                    .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create(accessKey, secretKey)));
        }
        return builder.build();
    }

    /**
     * No MinIO local, cria o bucket se ainda não existir. Na AWS o bucket vem do template
     * SAM (com CORS e limpeza automática) e nada é feito aqui.
     */
    @Bean
    public UploadsBucketInitializer uploadsBucketInitializer(S3Client s3,
                                                             @Value("${app.storage.uploads-bucket}") String bucket,
                                                             @Value("${app.storage.images-bucket}") String imagesBucket,
                                                             @Value("${app.storage.cors-origins:http://localhost:3000}") List<String> origins) {
        return new UploadsBucketInitializer(local(), s3, bucket, imagesBucket, origins);
    }

    private static void createIfMissing(S3Client s3, String bucket) {
        try {
            s3.headBucket(r -> r.bucket(bucket));
        } catch (NoSuchBucketException e) {
            s3.createBucket(r -> r.bucket(bucket));
            log.info("Bucket local criado: {}", bucket);
        }
    }

    /** Separado em classe para rodar depois de os clientes existirem, sem atrasar a AWS. */
    public static final class UploadsBucketInitializer {
        UploadsBucketInitializer(boolean local, S3Client s3, String bucket, String imagesBucket, List<String> origins) {
            if (!local) {
                return;
            }
            try {
                createIfMissing(s3, bucket);
                createIfMissing(s3, imagesBucket);
            } catch (RuntimeException e) {
                // MinIO fora do ar: a API sobe mesmo assim; só o envio de arquivos falha.
                log.warn("MinIO indisponível em {}: o envio de arquivos não vai funcionar ({})", bucket, e.toString());
                return;
            }
            try {
                // Imagens publicadas: leitura anônima, como o CloudFront faz na AWS em /img/*.
                s3.putBucketPolicy(r -> r.bucket(imagesBucket).policy("""
                        {"Version":"2012-10-17","Statement":[{"Effect":"Allow","Principal":{"AWS":["*"]},                        "Action":["s3:GetObject"],"Resource":["arn:aws:s3:::%s/*"]}]}""".formatted(imagesBucket)));
            } catch (RuntimeException e) {
                log.warn("Leitura pública do bucket local de imagens não aplicada: {}", e.toString());
            }
            try {
                // O navegador envia direto ao bucket (outro endereço): precisa de CORS para o PUT.
                s3.putBucketCors(r -> r.bucket(bucket).corsConfiguration(c -> c.corsRules(CORSRule.builder()
                        .allowedMethods("PUT", "GET")
                        .allowedOrigins(origins)
                        .allowedHeaders("content-type")
                        .maxAgeSeconds(3000)
                        .build())));
            } catch (RuntimeException e) {
                // Versões do MinIO sem suporte a CORS por bucket já liberam todas as origens.
                log.debug("CORS do bucket local não aplicado: {}", e.toString());
            }
        }
    }
}

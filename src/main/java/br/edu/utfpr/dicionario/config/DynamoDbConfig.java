package br.edu.utfpr.dicionario.config;

import br.edu.utfpr.dicionario.model.EmailLock;
import br.edu.utfpr.dicionario.model.Token;
import br.edu.utfpr.dicionario.model.User;
import br.edu.utfpr.dicionario.model.Word;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.enhanced.dynamodb.DynamoDbEnhancedClient;
import software.amazon.awssdk.enhanced.dynamodb.DynamoDbTable;
import software.amazon.awssdk.enhanced.dynamodb.TableSchema;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.DynamoDbClientBuilder;

import java.net.URI;
import java.time.Clock;

@Configuration
public class DynamoDbConfig {

    /**
     * Sem endpoint configurado, usa a AWS com as credenciais do ambiente (a role no Lambda,
     * o perfil da CLI na máquina local). Com endpoint, aponta para o DynamoDB Local, que
     * aceita qualquer credencial.
     */
    @Bean
    public DynamoDbClient dynamoDbClient(@Value("${app.aws.region}") String region,
                                         @Value("${app.dynamodb.endpoint:}") String endpoint) {
        DynamoDbClientBuilder builder = DynamoDbClient.builder()
                .region(Region.of(region))
                .httpClient(UrlConnectionHttpClient.create());
        if (!endpoint.isBlank()) {
            builder.endpointOverride(URI.create(endpoint))
                    .credentialsProvider(StaticCredentialsProvider.create(
                            AwsBasicCredentials.create("local", "local")));
        }
        return builder.build();
    }

    @Bean
    public DynamoDbEnhancedClient dynamoDbEnhancedClient(DynamoDbClient client) {
        return DynamoDbEnhancedClient.builder().dynamoDbClient(client).build();
    }

    @Bean
    public DynamoDbTable<Word> wordsTable(DynamoDbEnhancedClient enhancedClient,
                                          @Value("${app.dynamodb.words-table}") String tableName) {
        return enhancedClient.table(tableName, TableSchema.fromBean(Word.class));
    }

    @Bean
    public DynamoDbTable<User> usersTable(DynamoDbEnhancedClient enhancedClient,
                                          @Value("${app.dynamodb.users-table}") String tableName) {
        return enhancedClient.table(tableName, TableSchema.fromBean(User.class));
    }

    /** Mesma tabela de usuários, vista como itens de reserva de e-mail. */
    @Bean
    public DynamoDbTable<EmailLock> emailLocksTable(DynamoDbEnhancedClient enhancedClient,
                                                    @Value("${app.dynamodb.users-table}") String tableName) {
        return enhancedClient.table(tableName, TableSchema.fromBean(EmailLock.class));
    }

    @Bean
    public DynamoDbTable<Token> tokensTable(DynamoDbEnhancedClient enhancedClient,
                                            @Value("${app.dynamodb.tokens-table}") String tableName) {
        return enhancedClient.table(tableName, TableSchema.fromBean(Token.class));
    }

    @Bean
    public Clock clock() {
        return Clock.systemUTC();
    }
}

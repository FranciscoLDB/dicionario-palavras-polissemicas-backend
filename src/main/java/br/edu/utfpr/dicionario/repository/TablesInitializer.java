package br.edu.utfpr.dicionario.repository;

import br.edu.utfpr.dicionario.model.Token;
import br.edu.utfpr.dicionario.model.User;
import br.edu.utfpr.dicionario.model.Word;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.enhanced.dynamodb.DynamoDbTable;
import software.amazon.awssdk.enhanced.dynamodb.model.EnhancedGlobalSecondaryIndex;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.ProjectionType;
import software.amazon.awssdk.services.dynamodb.model.ResourceInUseException;

import java.util.ArrayList;
import java.util.List;

/**
 * Cria as tabelas no DynamoDB Local (testes e desenvolvimento).
 * Na AWS as tabelas são criadas pelo template SAM; este código deve espelhar o que está lá.
 */
@Component
public class TablesInitializer {

    private final DynamoDbTable<Word> words;
    private final DynamoDbTable<User> users;
    private final DynamoDbTable<Token> tokens;
    private final DynamoDbClient client;

    public TablesInitializer(DynamoDbTable<Word> words, DynamoDbTable<User> users,
                             DynamoDbTable<Token> tokens, DynamoDbClient client) {
        this.words = words;
        this.users = users;
        this.tokens = tokens;
        this.client = client;
    }

    /** @return nomes das tabelas criadas agora (vazio se todas já existiam) */
    public List<String> createIfMissing() {
        List<String> created = new ArrayList<>();
        if (create(() -> words.createTable(request -> request.globalSecondaryIndices(
                index(Word.LETTER_INDEX, "term", "publishedCount"),
                index(Word.MODERATION_INDEX, "term", "pendingCount"))), words.tableName())) {
            created.add(words.tableName());
        }
        if (create(users::createTable, users.tableName())) {
            created.add(users.tableName());
        }
        // O TTL (expiresAt) é ligado só no template SAM; aqui a validade é conferida no código.
        if (create(() -> tokens.createTable(request -> request.globalSecondaryIndices(
                EnhancedGlobalSecondaryIndex.builder()
                        .indexName(Token.USER_INDEX)
                        .projection(p -> p.projectionType(ProjectionType.KEYS_ONLY))
                        .build())), tokens.tableName())) {
            created.add(tokens.tableName());
        }
        return created;
    }

    private boolean create(Runnable createTable, String tableName) {
        try {
            createTable.run();
        } catch (ResourceInUseException e) {
            return false;
        }
        client.waiter().waitUntilTableExists(r -> r.tableName(tableName));
        return true;
    }

    private static EnhancedGlobalSecondaryIndex index(String name, String... projectedAttributes) {
        return EnhancedGlobalSecondaryIndex.builder()
                .indexName(name)
                .projection(p -> p.projectionType(ProjectionType.INCLUDE).nonKeyAttributes(projectedAttributes))
                .build();
    }
}

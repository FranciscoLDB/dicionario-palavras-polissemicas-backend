package br.edu.utfpr.dicionario.repository;

import br.edu.utfpr.dicionario.model.Word;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.enhanced.dynamodb.DynamoDbTable;
import software.amazon.awssdk.enhanced.dynamodb.model.EnhancedGlobalSecondaryIndex;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.ProjectionType;
import software.amazon.awssdk.services.dynamodb.model.ResourceInUseException;

/**
 * Cria a tabela words no DynamoDB Local (testes e desenvolvimento).
 * Na AWS a tabela é criada pelo template SAM; este código deve espelhar o que está lá.
 */
@Component
public class WordsTableInitializer {

    private final DynamoDbTable<Word> table;
    private final DynamoDbClient client;

    public WordsTableInitializer(DynamoDbTable<Word> table, DynamoDbClient client) {
        this.table = table;
        this.client = client;
    }

    /** @return false se a tabela já existia */
    public boolean createIfMissing() {
        try {
            table.createTable(request -> request.globalSecondaryIndices(
                    index(Word.LETTER_INDEX, "term", "publishedCount"),
                    index(Word.MODERATION_INDEX, "term", "pendingCount")));
        } catch (ResourceInUseException e) {
            return false;
        }
        client.waiter().waitUntilTableExists(r -> r.tableName(table.tableName()));
        return true;
    }

    private static EnhancedGlobalSecondaryIndex index(String name, String... projectedAttributes) {
        return EnhancedGlobalSecondaryIndex.builder()
                .indexName(name)
                .projection(p -> p.projectionType(ProjectionType.INCLUDE).nonKeyAttributes(projectedAttributes))
                .build();
    }
}

package br.edu.utfpr.dicionario.repository;

import br.edu.utfpr.dicionario.model.Word;
import org.springframework.stereotype.Repository;
import software.amazon.awssdk.enhanced.dynamodb.DynamoDbEnhancedClient;
import software.amazon.awssdk.enhanced.dynamodb.DynamoDbIndex;
import software.amazon.awssdk.enhanced.dynamodb.DynamoDbTable;
import software.amazon.awssdk.enhanced.dynamodb.Expression;
import software.amazon.awssdk.enhanced.dynamodb.Key;
import software.amazon.awssdk.enhanced.dynamodb.model.Page;
import software.amazon.awssdk.enhanced.dynamodb.model.PutItemEnhancedRequest;
import software.amazon.awssdk.enhanced.dynamodb.model.QueryConditional;
import software.amazon.awssdk.enhanced.dynamodb.model.QueryEnhancedRequest;
import software.amazon.awssdk.enhanced.dynamodb.model.ReadBatch;
import software.amazon.awssdk.enhanced.dynamodb.model.ScanEnhancedRequest;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.ConditionalCheckFailedException;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Repository
public class WordRepository {

    /** Só palavras com pelo menos um sentido aprovado aparecem no site público. */
    private static final Expression PUBLISHED = Expression.builder()
            .expression("publishedCount > :zero")
            .putExpressionValue(":zero", AttributeValue.fromN("0"))
            .build();

    private static final Expression NOT_EXISTS = Expression.builder()
            .expression("attribute_not_exists(wordId)")
            .build();

    /** Máximo de chaves por chamada de BatchGetItem. */
    private static final int BATCH_GET_MAX = 100;

    private final DynamoDbEnhancedClient enhancedClient;
    private final DynamoDbTable<Word> table;
    private final DynamoDbIndex<Word> letterIndex;

    public WordRepository(DynamoDbEnhancedClient enhancedClient, DynamoDbTable<Word> table) {
        this.enhancedClient = enhancedClient;
        this.table = table;
        this.letterIndex = table.index(Word.LETTER_INDEX);
    }

    public Optional<Word> findById(String wordId) {
        return Optional.ofNullable(table.getItem(Key.builder().partitionValue(wordId).build()));
    }

    /**
     * Itens completos (com os sentidos) de várias palavras, por {@code wordId}.
     * Usa BatchGetItem, que não garante ordem: quem chama reordena. Palavra que deixou de
     * existir simplesmente não vem no mapa.
     */
    public Map<String, Word> findByIds(List<String> wordIds) {
        Map<String, Word> found = new HashMap<>();
        for (int from = 0; from < wordIds.size(); from += BATCH_GET_MAX) {
            ReadBatch.Builder<Word> batch = ReadBatch.builder(Word.class).mappedTableResource(table);
            wordIds.subList(from, Math.min(from + BATCH_GET_MAX, wordIds.size()))
                    .forEach(id -> batch.addGetItem(Key.builder().partitionValue(id).build()));
            // resultsForTable percorre todas as páginas, inclusive as chaves que o DynamoDB
            // devolve como não processadas.
            enhancedClient.batchGetItem(r -> r.addReadBatch(batch.build()))
                    .resultsForTable(table)
                    .forEach(word -> found.put(word.getWordId(), word));
        }
        return found;
    }

    /**
     * Até {@code max} palavras publicadas, em ordem alfabética, percorrendo o índice por
     * letra de {@code firstLetter} a {@code lastLetter} (a mesma letra nos dois para listar
     * uma só). {@code startKey}, quando presente, é a chave da última palavra já entregue e
     * vale para a primeira letra percorrida. Os itens trazem só o que o índice projeta.
     * <p>
     * São consultas (uma ou mais por letra), nunca varredura da tabela. O DynamoDB aplica o
     * limite antes do filtro, então uma chamada pode devolver menos itens que o pedido; por
     * isso repete até completar a quantidade ou acabar a letra.
     */
    public List<Word> findPublished(char firstLetter, char lastLetter, int max,
                                    Map<String, AttributeValue> startKey) {
        List<Word> items = new ArrayList<>();
        Map<String, AttributeValue> lastKey = startKey;
        for (char letter = firstLetter; letter <= lastLetter && items.size() < max; letter++) {
            do {
                QueryEnhancedRequest.Builder request = QueryEnhancedRequest.builder()
                        .queryConditional(QueryConditional.keyEqualTo(
                                Key.builder().partitionValue(String.valueOf(letter)).build()))
                        .filterExpression(PUBLISHED)
                        .limit(max - items.size());
                if (lastKey != null) {
                    request.exclusiveStartKey(lastKey);
                }
                Page<Word> page = letterIndex.query(request.build()).iterator().next();
                items.addAll(page.items());
                lastKey = page.lastEvaluatedKey();
            } while (items.size() < max && lastKey != null);
            lastKey = null; // a letra seguinte começa do início
        }
        return items;
    }

    /**
     * Termos de todas as palavras publicadas, para o índice de busca em memória.
     * Varre o índice por letra (itens pequenos), nunca a tabela principal.
     */
    public List<Word> findAllPublishedTerms() {
        List<Word> items = new ArrayList<>();
        ScanEnhancedRequest request = ScanEnhancedRequest.builder().filterExpression(PUBLISHED).build();
        letterIndex.scan(request).forEach(page -> items.addAll(page.items()));
        return items;
    }

    /** Grava só se a palavra ainda não existir. Devolve false se já existia. */
    public boolean putIfAbsent(Word word) {
        try {
            table.putItem(PutItemEnhancedRequest.builder(Word.class)
                    .item(word)
                    .conditionExpression(NOT_EXISTS)
                    .build());
            return true;
        } catch (ConditionalCheckFailedException e) {
            return false;
        }
    }
}

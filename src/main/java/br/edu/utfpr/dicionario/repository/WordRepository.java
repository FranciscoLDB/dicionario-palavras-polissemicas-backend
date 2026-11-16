package br.edu.utfpr.dicionario.repository;

import br.edu.utfpr.dicionario.model.Word;
import org.springframework.stereotype.Repository;
import software.amazon.awssdk.enhanced.dynamodb.DynamoDbIndex;
import software.amazon.awssdk.enhanced.dynamodb.DynamoDbTable;
import software.amazon.awssdk.enhanced.dynamodb.Expression;
import software.amazon.awssdk.enhanced.dynamodb.Key;
import software.amazon.awssdk.enhanced.dynamodb.model.Page;
import software.amazon.awssdk.enhanced.dynamodb.model.PutItemEnhancedRequest;
import software.amazon.awssdk.enhanced.dynamodb.model.QueryConditional;
import software.amazon.awssdk.enhanced.dynamodb.model.QueryEnhancedRequest;
import software.amazon.awssdk.enhanced.dynamodb.model.ScanEnhancedRequest;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.ConditionalCheckFailedException;

import java.util.ArrayList;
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

    private final DynamoDbTable<Word> table;
    private final DynamoDbIndex<Word> letterIndex;

    public WordRepository(DynamoDbTable<Word> table) {
        this.table = table;
        this.letterIndex = table.index(Word.LETTER_INDEX);
    }

    public Optional<Word> findById(String wordId) {
        return Optional.ofNullable(table.getItem(Key.builder().partitionValue(wordId).build()));
    }

    /** Uma página do índice por letra. Os itens trazem só o que o índice projeta. */
    public record LetterPage(List<Word> items, Map<String, AttributeValue> lastKey) {
    }

    /**
     * Palavras publicadas de uma letra, em ordem alfabética.
     * O DynamoDB aplica o limite antes do filtro, então uma chamada pode devolver menos
     * itens que o pedido; por isso repete até completar a página ou acabar a letra.
     */
    public LetterPage findPublishedByLetter(String letter, int limit, Map<String, AttributeValue> startKey) {
        List<Word> items = new ArrayList<>();
        Map<String, AttributeValue> lastKey = startKey;
        do {
            QueryEnhancedRequest.Builder request = QueryEnhancedRequest.builder()
                    .queryConditional(QueryConditional.keyEqualTo(Key.builder().partitionValue(letter).build()))
                    .filterExpression(PUBLISHED)
                    .limit(limit - items.size());
            if (lastKey != null) {
                request.exclusiveStartKey(lastKey);
            }
            Page<Word> page = letterIndex.query(request.build()).iterator().next();
            items.addAll(page.items());
            lastKey = page.lastEvaluatedKey();
        } while (items.size() < limit && lastKey != null);
        return new LetterPage(items, lastKey);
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

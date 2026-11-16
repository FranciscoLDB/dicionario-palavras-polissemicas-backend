package br.edu.utfpr.dicionario.repository;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Repository;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.CancellationReason;
import software.amazon.awssdk.services.dynamodb.model.KeysAndAttributes;
import software.amazon.awssdk.services.dynamodb.model.Put;
import software.amazon.awssdk.services.dynamodb.model.TransactWriteItem;
import software.amazon.awssdk.services.dynamodb.model.TransactionCanceledException;
import software.amazon.awssdk.services.dynamodb.model.TransactionConflictException;
import software.amazon.awssdk.services.dynamodb.model.Update;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Escrita e leitura das contribuições na tabela de palavras.
 * <p>
 * Usa o cliente de baixo nível, com expressões, e não o modelo {@code Word}/{@code Sense}:
 * aquele modelo não mapeia os dados de contribuição e moderação (de propósito, para a API
 * pública não ter como devolvê-los), então gravar um {@code Word} lido por ele apagaria
 * esses campos. Ver specs/contribuicoes.md, "Você deve".
 */
@Repository
public class ContributionRepository {

    public static final String QUEUE_PENDING = "PENDING";

    /** Resultado de uma tentativa de gravação. */
    public enum Outcome {
        OK,
        /** A palavra já existia: quem chama deve acrescentar o sentido em vez de criar. */
        WORD_EXISTS,
        /** A palavra deixou de existir: quem chama deve criá-la. */
        WORD_MISSING,
        /** O usuário não está ativo ou não tem o e-mail verificado. */
        USER_NOT_ALLOWED,
        /** Outra escrita mexeu nos mesmos itens ao mesmo tempo: basta tentar de novo. */
        CONFLICT
    }

    private static final String CONDITION_FAILED = "ConditionalCheckFailed";
    private static final String CONFLICT = "TransactionConflict";
    private static final int BATCH_GET_MAX = 100;

    private final DynamoDbClient client;
    private final String wordsTable;
    private final String usersTable;

    public ContributionRepository(DynamoDbClient client,
                                  @Value("${app.dynamodb.words-table}") String wordsTable,
                                  @Value("${app.dynamodb.users-table}") String usersTable) {
        this.client = client;
        this.wordsTable = wordsTable;
        this.usersTable = usersTable;
    }

    /** Item completo da palavra (todos os sentidos e campos), em leitura consistente. */
    public Optional<Map<String, AttributeValue>> findWord(String wordId) {
        var response = client.getItem(r -> r.tableName(wordsTable).key(wordKey(wordId)).consistentRead(true));
        return response.hasItem() && !response.item().isEmpty() ? Optional.of(response.item()) : Optional.empty();
    }

    /** Itens completos de várias palavras, por {@code wordId}. As que não existem não vêm. */
    public Map<String, Map<String, AttributeValue>> findWords(Collection<String> wordIds) {
        Map<String, Map<String, AttributeValue>> found = new HashMap<>();
        List<Map<String, AttributeValue>> pending = new ArrayList<>(wordIds.stream().distinct().map(this::wordKey).toList());
        while (!pending.isEmpty()) {
            List<Map<String, AttributeValue>> chunk = pending.subList(0, Math.min(BATCH_GET_MAX, pending.size()));
            var response = client.batchGetItem(r -> r.requestItems(
                    Map.of(wordsTable, KeysAndAttributes.builder().keys(List.copyOf(chunk)).build())));
            response.responses().getOrDefault(wordsTable, List.of())
                    .forEach(item -> found.put(item.get("wordId").s(), item));
            chunk.clear();
            // O DynamoDB pode devolver parte das chaves sem processar; elas voltam para a fila.
            KeysAndAttributes unprocessed = response.unprocessedKeys().get(wordsTable);
            if (unprocessed != null) {
                pending.addAll(unprocessed.keys());
            }
        }
        return found;
    }

    /**
     * Cria a palavra já com o sentido sugerido e registra a referência no usuário,
     * na mesma transação.
     */
    public Outcome createWordWithSense(Map<String, AttributeValue> wordItem, String userId,
                                       Map<String, AttributeValue> contributionRef) {
        TransactWriteItem putWord = TransactWriteItem.builder().put(Put.builder()
                .tableName(wordsTable)
                .item(wordItem)
                .conditionExpression("attribute_not_exists(wordId)")
                .build()).build();
        return write(putWord, userId, contributionRef, Outcome.WORD_EXISTS);
    }

    /**
     * Acrescenta o sentido sugerido a uma palavra existente e registra a referência no
     * usuário, na mesma transação. Não exige a versão da palavra: incluir uma chave nova no
     * mapa e somar contadores não conflita com outras escritas; a versão é só incrementada,
     * para que uma edição de admin em andamento perceba a mudança.
     */
    public Outcome addSense(String wordId, String senseId, Map<String, AttributeValue> sense, String now,
                            String userId, Map<String, AttributeValue> contributionRef) {
        TransactWriteItem updateWord = TransactWriteItem.builder().update(Update.builder()
                .tableName(wordsTable)
                .key(wordKey(wordId))
                .updateExpression("SET senses.#sid = :sense, moderationQueue = :queue, "
                        + "lastSubmittedAt = :now, updatedAt = :now ADD pendingCount :one, version :one")
                .conditionExpression("attribute_exists(wordId) AND attribute_not_exists(senses.#sid)")
                .expressionAttributeNames(Map.of("#sid", senseId))
                .expressionAttributeValues(Map.of(
                        ":sense", AttributeValue.fromM(sense),
                        ":queue", AttributeValue.fromS(QUEUE_PENDING),
                        ":now", AttributeValue.fromS(now),
                        ":one", AttributeValue.fromN("1")))
                .build()).build();
        return write(updateWord, userId, contributionRef, Outcome.WORD_MISSING);
    }

    /**
     * Executa a escrita da palavra junto com a do usuário. A condição no usuário barra conta
     * bloqueada ou não verificada mesmo que o access token ainda esteja válido.
     */
    private Outcome write(TransactWriteItem wordWrite, String userId, Map<String, AttributeValue> contributionRef,
                          Outcome whenWordConditionFails) {
        TransactWriteItem updateUser = TransactWriteItem.builder().update(Update.builder()
                .tableName(usersTable)
                .key(Map.of("userId", AttributeValue.fromS(userId)))
                .updateExpression("SET contributions = list_append(if_not_exists(contributions, :empty), :ref)")
                .conditionExpression("#status = :active AND emailVerified = :yes")
                .expressionAttributeNames(Map.of("#status", "status"))
                .expressionAttributeValues(Map.of(
                        ":empty", AttributeValue.fromL(List.of()),
                        ":ref", AttributeValue.fromL(List.of(AttributeValue.fromM(contributionRef))),
                        ":active", AttributeValue.fromS("ACTIVE"),
                        ":yes", AttributeValue.fromBool(true)))
                .build()).build();
        try {
            client.transactWriteItems(r -> r.transactItems(wordWrite, updateUser));
            return Outcome.OK;
        } catch (TransactionConflictException e) {
            return Outcome.CONFLICT;
        } catch (TransactionCanceledException e) {
            // Os motivos vêm na ordem dos itens: [0] palavra, [1] usuário.
            List<CancellationReason> reasons = e.cancellationReasons();
            if (reasons.stream().anyMatch(r -> CONFLICT.equals(r.code()))) {
                return Outcome.CONFLICT;
            }
            if (reasons.size() > 1 && CONDITION_FAILED.equals(reasons.get(1).code())) {
                return Outcome.USER_NOT_ALLOWED;
            }
            if (!reasons.isEmpty() && CONDITION_FAILED.equals(reasons.get(0).code())) {
                return whenWordConditionFails;
            }
            throw e;
        }
    }

    private Map<String, AttributeValue> wordKey(String wordId) {
        return Map.of("wordId", AttributeValue.fromS(wordId));
    }
}

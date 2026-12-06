package br.edu.utfpr.dicionario.repository;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Repository;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.CancellationReason;
import software.amazon.awssdk.services.dynamodb.model.ConditionalCheckFailedException;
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
    private static final String MODERATION_INDEX = "moderation-index";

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

    // ---------- Moderação ----------

    /**
     * Até {@code max} palavras com sentido aguardando decisão, da contribuição mais antiga
     * para a mais nova. Consulta o índice esparso de moderação; os itens trazem só as chaves,
     * {@code term} e {@code pendingCount}. {@code startKey} é a chave do último item já entregue.
     */
    public List<Map<String, AttributeValue>> findModerationQueue(int max, Map<String, AttributeValue> startKey) {
        List<Map<String, AttributeValue>> items = new ArrayList<>();
        Map<String, AttributeValue> lastKey = startKey;
        do {
            Map<String, AttributeValue> from = lastKey;
            int remaining = max - items.size();
            var response = client.query(r -> {
                r.tableName(wordsTable)
                        .indexName(MODERATION_INDEX)
                        .keyConditionExpression("moderationQueue = :queue")
                        .expressionAttributeValues(Map.of(":queue", AttributeValue.fromS(QUEUE_PENDING)))
                        .scanIndexForward(true)
                        .limit(remaining);
                if (from != null) {
                    r.exclusiveStartKey(from);
                }
            });
            items.addAll(response.items());
            lastKey = response.hasLastEvaluatedKey() && !response.lastEvaluatedKey().isEmpty()
                    ? response.lastEvaluatedKey() : null;
        } while (items.size() < max && lastKey != null);
        return items;
    }

    /**
     * Todas as palavras, só com {@code wordId}, {@code term} e {@code senses}, para o resumo e o
     * histórico da moderação. É uma varredura da tabela: aceitável no tamanho do dicionário (algumas
     * centenas de palavras); se crescer muito, vale um índice próprio para os sentidos decididos.
     */
    public List<Map<String, AttributeValue>> scanWordsWithSenses() {
        List<Map<String, AttributeValue>> items = new ArrayList<>();
        client.scanPaginator(r -> r.tableName(wordsTable)
                        .projectionExpression("wordId, term, senses"))
                .items()
                .forEach(items::add);
        return items;
    }

    /**
     * Altera campos de um sentido e os contadores da palavra em uma única escrita.
     * Só grava se a palavra ainda estiver na versão lida e o sentido em um dos status
     * esperados; os contadores vêm calculados de quem chama, a partir dessa mesma versão.
     *
     * @param senseFields campos do sentido a gravar (nome → valor)
     * @param removeContributionFields campos do bloco {@code contribution} a retirar
     *                                 (ex.: {@code videoKey} depois da decisão)
     * @return false se a palavra mudou desde a leitura ou o sentido não está no status esperado
     */
    public boolean updateSense(String wordId, long expectedVersion, String senseId,
                               Collection<String> expectedStatuses, Map<String, AttributeValue> senseFields,
                               int publishedCount, int pendingCount, String now, String actorId,
                               Collection<String> removeContributionFields) {
        Map<String, String> names = new HashMap<>();
        Map<String, AttributeValue> values = new HashMap<>();
        names.put("#sid", senseId);
        names.put("#status", "status");

        List<String> sets = new ArrayList<>();
        int i = 0;
        for (Map.Entry<String, AttributeValue> field : senseFields.entrySet()) {
            // Nomes por marcador: "status" e "order" são palavras reservadas do DynamoDB.
            names.put("#f" + i, field.getKey());
            values.put(":f" + i, field.getValue());
            sets.add("senses.#sid.#f" + i + " = :f" + i);
            i++;
        }
        sets.add("publishedCount = :published");
        sets.add("pendingCount = :pending");
        sets.add("updatedAt = :now");
        sets.add("updatedBy = :actor");
        values.put(":published", AttributeValue.fromN(Integer.toString(publishedCount)));
        values.put(":pending", AttributeValue.fromN(Integer.toString(pendingCount)));
        values.put(":now", AttributeValue.fromS(now));
        values.put(":actor", AttributeValue.fromS(actorId));
        values.put(":one", AttributeValue.fromN("1"));
        values.put(":version", AttributeValue.fromN(Long.toString(expectedVersion)));

        // A palavra fica na fila enquanto houver sentido em aberto, e sai na mesma escrita em que zera.
        List<String> removes = new ArrayList<>();
        if (pendingCount > 0) {
            sets.add("moderationQueue = :queue");
            values.put(":queue", AttributeValue.fromS(QUEUE_PENDING));
        } else {
            removes.add("moderationQueue");
        }
        // Arquivos enviados são apagados depois da decisão; as referências saem na mesma escrita.
        int removed = 0;
        for (String field : removeContributionFields) {
            names.put("#contrib", "contribution");
            names.put("#r" + removed, field);
            removes.add("senses.#sid.#contrib.#r" + removed);
            removed++;
        }
        String queue = removes.isEmpty() ? "" : " REMOVE " + String.join(", ", removes);

        List<String> statusMarkers = new ArrayList<>();
        int s = 0;
        for (String status : expectedStatuses) {
            values.put(":s" + s, AttributeValue.fromS(status));
            statusMarkers.add(":s" + s);
            s++;
        }

        String update = "SET " + String.join(", ", sets) + queue + " ADD version :one";
        String condition = "version = :version AND senses.#sid.#status IN (" + String.join(", ", statusMarkers) + ")";
        try {
            client.updateItem(r -> r.tableName(wordsTable)
                    .key(wordKey(wordId))
                    .updateExpression(update)
                    .conditionExpression(condition)
                    .expressionAttributeNames(names)
                    .expressionAttributeValues(values));
            return true;
        } catch (ConditionalCheckFailedException e) {
            return false;
        }
    }

    // ---------- Cadastro direto ----------

    /** Cria a palavra; false se o {@code wordId} já existe. */
    public boolean createWord(Map<String, AttributeValue> item) {
        try {
            client.putItem(r -> r.tableName(wordsTable).item(item)
                    .conditionExpression("attribute_not_exists(wordId)"));
            return true;
        } catch (ConditionalCheckFailedException e) {
            return false;
        }
    }

    /**
     * Grava o item inteiro da palavra, montado a partir de uma leitura completa, só se ela
     * ainda estiver na versão lida. Como o item foi lido com todos os atributos, nada se perde.
     *
     * @return false se a palavra mudou (ou sumiu) desde a leitura
     */
    public boolean replaceWord(Map<String, AttributeValue> item, long expectedVersion) {
        try {
            client.putItem(r -> r.tableName(wordsTable).item(item)
                    .conditionExpression(versionCondition(expectedVersion))
                    .expressionAttributeValues(versionValues(expectedVersion)));
            return true;
        } catch (ConditionalCheckFailedException e) {
            return false;
        }
    }

    /** Remove a palavra, só se ainda estiver na versão lida. */
    public boolean deleteWord(String wordId, long expectedVersion) {
        try {
            client.deleteItem(r -> r.tableName(wordsTable).key(wordKey(wordId))
                    .conditionExpression(versionCondition(expectedVersion))
                    .expressionAttributeValues(versionValues(expectedVersion)));
            return true;
        } catch (ConditionalCheckFailedException e) {
            return false;
        }
    }

    /** Itens antigos sem {@code version} contam como versão 0. */
    private static String versionCondition(long expectedVersion) {
        return expectedVersion == 0
                ? "attribute_exists(wordId) AND (attribute_not_exists(version) OR version = :version)"
                : "version = :version";
    }

    private static Map<String, AttributeValue> versionValues(long expectedVersion) {
        return Map.of(":version", AttributeValue.fromN(Long.toString(expectedVersion)));
    }

    private Map<String, AttributeValue> wordKey(String wordId) {
        return Map.of("wordId", AttributeValue.fromS(wordId));
    }
}

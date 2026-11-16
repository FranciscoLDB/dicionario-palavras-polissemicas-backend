package br.edu.utfpr.dicionario.repository;

import br.edu.utfpr.dicionario.model.EmailLock;
import br.edu.utfpr.dicionario.model.Role;
import br.edu.utfpr.dicionario.model.User;
import br.edu.utfpr.dicionario.model.UserStatus;
import org.springframework.stereotype.Repository;
import software.amazon.awssdk.enhanced.dynamodb.DynamoDbEnhancedClient;
import software.amazon.awssdk.enhanced.dynamodb.DynamoDbTable;
import software.amazon.awssdk.enhanced.dynamodb.Expression;
import software.amazon.awssdk.enhanced.dynamodb.Key;
import software.amazon.awssdk.enhanced.dynamodb.model.ScanEnhancedRequest;
import software.amazon.awssdk.enhanced.dynamodb.model.TransactDeleteItemEnhancedRequest;
import software.amazon.awssdk.enhanced.dynamodb.model.TransactPutItemEnhancedRequest;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.ReturnValue;
import software.amazon.awssdk.services.dynamodb.model.TransactionCanceledException;

import java.util.List;
import java.util.Map;
import java.util.Optional;

@Repository
public class UserRepository {

    private static final Expression NOT_EXISTS = Expression.builder()
            .expression("attribute_not_exists(userId)")
            .build();

    private final DynamoDbClient client;
    private final DynamoDbEnhancedClient enhancedClient;
    private final DynamoDbTable<User> users;
    private final DynamoDbTable<EmailLock> emailLocks;

    public UserRepository(DynamoDbClient client, DynamoDbEnhancedClient enhancedClient,
                          DynamoDbTable<User> users, DynamoDbTable<EmailLock> emailLocks) {
        this.client = client;
        this.enhancedClient = enhancedClient;
        this.users = users;
        this.emailLocks = emailLocks;
    }

    public Optional<User> findById(String userId) {
        return Optional.ofNullable(users.getItem(r -> r.key(key(userId)).consistentRead(true)));
    }

    /** @param normalizedEmail e-mail já normalizado */
    public Optional<User> findByEmail(String normalizedEmail) {
        EmailLock lock = emailLocks.getItem(r -> r.key(key(EmailLock.keyFor(normalizedEmail))).consistentRead(true));
        return lock == null ? Optional.empty() : findById(lock.getOwnerId());
    }

    /**
     * Grava o usuário e a reserva do e-mail na mesma transação.
     * @return false se o e-mail já pertence a outro usuário
     */
    public boolean create(User user) {
        try {
            enhancedClient.transactWriteItems(tx -> tx
                    .addPutItem(emailLocks, TransactPutItemEnhancedRequest.builder(EmailLock.class)
                            .item(EmailLock.of(user.getEmail(), user.getUserId()))
                            .conditionExpression(NOT_EXISTS)
                            .build())
                    .addPutItem(users, TransactPutItemEnhancedRequest.builder(User.class)
                            .item(user)
                            .conditionExpression(NOT_EXISTS)
                            .build()));
            return true;
        } catch (TransactionCanceledException e) {
            return false;
        }
    }

    /** Sobrescreve um usuário existente (o e-mail não pode mudar por aqui). */
    public void save(User user) {
        users.putItem(user);
    }

    /**
     * Soma 1 às falhas de login, de forma atômica no DynamoDB: tentativas simultâneas
     * não se sobrescrevem, então não dá para ganhar tentativas extras em paralelo.
     *
     * @return o total de falhas depois da soma
     */
    public int incrementFailedLogins(String userId) {
        var response = client.updateItem(r -> r
                .tableName(users.tableName())
                .key(Map.of("userId", AttributeValue.fromS(userId)))
                .updateExpression("ADD failedLogins :one")
                .conditionExpression("attribute_exists(userId)")
                .expressionAttributeValues(Map.of(":one", AttributeValue.fromN("1")))
                .returnValues(ReturnValue.UPDATED_NEW));
        return Integer.parseInt(response.attributes().get("failedLogins").n());
    }

    /** Bloqueia o login até o instante informado e zera a contagem de falhas. */
    public void lockUntil(String userId, String lockedUntil) {
        client.updateItem(r -> r
                .tableName(users.tableName())
                .key(Map.of("userId", AttributeValue.fromS(userId)))
                .updateExpression("SET lockedUntil = :until, failedLogins = :zero")
                .conditionExpression("attribute_exists(userId)")
                .expressionAttributeValues(Map.of(
                        ":until", AttributeValue.fromS(lockedUntil),
                        ":zero", AttributeValue.fromN("0"))));
    }

    public void clearLoginFailures(String userId) {
        client.updateItem(r -> r
                .tableName(users.tableName())
                .key(Map.of("userId", AttributeValue.fromS(userId)))
                .updateExpression("SET failedLogins = :zero REMOVE lockedUntil")
                .conditionExpression("attribute_exists(userId)")
                .expressionAttributeValues(Map.of(":zero", AttributeValue.fromN("0"))));
    }

    public void markEmailVerified(String userId) {
        client.updateItem(r -> r
                .tableName(users.tableName())
                .key(Map.of("userId", AttributeValue.fromS(userId)))
                .updateExpression("SET emailVerified = :yes")
                .conditionExpression("attribute_exists(userId)")
                .expressionAttributeValues(Map.of(":yes", AttributeValue.fromBool(true))));
    }

    /** Registra quantos e-mails de verificação foram reenviados na janela atual. */
    public void setVerificationWindow(String userId, String windowStart, int sentCount) {
        client.updateItem(r -> r
                .tableName(users.tableName())
                .key(Map.of("userId", AttributeValue.fromS(userId)))
                .updateExpression("SET verificationWindowStart = :start, verificationSentCount = :count")
                .conditionExpression("attribute_exists(userId)")
                .expressionAttributeValues(Map.of(
                        ":start", AttributeValue.fromS(windowStart),
                        ":count", AttributeValue.fromN(Integer.toString(sentCount)))));
    }

    public void updateRoleAndStatus(String userId, Role role, UserStatus status) {
        client.updateItem(r -> r
                .tableName(users.tableName())
                .key(Map.of("userId", AttributeValue.fromS(userId)))
                .updateExpression("SET #role = :role, #status = :status")
                .conditionExpression("attribute_exists(userId)")
                .expressionAttributeNames(Map.of("#role", "role", "#status", "status"))
                .expressionAttributeValues(Map.of(
                        ":role", AttributeValue.fromS(role.name()),
                        ":status", AttributeValue.fromS(status.name()))));
    }

    /** Remove o usuário e libera o e-mail dele, na mesma transação. */
    public void delete(User user) {
        enhancedClient.transactWriteItems(tx -> tx
                .addDeleteItem(users, TransactDeleteItemEnhancedRequest.builder()
                        .key(key(user.getUserId())).build())
                .addDeleteItem(emailLocks, TransactDeleteItemEnhancedRequest.builder()
                        .key(key(EmailLock.keyFor(user.getEmail()))).build()));
    }

    public boolean existsWithRole(Role role) {
        return !findByRole(role).isEmpty();
    }

    /**
     * Varre a tabela inteira. Aceitável para o portal de administração enquanto a base é
     * pequena; se crescer, trocar por um índice por perfil.
     */
    public List<User> findByRole(Role role) {
        ScanEnhancedRequest request = ScanEnhancedRequest.builder()
                .filterExpression(Expression.builder()
                        .expression("#role = :role")
                        .putExpressionName("#role", "role")
                        .putExpressionValue(":role", AttributeValue.fromS(role.name()))
                        .build())
                .build();
        return users.scan(request).items().stream().toList();
    }

    private static Key key(String partitionValue) {
        return Key.builder().partitionValue(partitionValue).build();
    }
}

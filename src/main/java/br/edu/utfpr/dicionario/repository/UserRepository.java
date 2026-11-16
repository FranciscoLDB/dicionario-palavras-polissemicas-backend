package br.edu.utfpr.dicionario.repository;

import br.edu.utfpr.dicionario.model.EmailLock;
import br.edu.utfpr.dicionario.model.Role;
import br.edu.utfpr.dicionario.model.User;
import org.springframework.stereotype.Repository;
import software.amazon.awssdk.enhanced.dynamodb.DynamoDbEnhancedClient;
import software.amazon.awssdk.enhanced.dynamodb.DynamoDbTable;
import software.amazon.awssdk.enhanced.dynamodb.Expression;
import software.amazon.awssdk.enhanced.dynamodb.Key;
import software.amazon.awssdk.enhanced.dynamodb.model.ScanEnhancedRequest;
import software.amazon.awssdk.enhanced.dynamodb.model.TransactPutItemEnhancedRequest;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.TransactionCanceledException;

import java.util.Optional;

@Repository
public class UserRepository {

    private static final Expression NOT_EXISTS = Expression.builder()
            .expression("attribute_not_exists(userId)")
            .build();

    private final DynamoDbEnhancedClient enhancedClient;
    private final DynamoDbTable<User> users;
    private final DynamoDbTable<EmailLock> emailLocks;

    public UserRepository(DynamoDbEnhancedClient enhancedClient, DynamoDbTable<User> users,
                          DynamoDbTable<EmailLock> emailLocks) {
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

    /** Varre a tabela; aceitável porque só o seed usa e a tabela é pequena. */
    public boolean existsWithRole(Role role) {
        ScanEnhancedRequest request = ScanEnhancedRequest.builder()
                .filterExpression(Expression.builder()
                        .expression("#role = :role")
                        .putExpressionName("#role", "role")
                        .putExpressionValue(":role", AttributeValue.fromS(role.name()))
                        .build())
                .build();
        return users.scan(request).items().stream().findAny().isPresent();
    }

    private static Key key(String partitionValue) {
        return Key.builder().partitionValue(partitionValue).build();
    }
}

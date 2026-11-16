package br.edu.utfpr.dicionario.model;

import software.amazon.awssdk.enhanced.dynamodb.mapper.annotations.DynamoDbBean;
import software.amazon.awssdk.enhanced.dynamodb.mapper.annotations.DynamoDbPartitionKey;

/**
 * Item de reserva de e-mail, guardado na própria tabela users com a chave "EMAIL#e-mail".
 * Garante e-mail único (a chave do usuário é o userId, e um índice não impede duplicatas)
 * e serve de atalho consistente para achar o usuário pelo e-mail.
 */
@DynamoDbBean
public class EmailLock {

    private static final String PREFIX = "EMAIL#";

    private String userId;
    private String ownerId;

    public static String keyFor(String normalizedEmail) {
        return PREFIX + normalizedEmail;
    }

    public static EmailLock of(String normalizedEmail, String ownerId) {
        EmailLock lock = new EmailLock();
        lock.setUserId(keyFor(normalizedEmail));
        lock.setOwnerId(ownerId);
        return lock;
    }

    /** Chave do item: "EMAIL#" + e-mail (ocupa o lugar do userId na tabela). */
    @DynamoDbPartitionKey
    public String getUserId() { return userId; }
    public void setUserId(String userId) { this.userId = userId; }

    /** userId do dono do e-mail. */
    public String getOwnerId() { return ownerId; }
    public void setOwnerId(String ownerId) { this.ownerId = ownerId; }
}

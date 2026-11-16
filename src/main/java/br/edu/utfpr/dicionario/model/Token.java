package br.edu.utfpr.dicionario.model;

import software.amazon.awssdk.enhanced.dynamodb.mapper.annotations.DynamoDbBean;
import software.amazon.awssdk.enhanced.dynamodb.mapper.annotations.DynamoDbPartitionKey;
import software.amazon.awssdk.enhanced.dynamodb.mapper.annotations.DynamoDbSecondaryPartitionKey;

/** Item da tabela tokens. O token em si nunca é gravado, só o SHA-256 dele. */
@DynamoDbBean
public class Token {

    public static final String USER_INDEX = "user-index";

    private String tokenHash;
    private TokenType type;
    private String userId;
    private Long expiresAt;
    private Boolean revoked;
    private String createdAt;

    @DynamoDbPartitionKey
    public String getTokenHash() { return tokenHash; }
    public void setTokenHash(String tokenHash) { this.tokenHash = tokenHash; }

    public TokenType getType() { return type; }
    public void setType(TokenType type) { this.type = type; }

    @DynamoDbSecondaryPartitionKey(indexNames = USER_INDEX)
    public String getUserId() { return userId; }
    public void setUserId(String userId) { this.userId = userId; }

    /** Segundos desde 1970 (formato exigido pelo TTL do DynamoDB, que apaga o item depois). */
    public Long getExpiresAt() { return expiresAt; }
    public void setExpiresAt(Long expiresAt) { this.expiresAt = expiresAt; }

    /** true depois de usado (rotação), do logout ou da revogação de todas as sessões. */
    public Boolean getRevoked() { return revoked; }
    public void setRevoked(Boolean revoked) { this.revoked = revoked; }

    public String getCreatedAt() { return createdAt; }
    public void setCreatedAt(String createdAt) { this.createdAt = createdAt; }
}

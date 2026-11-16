package br.edu.utfpr.dicionario.repository;

import br.edu.utfpr.dicionario.model.Token;
import org.springframework.stereotype.Repository;
import software.amazon.awssdk.enhanced.dynamodb.DynamoDbIndex;
import software.amazon.awssdk.enhanced.dynamodb.DynamoDbTable;
import software.amazon.awssdk.enhanced.dynamodb.Expression;
import software.amazon.awssdk.enhanced.dynamodb.Key;
import software.amazon.awssdk.enhanced.dynamodb.model.QueryConditional;
import software.amazon.awssdk.enhanced.dynamodb.model.UpdateItemEnhancedRequest;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.ConditionalCheckFailedException;

import java.util.Optional;

@Repository
public class TokenRepository {

    private static final Expression NOT_REVOKED = Expression.builder()
            .expression("revoked = :no")
            .putExpressionValue(":no", AttributeValue.fromBool(false))
            .build();

    private final DynamoDbTable<Token> tokens;
    private final DynamoDbIndex<Token> userIndex;

    public TokenRepository(DynamoDbTable<Token> tokens) {
        this.tokens = tokens;
        this.userIndex = tokens.index(Token.USER_INDEX);
    }

    public void save(Token token) {
        tokens.putItem(token);
    }

    public Optional<Token> findByHash(String tokenHash) {
        return Optional.ofNullable(tokens.getItem(r -> r.key(key(tokenHash)).consistentRead(true)));
    }

    /**
     * Marca o token como revogado, só se ainda não estava.
     * A condição é verificada pelo DynamoDB na própria escrita: de duas requisições
     * simultâneas com o mesmo token, só uma recebe true.
     *
     * @return false se o token já estava revogado (ou não existe)
     */
    public boolean revokeIfActive(String tokenHash) {
        try {
            tokens.updateItem(UpdateItemEnhancedRequest.builder(Token.class)
                    .item(revokedMarker(tokenHash))
                    .ignoreNulls(true)
                    .conditionExpression(NOT_REVOKED)
                    .build());
            return true;
        } catch (ConditionalCheckFailedException e) {
            return false;
        }
    }

    /** Revoga todos os tokens do usuário (todas as sessões, em todos os aparelhos). */
    public void revokeAllOfUser(String userId) {
        userIndex.query(QueryConditional.keyEqualTo(key(userId)))
                .forEach(page -> page.items().forEach(t -> revokeIfActive(t.getTokenHash())));
    }

    private static Token revokedMarker(String tokenHash) {
        Token marker = new Token();
        marker.setTokenHash(tokenHash);
        marker.setRevoked(true);
        return marker;
    }

    private static Key key(String partitionValue) {
        return Key.builder().partitionValue(partitionValue).build();
    }
}

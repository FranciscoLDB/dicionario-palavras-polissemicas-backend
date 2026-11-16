package br.edu.utfpr.dicionario.model;

import software.amazon.awssdk.enhanced.dynamodb.mapper.annotations.DynamoDbBean;

/**
 * Referência a uma contribuição, guardada na lista {@code contributions} do usuário.
 * A contribuição em si fica dentro do sentido, no item da palavra (docs/DATA_MODEL.md).
 */
@DynamoDbBean
public class ContributionRef {

    private String wordId;
    private String senseId;
    private String submittedAt;

    public String getWordId() { return wordId; }
    public void setWordId(String wordId) { this.wordId = wordId; }

    public String getSenseId() { return senseId; }
    public void setSenseId(String senseId) { this.senseId = senseId; }

    public String getSubmittedAt() { return submittedAt; }
    public void setSubmittedAt(String submittedAt) { this.submittedAt = submittedAt; }
}

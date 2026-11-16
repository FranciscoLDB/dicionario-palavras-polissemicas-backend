package br.edu.utfpr.dicionario.model;

import software.amazon.awssdk.enhanced.dynamodb.mapper.annotations.DynamoDbBean;
import software.amazon.awssdk.enhanced.dynamodb.mapper.annotations.DynamoDbPartitionKey;
import software.amazon.awssdk.enhanced.dynamodb.mapper.annotations.DynamoDbSecondaryPartitionKey;
import software.amazon.awssdk.enhanced.dynamodb.mapper.annotations.DynamoDbSecondarySortKey;

import java.util.Map;

/** Item da tabela words. Ver docs/DATA_MODEL.md. */
@DynamoDbBean
public class Word {

    public static final String LETTER_INDEX = "letter-index";
    public static final String MODERATION_INDEX = "moderation-index";

    private String wordId;
    private String term;
    private String normalizedTerm;
    private String firstLetter;
    private Integer publishedCount;
    private Integer pendingCount;
    private String moderationQueue;
    private String lastSubmittedAt;
    private Map<String, Sense> senses;
    private Long version;
    private String createdAt;
    private String updatedAt;

    @DynamoDbPartitionKey
    public String getWordId() { return wordId; }
    public void setWordId(String wordId) { this.wordId = wordId; }

    public String getTerm() { return term; }
    public void setTerm(String term) { this.term = term; }

    @DynamoDbSecondarySortKey(indexNames = LETTER_INDEX)
    public String getNormalizedTerm() { return normalizedTerm; }
    public void setNormalizedTerm(String normalizedTerm) { this.normalizedTerm = normalizedTerm; }

    @DynamoDbSecondaryPartitionKey(indexNames = LETTER_INDEX)
    public String getFirstLetter() { return firstLetter; }
    public void setFirstLetter(String firstLetter) { this.firstLetter = firstLetter; }

    public Integer getPublishedCount() { return publishedCount; }
    public void setPublishedCount(Integer publishedCount) { this.publishedCount = publishedCount; }

    public Integer getPendingCount() { return pendingCount; }
    public void setPendingCount(Integer pendingCount) { this.pendingCount = pendingCount; }

    /** Atributo esparso: só existe quando há sentido pendente. */
    @DynamoDbSecondaryPartitionKey(indexNames = MODERATION_INDEX)
    public String getModerationQueue() { return moderationQueue; }
    public void setModerationQueue(String moderationQueue) { this.moderationQueue = moderationQueue; }

    @DynamoDbSecondarySortKey(indexNames = MODERATION_INDEX)
    public String getLastSubmittedAt() { return lastSubmittedAt; }
    public void setLastSubmittedAt(String lastSubmittedAt) { this.lastSubmittedAt = lastSubmittedAt; }

    public Map<String, Sense> getSenses() { return senses; }
    public void setSenses(Map<String, Sense> senses) { this.senses = senses; }

    public Long getVersion() { return version; }
    public void setVersion(Long version) { this.version = version; }

    public String getCreatedAt() { return createdAt; }
    public void setCreatedAt(String createdAt) { this.createdAt = createdAt; }

    public String getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(String updatedAt) { this.updatedAt = updatedAt; }

    public boolean isPublished() {
        return publishedCount != null && publishedCount > 0;
    }
}

package br.edu.utfpr.dicionario.model;

import software.amazon.awssdk.enhanced.dynamodb.mapper.annotations.DynamoDbBean;

/**
 * Um sentido da palavra (valor do mapa {@code senses} no item da tabela words).
 * Os dados de contribuição e moderação não são mapeados aqui de propósito:
 * a API pública não tem como devolver o que esta classe não lê.
 */
@DynamoDbBean
public class Sense {

    public static final String STATUS_APPROVED = "APPROVED";
    public static final String STATUS_PENDING = "PENDING";
    public static final String STATUS_IN_RECORDING = "IN_RECORDING";

    private String senseId;
    private String title;
    private String explanation;
    private String example;
    private String youtubeVideoId;
    private String imageKey;
    private String grammaticalClass;
    private String category;
    private String source;
    private Integer order;
    private String status;

    public String getSenseId() { return senseId; }
    public void setSenseId(String senseId) { this.senseId = senseId; }

    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }

    public String getExplanation() { return explanation; }
    public void setExplanation(String explanation) { this.explanation = explanation; }

    public String getExample() { return example; }
    public void setExample(String example) { this.example = example; }

    public String getYoutubeVideoId() { return youtubeVideoId; }
    public void setYoutubeVideoId(String youtubeVideoId) { this.youtubeVideoId = youtubeVideoId; }

    public String getImageKey() { return imageKey; }
    public void setImageKey(String imageKey) { this.imageKey = imageKey; }

    public String getGrammaticalClass() { return grammaticalClass; }
    public void setGrammaticalClass(String grammaticalClass) { this.grammaticalClass = grammaticalClass; }

    /** Categoria temática (ex.: "Saúde e corpo"); texto livre, opcional. */
    public String getCategory() { return category; }
    public void setCategory(String category) { this.category = category; }

    public String getSource() { return source; }
    public void setSource(String source) { this.source = source; }

    public Integer getOrder() { return order; }
    public void setOrder(Integer order) { this.order = order; }

    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
}

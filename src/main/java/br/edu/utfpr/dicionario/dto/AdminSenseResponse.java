package br.edu.utfpr.dicionario.dto;

/**
 * Sentido como o portal de administração vê: qualquer status, com os dados de moderação.
 * {@code imageKey} é o valor gravado (o que se reenvia para manter a imagem); {@code imageUrl},
 * o endereço para exibir.
 */
public record AdminSenseResponse(String senseId, String title, String explanation, String example,
                                 String grammaticalClass, String category, String youtubeVideoId, String imageKey,
                                 String imageUrl,
                                 String source, Integer order, String status,
                                 String reviewedBy, String reviewedAt, String reviewNote,
                                 AdminContributionInfo contribution) {
}

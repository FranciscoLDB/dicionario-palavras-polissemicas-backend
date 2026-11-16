package br.edu.utfpr.dicionario.dto;

/** Sentido como o portal de administração vê: qualquer status, com os dados de moderação. */
public record AdminSenseResponse(String senseId, String title, String explanation, String example,
                                 String grammaticalClass, String category, String youtubeVideoId, String imageKey,
                                 String source, Integer order, String status,
                                 String reviewedBy, String reviewedAt, String reviewNote,
                                 AdminContributionInfo contribution) {
}

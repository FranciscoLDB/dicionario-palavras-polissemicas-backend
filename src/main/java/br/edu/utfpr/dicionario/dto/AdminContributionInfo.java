package br.edu.utfpr.dicionario.dto;

/**
 * Dados do pedido de contribuição, visíveis só no portal de administração.
 * {@code videoUrl}: endereço temporário (5 minutos) do vídeo enviado, quando houver.
 * {@code imageKey} e {@code imageUrl}: imagem de apoio enviada pela pessoa, guardada em
 * privado até a decisão. Para publicá-la, a moderação manda esse {@code imageKey} na
 * aprovação ou na edição do sentido; {@code imageUrl} vale 5 minutos.
 */
public record AdminContributionInfo(String submittedBy, String submitterName, String submittedAt,
                                    String type, String mode, String contactEmail,
                                    String videoUrl, String consentAcceptedAt, String consentVersion,
                                    String imageKey, String imageUrl) {
}

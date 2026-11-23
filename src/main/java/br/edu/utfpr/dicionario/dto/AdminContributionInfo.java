package br.edu.utfpr.dicionario.dto;

/**
 * Dados do pedido de contribuição, visíveis só no portal de administração.
 * {@code videoUrl}: endereço temporário (5 minutos) do vídeo enviado, quando houver.
 */
public record AdminContributionInfo(String submittedBy, String submitterName, String submittedAt,
                                    String type, String mode, String contactEmail,
                                    String videoUrl, String consentAcceptedAt, String consentVersion) {
}

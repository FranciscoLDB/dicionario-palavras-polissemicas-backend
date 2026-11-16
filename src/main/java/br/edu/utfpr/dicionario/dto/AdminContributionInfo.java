package br.edu.utfpr.dicionario.dto;

/** Dados do pedido de contribuição, visíveis só no portal de administração. */
public record AdminContributionInfo(String submittedBy, String submitterName, String submittedAt,
                                    String type, String mode, String contactEmail) {
}

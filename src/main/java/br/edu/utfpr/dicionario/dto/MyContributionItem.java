package br.edu.utfpr.dicionario.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

/** Uma linha de "minhas contribuições". Não traz quem moderou nem endereço de arquivo. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record MyContributionItem(String wordId, String term, String senseId, String title,
                                 String type, String mode, String status, String submittedAt,
                                 String reviewedAt, String reviewNote) {
}

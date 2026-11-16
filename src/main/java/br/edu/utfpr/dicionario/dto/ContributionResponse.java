package br.edu.utfpr.dicionario.dto;

import br.edu.utfpr.dicionario.model.ContributionType;

/** Resposta de POST /contributions. */
public record ContributionResponse(String wordId, String senseId, ContributionType type, String status) {
}

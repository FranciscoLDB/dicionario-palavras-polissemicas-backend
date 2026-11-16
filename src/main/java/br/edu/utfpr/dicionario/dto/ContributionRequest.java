package br.edu.utfpr.dicionario.dto;

import br.edu.utfpr.dicionario.model.ContributionMode;

/**
 * Corpo de POST /contributions. Não tem status, tipo, fonte nem autor de propósito:
 * tudo isso é definido pelo servidor. A validação fica no ContributionService.
 */
public record ContributionRequest(String term, String title, String explanation, String example,
                                  String grammaticalClass, ContributionMode mode,
                                  String videoKey, Boolean consentAccepted) {
}

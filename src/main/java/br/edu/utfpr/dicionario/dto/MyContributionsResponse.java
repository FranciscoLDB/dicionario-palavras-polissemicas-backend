package br.edu.utfpr.dicionario.dto;

import java.util.List;

/** Resposta de GET /contributions/mine, da mais recente para a mais antiga. */
public record MyContributionsResponse(List<MyContributionItem> items) {
}

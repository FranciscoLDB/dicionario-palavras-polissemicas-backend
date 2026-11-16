package br.edu.utfpr.dicionario.dto;

import java.util.List;

/** Resposta de GET /words/search?q=. */
public record SearchResponse(String query, List<SearchItem> items) {
}

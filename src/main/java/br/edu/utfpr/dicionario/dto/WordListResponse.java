package br.edu.utfpr.dicionario.dto;

import java.util.List;

/** Resposta de GET /words?letter=. */
public record WordListResponse(List<WordSummary> items, String nextCursor) {
}

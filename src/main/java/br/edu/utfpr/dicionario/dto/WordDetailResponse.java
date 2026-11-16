package br.edu.utfpr.dicionario.dto;

import java.util.List;

/** Resposta de GET /words/{wordId}. */
public record WordDetailResponse(String wordId, String term, List<SenseResponse> senses) {
}

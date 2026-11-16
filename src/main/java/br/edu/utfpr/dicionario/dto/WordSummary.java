package br.edu.utfpr.dicionario.dto;

import java.util.List;

/** Item da listagem: a palavra com os sentidos aprovados, no mesmo formato do detalhe. */
public record WordSummary(String wordId, String term, int senseCount, List<SenseResponse> senses) {
}

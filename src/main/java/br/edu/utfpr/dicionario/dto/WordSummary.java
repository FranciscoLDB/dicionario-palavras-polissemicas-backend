package br.edu.utfpr.dicionario.dto;

/** Item da listagem por letra. */
public record WordSummary(String wordId, String term, int senseCount) {
}

package br.edu.utfpr.dicionario.dto;

/** Item do resultado da busca. */
public record SearchItem(String wordId, String term, MatchType match) {
}

package br.edu.utfpr.dicionario.dto;

/** Um sentido sugerido, com a situação atual (uma linha nas abas da moderação). */
public record ModerationSenseItem(String wordId, String term, String senseId, String title, String status,
                                  String submitterName, String submittedAt, String reviewedAt) {
}

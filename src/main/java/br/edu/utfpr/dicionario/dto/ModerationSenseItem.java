package br.edu.utfpr.dicionario.dto;

/**
 * Um sentido em uma das abas da moderação. Sentido da base inicial ou cadastrado pela equipe não
 * tem quem sugeriu: {@code submitterName} e {@code submittedAt} vêm vazios e {@code source} diz
 * a origem.
 */
public record ModerationSenseItem(String wordId, String term, String senseId, String title, String status,
                                  String source, String submitterName, String submittedAt, String reviewedAt) {
}

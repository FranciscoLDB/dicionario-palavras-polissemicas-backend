package br.edu.utfpr.dicionario.dto;

/**
 * Quantidade de sentidos em cada situação. Pendentes, em gravação e rejeitados só existem em
 * sugestões; {@code approved} inclui também os sentidos da base inicial e os cadastrados pela equipe.
 */
public record ModerationSummary(int pending, int inRecording, int approved, int rejected) {
}

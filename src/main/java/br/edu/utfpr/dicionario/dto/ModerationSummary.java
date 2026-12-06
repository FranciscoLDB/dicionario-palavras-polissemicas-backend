package br.edu.utfpr.dicionario.dto;

/**
 * Quantidade de sentidos sugeridos em cada situação. Sentidos cadastrados pela equipe ou pelo
 * seed não entram.
 */
public record ModerationSummary(int pending, int inRecording, int approved, int rejected) {
}

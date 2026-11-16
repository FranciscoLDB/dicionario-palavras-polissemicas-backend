package br.edu.utfpr.dicionario.dto;

/**
 * Corpo das ações de moderação (marcar para gravação, aprovar, rejeitar).
 * {@code version} é a versão da palavra que o admin estava vendo. Os campos de texto,
 * {@code youtubeVideo} e {@code imageKey} só valem na aprovação.
 */
public record ModerationActionRequest(Long version, String reviewNote, String youtubeVideo,
                                      String title, String explanation, String example,
                                      String grammaticalClass, String imageKey) {
}

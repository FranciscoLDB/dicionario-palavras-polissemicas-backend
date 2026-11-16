package br.edu.utfpr.dicionario.dto;

/** Uma palavra com sentido aguardando decisão. */
public record ModerationQueueItem(String wordId, String term, int pendingCount, String lastSubmittedAt) {
}

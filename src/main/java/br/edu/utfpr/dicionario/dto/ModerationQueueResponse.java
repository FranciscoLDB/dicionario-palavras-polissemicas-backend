package br.edu.utfpr.dicionario.dto;

import java.util.List;

/** Resposta de GET /admin/moderation, da contribuição mais antiga para a mais nova. */
public record ModerationQueueResponse(List<ModerationQueueItem> items, String nextCursor) {
}

package br.edu.utfpr.dicionario.dto;

import java.util.List;

/**
 * Resposta de GET /admin/moderation/senses. Pendentes e em gravação vêm do envio mais antigo
 * para o mais novo; aprovados e rejeitados, da decisão mais recente para a mais antiga.
 */
public record ModerationSensesResponse(List<ModerationSenseItem> items, String nextCursor) {
}

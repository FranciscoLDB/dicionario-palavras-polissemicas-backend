package br.edu.utfpr.dicionario.dto;

import java.util.List;

/**
 * Palavra como o portal de administração vê. {@code version} deve voltar em cada ação,
 * para o servidor recusar a decisão tomada sobre uma versão antiga.
 */
public record AdminWordResponse(String wordId, String term, int publishedCount, int pendingCount,
                                long version, List<AdminSenseResponse> senses) {
}

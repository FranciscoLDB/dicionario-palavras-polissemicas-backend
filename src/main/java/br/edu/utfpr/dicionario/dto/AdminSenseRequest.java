package br.edu.utfpr.dicionario.dto;

/**
 * Corpo de POST /admin/words/{wordId}/senses e de PUT /admin/words/{wordId}/senses/{senseId}.
 * {@code version} é a versão da palavra que o admin está vendo.
 * No PUT, o conteúdo enviado substitui o do sentido: campo opcional ausente é apagado,
 * exceto {@code order} e {@code source}, que ficam como estão.
 */
public record AdminSenseRequest(Long version, String title, String explanation, String example,
                                String grammaticalClass, String category, String youtubeVideo, String imageKey,
                                String source, Integer order) {
}

package br.edu.utfpr.dicionario.dto;

import br.edu.utfpr.dicionario.model.ContributionMode;

/**
 * Corpo de POST /contributions. Não tem status, tipo, fonte nem autor de propósito:
 * tudo isso é definido pelo servidor. A validação fica no ContributionService.
 * Com {@code mode = VIDEO_UPLOAD}: {@code videoKey} (de POST /contributions/uploads),
 * {@code consentAccepted = true} e, opcionalmente, a versão do termo aceito.
 * Com {@code mode = YOUTUBE_LINK}: {@code youtubeVideo} (endereço ou id do vídeo) e
 * {@code consentAccepted = true}.
 * {@code imageKey} (opcional, em qualquer modo): imagem de apoio enviada por
 * POST /contributions/uploads com {@code kind = IMAGE}.
 */
public record ContributionRequest(String term, String title, String explanation, String example,
                                  String grammaticalClass, ContributionMode mode,
                                  String videoKey, Boolean consentAccepted, String consentVersion,
                                  String imageKey, String youtubeVideo) {
}

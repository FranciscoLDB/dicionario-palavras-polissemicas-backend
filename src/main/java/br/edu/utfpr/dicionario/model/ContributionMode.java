package br.edu.utfpr.dicionario.model;

/**
 * Como a pessoa contribui: enviando um vídeo, indicando um vídeo já publicado no YouTube
 * ou pedindo que a equipe grave o sinal.
 */
public enum ContributionMode {
    VIDEO_UPLOAD,
    YOUTUBE_LINK,
    RECORDING_REQUEST
}

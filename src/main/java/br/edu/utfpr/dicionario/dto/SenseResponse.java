package br.edu.utfpr.dicionario.dto;

/** Sentido aprovado, como aparece no detalhe da palavra. */
public record SenseResponse(String senseId, String title, String explanation, String example,
                            String grammaticalClass, String category, String youtubeVideoId, String imageUrl,
                            String source) {
}

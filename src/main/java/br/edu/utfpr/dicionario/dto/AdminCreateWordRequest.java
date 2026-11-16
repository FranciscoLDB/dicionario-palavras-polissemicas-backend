package br.edu.utfpr.dicionario.dto;

/**
 * Corpo de POST /admin/words: a palavra e o primeiro sentido, que já nasce aprovado.
 * {@code source} aceita EQUIPE (padrão) ou INES.
 */
public record AdminCreateWordRequest(String term, String title, String explanation, String example,
                                     String grammaticalClass, String category, String youtubeVideo, String imageKey,
                                     String source, Integer order) {
}

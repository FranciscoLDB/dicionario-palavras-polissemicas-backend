package br.edu.utfpr.dicionario.util;

import java.text.Normalizer;
import java.util.Locale;

/**
 * Única fonte da regra de normalização de termos (seed, listagem e busca usam esta classe).
 * Regra: sem espaços sobrando, minúsculas, sem acentos nem cedilha.
 */
public final class TermNormalizer {

    private TermNormalizer() {
    }

    /** "  Pé de  Moleque " → "pe de moleque". */
    public static String normalize(String text) {
        if (text == null) {
            return "";
        }
        String semAcento = Normalizer.normalize(text, Normalizer.Form.NFD).replaceAll("\\p{M}+", "");
        return semAcento.toLowerCase(Locale.ROOT).replaceAll("\\s+", " ").strip();
    }

    /** "Pé de Moleque" → "pe-de-moleque". */
    public static String wordId(String term) {
        return normalize(term).replace(' ', '-');
    }

    /** Primeira letra do termo já normalizado; vazio se o termo não começa com a–z. */
    public static String firstLetter(String normalizedTerm) {
        if (normalizedTerm == null || normalizedTerm.isEmpty()) {
            return "";
        }
        char c = normalizedTerm.charAt(0);
        return (c >= 'a' && c <= 'z') ? String.valueOf(c) : "";
    }
}

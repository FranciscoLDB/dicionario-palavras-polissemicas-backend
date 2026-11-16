package br.edu.utfpr.dicionario.util;

import java.util.Locale;

public final class EmailNormalizer {

    private EmailNormalizer() {
    }

    /** Sem espaços nas pontas e em minúsculas; usar antes de gravar e antes de buscar. */
    public static String normalize(String email) {
        return email == null ? "" : email.strip().toLowerCase(Locale.ROOT);
    }
}

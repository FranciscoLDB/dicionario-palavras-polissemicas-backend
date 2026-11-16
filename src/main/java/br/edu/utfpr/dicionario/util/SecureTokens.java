package br.edu.utfpr.dicionario.util;

import java.security.SecureRandom;
import java.util.Base64;

public final class SecureTokens {

    private static final int TOKEN_BYTES = 32;
    private static final SecureRandom RANDOM = new SecureRandom();

    private SecureTokens() {
    }

    /** 32 bytes aleatórios em Base64 próprio para URL (43 caracteres), impossível de adivinhar. */
    public static String random() {
        byte[] bytes = new byte[TOKEN_BYTES];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}

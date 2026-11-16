package br.edu.utfpr.dicionario.util;

public final class PasswordPolicy {

    public static final int MIN_LENGTH = 8;
    /** O BCrypt ignora o que passa de 72 bytes; recusar evita senha "aceita" pela metade. */
    public static final int MAX_LENGTH = 72;
    public static final String DESCRIPTION =
            "A senha deve ter de " + MIN_LENGTH + " a " + MAX_LENGTH + " caracteres, com letras e números.";

    private PasswordPolicy() {
    }

    public static boolean isValid(String password) {
        return password != null
                && password.length() >= MIN_LENGTH
                && password.length() <= MAX_LENGTH
                && password.chars().anyMatch(Character::isLetter)
                && password.chars().anyMatch(Character::isDigit);
    }
}

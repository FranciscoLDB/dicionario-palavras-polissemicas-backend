package br.edu.utfpr.dicionario.dto;

/** Corpo de PATCH /admin/words/{wordId}: corrige a grafia de exibição da palavra. */
public record AdminUpdateWordRequest(Long version, String term) {
}

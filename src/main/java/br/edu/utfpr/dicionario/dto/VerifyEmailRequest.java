package br.edu.utfpr.dicionario.dto;

import jakarta.validation.constraints.NotBlank;

/** Corpo de POST /auth/verify-email: o token que veio no link do e-mail. */
public record VerifyEmailRequest(@NotBlank String token) {
}

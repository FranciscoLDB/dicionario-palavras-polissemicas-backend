package br.edu.utfpr.dicionario.dto;

import jakarta.validation.constraints.NotBlank;

/** Corpo de POST /auth/login. */
public record LoginRequest(@NotBlank String email, @NotBlank String password) {
}

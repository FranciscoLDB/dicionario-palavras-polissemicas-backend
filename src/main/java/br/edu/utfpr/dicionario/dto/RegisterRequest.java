package br.edu.utfpr.dicionario.dto;

import br.edu.utfpr.dicionario.util.EmailNormalizer;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Corpo de POST /auth/register. Não tem campo de perfil de propósito: quem se cadastra
 * é sempre USER, e um "role" enviado pelo cliente é ignorado.
 */
public record RegisterRequest(
        @NotBlank @Size(max = 100) String name,
        @NotBlank @Email @Size(max = 254) String email,
        @NotBlank String password) {

    /** Normaliza antes de validar: " Maria@Exemplo.com " é aceito como "maria@exemplo.com". */
    public RegisterRequest {
        name = name == null ? null : name.strip();
        email = EmailNormalizer.normalize(email);
    }
}

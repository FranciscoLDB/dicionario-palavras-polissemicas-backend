package br.edu.utfpr.dicionario.dto;

import br.edu.utfpr.dicionario.util.EmailNormalizer;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Corpo de POST /admin/admins. A senha é provisória, definida pelo MASTER. */
public record CreateAdminRequest(
        @NotBlank @Size(max = 100) String name,
        @NotBlank @Email @Size(max = 254) String email,
        @NotBlank String password) {

    public CreateAdminRequest {
        name = name == null ? null : name.strip();
        email = EmailNormalizer.normalize(email);
    }
}

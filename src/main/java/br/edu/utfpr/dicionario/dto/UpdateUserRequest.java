package br.edu.utfpr.dicionario.dto;

import br.edu.utfpr.dicionario.model.Role;
import br.edu.utfpr.dicionario.model.UserStatus;

/** Corpo de PATCH /admin/users/{id}. Envie só o que quer mudar; pelo menos um campo. */
public record UpdateUserRequest(UserStatus status, Role role) {
}

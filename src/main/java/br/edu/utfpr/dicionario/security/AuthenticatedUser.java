package br.edu.utfpr.dicionario.security;

import br.edu.utfpr.dicionario.model.Role;

/** Quem fez a requisição, conforme o access token (não consulta o banco). */
public record AuthenticatedUser(String userId, Role role, boolean emailVerified) {
}

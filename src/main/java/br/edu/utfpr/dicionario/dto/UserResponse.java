package br.edu.utfpr.dicionario.dto;

import br.edu.utfpr.dicionario.model.Role;
import br.edu.utfpr.dicionario.model.User;

/** Dados do usuário que podem sair da API (nunca o hash da senha). */
public record UserResponse(String userId, String name, String email, Role role, boolean emailVerified) {

    public static UserResponse from(User user) {
        return new UserResponse(user.getUserId(), user.getName(), user.getEmail(), user.getRole(),
                user.isVerified());
    }
}

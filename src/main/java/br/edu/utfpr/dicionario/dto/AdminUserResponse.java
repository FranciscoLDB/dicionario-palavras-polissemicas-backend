package br.edu.utfpr.dicionario.dto;

import br.edu.utfpr.dicionario.model.Role;
import br.edu.utfpr.dicionario.model.User;
import br.edu.utfpr.dicionario.model.UserStatus;

/** Usuário como aparece no portal de administração (nunca o hash da senha). */
public record AdminUserResponse(String userId, String name, String email, Role role, UserStatus status,
                                boolean emailVerified, String createdAt) {

    public static AdminUserResponse from(User user) {
        return new AdminUserResponse(user.getUserId(), user.getName(), user.getEmail(), user.getRole(),
                user.getStatus(), user.isVerified(), user.getCreatedAt());
    }
}

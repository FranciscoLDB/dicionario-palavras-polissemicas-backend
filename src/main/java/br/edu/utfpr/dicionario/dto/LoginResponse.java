package br.edu.utfpr.dicionario.dto;

/** Resposta de POST /auth/login. expiresIn em segundos. */
public record LoginResponse(String accessToken, String tokenType, long expiresIn, UserResponse user) {
}

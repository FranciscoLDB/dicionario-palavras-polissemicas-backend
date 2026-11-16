package br.edu.utfpr.dicionario.controller;

import br.edu.utfpr.dicionario.dto.LoginRequest;
import br.edu.utfpr.dicionario.dto.LoginResponse;
import br.edu.utfpr.dicionario.dto.UserResponse;
import br.edu.utfpr.dicionario.security.AuthenticatedUser;
import br.edu.utfpr.dicionario.service.AuthService;
import jakarta.validation.Valid;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Autenticação (specs/autenticacao.md). */
@RestController
@RequestMapping("/auth")
public class AuthController {

    private final AuthService authService;

    public AuthController(AuthService authService) {
        this.authService = authService;
    }

    @PostMapping("/login")
    public LoginResponse login(@Valid @RequestBody LoginRequest request) {
        return authService.login(request.email(), request.password());
    }

    @GetMapping("/me")
    public UserResponse me(@AuthenticationPrincipal AuthenticatedUser user) {
        return authService.me(user.userId());
    }
}

package br.edu.utfpr.dicionario.controller;

import br.edu.utfpr.dicionario.config.WebConfig;
import br.edu.utfpr.dicionario.dto.LoginRequest;
import br.edu.utfpr.dicionario.dto.LoginResponse;
import br.edu.utfpr.dicionario.dto.RegisterRequest;
import br.edu.utfpr.dicionario.dto.UserResponse;
import br.edu.utfpr.dicionario.dto.VerifyEmailRequest;
import br.edu.utfpr.dicionario.security.AuthenticatedUser;
import br.edu.utfpr.dicionario.service.AuthService;
import br.edu.utfpr.dicionario.service.RefreshTokenService;
import br.edu.utfpr.dicionario.service.RegistrationService;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;

/** Autenticação (specs/autenticacao.md). */
@RestController
@RequestMapping("/auth")
public class AuthController {

    static final String REFRESH_COOKIE = "refreshToken";
    /** O navegador só envia o cookie para as rotas de autenticação. */
    static final String REFRESH_COOKIE_PATH = WebConfig.API_PREFIX + "/auth";

    private final AuthService authService;
    private final RegistrationService registrationService;
    private final boolean cookieSecure;

    public AuthController(AuthService authService, RegistrationService registrationService,
                          @Value("${app.auth.cookie-secure:true}") boolean cookieSecure) {
        this.authService = authService;
        this.registrationService = registrationService;
        this.cookieSecure = cookieSecure;
    }

    @PostMapping("/register")
    public ResponseEntity<UserResponse> register(@Valid @RequestBody RegisterRequest request) {
        UserResponse created = registrationService.register(request.name(), request.email(), request.password());
        return ResponseEntity.status(HttpStatus.CREATED).body(created);
    }

    @PostMapping("/verify-email")
    public ResponseEntity<Void> verifyEmail(@Valid @RequestBody VerifyEmailRequest request) {
        registrationService.verifyEmail(request.token());
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/resend-verification")
    public ResponseEntity<Void> resendVerification(@AuthenticationPrincipal AuthenticatedUser user) {
        registrationService.resendVerification(user.userId());
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/login")
    public ResponseEntity<LoginResponse> login(@Valid @RequestBody LoginRequest request) {
        return withRefreshCookie(authService.login(request.email(), request.password()));
    }

    @PostMapping("/refresh")
    public ResponseEntity<LoginResponse> refresh(
            @CookieValue(name = REFRESH_COOKIE, required = false) String refreshToken) {
        return withRefreshCookie(authService.refresh(refreshToken));
    }

    @PostMapping("/logout")
    public ResponseEntity<Void> logout(
            @CookieValue(name = REFRESH_COOKIE, required = false) String refreshToken) {
        authService.logout(refreshToken);
        return ResponseEntity.noContent()
                .header(HttpHeaders.SET_COOKIE, refreshCookie("", Duration.ZERO).toString())
                .build();
    }

    @GetMapping("/me")
    public UserResponse me(@AuthenticationPrincipal AuthenticatedUser user) {
        return authService.me(user.userId());
    }

    private ResponseEntity<LoginResponse> withRefreshCookie(AuthService.Session session) {
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE,
                        refreshCookie(session.refreshToken(), RefreshTokenService.TTL).toString())
                .body(session.response());
    }

    /**
     * HttpOnly: JavaScript não lê o cookie (protege contra roubo por XSS).
     * SameSite=Strict: outros sites não conseguem fazer o navegador enviá-lo (protege contra CSRF).
     * Duração zero apaga o cookie.
     */
    private ResponseCookie refreshCookie(String value, Duration maxAge) {
        return ResponseCookie.from(REFRESH_COOKIE, value)
                .httpOnly(true)
                .secure(cookieSecure)
                .sameSite("Strict")
                .path(REFRESH_COOKIE_PATH)
                .maxAge(maxAge)
                .build();
    }
}

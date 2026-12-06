package br.edu.utfpr.dicionario.controller;

import br.edu.utfpr.dicionario.dto.AdminUserResponse;
import br.edu.utfpr.dicionario.dto.CreateAdminRequest;
import br.edu.utfpr.dicionario.dto.UpdateUserRequest;
import br.edu.utfpr.dicionario.model.Role;
import br.edu.utfpr.dicionario.security.AuthenticatedUser;
import br.edu.utfpr.dicionario.service.AdminService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Gestão de usuários, só para o MASTER: o SecurityConfig barra os outros perfis nestas rotas
 * e o AdminService confere de novo no banco, além das regras sobre quem pode ser alterado.
 */
@RestController
@RequestMapping("/admin")
public class AdminController {

    private final AdminService adminService;

    public AdminController(AdminService adminService) {
        this.adminService = adminService;
    }

    @GetMapping("/users")
    public List<AdminUserResponse> list(@AuthenticationPrincipal AuthenticatedUser actor,
                                        @RequestParam Role role) {
        return adminService.list(actor.userId(), role);
    }

    @PostMapping("/admins")
    public ResponseEntity<AdminUserResponse> createAdmin(@AuthenticationPrincipal AuthenticatedUser actor,
                                                         @Valid @RequestBody CreateAdminRequest request) {
        AdminUserResponse created = adminService.createAdmin(actor.userId(),
                request.name(), request.email(), request.password());
        return ResponseEntity.status(HttpStatus.CREATED).body(created);
    }

    @PatchMapping("/users/{userId}")
    public AdminUserResponse update(@AuthenticationPrincipal AuthenticatedUser actor,
                                    @PathVariable String userId,
                                    @RequestBody UpdateUserRequest request) {
        return adminService.update(actor.userId(), userId, request.status(), request.role());
    }

    @DeleteMapping("/admins/{userId}")
    public ResponseEntity<Void> deleteAdmin(@AuthenticationPrincipal AuthenticatedUser actor,
                                            @PathVariable String userId) {
        adminService.deleteAdmin(actor.userId(), userId);
        return ResponseEntity.noContent().build();
    }
}

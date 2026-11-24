package br.edu.utfpr.dicionario.controller;

import br.edu.utfpr.dicionario.dto.ImageUploadRequest;
import br.edu.utfpr.dicionario.dto.UploadResponse;
import br.edu.utfpr.dicionario.security.AuthenticatedUser;
import br.edu.utfpr.dicionario.service.ModerationService;
import br.edu.utfpr.dicionario.service.SenseImages;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Envio da imagem do sentido pela equipe (RF-ADM-02 de specs/contribuicoes.md). A chave
 * devolvida vai como {@code imageKey} na aprovação, no cadastro ou na edição do sentido.
 */
@RestController
@RequestMapping("/admin/uploads")
public class AdminUploadController {

    private final SenseImages images;
    private final ModerationService moderation;

    public AdminUploadController(SenseImages images, ModerationService moderation) {
        this.images = images;
        this.moderation = moderation;
    }

    @PostMapping("/image")
    public UploadResponse prepareImage(@AuthenticationPrincipal AuthenticatedUser actor,
                                       @RequestBody ImageUploadRequest request) {
        // Relê o admin no banco: conta bloqueada ou rebaixada perde o acesso na hora.
        moderation.requireActor(actor.userId());
        return images.prepareUpload(actor.userId(), request.contentType(), request.sizeBytes());
    }
}

package br.edu.utfpr.dicionario.controller;

import br.edu.utfpr.dicionario.dto.ContributionRequest;
import br.edu.utfpr.dicionario.dto.ContributionResponse;
import br.edu.utfpr.dicionario.dto.MyContributionsResponse;
import br.edu.utfpr.dicionario.dto.UploadRequest;
import br.edu.utfpr.dicionario.dto.UploadResponse;
import br.edu.utfpr.dicionario.security.AuthenticatedUser;
import br.edu.utfpr.dicionario.service.ContributionService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Sugestões de palavras e sentidos (specs/contribuicoes.md). Exigem login (regra geral do
 * SecurityConfig); o e-mail verificado e a conta ativa são conferidos no ContributionService.
 */
@RestController
@RequestMapping("/contributions")
public class ContributionController {

    private final ContributionService contributionService;

    public ContributionController(ContributionService contributionService) {
        this.contributionService = contributionService;
    }

    @PostMapping
    public ResponseEntity<ContributionResponse> submit(@AuthenticationPrincipal AuthenticatedUser user,
                                                       @RequestBody ContributionRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(contributionService.submit(user.userId(), request));
    }

    /** Endereço temporário para o navegador enviar o vídeo direto ao armazenamento. */
    @PostMapping("/uploads")
    public UploadResponse prepareUpload(@AuthenticationPrincipal AuthenticatedUser user,
                                        @RequestBody UploadRequest request) {
        return contributionService.prepareUpload(user.userId(), request);
    }

    @GetMapping("/mine")
    public MyContributionsResponse mine(@AuthenticationPrincipal AuthenticatedUser user) {
        return contributionService.listMine(user.userId());
    }
}

package br.edu.utfpr.dicionario.controller;

import br.edu.utfpr.dicionario.dto.AdminCreateWordRequest;
import br.edu.utfpr.dicionario.dto.AdminSenseRequest;
import br.edu.utfpr.dicionario.dto.AdminUpdateWordRequest;
import br.edu.utfpr.dicionario.dto.AdminWordResponse;
import br.edu.utfpr.dicionario.security.AuthenticatedUser;
import br.edu.utfpr.dicionario.service.WordAdminService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Cadastro direto de palavras e sentidos pela equipe (RF-ADM-01 de specs/contribuicoes.md).
 * O detalhe da palavra (GET /admin/words/{wordId}) fica no ModerationController.
 */
@RestController
@RequestMapping("/admin/words")
public class WordAdminController {

    private final WordAdminService wordAdminService;

    public WordAdminController(WordAdminService wordAdminService) {
        this.wordAdminService = wordAdminService;
    }

    @PostMapping
    public ResponseEntity<AdminWordResponse> createWord(@AuthenticationPrincipal AuthenticatedUser actor,
                                                        @RequestBody AdminCreateWordRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(wordAdminService.createWord(actor.userId(), request));
    }

    @PatchMapping("/{wordId}")
    public AdminWordResponse updateWord(@AuthenticationPrincipal AuthenticatedUser actor,
                                        @PathVariable String wordId,
                                        @RequestBody AdminUpdateWordRequest request) {
        return wordAdminService.updateTerm(actor.userId(), wordId, request);
    }

    @DeleteMapping("/{wordId}")
    public ResponseEntity<Void> deleteWord(@AuthenticationPrincipal AuthenticatedUser actor,
                                           @PathVariable String wordId,
                                           @RequestParam(required = false) Long version) {
        wordAdminService.deleteWord(actor.userId(), wordId, version);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{wordId}/senses")
    public ResponseEntity<AdminWordResponse> addSense(@AuthenticationPrincipal AuthenticatedUser actor,
                                                      @PathVariable String wordId,
                                                      @RequestBody AdminSenseRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(wordAdminService.addSense(actor.userId(), wordId, request));
    }

    @PutMapping("/{wordId}/senses/{senseId}")
    public AdminWordResponse updateSense(@AuthenticationPrincipal AuthenticatedUser actor,
                                         @PathVariable String wordId, @PathVariable String senseId,
                                         @RequestBody AdminSenseRequest request) {
        return wordAdminService.updateSense(actor.userId(), wordId, senseId, request);
    }

    @DeleteMapping("/{wordId}/senses/{senseId}")
    public ResponseEntity<Void> deleteSense(@AuthenticationPrincipal AuthenticatedUser actor,
                                            @PathVariable String wordId, @PathVariable String senseId,
                                            @RequestParam(required = false) Long version) {
        wordAdminService.deleteSense(actor.userId(), wordId, senseId, version);
        return ResponseEntity.noContent().build();
    }
}

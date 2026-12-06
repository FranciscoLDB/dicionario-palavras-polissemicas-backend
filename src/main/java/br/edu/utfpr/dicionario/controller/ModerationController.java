package br.edu.utfpr.dicionario.controller;

import br.edu.utfpr.dicionario.dto.AdminWordResponse;
import br.edu.utfpr.dicionario.dto.ModerationActionRequest;
import br.edu.utfpr.dicionario.dto.ModerationQueueResponse;
import br.edu.utfpr.dicionario.dto.ModerationSensesResponse;
import br.edu.utfpr.dicionario.dto.ModerationSummary;
import br.edu.utfpr.dicionario.security.AuthenticatedUser;
import br.edu.utfpr.dicionario.service.ModerationService;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Moderação das contribuições (specs/contribuicoes.md). O SecurityConfig já barra quem não
 * é ADMIN ou MASTER em /admin/**; o ModerationService relê o autor no banco a cada chamada.
 */
@RestController
@RequestMapping("/admin")
public class ModerationController {

    private final ModerationService moderationService;

    public ModerationController(ModerationService moderationService) {
        this.moderationService = moderationService;
    }

    @GetMapping("/moderation")
    public ModerationQueueResponse queue(@AuthenticationPrincipal AuthenticatedUser actor,
                                         @RequestParam(defaultValue = "" + ModerationService.DEFAULT_LIMIT) int limit,
                                         @RequestParam(required = false) String cursor) {
        return moderationService.queue(actor.userId(), limit, cursor);
    }

    @GetMapping("/moderation/summary")
    public ModerationSummary summary(@AuthenticationPrincipal AuthenticatedUser actor) {
        return moderationService.summary(actor.userId());
    }

    @GetMapping("/moderation/senses")
    public ModerationSensesResponse senses(@AuthenticationPrincipal AuthenticatedUser actor,
                                           @RequestParam(required = false) String status,
                                           @RequestParam(required = false) String q,
                                           @RequestParam(defaultValue = "" + ModerationService.DEFAULT_LIMIT) int limit,
                                           @RequestParam(required = false) String cursor) {
        return moderationService.senses(actor.userId(), status, q, limit, cursor);
    }

    @GetMapping("/words/{wordId}")
    public AdminWordResponse detail(@AuthenticationPrincipal AuthenticatedUser actor, @PathVariable String wordId) {
        return moderationService.detail(actor.userId(), wordId);
    }

    @PostMapping("/words/{wordId}/senses/{senseId}/start-recording")
    public AdminWordResponse startRecording(@AuthenticationPrincipal AuthenticatedUser actor,
                                            @PathVariable String wordId, @PathVariable String senseId,
                                            @RequestBody ModerationActionRequest request) {
        return moderationService.startRecording(actor.userId(), wordId, senseId, request);
    }

    @PostMapping("/words/{wordId}/senses/{senseId}/approve")
    public AdminWordResponse approve(@AuthenticationPrincipal AuthenticatedUser actor,
                                     @PathVariable String wordId, @PathVariable String senseId,
                                     @RequestBody ModerationActionRequest request) {
        return moderationService.approve(actor.userId(), wordId, senseId, request);
    }

    @PostMapping("/words/{wordId}/senses/{senseId}/reject")
    public AdminWordResponse reject(@AuthenticationPrincipal AuthenticatedUser actor,
                                    @PathVariable String wordId, @PathVariable String senseId,
                                    @RequestBody ModerationActionRequest request) {
        return moderationService.reject(actor.userId(), wordId, senseId, request);
    }
}

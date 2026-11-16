package br.edu.utfpr.dicionario.controller;

import br.edu.utfpr.dicionario.dto.SearchResponse;
import br.edu.utfpr.dicionario.dto.WordDetailResponse;
import br.edu.utfpr.dicionario.dto.WordListResponse;
import br.edu.utfpr.dicionario.service.WordSearchService;
import br.edu.utfpr.dicionario.service.WordService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Consulta pública do dicionário (specs/palavras.md). Nenhuma rota exige login. */
@RestController
@RequestMapping("/words")
public class WordController {

    private final WordService wordService;
    private final WordSearchService searchService;

    public WordController(WordService wordService, WordSearchService searchService) {
        this.wordService = wordService;
        this.searchService = searchService;
    }

    /** Sem {@code letter}, lista todas as palavras; com ele, só as daquela letra. */
    @GetMapping
    public WordListResponse list(@RequestParam(required = false) String letter,
                                 @RequestParam(defaultValue = "" + WordService.DEFAULT_LIMIT) int limit,
                                 @RequestParam(required = false) String cursor) {
        return wordService.list(letter, limit, cursor);
    }

    // Rota literal: o Spring a escolhe antes de /{wordId}.
    @GetMapping("/search")
    public SearchResponse search(@RequestParam String q) {
        return searchService.search(q);
    }

    @GetMapping("/{wordId}")
    public WordDetailResponse detail(@PathVariable String wordId) {
        return wordService.getDetail(wordId);
    }
}

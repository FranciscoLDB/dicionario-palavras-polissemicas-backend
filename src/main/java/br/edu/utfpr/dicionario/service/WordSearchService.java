package br.edu.utfpr.dicionario.service;

import br.edu.utfpr.dicionario.dto.SearchResponse;
import br.edu.utfpr.dicionario.repository.WordRepository;
import br.edu.utfpr.dicionario.util.TermNormalizer;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

@Service
public class WordSearchService {

    static final int MIN_QUERY_LENGTH = 2;
    static final int MAX_QUERY_LENGTH = 50;
    static final Duration INDEX_TTL = Duration.ofMinutes(5);

    private final WordRepository repository;
    private final Clock clock;

    private record Index(List<SearchRanker.Entry> entries, Instant loadedAt) {
    }

    // Carregado na primeira busca, nunca na inicialização: com SnapStart, o que é
    // carregado na inicialização fica congelado no snapshot e serviria dados velhos.
    private volatile Index index;

    public WordSearchService(WordRepository repository, Clock clock) {
        this.repository = repository;
        this.clock = clock;
    }

    public SearchResponse search(String q) {
        String query = TermNormalizer.normalize(q);
        if (query.length() < MIN_QUERY_LENGTH || query.length() > MAX_QUERY_LENGTH) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "O parâmetro 'q' deve ter de " + MIN_QUERY_LENGTH + " a " + MAX_QUERY_LENGTH + " caracteres.");
        }
        return new SearchResponse(query, SearchRanker.rank(query, currentEntries()));
    }

    /** Descarta o índice em memória; a próxima busca recarrega. Chamar ao criar ou publicar palavras. */
    public void invalidate() {
        index = null;
    }

    private List<SearchRanker.Entry> currentEntries() {
        Index current = index;
        if (current == null || isExpired(current)) {
            synchronized (this) {
                current = index;
                if (current == null || isExpired(current)) {
                    current = new Index(loadEntries(), clock.instant());
                    index = current;
                }
            }
        }
        return current.entries();
    }

    private boolean isExpired(Index current) {
        return clock.instant().isAfter(current.loadedAt().plus(INDEX_TTL));
    }

    private List<SearchRanker.Entry> loadEntries() {
        return repository.findAllPublishedTerms().stream()
                .map(w -> new SearchRanker.Entry(w.getWordId(), w.getTerm(), w.getNormalizedTerm()))
                .toList();
    }
}

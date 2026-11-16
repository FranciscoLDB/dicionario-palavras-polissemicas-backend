package br.edu.utfpr.dicionario.service;

import br.edu.utfpr.dicionario.model.Sense;
import br.edu.utfpr.dicionario.model.Word;
import br.edu.utfpr.dicionario.repository.WordRepository;
import br.edu.utfpr.dicionario.util.TermNormalizer;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.InputStream;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Carrega as palavras iniciais a partir de um JSON. Pode rodar várias vezes sem duplicar. */
@Service
public class SeedService {

    /** Formato do arquivo de seed. */
    public record SeedWord(String term, List<SeedSense> senses) {
    }

    public record SeedSense(String senseId, String title, String explanation, String example,
                            String grammaticalClass, String category, String youtubeVideoId, String imageKey,
                            String source, String status) {
    }

    public record Result(int created, int skipped) {
    }

    private final WordRepository repository;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final WordSearchService searchService;

    public SeedService(WordRepository repository, ObjectMapper objectMapper, Clock clock,
                       WordSearchService searchService) {
        this.repository = repository;
        this.objectMapper = objectMapper;
        this.clock = clock;
        this.searchService = searchService;
    }

    public Result load(InputStream json) throws IOException {
        List<SeedWord> words = objectMapper.readValue(json, new TypeReference<>() { });
        int created = 0;
        int skipped = 0;
        for (SeedWord seedWord : words) {
            if (repository.putIfAbsent(toWord(seedWord))) {
                created++;
            } else {
                skipped++;
            }
        }
        if (created > 0) {
            searchService.invalidate();
        }
        return new Result(created, skipped);
    }

    private Word toWord(SeedWord seedWord) {
        String normalized = TermNormalizer.normalize(seedWord.term());
        String firstLetter = TermNormalizer.firstLetter(normalized);
        if (firstLetter.isEmpty()) {
            throw new IllegalArgumentException("Termo deve começar com uma letra: '" + seedWord.term() + "'");
        }
        if (seedWord.senses() == null || seedWord.senses().isEmpty()) {
            throw new IllegalArgumentException("Palavra sem sentidos: '" + seedWord.term() + "'");
        }

        String now = clock.instant().toString();
        Map<String, Sense> senses = new LinkedHashMap<>();
        int published = 0;
        int pending = 0;
        int order = 1;
        for (SeedSense seedSense : seedWord.senses()) {
            Sense sense = new Sense();
            sense.setSenseId(seedSense.senseId());
            sense.setTitle(seedSense.title());
            sense.setExplanation(seedSense.explanation());
            sense.setExample(seedSense.example());
            sense.setGrammaticalClass(seedSense.grammaticalClass());
            sense.setCategory(seedSense.category());
            sense.setYoutubeVideoId(seedSense.youtubeVideoId());
            sense.setImageKey(seedSense.imageKey());
            sense.setSource(seedSense.source());
            sense.setStatus(seedSense.status());
            sense.setOrder(order++);
            if (senses.put(seedSense.senseId(), sense) != null) {
                throw new IllegalArgumentException(
                        "senseId repetido em '" + seedWord.term() + "': " + seedSense.senseId());
            }

            if (Sense.STATUS_APPROVED.equals(seedSense.status())) {
                published++;
            } else if (Sense.STATUS_PENDING.equals(seedSense.status())
                    || Sense.STATUS_IN_RECORDING.equals(seedSense.status())) {
                pending++;
            }
        }

        Word word = new Word();
        word.setWordId(TermNormalizer.wordId(seedWord.term()));
        word.setTerm(seedWord.term().strip());
        word.setNormalizedTerm(normalized);
        word.setFirstLetter(firstLetter);
        word.setSenses(senses);
        word.setPublishedCount(published);
        word.setPendingCount(pending);
        if (pending > 0) {
            // Atributos esparsos: só existem enquanto há sentido aguardando moderação.
            word.setModerationQueue("PENDING");
            word.setLastSubmittedAt(now);
        }
        word.setVersion(1L);
        word.setCreatedAt(now);
        word.setUpdatedAt(now);
        return word;
    }
}

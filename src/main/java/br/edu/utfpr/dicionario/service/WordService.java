package br.edu.utfpr.dicionario.service;

import br.edu.utfpr.dicionario.dto.SenseResponse;
import br.edu.utfpr.dicionario.dto.WordDetailResponse;
import br.edu.utfpr.dicionario.dto.WordListResponse;
import br.edu.utfpr.dicionario.dto.WordSummary;
import br.edu.utfpr.dicionario.model.Sense;
import br.edu.utfpr.dicionario.model.Word;
import br.edu.utfpr.dicionario.repository.WordRepository;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

@Service
public class WordService {

    public static final int DEFAULT_LIMIT = 50;
    static final int MAX_LIMIT = 100;

    private static final Set<String> CURSOR_KEYS = Set.of("wordId", "firstLetter", "normalizedTerm");

    private final WordRepository repository;
    private final ObjectMapper objectMapper;
    private final String imagesBaseUrl;

    public WordService(WordRepository repository, ObjectMapper objectMapper,
                       @Value("${app.images-base-url:}") String imagesBaseUrl) {
        this.repository = repository;
        this.objectMapper = objectMapper;
        this.imagesBaseUrl = imagesBaseUrl.replaceAll("/+$", "");
    }

    public WordListResponse listByLetter(String letterParam, int limit, String cursor) {
        String letter = letterParam == null ? "" : letterParam.strip().toLowerCase(Locale.ROOT);
        if (!letter.matches("[a-z]")) {
            throw badRequest("O parâmetro 'letter' deve ser uma letra de a a z.");
        }
        if (limit < 1 || limit > MAX_LIMIT) {
            throw badRequest("O parâmetro 'limit' deve estar entre 1 e " + MAX_LIMIT + ".");
        }

        WordRepository.LetterPage page = repository.findPublishedByLetter(letter, limit, decodeCursor(cursor, letter));
        List<WordSummary> items = page.items().stream()
                .map(w -> new WordSummary(w.getWordId(), w.getTerm(), w.getPublishedCount()))
                .toList();
        return new WordListResponse(items, encodeCursor(page.lastKey()));
    }

    public WordDetailResponse getDetail(String wordIdParam) {
        String wordId = wordIdParam.strip().toLowerCase(Locale.ROOT);
        // Palavra sem sentido publicado responde igual a palavra inexistente,
        // para não revelar que há conteúdo aguardando moderação.
        Word word = repository.findById(wordId)
                .filter(Word::isPublished)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Palavra não encontrada."));

        List<SenseResponse> senses = word.getSenses().entrySet().stream()
                .filter(e -> Sense.STATUS_APPROVED.equals(e.getValue().getStatus()))
                .sorted(Comparator.comparing(e -> e.getValue().getOrder() == null ? Integer.MAX_VALUE : e.getValue().getOrder()))
                .map(e -> toResponse(e.getKey(), e.getValue()))
                .toList();
        return new WordDetailResponse(word.getWordId(), word.getTerm(), senses);
    }

    private SenseResponse toResponse(String senseId, Sense s) {
        return new SenseResponse(senseId, s.getTitle(), s.getExplanation(), s.getExample(),
                s.getGrammaticalClass(), s.getYoutubeVideoId(), imageUrl(s.getImageKey()), s.getSource());
    }

    /** imageKey que já é uma URL passa direto; chave do S3 depende da URL base das imagens. */
    private String imageUrl(String imageKey) {
        if (imageKey == null || imageKey.isBlank()) {
            return null;
        }
        if (imageKey.startsWith("http://") || imageKey.startsWith("https://")) {
            return imageKey;
        }
        return imagesBaseUrl.isBlank() ? null : imagesBaseUrl + "/" + imageKey;
    }

    // O cursor é a chave de continuação do DynamoDB em JSON + Base64, opaco para o cliente.

    private String encodeCursor(Map<String, AttributeValue> lastKey) {
        if (lastKey == null || lastKey.isEmpty()) {
            return null;
        }
        Map<String, String> plain = new HashMap<>();
        lastKey.forEach((k, v) -> plain.put(k, v.s()));
        try {
            return Base64.getUrlEncoder().withoutPadding().encodeToString(objectMapper.writeValueAsBytes(plain));
        } catch (Exception e) {
            throw new IllegalStateException("Falha ao gerar o cursor", e);
        }
    }

    private Map<String, AttributeValue> decodeCursor(String cursor, String letter) {
        if (cursor == null || cursor.isBlank()) {
            return null;
        }
        try {
            String json = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8);
            Map<String, String> plain = objectMapper.readValue(json, new TypeReference<>() { });
            if (!plain.keySet().equals(CURSOR_KEYS) || !letter.equals(plain.get("firstLetter"))
                    || plain.containsValue(null)) {
                throw new IllegalArgumentException("cursor de outra consulta");
            }
            Map<String, AttributeValue> key = new HashMap<>();
            plain.forEach((k, v) -> key.put(k, AttributeValue.fromS(v)));
            return key;
        } catch (Exception e) {
            throw badRequest("O parâmetro 'cursor' é inválido.");
        }
    }

    private static ResponseStatusException badRequest(String detail) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, detail);
    }
}

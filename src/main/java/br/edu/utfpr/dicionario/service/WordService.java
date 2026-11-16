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

    /**
     * Palavras publicadas em ordem alfabética: as de uma letra, ou todas quando
     * {@code letterParam} é nulo (parâmetro não enviado).
     */
    public WordListResponse list(String letterParam, int limit, String cursor) {
        String letter = null;
        if (letterParam != null) {
            letter = letterParam.strip().toLowerCase(Locale.ROOT);
            if (!letter.matches("[a-z]")) {
                throw badRequest("O parâmetro 'letter' deve ser uma letra de a a z.");
            }
        }
        if (limit < 1 || limit > MAX_LIMIT) {
            throw badRequest("O parâmetro 'limit' deve estar entre 1 e " + MAX_LIMIT + ".");
        }

        Map<String, AttributeValue> startKey = decodeCursor(cursor, letter);
        char first;
        char last;
        if (letter != null) {
            first = last = letter.charAt(0);
        } else {
            // Sem letra: continua da letra em que a página anterior parou e segue até o z.
            first = startKey == null ? 'a' : startKey.get("firstLetter").s().charAt(0);
            last = 'z';
        }

        // Pede um item a mais só para saber se existe próxima página.
        List<Word> found = repository.findPublished(first, last, limit + 1, startKey);
        boolean hasMore = found.size() > limit;
        List<Word> page = hasMore ? found.subList(0, limit) : found;

        // O índice só traz o termo; os sentidos vêm dos itens completos, em uma leitura em lote.
        // Uma palavra que deixou de estar publicada entre as duas leituras fica de fora.
        Map<String, Word> full = repository.findByIds(page.stream().map(Word::getWordId).toList());
        List<WordSummary> items = page.stream()
                .map(w -> full.get(w.getWordId()))
                .filter(w -> w != null && w.isPublished())
                .map(w -> {
                    List<SenseResponse> senses = approvedSenses(w);
                    return new WordSummary(w.getWordId(), w.getTerm(), senses.size(), senses);
                })
                .toList();
        return new WordListResponse(items, hasMore ? encodeCursor(page.get(limit - 1)) : null);
    }

    public WordDetailResponse getDetail(String wordIdParam) {
        String wordId = wordIdParam.strip().toLowerCase(Locale.ROOT);
        // Palavra sem sentido publicado responde igual a palavra inexistente,
        // para não revelar que há conteúdo aguardando moderação.
        Word word = repository.findById(wordId)
                .filter(Word::isPublished)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Palavra não encontrada."));

        return new WordDetailResponse(word.getWordId(), word.getTerm(), approvedSenses(word));
    }

    /** Só os sentidos aprovados, na ordem de exibição. Usado pelo detalhe e pela listagem. */
    private List<SenseResponse> approvedSenses(Word word) {
        return word.getSenses().entrySet().stream()
                .filter(e -> Sense.STATUS_APPROVED.equals(e.getValue().getStatus()))
                .sorted(Comparator.comparing(e -> e.getValue().getOrder() == null ? Integer.MAX_VALUE : e.getValue().getOrder()))
                .map(e -> toResponse(e.getKey(), e.getValue()))
                .toList();
    }

    private SenseResponse toResponse(String senseId, Sense s) {
        return new SenseResponse(senseId, s.getTitle(), s.getExplanation(), s.getExample(),
                s.getGrammaticalClass(), s.getCategory(), s.getYoutubeVideoId(), imageUrl(s.getImageKey()), s.getSource());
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

    // O cursor é a chave (no índice por letra) da última palavra entregue, em JSON + Base64,
    // opaco para o cliente.

    private String encodeCursor(Word lastItem) {
        Map<String, String> plain = Map.of(
                "wordId", lastItem.getWordId(),
                "firstLetter", lastItem.getFirstLetter(),
                "normalizedTerm", lastItem.getNormalizedTerm());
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
            if (!plain.keySet().equals(CURSOR_KEYS) || plain.containsValue(null)
                    || !plain.get("firstLetter").matches("[a-z]")
                    || (letter != null && !letter.equals(plain.get("firstLetter")))) {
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

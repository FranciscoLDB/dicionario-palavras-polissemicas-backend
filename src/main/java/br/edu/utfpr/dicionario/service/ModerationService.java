package br.edu.utfpr.dicionario.service;

import br.edu.utfpr.dicionario.dto.AdminContributionInfo;
import br.edu.utfpr.dicionario.dto.AdminSenseResponse;
import br.edu.utfpr.dicionario.dto.AdminWordResponse;
import br.edu.utfpr.dicionario.dto.ModerationActionRequest;
import br.edu.utfpr.dicionario.dto.ModerationSenseItem;
import br.edu.utfpr.dicionario.dto.ModerationSensesResponse;
import br.edu.utfpr.dicionario.dto.ModerationSummary;
import br.edu.utfpr.dicionario.dto.ModerationQueueItem;
import br.edu.utfpr.dicionario.dto.ModerationQueueResponse;
import br.edu.utfpr.dicionario.model.Role;
import br.edu.utfpr.dicionario.model.Sense;
import br.edu.utfpr.dicionario.model.User;
import br.edu.utfpr.dicionario.model.UserStatus;
import br.edu.utfpr.dicionario.repository.ContributionRepository;
import br.edu.utfpr.dicionario.repository.UserRepository;
import br.edu.utfpr.dicionario.util.TermNormalizer;
import br.edu.utfpr.dicionario.util.YoutubeIds;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Fila de moderação e decisões sobre os sentidos sugeridos (specs/contribuicoes.md).
 * Todas as transições de estado e os ajustes de contador passam por {@link #transition}.
 */
@Service
public class ModerationService {

    public static final int DEFAULT_LIMIT = 20;
    static final int MAX_LIMIT = 50;
    static final int REVIEW_NOTE_MIN = 5;
    static final int REVIEW_NOTE_MAX = 300;
    static final int IMAGE_KEY_MAX = 300;
    static final int SEARCH_MAX = 80;

    public static final String STATUS_REJECTED = "REJECTED";
    private static final Set<String> OPEN = Set.of(Sense.STATUS_PENDING, Sense.STATUS_IN_RECORDING);
    private static final Set<String> CURSOR_KEYS = Set.of("wordId", "lastSubmittedAt");

    private static final Logger log = LoggerFactory.getLogger(ModerationService.class);

    private final ContributionRepository contributions;
    private final UserRepository users;
    private final EmailSender emailSender;
    private final ObjectMapper objectMapper;
    private final ContributionFiles files;
    private final SenseImages images;
    private final Clock clock;

    public ModerationService(ContributionRepository contributions, UserRepository users,
                             EmailSender emailSender, ObjectMapper objectMapper, ContributionFiles files,
                             SenseImages images, Clock clock) {
        this.contributions = contributions;
        this.users = users;
        this.emailSender = emailSender;
        this.objectMapper = objectMapper;
        this.files = files;
        this.images = images;
        this.clock = clock;
    }

    // ---------- Fila (RF-MOD-01) ----------

    public ModerationQueueResponse queue(String actorId, int limit, String cursor) {
        requireActor(actorId);
        if (limit < 1 || limit > MAX_LIMIT) {
            throw badRequest("O parâmetro 'limit' deve estar entre 1 e " + MAX_LIMIT + ".");
        }
        // Pede um item a mais só para saber se existe próxima página.
        List<Map<String, AttributeValue>> found = contributions.findModerationQueue(limit + 1, decodeCursor(cursor));
        boolean hasMore = found.size() > limit;
        List<Map<String, AttributeValue>> page = hasMore ? found.subList(0, limit) : found;

        List<ModerationQueueItem> items = page.stream()
                .map(w -> new ModerationQueueItem(text(w, "wordId"), text(w, "term"),
                        number(w, "pendingCount"), text(w, "lastSubmittedAt")))
                .toList();
        return new ModerationQueueResponse(items, hasMore ? encodeCursor(page.get(limit - 1)) : null);
    }

    // ---------- Abas por situação ----------

    private static final List<String> TAB_STATUSES = List.of(
            Sense.STATUS_PENDING, Sense.STATUS_IN_RECORDING, Sense.STATUS_APPROVED, STATUS_REJECTED);

    /**
     * Quantos sentidos estão em cada situação. Pendentes, em gravação e rejeitados só existem em
     * sugestões; publicados incluem também os da base inicial e os cadastrados pela equipe.
     */
    public ModerationSummary summary(String actorId) {
        requireActor(actorId);
        Map<String, Integer> counts = new HashMap<>();
        for (Map<String, AttributeValue> word : contributions.scanWordsWithSenses()) {
            for (Map<String, AttributeValue> sense : sensesOf(word).values()) {
                counts.merge(String.valueOf(text(sense, "status")), 1, Integer::sum);
            }
        }
        return new ModerationSummary(counts.getOrDefault(Sense.STATUS_PENDING, 0),
                counts.getOrDefault(Sense.STATUS_IN_RECORDING, 0),
                counts.getOrDefault(Sense.STATUS_APPROVED, 0),
                counts.getOrDefault(STATUS_REJECTED, 0));
    }

    /**
     * Sentidos em uma situação (uma aba da moderação). Em aberto (pendentes e em gravação): do
     * envio mais antigo para o mais novo, como a fila. Decididos: da decisão mais recente para a
     * mais antiga; os publicados sem decisão registrada (base inicial) vêm depois, pela palavra.
     * O cursor é a posição na lista ordenada; uma decisão entre duas páginas pode repetir ou
     * pular um item, o que não atrapalha a consulta. {@code query}, se vier, filtra pela palavra
     * ou pelo nome do sentido, sem diferenciar acentos e maiúsculas.
     */
    public ModerationSensesResponse senses(String actorId, String statusParam, String query, int limit,
                                           String cursor) {
        requireActor(actorId);
        String status = statusParam == null ? "" : statusParam.strip().toUpperCase(Locale.ROOT);
        if (!TAB_STATUSES.contains(status)) {
            throw badRequest("O parâmetro 'status' deve ser um de " + String.join(", ", TAB_STATUSES) + ".");
        }
        if (limit < 1 || limit > MAX_LIMIT) {
            throw badRequest("O parâmetro 'limit' deve estar entre 1 e " + MAX_LIMIT + ".");
        }
        String search = TermNormalizer.normalize(query);
        if (search.length() > SEARCH_MAX) {
            throw badRequest("A busca deve ter até " + SEARCH_MAX + " caracteres.");
        }
        int offset = decodeOffset(cursor);

        record Found(String wordId, String term, String senseId, Map<String, AttributeValue> sense,
                     Map<String, AttributeValue> contribution) {
            String submittedAt() {
                return contribution == null ? null : text(contribution, "submittedAt");
            }

            String reviewedAt() {
                return text(sense, "reviewedAt");
            }

            int order() {
                return sense.containsKey("order") ? number(sense, "order") : Integer.MAX_VALUE;
            }
        }
        List<Found> found = new ArrayList<>();
        for (Map<String, AttributeValue> word : contributions.scanWordsWithSenses()) {
            sensesOf(word).forEach((senseId, sense) -> {
                if (status.equals(text(sense, "status")) && (search.isEmpty()
                        || TermNormalizer.normalize(text(word, "term")).contains(search)
                        || TermNormalizer.normalize(text(sense, "title")).contains(search))) {
                    AttributeValue c = sense.get("contribution");
                    found.add(new Found(text(word, "wordId"), text(word, "term"), senseId, sense,
                            c == null ? null : c.m()));
                }
            });
        }
        Comparator<Found> order = OPEN.contains(status)
                ? Comparator.comparing(Found::submittedAt, Comparator.nullsLast(Comparator.<String>naturalOrder()))
                : Comparator.comparing(Found::reviewedAt, Comparator.nullsLast(Comparator.<String>reverseOrder()));
        found.sort(order.thenComparing(Found::wordId).thenComparingInt(Found::order).thenComparing(Found::senseId));

        int end = Math.min(found.size(), offset + limit);
        Map<String, String> names = new HashMap<>();
        List<ModerationSenseItem> items = (offset >= found.size() ? List.<Found>of() : found.subList(offset, end))
                .stream()
                .map(f -> {
                    String submittedBy = f.contribution() == null ? null : text(f.contribution(), "submittedBy");
                    String name = submittedBy == null ? null : names.computeIfAbsent(submittedBy,
                            id -> users.findById(id).map(User::getName).orElse("(conta removida)"));
                    return new ModerationSenseItem(f.wordId(), f.term(), f.senseId(), text(f.sense(), "title"),
                            status, text(f.sense(), "source"), name, f.submittedAt(), f.reviewedAt());
                })
                .toList();
        return new ModerationSensesResponse(items, end < found.size() ? Integer.toString(end) : null);
    }

    /** Sentidos da palavra por id; vazio se o item não tiver o mapa de sentidos. */
    private static Map<String, Map<String, AttributeValue>> sensesOf(Map<String, AttributeValue> word) {
        AttributeValue senses = word.get("senses");
        if (senses == null || senses.m() == null) {
            return Map.of();
        }
        Map<String, Map<String, AttributeValue>> result = new LinkedHashMap<>();
        senses.m().forEach((id, value) -> {
            if (value.m() != null) {
                result.put(id, value.m());
            }
        });
        return result;
    }

    private static int decodeOffset(String cursor) {
        if (cursor == null || cursor.isBlank()) {
            return 0;
        }
        try {
            int offset = Integer.parseInt(cursor.strip());
            if (offset < 0) {
                throw new NumberFormatException();
            }
            return offset;
        } catch (NumberFormatException e) {
            throw badRequest("O parâmetro 'cursor' é inválido.");
        }
    }

    // ---------- Detalhe (RF-MOD-02) ----------

    public AdminWordResponse detail(String actorId, String wordId) {
        requireActor(actorId);
        return toResponse(requireWord(wordId));
    }

    // ---------- Decisões (RF-MOD-03 a 05) ----------

    public AdminWordResponse startRecording(String actorId, String wordId, String senseId,
                                            ModerationActionRequest request) {
        String note = optionalNote(request.reviewNote());
        Map<String, AttributeValue> fields = new LinkedHashMap<>();
        if (note != null) {
            fields.put("reviewNote", AttributeValue.fromS(note));
        }
        return transition(actorId, wordId, senseId, request, Set.of(Sense.STATUS_PENDING),
                Sense.STATUS_IN_RECORDING, fields, null);
    }

    public AdminWordResponse approve(String actorId, String wordId, String senseId,
                                     ModerationActionRequest request) {
        // Nenhum sentido é publicado sem o vídeo em Libras.
        String videoId = YoutubeIds.extract(request.youtubeVideo())
                .orElseThrow(() -> badRequest("Informe o vídeo do YouTube (endereço ou id) para aprovar."));
        String note = optionalNote(request.reviewNote());
        String title = ContributionService.clean(request.title());
        String explanation = ContributionService.clean(request.explanation());
        String example = ContributionService.clean(request.example());
        String grammaticalClass = ContributionService.clean(request.grammaticalClass());

        Map<String, AttributeValue> fields = new LinkedHashMap<>();
        fields.put("youtubeVideoId", AttributeValue.fromS(videoId));
        // Textos enviados substituem os sugeridos: o admin corrige o português antes de publicar.
        putIfPresent(fields, "title", title);
        putIfPresent(fields, "explanation", explanation);
        putIfPresent(fields, "example", example);
        putIfPresent(fields, "grammaticalClass", grammaticalClass);
        putIfPresent(fields, "reviewNote", note);
        // Imagem: só muda se for enviada (vazio mantém a atual); ver SenseImages.
        return transition(actorId, wordId, senseId, request, OPEN, Sense.STATUS_APPROVED, fields,
                ContributionService.clean(request.imageKey()));
    }

    public AdminWordResponse reject(String actorId, String wordId, String senseId,
                                    ModerationActionRequest request) {
        String note = ContributionService.clean(request.reviewNote());
        // Obrigatório: é o que a pessoa que sugeriu vai ler.
        if (note == null || note.length() < REVIEW_NOTE_MIN || note.length() > REVIEW_NOTE_MAX) {
            throw badRequest("Informe o motivo da rejeição, de " + REVIEW_NOTE_MIN + " a "
                    + REVIEW_NOTE_MAX + " caracteres.");
        }
        Map<String, AttributeValue> fields = new LinkedHashMap<>();
        fields.put("reviewNote", AttributeValue.fromS(note));
        // Só a partir de PENDING: sentido em gravação já foi aceito para gravar o vídeo e segue
        // para a aprovação (ou é excluído pelo MASTER), nunca para a rejeição.
        return transition(actorId, wordId, senseId, request, Set.of(Sense.STATUS_PENDING),
                STATUS_REJECTED, fields, null);
    }

    /**
     * Único ponto que muda o status de um sentido. Confere a versão e o status atual,
     * recalcula os contadores da palavra a partir dos sentidos e grava tudo em uma escrita
     * condicionada à versão lida.
     */
    private AdminWordResponse transition(String actorId, String wordId, String senseId,
                                         ModerationActionRequest request, Set<String> allowedFrom,
                                         String newStatus, Map<String, AttributeValue> extraFields,
                                         String newImageKey) {
        User actor = requireActor(actorId);
        if (request.version() == null) {
            throw badRequest("Informe 'version', a versão da palavra que você está vendo.");
        }
        Map<String, AttributeValue> word = requireWord(wordId);
        Map<String, AttributeValue> senses = word.get("senses").m();
        AttributeValue stored = senses.get(senseId);
        if (stored == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Sentido não encontrado.");
        }
        Map<String, AttributeValue> sense = stored.m();
        if (longNumber(word, "version") != request.version()) {
            throw changed();
        }
        String currentStatus = text(sense, "status");
        if (!allowedFrom.contains(currentStatus)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Esta ação não vale para um sentido com status " + currentStatus + ".");
        }

        // Na aprovação, os textos finais (sugeridos + correções) precisam respeitar os limites.
        if (Sense.STATUS_APPROVED.equals(newStatus)) {
            ContributionService.validateSenseTexts(
                    finalText(extraFields, sense, "title"), finalText(extraFields, sense, "explanation"),
                    finalText(extraFields, sense, "example"), finalText(extraFields, sense, "grammaticalClass"));
        }

        Counters counters = Counters.of(senses.entrySet().stream()
                .map(e -> e.getKey().equals(senseId) ? newStatus : text(e.getValue().m(), "status"))
                .toList());
        int published = counters.published();
        int pending = counters.pending();

        String now = clock.instant().toString();
        Map<String, AttributeValue> fields = new LinkedHashMap<>(extraFields);
        fields.put("status", AttributeValue.fromS(newStatus));
        fields.put("reviewedBy", AttributeValue.fromS(actor.getUserId()));
        fields.put("reviewedAt", AttributeValue.fromS(now));

        // Decisão final (aprovar ou rejeitar): os arquivos enviados não são mais necessários
        // (o vídeo oficial vai para o YouTube; a imagem, se usada, já foi copiada para o
        // bucket de imagens). Marcar para gravação mantém os dois.
        String videoKey = videoKey(sense);
        String contributionImage = contributionImageKey(sense);
        boolean finalDecision = Sense.STATUS_APPROVED.equals(newStatus) || STATUS_REJECTED.equals(newStatus);
        List<String> removeFields = new ArrayList<>();
        if (finalDecision && videoKey != null) {
            removeFields.add("videoKey");
        }
        if (finalDecision && contributionImage != null) {
            removeFields.add("imageKey");
        }

        // Imagem nova: copiada para o bucket de imagens só depois de todas as conferências.
        String previousImage = text(sense, "imageKey");
        SenseImages.Resolved image = newImageKey == null ? null
                : images.resolve(actor.getUserId(), newImageKey, previousImage, contributionImage);
        if (image != null) {
            fields.put("imageKey", AttributeValue.fromS(image.key()));
        }

        boolean saved = false;
        try {
            saved = contributions.updateSense(wordId, request.version(), senseId, allowedFrom, fields,
                    published, pending, now, actor.getUserId(), removeFields);
        } finally {
            if (!saved && image != null) {
                images.discard(image);
            }
        }
        if (!saved) {
            throw changed();
        }
        if (image != null) {
            images.afterSave(image, previousImage);
        }
        log.info("Moderação: {} (wordId={}, senseId={}, por={})", newStatus, wordId, senseId, actor.getUserId());
        if (removeFields.contains("videoKey")) {
            files.deleteQuietly(videoKey);
        }
        if (removeFields.contains("imageKey")) {
            files.deleteQuietly(contributionImage);
        }

        notifyStatus(word, sense, finalText(fields, sense, "title"), newStatus,
                fields.containsKey("reviewNote") ? fields.get("reviewNote").s() : null);
        return toResponse(requireWord(wordId));
    }

    /** Avisa quem sugeriu. Sentido sem bloco de contribuição (cadastrado pela equipe) não gera aviso. */
    private void notifyStatus(Map<String, AttributeValue> word, Map<String, AttributeValue> sense,
                              String title, String newStatus, String reviewNote) {
        if (!sense.containsKey("contribution")) {
            return;
        }
        Map<String, AttributeValue> contribution = sense.get("contribution").m();
        String toEmail = text(contribution, "contactEmail");
        if (toEmail == null) {
            return;
        }
        String submittedBy = text(contribution, "submittedBy");
        try {
            String name = submittedBy == null ? null
                    : users.findById(submittedBy).map(User::getName).orElse(null);
            emailSender.sendContributionStatus(toEmail, name, text(word, "term"), title, newStatus, reviewNote);
        } catch (RuntimeException e) {
            // A decisão já está gravada; a falha no aviso não a desfaz.
            log.error("Falha ao enviar e-mail de status da contribuição (userId={}): {}", submittedBy, e.toString());
        }
    }

    /**
     * Contadores da palavra, calculados a partir dos status dos sentidos. Única regra de
     * contagem, usada pela moderação e pelo cadastro direto (WordAdminService).
     */
    record Counters(int published, int pending) {
        static Counters of(Collection<String> statuses) {
            int published = 0;
            int pending = 0;
            for (String status : statuses) {
                if (Sense.STATUS_APPROVED.equals(status)) {
                    published++;
                } else if (OPEN.contains(status)) {
                    pending++;
                }
            }
            return new Counters(published, pending);
        }
    }

    // ---------- Conversão ----------

    AdminWordResponse toResponse(Map<String, AttributeValue> word) {
        Map<String, String> names = new HashMap<>();
        List<AdminSenseResponse> senses = word.get("senses").m().entrySet().stream()
                .map(e -> toSense(e.getKey(), e.getValue().m(), names))
                .sorted(Comparator.comparing(s -> s.order() == null ? Integer.MAX_VALUE : s.order()))
                .toList();
        return new AdminWordResponse(text(word, "wordId"), text(word, "term"),
                number(word, "publishedCount"), number(word, "pendingCount"), longNumber(word, "version"), senses);
    }

    private AdminSenseResponse toSense(String senseId, Map<String, AttributeValue> sense, Map<String, String> names) {
        AdminContributionInfo info = null;
        if (sense.containsKey("contribution")) {
            Map<String, AttributeValue> c = sense.get("contribution").m();
            String submittedBy = text(c, "submittedBy");
            // Uma leitura por pessoa diferente; uma palavra tem poucos colaboradores.
            String name = submittedBy == null ? null : names.computeIfAbsent(submittedBy,
                    id -> users.findById(id).map(User::getName).orElse("(conta removida)"));
            info = new AdminContributionInfo(submittedBy, name, text(c, "submittedAt"),
                    text(c, "type"), text(c, "mode"), text(c, "contactEmail"),
                    files.viewUrl(text(c, "videoKey")).orElse(null),
                    text(c, "consentAcceptedAt"), text(c, "consentVersion"),
                    text(c, "imageKey"), files.viewUrl(text(c, "imageKey")).orElse(null));
        }
        return new AdminSenseResponse(senseId, text(sense, "title"), text(sense, "explanation"),
                text(sense, "example"), text(sense, "grammaticalClass"), text(sense, "category"),
                text(sense, "youtubeVideoId"),
                text(sense, "imageKey"), images.publicUrl(text(sense, "imageKey")), text(sense, "source"),
                sense.containsKey("order") ? number(sense, "order") : null, text(sense, "status"),
                text(sense, "reviewedBy"), text(sense, "reviewedAt"), text(sense, "reviewNote"), info);
    }

    // ---------- Apoio ----------

    /**
     * Relê o autor no banco (decisão 9 de specs/autenticacao.md): admin bloqueado, rebaixado
     * ou removido perde o acesso na hora, sem esperar o access token vencer.
     */
    public User requireActor(String actorId) {
        return users.findById(actorId)
                .filter(u -> u.getStatus() == UserStatus.ACTIVE && u.getRole() != null && u.getRole() != Role.USER)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.FORBIDDEN,
                        "Você não tem permissão para esta ação."));
    }

    /** Como {@link #requireActor}, mas só para o MASTER (exclusão de palavras e sentidos). */
    public User requireMaster(String actorId) {
        User actor = requireActor(actorId);
        if (actor.getRole() != Role.MASTER) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Só a conta Master pode excluir.");
        }
        return actor;
    }

    Map<String, AttributeValue> requireWord(String wordIdParam) {
        String wordId = wordIdParam.strip().toLowerCase(Locale.ROOT);
        return contributions.findWord(wordId)
                .filter(w -> w.containsKey("senses"))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Palavra não encontrada."));
    }

    private static String optionalNote(String raw) {
        String note = ContributionService.clean(raw);
        if (note != null && note.length() > REVIEW_NOTE_MAX) {
            throw badRequest("A observação deve ter até " + REVIEW_NOTE_MAX + " caracteres.");
        }
        return note;
    }

    private static void putIfPresent(Map<String, AttributeValue> fields, String name, String value) {
        if (value != null) {
            fields.put(name, AttributeValue.fromS(value));
        }
    }

    /** Valor que o campo terá depois da escrita: o novo, se enviado; senão o que já está gravado. */
    private static String finalText(Map<String, AttributeValue> fields, Map<String, AttributeValue> sense, String name) {
        return fields.containsKey(name) ? fields.get(name).s() : text(sense, name);
    }

    private static ResponseStatusException changed() {
        return new ResponseStatusException(HttpStatus.CONFLICT,
                "A palavra foi alterada por outra pessoa. Recarregue e tente de novo.");
    }

    private static ResponseStatusException badRequest(String detail) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, detail);
    }

    // O cursor é a chave (no índice de moderação) da última palavra entregue, em JSON + Base64.

    private String encodeCursor(Map<String, AttributeValue> lastItem) {
        Map<String, String> plain = Map.of(
                "wordId", text(lastItem, "wordId"),
                "lastSubmittedAt", text(lastItem, "lastSubmittedAt"));
        try {
            return Base64.getUrlEncoder().withoutPadding().encodeToString(objectMapper.writeValueAsBytes(plain));
        } catch (Exception e) {
            throw new IllegalStateException("Falha ao gerar o cursor", e);
        }
    }

    private Map<String, AttributeValue> decodeCursor(String cursor) {
        if (cursor == null || cursor.isBlank()) {
            return null;
        }
        try {
            String json = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8);
            Map<String, String> plain = objectMapper.readValue(json, new TypeReference<>() { });
            if (!plain.keySet().equals(CURSOR_KEYS) || plain.containsValue(null)) {
                throw new IllegalArgumentException("cursor de outra consulta");
            }
            return Map.of(
                    "wordId", AttributeValue.fromS(plain.get("wordId")),
                    "lastSubmittedAt", AttributeValue.fromS(plain.get("lastSubmittedAt")),
                    "moderationQueue", AttributeValue.fromS(ContributionRepository.QUEUE_PENDING));
        } catch (Exception e) {
            throw badRequest("O parâmetro 'cursor' é inválido.");
        }
    }

    /** Chave do vídeo enviado pelo colaborador, se o sentido tiver um. */
    static String videoKey(Map<String, AttributeValue> sense) {
        return contributionText(sense, "videoKey");
    }

    /** Chave da imagem de apoio enviada pelo colaborador (privada), se ainda houver. */
    static String contributionImageKey(Map<String, AttributeValue> sense) {
        return contributionText(sense, "imageKey");
    }

    private static String contributionText(Map<String, AttributeValue> sense, String key) {
        AttributeValue contribution = sense.get("contribution");
        if (contribution == null || contribution.m() == null) {
            return null;
        }
        return text(contribution.m(), key);
    }

    private static String text(Map<String, AttributeValue> item, String key) {
        AttributeValue value = item.get(key);
        return value == null ? null : value.s();
    }

    private static int number(Map<String, AttributeValue> item, String key) {
        AttributeValue value = item.get(key);
        return value == null || value.n() == null ? 0 : Integer.parseInt(value.n());
    }

    private static long longNumber(Map<String, AttributeValue> item, String key) {
        AttributeValue value = item.get(key);
        return value == null || value.n() == null ? 0L : Long.parseLong(value.n());
    }
}

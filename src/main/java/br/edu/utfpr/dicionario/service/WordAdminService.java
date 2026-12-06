package br.edu.utfpr.dicionario.service;

import br.edu.utfpr.dicionario.dto.AdminCreateWordRequest;
import br.edu.utfpr.dicionario.dto.AdminSenseRequest;
import br.edu.utfpr.dicionario.dto.AdminUpdateWordRequest;
import br.edu.utfpr.dicionario.dto.AdminWordResponse;
import br.edu.utfpr.dicionario.model.Sense;
import br.edu.utfpr.dicionario.model.User;
import br.edu.utfpr.dicionario.repository.ContributionRepository;
import br.edu.utfpr.dicionario.util.TermNormalizer;
import br.edu.utfpr.dicionario.util.YoutubeIds;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;

import java.time.Clock;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Cadastro direto de palavras e sentidos pela equipe (RF-ADM-01 de specs/contribuicoes.md).
 * <p>
 * Toda alteração lê o item inteiro, monta a nova versão e grava com a condição de que a
 * palavra continue na versão que o admin estava vendo. Os contadores são recalculados pela
 * mesma regra da moderação ({@link ModerationService.Counters}).
 */
@Service
public class WordAdminService {

    static final int ORDER_MAX = 1000;
    static final int CATEGORY_MAX = 50;
    static final String SOURCE_TEAM = "EQUIPE";
    private static final Set<String> CREATE_SOURCES = Set.of(SOURCE_TEAM, "INES");
    private static final Set<String> EDIT_SOURCES = Set.of(SOURCE_TEAM, "INES", ContributionService.SOURCE_COLLABORATOR);

    private static final Logger log = LoggerFactory.getLogger(WordAdminService.class);

    private final ContributionRepository words;
    private final ModerationService moderation;
    private final ContributionFiles files;
    private final SenseImages images;
    private final Clock clock;

    public WordAdminService(ContributionRepository words, ModerationService moderation, ContributionFiles files,
                            SenseImages images, Clock clock) {
        this.words = words;
        this.moderation = moderation;
        this.files = files;
        this.images = images;
        this.clock = clock;
    }

    // ---------- Palavra ----------

    /** Cria a palavra com o primeiro sentido, já aprovado. */
    public AdminWordResponse createWord(String actorId, AdminCreateWordRequest request) {
        User actor = moderation.requireActor(actorId);
        String term = ContributionService.clean(request.term());
        ContributionService.validateTerm(term);
        String source = createSource(request.source());
        SenseContent content = content(request.title(), request.explanation(), request.example(),
                request.grammaticalClass(), request.category(), request.youtubeVideo(), request.imageKey(), request.order());
        String videoId = requireVideo(content.videoId());

        String normalized = TermNormalizer.normalize(term);
        String wordId = TermNormalizer.wordId(term);
        String senseId = UUID.randomUUID().toString();
        String now = clock.instant().toString();

        Map<String, AttributeValue> sense = content.toItem(senseId, content.order() == null ? 1 : content.order(),
                videoId, source);
        SenseImages.Resolved image = images.resolve(actor.getUserId(), content.imageKey(), null);
        setImage(sense, image);
        sense.put("status", AttributeValue.fromS(Sense.STATUS_APPROVED));
        sense.put("reviewedBy", AttributeValue.fromS(actor.getUserId()));
        sense.put("reviewedAt", AttributeValue.fromS(now));

        Map<String, AttributeValue> word = new HashMap<>();
        word.put("wordId", AttributeValue.fromS(wordId));
        word.put("term", AttributeValue.fromS(term));
        word.put("normalizedTerm", AttributeValue.fromS(normalized));
        word.put("firstLetter", AttributeValue.fromS(TermNormalizer.firstLetter(normalized)));
        word.put("senses", AttributeValue.fromM(Map.of(senseId, AttributeValue.fromM(sense))));
        word.put("publishedCount", AttributeValue.fromN("1"));
        word.put("pendingCount", AttributeValue.fromN("0"));
        word.put("version", AttributeValue.fromN("1"));
        word.put("createdAt", AttributeValue.fromS(now));
        word.put("updatedAt", AttributeValue.fromS(now));
        word.put("updatedBy", AttributeValue.fromS(actor.getUserId()));

        boolean created = false;
        try {
            created = words.createWord(word);
        } finally {
            if (!created) {
                images.discard(image);
            }
        }
        if (!created) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "A palavra '" + wordId + "' já existe. Acrescente o sentido nela.");
        }
        images.afterSave(image, null);
        log.info("Cadastro direto: palavra criada (wordId={}, por={})", wordId, actor.getUserId());
        return moderation.toResponse(moderation.requireWord(wordId));
    }

    /** Corrige a grafia de exibição. A normalização precisa continuar igual ao {@code wordId}. */
    public AdminWordResponse updateTerm(String actorId, String wordId, AdminUpdateWordRequest request) {
        User actor = moderation.requireActor(actorId);
        long version = requireVersion(request.version());
        String term = ContributionService.clean(request.term());
        ContributionService.validateTerm(term);
        Map<String, AttributeValue> word = loadAtVersion(wordId, version);
        if (!TermNormalizer.wordId(term).equals(text(word, "wordId"))) {
            throw badRequest("A nova grafia muda o identificador da palavra. Só é possível corrigir "
                    + "acentos, maiúsculas e espaços; para outra palavra, crie uma nova.");
        }
        Map<String, AttributeValue> updated = new HashMap<>(word);
        updated.put("term", AttributeValue.fromS(term));
        save(updated, version, actor);
        log.info("Cadastro direto: grafia alterada (wordId={}, por={})", text(word, "wordId"), actor.getUserId());
        return moderation.toResponse(moderation.requireWord(text(word, "wordId")));
    }

    /** Remove a palavra inteira, desde que não haja sugestão aguardando decisão. */
    public void deleteWord(String actorId, String wordId, Long versionParam) {
        User actor = moderation.requireMaster(actorId);
        long version = requireVersion(versionParam);
        Map<String, AttributeValue> word = loadAtVersion(wordId, version);
        if (number(word, "pendingCount") > 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "A palavra tem sugestões aguardando decisão. Decida ou remova esses sentidos antes.");
        }
        if (!words.deleteWord(text(word, "wordId"), version)) {
            throw changed();
        }
        log.info("Cadastro direto: palavra removida (wordId={}, por={})", text(word, "wordId"), actor.getUserId());
        // Vídeos ainda guardados de sugestões desta palavra (sentidos que não chegaram a ser decididos).
        word.get("senses").m().values().forEach(s -> {
            files.deleteQuietly(ModerationService.videoKey(s.m()));
            files.deleteQuietly(ModerationService.contributionImageKey(s.m()));
            images.deleteQuietly(text(s.m(), "imageKey"));
        });
    }

    // ---------- Sentido ----------

    /** Acrescenta um sentido já aprovado. */
    public AdminWordResponse addSense(String actorId, String wordId, AdminSenseRequest request) {
        User actor = moderation.requireActor(actorId);
        long version = requireVersion(request.version());
        String source = createSource(request.source());
        SenseContent content = content(request.title(), request.explanation(), request.example(),
                request.grammaticalClass(), request.category(), request.youtubeVideo(), request.imageKey(), request.order());
        String videoId = requireVideo(content.videoId());
        Map<String, AttributeValue> word = loadAtVersion(wordId, version);

        Map<String, AttributeValue> senses = new HashMap<>(word.get("senses").m());
        String senseId = UUID.randomUUID().toString();
        int order = content.order() != null ? content.order() : maxOrder(senses) + 1;
        Map<String, AttributeValue> sense = content.toItem(senseId, order, videoId, source);
        sense.put("status", AttributeValue.fromS(Sense.STATUS_APPROVED));
        sense.put("reviewedBy", AttributeValue.fromS(actor.getUserId()));
        sense.put("reviewedAt", AttributeValue.fromS(clock.instant().toString()));
        SenseImages.Resolved image = images.resolve(actor.getUserId(), content.imageKey(), null);
        setImage(sense, image);
        senses.put(senseId, AttributeValue.fromM(sense));

        Map<String, AttributeValue> updated = new HashMap<>(word);
        updated.put("senses", AttributeValue.fromM(senses));
        save(updated, version, actor, image);
        images.afterSave(image, null);
        log.info("Cadastro direto: sentido criado (wordId={}, senseId={}, por={})",
                text(word, "wordId"), senseId, actor.getUserId());
        return moderation.toResponse(moderation.requireWord(text(word, "wordId")));
    }

    /**
     * Substitui o conteúdo do sentido, sem mudar o status nem os dados de contribuição e
     * moderação. Sentido aprovado não pode ficar sem vídeo.
     */
    public AdminWordResponse updateSense(String actorId, String wordId, String senseId, AdminSenseRequest request) {
        User actor = moderation.requireActor(actorId);
        long version = requireVersion(request.version());
        SenseContent content = content(request.title(), request.explanation(), request.example(),
                request.grammaticalClass(), request.category(), request.youtubeVideo(), request.imageKey(), request.order());
        Map<String, AttributeValue> word = loadAtVersion(wordId, version);
        Map<String, AttributeValue> senses = new HashMap<>(word.get("senses").m());
        Map<String, AttributeValue> current = requireSense(senses, senseId);

        String status = text(current, "status");
        if (Sense.STATUS_APPROVED.equals(status)) {
            requireVideo(content.videoId());
        }
        String source = ContributionService.clean(request.source());
        if (source == null) {
            source = text(current, "source");
        } else if (!EDIT_SOURCES.contains(source)) {
            throw badRequest("O campo source deve ser EQUIPE, INES ou COLABORADOR.");
        }
        int order = content.order() != null ? content.order() : number(current, "order");

        // Começa do que está gravado para manter status, contribuição e moderação; troca só o conteúdo.
        Map<String, AttributeValue> sense = new HashMap<>(current);
        for (String field : SenseContent.FIELDS) {
            sense.remove(field);
        }
        sense.putAll(content.toItem(senseId, order, content.videoId(), source));
        // PUT substitui: imageKey vazio retira a imagem (e a apaga depois da gravação).
        String previousImage = text(current, "imageKey");
        String contributionImage = ModerationService.contributionImageKey(current);
        SenseImages.Resolved image = images.resolve(actor.getUserId(), content.imageKey(), previousImage,
                contributionImage);
        setImage(sense, image);
        if (image.usedFrom(contributionImage)) {
            // A imagem da sugestão virou a do sentido; o envio dela é apagado depois da gravação.
            Map<String, AttributeValue> contribution = new HashMap<>(current.get("contribution").m());
            contribution.remove("imageKey");
            sense.put("contribution", AttributeValue.fromM(contribution));
        }
        senses.put(senseId, AttributeValue.fromM(sense));

        Map<String, AttributeValue> updated = new HashMap<>(word);
        updated.put("senses", AttributeValue.fromM(senses));
        save(updated, version, actor, image);
        images.afterSave(image, previousImage);
        log.info("Cadastro direto: sentido editado (wordId={}, senseId={}, por={})",
                text(word, "wordId"), senseId, actor.getUserId());
        return moderation.toResponse(moderation.requireWord(text(word, "wordId")));
    }

    /** Remove o sentido. Se era o último, a palavra também é removida. */
    /**
     * Exclui o sentido da base, em qualquer status, com seus arquivos (vídeo e imagem). Só o
     * MASTER. Remover o último sentido remove a palavra.
     */
    public void deleteSense(String actorId, String wordId, String senseId, Long versionParam) {
        User actor = moderation.requireMaster(actorId);
        long version = requireVersion(versionParam);
        Map<String, AttributeValue> word = loadAtVersion(wordId, version);
        Map<String, AttributeValue> senses = new HashMap<>(word.get("senses").m());
        Map<String, AttributeValue> removed = requireSense(senses, senseId);
        String videoKey = ModerationService.videoKey(removed);
        String contributionImage = ModerationService.contributionImageKey(removed);
        String imageKey = text(removed, "imageKey");
        senses.remove(senseId);

        boolean removeWord = senses.isEmpty();
        boolean ok;
        if (removeWord) {
            ok = words.deleteWord(text(word, "wordId"), version);
        } else {
            Map<String, AttributeValue> updated = new HashMap<>(word);
            updated.put("senses", AttributeValue.fromM(senses));
            ok = trySave(updated, version, actor);
        }
        if (!ok) {
            throw changed();
        }
        log.info("Cadastro direto: sentido removido (wordId={}, senseId={}, palavraRemovida={}, por={})",
                text(word, "wordId"), senseId, removeWord, actor.getUserId());
        files.deleteQuietly(videoKey);
        files.deleteQuietly(contributionImage);
        images.deleteQuietly(imageKey);
    }

    // ---------- Gravação ----------

    private void save(Map<String, AttributeValue> word, long version, User actor) {
        if (!trySave(word, version, actor)) {
            throw changed();
        }
    }

    /** Como {@link #save}, apagando a imagem recém-copiada se a gravação não acontecer. */
    private void save(Map<String, AttributeValue> word, long version, User actor, SenseImages.Resolved image) {
        boolean saved = false;
        try {
            saved = trySave(word, version, actor);
        } finally {
            if (!saved) {
                images.discard(image);
            }
        }
        if (!saved) {
            throw changed();
        }
    }

    /** Troca o imageKey do conteúdo pela chave decidida em {@link SenseImages#resolve}. */
    private static void setImage(Map<String, AttributeValue> sense, SenseImages.Resolved image) {
        sense.remove("imageKey");
        putIfPresent(sense, "imageKey", image.key());
    }

    /** Recalcula contadores e fila a partir dos sentidos e grava com a trava de versão. */
    private boolean trySave(Map<String, AttributeValue> word, long version, User actor) {
        ModerationService.Counters counters = ModerationService.Counters.of(word.get("senses").m().values().stream()
                .map(s -> text(s.m(), "status"))
                .toList());
        word.put("publishedCount", AttributeValue.fromN(Integer.toString(counters.published())));
        word.put("pendingCount", AttributeValue.fromN(Integer.toString(counters.pending())));
        // A palavra fica na fila de moderação enquanto houver sentido em aberto.
        if (counters.pending() > 0) {
            word.put("moderationQueue", AttributeValue.fromS(ContributionRepository.QUEUE_PENDING));
        } else {
            word.remove("moderationQueue");
        }
        word.put("version", AttributeValue.fromN(Long.toString(version + 1)));
        word.put("updatedAt", AttributeValue.fromS(clock.instant().toString()));
        word.put("updatedBy", AttributeValue.fromS(actor.getUserId()));
        return words.replaceWord(word, version);
    }

    // ---------- Validação ----------

    /** Conteúdo de um sentido, já limpo e validado. */
    private record SenseContent(String title, String explanation, String example, String grammaticalClass,
                                String category, String videoId, String imageKey, Integer order) {

        /** Campos de conteúdo: são os que o PUT substitui. */
        static final Set<String> FIELDS = Set.of("title", "explanation", "example", "grammaticalClass",
                "category", "youtubeVideoId", "imageKey", "order", "source");

        Map<String, AttributeValue> toItem(String senseId, int order, String videoId, String source) {
            Map<String, AttributeValue> sense = new HashMap<>();
            sense.put("senseId", AttributeValue.fromS(senseId));
            sense.put("title", AttributeValue.fromS(title));
            sense.put("explanation", AttributeValue.fromS(explanation));
            putIfPresent(sense, "example", example);
            putIfPresent(sense, "grammaticalClass", grammaticalClass);
            putIfPresent(sense, "category", category);
            putIfPresent(sense, "youtubeVideoId", videoId);
            putIfPresent(sense, "imageKey", imageKey);
            putIfPresent(sense, "source", source);
            sense.put("order", AttributeValue.fromN(Integer.toString(order)));
            return sense;
        }
    }

    private static SenseContent content(String rawTitle, String rawExplanation, String rawExample,
                                        String rawGrammaticalClass, String rawCategory, String rawVideo,
                                        String rawImageKey, Integer order) {
        String title = ContributionService.clean(rawTitle);
        String explanation = ContributionService.clean(rawExplanation);
        String example = ContributionService.clean(rawExample);
        String grammaticalClass = ContributionService.clean(rawGrammaticalClass);
        ContributionService.validateSenseTexts(title, explanation, example, grammaticalClass);
        String category = ContributionService.clean(rawCategory);
        if (category != null && category.length() > CATEGORY_MAX) {
            throw badRequest("A categoria deve ter até " + CATEGORY_MAX + " caracteres.");
        }

        String imageKey = ContributionService.clean(rawImageKey);
        if (imageKey != null && imageKey.length() > ModerationService.IMAGE_KEY_MAX) {
            throw badRequest("O campo imageKey deve ter até " + ModerationService.IMAGE_KEY_MAX + " caracteres.");
        }
        if (order != null && (order < 1 || order > ORDER_MAX)) {
            throw badRequest("O campo order deve estar entre 1 e " + ORDER_MAX + ".");
        }
        String video = ContributionService.clean(rawVideo);
        String videoId = null;
        if (video != null) {
            videoId = YoutubeIds.extract(video)
                    .orElseThrow(() -> badRequest("O vídeo deve ser um endereço do YouTube ou o id de 11 caracteres."));
        }
        return new SenseContent(title, explanation, example, grammaticalClass, category, videoId, imageKey, order);
    }

    /** Nenhum sentido aprovado fica sem o vídeo em Libras. */
    private static String requireVideo(String videoId) {
        if (videoId == null) {
            throw badRequest("Informe o vídeo do YouTube (endereço ou id): sentido publicado precisa de vídeo.");
        }
        return videoId;
    }

    private static String createSource(String raw) {
        String source = ContributionService.clean(raw);
        if (source == null) {
            return SOURCE_TEAM;
        }
        if (!CREATE_SOURCES.contains(source)) {
            throw badRequest("O campo source deve ser EQUIPE ou INES.");
        }
        return source;
    }

    private static long requireVersion(Long version) {
        if (version == null) {
            throw badRequest("Informe 'version', a versão da palavra que você está vendo.");
        }
        return version;
    }

    private Map<String, AttributeValue> loadAtVersion(String wordId, long version) {
        Map<String, AttributeValue> word = moderation.requireWord(wordId);
        if (number(word, "version") != version) {
            throw changed();
        }
        return word;
    }

    private static Map<String, AttributeValue> requireSense(Map<String, AttributeValue> senses, String senseId) {
        AttributeValue sense = senses.get(senseId);
        if (sense == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Sentido não encontrado.");
        }
        return sense.m();
    }

    // ---------- Apoio ----------

    private static int maxOrder(Map<String, AttributeValue> senses) {
        return senses.values().stream().mapToInt(s -> number(s.m(), "order")).max().orElse(0);
    }

    private static void putIfPresent(Map<String, AttributeValue> item, String name, String value) {
        if (value != null) {
            item.put(name, AttributeValue.fromS(value));
        }
    }

    private static ResponseStatusException changed() {
        return new ResponseStatusException(HttpStatus.CONFLICT,
                "A palavra foi alterada por outra pessoa. Recarregue e tente de novo.");
    }

    private static ResponseStatusException badRequest(String detail) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, detail);
    }

    private static String text(Map<String, AttributeValue> item, String key) {
        AttributeValue value = item.get(key);
        return value == null ? null : value.s();
    }

    private static int number(Map<String, AttributeValue> item, String key) {
        AttributeValue value = item.get(key);
        return value == null || value.n() == null ? 0 : Integer.parseInt(value.n());
    }
}

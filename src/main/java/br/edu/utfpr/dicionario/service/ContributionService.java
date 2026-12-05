package br.edu.utfpr.dicionario.service;

import br.edu.utfpr.dicionario.dto.ContributionRequest;
import br.edu.utfpr.dicionario.dto.ContributionResponse;
import br.edu.utfpr.dicionario.dto.MyContributionItem;
import br.edu.utfpr.dicionario.dto.MyContributionsResponse;
import br.edu.utfpr.dicionario.dto.UploadRequest;
import br.edu.utfpr.dicionario.dto.UploadResponse;
import br.edu.utfpr.dicionario.model.ContributionMode;
import br.edu.utfpr.dicionario.model.ContributionRef;
import br.edu.utfpr.dicionario.model.ContributionType;
import br.edu.utfpr.dicionario.model.Sense;
import br.edu.utfpr.dicionario.model.User;
import br.edu.utfpr.dicionario.model.UserStatus;
import br.edu.utfpr.dicionario.repository.ContributionRepository;
import br.edu.utfpr.dicionario.repository.ContributionRepository.Outcome;
import br.edu.utfpr.dicionario.repository.UserRepository;
import br.edu.utfpr.dicionario.util.TermNormalizer;
import br.edu.utfpr.dicionario.util.YoutubeIds;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;

import java.time.Clock;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/** Sugestões de palavras e sentidos e "minhas contribuições" (specs/contribuicoes.md). */
@Service
public class ContributionService {

    static final int MAX_OPEN_PER_USER = 10;
    static final int TERM_MAX = 60;
    static final int TERM_MAX_WORDS = 5;
    static final int TITLE_MIN = 3;
    static final int TITLE_MAX = 80;
    static final int EXPLANATION_MIN = 10;
    static final int EXPLANATION_MAX = 500;
    static final int EXAMPLE_MAX = 300;
    static final int GRAMMATICAL_CLASS_MAX = 30;

    static final String SOURCE_COLLABORATOR = "COLABORADOR";
    static final int CONSENT_VERSION_MAX = 30;
    /** Versão do termo de autorização de imagem quando o front não informa outra. */
    static final String DEFAULT_CONSENT_VERSION = "v1";
    private static final Set<String> OPEN_STATUSES = Set.of(Sense.STATUS_PENDING, Sense.STATUS_IN_RECORDING);
    /** Tentativas para o caso de outra escrita mexer na mesma palavra ao mesmo tempo. */
    private static final int MAX_ATTEMPTS = 5;

    private static final Logger log = LoggerFactory.getLogger(ContributionService.class);

    private final ContributionRepository contributions;
    private final UserRepository users;
    private final EmailSender emailSender;
    private final ContributionFiles files;
    private final Clock clock;

    public ContributionService(ContributionRepository contributions, UserRepository users,
                               EmailSender emailSender, ContributionFiles files, Clock clock) {
        this.contributions = contributions;
        this.users = users;
        this.emailSender = emailSender;
        this.files = files;
        this.clock = clock;
    }

    // ---------- Preparar envio de vídeo (RF-CONT-02) ----------

    /** Endereço de envio do vídeo, só para quem pode sugerir (conta ativa e e-mail verificado). */
    public UploadResponse prepareUpload(String userId, UploadRequest request) {
        User user = users.findById(userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Sessão inválida."));
        if (!isAllowed(user)) {
            throw notAllowed();
        }
        return files.prepareUpload(userId, request.kind(), request.contentType(), request.sizeBytes());
    }

    // ---------- Sugerir (RF-CONT-01) ----------

    public ContributionResponse submit(String userId, ContributionRequest request) {
        String term = clean(request.term());
        String title = clean(request.title());
        String explanation = clean(request.explanation());
        String example = clean(request.example());
        String grammaticalClass = clean(request.grammaticalClass());
        validate(term, title, explanation, example, grammaticalClass, request);

        // Lido do banco, e não do token: bloqueio e verificação valem na hora.
        User user = users.findById(userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Sessão inválida."));
        if (!isAllowed(user)) {
            throw notAllowed();
        }
        if (countOpen(user) >= MAX_OPEN_PER_USER) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS,
                    "Você já tem " + MAX_OPEN_PER_USER + " sugestões em análise. Aguarde a resposta para enviar outras.");
        }

        String normalizedTerm = TermNormalizer.normalize(term);
        String wordId = TermNormalizer.wordId(term);
        String senseId = UUID.randomUUID().toString();
        String now = clock.instant().toString();
        Map<String, AttributeValue> ref = Map.of(
                "wordId", AttributeValue.fromS(wordId),
                "senseId", AttributeValue.fromS(senseId),
                "submittedAt", AttributeValue.fromS(now));

        // Vídeo: conferido e copiado para o lugar definitivo antes de gravar a sugestão,
        // para o sentido nunca apontar para um arquivo que não existe.
        Video video = null;
        if (request.mode() == ContributionMode.VIDEO_UPLOAD) {
            String extension = files.checkIncoming(userId, request.videoKey());
            String finalKey = files.contributionKey(wordId, senseId, extension);
            files.moveToContribution(request.videoKey(), finalKey);
            video = new Video(request.videoKey(), finalKey);
        }
        // Vídeo já publicado no YouTube: só o id é guardado, no próprio sentido (que segue em análise).
        String youtubeVideoId = request.mode() == ContributionMode.YOUTUBE_LINK
                ? YoutubeIds.extract(request.youtubeVideo()).orElseThrow()
                : null;
        String consentVersion = null;
        if (request.mode() != ContributionMode.RECORDING_REQUEST) {
            String version = clean(request.consentVersion());
            consentVersion = version == null ? DEFAULT_CONSENT_VERSION : version;
        }

        // Imagem de apoio (opcional): mesmo caminho do vídeo, guardada em privado até a decisão.
        StoredFile image = null;
        try {
            String imageKey = clean(request.imageKey());
            if (imageKey != null) {
                String extension = files.checkIncomingImage(userId, imageKey);
                String finalKey = files.contributionImageKey(wordId, senseId, extension);
                files.moveToContribution(imageKey, finalKey);
                image = new StoredFile(imageKey, finalKey);
            }
        } catch (RuntimeException e) {
            if (video != null) {
                files.deleteQuietly(video.finalKey());
            }
            throw e;
        }

        try {
            for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
                Optional<Map<String, AttributeValue>> existing = contributions.findWord(wordId);
                // Sem sentido publicado, para o público a palavra ainda não existe.
                ContributionType type = existing.map(w -> number(w, "publishedCount") > 0).orElse(false)
                        ? ContributionType.NEW_SENSE : ContributionType.NEW_WORD;
                int order = existing.map(ContributionService::maxOrder).orElse(0) + 1;
                Map<String, AttributeValue> sense = senseItem(senseId, title, explanation, example, grammaticalClass,
                        order, user, now, type, request.mode(), video, youtubeVideoId, consentVersion, image);

                Outcome outcome = existing.isPresent()
                        ? contributions.addSense(wordId, senseId, sense, now, userId, ref)
                        : contributions.createWordWithSense(
                                wordItem(wordId, term, normalizedTerm, senseId, sense, now), userId, ref);

                switch (outcome) {
                    case OK -> {
                        log.info("Contribuição recebida (userId={}, wordId={}, senseId={}, type={}, mode={})",
                                userId, wordId, senseId, type, request.mode());
                        // A cópia definitiva já está gravada; o original sairia em 1 dia de qualquer forma.
                        if (video != null) {
                            files.deleteQuietly(video.incomingKey());
                        }
                        if (image != null) {
                            files.deleteQuietly(image.incomingKey());
                        }
                        notifyReceived(user, existing.map(w -> text(w, "term")).orElse(term), title);
                        return new ContributionResponse(wordId, senseId, type, Sense.STATUS_PENDING);
                    }
                    case USER_NOT_ALLOWED -> throw notAllowed();
                    // WORD_EXISTS, WORD_MISSING e CONFLICT: o estado mudou entre a leitura e a
                    // escrita; a próxima volta relê a palavra e escolhe o caminho certo.
                    default -> pause(attempt);
                }
            }
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "Não foi possível registrar a sugestão agora. Tente de novo.");
        } catch (RuntimeException e) {
            // Sugestão não gravada: as cópias definitivas não pertencem a nenhum sentido.
            if (video != null) {
                files.deleteQuietly(video.finalKey());
            }
            if (image != null) {
                files.deleteQuietly(image.finalKey());
            }
            throw e;
        }
    }

    /** Vídeo enviado numa sugestão: onde o navegador enviou e onde ficou guardado. */
    private record Video(String incomingKey, String finalKey) {
    }

    /** Arquivo de uma sugestão: onde o navegador enviou e onde ficou guardado. */
    private record StoredFile(String incomingKey, String finalKey) {
    }

    private void validate(String term, String title, String explanation, String example,
                          String grammaticalClass, ContributionRequest request) {
        ContributionMode mode = request.mode();
        validateTerm(term);
        validateSenseTexts(title, explanation, example, grammaticalClass);
        if (mode == null) {
            throw badRequest("Informe o modo: RECORDING_REQUEST, VIDEO_UPLOAD ou YOUTUBE_LINK.");
        }
        if (mode == ContributionMode.VIDEO_UPLOAD
                && (request.videoKey() == null || request.videoKey().isBlank())) {
            throw badRequest("Envie o vídeo antes de enviar a sugestão.");
        }
        if (mode == ContributionMode.YOUTUBE_LINK && YoutubeIds.extract(request.youtubeVideo()).isEmpty()) {
            throw badRequest("Link do vídeo não reconhecido. Use um link do YouTube ou o id de 11 caracteres.");
        }
        if (mode != ContributionMode.RECORDING_REQUEST) {
            if (!Boolean.TRUE.equals(request.consentAccepted())) {
                throw badRequest("Para enviar o vídeo, aceite o termo de autorização de uso de imagem.");
            }
            String version = clean(request.consentVersion());
            if (version != null && version.length() > CONSENT_VERSION_MAX) {
                throw badRequest("Versão do termo inválida.");
            }
        }
    }

    /** Regras da palavra; as mesmas na sugestão e no cadastro direto. Recebe o termo já limpo. */
    static void validateTerm(String term) {
        if (term == null || term.length() > TERM_MAX) {
            throw badRequest("Informe a palavra, com até " + TERM_MAX + " caracteres.");
        }
        String normalized = TermNormalizer.normalize(term);
        // Só letras, separadas por um espaço ou hífen: é o que cabe no wordId (a–z e hífen).
        if (!normalized.matches("[a-z]+([ -][a-z]+)*")) {
            throw badRequest("A palavra deve ter só letras, espaços e hífens.");
        }
        if (normalized.split(" ").length > TERM_MAX_WORDS) {
            throw badRequest("A expressão deve ter no máximo " + TERM_MAX_WORDS + " palavras.");
        }
    }

    /** Limites dos textos de um sentido; os mesmos na sugestão e na correção feita pela moderação. */
    static void validateSenseTexts(String title, String explanation, String example, String grammaticalClass) {
        requireLength("título do sentido", title, TITLE_MIN, TITLE_MAX);
        requireLength("explicação", explanation, EXPLANATION_MIN, EXPLANATION_MAX);
        if (example != null && example.length() > EXAMPLE_MAX) {
            throw badRequest("O exemplo deve ter até " + EXAMPLE_MAX + " caracteres.");
        }
        if (grammaticalClass != null && grammaticalClass.length() > GRAMMATICAL_CLASS_MAX) {
            throw badRequest("A classe gramatical deve ter até " + GRAMMATICAL_CLASS_MAX + " caracteres.");
        }
    }

    private static void requireLength(String field, String value, int min, int max) {
        if (value == null || value.length() < min || value.length() > max) {
            throw badRequest("O campo " + field + " deve ter de " + min + " a " + max + " caracteres.");
        }
    }

    /** Quantas contribuições do usuário ainda aguardam decisão. */
    private int countOpen(User user) {
        List<ContributionRef> refs = user.getContributions();
        if (refs == null || refs.size() < MAX_OPEN_PER_USER) {
            return 0; // com menos referências que o limite, não há como ter atingido
        }
        Map<String, Map<String, AttributeValue>> words =
                contributions.findWords(refs.stream().map(ContributionRef::getWordId).toList());
        int open = 0;
        for (ContributionRef ref : refs) {
            Map<String, AttributeValue> sense = sense(words.get(ref.getWordId()), ref.getSenseId());
            if (sense != null && OPEN_STATUSES.contains(text(sense, "status"))) {
                open++;
            }
        }
        return open;
    }

    private Map<String, AttributeValue> senseItem(String senseId, String title, String explanation, String example,
                                                  String grammaticalClass, int order, User user, String now,
                                                  ContributionType type, ContributionMode mode, Video video,
                                                  String youtubeVideoId, String consentVersion,
                                                  StoredFile image) {
        Map<String, AttributeValue> contribution = new HashMap<>();
        contribution.put("submittedBy", AttributeValue.fromS(user.getUserId()));
        contribution.put("submittedAt", AttributeValue.fromS(now));
        contribution.put("type", AttributeValue.fromS(type.name()));
        contribution.put("mode", AttributeValue.fromS(mode.name()));
        // Cópia do e-mail no momento do envio: é para onde vão os avisos desta contribuição.
        contribution.put("contactEmail", AttributeValue.fromS(user.getEmail()));
        if (video != null) {
            contribution.put("videoKey", AttributeValue.fromS(video.finalKey()));
        }
        if (consentVersion != null) {
            // Registro do aceite do termo de autorização de imagem (fica mesmo depois de o vídeo sair).
            contribution.put("consentAcceptedAt", AttributeValue.fromS(now));
            contribution.put("consentVersion", AttributeValue.fromS(consentVersion));
        }
        if (image != null) {
            // Fica no bloco da contribuição (privado), e não no sentido: só vira imagem do
            // sentido se a moderação decidir usá-la.
            contribution.put("imageKey", AttributeValue.fromS(image.finalKey()));
        }

        Map<String, AttributeValue> sense = new HashMap<>();
        sense.put("senseId", AttributeValue.fromS(senseId));
        sense.put("title", AttributeValue.fromS(title));
        sense.put("explanation", AttributeValue.fromS(explanation));
        if (example != null) {
            sense.put("example", AttributeValue.fromS(example));
        }
        if (grammaticalClass != null) {
            sense.put("grammaticalClass", AttributeValue.fromS(grammaticalClass));
        }
        if (youtubeVideoId != null) {
            // Só aparece no site se a moderação aprovar; até lá, serve de prévia para a análise.
            sense.put("youtubeVideoId", AttributeValue.fromS(youtubeVideoId));
        }
        sense.put("source", AttributeValue.fromS(SOURCE_COLLABORATOR));
        sense.put("order", AttributeValue.fromN(Integer.toString(order)));
        sense.put("status", AttributeValue.fromS(Sense.STATUS_PENDING));
        sense.put("contribution", AttributeValue.fromM(contribution));
        return sense;
    }

    /** Palavra nova: nasce sem sentido publicado, então não aparece no site público. */
    private Map<String, AttributeValue> wordItem(String wordId, String term, String normalizedTerm, String senseId,
                                                 Map<String, AttributeValue> sense, String now) {
        Map<String, AttributeValue> word = new HashMap<>();
        word.put("wordId", AttributeValue.fromS(wordId));
        word.put("term", AttributeValue.fromS(term));
        word.put("normalizedTerm", AttributeValue.fromS(normalizedTerm));
        word.put("firstLetter", AttributeValue.fromS(TermNormalizer.firstLetter(normalizedTerm)));
        word.put("publishedCount", AttributeValue.fromN("0"));
        word.put("pendingCount", AttributeValue.fromN("1"));
        word.put("moderationQueue", AttributeValue.fromS(ContributionRepository.QUEUE_PENDING));
        word.put("lastSubmittedAt", AttributeValue.fromS(now));
        word.put("senses", AttributeValue.fromM(Map.of(senseId, AttributeValue.fromM(sense))));
        word.put("version", AttributeValue.fromN("1"));
        word.put("createdAt", AttributeValue.fromS(now));
        word.put("updatedAt", AttributeValue.fromS(now));
        return word;
    }

    private void notifyReceived(User user, String term, String title) {
        try {
            emailSender.sendContributionReceived(user.getEmail(), user.getName(), term, title);
        } catch (RuntimeException e) {
            // A sugestão já está gravada; a falha no aviso não a desfaz.
            log.error("Falha ao enviar e-mail de recebimento da contribuição (userId={}): {}",
                    user.getUserId(), e.toString());
        }
    }

    // ---------- Minhas contribuições (RF-CONT-03) ----------

    public MyContributionsResponse listMine(String userId) {
        User user = users.findById(userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Sessão inválida."));
        List<ContributionRef> refs = user.getContributions();
        if (refs == null || refs.isEmpty()) {
            return new MyContributionsResponse(List.of());
        }
        Map<String, Map<String, AttributeValue>> words =
                contributions.findWords(refs.stream().map(ContributionRef::getWordId).toList());

        List<MyContributionItem> items = new ArrayList<>();
        // A lista do usuário está na ordem de envio; a resposta vai da mais recente para a mais antiga.
        for (int i = refs.size() - 1; i >= 0; i--) {
            ContributionRef ref = refs.get(i);
            Map<String, AttributeValue> word = words.get(ref.getWordId());
            Map<String, AttributeValue> sense = sense(word, ref.getSenseId());
            if (sense == null) {
                continue; // sentido removido por um admin
            }
            Map<String, AttributeValue> contribution = sense.containsKey("contribution")
                    ? sense.get("contribution").m() : Map.of();
            items.add(new MyContributionItem(ref.getWordId(), text(word, "term"), ref.getSenseId(),
                    text(sense, "title"), text(contribution, "type"), text(contribution, "mode"),
                    text(sense, "status"), ref.getSubmittedAt(),
                    text(sense, "reviewedAt"), text(sense, "reviewNote")));
        }
        return new MyContributionsResponse(items);
    }

    // ---------- Apoio ----------

    private static boolean isAllowed(User user) {
        return user.getStatus() == UserStatus.ACTIVE && user.isVerified();
    }

    private static ResponseStatusException notAllowed() {
        return new ResponseStatusException(HttpStatus.FORBIDDEN,
                "Para enviar sugestões, confirme seu e-mail. Se já confirmou, sua conta pode estar bloqueada.");
    }

    private static ResponseStatusException badRequest(String detail) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, detail);
    }

    /** Apara e reduz espaços repetidos; vazio vira nulo. */
    static String clean(String value) {
        if (value == null) {
            return null;
        }
        String cleaned = value.strip().replaceAll("\\s+", " ");
        return cleaned.isEmpty() ? null : cleaned;
    }

    private static Map<String, AttributeValue> sense(Map<String, AttributeValue> word, String senseId) {
        if (word == null || !word.containsKey("senses")) {
            return null;
        }
        AttributeValue sense = word.get("senses").m().get(senseId);
        return sense == null ? null : sense.m();
    }

    private static int maxOrder(Map<String, AttributeValue> word) {
        if (!word.containsKey("senses")) {
            return 0;
        }
        return word.get("senses").m().values().stream()
                .mapToInt(s -> number(s.m(), "order"))
                .max().orElse(0);
    }

    private static String text(Map<String, AttributeValue> item, String key) {
        AttributeValue value = item.get(key);
        return value == null ? null : value.s();
    }

    private static int number(Map<String, AttributeValue> item, String key) {
        AttributeValue value = item.get(key);
        return value == null || value.n() == null ? 0 : Integer.parseInt(value.n());
    }

    private static void pause(int attempt) {
        try {
            Thread.sleep(20L * attempt);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}

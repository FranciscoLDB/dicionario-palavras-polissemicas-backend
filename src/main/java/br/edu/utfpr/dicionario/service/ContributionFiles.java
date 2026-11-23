package br.edu.utfpr.dicionario.service;

import br.edu.utfpr.dicionario.dto.UploadResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.net.URL;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Vídeos enviados pelos colaboradores (RF-CONT-02 de specs/contribuicoes.md).
 * <p>
 * Caminho de um vídeo:
 * 1. {@link #prepareUpload}: o servidor escolhe a chave {@code incoming/<userId>/<uuid>.<ext>}
 *    e devolve um endereço de envio de 5 minutos, assinado com o tipo e o tamanho.
 * 2. O navegador envia o arquivo direto ao bucket.
 * 3. Na sugestão, {@link #checkIncoming} confere dono, existência, tipo e tamanho, e
 *    {@link #moveToContribution} copia para {@code contributions/<wordId>/<senseId>/video.<ext>}.
 * 4. Depois da decisão da moderação, o vídeo é apagado ({@link #deleteQuietly}).
 * O que sobra em {@code incoming/} é apagado pelo próprio bucket depois de 1 dia.
 */
@Service
public class ContributionFiles {

    public static final String KIND_VIDEO = "VIDEO";
    static final long VIDEO_MAX_BYTES = 100L * 1024 * 1024;
    static final Duration UPLOAD_VALIDITY = Duration.ofMinutes(5);
    static final Duration VIEW_VALIDITY = Duration.ofMinutes(5);
    static final String INCOMING_PREFIX = "incoming/";
    static final String CONTRIBUTIONS_PREFIX = "contributions/";

    /** Tipos aceitos → extensão do arquivo guardado. */
    static final Map<String, String> VIDEO_TYPES = Map.of(
            "video/mp4", "mp4",
            "video/quicktime", "mov",
            "video/webm", "webm");

    private static final Logger log = LoggerFactory.getLogger(ContributionFiles.class);

    private final UploadStorage storage;
    private final Clock clock;

    public ContributionFiles(UploadStorage storage, Clock clock) {
        this.storage = storage;
        this.clock = clock;
    }

    /** Escolhe a chave e assina o endereço de envio. */
    public UploadResponse prepareUpload(String userId, String kind, String contentType, Long sizeBytes) {
        if (!KIND_VIDEO.equals(kind)) {
            throw badRequest("O campo kind deve ser VIDEO.");
        }
        String type = contentType == null ? "" : contentType.strip().toLowerCase(Locale.ROOT);
        String extension = VIDEO_TYPES.get(type);
        if (extension == null) {
            throw badRequest("Formato de vídeo não aceito. Use MP4, MOV ou WebM.");
        }
        if (sizeBytes == null || sizeBytes < 1 || sizeBytes > VIDEO_MAX_BYTES) {
            throw badRequest("O vídeo deve ter até 100 MB.");
        }
        String key = INCOMING_PREFIX + userId + "/" + UUID.randomUUID() + "." + extension;
        URL url = storage.presignUpload(key, type, sizeBytes, UPLOAD_VALIDITY);
        Instant expiresAt = clock.instant().plus(UPLOAD_VALIDITY);
        return new UploadResponse(key, url.toString(), expiresAt.toString(), Map.of("Content-Type", type));
    }

    /**
     * Confere um vídeo enviado para a sugestão: a chave é do próprio usuário, o arquivo
     * existe e o tipo e o tamanho estão dentro do limite.
     *
     * @return a extensão do arquivo
     */
    public String checkIncoming(String userId, String key) {
        String prefix = INCOMING_PREFIX + userId + "/";
        if (key == null || !key.startsWith(prefix) || key.contains("..") || key.length() > 200) {
            throw badRequest("Vídeo inválido. Envie o arquivo de novo.");
        }
        UploadStorage.ObjectInfo info = storage.describe(key)
                .orElseThrow(() -> badRequest("O vídeo não foi encontrado. Envie o arquivo de novo."));
        String type = info.contentType() == null ? "" : info.contentType().toLowerCase(Locale.ROOT);
        String extension = VIDEO_TYPES.get(type);
        if (extension == null || info.size() < 1 || info.size() > VIDEO_MAX_BYTES) {
            throw badRequest("O vídeo enviado tem formato ou tamanho inválido.");
        }
        return extension;
    }

    /** Chave definitiva do vídeo de um sentido. */
    public String contributionKey(String wordId, String senseId, String extension) {
        return CONTRIBUTIONS_PREFIX + wordId + "/" + senseId + "/video." + extension;
    }

    public void moveToContribution(String incomingKey, String finalKey) {
        storage.copy(incomingKey, finalKey);
    }

    /** Endereço de 5 minutos para o moderador assistir ao vídeo. */
    public Optional<String> viewUrl(String key) {
        if (key == null || key.isBlank()) {
            return Optional.empty();
        }
        return Optional.of(storage.presignDownload(key, VIEW_VALIDITY).toString());
    }

    /** Apaga sem interromper quem chamou: a gravação já foi feita, o arquivo é limpeza. */
    public void deleteQuietly(String key) {
        if (key == null || key.isBlank()) {
            return;
        }
        try {
            storage.delete(key);
        } catch (RuntimeException e) {
            log.warn("Falha ao apagar arquivo de contribuição ({}): {}", key, e.toString());
        }
    }

    private static ResponseStatusException badRequest(String detail) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, detail);
    }
}

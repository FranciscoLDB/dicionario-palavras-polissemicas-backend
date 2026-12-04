package br.edu.utfpr.dicionario.service;

import br.edu.utfpr.dicionario.dto.UploadResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.net.URL;
import java.time.Clock;
import java.time.Instant;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Imagem do sentido, enviada pela equipe (RF-ADM-02 de specs/contribuicoes.md).
 * <p>
 * Caminho de uma imagem:
 * 1. {@link #prepareUpload}: endereço de envio de 5 minutos para
 *    {@code incoming/<userId>/img-<uuid>.<ext>} no bucket privado de envios. A chave devolvida
 *    é a {@code imageKey} que o front manda na aprovação, no cadastro ou na edição do sentido.
 * 2. Ao salvar o sentido, {@link #resolve} confere a imagem e a copia para o bucket de
 *    imagens como {@code img/<uuid>.<ext>}, a chave que fica gravada.
 * 3. Depois da gravação, {@link #afterSave} apaga o envio e a imagem anterior; se a gravação
 *    falhar, {@link #discard} apaga a cópia.
 * Imagem escolhida e não usada fica só em {@code incoming/}, que o bucket limpa em 1 dia.
 * <p>
 * A imagem que o colaborador enviou com a sugestão (em {@code contributions/...}, ver
 * {@link ContributionFiles}) também pode ser publicada: a moderação manda a chave dela.
 */
@Service
public class SenseImages {

    static final long IMAGE_MAX_BYTES = 2L * 1024 * 1024;
    static final String IMAGE_PREFIX = "img/";

    /** Tipos aceitos → extensão do arquivo guardado. */
    static final Map<String, String> IMAGE_TYPES = Map.of(
            "image/webp", "webp",
            "image/png", "png",
            "image/jpeg", "jpg");

    private static final Logger log = LoggerFactory.getLogger(SenseImages.class);

    private final UploadStorage storage;
    private final Clock clock;
    private final String baseUrl;

    public SenseImages(UploadStorage storage, Clock clock, @Value("${app.images-base-url:}") String baseUrl) {
        this.storage = storage;
        this.clock = clock;
        this.baseUrl = baseUrl.replaceAll("/+$", "");
    }

    /** Resultado de {@link #resolve}: a chave a gravar e, se for nova, o envio de origem. */
    public record Resolved(String key, String uploadedFrom) {
        static final Resolved NONE = new Resolved(null, null);

        boolean isNew() {
            return uploadedFrom != null;
        }

        /** A imagem publicada é a que veio com a sugestão (e o envio dela será apagado). */
        boolean usedFrom(String source) {
            return uploadedFrom != null && uploadedFrom.equals(source);
        }
    }

    public UploadResponse prepareUpload(String actorId, String contentType, Long sizeBytes) {
        String type = normalizeType(contentType);
        String extension = IMAGE_TYPES.get(type);
        if (extension == null) {
            throw badRequest("Formato de imagem não aceito. Use WebP, PNG ou JPEG.");
        }
        if (sizeBytes == null || sizeBytes < 1 || sizeBytes > IMAGE_MAX_BYTES) {
            throw badRequest("A imagem deve ter até 2 MB.");
        }
        String key = ContributionFiles.INCOMING_PREFIX + actorId + "/" + ContributionFiles.IMAGE_FILE_PREFIX
                + UUID.randomUUID() + "." + extension;
        URL url = storage.presignUpload(key, type, sizeBytes, ContributionFiles.UPLOAD_VALIDITY);
        Instant expiresAt = clock.instant().plus(ContributionFiles.UPLOAD_VALIDITY);
        return new UploadResponse(key, url.toString(), expiresAt.toString(), Map.of("Content-Type", type));
    }

    /**
     * Decide a imagem a gravar a partir do valor enviado e do que já está no sentido.
     * <ul>
     *   <li>vazio: sem imagem;</li>
     *   <li>igual ao gravado, ou endereço http(s) externo: mantido como está;</li>
     *   <li>chave de envio do próprio admin ({@code incoming/<actorId>/img-...}): conferida e
     *       copiada para o bucket de imagens.</li>
     * </ul>
     * Outras chaves {@code img/} são recusadas: cada imagem pertence a um só sentido, para
     * poder ser apagada com ele.
     */
    public Resolved resolve(String actorId, String raw, String current) {
        return resolve(actorId, raw, current, null);
    }

    /**
     * Como {@link #resolve(String, String, String)}, aceitando também a imagem que o colaborador
     * enviou com a sugestão ({@code contributionImage}, guardada no bucket de envios): ela é
     * conferida e copiada para o bucket de imagens como qualquer envio.
     */
    public Resolved resolve(String actorId, String raw, String current, String contributionImage) {
        String value = ContributionService.clean(raw);
        if (value == null) {
            return Resolved.NONE;
        }
        if (value.length() > ModerationService.IMAGE_KEY_MAX) {
            throw badRequest("O campo imageKey deve ter até " + ModerationService.IMAGE_KEY_MAX + " caracteres.");
        }
        if (value.equals(current) || value.startsWith("https://") || value.startsWith("http://")) {
            return new Resolved(value, null);
        }
        String prefix = ContributionFiles.INCOMING_PREFIX + actorId + "/" + ContributionFiles.IMAGE_FILE_PREFIX;
        boolean fromContribution = value.equals(contributionImage);
        if (!fromContribution && (!value.startsWith(prefix) || value.contains(".."))) {
            throw badRequest("Imagem inválida. Envie o arquivo de novo.");
        }
        UploadStorage.ObjectInfo info = storage.describe(value)
                .orElseThrow(() -> badRequest("A imagem não foi encontrada. Envie o arquivo de novo."));
        String type = normalizeType(info.contentType());
        String extension = IMAGE_TYPES.get(type);
        if (extension == null || info.size() < 1 || info.size() > IMAGE_MAX_BYTES) {
            throw badRequest("A imagem enviada tem formato ou tamanho inválido.");
        }
        String key = IMAGE_PREFIX + UUID.randomUUID() + "." + extension;
        storage.copyToImages(value, key, type);
        return new Resolved(key, value);
    }

    /** Depois da gravação: apaga o envio usado e a imagem que foi substituída ou retirada. */
    public void afterSave(Resolved resolved, String previous) {
        if (resolved.isNew()) {
            deleteUploadQuietly(resolved.uploadedFrom());
        }
        if (previous != null && !previous.equals(resolved.key())) {
            deleteQuietly(previous);
        }
    }

    /** A gravação falhou: a cópia feita por {@link #resolve} não é usada por ninguém. */
    public void discard(Resolved resolved) {
        if (resolved.isNew()) {
            deleteQuietly(resolved.key());
        }
    }

    /** Apaga uma imagem publicada ({@code img/...}); endereços externos e valores antigos são ignorados. */
    public void deleteQuietly(String imageKey) {
        if (imageKey == null || !imageKey.startsWith(IMAGE_PREFIX)) {
            return;
        }
        try {
            storage.deleteImage(imageKey);
        } catch (RuntimeException e) {
            log.warn("Falha ao apagar imagem ({}): {}", imageKey, e.toString());
        }
    }

    /** Endereço público da imagem; nulo se não houver imagem ou base configurada. */
    public String publicUrl(String imageKey) {
        if (imageKey == null || imageKey.isBlank()) {
            return null;
        }
        if (imageKey.startsWith("http://") || imageKey.startsWith("https://")) {
            return imageKey;
        }
        return baseUrl.isBlank() ? null : baseUrl + "/" + imageKey;
    }

    private void deleteUploadQuietly(String key) {
        try {
            storage.delete(key);
        } catch (RuntimeException e) {
            log.warn("Falha ao apagar envio de imagem ({}): {}", key, e.toString());
        }
    }

    private static String normalizeType(String contentType) {
        return contentType == null ? "" : contentType.strip().toLowerCase(Locale.ROOT);
    }

    private static ResponseStatusException badRequest(String detail) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, detail);
    }
}

package br.edu.utfpr.dicionario.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.S3Exception;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

import java.net.URL;
import java.time.Duration;
import java.util.Optional;

/** {@link UploadStorage} no S3 (ou no MinIO, conforme o endpoint configurado no StorageConfig). */
@Component
public class S3UploadStorage implements UploadStorage {

    private final S3Client s3;
    private final S3Presigner presigner;
    private final String bucket;

    public S3UploadStorage(S3Client s3, S3Presigner presigner, @Value("${app.storage.uploads-bucket}") String bucket) {
        this.s3 = s3;
        this.presigner = presigner;
        this.bucket = bucket;
    }

    @Override
    public URL presignUpload(String key, String contentType, long sizeBytes, Duration validity) {
        return presigner.presignPutObject(p -> p
                .signatureDuration(validity)
                .putObjectRequest(r -> r.bucket(bucket).key(key).contentType(contentType).contentLength(sizeBytes)))
                .url();
    }

    @Override
    public URL presignDownload(String key, Duration validity) {
        return presigner.presignGetObject(p -> p
                .signatureDuration(validity)
                .getObjectRequest(r -> r.bucket(bucket).key(key)))
                .url();
    }

    @Override
    public Optional<ObjectInfo> describe(String key) {
        try {
            var head = s3.headObject(r -> r.bucket(bucket).key(key));
            return Optional.of(new ObjectInfo(head.contentType(), head.contentLength()));
        } catch (NoSuchKeyException e) {
            return Optional.empty();
        } catch (S3Exception e) {
            // HeadObject não tem corpo: objeto ausente às vezes chega só como 404 genérico.
            if (e.statusCode() == 404) {
                return Optional.empty();
            }
            throw e;
        }
    }

    @Override
    public void copy(String sourceKey, String targetKey) {
        s3.copyObject(r -> r.sourceBucket(bucket).sourceKey(sourceKey)
                .destinationBucket(bucket).destinationKey(targetKey));
    }

    @Override
    public void delete(String key) {
        s3.deleteObject(r -> r.bucket(bucket).key(key));
    }
}

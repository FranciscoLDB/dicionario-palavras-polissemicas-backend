package br.edu.utfpr.dicionario.service;

import java.net.URL;
import java.time.Duration;
import java.util.Optional;

/**
 * Bucket privado dos arquivos enviados pelos colaboradores (specs/contribuicoes.md, RF-CONT-02).
 * Na AWS é o S3; no desenvolvimento local e nos testes, o MinIO (compatível com S3).
 * Os arquivos nunca passam pelo Lambda: o navegador envia e o moderador assiste por
 * endereços temporários assinados.
 */
public interface UploadStorage {

    /** Tipo e tamanho de um objeto já enviado. */
    record ObjectInfo(String contentType, long size) {
    }

    /**
     * Endereço de PUT válido por {@code validity}, assinado com o tipo e o tamanho: o
     * armazenamento recusa um arquivo de outro tipo ou outro tamanho.
     */
    URL presignUpload(String key, String contentType, long sizeBytes, Duration validity);

    /** Endereço de GET válido por {@code validity}, para o moderador assistir ao vídeo. */
    URL presignDownload(String key, Duration validity);

    /** Tipo e tamanho do objeto, ou vazio se ele não existe. */
    Optional<ObjectInfo> describe(String key);

    void copy(String sourceKey, String targetKey);

    /** Apaga o objeto; não falha se ele já não existe. */
    void delete(String key);
}

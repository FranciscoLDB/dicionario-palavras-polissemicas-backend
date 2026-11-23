package br.edu.utfpr.dicionario.dto;

/** Corpo de POST /contributions/uploads: o arquivo que o navegador vai enviar. */
public record UploadRequest(String kind, String contentType, Long sizeBytes) {
}

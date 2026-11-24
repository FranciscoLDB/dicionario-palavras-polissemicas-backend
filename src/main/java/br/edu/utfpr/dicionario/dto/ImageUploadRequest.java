package br.edu.utfpr.dicionario.dto;

/** Corpo de POST /admin/uploads/image: a imagem que o navegador vai enviar. */
public record ImageUploadRequest(String contentType, Long sizeBytes) {
}

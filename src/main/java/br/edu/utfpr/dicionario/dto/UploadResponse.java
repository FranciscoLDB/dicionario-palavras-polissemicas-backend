package br.edu.utfpr.dicionario.dto;

import java.util.Map;

/**
 * Resposta de POST /contributions/uploads. O navegador faz um PUT do arquivo em
 * {@code uploadUrl} com os {@code headers} indicados e depois envia {@code key} na sugestão.
 */
public record UploadResponse(String key, String uploadUrl, String expiresAt, Map<String, String> headers) {
}

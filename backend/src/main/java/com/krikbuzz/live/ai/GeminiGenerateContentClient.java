package com.krikbuzz.live.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;

final class GeminiGenerateContentClient {

    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;
    private final String baseUrl;
    private final String model;
    private final String apiKey;
    private final Duration timeout;

    GeminiGenerateContentClient(
            ObjectMapper objectMapper,
            HttpClient httpClient,
            String baseUrl,
            String model,
            String apiKey,
            Duration timeout
    ) {
        this.objectMapper = objectMapper;
        this.httpClient = httpClient;
        String trimmedBase = baseUrl == null ? "" : baseUrl.trim();
        this.baseUrl = trimmedBase.endsWith("/")
                ? trimmedBase.substring(0, trimmedBase.length() - 1)
                : trimmedBase;
        this.model = model == null ? "" : model.trim();
        this.apiKey = apiKey == null ? "" : apiKey.trim();
        this.timeout = timeout;
    }

    boolean hasApiKey() {
        return !apiKey.isEmpty();
    }

    String generateText(String systemPrompt, String userContent, double temperature, int maxOutputTokens)
            throws Exception {
        String encodedModel = URLEncoder.encode(model, StandardCharsets.UTF_8);
        URI uri = URI.create(baseUrl + "/v1beta/models/" + encodedModel + ":generateContent");

        Map<String, Object> payload = Map.of(
                "systemInstruction", Map.of(
                        "parts", List.of(Map.of("text", systemPrompt))
                ),
                "contents", List.of(Map.of(
                        "role", "user",
                        "parts", List.of(Map.of("text", userContent))
                )),
                "generationConfig", Map.of(
                        "temperature", temperature,
                        "maxOutputTokens", maxOutputTokens
                )
        );

        String requestBody = objectMapper.writeValueAsString(payload);
        HttpRequest request = HttpRequest.newBuilder(uri)
                .timeout(timeout)
                .header("Content-Type", "application/json")
                .header("x-goog-api-key", apiKey)
                .POST(HttpRequest.BodyPublishers.ofString(requestBody, StandardCharsets.UTF_8))
                .build();

        HttpResponse<String> response = httpClient.send(
                request,
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8)
        );
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new IllegalStateException("Unexpected HTTP status " + response.statusCode());
        }

        return extractFirstTextCandidate(response.body());
    }

    private String extractFirstTextCandidate(String responseBody) throws Exception {
        if (responseBody == null || responseBody.isBlank()) {
            throw new IllegalStateException("Empty Gemini response body");
        }
        JsonNode root = objectMapper.readTree(responseBody);
        JsonNode textNode = root.path("candidates")
                .path(0)
                .path("content")
                .path("parts")
                .path(0)
                .path("text");
        if (!textNode.isTextual() || textNode.asText().isBlank()) {
            throw new IllegalStateException("Missing text candidate in Gemini response");
        }
        return textNode.asText().trim();
    }
}

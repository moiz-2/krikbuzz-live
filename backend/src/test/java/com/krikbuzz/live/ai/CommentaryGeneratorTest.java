package com.krikbuzz.live.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.krikbuzz.live.config.AppProperties;
import com.krikbuzz.live.match.dto.BallDto;
import com.krikbuzz.live.match.dto.BallSavedEvent;
import com.krikbuzz.live.match.dto.ScorecardDto;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

class CommentaryGeneratorTest {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final MockCommentaryGenerator mockGenerator = new MockCommentaryGenerator();
    private HttpServer server;

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.stop(0);
            server = null;
        }
    }

    @Test
    void defaultAiModelIsGemini35FlashLite() {
        assertThat(AppProperties.Ai.DEFAULT_MODEL).isEqualTo("gemini-3.5-flash-lite");
        assertThat(AppProperties.Ai.defaults().effectiveModel()).isEqualTo("gemini-3.5-flash-lite");
    }

    @Test
    void mockModeUsesDeterministicGeneratorWithoutCallingProvider() throws Exception {
        AtomicInteger hits = new AtomicInteger();
        String baseUrl = startServer((body, path, apiKey) -> {
            hits.incrementAndGet();
            return new StubResponse(200, "{}");
        });

        CommentaryGenerator generator = new CommentaryGenerator(
                true, "test-key", "gemini-3.5-flash-lite", baseUrl,
                Duration.ofMillis(500), HttpClient.newHttpClient(), mockGenerator, objectMapper
        );

        BallSavedEvent event = sampleEvent();
        assertThat(generator.generate(event)).isEqualTo(mockGenerator.generate(event));
        assertThat(hits.get()).isZero();
    }

    @Test
    void providerModeSendsModelPathAndApiKeyHeaderAndCapsOversizedText() throws Exception {
        AtomicReference<String> capturedPath = new AtomicReference<>();
        AtomicReference<String> capturedApiKey = new AtomicReference<>();
        AtomicReference<String> nextText = new AtomicReference<>("Smoked over long-on for a giant six!");

        String baseUrl = startServer((body, path, apiKey) -> {
            capturedPath.set(path);
            capturedApiKey.set(apiKey);
            String json = """
                    {"candidates":[{"content":{"parts":[{"text":%s}]}}]}
                    """.formatted(objectMapper.writeValueAsString(nextText.get()));
            return new StubResponse(200, json);
        });

        CommentaryGenerator generator = new CommentaryGenerator(
                false, "secret-gemini-key", "gemini-3.5-flash-lite", baseUrl,
                Duration.ofSeconds(2), HttpClient.newHttpClient(), mockGenerator, objectMapper
        );

        assertThat(generator.generate(sampleEvent())).isEqualTo("Smoked over long-on for a giant six!");
        assertThat(capturedPath.get()).isEqualTo("/v1beta/models/gemini-3.5-flash-lite:generateContent");
        assertThat(capturedApiKey.get()).isEqualTo("secret-gemini-key");

        nextText.set("A".repeat(700));
        String truncated = generator.generate(sampleEvent());
        assertThat(truncated.length()).isLessThanOrEqualTo(CommentaryGenerator.MAX_COMMENTARY_LENGTH);
        assertThat(truncated).endsWith("...");
    }

    @Test
    void providerModeFallsBackToMockOnHttpErrorMalformedJsonBlankTextAndTimeout() throws Exception {
        AtomicInteger mode = new AtomicInteger(0);
        String baseUrl = startServer((body, path, apiKey) -> switch (mode.get()) {
            case 0 -> new StubResponse(500, "{\"error\":\"upstream failure\"}");
            case 1 -> new StubResponse(200, "{not-valid-json");
            case 2 -> new StubResponse(200, "{\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"   \"}]}}]}");
            default -> {
                try {
                    Thread.sleep(600);
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                }
                yield new StubResponse(200, "{\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"late\"}]}}]}");
            }
        });

        CommentaryGenerator generator = new CommentaryGenerator(
                false, "secret-gemini-key", "gemini-3.5-flash-lite", baseUrl,
                Duration.ofMillis(150),
                HttpClient.newBuilder().connectTimeout(Duration.ofMillis(150)).build(),
                mockGenerator,
                objectMapper
        );

        BallSavedEvent event = sampleEvent();
        String expectedFallback = mockGenerator.generate(event);

        mode.set(0);
        assertThat(generator.generate(event)).isEqualTo(expectedFallback);
        mode.set(1);
        assertThat(generator.generate(event)).isEqualTo(expectedFallback);
        mode.set(2);
        assertThat(generator.generate(event)).isEqualTo(expectedFallback);
        mode.set(3);
        long start = System.nanoTime();
        assertThat(generator.generate(event)).isEqualTo(expectedFallback);
        assertThat((System.nanoTime() - start) / 1_000_000L).isLessThan(1_000L);
    }

    @Test
    void providerModeFallsBackWhenApiKeyIsBlank() {
        CommentaryGenerator generator = new CommentaryGenerator(
                false, "   ", "gemini-3.5-flash-lite", "http://127.0.0.1:1",
                Duration.ofMillis(200), HttpClient.newHttpClient(), mockGenerator, objectMapper
        );

        BallSavedEvent event = sampleEvent();
        assertThat(generator.generate(event)).isEqualTo(mockGenerator.generate(event));
    }

    private static BallSavedEvent sampleEvent() {
        BallDto ball = new BallDto(
                42L, "demo", 7, 1, 1, 1, 1, "Kohli", "Starc",
                6, 0, null, 6, true, false, null, null, Instant.parse("2026-12-27T00:00:00Z")
        );
        ScorecardDto sc = new ScorecardDto(
                "demo", 1, 1, 18, 0, 7, "1.1", 15.43,
                List.of(), List.of(), List.of(ball)
        );
        return new BallSavedEvent("demo", 1, 7, ball, sc, false, false, false);
    }

    private String startServer(StubHandler handler) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            String requestBody = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            String path = exchange.getRequestURI().getPath();
            String apiKey = exchange.getRequestHeaders().getFirst("x-goog-api-key");
            StubResponse resp = handler.handle(requestBody, path, apiKey);
            byte[] bytes = resp.body().getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(resp.status(), bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @FunctionalInterface
    private interface StubHandler {
        StubResponse handle(String body, String path, String apiKey) throws IOException;
    }

    private record StubResponse(int status, String body) {
    }
}

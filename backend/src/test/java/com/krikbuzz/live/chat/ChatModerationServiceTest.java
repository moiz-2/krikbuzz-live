package com.krikbuzz.live.chat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.krikbuzz.live.chat.dto.ModerationResult;
import com.krikbuzz.live.config.AppProperties;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

class ChatModerationServiceTest {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final RuleBasedChatModerator ruleBasedModerator = new RuleBasedChatModerator();
    private HttpServer server;

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.stop(0);
            server = null;
        }
    }

    @Test
    void defaultModerationModelIsGemini35FlashLite() {
        assertThat(AppProperties.Chat.DEFAULT_MODERATION_MODEL).isEqualTo("gemini-3.5-flash-lite");
        assertThat(AppProperties.Chat.defaults().effectiveModerationModel()).isEqualTo("gemini-3.5-flash-lite");
    }

    @Test
    void mockModeUsesRuleBasedModeratorWithoutCallingProvider() throws Exception {
        AtomicInteger hits = new AtomicInteger();
        String baseUrl = startServer((status, body, path, apiKey) -> {
            hits.incrementAndGet();
            return new StubResponse(200, "{}");
        });

        ChatModerationService service = new ChatModerationService(
                true,
                "test-key",
                "gemini-3.5-flash-lite",
                baseUrl,
                Duration.ofMillis(500),
                HttpClient.newHttpClient(),
                ruleBasedModerator,
                objectMapper
        );

        assertThat(service.moderate("What a cover drive!").flagged()).isFalse();
        ModerationResult flagged = service.moderate("total bullshit");
        assertThat(flagged.flagged()).isTrue();
        assertThat(hits.get()).isZero();
    }

    @Test
    void providerModeSendsModelPathAndApiKeyHeaderAndHonorsDecision() throws Exception {
        AtomicReference<String> capturedPath = new AtomicReference<>();
        AtomicReference<String> capturedApiKey = new AtomicReference<>();
        AtomicReference<String> nextDecision = new AtomicReference<>("{\"flagged\":true,\"reason\":\"Abusive tone\"}");

        String baseUrl = startServer((status, body, path, apiKey) -> {
            capturedPath.set(path);
            capturedApiKey.set(apiKey);
            String geminiJson = """
                    {"candidates":[{"content":{"parts":[{"text":%s}]}}]}
                    """.formatted(objectMapper.writeValueAsString(nextDecision.get()));
            return new StubResponse(200, geminiJson);
        });

        ChatModerationService service = new ChatModerationService(
                false,
                "secret-gemini-key",
                "gemini-3.5-flash-lite",
                baseUrl,
                Duration.ofSeconds(2),
                HttpClient.newHttpClient(),
                ruleBasedModerator,
                objectMapper
        );

        ModerationResult flagged = service.moderate("Borderline message");
        assertThat(flagged.flagged()).isTrue();
        assertThat(flagged.reason()).isEqualTo("Abusive tone");
        assertThat(capturedPath.get()).isEqualTo("/v1beta/models/gemini-3.5-flash-lite:generateContent");
        assertThat(capturedApiKey.get()).isEqualTo("secret-gemini-key");

        nextDecision.set("{\"flagged\":false,\"reason\":\"\"}");
        ModerationResult allowed = service.moderate("What a yorker!");
        assertThat(allowed.flagged()).isFalse();
    }

    @Test
    void providerModeFallsBackToRuleBasedModeratorOnHttpErrorAndMalformedJson() throws Exception {
        AtomicInteger mode = new AtomicInteger(0);
        String baseUrl = startServer((status, body, path, apiKey) -> {
            if (mode.get() == 0) {
                return new StubResponse(500, "{\"error\":\"upstream failure\"}");
            }
            return new StubResponse(200, "{\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"not-json\"}]}}]}");
        });

        ChatModerationService service = new ChatModerationService(
                false,
                "secret-gemini-key",
                "gemini-3.5-flash-lite",
                baseUrl,
                Duration.ofSeconds(2),
                HttpClient.newHttpClient(),
                ruleBasedModerator,
                objectMapper
        );

        // HTTP 500 fallback
        assertThat(service.moderate("Great batting!").flagged()).isFalse();
        assertThat(service.moderate("you fucking clown").flagged()).isTrue();

        // Malformed JSON fallback
        mode.set(1);
        assertThat(service.moderate("Clean cricket banter").flagged()).isFalse();
        assertThat(service.moderate("spam spam spam spam spam").flagged()).isTrue();
    }

    @Test
    void providerModeFallsBackToRuleBasedModeratorOnTimeout() throws Exception {
        String baseUrl = startServer((status, body, path, apiKey) -> {
            try {
                Thread.sleep(600);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            return new StubResponse(200, "{\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"{\\\"flagged\\\":false}\"}]}}]}");
        });

        ChatModerationService service = new ChatModerationService(
                false,
                "secret-gemini-key",
                "gemini-3.5-flash-lite",
                baseUrl,
                Duration.ofMillis(150),
                HttpClient.newBuilder().connectTimeout(Duration.ofMillis(150)).build(),
                ruleBasedModerator,
                objectMapper
        );

        long startNanos = System.nanoTime();
        ModerationResult flagged = service.moderate("you asshole");
        long elapsedMs = (System.nanoTime() - startNanos) / 1_000_000L;

        assertThat(flagged.flagged()).isTrue();
        assertThat(elapsedMs).isLessThan(1_000L);
    }

    @Test
    void providerModeFallsBackWhenApiKeyIsBlank() {
        ChatModerationService service = new ChatModerationService(
                false,
                "   ",
                "gemini-3.5-flash-lite",
                "http://127.0.0.1:1",
                Duration.ofMillis(200),
                HttpClient.newHttpClient(),
                ruleBasedModerator,
                objectMapper
        );

        assertThat(service.moderate("Lovely shot!").flagged()).isFalse();
        assertThat(service.moderate("total bullshit").flagged()).isTrue();
    }

    private String startServer(StubHandler handler) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            String requestBody = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            String path = exchange.getRequestURI().getPath();
            String apiKey = exchange.getRequestHeaders().getFirst("x-goog-api-key");
            StubResponse resp = handler.handle(200, requestBody, path, apiKey);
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
        StubResponse handle(int status, String body, String path, String apiKey) throws IOException;
    }

    private record StubResponse(int status, String body) {
    }
}

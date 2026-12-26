package com.krikbuzz.live;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.krikbuzz.live.chat.ChatMessageRepository;
import com.krikbuzz.live.match.Match;
import com.krikbuzz.live.match.MatchRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@TestPropertySource(properties = {
        "app.realtime.redis-enabled=true",
        "app.realtime.heartbeat-interval-ms=60000",
        "app.chat.rate-limit-max-messages=5",
        "app.chat.rate-limit-window-ms=1500"
})
class Phase5RealtimeIntegrationTest {

    @LocalServerPort
    private int port;

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private MatchRepository matchRepository;

    @Autowired
    private ChatMessageRepository chatMessageRepository;

    @Autowired
    private RedisMessageListenerContainer redisListenerContainer;

    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .build();

    @Test
    void enforcesRedisRateLimitWithRetryAfterAndResetsAfterWindowExpires() throws Exception {
        String matchId = createMatch();
        TestUser fanA = signupFan("RateLimitedFan");
        TestUser fanB = signupFan("OtherFan");

        for (int i = 1; i <= 5; i++) {
            ResponseEntity<String> res = postChat(matchId, fanA.token(), "Allowed message " + i);
            assertThat(res.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        }

        // 6th message inside window -> 429 + Retry-After >= 1
        ResponseEntity<String> blocked = postChat(matchId, fanA.token(), "Sixth message blocked");
        assertThat(blocked.getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
        JsonNode blockedBody = objectMapper.readTree(blocked.getBody());
        assertThat(blockedBody.get("error").asText()).isEqualTo("Rate limit exceeded");
        String retryAfterHeader = blocked.getHeaders().getFirst(HttpHeaders.RETRY_AFTER);
        assertThat(retryAfterHeader).isNotNull();
        assertThat(Long.parseLong(retryAfterHeader)).isGreaterThanOrEqualTo(1L);

        // Separate user is isolated and still allowed
        ResponseEntity<String> otherUserRes = postChat(matchId, fanB.token(), "Hello from another fan!");
        assertThat(otherUserRes.getStatusCode()).isEqualTo(HttpStatus.CREATED);

        // Wait for the short sliding window to expire
        Thread.sleep(1_700L);

        ResponseEntity<String> allowedAgain = postChat(matchId, fanA.token(), "Back after window!");
        assertThat(allowedAgain.getStatusCode()).isEqualTo(HttpStatus.CREATED);
    }

    @Test
    void broadcastsAllowedChatViaRedisPubSubAndNeverBroadcastsFlaggedOrRateLimitedMessages() throws Exception {
        assertThat(redisListenerContainer.isRunning()).isTrue();
        String matchId = createMatch();
        TestUser fan = signupFan("WsFan");

        TestWsClient client1 = connect("/ws?matchId=" + matchId);
        TestWsClient client2 = connect("/ws?matchId=" + matchId);
        try {
            // Allowed message -> broadcast to both WebSocket clients
            ResponseEntity<String> allowedRes = postChat(matchId, fan.token(), "Boom! Massive six!");
            assertThat(allowedRes.getStatusCode()).isEqualTo(HttpStatus.CREATED);
            JsonNode saved = objectMapper.readTree(allowedRes.getBody());
            long savedId = saved.get("id").asLong();

            for (TestWsClient client : new TestWsClient[]{client1, client2}) {
                JsonNode frame = client.pollMessage(2, TimeUnit.SECONDS);
                assertThat(frame).isNotNull();
                assertThat(frame.get("type").asText()).isEqualTo("chat");
                assertThat(frame.get("matchId").asText()).isEqualTo(matchId);
                JsonNode msg = frame.get("message");
                assertThat(msg.get("id").asLong()).isEqualTo(savedId);
                assertThat(msg.get("matchId").asText()).isEqualTo(matchId);
                assertThat(msg.get("userId").asText()).isEqualTo(fan.id().toString());
                assertThat(msg.get("userName").asText()).isEqualTo("WsFan");
                assertThat(msg.get("text").asText()).isEqualTo("Boom! Massive six!");
                assertThat(msg.hasNonNull("createdAt")).isTrue();
            }

            // Flagged message -> 422, not saved, no WebSocket frame
            ResponseEntity<String> flaggedRes = postChat(matchId, fan.token(), "you fucking clown");
            assertThat(flaggedRes.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
            assertThat(client1.pollMessage(300, TimeUnit.MILLISECONDS)).isNull();
            assertThat(client2.pollMessage(300, TimeUnit.MILLISECONDS)).isNull();
            assertThat(chatMessageRepository.countByMatchId(matchId)).isEqualTo(1L);

            // Exhaust remaining 3 rate-limit slots (allowed + flagged already consumed 2), then verify 429 sends no WS frame.
            for (int i = 0; i < 3; i++) {
                ResponseEntity<String> r = postChat(matchId, fan.token(), "Cheer " + i);
                assertThat(r.getStatusCode()).isEqualTo(HttpStatus.CREATED);
                assertThat(client1.pollMessage(2, TimeUnit.SECONDS)).isNotNull();
                assertThat(client2.pollMessage(2, TimeUnit.SECONDS)).isNotNull();
            }
            ResponseEntity<String> rateLimitedRes = postChat(matchId, fan.token(), "Should be rate limited");
            assertThat(rateLimitedRes.getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
            assertThat(client1.pollMessage(300, TimeUnit.MILLISECONDS)).isNull();
            assertThat(client2.pollMessage(300, TimeUnit.MILLISECONDS)).isNull();
            assertThat(chatMessageRepository.countByMatchId(matchId)).isEqualTo(4L);
        } finally {
            client1.close();
            client2.close();
        }
    }

    private String createMatch() {
        String matchId = "chat-rt-" + UUID.randomUUID().toString().substring(0, 8);
        matchRepository.saveAndFlush(new Match(
                matchId,
                "India vs Australia Chat Realtime",
                "India",
                "Australia",
                "LIVE",
                1,
                "0.0",
                1,
                5,
                1,
                Instant.now()
        ));
        return matchId;
    }

    private TestUser signupFan(String name) throws Exception {
        String email = name.toLowerCase() + "-" + UUID.randomUUID().toString().substring(0, 8) + "@example.com";
        ResponseEntity<String> response = restTemplate.postForEntity(
                "/api/auth/signup",
                Map.of("email", email, "password", "Password123!", "name", name),
                String.class
        );
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        JsonNode root = objectMapper.readTree(response.getBody());
        return new TestUser(
                UUID.fromString(root.get("user").get("id").asText()),
                root.get("user").get("name").asText(),
                root.get("token").asText()
        );
    }

    private ResponseEntity<String> postChat(String matchId, String token, String text) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        headers.setContentType(MediaType.APPLICATION_JSON);
        return restTemplate.postForEntity(
                "/api/matches/" + matchId + "/chat",
                new HttpEntity<>(Map.of("text", text), headers),
                String.class
        );
    }

    private TestWsClient connect(String pathAndQuery) throws Exception {
        URI uri = URI.create("ws://localhost:" + port + pathAndQuery);
        TestWsClient client = new TestWsClient(objectMapper);
        WebSocket ws = httpClient.newWebSocketBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .buildAsync(uri, client)
                .get(5, TimeUnit.SECONDS);
        client.attach(ws);
        return client;
    }

    private record TestUser(UUID id, String name, String token) {
    }

    static class TestWsClient implements WebSocket.Listener {
        private final ObjectMapper objectMapper;
        private final BlockingQueue<JsonNode> messages = new LinkedBlockingQueue<>();
        private final StringBuilder buffer = new StringBuilder();
        private volatile WebSocket webSocket;

        TestWsClient(ObjectMapper objectMapper) {
            this.objectMapper = objectMapper;
        }

        void attach(WebSocket webSocket) {
            this.webSocket = webSocket;
        }

        @Override
        public void onOpen(WebSocket webSocket) {
            this.webSocket = webSocket;
            webSocket.request(1);
        }

        @Override
        public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
            buffer.append(data);
            if (last) {
                String json = buffer.toString();
                buffer.setLength(0);
                try {
                    messages.add(objectMapper.readTree(json));
                } catch (Exception ex) {
                    throw new RuntimeException("Invalid WS JSON: " + json, ex);
                }
            }
            webSocket.request(1);
            return null;
        }

        JsonNode pollMessage(long timeout, TimeUnit unit) throws InterruptedException {
            return messages.poll(timeout, unit);
        }

        void close() {
            WebSocket ws = this.webSocket;
            if (ws != null) {
                try {
                    ws.sendClose(WebSocket.NORMAL_CLOSURE, "done").get(2, TimeUnit.SECONDS);
                } catch (Exception ignored) {
                    ws.abort();
                }
            }
        }
    }
}

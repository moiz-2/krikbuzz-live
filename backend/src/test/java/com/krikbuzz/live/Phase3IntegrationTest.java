package com.krikbuzz.live;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.krikbuzz.live.config.AppProperties;
import com.krikbuzz.live.match.Match;
import com.krikbuzz.live.match.MatchRepository;
import com.krikbuzz.live.realtime.MatchWebSocketHub;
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
import java.net.http.WebSocketHandshakeException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@TestPropertySource(properties = {
        "app.realtime.redis-enabled=true",
        "app.realtime.heartbeat-interval-ms=60000"
})
class Phase3IntegrationTest {

    private static final int FAN_OUT_CLIENT_COUNT = 50;

    @LocalServerPort
    private int port;

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private AppProperties appProperties;

    @Autowired
    private MatchRepository matchRepository;

    @Autowired
    private MatchWebSocketHub hub;

    @Autowired
    private RedisMessageListenerContainer redisListenerContainer;

    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .build();

    @Test
    void fiftyConcurrentClientsReceiveEveryBallViaRedisPubSubWithin1000ms() throws Exception {
        assertThat(redisListenerContainer.isRunning()).isTrue();
        String adminToken = loginAdmin();

        List<TestWsClient> clients = new ArrayList<>(FAN_OUT_CLIENT_COUNT);
        try {
            List<CompletableFuture<TestWsClient>> futures = new ArrayList<>(FAN_OUT_CLIENT_COUNT);
            for (int i = 0; i < FAN_OUT_CLIENT_COUNT; i++) {
                futures.add(connectAsync("/ws?matchId=demo"));
            }
            for (CompletableFuture<TestWsClient> f : futures) {
                clients.add(f.get(10, TimeUnit.SECONDS));
            }
            awaitCondition(() -> hub.activeSessionCount("demo") >= FAN_OUT_CLIENT_COUNT, 5_000);

            int deliveries = 3;
            for (int i = 0; i < deliveries; i++) {
                long startNanos = System.nanoTime();
                JsonNode sim = simulate(adminToken, "demo", null);
                int expectedSeq = sim.get("ball").get("seq").asInt();

                for (TestWsClient client : clients) {
                    long remainingMs = 1_000L - TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);
                    assertThat(remainingMs)
                            .as("Fan-out to all 50 clients exceeded 1000ms for seq %s", expectedSeq)
                            .isPositive();
                    JsonNode msg = client.pollMessage(remainingMs, TimeUnit.MILLISECONDS);
                    assertThat(msg)
                            .as("Client did not receive seq %s within 1000ms", expectedSeq)
                            .isNotNull();
                    assertThat(msg.get("type").asText()).isEqualTo("ball");
                    assertThat(msg.get("seq").asInt()).isEqualTo(expectedSeq);
                    assertThat(msg.get("matchId").asText()).isEqualTo("demo");
                    assertThat(msg.get("ball").get("seq").asInt()).isEqualTo(expectedSeq);
                    assertThat(msg.hasNonNull("scorecard")).isTrue();
                    assertThat(msg.has("overCompleted")).isTrue();
                    assertThat(msg.has("inningsCompleted")).isTrue();
                    assertThat(msg.has("matchCompleted")).isTrue();
                }

                long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);
                assertThat(elapsedMs).isLessThanOrEqualTo(1_000L);
            }

            // Ensure no duplicate extra frames arrived on any client.
            for (TestWsClient client : clients) {
                assertThat(client.pollMessage(50, TimeUnit.MILLISECONDS)).isNull();
            }
        } finally {
            closeAll(clients);
        }
    }

    @Test
    void disconnectBowlFiveAndReconnectWithSinceReplaysBeforeLiveWithZeroGapsOrDuplicates() throws Exception {
        String adminToken = loginAdmin();

        TestWsClient initial = connect("/ws?matchId=demo");
        int lastSeq;
        try {
            JsonNode liveBefore = simulate(adminToken, "demo", null);
            lastSeq = liveBefore.get("ball").get("seq").asInt();
            JsonNode received = initial.pollMessage(2, TimeUnit.SECONDS);
            assertThat(received).isNotNull();
            assertThat(received.get("seq").asInt()).isEqualTo(lastSeq);
        } finally {
            initial.close();
        }

        // Bowl 5 balls while disconnected.
        List<Integer> missedSeqs = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            JsonNode sim = simulate(adminToken, "demo", null);
            missedSeqs.add(sim.get("ball").get("seq").asInt());
        }

        // Reconnect with since=<lastSeq>, then immediately bowl 3 live balls.
        TestWsClient reconnected = connect("/ws?matchId=demo&since=" + lastSeq);
        try {
            List<Integer> liveSeqs = new ArrayList<>();
            for (int i = 0; i < 3; i++) {
                JsonNode sim = simulate(adminToken, "demo", null);
                liveSeqs.add(sim.get("ball").get("seq").asInt());
            }

            List<Integer> expectedSeqs = new ArrayList<>(missedSeqs);
            expectedSeqs.addAll(liveSeqs);

            List<JsonNode> receivedFrames = new ArrayList<>();
            for (int i = 0; i < expectedSeqs.size(); i++) {
                JsonNode frame = reconnected.pollMessage(2, TimeUnit.SECONDS);
                assertThat(frame).isNotNull();
                assertThat(frame.get("type").asText()).isEqualTo("ball");
                receivedFrames.add(frame);
            }

            List<Integer> actualSeqs = receivedFrames.stream()
                    .map(f -> f.get("seq").asInt())
                    .toList();
            assertThat(actualSeqs).isEqualTo(expectedSeqs);

            // Replayed frames omit scorecard; live frames include scorecard.
            for (int i = 0; i < missedSeqs.size(); i++) {
                assertThat(receivedFrames.get(i).has("scorecard")).isFalse();
            }
            for (int i = missedSeqs.size(); i < expectedSeqs.size(); i++) {
                assertThat(receivedFrames.get(i).hasNonNull("scorecard")).isTrue();
            }

            assertThat(reconnected.pollMessage(100, TimeUnit.MILLISECONDS)).isNull();
        } finally {
            reconnected.close();
        }
    }

    @Test
    void replayCrossesCycleResetBoundaryWhenSincePositiveAndScopesSinceZeroToCurrentCycle() throws Exception {
        String adminToken = loginAdmin();
        String matchId = createMatch(1); // 1 over per innings

        TestWsClient client = connect("/ws?matchId=" + matchId);
        int disconnectSeq;
        try {
            // Cycle 1, Innings 1: 6 legal singles -> completes innings 1 (seq 1..6)
            for (int i = 0; i < 6; i++) {
                simulate(adminToken, matchId, Map.of("batter", "A", "bowler", "B", "runsBatter", 1));
            }
            for (int expected = 1; expected <= 6; expected++) {
                JsonNode msg = client.pollMessage(2, TimeUnit.SECONDS);
                assertThat(msg).isNotNull();
                assertThat(msg.get("seq").asInt()).isEqualTo(expected);
            }
            disconnectSeq = 6;
        } finally {
            client.close();
        }

        // Innings 2: seq 7 (six), seq 8 (single -> chase complete, Cycle 1 ends!)
        assertThat(simulate(adminToken, matchId, Map.of("batter", "C", "bowler", "D", "runsBatter", 6))
                .get("ball").get("seq").asInt()).isEqualTo(7);
        JsonNode cycleEnd = simulate(adminToken, matchId, Map.of("batter", "C", "bowler", "D", "runsBatter", 1));
        assertThat(cycleEnd.get("ball").get("seq").asInt()).isEqualTo(8);
        assertThat(cycleEnd.get("ball").get("cycleNumber").asInt()).isEqualTo(1);

        // Cycle 2, Innings 1: seq 9, seq 10
        JsonNode c2b1 = simulate(adminToken, matchId, Map.of("batter", "A", "bowler", "B", "runsBatter", 4));
        assertThat(c2b1.get("ball").get("seq").asInt()).isEqualTo(9);
        assertThat(c2b1.get("ball").get("cycleNumber").asInt()).isEqualTo(2);
        assertThat(simulate(adminToken, matchId, Map.of("batter", "A", "bowler", "B", "runsBatter", 2))
                .get("ball").get("seq").asInt()).isEqualTo(10);

        // Reconnect with since=6 (> 0): MUST replay across cycle boundary (7, 8, 9, 10) before live (11, 12).
        TestWsClient reconnected = connect("/ws?matchId=" + matchId + "&since=" + disconnectSeq);
        try {
            simulate(adminToken, matchId, Map.of("batter", "A", "bowler", "B", "runsBatter", 1)); // seq 11
            simulate(adminToken, matchId, Map.of("batter", "A", "bowler", "B", "runsBatter", 0)); // seq 12

            List<Integer> seqs = new ArrayList<>();
            for (int i = 0; i < 6; i++) {
                JsonNode frame = reconnected.pollMessage(2, TimeUnit.SECONDS);
                assertThat(frame).isNotNull();
                seqs.add(frame.get("seq").asInt());
            }
            assertThat(seqs).containsExactly(7, 8, 9, 10, 11, 12);
            assertThat(reconnected.pollMessage(100, TimeUnit.MILLISECONDS)).isNull();
        } finally {
            reconnected.close();
        }

        // Reconnect with since=0: MUST replay current cycle ONLY (Cycle 2: seq 9, 10, 11, 12).
        TestWsClient sinceZero = connect("/ws?matchId=" + matchId + "&since=0");
        try {
            List<Integer> seqs = new ArrayList<>();
            for (int i = 0; i < 4; i++) {
                JsonNode frame = sinceZero.pollMessage(2, TimeUnit.SECONDS);
                assertThat(frame).isNotNull();
                seqs.add(frame.get("seq").asInt());
            }
            assertThat(seqs).containsExactly(9, 10, 11, 12);
            assertThat(sinceZero.pollMessage(100, TimeUnit.MILLISECONDS)).isNull();
        } finally {
            sinceZero.close();
        }
    }

    @Test
    void handshakeRejectsInvalidParamsAndAllowsInvalidOptionalJwtAsSpectator() throws Exception {
        assertHandshakeRejected("/ws", 400);
        assertHandshakeRejected("/ws?matchId=", 400);
        assertHandshakeRejected("/ws?matchId=does-not-exist", 404);
        assertHandshakeRejected("/ws?matchId=demo&since=-1", 400);
        assertHandshakeRejected("/ws?matchId=demo&since=abc", 400);
        assertHandshakeRejected("/ws?matchId=demo&since=", 400);

        String adminToken = loginAdmin();
        TestWsClient spectatorWithBadJwt = connect("/ws?matchId=demo&token=invalid.jwt.token");
        try {
            JsonNode sim = simulate(adminToken, "demo", null);
            int expectedSeq = sim.get("ball").get("seq").asInt();
            JsonNode frame = spectatorWithBadJwt.pollMessage(2, TimeUnit.SECONDS);
            assertThat(frame).isNotNull();
            assertThat(frame.get("seq").asInt()).isEqualTo(expectedSeq);
        } finally {
            spectatorWithBadJwt.close();
        }
    }

    private void assertHandshakeRejected(String pathAndQuery, int expectedStatus) {
        URI uri = URI.create("ws://localhost:" + port + pathAndQuery);
        assertThatThrownBy(() -> httpClient.newWebSocketBuilder()
                .buildAsync(uri, new WebSocket.Listener() {
                })
                .get(5, TimeUnit.SECONDS))
                .isInstanceOf(ExecutionException.class)
                .hasCauseInstanceOf(WebSocketHandshakeException.class)
                .satisfies(ex -> {
                    WebSocketHandshakeException whe = (WebSocketHandshakeException) ex.getCause();
                    assertThat(whe.getResponse().statusCode()).isEqualTo(expectedStatus);
                });
    }

    private TestWsClient connect(String pathAndQuery) throws Exception {
        return connectAsync(pathAndQuery).get(5, TimeUnit.SECONDS);
    }

    private CompletableFuture<TestWsClient> connectAsync(String pathAndQuery) {
        URI uri = URI.create("ws://localhost:" + port + pathAndQuery);
        TestWsClient client = new TestWsClient(objectMapper);
        return httpClient.newWebSocketBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .buildAsync(uri, client)
                .thenApply(ws -> {
                    client.attach(ws);
                    return client;
                });
    }

    private void closeAll(List<TestWsClient> clients) {
        for (TestWsClient client : clients) {
            client.close();
        }
    }

    private String loginAdmin() throws Exception {
        ResponseEntity<String> response = restTemplate.postForEntity(
                "/api/auth/login",
                Map.of(
                        "email", appProperties.admin().email(),
                        "password", appProperties.admin().password()
                ),
                String.class
        );
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        return objectMapper.readTree(response.getBody()).get("token").asText();
    }

    private JsonNode simulate(String adminToken, String matchId, Map<String, Object> body) throws Exception {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(adminToken);
        HttpEntity<?> entity;
        if (body == null) {
            entity = new HttpEntity<>(headers);
        } else {
            headers.setContentType(MediaType.APPLICATION_JSON);
            entity = new HttpEntity<>(body, headers);
        }
        ResponseEntity<String> response = restTemplate.postForEntity(
                "/api/matches/" + matchId + "/simulate",
                entity,
                String.class
        );
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        return objectMapper.readTree(response.getBody());
    }

    private String createMatch(int oversPerInnings) {
        String id = "ws-test-" + UUID.randomUUID().toString().substring(0, 8);
        Match match = new Match(
                id,
                "India vs Australia WS Test",
                "India",
                "Australia",
                "LIVE",
                1,
                "0.0",
                1,
                oversPerInnings,
                1,
                Instant.now()
        );
        matchRepository.saveAndFlush(match);
        return id;
    }

    private void awaitCondition(Check check, long timeoutMs) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs);
        while (System.nanoTime() < deadline) {
            if (check.evaluate()) {
                return;
            }
            Thread.sleep(10);
        }
        assertThat(check.evaluate()).isTrue();
    }

    @FunctionalInterface
    interface Check {
        boolean evaluate();
    }

    static class TestWsClient implements WebSocket.Listener {
        private final ObjectMapper objectMapper;
        private final BlockingQueue<JsonNode> messages = new LinkedBlockingQueue<>();
        private final StringBuilder textBuffer = new StringBuilder();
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
            textBuffer.append(data);
            if (last) {
                String json = textBuffer.toString();
                textBuffer.setLength(0);
                try {
                    messages.add(objectMapper.readTree(json));
                } catch (Exception ex) {
                    throw new RuntimeException("Failed to parse WebSocket JSON: " + json, ex);
                }
            }
            webSocket.request(1);
            return null;
        }

        @Override
        public CompletionStage<?> onClose(WebSocket webSocket, int statusCode, String reason) {
            return WebSocket.Listener.super.onClose(webSocket, statusCode, reason);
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

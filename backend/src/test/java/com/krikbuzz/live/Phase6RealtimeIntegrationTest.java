package com.krikbuzz.live;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.krikbuzz.live.ai.CommentaryGenerator;
import com.krikbuzz.live.config.AppProperties;
import com.krikbuzz.live.match.Ball;
import com.krikbuzz.live.match.BallRepository;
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
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.support.TransactionSynchronizationManager;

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
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.reset;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@TestPropertySource(properties = {
        "app.realtime.redis-enabled=true",
        "app.realtime.heartbeat-interval-ms=60000",
        "app.ai.commentary-enabled=true",
        "app.ai.commentary-async=true"
})
class Phase6RealtimeIntegrationTest {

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
    private BallRepository ballRepository;

    @Autowired
    private RedisMessageListenerContainer redisListenerContainer;

    @MockitoSpyBean
    private CommentaryGenerator commentaryGenerator;

    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .build();

    @Test
    void broadcastsBallImmediatelyThenAsyncCommentaryViaRedisPubSubWithoutSeqCollision() throws Exception {
        assertThat(redisListenerContainer.isRunning()).isTrue();
        String matchId = createMatch();
        String adminToken = loginAdmin();
        reset(commentaryGenerator);

        AtomicBoolean txActiveDuringAi = new AtomicBoolean(true);
        doAnswer(invocation -> {
            txActiveDuringAi.set(TransactionSynchronizationManager.isActualTransactionActive());
            Thread.sleep(250L);
            return invocation.callRealMethod();
        }).when(commentaryGenerator).generate(any());

        TestWsClient client = connect("/ws?matchId=" + matchId);
        try {
            // Delivery 1: ball frame must arrive before the 250ms commentary delay finishes.
            long startNanos = System.nanoTime();
            JsonNode sim1 = simulate(adminToken, matchId, Map.of("batter", "Kohli", "bowler", "Starc", "runsBatter", 6));
            long ball1Id = sim1.get("ball").get("id").asLong();
            int ball1Seq = sim1.get("ball").get("seq").asInt();

            JsonNode frame1 = client.pollMessage(2, TimeUnit.SECONDS);
            long ballFrameLatencyMs = (System.nanoTime() - startNanos) / 1_000_000L;
            assertThat(frame1).isNotNull();
            assertThat(frame1.get("type").asText()).isEqualTo("ball");
            assertThat(frame1.get("seq").asInt()).isEqualTo(ball1Seq);
            assertThat(ballFrameLatencyMs).isLessThan(220L);

            JsonNode commentary1 = client.pollMessage(2, TimeUnit.SECONDS);
            assertThat(commentary1).isNotNull();
            assertThat(commentary1.get("type").asText()).isEqualTo("commentary");
            assertThat(commentary1.get("matchId").asText()).isEqualTo(matchId);
            assertThat(commentary1.get("ballId").asLong()).isEqualTo(ball1Id);
            assertThat(commentary1.get("ballSeq").asInt()).isEqualTo(ball1Seq);
            assertThat(commentary1.get("cycleNumber").asInt()).isEqualTo(1);
            String text1 = commentary1.get("commentary").asText();
            assertThat(text1).contains("SIX!", "Kohli", "Starc");
            assertThat(txActiveDuringAi.get()).isFalse();

            Ball persisted1 = ballRepository.findById(ball1Id).orElseThrow();
            assertThat(persisted1.getCommentary()).isEqualTo(text1);

            // Delivery 2: ensures MatchSessionState never drops ball seq=2 or commentary for ballSeq=2.
            JsonNode sim2 = simulate(adminToken, matchId, Map.of("batter", "Kohli", "bowler", "Starc", "runsBatter", 4));
            long ball2Id = sim2.get("ball").get("id").asLong();
            int ball2Seq = sim2.get("ball").get("seq").asInt();

            JsonNode frame2 = client.pollMessage(2, TimeUnit.SECONDS);
            assertThat(frame2).isNotNull();
            assertThat(frame2.get("type").asText()).isEqualTo("ball");
            assertThat(frame2.get("seq").asInt()).isEqualTo(ball2Seq);

            JsonNode commentary2 = client.pollMessage(2, TimeUnit.SECONDS);
            assertThat(commentary2).isNotNull();
            assertThat(commentary2.get("type").asText()).isEqualTo("commentary");
            assertThat(commentary2.get("ballId").asLong()).isEqualTo(ball2Id);
            assertThat(commentary2.get("ballSeq").asInt()).isEqualTo(ball2Seq);
            assertThat(commentary2.get("commentary").asText()).contains("FOUR!");
        } finally {
            client.close();
        }

        // Reconnect catch-up with since=0 returns both balls with persisted commentary and zero gaps.
        TestWsClient reconnected = connect("/ws?matchId=" + matchId + "&since=0");
        try {
            JsonNode replay1 = reconnected.pollMessage(2, TimeUnit.SECONDS);
            JsonNode replay2 = reconnected.pollMessage(2, TimeUnit.SECONDS);
            assertThat(replay1).isNotNull();
            assertThat(replay2).isNotNull();
            assertThat(replay1.get("seq").asInt()).isEqualTo(1);
            assertThat(replay1.get("ball").get("commentary").asText()).contains("SIX!");
            assertThat(replay2.get("seq").asInt()).isEqualTo(2);
            assertThat(replay2.get("ball").get("commentary").asText()).contains("FOUR!");
        } finally {
            reconnected.close();
        }
    }

    private String createMatch() {
        String matchId = "ai-rt-" + UUID.randomUUID().toString().substring(0, 8);
        matchRepository.saveAndFlush(new Match(
                matchId,
                "India vs Australia AI Realtime",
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
        headers.setContentType(MediaType.APPLICATION_JSON);
        ResponseEntity<String> response = restTemplate.postForEntity(
                "/api/matches/" + matchId + "/simulate",
                new HttpEntity<>(body, headers),
                String.class
        );
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        return objectMapper.readTree(response.getBody());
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

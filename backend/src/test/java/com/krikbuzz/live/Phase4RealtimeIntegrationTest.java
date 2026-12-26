package com.krikbuzz.live;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.krikbuzz.live.match.Match;
import com.krikbuzz.live.match.MatchRepository;
import com.krikbuzz.live.match.MatchService;
import com.krikbuzz.live.match.dto.BallSavedEvent;
import com.krikbuzz.live.match.dto.DeliveryCommand;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ApplicationEventPublisher;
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
        "app.realtime.heartbeat-interval-ms=60000"
})
class Phase4RealtimeIntegrationTest {

    @LocalServerPort
    private int port;

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private MatchRepository matchRepository;

    @Autowired
    private MatchService matchService;

    @Autowired
    private ApplicationEventPublisher eventPublisher;

    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .build();

    @Test
    void publishesTop50LeaderboardViaRedisPubSubOncePerScoredOver() throws Exception {
        String matchId = "lb-rt-" + UUID.randomUUID().toString().substring(0, 8);
        matchRepository.saveAndFlush(new Match(
                matchId,
                "India vs Australia LB Realtime",
                "India",
                "Australia",
                "LIVE",
                1,
                "0.0",
                1,
                2,
                1,
                Instant.now()
        ));

        // 55 fans predict over 0 so the broadcast must cap at 50 entries.
        // Actual over total will be 5 runs ("0-5"): 20 exact (10), 20 adjacent (3), 15 opposite (0).
        for (int i = 0; i < 55; i++) {
            String token = signupFan("Fan" + String.format("%02d", i));
            String bucket = (i < 20) ? "0-5" : (i < 40 ? "6-10" : "11+");
            postPrediction(matchId, token, 1, 0, bucket);
        }

        TestWsClient client = connect("/ws?matchId=" + matchId);
        try {
            // Bowl 5 singles + 1 dot = 5 runs ("0-5").
            BallSavedEvent sixthEvent = null;
            for (int i = 0; i < 6; i++) {
                int runs = (i < 5) ? 1 : 0;
                sixthEvent = matchService.recordBall(
                        matchId,
                        new DeliveryCommand("Kohli", "Starc", runs, 0, null, true, false, null, null)
                );
            }
            // Wait for all 6 ball frames and the single leaderboard frame (listener order may interleave them).
            int ballCount = 0;
            int leaderboardCount = 0;
            JsonNode leaderboardFrame = null;
            for (int i = 0; i < 7; i++) {
                JsonNode msg = client.pollMessage(2, TimeUnit.SECONDS);
                assertThat(msg).as("Expected 6 ball frames and 1 leaderboard frame (received balls=%d, lb=%d)",
                        ballCount, leaderboardCount).isNotNull();
                String type = msg.path("type").asText();
                if ("ball".equals(type)) {
                    ballCount++;
                } else if ("leaderboard".equals(type)) {
                    leaderboardCount++;
                    leaderboardFrame = msg;
                }
            }
            assertThat(ballCount).isEqualTo(6);
            assertThat(leaderboardCount).isEqualTo(1);

            assertThat(leaderboardFrame).isNotNull();
            assertThat(leaderboardFrame.get("matchId").asText()).isEqualTo(matchId);
            JsonNode leaderboard = leaderboardFrame.get("leaderboard");
            assertThat(leaderboard.isArray()).isTrue();
            assertThat(leaderboard).hasSize(50);
            assertThat(leaderboard.get(0).get("rank").asInt()).isEqualTo(1);
            assertThat(leaderboard.get(0).get("points").asInt()).isEqualTo(10);
            assertThat(leaderboard.get(0).get("correctPredictions").asInt()).isEqualTo(1);
            assertThat(leaderboard.get(19).get("points").asInt()).isEqualTo(10);
            assertThat(leaderboard.get(20).get("points").asInt()).isEqualTo(3);
            assertThat(leaderboard.get(39).get("points").asInt()).isEqualTo(3);
            assertThat(leaderboard.get(40).get("points").asInt()).isEqualTo(0);
            assertThat(leaderboard.get(49).get("rank").asInt()).isEqualTo(50);
            assertThat(leaderboard.get(49).get("points").asInt()).isEqualTo(0);

            // Re-publishing the same BallSavedEvent must NOT emit a duplicate leaderboard frame.
            eventPublisher.publishEvent(sixthEvent);
            JsonNode unexpected;
            while ((unexpected = client.pollMessage(200, TimeUnit.MILLISECONDS)) != null) {
                assertThat(unexpected.path("type").asText())
                        .as("Unexpected duplicate leaderboard frame: %s", unexpected)
                        .isNotEqualTo("leaderboard");
            }
        } finally {
            client.close();
        }
    }

    private String signupFan(String name) throws Exception {
        String email = name.toLowerCase() + "-" + UUID.randomUUID().toString().substring(0, 8) + "@example.com";
        ResponseEntity<String> response = restTemplate.postForEntity(
                "/api/auth/signup",
                Map.of("email", email, "password", "Password123!", "name", name),
                String.class
        );
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        return objectMapper.readTree(response.getBody()).get("token").asText();
    }

    private void postPrediction(String matchId, String token, int innings, int over, String bucket) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        headers.setContentType(MediaType.APPLICATION_JSON);
        ResponseEntity<String> response = restTemplate.postForEntity(
                "/api/matches/" + matchId + "/predictions",
                new HttpEntity<>(Map.of("innings", innings, "over", over, "bucket", bucket), headers),
                String.class
        );
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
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

package com.krikbuzz.live;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.krikbuzz.live.config.AppProperties;
import com.krikbuzz.live.match.BallRepository;
import com.krikbuzz.live.match.DemoMatchSimulator;
import com.krikbuzz.live.match.Match;
import com.krikbuzz.live.match.MatchRepository;
import com.krikbuzz.live.match.MatchService;
import com.krikbuzz.live.match.dto.BallSavedEvent;
import com.krikbuzz.live.match.dto.DeliveryCommand;
import com.krikbuzz.live.match.dto.SimulateDeliveryResponse;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.event.EventListener;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class Phase2IntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private ApplicationContext applicationContext;

    @Autowired
    private MatchRepository matchRepository;

    @Autowired
    private MatchService matchService;

    @Autowired
    private AppProperties appProperties;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private CapturingBallEventListener eventListener;

    @TestConfiguration
    static class EventListenerConfig {
        @Bean
        CapturingBallEventListener capturingBallEventListener(
                BallRepository ballRepository,
                PlatformTransactionManager transactionManager
        ) {
            return new CapturingBallEventListener(ballRepository, transactionManager);
        }
    }

    static class CapturingBallEventListener {
        private final BallRepository ballRepository;
        private final TransactionTemplate requiresNewTx;
        final List<BallSavedEvent> events = new CopyOnWriteArrayList<>();
        final List<Boolean> visibleInIndependentTx = new CopyOnWriteArrayList<>();

        CapturingBallEventListener(BallRepository ballRepository, PlatformTransactionManager transactionManager) {
            this.ballRepository = ballRepository;
            this.requiresNewTx = new TransactionTemplate(transactionManager);
            this.requiresNewTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
            this.requiresNewTx.setReadOnly(true);
        }

        @EventListener
        void onBallSaved(BallSavedEvent event) {
            events.add(event);
            Boolean committed = requiresNewTx.execute(status ->
                    ballRepository.findByMatchIdAndSeqGreaterThanOrderBySeqAsc(event.matchId(), event.seq() - 1)
                            .stream()
                            .anyMatch(b -> b.getSeq() == event.seq())
            );
            visibleInIndependentTx.add(Boolean.TRUE.equals(committed));
        }

        void clear() {
            events.clear();
            visibleInIndependentTx.clear();
        }
    }

    @Test
    void simulatorSchedulerIsDisabledInTestProfileAndDemoMatchIsSeeded() throws Exception {
        assertThat(applicationContext.getBeansOfType(DemoMatchSimulator.class)).isEmpty();
        assertThat(matchRepository.existsById("demo")).isTrue();

        MvcResult listResult = mockMvc.perform(get("/api/matches"))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode matches = objectMapper.readTree(listResult.getResponse().getContentAsString());
        assertThat(matches.isArray()).isTrue();
        assertThat(matches.get(0).get("id").asText()).isEqualTo("demo");
        assertThat(matches.get(0).get("scorecard").has("oversDisplay")).isTrue();

        mockMvc.perform(get("/api/matches/demo"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value("demo"))
                .andExpect(jsonPath("$.status").value("LIVE"));

        mockMvc.perform(get("/api/matches/does-not-exist"))
                .andExpect(status().isNotFound());

        // Single-segment permitAll must NOT expose arbitrary sub-routes like /api/matches/{id}/unknown
        mockMvc.perform(get("/api/matches/demo/unknown"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void widesNoBallsAndSixthLegalBallOverRolloverWorkEndToEnd() throws Exception {
        String matchId = createMatch(5);
        String adminToken = loginAdmin();

        // 5 legal balls: 0.1..0.5 (runs: 1, 0, 2, 4, 0 = 7)
        simulateJson(matchId, adminToken, Map.of("batter", "Rohit", "bowler", "Starc", "runsBatter", 1));
        simulateJson(matchId, adminToken, Map.of("batter", "Jaiswal", "bowler", "Starc", "runsBatter", 0));
        simulateJson(matchId, adminToken, Map.of("batter", "Jaiswal", "bowler", "Starc", "runsBatter", 2));
        simulateJson(matchId, adminToken, Map.of("batter", "Jaiswal", "bowler", "Starc", "runsBatter", 4));
        JsonNode fifth = simulateJson(matchId, adminToken, Map.of("batter", "Jaiswal", "bowler", "Starc", "runsBatter", 0));
        assertThat(fifth.get("ball").get("overNumber").asInt()).isEqualTo(0);
        assertThat(fifth.get("ball").get("ballInOver").asInt()).isEqualTo(5);
        assertThat(fifth.get("scorecard").get("oversDisplay").asText()).isEqualTo("0.5");

        // Wide MUST NOT increment legalBalls or oversDisplay
        JsonNode wide = simulateJson(matchId, adminToken, Map.of("batter", "Jaiswal", "bowler", "Starc", "extraType", "WIDE"));
        assertThat(wide.get("ball").get("isLegal").asBoolean()).isFalse();
        assertThat(wide.get("ball").get("extras").asInt()).isEqualTo(1);
        assertThat(wide.get("ball").get("overNumber").asInt()).isEqualTo(0);
        assertThat(wide.get("ball").get("ballInOver").asInt()).isEqualTo(5);
        assertThat(wide.get("scorecard").get("legalBalls").asInt()).isEqualTo(5);
        assertThat(wide.get("scorecard").get("oversDisplay").asText()).isEqualTo("0.5");

        // No-ball with 1 run off bat MUST NOT increment legalBalls or oversDisplay
        JsonNode noBall = simulateJson(matchId, adminToken, Map.of(
                "batter", "Jaiswal", "bowler", "Starc", "extraType", "NO_BALL", "runsBatter", 1, "extras", 1
        ));
        assertThat(noBall.get("ball").get("isLegal").asBoolean()).isFalse();
        assertThat(noBall.get("scorecard").get("legalBalls").asInt()).isEqualTo(5);
        assertThat(noBall.get("scorecard").get("oversDisplay").asText()).isEqualTo("0.5");

        // 6th legal ball completes over 0 ("1.0"), totalRuns = 10, CRR = 10.0
        JsonNode sixth = simulateJson(matchId, adminToken, Map.of("batter", "Jaiswal", "bowler", "Starc", "runsBatter", 0));
        assertThat(sixth.get("ball").get("overNumber").asInt()).isEqualTo(0);
        assertThat(sixth.get("ball").get("ballInOver").asInt()).isEqualTo(6);
        assertThat(sixth.get("scorecard").get("legalBalls").asInt()).isEqualTo(6);
        assertThat(sixth.get("scorecard").get("oversDisplay").asText()).isEqualTo("1.0");
        assertThat(sixth.get("scorecard").get("totalRuns").asInt()).isEqualTo(10);
        assertThat(sixth.get("scorecard").get("currentRunRate").asDouble()).isEqualTo(10.0);

        // 7th legal ball rolls over to over_number = 1, ball_in_over = 1, oversDisplay = "1.1"
        JsonNode seventh = simulateJson(matchId, adminToken, Map.of("batter", "Rohit", "bowler", "Hazlewood", "runsBatter", 2));
        assertThat(seventh.get("ball").get("overNumber").asInt()).isEqualTo(1);
        assertThat(seventh.get("ball").get("ballInOver").asInt()).isEqualTo(1);
        assertThat(seventh.get("scorecard").get("legalBalls").asInt()).isEqualTo(7);
        assertThat(seventh.get("scorecard").get("oversDisplay").asText()).isEqualTo("1.1");
        // 12 runs in 7 legal balls = 12 * 6 / 7 = 10.29
        assertThat(seventh.get("scorecard").get("currentRunRate").asDouble()).isEqualTo(10.29);

        // Contradictory extraType/isLegal payload returns 400
        mockMvc.perform(post("/api/matches/" + matchId + "/simulate")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "extraType", "WIDE",
                                "isLegal", true
                        ))))
                .andExpect(status().isBadRequest());
    }

    @Test
    void demoBallsSinceFiveReturnsExactBallsGreaterThanFiveInOrder() throws Exception {
        String adminToken = loginAdmin();
        int currentLastSeq = getMatchLastSeq("demo");
        while (currentLastSeq < 9) {
            simulateJson("demo", adminToken, null);
            currentLastSeq++;
        }

        MvcResult result = mockMvc.perform(get("/api/matches/demo/balls?since=5"))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode balls = objectMapper.readTree(result.getResponse().getContentAsString()).get("balls");

        List<Integer> actualSeqs = new ArrayList<>();
        for (JsonNode b : balls) {
            actualSeqs.add(b.get("seq").asInt());
        }

        List<Integer> expectedSeqs = new ArrayList<>();
        for (int s = 6; s <= currentLastSeq; s++) {
            expectedSeqs.add(s);
        }
        assertThat(actualSeqs).isEqualTo(expectedSeqs);

        // Empty list when caught up
        mockMvc.perform(get("/api/matches/demo/balls?since=" + currentLastSeq))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.balls").isEmpty());

        // Validation errors & 404
        mockMvc.perform(get("/api/matches/demo/balls?since=-1"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/matches/demo/balls?since=1&afterSeq=2"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/matches/unknown-match/balls?since=0"))
                .andExpect(status().isNotFound());
    }

    @Test
    void demoCycleResetsScorecardWhileKeepingSeqStrictlyIncreasingAndSupportsAfterSeqReplay() throws Exception {
        String matchId = createMatch(1); // 1 over per innings for fast cycle test

        // Cycle 1, Innings 1: 6 legal singles -> total 6, overs "1.0"
        for (int i = 0; i < 6; i++) {
            matchService.recordBall(matchId, new DeliveryCommand("A", "B", 1, 0, null, true, false, null, null));
        }

        // Ball 7 starts Innings 2: hit 6
        var b7 = matchService.recordBall(matchId, new DeliveryCommand("C", "D", 6, 0, null, true, false, null, null));
        assertThat(b7.seq()).isEqualTo(7);
        assertThat(b7.cycleNumber()).isEqualTo(1);
        assertThat(b7.ball().innings()).isEqualTo(2);
        assertThat(b7.matchCompleted()).isFalse();

        // Ball 8: single chases target (7 > 6) -> match cycle 1 completed
        var b8 = matchService.recordBall(matchId, new DeliveryCommand("C", "D", 1, 0, null, true, false, null, null));
        assertThat(b8.seq()).isEqualTo(8);
        assertThat(b8.inningsCompleted()).isTrue();
        assertThat(b8.matchCompleted()).isTrue();

        // Ball 9 starts Cycle 2, Innings 1 with seq = 9 and clean scorecard!
        var b9 = matchService.recordBall(matchId, new DeliveryCommand("A", "B", 4, 0, null, true, false, null, null));
        assertThat(b9.seq()).isEqualTo(9);
        assertThat(b9.cycleNumber()).isEqualTo(2);
        assertThat(b9.ball().innings()).isEqualTo(1);
        assertThat(b9.ball().overNumber()).isZero();
        assertThat(b9.ball().ballInOver()).isEqualTo(1);
        assertThat(b9.scorecard().totalRuns()).isEqualTo(4);
        assertThat(b9.scorecard().oversDisplay()).isEqualTo("0.1");

        // Default GET and ?since=0 return ONLY current cycle (Cycle 2: seq 9)
        assertThat(fetchBallSeqs("/api/matches/" + matchId + "/balls")).containsExactly(9);
        assertThat(fetchBallSeqs("/api/matches/" + matchId + "/balls?since=0")).containsExactly(9);

        // Explicit afterSeq replay and catch-up since > 0 cross cycle boundary with zero gaps
        assertThat(fetchBallSeqs("/api/matches/" + matchId + "/balls?afterSeq=5")).containsExactly(6, 7, 8, 9);
        assertThat(fetchBallSeqs("/api/matches/" + matchId + "/balls?since=5")).containsExactly(6, 7, 8, 9);
        assertThat(fetchBallSeqs("/api/matches/" + matchId + "/balls?afterSeq=0")).containsExactly(1, 2, 3, 4, 5, 6, 7, 8, 9);
    }

    @Test
    void concurrentSavesProduceGapFreeStrictlyIncreasingSeq() throws Exception {
        String matchId = createMatch(5);
        int threads = 8;
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Integer> seqs = Collections.synchronizedList(new ArrayList<>());

        try (ExecutorService pool = Executors.newFixedThreadPool(threads)) {
            List<Future<SimulateDeliveryResponse>> futures = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    start.await(5, TimeUnit.SECONDS);
                    return matchService.simulateDelivery(matchId, null);
                }));
            }
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            for (Future<SimulateDeliveryResponse> f : futures) {
                seqs.add(f.get(10, TimeUnit.SECONDS).ball().seq());
            }
        }

        Collections.sort(seqs);
        assertThat(seqs).containsExactly(1, 2, 3, 4, 5, 6, 7, 8);
        assertThat(matchRepository.findById(matchId).orElseThrow().getNextSeq()).isEqualTo(9);
    }

    @Test
    void ballSavedEventFiresOnlyAfterCommitAndNotOnRollback() {
        String matchId = createMatch(5);
        eventListener.clear();

        TransactionTemplate txTemplate = new TransactionTemplate(transactionManager);
        txTemplate.executeWithoutResult(status -> {
            matchService.recordBall(matchId, new DeliveryCommand("A", "B", 4, 0, null, true, false, null, null));
            // Must NOT have fired while transaction is still open.
            assertThat(eventListener.events).isEmpty();
            status.setRollbackOnly();
        });
        // Must NOT have fired after rollback.
        assertThat(eventListener.events).isEmpty();

        txTemplate.executeWithoutResult(status -> {
            matchService.recordBall(matchId, new DeliveryCommand("A", "B", 6, 0, null, true, false, null, null));
            assertThat(eventListener.events).isEmpty();
        });

        assertThat(eventListener.events).hasSize(1);
        assertThat(eventListener.events.getFirst().matchId()).isEqualTo(matchId);
        assertThat(eventListener.events.getFirst().seq()).isEqualTo(1);
        assertThat(eventListener.visibleInIndependentTx).containsExactly(true);
    }

    private String createMatch(int oversPerInnings) {
        String id = "test-" + UUID.randomUUID().toString().substring(0, 8);
        Match match = new Match(
                id,
                "India vs Australia Test",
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

    private String loginAdmin() throws Exception {
        String body = objectMapper.writeValueAsString(Map.of(
                "email", appProperties.admin().email(),
                "password", appProperties.admin().password()
        ));
        MvcResult result = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString()).get("token").asText();
    }

    private int getMatchLastSeq(String matchId) throws Exception {
        MvcResult result = mockMvc.perform(get("/api/matches/" + matchId))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString()).get("lastSeq").asInt();
    }

    private JsonNode simulateJson(String matchId, String token, Map<String, Object> payload) throws Exception {
        var req = post("/api/matches/" + matchId + "/simulate")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
        if (payload != null) {
            req.contentType(MediaType.APPLICATION_JSON)
                    .content(objectMapper.writeValueAsString(payload));
        }
        MvcResult result = mockMvc.perform(req)
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString());
    }

    private List<Integer> fetchBallSeqs(String url) throws Exception {
        MvcResult result = mockMvc.perform(get(url))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode balls = objectMapper.readTree(result.getResponse().getContentAsString()).get("balls");
        List<Integer> seqs = new ArrayList<>();
        for (JsonNode b : balls) {
            seqs.add(b.get("seq").asInt());
        }
        return seqs;
    }
}

package com.krikbuzz.live;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.krikbuzz.live.match.Ball;
import com.krikbuzz.live.match.BallRepository;
import com.krikbuzz.live.match.Match;
import com.krikbuzz.live.match.MatchRepository;
import com.krikbuzz.live.match.MatchService;
import com.krikbuzz.live.match.dto.BallSavedEvent;
import com.krikbuzz.live.match.dto.DeliveryCommand;
import com.krikbuzz.live.prediction.Prediction;
import com.krikbuzz.live.prediction.PredictionRepository;
import com.krikbuzz.live.prediction.PredictionScoringListener;
import com.krikbuzz.live.prediction.PredictionScoringService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class Phase4IntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private MatchRepository matchRepository;

    @Autowired
    private BallRepository ballRepository;

    @Autowired
    private MatchService matchService;

    @Autowired
    private PredictionRepository predictionRepository;

    @Autowired
    private ApplicationEventPublisher eventPublisher;

    @Autowired
    private PredictionScoringListener scoringListener;

    @MockitoSpyBean
    private PredictionScoringService scoringService;

    @Test
    void createPredictionValidatesAuthBucketsBoundsAndUnknownMatch() throws Exception {
        String matchId = createMatch("LIVE", 1, 5);
        TestUser fan = signupFan("Alice");

        // Unauthenticated -> 401
        mockMvc.perform(post("/api/matches/" + matchId + "/predictions")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("innings", 1, "over", 0, "bucket", "0-5"))))
                .andExpect(status().isUnauthorized());

        // Valid upcoming prediction -> 201
        mockMvc.perform(post("/api/matches/" + matchId + "/predictions")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + fan.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("innings", 1, "over", 0, "bucket", "6-10"))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").isNumber())
                .andExpect(jsonPath("$.matchId").value(matchId))
                .andExpect(jsonPath("$.userId").value(fan.id().toString()))
                .andExpect(jsonPath("$.innings").value(1))
                .andExpect(jsonPath("$.over").value(0))
                .andExpect(jsonPath("$.bucket").value("6-10"))
                .andExpect(jsonPath("$.scored").value(false))
                .andExpect(jsonPath("$.pointsAwarded").doesNotExist());

        // Invalid buckets -> 400
        for (String badBucket : List.of("0-4", "6-10 ", " 0-5", "12+", "")) {
            mockMvc.perform(post("/api/matches/" + matchId + "/predictions")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + fan.token())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of("innings", 1, "over", 1, "bucket", badBucket))))
                    .andExpect(status().isBadRequest());
        }

        // Out-of-range innings/over -> 400
        mockMvc.perform(post("/api/matches/" + matchId + "/predictions")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + fan.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("innings", 3, "over", 1, "bucket", "0-5"))))
                .andExpect(status().isBadRequest());
        mockMvc.perform(post("/api/matches/" + matchId + "/predictions")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + fan.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("innings", 0, "over", 1, "bucket", "0-5"))))
                .andExpect(status().isBadRequest());
        mockMvc.perform(post("/api/matches/" + matchId + "/predictions")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + fan.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("innings", 1, "over", -1, "bucket", "0-5"))))
                .andExpect(status().isBadRequest());
        mockMvc.perform(post("/api/matches/" + matchId + "/predictions")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + fan.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("innings", 1, "over", 5, "bucket", "0-5"))))
                .andExpect(status().isBadRequest());

        // Unknown match -> 404
        mockMvc.perform(post("/api/matches/does-not-exist/predictions")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + fan.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("innings", 1, "over", 0, "bucket", "0-5"))))
                .andExpect(status().isNotFound());
    }

    @Test
    void rejectsDuplicatePredictionWith409() throws Exception {
        String matchId = createMatch("LIVE", 1, 5);
        TestUser fan = signupFan("Dup Fan");

        postPrediction(matchId, fan.token(), 1, 2, "0-5")
                .andExpect(status().isCreated());

        postPrediction(matchId, fan.token(), 1, 2, "11+")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("Prediction already submitted for this over"));
    }

    @Test
    void lockingRejectsStartedWideOnlyPastCompletedInningsAndCompletedMatch() throws Exception {
        String matchId = createMatch("LIVE", 1, 3);
        TestUser fan = signupFan("Lock Fan");

        // Bowl a WIDE as the first delivery of over 0 (currentOver stays "0.0", ball exists in over 0).
        matchService.recordBall(matchId, new DeliveryCommand("A", "B", 0, 1, "WIDE", false, false, null, null));
        postPrediction(matchId, fan.token(), 1, 0, "0-5")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("Predictions for this over are locked"));

        // Over 1 is still open while in over 0.
        postPrediction(matchId, fan.token(), 1, 1, "6-10")
                .andExpect(status().isCreated());

        // Complete over 0 (6 legal balls) and bowl 1 ball of over 1.
        for (int i = 0; i < 6; i++) {
            matchService.recordBall(matchId, new DeliveryCommand("A", "B", 1, 0, null, true, false, null, null));
        }
        matchService.recordBall(matchId, new DeliveryCommand("A", "B", 0, 0, null, true, false, null, null));

        // Both past over 0 and started over 1 are locked.
        postPrediction(matchId, fan.token(), 1, 0, "11+")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("Predictions for this over are locked"));
        postPrediction(matchId, fan.token(), 1, 1, "11+")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("Predictions for this over are locked"));

        // Take 10 wickets mid-over (during over 1) to end innings 1 early.
        for (int i = 0; i < 10; i++) {
            matchService.recordBall(matchId, new DeliveryCommand("A", "B", 0, 0, null, true, true, "bowled", null));
        }
        // Unbowled over 2 of innings 1 is locked because innings 1 is already over.
        postPrediction(matchId, fan.token(), 1, 2, "0-5")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("Predictions for this over are locked"));

        // Innings 2 over 0 is still open before innings 2 starts.
        postPrediction(matchId, fan.token(), 2, 0, "0-5")
                .andExpect(status().isCreated());

        // Start innings 2 -> innings 1 remains locked (targetInnings < currentInnings).
        matchService.recordBall(matchId, new DeliveryCommand("C", "D", 1, 0, null, true, false, null, null));
        postPrediction(matchId, fan.token(), 1, 2, "0-5")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("Predictions for this over are locked"));

        // Match with status COMPLETED rejects all predictions.
        String completedMatchId = createMatch("COMPLETED", 1, 5);
        postPrediction(completedMatchId, fan.token(), 1, 0, "0-5")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("Predictions for this over are locked"));
    }

    @Test
    void scoresExactAdjacentOppositeOnSixthLegalBallWithAllExtrasAndIsIdempotent() throws Exception {
        String matchId = createMatch("LIVE", 1, 5);
        TestUser exactUser = signupFan("Exact");
        TestUser adjacentUser = signupFan("Adjacent");
        TestUser oppositeUser = signupFan("Opposite");

        postPrediction(matchId, exactUser.token(), 1, 0, "11+").andExpect(status().isCreated());
        postPrediction(matchId, adjacentUser.token(), 1, 0, "6-10").andExpect(status().isCreated());
        postPrediction(matchId, oppositeUser.token(), 1, 0, "0-5").andExpect(status().isCreated());

        // 5 legal balls + wide + no-ball + bye + leg-bye + penalty extra
        // Total runs so far: 1 + 0 + 1(wd) + 2(nb: 1 bat + 1 extra) + 2(bye) + 1(lb) + 5(penalty) = 12
        matchService.recordBall(matchId, new DeliveryCommand("A", "B", 1, 0, null, true, false, null, null));       // legal 1 -> 1
        matchService.recordBall(matchId, new DeliveryCommand("A", "B", 0, 1, "WIDE", false, false, null, null));    // illegal -> 2
        matchService.recordBall(matchId, new DeliveryCommand("A", "B", 1, 1, "NO_BALL", false, false, null, null)); // illegal -> 4
        matchService.recordBall(matchId, new DeliveryCommand("A", "B", 0, 2, "BYE", true, false, null, null));      // legal 2 -> 6
        matchService.recordBall(matchId, new DeliveryCommand("A", "B", 0, 1, "LEG_BYE", true, false, null, null));  // legal 3 -> 7
        // Penalty runs (e.g. 5 penalty extras on legal delivery 4)
        matchService.recordBall(matchId, new DeliveryCommand("A", "B", 0, 5, null, true, false, null, null));       // legal 4 -> 12
        matchService.recordBall(matchId, new DeliveryCommand("A", "B", 0, 0, null, true, false, null, null));       // legal 5 -> 12

        // Must NOT be scored yet (only 5 legal balls bowled, even though 7 deliveries were bowled).
        List<Prediction> beforeSixth = predictionRepository
                .findByMatchIdAndCycleNumberAndInningsAndOverNumberOrderByIdAsc(matchId, 1, 1, 0);
        assertThat(beforeSixth).allMatch(p -> !p.isScored() && p.getPointsAwarded() == null);

        // 6th legal ball (dot ball) triggers scoring for actualRuns = 12 -> bucket "11+".
        BallSavedEvent sixthEvent = matchService.recordBall(
                matchId, new DeliveryCommand("A", "B", 0, 0, null, true, false, null, null)
        );
        assertThat(sixthEvent.overCompleted()).isTrue();

        List<Prediction> afterSixth = predictionRepository
                .findByMatchIdAndCycleNumberAndInningsAndOverNumberOrderByIdAsc(matchId, 1, 1, 0);
        assertThat(afterSixth).allMatch(p -> p.isScored() && p.getActualRuns() == 12 && "11+".equals(p.getActualBucket()));
        assertPoints(afterSixth, exactUser.id(), 10);
        assertPoints(afterSixth, adjacentUser.id(), 3);
        assertPoints(afterSixth, oppositeUser.id(), 0);

        // Idempotency: re-publishing the exact same BallSavedEvent must not double-score.
        eventPublisher.publishEvent(sixthEvent);
        scoringListener.onBallSaved(sixthEvent);

        MvcResult lbResult = mockMvc.perform(get("/api/matches/" + matchId + "/leaderboard"))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode lb = objectMapper.readTree(lbResult.getResponse().getContentAsString());
        assertThat(lb).hasSize(3);
        assertThat(lb.get(0).get("userId").asText()).isEqualTo(exactUser.id().toString());
        assertThat(lb.get(0).get("points").asInt()).isEqualTo(10);
        assertThat(lb.get(0).get("correctPredictions").asInt()).isEqualTo(1);
        assertThat(lb.get(1).get("userId").asText()).isEqualTo(adjacentUser.id().toString());
        assertThat(lb.get(1).get("points").asInt()).isEqualTo(3);
        assertThat(lb.get(1).get("correctPredictions").asInt()).isEqualTo(0);
        assertThat(lb.get(2).get("userId").asText()).isEqualTo(oppositeUser.id().toString());
        assertThat(lb.get(2).get("points").asInt()).isEqualTo(0);
        assertThat(lb.get(2).get("correctPredictions").asInt()).isEqualTo(0);
    }

    @Test
    void scoresMidOverInningsEndForAllOutAndTargetChasedLeavingFutureOversUnscored() throws Exception {
        // Case 1: All out mid-over (innings 1, over 0)
        String allOutMatch = createMatch("LIVE", 1, 3);
        TestUser fan = signupFan("AllOut Fan");
        postPrediction(allOutMatch, fan.token(), 1, 0, "0-5").andExpect(status().isCreated());
        postPrediction(allOutMatch, fan.token(), 1, 1, "6-10").andExpect(status().isCreated());

        // 9 wickets with 5 runs total, then 10th wicket on ball 1 of over 1? No, all 10 in over 0!
        // 5 legal balls taking 5 wickets + 1 run each (= 5 runs), then 5 wickets on wides (still over 0)!
        for (int i = 0; i < 5; i++) {
            matchService.recordBall(allOutMatch, new DeliveryCommand("A", "B", 1, 0, null, true, true, "caught", null));
        }
        // Still 5 wickets left: 4 illegal wides with wickets (runs = 5 + 4 = 9 -> bucket "6-10"), then 10th wicket wide (runs = 10 -> "6-10")
        for (int i = 0; i < 5; i++) {
            matchService.recordBall(allOutMatch, new DeliveryCommand("A", "B", 0, 1, "WIDE", false, true, "stumped", null));
        }

        List<Prediction> over0 = predictionRepository
                .findByMatchIdAndCycleNumberAndInningsAndOverNumberOrderByIdAsc(allOutMatch, 1, 1, 0);
        List<Prediction> over1 = predictionRepository
                .findByMatchIdAndCycleNumberAndInningsAndOverNumberOrderByIdAsc(allOutMatch, 1, 1, 1);
        assertThat(over0).hasSize(1);
        assertThat(over0.getFirst().isScored()).isTrue();
        assertThat(over0.getFirst().getActualRuns()).isEqualTo(10);
        assertThat(over0.getFirst().getPointsAwarded()).isEqualTo(3); // 0-5 vs 6-10
        assertThat(over1).hasSize(1);
        assertThat(over1.getFirst().isScored()).isFalse();

        // Case 2: Target chased mid-over (innings 2, over 0)
        postPrediction(allOutMatch, fan.token(), 2, 0, "11+").andExpect(status().isCreated());
        postPrediction(allOutMatch, fan.token(), 2, 1, "0-5").andExpect(status().isCreated());

        // Target is 11 (innings 1 scored 10). Bowl 6 + 6 = 12 in 2 balls of innings 2 over 0.
        matchService.recordBall(allOutMatch, new DeliveryCommand("C", "D", 6, 0, null, true, false, null, null));
        BallSavedEvent chaseEvent = matchService.recordBall(
                allOutMatch, new DeliveryCommand("C", "D", 6, 0, null, true, false, null, null)
        );
        assertThat(chaseEvent.overCompleted()).isFalse();
        assertThat(chaseEvent.inningsCompleted()).isTrue();
        assertThat(chaseEvent.matchCompleted()).isTrue();

        List<Prediction> inn2Over0 = predictionRepository
                .findByMatchIdAndCycleNumberAndInningsAndOverNumberOrderByIdAsc(allOutMatch, 1, 2, 0);
        List<Prediction> inn2Over1 = predictionRepository
                .findByMatchIdAndCycleNumberAndInningsAndOverNumberOrderByIdAsc(allOutMatch, 1, 2, 1);
        assertThat(inn2Over0).hasSize(1);
        assertThat(inn2Over0.getFirst().isScored()).isTrue();
        assertThat(inn2Over0.getFirst().getActualRuns()).isEqualTo(12);
        assertThat(inn2Over0.getFirst().getPointsAwarded()).isEqualTo(10);
        assertThat(inn2Over1).hasSize(1);
        assertThat(inn2Over1.getFirst().isScored()).isFalse();

        // Over 1 of innings 2 is now locked too (innings 2 chase completed).
        postPrediction(allOutMatch, fan.token(), 2, 2, "0-5")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("Predictions for this over are locked"));
    }

    @Test
    void cycleNumberScopesLockingAndScoringSeparatelyFromPreviousCycles() throws Exception {
        String matchId = createMatch("LIVE", 2, 3);
        TestUser fan = signupFan("Cycle Fan");

        // Seed a completed Cycle 1 over 0 with 20 runs ("11+") in DB.
        ballRepository.saveAndFlush(new Ball(
                matchId, 1, 1, 1, 0, 1, "A", "B", 20, 0, null, true, false, null, null, Instant.now()
        ));

        // Cycle 2 over 0 must still be OPEN despite Cycle 1 having balls in (1, 0).
        postPrediction(matchId, fan.token(), 1, 0, "0-5")
                .andExpect(status().isCreated());

        // Match has nextSeq=2; bowl 6 dot balls in Cycle 2 over 0 (total = 0 -> "0-5", NOT 20!).
        for (int i = 0; i < 6; i++) {
            BallSavedEvent ev = matchService.recordBall(
                    matchId, new DeliveryCommand("A", "B", 0, 0, null, true, false, null, null)
            );
            assertThat(ev.cycleNumber()).isEqualTo(2);
        }

        List<Prediction> cycle2Preds = predictionRepository
                .findByMatchIdAndCycleNumberAndInningsAndOverNumberOrderByIdAsc(matchId, 2, 1, 0);
        assertThat(cycle2Preds).hasSize(1);
        assertThat(cycle2Preds.getFirst().isScored()).isTrue();
        assertThat(cycle2Preds.getFirst().getActualRuns()).isEqualTo(0);
        assertThat(cycle2Preds.getFirst().getActualBucket()).isEqualTo("0-5");
        assertThat(cycle2Preds.getFirst().getPointsAwarded()).isEqualTo(10);
    }

    @Test
    void scoringFailureDoesNotRollBackSavedBall() {
        String matchId = createMatch("LIVE", 1, 2);
        doThrow(new RuntimeException("simulated scoring outage"))
                .when(scoringService).scoreCompletedOver(eq(matchId), anyInt(), anyInt(), anyInt());
        try {
            int lastSeq = 0;
            for (int i = 0; i < 6; i++) {
                BallSavedEvent ev = matchService.recordBall(
                        matchId, new DeliveryCommand("A", "B", 1, 0, null, true, false, null, null)
                );
                lastSeq = ev.seq();
            }
            assertThat(lastSeq).isEqualTo(6);
            assertThat(ballRepository.findByMatchIdAndCycleNumberAndInningsAndOverNumberOrderBySeqAsc(matchId, 1, 1, 0))
                    .hasSize(6);
        } finally {
            reset(scoringService);
        }
    }

    @Test
    void leaderboardRanksByPointsThenCorrectPredictionsThenUserIdAndIsPublic() throws Exception {
        // 5 overs per innings = 10 overs across both innings (lets 10*3 = 30 tie with 3*10 = 30!).
        String matchId = createMatch("LIVE", 1, 5);
        TestUser uExact30 = signupFan("Exact30");
        TestUser uAdj30 = signupFan("Adj30");
        TestUser uTie1 = signupFan("TieOne");
        TestUser uTie2 = signupFan("TieTwo");
        TestUser uUnscored = signupFan("Unscored");

        // All 10 overs will score 0 runs ("0-5").
        // uExact30: 3 exact ("0-5") + 7 miss ("11+") = 30 pts, 3 correct
        // uAdj30: 10 adjacent ("6-10") = 30 pts, 0 correct
        // uTie1 & uTie2: 1 exact ("0-5") in inn1 over 0 = 10 pts, 1 correct (tie broken by userId ASC)
        for (int innings = 1; innings <= 2; innings++) {
            for (int over = 0; over < 5; over++) {
                int globalOver = (innings - 1) * 5 + over;
                postPrediction(matchId, uExact30.token(), innings, over, globalOver < 3 ? "0-5" : "11+")
                        .andExpect(status().isCreated());
                postPrediction(matchId, uAdj30.token(), innings, over, "6-10")
                        .andExpect(status().isCreated());
            }
        }
        postPrediction(matchId, uTie1.token(), 1, 0, "0-5").andExpect(status().isCreated());
        postPrediction(matchId, uTie2.token(), 1, 0, "0-5").andExpect(status().isCreated());

        // Bowl all 10 overs (60 dot balls).
        for (int i = 0; i < 60; i++) {
            matchService.recordBall(matchId, new DeliveryCommand("A", "B", 0, 0, null, true, false, null, null));
        }

        // Verify uUnscored has no scored rows (add an unscored prediction on a separate match to confirm exclusion).
        String freshMatch = createMatch("LIVE", 1, 2);
        postPrediction(freshMatch, uUnscored.token(), 1, 0, "0-5").andExpect(status().isCreated());
        mockMvc.perform(get("/api/matches/" + freshMatch + "/leaderboard"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").isEmpty());

        // Unknown match -> 404
        mockMvc.perform(get("/api/matches/does-not-exist/leaderboard"))
                .andExpect(status().isNotFound());

        // Public GET without Authorization header.
        MvcResult lbResult = mockMvc.perform(get("/api/matches/" + matchId + "/leaderboard"))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode lb = objectMapper.readTree(lbResult.getResponse().getContentAsString());

        List<TestUser> tieOrdered = new ArrayList<>(List.of(uTie1, uTie2));
        tieOrdered.sort(Comparator.comparing(u -> u.id().toString()));

        assertThat(lb).hasSize(4);
        assertRankEntry(lb.get(0), 1, uExact30.id(), "Exact30", 30, 3);
        assertRankEntry(lb.get(1), 2, uAdj30.id(), "Adj30", 30, 0);
        assertRankEntry(lb.get(2), 3, tieOrdered.get(0).id(), tieOrdered.get(0).name(), 10, 1);
        assertRankEntry(lb.get(3), 4, tieOrdered.get(1).id(), tieOrdered.get(1).name(), 10, 1);
    }

    private void assertRankEntry(JsonNode node, int rank, UUID userId, String name, long points, long correct) {
        assertThat(node.get("rank").asInt()).isEqualTo(rank);
        assertThat(node.get("userId").asText()).isEqualTo(userId.toString());
        assertThat(node.get("name").asText()).isEqualTo(name);
        assertThat(node.get("points").asLong()).isEqualTo(points);
        assertThat(node.get("correctPredictions").asLong()).isEqualTo(correct);
    }

    private void assertPoints(List<Prediction> predictions, UUID userId, int expectedPoints) {
        Prediction found = predictions.stream()
                .filter(p -> p.getUserId().equals(userId))
                .findFirst()
                .orElseThrow();
        assertThat(found.getPointsAwarded()).isEqualTo(expectedPoints);
    }

    private org.springframework.test.web.servlet.ResultActions postPrediction(
            String matchId,
            String token,
            int innings,
            int over,
            String bucket
    ) throws Exception {
        return mockMvc.perform(post("/api/matches/" + matchId + "/predictions")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                        "innings", innings,
                        "over", over,
                        "bucket", bucket
                ))));
    }

    private String createMatch(String status, int cycleNumber, int oversPerInnings) {
        String id = "pred-" + UUID.randomUUID().toString().substring(0, 8);
        Match match = new Match(
                id,
                "India vs Australia Prediction Test",
                "India",
                "Australia",
                status,
                1,
                "0.0",
                cycleNumber,
                oversPerInnings,
                1,
                Instant.now()
        );
        matchRepository.saveAndFlush(match);
        return id;
    }

    private TestUser signupFan(String name) throws Exception {
        String email = name.toLowerCase().replace(" ", "") + "-" + UUID.randomUUID().toString().substring(0, 8) + "@example.com";
        MvcResult result = mockMvc.perform(post("/api/auth/signup")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "email", email,
                                "password", "Password123!",
                                "name", name
                        ))))
                .andExpect(status().isCreated())
                .andReturn();
        JsonNode json = objectMapper.readTree(result.getResponse().getContentAsString());
        return new TestUser(
                UUID.fromString(json.get("user").get("id").asText()),
                name,
                json.get("token").asText()
        );
    }

    private record TestUser(UUID id, String name, String token) {
    }
}

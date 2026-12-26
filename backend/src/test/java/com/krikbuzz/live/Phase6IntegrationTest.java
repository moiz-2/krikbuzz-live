package com.krikbuzz.live;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.krikbuzz.live.ai.BallCommentaryListener;
import com.krikbuzz.live.ai.CommentaryGenerator;
import com.krikbuzz.live.ai.MockMatchQaResponder;
import com.krikbuzz.live.ai.dto.CommentaryRealtimeMessage;
import com.krikbuzz.live.match.Ball;
import com.krikbuzz.live.match.BallRepository;
import com.krikbuzz.live.match.Match;
import com.krikbuzz.live.match.MatchRepository;
import com.krikbuzz.live.match.MatchService;
import com.krikbuzz.live.match.dto.BallSavedEvent;
import com.krikbuzz.live.match.dto.DeliveryCommand;
import com.krikbuzz.live.realtime.MatchEventBridge;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = {
        "app.ai.commentary-enabled=true",
        "app.ai.commentary-async=true",
        "spring.jpa.properties.hibernate.generate_statistics=true"
})
class Phase6IntegrationTest {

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
    private ApplicationEventPublisher eventPublisher;

    @Autowired
    private EntityManagerFactory entityManagerFactory;

    @Autowired
    private BallCommentaryListener commentaryListener;

    @MockitoBean
    private MatchEventBridge matchEventBridge;

    @MockitoSpyBean
    private CommentaryGenerator commentaryGenerator;

    @MockitoSpyBean
    private MockMatchQaResponder mockMatchQaResponder;

    @Test
    void commentaryListenerIsEnabledAndAskValidatesAuthBodyAndMatchExistence() throws Exception {
        assertThat(commentaryListener).isNotNull();
        String matchId = createMatch(5);
        String fanToken = signupFan("QaFan");

        // 401 when unauthenticated
        mockMvc.perform(post("/api/matches/" + matchId + "/ask")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("question", "What is the score?"))))
                .andExpect(status().isUnauthorized());

        // 400 on missing body, blank, whitespace-only, and >500 chars
        mockMvc.perform(post("/api/matches/" + matchId + "/ask")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + fanToken)
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isBadRequest());

        mockMvc.perform(post("/api/matches/" + matchId + "/ask")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + fanToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest());

        mockMvc.perform(post("/api/matches/" + matchId + "/ask")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + fanToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("question", "   "))))
                .andExpect(status().isBadRequest());

        mockMvc.perform(post("/api/matches/" + matchId + "/ask")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + fanToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("question", "q".repeat(501)))))
                .andExpect(status().isBadRequest());

        // 404 on unknown match
        mockMvc.perform(post("/api/matches/does-not-exist/ask")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + fanToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("question", "What is the score?"))))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").exists());

        // 200 on exact 500-char trimmed question
        String exact500 = "  What is the score? " + "a".repeat(481) + "  ";
        assertThat(exact500.trim()).hasSize(500);
        mockMvc.perform(post("/api/matches/" + matchId + "/ask")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + fanToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("question", exact500))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.answer").isString());
    }

    @Test
    void askAnswersGroundedStatsWithoutNPlusOneRefusesUngroundedAndRunsOutsideDbTransaction() throws Exception {
        String matchId = createMatch(5);
        String fanToken = signupFan("GroundedFan");
        reset(mockMatchQaResponder);

        matchService.recordBall(matchId, new DeliveryCommand("Kohli", "Starc", 4, 0, null, true, false, null, "Cracking cover drive"));
        BallSavedEvent ball2 = matchService.recordBall(matchId, new DeliveryCommand("Kohli", "Starc", 6, 0, null, true, false, null, null));
        BallSavedEvent ball3 = matchService.recordBall(matchId, new DeliveryCommand("Kohli", "Starc", 0, 0, null, true, true, "BOWLED", null));

        // Let async commentary writes for balls 2 and 3 finish before measuring Q&A SQL count
        // (Hibernate statistics are global across threads).
        awaitCondition(() ->
                ballRepository.findById(ball2.ball().id()).orElseThrow().getCommentary() != null
                        && ballRepository.findById(ball3.ball().id()).orElseThrow().getCommentary() != null,
                3_000
        );

        AtomicBoolean txActiveDuringQa = new AtomicBoolean(true);
        doAnswer(invocation -> {
            txActiveDuringQa.set(TransactionSynchronizationManager.isActualTransactionActive());
            return invocation.callRealMethod();
        }).when(mockMatchQaResponder).answer(any(), anyString());

        Statistics stats = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        stats.clear();

        MvcResult scoreResult = mockMvc.perform(post("/api/matches/" + matchId + "/ask")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + fanToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("question", "What is the current score and overs?"))))
                .andExpect(status().isOk())
                .andReturn();

        // Strictly 2 SQL queries: 1 match lookup + 1 cycle balls lookup (no N+1).
        assertThat(stats.getPrepareStatementCount()).isLessThanOrEqualTo(2L);
        assertThat(txActiveDuringQa.get()).isFalse();

        String scoreAnswer = objectMapper.readTree(scoreResult.getResponse().getContentAsString()).get("answer").asText();
        assertThat(scoreAnswer).contains("10/1", "0.3 overs", "20.00");

        // Wicket check
        MvcResult wicketResult = mockMvc.perform(post("/api/matches/" + matchId + "/ask")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + fanToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("question", "Who got out?"))))
                .andExpect(status().isOk())
                .andReturn();
        String wicketAnswer = objectMapper.readTree(wicketResult.getResponse().getContentAsString()).get("answer").asText();
        assertThat(wicketAnswer).contains("Kohli", "Starc", "BOWLED");

        // Ungrounded question refuses without inventing numbers
        MvcResult ungroundedResult = mockMvc.perform(post("/api/matches/" + matchId + "/ask")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + fanToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("question", "What is the weather and who won the toss?"))))
                .andExpect(status().isOk())
                .andReturn();
        String ungroundedAnswer = objectMapper.readTree(ungroundedResult.getResponse().getContentAsString()).get("answer").asText();
        assertThat(ungroundedAnswer).contains("don't have enough data");
        assertThat(ungroundedAnswer).doesNotMatch(".*\\d.*");
    }

    @Test
    void slowAndFailingCommentaryNeverBlocksOrRollsBackBallAndRunsOutsideDbTransaction() throws Exception {
        String matchId = createMatch(5);
        reset(commentaryGenerator, matchEventBridge);

        CountDownLatch slowStarted = new CountDownLatch(1);
        CountDownLatch allowFinish = new CountDownLatch(1);
        AtomicBoolean txActiveDuringCommentary = new AtomicBoolean(true);

        doAnswer(invocation -> {
            txActiveDuringCommentary.set(TransactionSynchronizationManager.isActualTransactionActive());
            slowStarted.countDown();
            allowFinish.await(3, TimeUnit.SECONDS);
            return "Async delayed SIX! Kohli launches Starc.";
        }).when(commentaryGenerator).generate(any());

        long startNanos = System.nanoTime();
        BallSavedEvent saved = matchService.recordBall(
                matchId,
                new DeliveryCommand("Kohli", "Starc", 6, 0, null, true, false, null, null)
        );
        long elapsedMs = (System.nanoTime() - startNanos) / 1_000_000L;

        // Ball recording returns immediately while slow commentary is still in flight.
        assertThat(elapsedMs).isLessThan(1_000L);
        assertThat(slowStarted.await(2, TimeUnit.SECONDS)).isTrue();
        assertThat(txActiveDuringCommentary.get()).isFalse();
        assertThat(ballRepository.findById(saved.ball().id()).orElseThrow().getCommentary()).isNull();

        allowFinish.countDown();
        awaitCommentary(saved.ball().id(), "Async delayed SIX! Kohli launches Starc.");
        verify(matchEventBridge, timeout(2_000)).publishEvent(eq(matchId), any(CommentaryRealtimeMessage.class));

        // Duplicate BallSavedEvent must NOT overwrite existing commentary or emit another commentary event.
        reset(commentaryGenerator, matchEventBridge);
        eventPublisher.publishEvent(saved);
        Thread.sleep(150L);
        assertThat(ballRepository.findById(saved.ball().id()).orElseThrow().getCommentary())
                .isEqualTo("Async delayed SIX! Kohli launches Starc.");
        verify(matchEventBridge, never()).publishEvent(eq(matchId), any(CommentaryRealtimeMessage.class));

        // Failing commentary generator must NOT roll back the saved ball.
        reset(commentaryGenerator, matchEventBridge);
        doThrow(new RuntimeException("Simulated AI outage")).when(commentaryGenerator).generate(any());
        BallSavedEvent ball2 = matchService.recordBall(
                matchId,
                new DeliveryCommand("Kohli", "Starc", 1, 0, null, true, false, null, null)
        );
        verify(commentaryGenerator, timeout(2_000)).generate(any());
        assertThat(ballRepository.findById(ball2.ball().id())).isPresent();
        assertThat(ballRepository.findById(ball2.ball().id()).orElseThrow().getCommentary()).isNull();

        // Failing Redis publish must NOT roll back persisted commentary.
        reset(commentaryGenerator, matchEventBridge);
        doAnswer(invocation -> invocation.callRealMethod()).when(commentaryGenerator).generate(any());
        doThrow(new RuntimeException("Redis down")).when(matchEventBridge).publishEvent(eq(matchId), any(CommentaryRealtimeMessage.class));
        BallSavedEvent ball3 = matchService.recordBall(
                matchId,
                new DeliveryCommand("Rohit", "Starc", 4, 0, null, true, false, null, null)
        );
        awaitCondition(() -> ballRepository.findById(ball3.ball().id()).orElseThrow().getCommentary() != null, 3_000);
        assertThat(ballRepository.findById(ball3.ball().id()).orElseThrow().getCommentary()).contains("FOUR!");

        // Pre-supplied manual commentary must be preserved and skip AI generation.
        reset(commentaryGenerator, matchEventBridge);
        BallSavedEvent ball4 = matchService.recordBall(
                matchId,
                new DeliveryCommand("Rohit", "Starc", 2, 0, null, true, false, null, "Manual commentary wins")
        );
        Thread.sleep(150L);
        assertThat(ballRepository.findById(ball4.ball().id()).orElseThrow().getCommentary())
                .isEqualTo("Manual commentary wins");
        verify(commentaryGenerator, never()).generate(any());
    }

    @Test
    void skipsPersistAndBroadcastWhenDemoCycleResetsBeforeCommentaryCompletes() throws Exception {
        String matchId = createMatch(5);
        reset(commentaryGenerator, matchEventBridge);

        CountDownLatch inFlight = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger calls = new AtomicInteger();

        doAnswer(invocation -> {
            calls.incrementAndGet();
            inFlight.countDown();
            release.await(3, TimeUnit.SECONDS);
            return "Stale cycle 1 commentary";
        }).when(commentaryGenerator).generate(any());

        BallSavedEvent ball = matchService.recordBall(
                matchId,
                new DeliveryCommand("Kohli", "Starc", 4, 0, null, true, false, null, null)
        );
        assertThat(inFlight.await(2, TimeUnit.SECONDS)).isTrue();

        // Advance current_cycle while commentary generation is still running.
        Match match = matchRepository.findById(matchId).orElseThrow();
        match.setCurrentCycle(match.getCurrentCycle() + 1);
        matchRepository.saveAndFlush(match);

        release.countDown();
        awaitCondition(() -> calls.get() == 1, 2_000);
        Thread.sleep(200L);

        assertThat(ballRepository.findById(ball.ball().id()).orElseThrow().getCommentary()).isNull();
        verify(matchEventBridge, never()).publishEvent(eq(matchId), any(CommentaryRealtimeMessage.class));
    }

    private String createMatch(int oversPerInnings) {
        String matchId = "ai-" + UUID.randomUUID().toString().substring(0, 8);
        matchRepository.saveAndFlush(new Match(
                matchId,
                "India vs Australia AI Test",
                "India",
                "Australia",
                "LIVE",
                1,
                "0.0",
                1,
                oversPerInnings,
                1,
                Instant.now()
        ));
        return matchId;
    }

    private String signupFan(String name) throws Exception {
        String email = name.toLowerCase() + "-" + UUID.randomUUID().toString().substring(0, 8) + "@example.com";
        MvcResult result = mockMvc.perform(post("/api/auth/signup")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "email", email,
                                "password", "Password123!",
                                "name", name
                        ))))
                .andExpect(status().isCreated())
                .andReturn();
        JsonNode root = objectMapper.readTree(result.getResponse().getContentAsString());
        return root.get("token").asText();
    }

    private void awaitCommentary(Long ballId, String expected) throws InterruptedException {
        awaitCondition(() -> {
            Ball ball = ballRepository.findById(ballId).orElse(null);
            return ball != null && expected.equals(ball.getCommentary());
        }, 3_000);
    }

    private void awaitCondition(Check check, long timeoutMs) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs);
        while (System.nanoTime() < deadline) {
            if (check.evaluate()) {
                return;
            }
            Thread.sleep(15);
        }
        assertThat(check.evaluate()).isTrue();
    }

    @FunctionalInterface
    interface Check {
        boolean evaluate();
    }
}

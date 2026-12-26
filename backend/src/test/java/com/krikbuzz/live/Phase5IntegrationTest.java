package com.krikbuzz.live;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.krikbuzz.live.chat.ChatMessage;
import com.krikbuzz.live.chat.ChatMessageRepository;
import com.krikbuzz.live.chat.ChatModerationService;
import com.krikbuzz.live.chat.ChatRateLimiter;
import com.krikbuzz.live.match.Match;
import com.krikbuzz.live.match.MatchRepository;
import com.krikbuzz.live.realtime.MatchEventBridge;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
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
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = {
        "spring.jpa.properties.hibernate.generate_statistics=true"
})
class Phase5IntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private MatchRepository matchRepository;

    @Autowired
    private ChatMessageRepository chatMessageRepository;

    @Autowired
    private EntityManagerFactory entityManagerFactory;

    @MockitoBean
    private MatchEventBridge matchEventBridge;

    @MockitoSpyBean
    private ChatModerationService chatModerationService;

    @MockitoSpyBean
    private ChatRateLimiter chatRateLimiter;

    @Test
    void postValidatesAuthBlankLengthUnknownMatchAndPersistsTrimmedMessage() throws Exception {
        String matchId = createMatch();
        TestUser fan = signupFan("ViratFan");

        // Unauthenticated POST -> 401
        mockMvc.perform(post("/api/matches/" + matchId + "/chat")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("text", "Hello!"))))
                .andExpect(status().isUnauthorized());

        // Blank, whitespace-only, missing body, and >500-char messages -> 400
        reset(chatRateLimiter, chatModerationService, matchEventBridge);
        mockMvc.perform(post("/api/matches/" + matchId + "/chat")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + fan.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("text", "   "))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").exists());

        mockMvc.perform(post("/api/matches/" + matchId + "/chat")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + fan.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest());

        mockMvc.perform(post("/api/matches/" + matchId + "/chat")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + fan.token())
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isBadRequest());

        mockMvc.perform(post("/api/matches/" + matchId + "/chat")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + fan.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("text", "a".repeat(501)))))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(chatRateLimiter, chatModerationService, matchEventBridge);

        // Unknown match -> 404 on both POST and GET without calling rate limiter or moderation
        mockMvc.perform(post("/api/matches/does-not-exist/chat")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + fan.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("text", "Hi"))))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").exists());

        mockMvc.perform(get("/api/matches/does-not-exist/chat"))
                .andExpect(status().isNotFound());
        verifyNoInteractions(chatRateLimiter, chatModerationService, matchEventBridge);

        // Exactly 500 characters after trimming -> 201
        String exact500 = "  " + "Great shot! ".repeat(41) + "Amazing!  ";
        assertThat(exact500.trim()).hasSize(500);

        mockMvc.perform(post("/api/matches/" + matchId + "/chat")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + fan.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("text", exact500))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").isNumber())
                .andExpect(jsonPath("$.matchId").value(matchId))
                .andExpect(jsonPath("$.userId").value(fan.id().toString()))
                .andExpect(jsonPath("$.userName").value("ViratFan"))
                .andExpect(jsonPath("$.text").value(exact500.trim()))
                .andExpect(jsonPath("$.createdAt").exists());

        assertThat(chatMessageRepository.countByMatchId(matchId)).isEqualTo(1L);
        verify(matchEventBridge).publishEvent(eq(matchId), any());
    }

    @Test
    void moderationBlocksFlaggedMessageWithoutSavingOrBroadcastingAndRunsOutsideTransaction() throws Exception {
        String matchId = createMatch();
        TestUser fan = signupFan("RohitFan");
        reset(chatModerationService, matchEventBridge);

        AtomicBoolean txActiveDuringModeration = new AtomicBoolean(true);
        doAnswer(invocation -> {
            txActiveDuringModeration.set(TransactionSynchronizationManager.isActualTransactionActive());
            return invocation.callRealMethod();
        }).when(chatModerationService).moderate(anyString());

        // Flagged message -> 422, not persisted, not broadcast
        mockMvc.perform(post("/api/matches/" + matchId + "/chat")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + fan.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("text", "You are a fucking idiot"))))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.error").value("Message flagged by moderation"))
                .andExpect(jsonPath("$.reason").isNotEmpty());

        assertThat(txActiveDuringModeration.get()).isFalse();
        assertThat(chatMessageRepository.countByMatchId(matchId)).isZero();
        verify(matchEventBridge, never()).publishEvent(anyString(), any());

        // Public GET excludes blocked message
        mockMvc.perform(get("/api/matches/" + matchId + "/chat"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));

        // Clean cricket banter -> 201
        mockMvc.perform(post("/api/matches/" + matchId + "/chat")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + fan.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("text", "What a 6 from Bumrah!"))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.text").value("What a 6 from Bumrah!"));

        assertThat(chatMessageRepository.countByMatchId(matchId)).isEqualTo(1L);
        verify(matchEventBridge).publishEvent(eq(matchId), any());
    }

    @Test
    void publishFailureAfterCommitDoesNotRollBackSavedMessage() throws Exception {
        String matchId = createMatch();
        TestUser fan = signupFan("BumrahFan");
        reset(matchEventBridge);

        doThrow(new RuntimeException("Redis publish failure"))
                .when(matchEventBridge).publishEvent(eq(matchId), any());

        mockMvc.perform(post("/api/matches/" + matchId + "/chat")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + fan.token())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("text", "Yorker on target!"))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.text").value("Yorker on target!"));

        assertThat(chatMessageRepository.countByMatchId(matchId)).isEqualTo(1L);
    }

    @Test
    void getReturnsChronologicalHistoryWithDefaultAndMaxLimitCapAndNoNPlusOneQueries() throws Exception {
        String matchId = createMatch();
        TestUser fanA = signupFan("Alpha");
        TestUser fanB = signupFan("Beta");

        Instant base = Instant.parse("2026-12-27T00:00:00Z");
        for (int i = 1; i <= 115; i++) {
            TestUser author = (i % 2 == 0) ? fanB : fanA;
            // Deliberately reuse the same timestamp for adjacent pairs to verify id tie-breaking.
            Instant ts = base.plusSeconds(i / 2);
            chatMessageRepository.save(new ChatMessage(matchId, author.id(), author.name(), "msg-" + i, ts));
        }
        chatMessageRepository.flush();

        // Invalid limit -> 400
        mockMvc.perform(get("/api/matches/" + matchId + "/chat").param("limit", "0"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/matches/" + matchId + "/chat").param("limit", "-5"))
                .andExpect(status().isBadRequest());

        // Default limit -> latest 50 in chronological oldest-to-newest order (msg-66..msg-115)
        Statistics stats = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        stats.clear();

        MvcResult defaultResult = mockMvc.perform(get("/api/matches/" + matchId + "/chat"))
                .andExpect(status().isOk())
                .andReturn();

        long stmtCount = stats.getPrepareStatementCount();
        // Expect exactly 2 SQL statements: 1 match existence check + 1 chat_messages page query (no N+1 user lookups).
        assertThat(stmtCount).isLessThanOrEqualTo(2L);

        JsonNode defaultArray = objectMapper.readTree(defaultResult.getResponse().getContentAsString());
        assertThat(defaultArray).hasSize(50);
        assertThat(defaultArray.get(0).get("text").asText()).isEqualTo("msg-66");
        assertThat(defaultArray.get(49).get("text").asText()).isEqualTo("msg-115");
        assertThat(defaultArray.get(49).get("userName").asText()).isEqualTo("Alpha");

        // Cap limit > 100 to 100 (msg-16..msg-115)
        MvcResult cappedResult = mockMvc.perform(get("/api/matches/" + matchId + "/chat").param("limit", "250"))
                .andExpect(status().isOk())
                .andReturn();

        JsonNode cappedArray = objectMapper.readTree(cappedResult.getResponse().getContentAsString());
        assertThat(cappedArray).hasSize(100);
        assertThat(cappedArray.get(0).get("text").asText()).isEqualTo("msg-16");
        assertThat(cappedArray.get(99).get("text").asText()).isEqualTo("msg-115");
    }

    private String createMatch() {
        String matchId = "chat-" + UUID.randomUUID().toString().substring(0, 8);
        matchRepository.saveAndFlush(new Match(
                matchId,
                "India vs Australia Chat Test",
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
        return new TestUser(
                UUID.fromString(root.get("user").get("id").asText()),
                root.get("user").get("name").asText(),
                root.get("token").asText()
        );
    }

    private record TestUser(UUID id, String name, String token) {
    }
}

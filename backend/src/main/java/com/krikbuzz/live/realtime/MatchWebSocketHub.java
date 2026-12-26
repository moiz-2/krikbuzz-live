package com.krikbuzz.live.realtime;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.krikbuzz.live.auth.UserPrincipal;
import com.krikbuzz.live.config.AppProperties;
import com.krikbuzz.live.match.MatchService;
import com.krikbuzz.live.match.dto.BallDto;
import com.krikbuzz.live.match.dto.BallsResponse;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

import java.io.IOException;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

@Component
public class MatchWebSocketHub {

    private static final Logger log = LoggerFactory.getLogger(MatchWebSocketHub.class);
    private static final TextMessage PONG_TEXT_MESSAGE = new TextMessage("{\"type\":\"pong\"}");

    private final MatchService matchService;
    private final ObjectMapper objectMapper;
    private final AppProperties.Realtime realtimeProps;

    private final ConcurrentHashMap<String, Set<MatchSessionState>> sessionsByMatch = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, MatchSessionState> sessionsById = new ConcurrentHashMap<>();

    private final ExecutorService flushExecutor = Executors.newVirtualThreadPerTaskExecutor();
    private final ScheduledExecutorService heartbeatScheduler;

    public MatchWebSocketHub(
            MatchService matchService,
            ObjectMapper objectMapper,
            AppProperties appProperties
    ) {
        this.matchService = matchService;
        this.objectMapper = objectMapper;
        this.realtimeProps = appProperties.effectiveRealtime();

        long intervalMs = this.realtimeProps.effectiveHeartbeatIntervalMs();
        this.heartbeatScheduler = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "krikbuzz-ws-heartbeat");
            thread.setDaemon(true);
            return thread;
        });
        this.heartbeatScheduler.scheduleAtFixedRate(
                this::sendHeartbeats,
                intervalMs,
                intervalMs,
                TimeUnit.MILLISECONDS
        );
    }

    public void onSessionConnected(WebSocketSession rawSession) {
        Object matchAttr = rawSession.getAttributes().get(MatchHandshakeInterceptor.ATTR_MATCH_ID);
        if (!(matchAttr instanceof String matchId) || matchId.isBlank()) {
            closeRawQuietly(rawSession, CloseStatus.POLICY_VIOLATION);
            return;
        }

        Integer since = null;
        Object sinceAttr = rawSession.getAttributes().get(MatchHandshakeInterceptor.ATTR_SINCE);
        if (sinceAttr instanceof Integer s) {
            since = s;
        }

        UserPrincipal principal = null;
        Object principalAttr = rawSession.getAttributes().get(MatchHandshakeInterceptor.ATTR_USER_PRINCIPAL);
        if (principalAttr instanceof UserPrincipal p) {
            principal = p;
        }

        MatchSessionState state = new MatchSessionState(
                rawSession,
                matchId,
                since,
                principal,
                realtimeProps.effectiveSendTimeLimitMs(),
                realtimeProps.effectiveSendBufferSizeBytes(),
                realtimeProps.effectiveMaxReplayBufferSize(),
                flushExecutor,
                failed -> removeAndClose(failed, CloseStatus.SESSION_NOT_RELIABLE)
        );

        // Register BEFORE querying PostgreSQL so live events arriving during replay are buffered.
        sessionsById.put(state.sessionId(), state);
        sessionsByMatch.computeIfAbsent(matchId, ignored -> ConcurrentHashMap.newKeySet()).add(state);

        if (since == null) {
            return;
        }

        try {
            // Matches Phase 2 REST behavior: current cycle when since == 0, across cycles when since > 0.
            BallsResponse response = matchService.getBalls(matchId, since, null);
            List<BallDto> balls = response.balls();
            for (BallDto ball : balls) {
                if (state.isClosed()) {
                    return;
                }
                BallRealtimeMessage payload = BallRealtimeMessage.fromReplayedBall(matchId, ball);
                String json = objectMapper.writeValueAsString(payload);
                RealtimeMessageEnvelope envelope = RealtimeMessageEnvelope.of(
                        matchId,
                        RealtimeEventType.BALL,
                        ball.seq(),
                        json
                );
                if (!state.enqueueReplayBall(envelope)) {
                    return;
                }
            }
            state.finishReplay();
        } catch (Exception ex) {
            log.warn("Replay failed for session {} on match {} since {}: {}",
                    state.sessionId(), matchId, since, ex.getMessage());
            removeAndClose(state, CloseStatus.SERVER_ERROR);
        }
    }

    public void broadcast(RealtimeMessageEnvelope envelope) {
        Set<MatchSessionState> sessions = sessionsByMatch.get(envelope.matchId());
        if (sessions == null || sessions.isEmpty()) {
            return;
        }
        for (MatchSessionState state : sessions) {
            state.enqueueLive(envelope);
        }
    }

    public void handleTextMessage(WebSocketSession rawSession, TextMessage message) {
        MatchSessionState state = sessionsById.get(rawSession.getId());
        if (state == null) {
            return;
        }
        String payload = message.getPayload().trim();
        if (RealtimeEventType.PING.equalsIgnoreCase(payload)) {
            state.recordPong();
            state.enqueueControlMessage(PONG_TEXT_MESSAGE);
            return;
        }
        if (payload.startsWith("{")) {
            try {
                JsonNode node = objectMapper.readTree(payload);
                if (node != null && RealtimeEventType.PING.equals(node.path("type").asText())) {
                    state.recordPong();
                    state.enqueueControlMessage(PONG_TEXT_MESSAGE);
                }
            } catch (Exception ignored) {
                // Ignore unrecognized or malformed client frames in Phase 3.
            }
        }
    }

    public void recordPong(WebSocketSession rawSession) {
        MatchSessionState state = sessionsById.get(rawSession.getId());
        if (state != null) {
            state.recordPong();
        }
    }

    public void removeAndClose(WebSocketSession rawSession, CloseStatus status) {
        MatchSessionState state = sessionsById.get(rawSession.getId());
        if (state != null) {
            removeAndClose(state, status);
        } else {
            closeRawQuietly(rawSession, status);
        }
    }

    public void removeAndClose(MatchSessionState state, CloseStatus status) {
        if (!state.markClosed()) {
            return;
        }
        sessionsById.remove(state.sessionId(), state);
        sessionsByMatch.computeIfPresent(state.matchId(), (id, set) -> {
            set.remove(state);
            return set.isEmpty() ? null : set;
        });
        state.closeQuietly(status);
    }

    public int activeSessionCount() {
        return sessionsById.size();
    }

    public int activeSessionCount(String matchId) {
        Set<MatchSessionState> sessions = sessionsByMatch.get(matchId);
        return sessions == null ? 0 : sessions.size();
    }

    public int trackedMatchCount() {
        return sessionsByMatch.size();
    }

    void sendHeartbeats() {
        long now = System.nanoTime();
        long timeoutNanos = TimeUnit.MILLISECONDS.toNanos(realtimeProps.effectiveHeartbeatTimeoutMs());
        for (MatchSessionState state : sessionsById.values()) {
            if (now - state.lastPongAtNanos() > timeoutNanos) {
                log.debug("Evicting stale session {} for match {} due to missed heartbeat",
                        state.sessionId(), state.matchId());
                removeAndClose(state, CloseStatus.GOING_AWAY);
            } else {
                state.enqueuePing();
            }
        }
    }

    @PreDestroy
    public void shutdown() {
        heartbeatScheduler.shutdownNow();
        for (MatchSessionState state : sessionsById.values()) {
            removeAndClose(state, CloseStatus.GOING_AWAY);
        }
        flushExecutor.shutdownNow();
    }

    private void closeRawQuietly(WebSocketSession rawSession, CloseStatus status) {
        try {
            if (rawSession.isOpen()) {
                rawSession.close(status);
            }
        } catch (IOException | IllegalStateException ignored) {
            // Already closed.
        }
    }
}

package com.krikbuzz.live.realtime;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.krikbuzz.live.auth.JwtService;
import com.krikbuzz.live.auth.Role;
import com.krikbuzz.live.auth.User;
import com.krikbuzz.live.auth.UserPrincipal;
import com.krikbuzz.live.config.AppProperties;
import com.krikbuzz.live.match.MatchRepository;
import com.krikbuzz.live.match.MatchService;
import com.krikbuzz.live.match.dto.BallDto;
import com.krikbuzz.live.match.dto.BallsResponse;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.ServletServerHttpRequest;
import org.springframework.http.server.ServletServerHttpResponse;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.PingMessage;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketExtension;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.WebSocketMessage;
import org.springframework.web.socket.WebSocketSession;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.security.Principal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MatchWebSocketHubTest {

    private final ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();
    private MatchWebSocketHub hub;

    @AfterEach
    void tearDown() {
        if (hub != null) {
            hub.shutdown();
        }
    }

    @Test
    void replayBuffersDeduplicatesAndOrdersOverlappingLiveBallsWithoutGaps() throws Exception {
        MatchService matchService = mock(MatchService.class);
        CountDownLatch dbQueryStarted = new CountDownLatch(1);
        CountDownLatch releaseDbQuery = new CountDownLatch(1);

        when(matchService.getBalls("demo", 5, null)).thenAnswer(invocation -> {
            dbQueryStarted.countDown();
            assertThat(releaseDbQuery.await(5, TimeUnit.SECONDS)).isTrue();
            return new BallsResponse(List.of(ballDto("demo", 6, 1), ballDto("demo", 7, 1)));
        });

        hub = new MatchWebSocketHub(matchService, objectMapper, props(25_000, 65_000, 2_000, 512 * 1024, 64));

        FakeWebSocketSession session = new FakeWebSocketSession("s-replay");
        session.attributes.put(MatchHandshakeInterceptor.ATTR_MATCH_ID, "demo");
        session.attributes.put(MatchHandshakeInterceptor.ATTR_SINCE, 5);

        try (ExecutorService exec = Executors.newSingleThreadExecutor()) {
            Future<?> connectFuture = exec.submit(() -> hub.onSessionConnected(session));

            assertThat(dbQueryStarted.await(5, TimeUnit.SECONDS)).isTrue();
            // Session must already be registered before DB query returns.
            assertThat(hub.activeSessionCount("demo")).isEqualTo(1);

            // Inject overlapping live events: duplicate seq=7, out-of-order seq=9 then seq=8, plus seq=10.
            hub.broadcast(ballEnvelope("demo", 7));
            hub.broadcast(ballEnvelope("demo", 9));
            hub.broadcast(ballEnvelope("demo", 8));
            hub.broadcast(ballEnvelope("demo", 10));

            releaseDbQuery.countDown();
            connectFuture.get(5, TimeUnit.SECONDS);
        }

        // Subsequent live ball + duplicate of seq=9.
        hub.broadcast(ballEnvelope("demo", 9));
        hub.broadcast(ballEnvelope("demo", 11));

        awaitSentCount(session, 6);
        assertThat(extractSeqs(session.sentMessages)).containsExactly(6, 7, 8, 9, 10, 11);
        verify(matchService).getBalls("demo", 5, null);
    }

    @Test
    void broadcastReusesPreSerializedTextMessageAcrossSessions() throws Exception {
        MatchService matchService = mock(MatchService.class);
        hub = new MatchWebSocketHub(matchService, objectMapper, props(25_000, 65_000, 2_000, 512 * 1024, 64));

        FakeWebSocketSession s1 = liveSession("s1", "demo");
        FakeWebSocketSession s2 = liveSession("s2", "demo");
        hub.onSessionConnected(s1);
        hub.onSessionConnected(s2);

        RealtimeMessageEnvelope envelope = ballEnvelope("demo", 1);
        hub.broadcast(envelope);

        awaitSentCount(s1, 1);
        awaitSentCount(s2, 1);
        assertThat(s1.sentMessages.getFirst()).isSameAs(envelope.textMessage());
        assertThat(s2.sentMessages.getFirst()).isSameAs(envelope.textMessage());
    }

    @Test
    void teardownRemovesEmptyMatchEntryOnDisconnectAndSendFailure() throws Exception {
        MatchService matchService = mock(MatchService.class);
        hub = new MatchWebSocketHub(matchService, objectMapper, props(25_000, 65_000, 2_000, 512 * 1024, 64));

        FakeWebSocketSession s1 = liveSession("s1", "m1");
        FakeWebSocketSession failing = liveSession("s2", "m2");
        failing.throwOnSend = true;

        hub.onSessionConnected(s1);
        hub.onSessionConnected(failing);
        assertThat(hub.activeSessionCount()).isEqualTo(2);
        assertThat(hub.trackedMatchCount()).isEqualTo(2);

        hub.removeAndClose(s1, CloseStatus.NORMAL);
        assertThat(hub.activeSessionCount("m1")).isZero();
        assertThat(hub.trackedMatchCount()).isEqualTo(1);

        hub.broadcast(ballEnvelope("m2", 1));
        awaitCondition(() -> hub.activeSessionCount() == 0);
        assertThat(hub.trackedMatchCount()).isZero();
        assertThat(failing.open.get()).isFalse();
    }

    @Test
    void replayBufferOverflowClosesStalledSessionCleanly() throws Exception {
        MatchService matchService = mock(MatchService.class);
        CountDownLatch dbQueryStarted = new CountDownLatch(1);
        CountDownLatch releaseDbQuery = new CountDownLatch(1);

        when(matchService.getBalls("demo", 0, null)).thenAnswer(invocation -> {
            dbQueryStarted.countDown();
            assertThat(releaseDbQuery.await(5, TimeUnit.SECONDS)).isTrue();
            return new BallsResponse(List.of());
        });

        hub = new MatchWebSocketHub(matchService, objectMapper, props(25_000, 65_000, 2_000, 512 * 1024, 3));
        FakeWebSocketSession session = liveSession("s-overflow", "demo");
        session.attributes.put(MatchHandshakeInterceptor.ATTR_SINCE, 0);

        try (ExecutorService exec = Executors.newSingleThreadExecutor()) {
            Future<?> connectFuture = exec.submit(() -> hub.onSessionConnected(session));
            assertThat(dbQueryStarted.await(5, TimeUnit.SECONDS)).isTrue();

            for (int seq = 1; seq <= 4; seq++) {
                hub.broadcast(ballEnvelope("demo", seq));
            }

            assertThat(hub.activeSessionCount("demo")).isZero();
            assertThat(hub.trackedMatchCount()).isZero();
            assertThat(session.open.get()).isFalse();

            releaseDbQuery.countDown();
            connectFuture.get(5, TimeUnit.SECONDS);
        }
    }

    @Test
    void appPingReceivesPongAndHeartbeatEvictsStaleSessions() throws Exception {
        MatchService matchService = mock(MatchService.class);
        hub = new MatchWebSocketHub(matchService, objectMapper, props(60_000, 50, 2_000, 512 * 1024, 64));

        FakeWebSocketSession active = liveSession("s-active", "demo");
        hub.onSessionConnected(active);

        hub.handleTextMessage(active, new TextMessage("{\"type\":\"ping\"}"));
        awaitSentCount(active, 1);
        assertThat(((TextMessage) active.sentMessages.getFirst()).getPayload()).isEqualTo("{\"type\":\"pong\"}");

        hub.sendHeartbeats();
        awaitSentCount(active, 2);
        assertThat(active.sentMessages.get(1)).isInstanceOf(PingMessage.class);

        Thread.sleep(80);
        hub.sendHeartbeats();
        assertThat(hub.activeSessionCount()).isZero();
        assertThat(hub.trackedMatchCount()).isZero();
        assertThat(active.open.get()).isFalse();
    }

    @Test
    void handshakeInterceptorValidatesParamsAndParsesOptionalJwt() {
        MatchRepository matchRepository = mock(MatchRepository.class);
        when(matchRepository.existsById("demo")).thenReturn(true);
        when(matchRepository.existsById("missing")).thenReturn(false);

        AppProperties props = props(25_000, 65_000, 2_000, 512 * 1024, 64);
        JwtService jwtService = new JwtService(props);
        MatchHandshakeInterceptor interceptor = new MatchHandshakeInterceptor(matchRepository, jwtService, objectMapper);
        WebSocketHandler handler = mock(WebSocketHandler.class);

        assertHandshakeStatus(interceptor, handler, "/ws", HttpStatus.BAD_REQUEST, new HashMap<>());
        assertHandshakeStatus(interceptor, handler, "/ws?matchId=   ", HttpStatus.BAD_REQUEST, new HashMap<>());
        assertHandshakeStatus(interceptor, handler, "/ws?matchId=%20%20", HttpStatus.BAD_REQUEST, new HashMap<>());
        assertHandshakeStatus(interceptor, handler, "/ws?matchId=%ZZ", HttpStatus.BAD_REQUEST, new HashMap<>());
        assertHandshakeStatus(interceptor, handler, "/ws?matchId=missing", HttpStatus.NOT_FOUND, new HashMap<>());
        assertHandshakeStatus(interceptor, handler, "/ws?matchId=demo&since=-1", HttpStatus.BAD_REQUEST, new HashMap<>());
        assertHandshakeStatus(interceptor, handler, "/ws?matchId=demo&since=abc", HttpStatus.BAD_REQUEST, new HashMap<>());
        assertHandshakeStatus(interceptor, handler, "/ws?matchId=demo&since=", HttpStatus.BAD_REQUEST, new HashMap<>());

        // Invalid JWT falls back to unauthenticated spectator.
        Map<String, Object> badJwtAttrs = new HashMap<>();
        MockHttpServletRequest badJwtReq = new MockHttpServletRequest("GET", "/ws");
        badJwtReq.setQueryString("matchId=demo&since=2&token=not.a.jwt");
        MockHttpServletResponse badJwtRes = new MockHttpServletResponse();
        assertThat(interceptor.beforeHandshake(
                new ServletServerHttpRequest(badJwtReq),
                new ServletServerHttpResponse(badJwtRes),
                handler,
                badJwtAttrs
        )).isTrue();
        assertThat(badJwtAttrs.get(MatchHandshakeInterceptor.ATTR_MATCH_ID)).isEqualTo("demo");
        assertThat(badJwtAttrs.get(MatchHandshakeInterceptor.ATTR_SINCE)).isEqualTo(2);
        assertThat(badJwtAttrs.get(MatchHandshakeInterceptor.ATTR_USER_PRINCIPAL)).isNull();

        // Valid Authorization Bearer JWT attaches UserPrincipal.
        User user = new User(UUID.randomUUID(), "fan@example.com", "hash", "Fan User", Role.FAN, Instant.now());
        String token = jwtService.generateToken(user);
        Map<String, Object> headerJwtAttrs = new HashMap<>();
        MockHttpServletRequest headerReq = new MockHttpServletRequest("GET", "/ws");
        headerReq.setQueryString("matchId=demo");
        headerReq.addHeader(HttpHeaders.AUTHORIZATION, "Bearer " + token);
        MockHttpServletResponse headerRes = new MockHttpServletResponse();
        assertThat(interceptor.beforeHandshake(
                new ServletServerHttpRequest(headerReq),
                new ServletServerHttpResponse(headerRes),
                handler,
                headerJwtAttrs
        )).isTrue();
        assertThat(headerJwtAttrs.get(MatchHandshakeInterceptor.ATTR_USER_PRINCIPAL))
                .isInstanceOf(UserPrincipal.class)
                .extracting(p -> ((UserPrincipal) p).email())
                .isEqualTo("fan@example.com");

        // Valid ?token= JWT also attaches UserPrincipal.
        Map<String, Object> queryJwtAttrs = new HashMap<>();
        MockHttpServletRequest queryReq = new MockHttpServletRequest("GET", "/ws");
        queryReq.setQueryString("matchId=demo&token=" + token);
        MockHttpServletResponse queryRes = new MockHttpServletResponse();
        assertThat(interceptor.beforeHandshake(
                new ServletServerHttpRequest(queryReq),
                new ServletServerHttpResponse(queryRes),
                handler,
                queryJwtAttrs
        )).isTrue();
        assertThat(queryJwtAttrs.get(MatchHandshakeInterceptor.ATTR_USER_PRINCIPAL)).isNotNull();

        // Optional sanity check: UserPrincipal matches expected user.
        UserPrincipal parsed = (UserPrincipal) queryJwtAttrs.get(MatchHandshakeInterceptor.ATTR_USER_PRINCIPAL);
        assertThat(parsed.id()).isEqualTo(user.getId());
        assertThat(ReflectionTestUtils.getField(user, "role")).isEqualTo(Role.FAN);
    }

    private void assertHandshakeStatus(
            MatchHandshakeInterceptor interceptor,
            WebSocketHandler handler,
            String uri,
            HttpStatus expected,
            Map<String, Object> attrs
    ) {
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/ws");
        int qIndex = uri.indexOf('?');
        if (qIndex >= 0) {
            req.setQueryString(uri.substring(qIndex + 1));
        }
        MockHttpServletResponse res = new MockHttpServletResponse();
        boolean allowed = interceptor.beforeHandshake(
                new ServletServerHttpRequest(req),
                new ServletServerHttpResponse(res),
                handler,
                attrs
        );
        assertThat(allowed).isFalse();
        assertThat(res.getStatus()).isEqualTo(expected.value());
    }

    private FakeWebSocketSession liveSession(String id, String matchId) {
        FakeWebSocketSession session = new FakeWebSocketSession(id);
        session.attributes.put(MatchHandshakeInterceptor.ATTR_MATCH_ID, matchId);
        return session;
    }

    private RealtimeMessageEnvelope ballEnvelope(String matchId, int seq) throws Exception {
        BallRealtimeMessage msg = BallRealtimeMessage.fromReplayedBall(matchId, ballDto(matchId, seq, 1));
        return RealtimeMessageEnvelope.of(matchId, RealtimeEventType.BALL, seq, objectMapper.writeValueAsString(msg));
    }

    private BallDto ballDto(String matchId, int seq, int cycle) {
        return new BallDto(
                (long) seq,
                matchId,
                seq,
                cycle,
                1,
                (seq - 1) / 6,
                ((seq - 1) % 6) + 1,
                "Kohli",
                "Starc",
                1,
                0,
                null,
                1,
                true,
                false,
                null,
                null,
                Instant.now()
        );
    }

    private List<Integer> extractSeqs(List<WebSocketMessage<?>> messages) throws Exception {
        List<Integer> seqs = new ArrayList<>();
        for (WebSocketMessage<?> message : messages) {
            if (message instanceof TextMessage textMessage) {
                JsonNode node = objectMapper.readTree(textMessage.getPayload());
                seqs.add(node.get("seq").asInt());
            }
        }
        return seqs;
    }

    private void awaitSentCount(FakeWebSocketSession session, int expected) throws InterruptedException {
        awaitCondition(() -> session.sentMessages.size() >= expected);
        assertThat(session.sentMessages).hasSize(expected);
    }

    private void awaitCondition(Check check) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (System.nanoTime() < deadline) {
            if (check.evaluate()) {
                return;
            }
            Thread.sleep(5);
        }
    }

    private AppProperties props(
            long heartbeatIntervalMs,
            long heartbeatTimeoutMs,
            int sendTimeLimitMs,
            int sendBufferSizeBytes,
            int maxReplayBufferSize
    ) {
        return new AppProperties(
                new AppProperties.Ai(true, ""),
                new AppProperties.Jwt("unit-test-jwt-secret-key-at-least-32-bytes!", 3_600_000L),
                new AppProperties.Admin("admin@krikbuzz.local", "pass", "Admin"),
                new AppProperties.Simulator(false, 3_000L, 5),
                new AppProperties.Realtime(
                        false,
                        heartbeatIntervalMs,
                        heartbeatTimeoutMs,
                        sendTimeLimitMs,
                        sendBufferSizeBytes,
                        maxReplayBufferSize
                ),
                null
        );
    }

    @FunctionalInterface
    interface Check {
        boolean evaluate();
    }

    static class FakeWebSocketSession implements WebSocketSession {
        private final String id;
        final Map<String, Object> attributes = new HashMap<>();
        final List<WebSocketMessage<?>> sentMessages = new CopyOnWriteArrayList<>();
        final AtomicBoolean open = new AtomicBoolean(true);
        volatile boolean throwOnSend = false;
        volatile CloseStatus closeStatus;

        FakeWebSocketSession(String id) {
            this.id = id;
        }

        @Override
        public String getId() {
            return id;
        }

        @Override
        public URI getUri() {
            return URI.create("ws://localhost/ws");
        }

        @Override
        public HttpHeaders getHandshakeHeaders() {
            return new HttpHeaders();
        }

        @Override
        public Map<String, Object> getAttributes() {
            return attributes;
        }

        @Override
        public Principal getPrincipal() {
            return null;
        }

        @Override
        public InetSocketAddress getLocalAddress() {
            return null;
        }

        @Override
        public InetSocketAddress getRemoteAddress() {
            return null;
        }

        @Override
        public String getAcceptedProtocol() {
            return null;
        }

        @Override
        public void setTextMessageSizeLimit(int messageSizeLimit) {
        }

        @Override
        public int getTextMessageSizeLimit() {
            return 64 * 1024;
        }

        @Override
        public void setBinaryMessageSizeLimit(int messageSizeLimit) {
        }

        @Override
        public int getBinaryMessageSizeLimit() {
            return 64 * 1024;
        }

        @Override
        public List<WebSocketExtension> getExtensions() {
            return Collections.emptyList();
        }

        @Override
        public void sendMessage(WebSocketMessage<?> message) throws IOException {
            if (throwOnSend) {
                throw new IOException("Simulated send failure");
            }
            sentMessages.add(message);
        }

        @Override
        public boolean isOpen() {
            return open.get();
        }

        @Override
        public void close() {
            close(CloseStatus.NORMAL);
        }

        @Override
        public void close(CloseStatus status) {
            this.closeStatus = status;
            this.open.set(false);
        }
    }
}

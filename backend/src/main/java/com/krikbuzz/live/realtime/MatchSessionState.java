package com.krikbuzz.live.realtime;

import com.krikbuzz.live.auth.UserPrincipal;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.PingMessage;
import org.springframework.web.socket.WebSocketMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.Consumer;

public final class MatchSessionState {

    private static final Logger log = LoggerFactory.getLogger(MatchSessionState.class);

    private final String sessionId;
    private final String matchId;
    private final Integer since;
    private final UserPrincipal principal;
    private final ConcurrentWebSocketSessionDecorator session;
    private final int maxReplayBufferSize;
    private final ExecutorService flushExecutor;
    private final Consumer<MatchSessionState> onFailure;

    private final Object lock = new Object();
    private final List<RealtimeMessageEnvelope> liveBuffer = new ArrayList<>();
    private final Deque<WebSocketMessage<?>> outboundQueue = new ArrayDeque<>();

    private boolean replaying;
    private boolean closed;
    private boolean flushScheduled;
    private boolean pingPending;
    private int lastSentSeq;
    private volatile long lastPongAtNanos;

    public MatchSessionState(
            WebSocketSession rawSession,
            String matchId,
            Integer since,
            UserPrincipal principal,
            int sendTimeLimitMs,
            int sendBufferSizeBytes,
            int maxReplayBufferSize,
            ExecutorService flushExecutor,
            Consumer<MatchSessionState> onFailure
    ) {
        this.sessionId = rawSession.getId();
        this.matchId = matchId;
        this.since = since;
        this.principal = principal;
        this.session = new ConcurrentWebSocketSessionDecorator(rawSession, sendTimeLimitMs, sendBufferSizeBytes);
        this.maxReplayBufferSize = maxReplayBufferSize;
        this.flushExecutor = flushExecutor;
        this.onFailure = onFailure;
        this.replaying = since != null;
        this.lastSentSeq = since != null ? since : -1;
        this.lastPongAtNanos = System.nanoTime();
    }

    public String sessionId() {
        return sessionId;
    }

    public String matchId() {
        return matchId;
    }

    public Integer since() {
        return since;
    }

    public UserPrincipal principal() {
        return principal;
    }

    public long lastPongAtNanos() {
        return lastPongAtNanos;
    }

    public void recordPong() {
        this.lastPongAtNanos = System.nanoTime();
    }

    public boolean isClosed() {
        synchronized (lock) {
            return closed;
        }
    }

    public boolean isReplaying() {
        synchronized (lock) {
            return replaying;
        }
    }

    public int lastSentSeq() {
        synchronized (lock) {
            return lastSentSeq;
        }
    }

    public void enqueueLive(RealtimeMessageEnvelope envelope) {
        boolean shouldSchedule = false;
        boolean overflowed = false;
        synchronized (lock) {
            if (closed) {
                return;
            }
            if (replaying) {
                if (liveBuffer.size() >= maxReplayBufferSize) {
                    overflowed = true;
                } else {
                    liveBuffer.add(envelope);
                }
            } else {
                if (envelope.seq() != null && envelope.seq() <= lastSentSeq) {
                    return;
                }
                if (envelope.seq() != null) {
                    lastSentSeq = envelope.seq();
                }
                if (outboundQueue.size() >= maxReplayBufferSize) {
                    overflowed = true;
                } else {
                    outboundQueue.addLast(envelope.textMessage());
                    shouldSchedule = scheduleFlushLocked();
                }
            }
        }
        if (overflowed) {
            log.warn("Closing session {} for match {} due to live buffer overflow", sessionId, matchId);
            onFailure.accept(this);
            return;
        }
        if (shouldSchedule) {
            submitFlush();
        }
    }

    public boolean enqueueReplayBall(RealtimeMessageEnvelope envelope) {
        boolean shouldSchedule = false;
        boolean overflowed = false;
        synchronized (lock) {
            if (closed) {
                return false;
            }
            if (envelope.seq() != null && envelope.seq() <= lastSentSeq) {
                return true;
            }
            if (envelope.seq() != null) {
                lastSentSeq = envelope.seq();
            }
            if (outboundQueue.size() >= maxReplayBufferSize) {
                overflowed = true;
            } else {
                outboundQueue.addLast(envelope.textMessage());
                shouldSchedule = scheduleFlushLocked();
            }
        }
        if (overflowed) {
            log.warn("Closing session {} for match {} due to replay queue overflow", sessionId, matchId);
            onFailure.accept(this);
            return false;
        }
        if (shouldSchedule) {
            submitFlush();
        }
        return true;
    }

    public void finishReplay() {
        boolean shouldSchedule = false;
        boolean overflowed = false;
        synchronized (lock) {
            if (closed) {
                liveBuffer.clear();
                return;
            }
            List<RealtimeMessageEnvelope> buffered = new ArrayList<>(liveBuffer);
            liveBuffer.clear();

            List<RealtimeMessageEnvelope> ballEvents = new ArrayList<>();
            List<RealtimeMessageEnvelope> otherEvents = new ArrayList<>();
            for (RealtimeMessageEnvelope event : buffered) {
                if (event.seq() != null) {
                    ballEvents.add(event);
                } else {
                    otherEvents.add(event);
                }
            }
            // Protect against rare out-of-order afterCommit() Redis publishes during the replay window.
            ballEvents.sort(Comparator.comparingInt(RealtimeMessageEnvelope::seq));

            for (RealtimeMessageEnvelope event : ballEvents) {
                if (event.seq() <= lastSentSeq) {
                    continue;
                }
                lastSentSeq = event.seq();
                if (outboundQueue.size() >= maxReplayBufferSize) {
                    overflowed = true;
                    break;
                }
                outboundQueue.addLast(event.textMessage());
            }
            if (!overflowed) {
                for (RealtimeMessageEnvelope event : otherEvents) {
                    if (outboundQueue.size() >= maxReplayBufferSize) {
                        overflowed = true;
                        break;
                    }
                    outboundQueue.addLast(event.textMessage());
                }
            }
            replaying = false;
            if (!overflowed) {
                shouldSchedule = scheduleFlushLocked();
            }
        }
        if (overflowed) {
            log.warn("Closing session {} for match {} due to replay drain overflow", sessionId, matchId);
            onFailure.accept(this);
            return;
        }
        if (shouldSchedule) {
            submitFlush();
        }
    }

    public void enqueuePing() {
        boolean shouldSchedule = false;
        synchronized (lock) {
            if (closed || pingPending || outboundQueue.size() >= maxReplayBufferSize) {
                return;
            }
            pingPending = true;
            outboundQueue.addLast(new PingMessage());
            shouldSchedule = scheduleFlushLocked();
        }
        if (shouldSchedule) {
            submitFlush();
        }
    }

    public void enqueueControlMessage(WebSocketMessage<?> message) {
        boolean shouldSchedule = false;
        synchronized (lock) {
            if (closed || outboundQueue.size() >= maxReplayBufferSize) {
                return;
            }
            outboundQueue.addLast(message);
            shouldSchedule = scheduleFlushLocked();
        }
        if (shouldSchedule) {
            submitFlush();
        }
    }

    public boolean markClosed() {
        synchronized (lock) {
            if (closed) {
                return false;
            }
            closed = true;
            replaying = false;
            pingPending = false;
            liveBuffer.clear();
            outboundQueue.clear();
            return true;
        }
    }

    public void closeQuietly(CloseStatus status) {
        try {
            if (session.isOpen()) {
                session.close(status);
            }
        } catch (IOException | IllegalStateException ex) {
            log.debug("Ignoring error while closing session {}: {}", sessionId, ex.getMessage());
        }
    }

    private boolean scheduleFlushLocked() {
        if (flushScheduled || closed || outboundQueue.isEmpty()) {
            return false;
        }
        flushScheduled = true;
        return true;
    }

    private void submitFlush() {
        try {
            flushExecutor.execute(this::flushLoop);
        } catch (RejectedExecutionException ex) {
            onFailure.accept(this);
        }
    }

    private void flushLoop() {
        while (true) {
            WebSocketMessage<?> next;
            synchronized (lock) {
                if (closed || outboundQueue.isEmpty()) {
                    flushScheduled = false;
                    return;
                }
                next = outboundQueue.pollFirst();
                if (next instanceof PingMessage) {
                    pingPending = false;
                }
            }
            try {
                if (!session.isOpen()) {
                    onFailure.accept(this);
                    return;
                }
                session.sendMessage(next);
            } catch (Exception ex) {
                log.debug("Send failed on session {} for match {}: {}", sessionId, matchId, ex.getMessage());
                onFailure.accept(this);
                return;
            }
        }
    }
}

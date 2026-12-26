package com.krikbuzz.live.realtime;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.krikbuzz.live.match.dto.BallSavedEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "app.realtime.redis-enabled", havingValue = "true", matchIfMissing = true)
public class MatchEventBridge {

    private static final Logger log = LoggerFactory.getLogger(MatchEventBridge.class);

    private final MatchRedisPublisher redisPublisher;
    private final ObjectMapper objectMapper;

    public MatchEventBridge(MatchRedisPublisher redisPublisher, ObjectMapper objectMapper) {
        this.redisPublisher = redisPublisher;
        this.objectMapper = objectMapper;
    }

    // MatchService emits BallSavedEvent inside TransactionSynchronization.afterCommit(),
    // so @EventListener (not @TransactionalEventListener) is required here.
    @EventListener
    public void onBallSaved(BallSavedEvent event) {
        publishEvent(event.matchId(), BallRealtimeMessage.fromLiveEvent(event));
    }

    // Reusable single-serialization entry point for future chat/leaderboard/commentary/innings events.
    public void publishEvent(String matchId, Object payload) {
        try {
            String json = objectMapper.writeValueAsString(payload);
            redisPublisher.publish(matchId, json);
        } catch (Exception ex) {
            log.error("Failed to publish realtime event to Redis for match {}", matchId, ex);
        }
    }
}

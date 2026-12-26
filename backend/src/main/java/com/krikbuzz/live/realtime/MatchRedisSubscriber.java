package com.krikbuzz.live.realtime;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.connection.Message;
import org.springframework.data.redis.connection.MessageListener;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;

@Component
@ConditionalOnProperty(name = "app.realtime.redis-enabled", havingValue = "true", matchIfMissing = true)
public class MatchRedisSubscriber implements MessageListener {

    private static final Logger log = LoggerFactory.getLogger(MatchRedisSubscriber.class);

    private final MatchWebSocketHub hub;
    private final ObjectMapper objectMapper;

    public MatchRedisSubscriber(MatchWebSocketHub hub, ObjectMapper objectMapper) {
        this.hub = hub;
        this.objectMapper = objectMapper;
    }

    @Override
    public void onMessage(Message message, byte[] pattern) {
        try {
            String channel = new String(message.getChannel(), StandardCharsets.UTF_8);
            if (!channel.startsWith(MatchRedisPublisher.CHANNEL_PREFIX)) {
                return;
            }
            String matchId = channel.substring(MatchRedisPublisher.CHANNEL_PREFIX.length());
            if (matchId.isBlank()) {
                return;
            }

            // Keep the original pre-serialized JSON string untouched across all fanned-out sessions.
            String payloadJson = new String(message.getBody(), StandardCharsets.UTF_8);
            JsonNode root = objectMapper.readTree(payloadJson);
            String type = root != null ? root.path("type").asText("") : "";
            Integer seq = null;
            if (RealtimeEventType.BALL.equals(type)
                    && root != null
                    && root.hasNonNull("seq")
                    && root.get("seq").canConvertToInt()) {
                seq = root.get("seq").intValue();
            }

            RealtimeMessageEnvelope envelope = RealtimeMessageEnvelope.of(matchId, type, seq, payloadJson);
            hub.broadcast(envelope);
        } catch (Exception ex) {
            log.warn("Failed to process Redis Pub/Sub message: {}", ex.getMessage());
        }
    }
}

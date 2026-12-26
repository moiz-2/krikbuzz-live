package com.krikbuzz.live.realtime;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "app.realtime.redis-enabled", havingValue = "true", matchIfMissing = true)
public class MatchRedisPublisher {

    public static final String CHANNEL_PREFIX = "krikbuzz:match:";
    public static final String CHANNEL_PATTERN = CHANNEL_PREFIX + "*";

    private final StringRedisTemplate stringRedisTemplate;

    public MatchRedisPublisher(StringRedisTemplate stringRedisTemplate) {
        this.stringRedisTemplate = stringRedisTemplate;
    }

    public static String channelFor(String matchId) {
        return CHANNEL_PREFIX + matchId;
    }

    public void publish(String matchId, String serializedJson) {
        stringRedisTemplate.convertAndSend(channelFor(matchId), serializedJson);
    }
}

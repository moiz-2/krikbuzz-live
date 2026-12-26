package com.krikbuzz.live.chat;

import com.krikbuzz.live.config.AppProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.UUID;

@Component
public class ChatRateLimiter {

    public static final String KEY_PREFIX = "krikbuzz:chat:rl:";

    private static final Logger log = LoggerFactory.getLogger(ChatRateLimiter.class);

    // Atomic sliding-window log executed using Redis server time to avoid JVM clock skew.
    // Rejected requests are not added to the sorted set so blocked bursts do not extend the lockout.
    private static final String SLIDING_WINDOW_LUA = """
            local key = KEYS[1]
            local maxMessages = tonumber(ARGV[1])
            local windowMs = tonumber(ARGV[2])
            local memberSuffix = ARGV[3]

            local timeResult = redis.call('TIME')
            local nowMs = (tonumber(timeResult[1]) * 1000) + math.floor(tonumber(timeResult[2]) / 1000)
            local windowStart = nowMs - windowMs

            redis.call('ZREMRANGEBYSCORE', key, '-inf', windowStart)
            local currentCount = redis.call('ZCARD', key)

            if currentCount >= maxMessages then
                local oldest = redis.call('ZRANGE', key, 0, 0, 'WITHSCORES')
                local retryAfterMs = windowMs
                if oldest and #oldest >= 2 then
                    retryAfterMs = math.ceil(tonumber(oldest[2]) + windowMs - nowMs)
                    if retryAfterMs < 1 then
                        retryAfterMs = 1
                    end
                end
                return {0, retryAfterMs}
            end

            local member = tostring(nowMs) .. ':' .. memberSuffix
            redis.call('ZADD', key, nowMs, member)
            redis.call('PEXPIRE', key, windowMs)
            return {1, 0}
            """;

    private static final DefaultRedisScript<List> SLIDING_WINDOW_SCRIPT = buildScript();

    private final StringRedisTemplate stringRedisTemplate;
    private final int maxMessages;
    private final long windowMs;

    public ChatRateLimiter(StringRedisTemplate stringRedisTemplate, AppProperties appProperties) {
        this.stringRedisTemplate = stringRedisTemplate;
        AppProperties.Chat chat = appProperties.effectiveChat();
        this.maxMessages = chat.effectiveRateLimitMaxMessages();
        this.windowMs = chat.effectiveRateLimitWindowMs();
    }

    public void checkAndConsume(UUID userId) {
        String key = KEY_PREFIX + userId;
        List<?> result;
        try {
            result = stringRedisTemplate.execute(
                    SLIDING_WINDOW_SCRIPT,
                    List.of(key),
                    Integer.toString(maxMessages),
                    Long.toString(windowMs),
                    UUID.randomUUID().toString()
            );
        } catch (RuntimeException ex) {
            // Fail open so a Redis outage does not block fan chat entirely.
            log.warn("Chat rate limiter unavailable for user {} (failing open): {}", userId, ex.getMessage());
            return;
        }

        if (result == null || result.size() < 2) {
            log.warn("Chat rate limiter returned unexpected result for user {} (failing open)", userId);
            return;
        }

        long allowed = toLong(result.get(0), 1L);
        if (allowed == 0L) {
            long retryAfterMs = toLong(result.get(1), windowMs);
            throw new ChatRateLimitException(computeRetryAfterSeconds(retryAfterMs));
        }
    }

    public static long computeRetryAfterSeconds(long retryAfterMs) {
        if (retryAfterMs <= 0L) {
            return 1L;
        }
        return Math.max(1L, (retryAfterMs + 999L) / 1000L);
    }

    private static long toLong(Object value, long fallback) {
        if (value instanceof Number number) {
            return number.longValue();
        }
        if (value instanceof String str) {
            try {
                return Long.parseLong(str);
            } catch (NumberFormatException ignored) {
                return fallback;
            }
        }
        return fallback;
    }

    private static DefaultRedisScript<List> buildScript() {
        DefaultRedisScript<List> script = new DefaultRedisScript<>();
        script.setScriptText(SLIDING_WINDOW_LUA);
        script.setResultType(List.class);
        return script;
    }
}

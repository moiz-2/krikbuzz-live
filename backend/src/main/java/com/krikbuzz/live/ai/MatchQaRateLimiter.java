package com.krikbuzz.live.ai;

import com.krikbuzz.live.config.AppProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import com.krikbuzz.live.common.ApiException;

import java.util.List;
import java.util.UUID;

@Component
public class MatchQaRateLimiter {

    public static final String KEY_PREFIX = "krikbuzz:qa:rl:";

    private static final Logger log = LoggerFactory.getLogger(MatchQaRateLimiter.class);

    private static final String SLIDING_WINDOW_LUA = """
            local key = KEYS[1]
            local maxRequests = tonumber(ARGV[1])
            local windowMs = tonumber(ARGV[2])
            local memberSuffix = ARGV[3]

            local timeResult = redis.call('TIME')
            local nowMs = (tonumber(timeResult[1]) * 1000) + math.floor(tonumber(timeResult[2]) / 1000)
            local windowStart = nowMs - windowMs

            redis.call('ZREMRANGEBYSCORE', key, '-inf', windowStart)
            local currentCount = redis.call('ZCARD', key)

            if currentCount >= maxRequests then
                return 0
            end

            local member = tostring(nowMs) .. ':' .. memberSuffix
            redis.call('ZADD', key, nowMs, member)
            redis.call('PEXPIRE', key, windowMs)
            return 1
            """;

    private static final DefaultRedisScript<Long> SLIDING_WINDOW_SCRIPT = buildScript();

    private final StringRedisTemplate stringRedisTemplate;
    private final int maxRequests;
    private final long windowMs;

    public MatchQaRateLimiter(StringRedisTemplate stringRedisTemplate, AppProperties appProperties) {
        this.stringRedisTemplate = stringRedisTemplate;
        AppProperties.Ai ai = appProperties.effectiveAi();
        this.maxRequests = ai.effectiveQaRateLimitMaxRequests();
        this.windowMs = ai.effectiveQaRateLimitWindowMs();
    }

    public boolean isEnabled() {
        return maxRequests > 0;
    }

    public void checkAndConsume(UUID userId) {
        if (!isEnabled()) {
            return;
        }
        String key = KEY_PREFIX + userId;
        Long allowed;
        try {
            allowed = stringRedisTemplate.execute(
                    SLIDING_WINDOW_SCRIPT,
                    List.of(key),
                    Integer.toString(maxRequests),
                    Long.toString(windowMs),
                    UUID.randomUUID().toString()
            );
        } catch (RuntimeException ex) {
            log.warn("Match Q&A rate limiter unavailable for user {} (failing open): {}", userId, ex.getMessage());
            return;
        }
        if (allowed != null && allowed == 0L) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "Match Q&A rate limit exceeded");
        }
    }

    private static DefaultRedisScript<Long> buildScript() {
        DefaultRedisScript<Long> script = new DefaultRedisScript<>();
        script.setScriptText(SLIDING_WINDOW_LUA);
        script.setResultType(Long.class);
        return script;
    }
}

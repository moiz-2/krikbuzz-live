package com.krikbuzz.live.chat;

import com.krikbuzz.live.config.AppProperties;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ChatRateLimiterTest {

    @Test
    void failsOpenWhenRedisIsUnavailable() {
        StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
        when(redisTemplate.execute(any(RedisScript.class), anyList(), any(), any(), any()))
                .thenThrow(new RedisConnectionFailureException("Connection refused"));

        ChatRateLimiter limiter = new ChatRateLimiter(redisTemplate, testProperties());
        assertThatCode(() -> limiter.checkAndConsume(UUID.randomUUID()))
                .doesNotThrowAnyException();
    }

    @Test
    void throwsChatRateLimitExceptionWithRetryAfterAtLeastOneSecond() {
        StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
        when(redisTemplate.execute(any(RedisScript.class), anyList(), any(), any(), any()))
                .thenReturn(List.of(0L, 1_250L));

        ChatRateLimiter limiter = new ChatRateLimiter(redisTemplate, testProperties());
        assertThatThrownBy(() -> limiter.checkAndConsume(UUID.randomUUID()))
                .isInstanceOf(ChatRateLimitException.class)
                .hasMessage("Rate limit exceeded")
                .extracting(ex -> ((ChatRateLimitException) ex).getRetryAfterSeconds())
                .isEqualTo(2L);
    }

    @Test
    void computesRoundedUpRetryAfterSeconds() {
        assertThat(ChatRateLimiter.computeRetryAfterSeconds(0L)).isEqualTo(1L);
        assertThat(ChatRateLimiter.computeRetryAfterSeconds(1L)).isEqualTo(1L);
        assertThat(ChatRateLimiter.computeRetryAfterSeconds(1_000L)).isEqualTo(1L);
        assertThat(ChatRateLimiter.computeRetryAfterSeconds(1_001L)).isEqualTo(2L);
        assertThat(ChatRateLimiter.computeRetryAfterSeconds(9_500L)).isEqualTo(10L);
    }

    private static AppProperties testProperties() {
        return new AppProperties(
                new AppProperties.Ai(true, ""),
                new AppProperties.Jwt("unit-test-jwt-secret-key-at-least-32-bytes!", 3_600_000L),
                new AppProperties.Admin("admin@krikbuzz.local", "pass", "Admin"),
                new AppProperties.Simulator(false, 3_000L, 5),
                AppProperties.Realtime.defaults(),
                new AppProperties.Chat(5, 10_000L, 500, 50, 100, 2_000L, "gemini-3.5-flash-lite", "https://generativelanguage.googleapis.com")
        );
    }
}

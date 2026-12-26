package com.krikbuzz.live.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "app")
public record AppProperties(
        Ai ai,
        Jwt jwt,
        Admin admin,
        Simulator simulator,
        Realtime realtime
) {
    public record Ai(boolean mock, String geminiApiKey) {}

    public record Jwt(String secret, long expirationMs) {}

    public record Admin(String email, String password, String name) {}

    public record Simulator(boolean enabled, long rateMs, int demoOversPerInnings) {}

    public record Realtime(
            Boolean redisEnabled,
            Long heartbeatIntervalMs,
            Long heartbeatTimeoutMs,
            Integer sendTimeLimitMs,
            Integer sendBufferSizeBytes,
            Integer maxReplayBufferSize
    ) {
        public static final boolean DEFAULT_REDIS_ENABLED = true;
        public static final long DEFAULT_HEARTBEAT_INTERVAL_MS = 25_000L;
        public static final long DEFAULT_HEARTBEAT_TIMEOUT_MS = 65_000L;
        public static final int DEFAULT_SEND_TIME_LIMIT_MS = 2_000;
        public static final int DEFAULT_SEND_BUFFER_SIZE_BYTES = 512 * 1024;
        public static final int DEFAULT_MAX_REPLAY_BUFFER_SIZE = 1_024;

        public boolean isRedisEnabled() {
            return redisEnabled == null ? DEFAULT_REDIS_ENABLED : redisEnabled;
        }

        public long effectiveHeartbeatIntervalMs() {
            return heartbeatIntervalMs == null || heartbeatIntervalMs <= 0
                    ? DEFAULT_HEARTBEAT_INTERVAL_MS
                    : heartbeatIntervalMs;
        }

        public long effectiveHeartbeatTimeoutMs() {
            return heartbeatTimeoutMs == null || heartbeatTimeoutMs <= 0
                    ? DEFAULT_HEARTBEAT_TIMEOUT_MS
                    : heartbeatTimeoutMs;
        }

        public int effectiveSendTimeLimitMs() {
            return sendTimeLimitMs == null || sendTimeLimitMs <= 0
                    ? DEFAULT_SEND_TIME_LIMIT_MS
                    : sendTimeLimitMs;
        }

        public int effectiveSendBufferSizeBytes() {
            return sendBufferSizeBytes == null || sendBufferSizeBytes <= 0
                    ? DEFAULT_SEND_BUFFER_SIZE_BYTES
                    : sendBufferSizeBytes;
        }

        public int effectiveMaxReplayBufferSize() {
            return maxReplayBufferSize == null || maxReplayBufferSize <= 0
                    ? DEFAULT_MAX_REPLAY_BUFFER_SIZE
                    : maxReplayBufferSize;
        }

        public static Realtime defaults() {
            return new Realtime(
                    DEFAULT_REDIS_ENABLED,
                    DEFAULT_HEARTBEAT_INTERVAL_MS,
                    DEFAULT_HEARTBEAT_TIMEOUT_MS,
                    DEFAULT_SEND_TIME_LIMIT_MS,
                    DEFAULT_SEND_BUFFER_SIZE_BYTES,
                    DEFAULT_MAX_REPLAY_BUFFER_SIZE
            );
        }
    }

    public Realtime effectiveRealtime() {
        return realtime != null ? realtime : Realtime.defaults();
    }
}

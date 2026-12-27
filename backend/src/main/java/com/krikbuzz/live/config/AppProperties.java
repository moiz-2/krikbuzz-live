package com.krikbuzz.live.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;

import java.util.List;
import java.util.Objects;

@ConfigurationProperties(prefix = "app")
public record AppProperties(
        Ai ai,
        Jwt jwt,
        Admin admin,
        Simulator simulator,
        Realtime realtime,
        Chat chat,
        Cors cors
) {
    @ConstructorBinding
    public AppProperties {
    }

    public AppProperties(
            Ai ai,
            Jwt jwt,
            Admin admin,
            Simulator simulator,
            Realtime realtime,
            Chat chat
    ) {
        this(ai, jwt, admin, simulator, realtime, chat, Cors.defaults());
    }
    public record Ai(
            boolean mock,
            String geminiApiKey,
            String model,
            String baseUrl,
            Boolean commentaryEnabled,
            Boolean commentaryAsync,
            Long commentaryTimeoutMs,
            Long qaTimeoutMs,
            Integer qaMaxQuestionLength,
            Integer qaRateLimitMaxRequests,
            Long qaRateLimitWindowMs
    ) {
        public static final String DEFAULT_MODEL = "gemini-3.5-flash-lite";
        public static final String DEFAULT_BASE_URL = "https://generativelanguage.googleapis.com";
        public static final boolean DEFAULT_COMMENTARY_ENABLED = true;
        public static final boolean DEFAULT_COMMENTARY_ASYNC = true;
        public static final long DEFAULT_COMMENTARY_TIMEOUT_MS = 4_000L;
        public static final long DEFAULT_QA_TIMEOUT_MS = 5_000L;
        public static final int DEFAULT_QA_MAX_QUESTION_LENGTH = 500;
        public static final int DEFAULT_QA_RATE_LIMIT_MAX_REQUESTS = 0;
        public static final long DEFAULT_QA_RATE_LIMIT_WINDOW_MS = 60_000L;

        @ConstructorBinding
        public Ai {
        }

        public Ai(boolean mock, String geminiApiKey) {
            this(
                    mock,
                    geminiApiKey,
                    DEFAULT_MODEL,
                    DEFAULT_BASE_URL,
                    DEFAULT_COMMENTARY_ENABLED,
                    DEFAULT_COMMENTARY_ASYNC,
                    DEFAULT_COMMENTARY_TIMEOUT_MS,
                    DEFAULT_QA_TIMEOUT_MS,
                    DEFAULT_QA_MAX_QUESTION_LENGTH,
                    DEFAULT_QA_RATE_LIMIT_MAX_REQUESTS,
                    DEFAULT_QA_RATE_LIMIT_WINDOW_MS
            );
        }

        public String effectiveApiKey() {
            return geminiApiKey == null ? "" : geminiApiKey.trim();
        }

        public String effectiveModel() {
            return model == null || model.isBlank() ? DEFAULT_MODEL : model.trim();
        }

        public String effectiveBaseUrl() {
            String base = baseUrl == null || baseUrl.isBlank() ? DEFAULT_BASE_URL : baseUrl.trim();
            return base.endsWith("/") ? base.substring(0, base.length() - 1) : base;
        }

        public boolean isCommentaryEnabled() {
            return commentaryEnabled == null ? DEFAULT_COMMENTARY_ENABLED : commentaryEnabled;
        }

        public boolean isCommentaryAsync() {
            return commentaryAsync == null ? DEFAULT_COMMENTARY_ASYNC : commentaryAsync;
        }

        public long effectiveCommentaryTimeoutMs() {
            return commentaryTimeoutMs == null || commentaryTimeoutMs <= 0
                    ? DEFAULT_COMMENTARY_TIMEOUT_MS
                    : commentaryTimeoutMs;
        }

        public long effectiveQaTimeoutMs() {
            return qaTimeoutMs == null || qaTimeoutMs <= 0
                    ? DEFAULT_QA_TIMEOUT_MS
                    : qaTimeoutMs;
        }

        public int effectiveQaMaxQuestionLength() {
            return qaMaxQuestionLength == null || qaMaxQuestionLength <= 0
                    ? DEFAULT_QA_MAX_QUESTION_LENGTH
                    : qaMaxQuestionLength;
        }

        public int effectiveQaRateLimitMaxRequests() {
            return qaRateLimitMaxRequests == null || qaRateLimitMaxRequests < 0
                    ? DEFAULT_QA_RATE_LIMIT_MAX_REQUESTS
                    : qaRateLimitMaxRequests;
        }

        public long effectiveQaRateLimitWindowMs() {
            return qaRateLimitWindowMs == null || qaRateLimitWindowMs <= 0
                    ? DEFAULT_QA_RATE_LIMIT_WINDOW_MS
                    : qaRateLimitWindowMs;
        }

        public static Ai defaults() {
            return new Ai(
                    false,
                    "",
                    DEFAULT_MODEL,
                    DEFAULT_BASE_URL,
                    DEFAULT_COMMENTARY_ENABLED,
                    DEFAULT_COMMENTARY_ASYNC,
                    DEFAULT_COMMENTARY_TIMEOUT_MS,
                    DEFAULT_QA_TIMEOUT_MS,
                    DEFAULT_QA_MAX_QUESTION_LENGTH,
                    DEFAULT_QA_RATE_LIMIT_MAX_REQUESTS,
                    DEFAULT_QA_RATE_LIMIT_WINDOW_MS
            );
        }
    }

    public record Jwt(String secret, long expirationMs) {}

    public record Admin(String email, String password, String name) {}

    public record Simulator(boolean enabled, long rateMs, int demoOversPerInnings) {}

    public record Chat(
            Integer rateLimitMaxMessages,
            Long rateLimitWindowMs,
            Integer maxMessageLength,
            Integer defaultHistoryLimit,
            Integer maxHistoryLimit,
            Long moderationTimeoutMs,
            String moderationModel,
            String moderationBaseUrl
    ) {
        public static final int DEFAULT_RATE_LIMIT_MAX_MESSAGES = 5;
        public static final long DEFAULT_RATE_LIMIT_WINDOW_MS = 10_000L;
        public static final int DEFAULT_MAX_MESSAGE_LENGTH = 500;
        public static final int DEFAULT_HISTORY_LIMIT = 50;
        public static final int DEFAULT_MAX_HISTORY_LIMIT = 100;
        public static final long DEFAULT_MODERATION_TIMEOUT_MS = 2_000L;
        public static final String DEFAULT_MODERATION_MODEL = "gemini-3.5-flash-lite";
        public static final String DEFAULT_MODERATION_BASE_URL = "https://generativelanguage.googleapis.com";

        public int effectiveRateLimitMaxMessages() {
            return rateLimitMaxMessages == null || rateLimitMaxMessages <= 0
                    ? DEFAULT_RATE_LIMIT_MAX_MESSAGES
                    : rateLimitMaxMessages;
        }

        public long effectiveRateLimitWindowMs() {
            return rateLimitWindowMs == null || rateLimitWindowMs <= 0
                    ? DEFAULT_RATE_LIMIT_WINDOW_MS
                    : rateLimitWindowMs;
        }

        public int effectiveMaxMessageLength() {
            return maxMessageLength == null || maxMessageLength <= 0
                    ? DEFAULT_MAX_MESSAGE_LENGTH
                    : maxMessageLength;
        }

        public int effectiveDefaultHistoryLimit() {
            return defaultHistoryLimit == null || defaultHistoryLimit <= 0
                    ? DEFAULT_HISTORY_LIMIT
                    : defaultHistoryLimit;
        }

        public int effectiveMaxHistoryLimit() {
            return maxHistoryLimit == null || maxHistoryLimit <= 0
                    ? DEFAULT_MAX_HISTORY_LIMIT
                    : maxHistoryLimit;
        }

        public long effectiveModerationTimeoutMs() {
            return moderationTimeoutMs == null || moderationTimeoutMs <= 0
                    ? DEFAULT_MODERATION_TIMEOUT_MS
                    : moderationTimeoutMs;
        }

        public String effectiveModerationModel() {
            return moderationModel == null || moderationModel.isBlank()
                    ? DEFAULT_MODERATION_MODEL
                    : moderationModel.trim();
        }

        public String effectiveModerationBaseUrl() {
            String base = moderationBaseUrl == null || moderationBaseUrl.isBlank()
                    ? DEFAULT_MODERATION_BASE_URL
                    : moderationBaseUrl.trim();
            return base.endsWith("/") ? base.substring(0, base.length() - 1) : base;
        }

        public static Chat defaults() {
            return new Chat(
                    DEFAULT_RATE_LIMIT_MAX_MESSAGES,
                    DEFAULT_RATE_LIMIT_WINDOW_MS,
                    DEFAULT_MAX_MESSAGE_LENGTH,
                    DEFAULT_HISTORY_LIMIT,
                    DEFAULT_MAX_HISTORY_LIMIT,
                    DEFAULT_MODERATION_TIMEOUT_MS,
                    DEFAULT_MODERATION_MODEL,
                    DEFAULT_MODERATION_BASE_URL
            );
        }
    }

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

    public record Cors(List<String> allowedOrigins) {
        public static final List<String> DEFAULT_ALLOWED_ORIGINS = List.of(
                "http://localhost:*",
                "http://127.0.0.1:*",
                "https://*.up.railway.app"
        );

        public List<String> effectiveAllowedOrigins() {
            if (allowedOrigins == null || allowedOrigins.isEmpty()) {
                return DEFAULT_ALLOWED_ORIGINS;
            }
            List<String> cleaned = allowedOrigins.stream()
                    .filter(Objects::nonNull)
                    .map(String::trim)
                    .filter(s -> !s.isEmpty())
                    .map(s -> s.endsWith("/") ? s.substring(0, s.length() - 1) : s)
                    .toList();
            return cleaned.isEmpty() ? DEFAULT_ALLOWED_ORIGINS : cleaned;
        }

        public static Cors defaults() {
            return new Cors(DEFAULT_ALLOWED_ORIGINS);
        }
    }

    public Ai effectiveAi() {
        return ai != null ? ai : Ai.defaults();
    }

    public Realtime effectiveRealtime() {
        return realtime != null ? realtime : Realtime.defaults();
    }

    public Chat effectiveChat() {
        return chat != null ? chat : Chat.defaults();
    }

    public Cors effectiveCors() {
        return cors != null ? cors : Cors.defaults();
    }
}

package com.krikbuzz.live.chat;

public class ChatRateLimitException extends RuntimeException {

    private final long retryAfterSeconds;

    public ChatRateLimitException(long retryAfterSeconds) {
        super("Rate limit exceeded");
        this.retryAfterSeconds = Math.max(1L, retryAfterSeconds);
    }

    public long getRetryAfterSeconds() {
        return retryAfterSeconds;
    }
}

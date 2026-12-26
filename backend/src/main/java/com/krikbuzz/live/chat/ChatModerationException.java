package com.krikbuzz.live.chat;

public class ChatModerationException extends RuntimeException {

    private final String reason;

    public ChatModerationException(String reason) {
        super("Message flagged by moderation");
        this.reason = (reason == null || reason.isBlank()) ? "Violates community guidelines" : reason;
    }

    public String getReason() {
        return reason;
    }
}

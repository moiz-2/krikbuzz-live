package com.krikbuzz.live.chat.dto;

public record ModerationResult(boolean flagged, String reason) {

    public static ModerationResult allowed() {
        return new ModerationResult(false, null);
    }

    public static ModerationResult flagged(String reason) {
        String effective = (reason == null || reason.isBlank())
                ? "Violates community guidelines"
                : reason.trim();
        return new ModerationResult(true, effective);
    }
}

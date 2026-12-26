package com.krikbuzz.live.chat.dto;

import com.krikbuzz.live.realtime.RealtimeEventType;

public record ChatRealtimeMessage(
        String type,
        String matchId,
        ChatMessageDto message
) {
    public static ChatRealtimeMessage of(String matchId, ChatMessageDto message) {
        return new ChatRealtimeMessage(RealtimeEventType.CHAT, matchId, message);
    }
}

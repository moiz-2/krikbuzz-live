package com.krikbuzz.live.chat.dto;

import com.krikbuzz.live.chat.ChatMessage;

import java.time.Instant;
import java.util.UUID;

public record ChatMessageDto(
        Long id,
        String matchId,
        UUID userId,
        String userName,
        String text,
        Instant createdAt
) {
    public static ChatMessageDto from(ChatMessage message) {
        return new ChatMessageDto(
                message.getId(),
                message.getMatchId(),
                message.getUserId(),
                message.getUserName(),
                message.getText(),
                message.getCreatedAt()
        );
    }
}

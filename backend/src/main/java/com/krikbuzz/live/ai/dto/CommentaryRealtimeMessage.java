package com.krikbuzz.live.ai.dto;

import com.krikbuzz.live.realtime.RealtimeEventType;

import java.time.Instant;

public record CommentaryRealtimeMessage(
        String type,
        String matchId,
        Long ballId,
        int ballSeq,
        int cycleNumber,
        int innings,
        int overNumber,
        int ballInOver,
        String commentary,
        Instant createdAt
) {
    public static CommentaryRealtimeMessage of(
            String matchId,
            Long ballId,
            int ballSeq,
            int cycleNumber,
            int innings,
            int overNumber,
            int ballInOver,
            String commentary,
            Instant createdAt
    ) {
        return new CommentaryRealtimeMessage(
                RealtimeEventType.COMMENTARY,
                matchId,
                ballId,
                ballSeq,
                cycleNumber,
                innings,
                overNumber,
                ballInOver,
                commentary,
                createdAt
        );
    }
}

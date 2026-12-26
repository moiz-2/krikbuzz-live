package com.krikbuzz.live.prediction.dto;

import com.krikbuzz.live.realtime.RealtimeEventType;

import java.util.List;

public record LeaderboardRealtimeMessage(
        String type,
        String matchId,
        List<LeaderboardEntryDto> leaderboard
) {
    public static LeaderboardRealtimeMessage of(String matchId, List<LeaderboardEntryDto> leaderboard) {
        return new LeaderboardRealtimeMessage(RealtimeEventType.LEADERBOARD, matchId, leaderboard);
    }
}

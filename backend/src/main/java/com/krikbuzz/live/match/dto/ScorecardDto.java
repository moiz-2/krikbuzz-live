package com.krikbuzz.live.match.dto;

import java.util.List;

public record ScorecardDto(
        String matchId,
        int cycleNumber,
        int innings,
        int totalRuns,
        int wickets,
        int legalBalls,
        String oversDisplay,
        double currentRunRate,
        List<BatterStatsDto> battingStats,
        List<BowlerStatsDto> bowlingStats,
        List<BallDto> recentBalls
) {
}

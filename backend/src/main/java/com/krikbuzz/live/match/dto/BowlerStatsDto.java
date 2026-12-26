package com.krikbuzz.live.match.dto;

public record BowlerStatsDto(
        String bowler,
        String overs,
        int runsConceded,
        int wickets,
        double economy
) {
}

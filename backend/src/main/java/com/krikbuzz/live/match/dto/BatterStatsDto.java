package com.krikbuzz.live.match.dto;

public record BatterStatsDto(
        String batter,
        int runs,
        int balls,
        int fours,
        int sixes,
        double strikeRate,
        boolean out
) {
}

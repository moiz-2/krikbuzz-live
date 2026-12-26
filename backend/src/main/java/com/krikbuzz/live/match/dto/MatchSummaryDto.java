package com.krikbuzz.live.match.dto;

import java.util.List;

public record MatchSummaryDto(
        String id,
        String title,
        String teamA,
        String teamB,
        String status,
        int currentInnings,
        String currentOver,
        int currentCycle,
        int oversPerInnings,
        int lastSeq,
        ScorecardDto scorecard,
        List<ScorecardDto> inningsScorecards
) {
}

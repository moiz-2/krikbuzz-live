package com.krikbuzz.live.match.dto;

public record BallSavedEvent(
        String matchId,
        int cycleNumber,
        int seq,
        BallDto ball,
        ScorecardDto scorecard,
        boolean overCompleted,
        boolean inningsCompleted,
        boolean matchCompleted
) {
}

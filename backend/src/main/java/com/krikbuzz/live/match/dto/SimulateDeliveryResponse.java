package com.krikbuzz.live.match.dto;

public record SimulateDeliveryResponse(
        String status,
        String matchId,
        BallDto ball,
        ScorecardDto scorecard
) {
}

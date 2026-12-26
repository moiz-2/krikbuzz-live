package com.krikbuzz.live.match.dto;

import com.krikbuzz.live.match.Ball;

import java.time.Instant;

public record BallDto(
        Long id,
        String matchId,
        int seq,
        int cycleNumber,
        int innings,
        int overNumber,
        int ballInOver,
        String batter,
        String bowler,
        int runsBatter,
        int extras,
        String extraType,
        int totalRuns,
        boolean isLegal,
        boolean isWicket,
        String wicketType,
        String commentary,
        Instant createdAt
) {
    public static BallDto from(Ball ball) {
        return new BallDto(
                ball.getId(),
                ball.getMatchId(),
                ball.getSeq(),
                ball.getCycleNumber(),
                ball.getInnings(),
                ball.getOverNumber(),
                ball.getBallInOver(),
                ball.getBatter(),
                ball.getBowler(),
                ball.getRunsBatter(),
                ball.getExtras(),
                ball.getExtraType(),
                ball.getTotalRuns(),
                ball.isLegal(),
                ball.isWicket(),
                ball.getWicketType(),
                ball.getCommentary(),
                ball.getCreatedAt()
        );
    }
}

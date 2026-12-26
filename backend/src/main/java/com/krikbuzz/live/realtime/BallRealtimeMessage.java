package com.krikbuzz.live.realtime;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.krikbuzz.live.match.dto.BallDto;
import com.krikbuzz.live.match.dto.BallSavedEvent;
import com.krikbuzz.live.match.dto.ScorecardDto;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record BallRealtimeMessage(
        String type,
        int seq,
        String matchId,
        BallDto ball,
        ScorecardDto scorecard,
        Boolean overCompleted,
        Boolean inningsCompleted,
        Boolean matchCompleted
) {
    public static BallRealtimeMessage fromLiveEvent(BallSavedEvent event) {
        return new BallRealtimeMessage(
                RealtimeEventType.BALL,
                event.seq(),
                event.matchId(),
                event.ball(),
                event.scorecard(),
                event.overCompleted(),
                event.inningsCompleted(),
                event.matchCompleted()
        );
    }

    public static BallRealtimeMessage fromReplayedBall(String matchId, BallDto ball) {
        return new BallRealtimeMessage(
                RealtimeEventType.BALL,
                ball.seq(),
                matchId,
                ball,
                null,
                null,
                null,
                null
        );
    }
}

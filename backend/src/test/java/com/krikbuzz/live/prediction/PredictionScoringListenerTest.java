package com.krikbuzz.live.prediction;

import com.krikbuzz.live.match.dto.BallDto;
import com.krikbuzz.live.match.dto.BallSavedEvent;
import com.krikbuzz.live.match.dto.ScorecardDto;
import com.krikbuzz.live.prediction.dto.LeaderboardEntryDto;
import com.krikbuzz.live.prediction.dto.LeaderboardRealtimeMessage;
import com.krikbuzz.live.realtime.MatchEventBridge;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PredictionScoringListenerTest {

    @Mock
    private PredictionScoringService scoringService;

    @Mock
    private PredictionService predictionService;

    @Mock
    private ObjectProvider<MatchEventBridge> bridgeProvider;

    @Mock
    private MatchEventBridge bridge;

    private PredictionScoringListener listener;

    @BeforeEach
    void setUp() {
        listener = new PredictionScoringListener(scoringService, predictionService, bridgeProvider);
    }

    @Test
    void ignoresMidOverNonTerminalBalls() {
        listener.onBallSaved(event("m1", 1, 1, 2, false, false));

        verifyNoInteractions(scoringService, predictionService, bridgeProvider);
    }

    @Test
    void scoresAndPublishesTop50LeaderboardWhenOverCompletes() {
        List<LeaderboardEntryDto> entries = List.of(
                new LeaderboardEntryDto(1, UUID.randomUUID(), "Alice", 10, 1)
        );
        when(scoringService.scoreCompletedOver("m1", 2, 1, 3))
                .thenReturn(new PredictionScoringService.ScoringResult(4, 8, "6-10"));
        when(bridgeProvider.getIfAvailable()).thenReturn(bridge);
        when(predictionService.getTopLeaderboard("m1", 50)).thenReturn(entries);

        listener.onBallSaved(event("m1", 2, 1, 3, true, false));

        ArgumentCaptor<Object> payloadCaptor = ArgumentCaptor.forClass(Object.class);
        verify(bridge).publishEvent(eq("m1"), payloadCaptor.capture());
        assertThat(payloadCaptor.getValue()).isInstanceOf(LeaderboardRealtimeMessage.class);
        LeaderboardRealtimeMessage msg = (LeaderboardRealtimeMessage) payloadCaptor.getValue();
        assertThat(msg.type()).isEqualTo("leaderboard");
        assertThat(msg.matchId()).isEqualTo("m1");
        assertThat(msg.leaderboard()).isEqualTo(entries);
    }

    @Test
    void triggersOnMidOverInningsCompletionAndSkipsPublishWhenZeroScored() {
        when(scoringService.scoreCompletedOver("m1", 1, 2, 1))
                .thenReturn(new PredictionScoringService.ScoringResult(0, 7, "6-10"));

        listener.onBallSaved(event("m1", 1, 2, 1, false, true));

        verify(scoringService).scoreCompletedOver("m1", 1, 2, 1);
        verifyNoInteractions(predictionService, bridgeProvider);
    }

    @Test
    void isolatesScoringExceptionsWithoutPublishing() {
        when(scoringService.scoreCompletedOver("m1", 1, 1, 0))
                .thenThrow(new RuntimeException("db outage"));

        assertThatCode(() -> listener.onBallSaved(event("m1", 1, 1, 0, true, false)))
                .doesNotThrowAnyException();

        verifyNoInteractions(predictionService, bridgeProvider);
    }

    @Test
    void isolatesRedisPublishExceptions() {
        when(scoringService.scoreCompletedOver("m1", 1, 1, 0))
                .thenReturn(new PredictionScoringService.ScoringResult(1, 5, "0-5"));
        when(bridgeProvider.getIfAvailable()).thenReturn(bridge);
        when(predictionService.getTopLeaderboard("m1", 50)).thenReturn(List.of());
        doThrow(new RuntimeException("redis down")).when(bridge).publishEvent(eq("m1"), any());

        assertThatCode(() -> listener.onBallSaved(event("m1", 1, 1, 0, true, false)))
                .doesNotThrowAnyException();

        verify(scoringService).scoreCompletedOver("m1", 1, 1, 0);
        verify(bridge, never()).publishEvent(eq("other"), any());
    }

    private BallSavedEvent event(
            String matchId,
            int cycle,
            int innings,
            int overNumber,
            boolean overCompleted,
            boolean inningsCompleted
    ) {
        BallDto ball = new BallDto(
                1L, matchId, 6, cycle, innings, overNumber, 6,
                "Kohli", "Starc", 1, 0, null, 1,
                true, false, null, null, Instant.now()
        );
        ScorecardDto scorecard = new ScorecardDto(
                matchId, cycle, innings, 10, 0, 6, "1.0", 10.0, List.of(), List.of(), List.of()
        );
        return new BallSavedEvent(matchId, cycle, 6, ball, scorecard, overCompleted, inningsCompleted, false);
    }
}

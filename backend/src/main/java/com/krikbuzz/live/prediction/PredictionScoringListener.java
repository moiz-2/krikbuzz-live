package com.krikbuzz.live.prediction;

import com.krikbuzz.live.match.dto.BallSavedEvent;
import com.krikbuzz.live.prediction.dto.LeaderboardEntryDto;
import com.krikbuzz.live.prediction.dto.LeaderboardRealtimeMessage;
import com.krikbuzz.live.realtime.MatchEventBridge;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
public class PredictionScoringListener {

    public static final int LEADERBOARD_BROADCAST_LIMIT = 50;

    private static final Logger log = LoggerFactory.getLogger(PredictionScoringListener.class);

    private final PredictionScoringService scoringService;
    private final PredictionService predictionService;
    private final ObjectProvider<MatchEventBridge> matchEventBridgeProvider;

    public PredictionScoringListener(
            PredictionScoringService scoringService,
            PredictionService predictionService,
            ObjectProvider<MatchEventBridge> matchEventBridgeProvider
    ) {
        this.scoringService = scoringService;
        this.predictionService = predictionService;
        this.matchEventBridgeProvider = matchEventBridgeProvider;
    }

    // MatchService emits BallSavedEvent inside TransactionSynchronization.afterCommit(),
    // so @EventListener (not @TransactionalEventListener) is required here.
    @EventListener
    public void onBallSaved(BallSavedEvent event) {
        if (event == null || event.ball() == null) {
            return;
        }
        if (!event.overCompleted() && !event.inningsCompleted()) {
            return;
        }

        PredictionScoringService.ScoringResult result;
        try {
            result = scoringService.scoreCompletedOver(
                    event.matchId(),
                    event.cycleNumber(),
                    event.ball().innings(),
                    event.ball().overNumber()
            );
        } catch (Exception ex) {
            log.error("Failed to score predictions for match={} cycle={} innings={} over={}",
                    event.matchId(), event.cycleNumber(), event.ball().innings(), event.ball().overNumber(), ex);
            return;
        }

        if (result == null || result.scoredCount() <= 0) {
            return;
        }

        try {
            MatchEventBridge bridge = matchEventBridgeProvider.getIfAvailable();
            if (bridge == null) {
                return;
            }
            List<LeaderboardEntryDto> top = predictionService.getTopLeaderboard(
                    event.matchId(),
                    LEADERBOARD_BROADCAST_LIMIT
            );
            bridge.publishEvent(event.matchId(), LeaderboardRealtimeMessage.of(event.matchId(), top));
        } catch (Exception ex) {
            log.error("Failed to publish leaderboard event for match {}", event.matchId(), ex);
        }
    }
}

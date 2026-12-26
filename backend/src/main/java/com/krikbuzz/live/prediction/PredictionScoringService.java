package com.krikbuzz.live.prediction;

import com.krikbuzz.live.match.Ball;
import com.krikbuzz.live.match.BallRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;

@Service
public class PredictionScoringService {

    private static final Logger log = LoggerFactory.getLogger(PredictionScoringService.class);

    private final BallRepository ballRepository;
    private final PredictionRepository predictionRepository;

    public PredictionScoringService(BallRepository ballRepository, PredictionRepository predictionRepository) {
        this.ballRepository = ballRepository;
        this.predictionRepository = predictionRepository;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public ScoringResult scoreCompletedOver(String matchId, int cycleNumber, int innings, int overNumber) {
        List<Ball> overBalls = ballRepository.findByMatchIdAndCycleNumberAndInningsAndOverNumberOrderBySeqAsc(
                matchId,
                cycleNumber,
                innings,
                overNumber
        );
        if (overBalls.isEmpty()) {
            log.warn("Skipping prediction scoring: no balls found for match={} cycle={} innings={} over={}",
                    matchId, cycleNumber, innings, overNumber);
            return new ScoringResult(0, 0, null);
        }

        int actualRuns = 0;
        for (Ball ball : overBalls) {
            actualRuns += ball.getTotalRuns();
        }
        PredictionBucket actualBucket = PredictionBucket.fromRuns(actualRuns);
        Instant now = Instant.now();

        int scoredCount = 0;
        for (PredictionBucket predicted : PredictionBucket.values()) {
            int points = predicted.pointsAgainst(actualBucket);
            scoredCount += predictionRepository.markScoredByBucket(
                    matchId,
                    cycleNumber,
                    innings,
                    overNumber,
                    predicted.label(),
                    points,
                    actualRuns,
                    actualBucket.label(),
                    now
            );
        }

        return new ScoringResult(scoredCount, actualRuns, actualBucket.label());
    }

    public record ScoringResult(int scoredCount, int actualRuns, String actualBucket) {
    }
}

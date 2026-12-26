package com.krikbuzz.live.prediction.dto;

import com.krikbuzz.live.prediction.Prediction;

import java.time.Instant;
import java.util.UUID;

public record PredictionResponse(
        Long id,
        String matchId,
        UUID userId,
        int innings,
        int over,
        String bucket,
        Integer pointsAwarded,
        boolean scored,
        Instant createdAt
) {
    public static PredictionResponse from(Prediction prediction) {
        return new PredictionResponse(
                prediction.getId(),
                prediction.getMatchId(),
                prediction.getUserId(),
                prediction.getInnings(),
                prediction.getOverNumber(),
                prediction.getBucket(),
                prediction.getPointsAwarded(),
                prediction.isScored(),
                prediction.getCreatedAt()
        );
    }
}

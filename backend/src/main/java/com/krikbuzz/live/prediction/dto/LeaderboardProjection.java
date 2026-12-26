package com.krikbuzz.live.prediction.dto;

import java.util.UUID;

public interface LeaderboardProjection {
    UUID getUserId();

    String getName();

    Long getPoints();

    Long getCorrectPredictions();
}

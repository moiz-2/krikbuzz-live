package com.krikbuzz.live.prediction.dto;

import java.util.UUID;

public record LeaderboardEntryDto(
        int rank,
        UUID userId,
        String name,
        long points,
        long correctPredictions
) {
}

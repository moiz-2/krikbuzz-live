package com.krikbuzz.live.prediction.dto;

import jakarta.validation.constraints.NotNull;

public record CreatePredictionRequest(
        @NotNull(message = "innings is required")
        Integer innings,
        @NotNull(message = "over is required")
        Integer over,
        @NotNull(message = "bucket is required")
        String bucket
) {
}

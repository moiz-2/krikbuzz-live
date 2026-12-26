package com.krikbuzz.live.prediction;

import java.util.Optional;

public enum PredictionBucket {
    ZERO_TO_FIVE("0-5"),
    SIX_TO_TEN("6-10"),
    ELEVEN_PLUS("11+");

    public static final int EXACT_POINTS = 10;
    public static final int ADJACENT_POINTS = 3;
    public static final int MISS_POINTS = 0;

    private final String label;

    PredictionBucket(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }

    public static Optional<PredictionBucket> parseStrict(String raw) {
        if (raw == null) {
            return Optional.empty();
        }
        for (PredictionBucket bucket : values()) {
            if (bucket.label.equals(raw)) {
                return Optional.of(bucket);
            }
        }
        return Optional.empty();
    }

    public static PredictionBucket fromRuns(int totalRuns) {
        if (totalRuns <= 5) {
            return ZERO_TO_FIVE;
        }
        if (totalRuns <= 10) {
            return SIX_TO_TEN;
        }
        return ELEVEN_PLUS;
    }

    public int pointsAgainst(PredictionBucket actual) {
        int distance = Math.abs(this.ordinal() - actual.ordinal());
        return switch (distance) {
            case 0 -> EXACT_POINTS;
            case 1 -> ADJACENT_POINTS;
            default -> MISS_POINTS;
        };
    }
}

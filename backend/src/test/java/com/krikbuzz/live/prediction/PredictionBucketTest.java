package com.krikbuzz.live.prediction;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

class PredictionBucketTest {

    @ParameterizedTest
    @CsvSource({
            "0-5, ZERO_TO_FIVE",
            "6-10, SIX_TO_TEN",
            "11+, ELEVEN_PLUS"
    })
    void parseStrictAcceptsExactCanonicalValues(String raw, PredictionBucket expected) {
        assertThat(PredictionBucket.parseStrict(raw)).contains(expected);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", " 0-5", "0-5 ", "6-10 ", "11", "11-15", "0-6", "abc"})
    void parseStrictRejectsInvalidOrPaddedValues(String raw) {
        assertThat(PredictionBucket.parseStrict(raw)).isEmpty();
    }

    @ParameterizedTest
    @CsvSource({
            "0, ZERO_TO_FIVE",
            "5, ZERO_TO_FIVE",
            "6, SIX_TO_TEN",
            "10, SIX_TO_TEN",
            "11, ELEVEN_PLUS",
            "36, ELEVEN_PLUS"
    })
    void fromRunsMapsBoundariesCorrectly(int runs, PredictionBucket expected) {
        assertThat(PredictionBucket.fromRuns(runs)).isEqualTo(expected);
    }

    @Test
    void pointsMatrixCoversExactAdjacentAndOppositeBuckets() {
        assertThat(PredictionBucket.ZERO_TO_FIVE.pointsAgainst(PredictionBucket.ZERO_TO_FIVE)).isEqualTo(10);
        assertThat(PredictionBucket.ZERO_TO_FIVE.pointsAgainst(PredictionBucket.SIX_TO_TEN)).isEqualTo(3);
        assertThat(PredictionBucket.ZERO_TO_FIVE.pointsAgainst(PredictionBucket.ELEVEN_PLUS)).isEqualTo(0);

        assertThat(PredictionBucket.SIX_TO_TEN.pointsAgainst(PredictionBucket.ZERO_TO_FIVE)).isEqualTo(3);
        assertThat(PredictionBucket.SIX_TO_TEN.pointsAgainst(PredictionBucket.SIX_TO_TEN)).isEqualTo(10);
        assertThat(PredictionBucket.SIX_TO_TEN.pointsAgainst(PredictionBucket.ELEVEN_PLUS)).isEqualTo(3);

        assertThat(PredictionBucket.ELEVEN_PLUS.pointsAgainst(PredictionBucket.ZERO_TO_FIVE)).isEqualTo(0);
        assertThat(PredictionBucket.ELEVEN_PLUS.pointsAgainst(PredictionBucket.SIX_TO_TEN)).isEqualTo(3);
        assertThat(PredictionBucket.ELEVEN_PLUS.pointsAgainst(PredictionBucket.ELEVEN_PLUS)).isEqualTo(10);
    }
}

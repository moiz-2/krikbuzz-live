package com.krikbuzz.live.ai;

import com.krikbuzz.live.match.dto.BallDto;
import com.krikbuzz.live.match.dto.BallSavedEvent;
import com.krikbuzz.live.match.dto.ScorecardDto;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class MockCommentaryGeneratorTest {

    private final MockCommentaryGenerator generator = new MockCommentaryGenerator();

    @Test
    void generatesDeterministicCommentaryForBoundariesDotsAndSingles() {
        BallSavedEvent six = event(0, 1, "Kohli", "Starc", 6, 0, null, true, false, null, 6, 0, 1, false, false, false);
        BallSavedEvent four = event(0, 2, "Kohli", "Starc", 4, 0, null, true, false, null, 10, 0, 2, false, false, false);
        BallSavedEvent dot = event(0, 3, "Kohli", "Starc", 0, 0, null, true, false, null, 10, 0, 3, false, false, false);
        BallSavedEvent single = event(0, 6, "Kohli", "Starc", 1, 0, null, true, false, null, 11, 0, 6, true, false, false);

        String sixText = generator.generate(six);
        assertThat(sixText).isEqualTo(generator.generate(six));
        assertThat(sixText).contains("0.1 Starc to Kohli", "SIX!", "6 runs", "6/0", "0.1 ov");

        assertThat(generator.generate(four)).contains("0.2 Starc to Kohli", "FOUR!", "4 runs", "10/0");
        assertThat(generator.generate(dot)).contains("0.3 Starc to Kohli", "Dot ball", "10/0");
        assertThat(generator.generate(single)).contains("0.6 Starc to Kohli", "1 run", "11/0", "1.0 ov", "End of over 1.");
    }

    @Test
    void handlesExtrasAndWicketsAccuratelyIncludingWicketOffExtra() {
        BallSavedEvent wide = event(0, 0, "Rohit", "Cummins", 0, 1, "WIDE", false, false, null, 1, 0, 0, false, false, false);
        BallSavedEvent noBallFour = event(0, 0, "Rohit", "Cummins", 4, 1, "NO_BALL", false, false, null, 6, 0, 0, false, false, false);
        BallSavedEvent legBye = event(0, 1, "Rohit", "Cummins", 0, 2, "LEG_BYE", true, false, null, 8, 0, 1, false, false, false);
        BallSavedEvent wicket = event(0, 2, "Rohit", "Cummins", 0, 0, null, true, true, "CAUGHT", 8, 1, 2, false, false, false);
        BallSavedEvent stumpedWide = event(0, 2, "Gill", "Zampa", 0, 1, "WIDE", false, true, "STUMPED", 9, 2, 2, false, true, false);
        BallSavedEvent matchWinner = event(4, 6, "Hardik", "Hazlewood", 4, 0, null, true, false, null, 60, 4, 30, true, true, true);

        assertThat(generator.generate(wide)).contains("0.0 Cummins to Rohit", "WIDE!", "1 extra run", "re-bowled");
        assertThat(generator.generate(noBallFour)).contains("NO-BALL!", "4 runs (FOUR!)", "5 total added");
        assertThat(generator.generate(legBye)).contains("2 leg-byes", "8/0");
        assertThat(generator.generate(wicket)).contains("WICKET! (caught)", "Rohit departs", "8/1");
        assertThat(generator.generate(stumpedWide)).contains("WICKET! (stumped)", "off a wide", "9/2", "End of innings 1.");
        assertThat(generator.generate(matchWinner)).contains("FOUR!", "Match complete!");
    }

    private static BallSavedEvent event(
            int overNumber,
            int ballInOver,
            String batter,
            String bowler,
            int runsBatter,
            int extras,
            String extraType,
            boolean isLegal,
            boolean isWicket,
            String wicketType,
            int totalRuns,
            int wickets,
            int legalBalls,
            boolean overCompleted,
            boolean inningsCompleted,
            boolean matchCompleted
    ) {
        BallDto ball = new BallDto(
                10L, "demo", 1, 1, 1, overNumber, ballInOver, batter, bowler,
                runsBatter, extras, extraType, runsBatter + extras, isLegal, isWicket, wicketType,
                null, Instant.parse("2026-12-27T00:00:00Z")
        );
        String oversDisplay = (legalBalls / 6) + "." + (legalBalls % 6);
        double crr = legalBalls == 0 ? 0.0 : (totalRuns * 6.0 / legalBalls);
        ScorecardDto sc = new ScorecardDto(
                "demo", 1, 1, totalRuns, wickets, legalBalls, oversDisplay, crr,
                List.of(), List.of(), List.of(ball)
        );
        return new BallSavedEvent("demo", 1, 1, ball, sc, overCompleted, inningsCompleted, matchCompleted);
    }
}

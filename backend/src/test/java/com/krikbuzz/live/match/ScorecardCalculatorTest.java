package com.krikbuzz.live.match;

import com.krikbuzz.live.match.dto.BatterStatsDto;
import com.krikbuzz.live.match.dto.BowlerStatsDto;
import com.krikbuzz.live.match.dto.ScorecardDto;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ScorecardCalculatorTest {

    private final ScorecardCalculator calculator = new ScorecardCalculator(null);

    @Test
    void emptyInningsReturnsZeroes() {
        ScorecardDto sc = calculator.calculate("demo", 1, 1, List.of());

        assertThat(sc.totalRuns()).isZero();
        assertThat(sc.wickets()).isZero();
        assertThat(sc.legalBalls()).isZero();
        assertThat(sc.oversDisplay()).isEqualTo("0.0");
        assertThat(sc.currentRunRate()).isEqualTo(0.0);
        assertThat(sc.battingStats()).isEmpty();
        assertThat(sc.bowlingStats()).isEmpty();
        assertThat(sc.recentBalls()).isEmpty();
    }

    @Test
    void widesAndNoBallsDoNotIncrementLegalBallsAndRespectExtrasRules() {
        List<Ball> balls = List.of(
                ball(1, 0, 1, "Kohli", "Starc", 4, 0, null, true, false, null),
                ball(2, 0, 1, "Kohli", "Starc", 0, 1, "WIDE", false, false, null),
                ball(3, 0, 1, "Kohli", "Starc", 2, 1, "NO_BALL", false, false, null),
                ball(4, 0, 2, "Kohli", "Starc", 0, 2, "LEG_BYE", true, false, null),
                ball(5, 0, 3, "Kohli", "Starc", 0, 1, "BYE", true, false, null),
                ball(6, 0, 4, "Kohli", "Starc", 6, 0, null, true, false, null)
        );

        ScorecardDto sc = calculator.calculate("demo", 1, 1, balls);

        assertThat(sc.legalBalls()).isEqualTo(4);
        assertThat(sc.oversDisplay()).isEqualTo("0.4");
        assertThat(sc.totalRuns()).isEqualTo(4 + 1 + 3 + 2 + 1 + 6);
        assertThat(sc.currentRunRate()).isEqualTo(25.5);

        BatterStatsDto kohli = sc.battingStats().getFirst();
        assertThat(kohli.batter()).isEqualTo("Kohli");
        assertThat(kohli.runs()).isEqualTo(12); // 4 + 2 (off no-ball) + 6
        assertThat(kohli.balls()).isEqualTo(5); // wide excluded, no-ball included
        assertThat(kohli.fours()).isEqualTo(1);
        assertThat(kohli.sixes()).isEqualTo(1);
        assertThat(kohli.strikeRate()).isEqualTo(240.0);
        assertThat(kohli.out()).isFalse();

        BowlerStatsDto starc = sc.bowlingStats().getFirst();
        assertThat(starc.bowler()).isEqualTo("Starc");
        assertThat(starc.overs()).isEqualTo("0.4");
        // Bowler charged for 4 + 1 (wide) + 3 (no-ball + 2 bat) + 6; NOT leg-bye (2) or bye (1).
        assertThat(starc.runsConceded()).isEqualTo(14);
        assertThat(starc.wickets()).isZero();
        assertThat(starc.economy()).isEqualTo(21.0);
    }

    @Test
    void computesFractionalOversRunRateAndRoundingAccurately() {
        List<Ball> balls = new ArrayList<>();
        // 27 legal balls = 4.3 overs, 36 total runs => CRR = 8.0
        for (int i = 1; i <= 27; i++) {
            int over = (i - 1) / 6;
            int ballInOver = ((i - 1) % 6) + 1;
            int runs = i <= 9 ? 2 : 1; // 18 + 18 = 36
            balls.add(ball(i, over, ballInOver, "Batter", "Bowler", runs, 0, null, true, false, null));
        }

        ScorecardDto sc = calculator.calculate("demo", 1, 1, balls);

        assertThat(sc.legalBalls()).isEqualTo(27);
        assertThat(sc.oversDisplay()).isEqualTo("4.3");
        assertThat(sc.totalRuns()).isEqualTo(36);
        assertThat(sc.currentRunRate()).isEqualTo(8.0);
        assertThat(sc.recentBalls()).hasSize(12);
        assertThat(sc.recentBalls().getFirst().seq()).isEqualTo(16);
        assertThat(sc.recentBalls().getLast().seq()).isEqualTo(27);

        // 11 runs in 7 legal balls = 11 * 6 / 7 = 9.4285... -> 9.43
        List<Ball> sevenBalls = List.of(
                ball(1, 0, 1, "A", "B", 2, 0, null, true, false, null),
                ball(2, 0, 2, "A", "B", 2, 0, null, true, false, null),
                ball(3, 0, 3, "A", "B", 2, 0, null, true, false, null),
                ball(4, 0, 4, "A", "B", 2, 0, null, true, false, null),
                ball(5, 0, 5, "A", "B", 1, 0, null, true, false, null),
                ball(6, 0, 6, "A", "B", 1, 0, null, true, false, null),
                ball(7, 1, 1, "A", "B", 1, 0, null, true, false, null)
        );
        ScorecardDto sc7 = calculator.calculate("demo", 1, 1, sevenBalls);
        assertThat(sc7.oversDisplay()).isEqualTo("1.1");
        assertThat(sc7.currentRunRate()).isEqualTo(9.43);
    }

    @Test
    void runOutCountsAgainstTeamAndBatterButNotBowlerWickets() {
        List<Ball> balls = List.of(
                ball(1, 0, 1, "Rohit", "Cummins", 0, 0, null, true, true, "BOWLED"),
                ball(2, 0, 2, "Kohli", "Cummins", 0, 0, null, true, true, "RUN_OUT"),
                ball(3, 0, 3, "Surya", "Cummins", 0, 0, null, true, true, "CAUGHT")
        );

        ScorecardDto sc = calculator.calculate("demo", 1, 1, balls);

        assertThat(sc.wickets()).isEqualTo(3);
        assertThat(sc.bowlingStats().getFirst().wickets()).isEqualTo(2);
        assertThat(sc.battingStats()).allMatch(BatterStatsDto::out);
    }

    private static Ball ball(
            int seq,
            int overNumber,
            int ballInOver,
            String batter,
            String bowler,
            int runsBatter,
            int extras,
            String extraType,
            boolean isLegal,
            boolean isWicket,
            String wicketType
    ) {
        return new Ball(
                "demo",
                seq,
                1,
                1,
                overNumber,
                ballInOver,
                batter,
                bowler,
                runsBatter,
                extras,
                extraType,
                isLegal,
                isWicket,
                wicketType,
                null,
                Instant.now()
        );
    }
}

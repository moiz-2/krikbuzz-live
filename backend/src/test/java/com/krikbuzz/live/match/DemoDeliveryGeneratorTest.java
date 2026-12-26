package com.krikbuzz.live.match;

import com.krikbuzz.live.match.dto.DeliveryCommand;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static org.assertj.core.api.Assertions.assertThat;

class DemoDeliveryGeneratorTest {

    @Test
    void rotatesStrikeOnOddRunsOnWicketAndAtEndOfOver() {
        DemoDeliveryGenerator generator = new DemoDeliveryGenerator(new Random(42));
        Match match = demoMatch();

        // Start of innings 1: Rohit (striker), Jaiswal (non-striker), Starc (bowler)
        DemoDeliveryGenerator.CreaseState start = generator.reconstructCreaseState(match, 1, List.of());
        assertThat(start.striker()).isEqualTo("Rohit Sharma");
        assertThat(start.nonStriker()).isEqualTo("Yashasvi Jaiswal");
        assertThat(start.bowler()).isEqualTo("Mitchell Starc");

        // Single swaps strike; wide does not change strike or bowler.
        List<Ball> balls = new ArrayList<>();
        balls.add(ball(1, 0, 1, "Rohit Sharma", "Mitchell Starc", 1, 0, null, true, false));
        balls.add(ball(2, 0, 1, "Yashasvi Jaiswal", "Mitchell Starc", 0, 1, "WIDE", false, false));
        DemoDeliveryGenerator.CreaseState afterSingleAndWide = generator.reconstructCreaseState(match, 1, balls);
        assertThat(afterSingleAndWide.striker()).isEqualTo("Yashasvi Jaiswal");
        assertThat(afterSingleAndWide.nonStriker()).isEqualTo("Rohit Sharma");
        assertThat(afterSingleAndWide.bowler()).isEqualTo("Mitchell Starc");

        // Wicket brings in Virat Kohli; finishing 6 legal balls swaps strike & rotates bowler to Hazlewood.
        balls.add(ball(3, 0, 2, "Yashasvi Jaiswal", "Mitchell Starc", 0, 0, null, true, true));
        balls.add(ball(4, 0, 3, "Virat Kohli", "Mitchell Starc", 0, 0, null, true, false));
        balls.add(ball(5, 0, 4, "Virat Kohli", "Mitchell Starc", 2, 0, null, true, false));
        balls.add(ball(6, 0, 5, "Virat Kohli", "Mitchell Starc", 4, 0, null, true, false));
        balls.add(ball(7, 0, 6, "Virat Kohli", "Mitchell Starc", 0, 0, null, true, false));

        DemoDeliveryGenerator.CreaseState startOver2 = generator.reconstructCreaseState(match, 1, balls);
        assertThat(startOver2.striker()).isEqualTo("Rohit Sharma");
        assertThat(startOver2.nonStriker()).isEqualTo("Virat Kohli");
        assertThat(startOver2.bowler()).isEqualTo("Josh Hazlewood");

        // Innings 2 swaps batting and bowling teams.
        DemoDeliveryGenerator.CreaseState innings2Start = generator.reconstructCreaseState(match, 2, List.of());
        assertThat(innings2Start.striker()).isEqualTo("Travis Head");
        assertThat(innings2Start.bowler()).isEqualTo("Jasprit Bumrah");
    }

    @Test
    void generatedDeliveriesAreAlwaysCricketConsistent() {
        DemoDeliveryGenerator generator = new DemoDeliveryGenerator(new Random(7));
        Match match = demoMatch();

        for (int i = 0; i < 250; i++) {
            DeliveryCommand cmd = generator.nextDelivery(match, 1, List.of());
            assertThat(cmd.batter()).isNotBlank();
            assertThat(cmd.bowler()).isNotBlank();
            assertThat(cmd.runsBatter()).isGreaterThanOrEqualTo(0);
            assertThat(cmd.extras()).isGreaterThanOrEqualTo(0);
            if ("WIDE".equals(cmd.extraType()) || "NO_BALL".equals(cmd.extraType())) {
                assertThat(cmd.isLegal()).isFalse();
                assertThat(cmd.isWicket()).isFalse();
            } else {
                assertThat(cmd.isLegal()).isTrue();
            }
        }
    }

    private static Match demoMatch() {
        return new Match("demo", "IND vs AUS", "India", "Australia", "LIVE", 1, "0.0", 1, 5, 1, Instant.now());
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
            boolean isWicket
    ) {
        return new Ball(
                "demo", seq, 1, 1, overNumber, ballInOver,
                batter, bowler, runsBatter, extras, extraType, isLegal, isWicket,
                isWicket ? "CAUGHT" : null, null, Instant.now()
        );
    }
}

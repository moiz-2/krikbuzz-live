package com.krikbuzz.live.match;

import com.krikbuzz.live.match.dto.DeliveryCommand;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Random;
import java.util.random.RandomGenerator;

@Component
public class DemoDeliveryGenerator {

    private static final List<String> INDIA_BATTERS = List.of(
            "Rohit Sharma",
            "Yashasvi Jaiswal",
            "Virat Kohli",
            "Suryakumar Yadav",
            "Rishabh Pant",
            "Hardik Pandya",
            "Ravindra Jadeja",
            "Axar Patel",
            "Jasprit Bumrah",
            "Arshdeep Singh",
            "Mohammed Siraj"
    );

    private static final List<String> INDIA_BOWLERS = List.of(
            "Jasprit Bumrah",
            "Arshdeep Singh",
            "Mohammed Siraj",
            "Hardik Pandya",
            "Ravindra Jadeja"
    );

    private static final List<String> AUSTRALIA_BATTERS = List.of(
            "Travis Head",
            "Mitchell Marsh",
            "David Warner",
            "Glenn Maxwell",
            "Marcus Stoinis",
            "Tim David",
            "Matthew Wade",
            "Pat Cummins",
            "Mitchell Starc",
            "Adam Zampa",
            "Josh Hazlewood"
    );

    private static final List<String> AUSTRALIA_BOWLERS = List.of(
            "Mitchell Starc",
            "Josh Hazlewood",
            "Pat Cummins",
            "Adam Zampa",
            "Glenn Maxwell"
    );

    private static final List<String> DISMISSAL_TYPES = List.of(
            "CAUGHT",
            "BOWLED",
            "LBW",
            "CAUGHT_BEHIND",
            "RUN_OUT"
    );

    private final RandomGenerator random;

    @Autowired
    public DemoDeliveryGenerator() {
        this(new Random());
    }

    DemoDeliveryGenerator(RandomGenerator random) {
        this.random = random;
    }

    public DeliveryCommand nextDelivery(Match match, int innings, List<Ball> inningsBalls) {
        CreaseState state = reconstructCreaseState(match, innings, inningsBalls);
        int roll = random.nextInt(100);

        if (roll < 26) {
            return new DeliveryCommand(state.striker(), state.bowler(), 0, 0, null, true, false, null, null);
        }
        if (roll < 56) {
            return new DeliveryCommand(state.striker(), state.bowler(), 1, 0, null, true, false, null, null);
        }
        if (roll < 66) {
            return new DeliveryCommand(state.striker(), state.bowler(), 2, 0, null, true, false, null, null);
        }
        if (roll < 68) {
            return new DeliveryCommand(state.striker(), state.bowler(), 3, 0, null, true, false, null, null);
        }
        if (roll < 80) {
            return new DeliveryCommand(state.striker(), state.bowler(), 4, 0, null, true, false, null, null);
        }
        if (roll < 86) {
            return new DeliveryCommand(state.striker(), state.bowler(), 6, 0, null, true, false, null, null);
        }
        if (roll < 91) {
            return new DeliveryCommand(state.striker(), state.bowler(), 0, 1, ExtraType.WIDE.name(), false, false, null, null);
        }
        if (roll < 94) {
            int batRuns = random.nextInt(10) < 3 ? 4 : random.nextInt(2);
            return new DeliveryCommand(state.striker(), state.bowler(), batRuns, 1, ExtraType.NO_BALL.name(), false, false, null, null);
        }
        String wicketType = DISMISSAL_TYPES.get(random.nextInt(DISMISSAL_TYPES.size()));
        return new DeliveryCommand(state.striker(), state.bowler(), 0, 0, null, true, true, wicketType, null);
    }

    public CreaseState reconstructCreaseState(Match match, int innings, List<Ball> inningsBalls) {
        List<String> battingLineup = innings == 1 ? lineupFor(match.getTeamA(), true) : lineupFor(match.getTeamB(), false);
        List<String> bowlingOrder = innings == 1 ? bowlersFor(match.getTeamB(), false) : bowlersFor(match.getTeamA(), true);

        int strikerIdx = 0;
        int nonStrikerIdx = 1;
        int nextBatterIdx = 2;
        int legalBalls = 0;

        for (Ball ball : inningsBalls) {
            if (ball.isWicket()) {
                strikerIdx = Math.min(nextBatterIdx, battingLineup.size() - 1);
                nextBatterIdx = Math.min(nextBatterIdx + 1, battingLineup.size() - 1);
            } else if (shouldSwapStrikeForRuns(ball)) {
                int tmp = strikerIdx;
                strikerIdx = nonStrikerIdx;
                nonStrikerIdx = tmp;
            }

            if (ball.isLegal()) {
                legalBalls++;
                if (legalBalls % 6 == 0) {
                    int tmp = strikerIdx;
                    strikerIdx = nonStrikerIdx;
                    nonStrikerIdx = tmp;
                }
            }
        }

        int currentOverIndex = legalBalls / 6;
        String striker = battingLineup.get(strikerIdx);
        String nonStriker = battingLineup.get(nonStrikerIdx);
        String bowler = bowlingOrder.get(currentOverIndex % bowlingOrder.size());
        return new CreaseState(striker, nonStriker, bowler);
    }

    private boolean shouldSwapStrikeForRuns(Ball ball) {
        ExtraType extraType = ExtraType.parse(ball.getExtraType()).orElse(null);
        if (extraType == ExtraType.WIDE) {
            return ball.getExtras() > 1 && (ball.getExtras() - 1) % 2 == 1;
        }
        if (extraType == ExtraType.BYE || extraType == ExtraType.LEG_BYE) {
            return ball.getExtras() % 2 == 1;
        }
        return ball.getRunsBatter() % 2 == 1;
    }

    private List<String> lineupFor(String teamName, boolean defaultIndia) {
        if (teamName != null && teamName.toLowerCase().contains("india")) {
            return INDIA_BATTERS;
        }
        if (teamName != null && teamName.toLowerCase().contains("australia")) {
            return AUSTRALIA_BATTERS;
        }
        if (defaultIndia) {
            return INDIA_BATTERS;
        }
        return AUSTRALIA_BATTERS;
    }

    private List<String> bowlersFor(String teamName, boolean defaultIndia) {
        if (teamName != null && teamName.toLowerCase().contains("india")) {
            return INDIA_BOWLERS;
        }
        if (teamName != null && teamName.toLowerCase().contains("australia")) {
            return AUSTRALIA_BOWLERS;
        }
        if (defaultIndia) {
            return INDIA_BOWLERS;
        }
        return AUSTRALIA_BOWLERS;
    }

    public record CreaseState(String striker, String nonStriker, String bowler) {
    }
}

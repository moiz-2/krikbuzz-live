package com.krikbuzz.live.match;

import com.krikbuzz.live.match.dto.BallDto;
import com.krikbuzz.live.match.dto.BatterStatsDto;
import com.krikbuzz.live.match.dto.BowlerStatsDto;
import com.krikbuzz.live.match.dto.ScorecardDto;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

@Service
public class ScorecardCalculator {

    private static final int RECENT_BALLS_LIMIT = 12;
    private static final Set<String> NON_BOWLER_WICKETS = Set.of(
            "RUN_OUT",
            "RETIRED_HURT",
            "OBSTRUCTING_THE_FIELD"
    );

    private final BallRepository ballRepository;

    public ScorecardCalculator(BallRepository ballRepository) {
        this.ballRepository = ballRepository;
    }

    public ScorecardDto calculateForMatch(Match match) {
        return calculateForInnings(match.getId(), match.getCurrentCycle(), match.getCurrentInnings());
    }

    public ScorecardDto calculateForInnings(String matchId, int cycleNumber, int innings) {
        List<Ball> balls = ballRepository.findByMatchIdAndCycleNumberAndInningsOrderBySeqAsc(
                matchId, cycleNumber, innings
        );
        return calculate(matchId, cycleNumber, innings, balls);
    }

    public List<ScorecardDto> calculateInningsScorecards(Match match, List<Ball> cycleBalls) {
        Map<Integer, List<Ball>> byInnings = new LinkedHashMap<>();
        byInnings.put(1, new ArrayList<>());
        if (match.getCurrentInnings() >= 2) {
            byInnings.put(2, new ArrayList<>());
        }
        for (Ball ball : cycleBalls) {
            byInnings.computeIfAbsent(ball.getInnings(), ignored -> new ArrayList<>()).add(ball);
        }

        List<ScorecardDto> scorecards = new ArrayList<>();
        for (Map.Entry<Integer, List<Ball>> entry : byInnings.entrySet()) {
            scorecards.add(calculate(match.getId(), match.getCurrentCycle(), entry.getKey(), entry.getValue()));
        }
        return scorecards;
    }

    public ScorecardDto calculate(String matchId, int cycleNumber, int innings, List<Ball> balls) {
        int totalRuns = 0;
        int wickets = 0;
        int legalBalls = 0;

        Map<String, BatterAccumulator> batters = new LinkedHashMap<>();
        Map<String, BowlerAccumulator> bowlers = new LinkedHashMap<>();

        for (Ball ball : balls) {
            Optional<ExtraType> extraType = ExtraType.parse(ball.getExtraType());
            boolean isWide = extraType.isPresent() && extraType.get() == ExtraType.WIDE;
            boolean isNoBall = extraType.isPresent() && extraType.get() == ExtraType.NO_BALL;
            boolean chargesBowler = extraType.map(ExtraType::chargesBowler).orElse(true);

            totalRuns += ball.getRunsBatter() + ball.getExtras();
            if (ball.isWicket()) {
                wickets++;
            }
            if (ball.isLegal()) {
                legalBalls++;
            }

            BatterAccumulator batter = batters.computeIfAbsent(ball.getBatter(), BatterAccumulator::new);
            batter.runs += ball.getRunsBatter();
            if (!isWide && (ball.isLegal() || isNoBall)) {
                batter.balls++;
            }
            if (ball.getRunsBatter() == 4) {
                batter.fours++;
            } else if (ball.getRunsBatter() == 6) {
                batter.sixes++;
            }
            if (ball.isWicket()) {
                batter.out = true;
            }

            BowlerAccumulator bowler = bowlers.computeIfAbsent(ball.getBowler(), BowlerAccumulator::new);
            if (ball.isLegal()) {
                bowler.legalBalls++;
            }
            if (chargesBowler) {
                bowler.runsConceded += ball.getRunsBatter() + ball.getExtras();
            }
            if (ball.isWicket() && isBowlerWicket(ball.getWicketType())) {
                bowler.wickets++;
            }
        }

        List<BatterStatsDto> battingStats = batters.values().stream()
                .map(BatterAccumulator::toDto)
                .toList();
        List<BowlerStatsDto> bowlingStats = bowlers.values().stream()
                .map(BowlerAccumulator::toDto)
                .toList();

        int fromIndex = Math.max(0, balls.size() - RECENT_BALLS_LIMIT);
        List<BallDto> recentBalls = balls.subList(fromIndex, balls.size()).stream()
                .map(BallDto::from)
                .toList();

        return new ScorecardDto(
                matchId,
                cycleNumber,
                innings,
                totalRuns,
                wickets,
                legalBalls,
                formatOvers(legalBalls),
                calculateRunRate(totalRuns, legalBalls),
                battingStats,
                bowlingStats,
                recentBalls
        );
    }

    public static String formatOvers(int legalBalls) {
        int completedOvers = legalBalls / 6;
        int ballsInCurrentOver = legalBalls % 6;
        return completedOvers + "." + ballsInCurrentOver;
    }

    public static double calculateRunRate(int runs, int legalBalls) {
        if (legalBalls <= 0) {
            return 0.0;
        }
        return round2((double) runs * 6.0 / legalBalls);
    }

    private static double calculateStrikeRate(int runs, int ballsFaced) {
        if (ballsFaced <= 0) {
            return 0.0;
        }
        return round2((double) runs * 100.0 / ballsFaced);
    }

    private static boolean isBowlerWicket(String wicketType) {
        if (wicketType == null || wicketType.isBlank()) {
            return true;
        }
        String normalized = wicketType.trim()
                .toUpperCase(Locale.ROOT)
                .replace('-', '_')
                .replace(' ', '_');
        return !NON_BOWLER_WICKETS.contains(normalized);
    }

    private static double round2(double value) {
        return BigDecimal.valueOf(value)
                .setScale(2, RoundingMode.HALF_UP)
                .doubleValue();
    }

    private static final class BatterAccumulator {
        final String name;
        int runs;
        int balls;
        int fours;
        int sixes;
        boolean out;

        BatterAccumulator(String name) {
            this.name = name;
        }

        BatterStatsDto toDto() {
            return new BatterStatsDto(
                    name,
                    runs,
                    balls,
                    fours,
                    sixes,
                    calculateStrikeRate(runs, balls),
                    out
            );
        }
    }

    private static final class BowlerAccumulator {
        final String name;
        int legalBalls;
        int runsConceded;
        int wickets;

        BowlerAccumulator(String name) {
            this.name = name;
        }

        BowlerStatsDto toDto() {
            return new BowlerStatsDto(
                    name,
                    formatOvers(legalBalls),
                    runsConceded,
                    wickets,
                    calculateRunRate(runsConceded, legalBalls)
            );
        }
    }
}

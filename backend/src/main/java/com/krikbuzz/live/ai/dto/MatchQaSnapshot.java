package com.krikbuzz.live.ai.dto;

import com.krikbuzz.live.match.Ball;
import com.krikbuzz.live.match.ExtraType;
import com.krikbuzz.live.match.Match;
import com.krikbuzz.live.match.ScorecardCalculator;
import com.krikbuzz.live.match.dto.BallDto;
import com.krikbuzz.live.match.dto.BatterStatsDto;
import com.krikbuzz.live.match.dto.BowlerStatsDto;
import com.krikbuzz.live.match.dto.ScorecardDto;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

public record MatchQaSnapshot(
        String matchId,
        String title,
        String teamA,
        String teamB,
        String status,
        int currentCycle,
        int currentInnings,
        String currentOver,
        int oversPerInnings,
        ScorecardDto currentScorecard,
        List<ScorecardDto> inningsScorecards,
        int totalExtras,
        int wides,
        int noBalls,
        int byes,
        int legByes,
        int fours,
        int sixes,
        Integer targetRuns,
        Integer runsNeeded,
        Integer ballsRemaining,
        Double requiredRunRate,
        List<WicketEvent> wicketEvents,
        List<BallDto> recentBalls
) {
    private static final int SNAPSHOT_RECENT_BALLS_LIMIT = 12;

    public static MatchQaSnapshot build(
            Match match,
            List<Ball> cycleBalls,
            ScorecardCalculator scorecardCalculator
    ) {
        List<ScorecardDto> inningsScorecards = scorecardCalculator.calculateInningsScorecards(match, cycleBalls);
        ScorecardDto currentScorecard = inningsScorecards.stream()
                .filter(sc -> sc.innings() == match.getCurrentInnings())
                .findFirst()
                .orElseGet(() -> scorecardCalculator.calculate(
                        match.getId(), match.getCurrentCycle(), match.getCurrentInnings(), List.of()
                ));

        int totalExtras = 0;
        int wides = 0;
        int noBalls = 0;
        int byes = 0;
        int legByes = 0;
        int fours = 0;
        int sixes = 0;
        List<WicketEvent> wicketEvents = new ArrayList<>();

        for (Ball ball : cycleBalls) {
            if (ball.getInnings() == match.getCurrentInnings()) {
                totalExtras += ball.getExtras();
                Optional<ExtraType> extra = ExtraType.parse(ball.getExtraType());
                if (extra.isPresent()) {
                    switch (extra.get()) {
                        case WIDE -> wides += ball.getExtras();
                        case NO_BALL -> noBalls += ball.getExtras();
                        case BYE -> byes += ball.getExtras();
                        case LEG_BYE -> legByes += ball.getExtras();
                    }
                }
                if (ball.getRunsBatter() == 4) {
                    fours++;
                } else if (ball.getRunsBatter() == 6) {
                    sixes++;
                }
            }
            if (ball.isWicket()) {
                wicketEvents.add(new WicketEvent(
                        ball.getInnings(),
                        ball.getOverNumber() + "." + ball.getBallInOver(),
                        ball.getBatter(),
                        ball.getBowler(),
                        ball.getWicketType()
                ));
            }
        }

        Integer targetRuns = null;
        Integer runsNeeded = null;
        Integer ballsRemaining = null;
        Double requiredRunRate = null;
        if (match.getCurrentInnings() == 2) {
            Optional<ScorecardDto> innings1 = inningsScorecards.stream()
                    .filter(sc -> sc.innings() == 1)
                    .findFirst();
            if (innings1.isPresent()) {
                int target = innings1.get().totalRuns() + 1;
                int remaining = Math.max(0, match.getOversPerInnings() * 6 - currentScorecard.legalBalls());
                int needed = Math.max(0, target - currentScorecard.totalRuns());
                targetRuns = target;
                runsNeeded = needed;
                ballsRemaining = remaining;
                requiredRunRate = (remaining > 0 && needed > 0)
                        ? ScorecardCalculator.calculateRunRate(needed, remaining)
                        : 0.0;
            }
        }

        int fromIndex = Math.max(0, cycleBalls.size() - SNAPSHOT_RECENT_BALLS_LIMIT);
        List<BallDto> recentBalls = cycleBalls.subList(fromIndex, cycleBalls.size()).stream()
                .map(BallDto::from)
                .toList();

        return new MatchQaSnapshot(
                match.getId(),
                match.getTitle(),
                match.getTeamA(),
                match.getTeamB(),
                match.getStatus(),
                match.getCurrentCycle(),
                match.getCurrentInnings(),
                match.getCurrentOver(),
                match.getOversPerInnings(),
                currentScorecard,
                List.copyOf(inningsScorecards),
                totalExtras,
                wides,
                noBalls,
                byes,
                legByes,
                fours,
                sixes,
                targetRuns,
                runsNeeded,
                ballsRemaining,
                requiredRunRate,
                List.copyOf(wicketEvents),
                recentBalls
        );
    }

    public String toPromptContext() {
        StringBuilder sb = new StringBuilder();
        sb.append("matchId: ").append(matchId).append('\n');
        sb.append("title: ").append(title).append('\n');
        sb.append("teams: ").append(teamA).append(" vs ").append(teamB).append('\n');
        sb.append("status: ").append(status).append('\n');
        sb.append("oversPerInnings: ").append(oversPerInnings).append('\n');
        sb.append("currentInnings: ").append(currentInnings).append('\n');
        sb.append("currentOver: ").append(currentScorecard.oversDisplay()).append('\n');
        sb.append("currentScore: ").append(currentScorecard.totalRuns()).append('/').append(currentScorecard.wickets()).append('\n');
        sb.append("legalBallsInCurrentInnings: ").append(currentScorecard.legalBalls()).append('\n');
        sb.append("currentRunRate: ").append(formatRate(currentScorecard.currentRunRate())).append('\n');
        sb.append("currentInningsBoundaries: fours=").append(fours).append(", sixes=").append(sixes).append('\n');
        sb.append("currentInningsExtras: total=").append(totalExtras)
                .append(", wides=").append(wides)
                .append(", noBalls=").append(noBalls)
                .append(", byes=").append(byes)
                .append(", legByes=").append(legByes).append('\n');

        if (targetRuns != null) {
            sb.append("target: ").append(targetRuns)
                    .append(", runsNeeded: ").append(runsNeeded)
                    .append(", ballsRemaining: ").append(ballsRemaining)
                    .append(", requiredRunRate: ").append(formatRate(requiredRunRate)).append('\n');
        }

        sb.append("inningsSummaries:\n");
        for (ScorecardDto sc : inningsScorecards) {
            sb.append("  - innings ").append(sc.innings()).append(": ")
                    .append(sc.totalRuns()).append('/').append(sc.wickets())
                    .append(" in ").append(sc.oversDisplay()).append(" ov (CRR ")
                    .append(formatRate(sc.currentRunRate())).append(")\n");
        }

        sb.append("currentInningsBatting:\n");
        if (currentScorecard.battingStats().isEmpty()) {
            sb.append("  (none yet)\n");
        } else {
            for (BatterStatsDto b : currentScorecard.battingStats()) {
                sb.append("  - ").append(b.batter()).append(": ")
                        .append(b.runs()).append(" (").append(b.balls()).append("b, ")
                        .append(b.fours()).append("x4, ").append(b.sixes()).append("x6, SR ")
                        .append(formatRate(b.strikeRate())).append(", ")
                        .append(b.out() ? "out" : "not out").append(")\n");
            }
        }

        sb.append("currentInningsBowling:\n");
        if (currentScorecard.bowlingStats().isEmpty()) {
            sb.append("  (none yet)\n");
        } else {
            for (BowlerStatsDto bw : currentScorecard.bowlingStats()) {
                sb.append("  - ").append(bw.bowler()).append(": ")
                        .append(bw.overs()).append(" ov, ")
                        .append(bw.runsConceded()).append(" runs, ")
                        .append(bw.wickets()).append(" wkts (Econ ")
                        .append(formatRate(bw.economy())).append(")\n");
            }
        }

        sb.append("wickets:\n");
        if (wicketEvents.isEmpty()) {
            sb.append("  (none yet)\n");
        } else {
            for (WicketEvent w : wicketEvents) {
                sb.append("  - inn ").append(w.innings()).append(' ').append(w.overBall())
                        .append(": ").append(w.batter()).append(" dismissed by ").append(w.bowler());
                if (w.wicketType() != null && !w.wicketType().isBlank()) {
                    sb.append(" (").append(w.wicketType()).append(')');
                }
                sb.append('\n');
            }
        }

        sb.append("recentBalls:\n");
        if (recentBalls.isEmpty()) {
            sb.append("  (no deliveries bowled yet)\n");
        } else {
            for (BallDto ball : recentBalls) {
                sb.append("  - inn ").append(ball.innings()).append(' ')
                        .append(ball.overNumber()).append('.').append(ball.ballInOver())
                        .append(": ").append(ball.bowler()).append(" to ").append(ball.batter())
                        .append(", runsBatter=").append(ball.runsBatter())
                        .append(", extras=").append(ball.extras());
                if (ball.extraType() != null) {
                    sb.append(" (").append(ball.extraType()).append(')');
                }
                if (ball.isWicket()) {
                    sb.append(", WICKET");
                    if (ball.wicketType() != null && !ball.wicketType().isBlank()) {
                        sb.append('(').append(ball.wicketType()).append(')');
                    }
                }
                if (ball.commentary() != null && !ball.commentary().isBlank()) {
                    sb.append(" | ").append(ball.commentary());
                }
                sb.append('\n');
            }
        }

        return sb.toString().trim();
    }

    private static String formatRate(Double value) {
        return String.format(Locale.ROOT, "%.2f", value == null ? 0.0 : value);
    }

    public record WicketEvent(
            int innings,
            String overBall,
            String batter,
            String bowler,
            String wicketType
    ) {
    }
}

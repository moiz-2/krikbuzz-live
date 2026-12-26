package com.krikbuzz.live.ai;

import com.krikbuzz.live.match.ExtraType;
import com.krikbuzz.live.match.dto.BallDto;
import com.krikbuzz.live.match.dto.BallSavedEvent;
import com.krikbuzz.live.match.dto.ScorecardDto;
import org.springframework.stereotype.Component;

import java.util.Locale;
import java.util.Optional;

@Component
public class MockCommentaryGenerator {

    public String generate(BallSavedEvent event) {
        BallDto ball = event.ball();
        ScorecardDto scorecard = event.scorecard();
        String deliveryLabel = ball.overNumber() + "." + ball.ballInOver();
        Optional<ExtraType> extraType = ExtraType.parse(ball.extraType());

        StringBuilder sb = new StringBuilder();
        sb.append(deliveryLabel).append(" ").append(ball.bowler()).append(" to ").append(ball.batter()).append(": ");

        if (ball.isWicket()) {
            sb.append("WICKET!");
            if (ball.wicketType() != null && !ball.wicketType().isBlank()) {
                sb.append(" (").append(formatLabel(ball.wicketType())).append(")");
            }
            if (extraType.isPresent()) {
                sb.append(" off a ").append(formatExtraName(extraType.get()));
                if (ball.extras() > 0) {
                    sb.append(" (").append(ball.extras()).append(" ").append(pluralRun(ball.extras())).append(")");
                }
            }
            if (ball.runsBatter() > 0) {
                sb.append(", ").append(ball.runsBatter()).append(" ").append(pluralRun(ball.runsBatter())).append(" completed");
            }
            sb.append(". ").append(ball.batter()).append(" departs.");
        } else if (extraType.isPresent() && !extraType.get().isLegal()) {
            sb.append(formatExtraName(extraType.get()).toUpperCase(Locale.ROOT)).append("!");
            if (ball.runsBatter() > 0) {
                sb.append(" ").append(ball.batter()).append(" still scores ")
                        .append(ball.runsBatter()).append(" ").append(pluralRun(ball.runsBatter()))
                        .append(ball.runsBatter() == 6 ? " (SIX!)" : (ball.runsBatter() == 4 ? " (FOUR!)" : ""))
                        .append(", ").append(ball.totalRuns()).append(" total added.");
            } else {
                sb.append(" ").append(ball.extras()).append(" extra ")
                        .append(pluralRun(ball.extras())).append(" added; delivery to be re-bowled.");
            }
        } else if (extraType.isPresent()) {
            sb.append(ball.extras()).append(" ").append(formatExtraName(extraType.get()))
                    .append(ball.extras() == 1 ? "" : "s").append(".");
            if (ball.runsBatter() > 0) {
                sb.append(" Plus ").append(ball.runsBatter()).append(" off the bat.");
            }
        } else if (ball.runsBatter() == 6) {
            sb.append("SIX! ").append(ball.batter()).append(" launches ").append(ball.bowler())
                    .append(" over the boundary for 6 runs.");
        } else if (ball.runsBatter() == 4) {
            sb.append("FOUR! ").append(ball.batter()).append(" cracks ").append(ball.bowler())
                    .append(" to the fence for 4 runs.");
        } else if (ball.runsBatter() == 0) {
            sb.append("Dot ball. Tight line from ").append(ball.bowler()).append(", no run.");
        } else if (ball.runsBatter() == 1) {
            sb.append("1 run. ").append(ball.batter()).append(" rotates the strike.");
        } else if (ball.runsBatter() == 2) {
            sb.append("2 runs. Good running between the wickets by ").append(ball.batter()).append(".");
        } else if (ball.runsBatter() == 3) {
            sb.append("3 runs. Well placed in the gap for three.");
        } else {
            sb.append(ball.runsBatter()).append(" ").append(pluralRun(ball.runsBatter())).append(" added.");
        }

        if (scorecard != null) {
            sb.append(" Score: ")
                    .append(scorecard.totalRuns()).append("/").append(scorecard.wickets())
                    .append(" (").append(scorecard.oversDisplay()).append(" ov, CRR ")
                    .append(String.format(Locale.ROOT, "%.2f", scorecard.currentRunRate()))
                    .append(").");
        }

        if (event.matchCompleted()) {
            sb.append(" Match complete!");
        } else if (event.inningsCompleted()) {
            sb.append(" End of innings ").append(ball.innings()).append(".");
        } else if (event.overCompleted()) {
            sb.append(" End of over ").append(ball.overNumber() + 1).append(".");
        }

        return sb.toString();
    }

    private static String formatExtraName(ExtraType extraType) {
        return switch (extraType) {
            case WIDE -> "wide";
            case NO_BALL -> "no-ball";
            case BYE -> "bye";
            case LEG_BYE -> "leg-bye";
        };
    }

    private static String formatLabel(String raw) {
        return raw.trim()
                .replace('_', ' ')
                .replace('-', ' ')
                .toLowerCase(Locale.ROOT);
    }

    private static String pluralRun(int runs) {
        return runs == 1 ? "run" : "runs";
    }
}

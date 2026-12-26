package com.krikbuzz.live.ai;

import com.krikbuzz.live.ai.dto.MatchQaSnapshot;
import com.krikbuzz.live.match.dto.BallDto;
import com.krikbuzz.live.match.dto.BatterStatsDto;
import com.krikbuzz.live.match.dto.BowlerStatsDto;
import com.krikbuzz.live.match.dto.ScorecardDto;
import org.springframework.stereotype.Component;

import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Component
public class MockMatchQaResponder {

    private static final Pattern UNGROUNDED_TOPIC_PATTERN = Pattern.compile(
            "\\b(toss|weather|rain|wind|humidity|temperature|pitch|stadium|venue|ground|city|crowd|attendance|"
                    + "umpire|referee|coach|captain|man of the match|player of the match|mvp|"
                    + "career|biography|birthday|age|net worth|ranking|world cup|ipl|head to head|last match|yesterday|"
                    + "predict|prediction|forecast|odds|win probability|dls|par score|injury|injured)\\b"
    );

    private static final Pattern FUTURE_OR_SPECULATION_PATTERN = Pattern.compile(
            "\\b(who will win|will .* win|going to win|what will .* score|final score prediction)\\b"
    );

    private static final Pattern PLAYER_STATS_PATTERN = Pattern.compile(
            "\\b(?:how many runs|runs (?:has|did|by)|score of|batting stats (?:for|of)|"
                    + "how many wickets|wickets (?:has|did|by)|bowling stats (?:for|of)|economy of|strike rate of)\\s+"
                    + "([a-z][a-z.'\\-]{1,30}(?:\\s+[a-z][a-z.'\\-]{1,30})?)"
    );

    private static final String REFUSAL_PREFIX =
            "I don't have enough data in the current match snapshot to answer that. ";

    public String answer(MatchQaSnapshot snapshot, String rawQuestion) {
        String normalized = rawQuestion == null ? "" : rawQuestion.trim().toLowerCase(Locale.ROOT);
        if (normalized.isEmpty()) {
            return unavailableMessage();
        }

        if (isExplicitlyUngrounded(normalized)) {
            return unavailableMessage();
        }

        ScorecardDto sc = snapshot.currentScorecard();

        // Check specific named batter/bowler queries before generic team totals.
        Optional<String> matchedPlayerAnswer = tryAnswerNamedPlayer(snapshot, normalized);
        if (matchedPlayerAnswer.isPresent()) {
            return matchedPlayerAnswer.get();
        }

        if (mentionsUnknownPlayerStatsQuestion(snapshot, normalized)) {
            return REFUSAL_PREFIX
                    + "That player does not appear in the current match stats. "
                    + "I can only answer using the recorded match data.";
        }

        if (containsAny(normalized, "recent ball", "last ball", "latest ball", "last delivery", "recent deliver", "last over", "commentary")) {
            return answerRecentDeliveries(snapshot);
        }

        if (containsAny(normalized, "fall of wicket", "who got out", "dismiss", "wickets fell", "wicket")) {
            return answerWickets(snapshot);
        }

        if (containsAny(normalized, "extra", "wide", "no-ball", "no ball", "noball", "leg bye", "leg-bye", "bye")) {
            return answerExtras(snapshot);
        }

        if (containsAny(normalized, "boundar", "four", "six", "4s", "6s")) {
            return answerBoundaries(snapshot);
        }

        if (containsAny(normalized, "target", "chase", "chasing", "runs needed", "need to win", "balls remaining", "first innings", "innings 1")) {
            return answerTargetOrInnings1(snapshot);
        }

        if (containsAny(normalized, "required run rate", "rrr", "run rate", "crr", "scoring rate")) {
            return answerRunRate(snapshot);
        }

        if (containsAny(normalized, "top scorer", "highest scorer", "leading batter", "leading run", "most runs", "batting", "who is batting", "batter")) {
            return answerBatting(snapshot);
        }

        if (containsAny(normalized, "best bowler", "top bowler", "leading wicket", "most wickets", "bowling", "who is bowling", "bowler", "economy")) {
            return answerBowling(snapshot);
        }

        if (containsAny(normalized, "score", "how many runs", "total runs", "over", "status", "live", "playing", "teams", "summary", "match info", "innings")) {
            return answerScoreSummary(snapshot, sc);
        }

        return unavailableMessage();
    }

    private boolean isExplicitlyUngrounded(String normalized) {
        if (UNGROUNDED_TOPIC_PATTERN.matcher(normalized).find()) {
            return true;
        }
        if (FUTURE_OR_SPECULATION_PATTERN.matcher(normalized).find()) {
            return true;
        }
        // "won" without referring to an in-match target chase is outside computed stats.
        return normalized.contains("who won") && !normalized.contains("target");
    }

    private Optional<String> tryAnswerNamedPlayer(MatchQaSnapshot snapshot, String normalized) {
        boolean asksBowling = containsAny(normalized, "wicket", "bowling", "economy", "concede", "bowled");
        boolean asksBatting = containsAny(normalized, "run", "score", "four", "six", "strike rate", "ball", "bat");

        for (ScorecardDto sc : snapshot.inningsScorecards()) {
            if (asksBowling || !asksBatting) {
                for (BowlerStatsDto bw : sc.bowlingStats()) {
                    if (mentionsName(normalized, bw.bowler())) {
                        return Optional.of(String.format(
                                Locale.ROOT,
                                "%s (Innings %d bowling): %d %s for %d runs in %s overs (economy %.2f).",
                                bw.bowler(), sc.innings(), bw.wickets(),
                                bw.wickets() == 1 ? "wicket" : "wickets",
                                bw.runsConceded(), bw.overs(), bw.economy()
                        ));
                    }
                }
            }
            for (BatterStatsDto b : sc.battingStats()) {
                if (mentionsName(normalized, b.batter())) {
                    return Optional.of(String.format(
                            Locale.ROOT,
                            "%s (Innings %d batting): %d runs off %d balls (%d fours, %d sixes, SR %.2f, %s).",
                            b.batter(), sc.innings(), b.runs(), b.balls(),
                            b.fours(), b.sixes(), b.strikeRate(),
                            b.out() ? "out" : "not out"
                    ));
                }
            }
            for (BowlerStatsDto bw : sc.bowlingStats()) {
                if (mentionsName(normalized, bw.bowler())) {
                    return Optional.of(String.format(
                            Locale.ROOT,
                            "%s (Innings %d bowling): %d %s for %d runs in %s overs (economy %.2f).",
                            bw.bowler(), sc.innings(), bw.wickets(),
                            bw.wickets() == 1 ? "wicket" : "wickets",
                            bw.runsConceded(), bw.overs(), bw.economy()
                    ));
                }
            }
        }
        return Optional.empty();
    }

    private boolean mentionsUnknownPlayerStatsQuestion(MatchQaSnapshot snapshot, String normalized) {
        Matcher matcher = PLAYER_STATS_PATTERN.matcher(normalized);
        if (!matcher.find()) {
            return false;
        }
        String candidate = matcher.group(1).trim();
        if (containsAny(candidate, "this", "the", "current", "match", "team", "innings", "over", "both", "total", "scored", "fallen", "left", "remaining")) {
            return false;
        }
        if (candidate.equalsIgnoreCase(snapshot.teamA()) || candidate.equalsIgnoreCase(snapshot.teamB())) {
            return false;
        }
        // Only reached if tryAnswerNamedPlayer found no matching batter/bowler.
        return true;
    }

    private String answerScoreSummary(MatchQaSnapshot snapshot, ScorecardDto sc) {
        StringBuilder sb = new StringBuilder();
        sb.append(String.format(
                Locale.ROOT,
                "%s (%s): Innings %d — %d/%d in %s overs (CRR %.2f).",
                snapshot.title(),
                snapshot.status(),
                snapshot.currentInnings(),
                sc.totalRuns(),
                sc.wickets(),
                sc.oversDisplay(),
                sc.currentRunRate()
        ));
        if (snapshot.targetRuns() != null) {
            sb.append(String.format(
                    Locale.ROOT,
                    " Target: %d (%d needed from %d %s, RRR %.2f).",
                    snapshot.targetRuns(),
                    snapshot.runsNeeded(),
                    snapshot.ballsRemaining(),
                    snapshot.ballsRemaining() == 1 ? "ball" : "balls",
                    snapshot.requiredRunRate()
            ));
        }
        return sb.toString();
    }

    private String answerRunRate(MatchQaSnapshot snapshot) {
        ScorecardDto sc = snapshot.currentScorecard();
        String base = String.format(
                Locale.ROOT,
                "Current run rate in innings %d is %.2f (%d/%d in %s overs).",
                snapshot.currentInnings(), sc.currentRunRate(),
                sc.totalRuns(), sc.wickets(), sc.oversDisplay()
        );
        if (snapshot.targetRuns() != null) {
            return base + String.format(
                    Locale.ROOT,
                    " Required run rate is %.2f (%d runs needed from %d %s).",
                    snapshot.requiredRunRate(),
                    snapshot.runsNeeded(),
                    snapshot.ballsRemaining(),
                    snapshot.ballsRemaining() == 1 ? "ball" : "balls"
            );
        }
        return base;
    }

    private String answerTargetOrInnings1(MatchQaSnapshot snapshot) {
        if (snapshot.currentInnings() == 2 && snapshot.targetRuns() != null) {
            ScorecardDto inn1 = snapshot.inningsScorecards().stream()
                    .filter(sc -> sc.innings() == 1)
                    .findFirst()
                    .orElse(null);
            String inn1Text = inn1 != null
                    ? String.format(Locale.ROOT, "Innings 1 finished at %d/%d in %s overs. ",
                    inn1.totalRuns(), inn1.wickets(), inn1.oversDisplay())
                    : "";
            return inn1Text + String.format(
                    Locale.ROOT,
                    "Target is %d. Current score is %d/%d in %s overs (%d needed from %d %s, RRR %.2f).",
                    snapshot.targetRuns(),
                    snapshot.currentScorecard().totalRuns(),
                    snapshot.currentScorecard().wickets(),
                    snapshot.currentScorecard().oversDisplay(),
                    snapshot.runsNeeded(),
                    snapshot.ballsRemaining(),
                    snapshot.ballsRemaining() == 1 ? "ball" : "balls",
                    snapshot.requiredRunRate()
            );
        }
        ScorecardDto sc = snapshot.currentScorecard();
        return String.format(
                Locale.ROOT,
                "Innings 1 is still in progress (%d/%d in %s overs), so no target has been set yet.",
                sc.totalRuns(), sc.wickets(), sc.oversDisplay()
        );
    }

    private String answerWickets(MatchQaSnapshot snapshot) {
        ScorecardDto sc = snapshot.currentScorecard();
        if (snapshot.wicketEvents().isEmpty()) {
            return String.format(
                    Locale.ROOT,
                    "No wickets have fallen yet in the current match cycle (score %d/%d in %s overs).",
                    sc.totalRuns(), sc.wickets(), sc.oversDisplay()
            );
        }
        StringBuilder sb = new StringBuilder();
        sb.append(String.format(
                Locale.ROOT,
                "Current innings wickets: %d (%d/%d in %s overs). Dismissals: ",
                sc.wickets(), sc.totalRuns(), sc.wickets(), sc.oversDisplay()
        ));
        for (int i = 0; i < snapshot.wicketEvents().size(); i++) {
            MatchQaSnapshot.WicketEvent w = snapshot.wicketEvents().get(i);
            if (i > 0) {
                sb.append("; ");
            }
            sb.append("Inn ").append(w.innings()).append(' ').append(w.overBall()).append(' ')
                    .append(w.batter()).append(" b ").append(w.bowler());
            if (w.wicketType() != null && !w.wicketType().isBlank()) {
                sb.append(" (").append(w.wicketType()).append(')');
            }
        }
        return sb.append('.').toString();
    }

    private String answerExtras(MatchQaSnapshot snapshot) {
        return String.format(
                Locale.ROOT,
                "Extras in innings %d: %d total (%d wides, %d no-balls, %d byes, %d leg-byes).",
                snapshot.currentInnings(),
                snapshot.totalExtras(),
                snapshot.wides(),
                snapshot.noBalls(),
                snapshot.byes(),
                snapshot.legByes()
        );
    }

    private String answerBoundaries(MatchQaSnapshot snapshot) {
        int total = snapshot.fours() + snapshot.sixes();
        return String.format(
                Locale.ROOT,
                "Boundaries in innings %d: %d total (%d fours, %d sixes).",
                snapshot.currentInnings(), total, snapshot.fours(), snapshot.sixes()
        );
    }

    private String answerBatting(MatchQaSnapshot snapshot) {
        List<BatterStatsDto> batters = snapshot.currentScorecard().battingStats();
        if (batters.isEmpty()) {
            return "No batting deliveries have been recorded yet in innings " + snapshot.currentInnings() + ".";
        }
        BatterStatsDto leader = batters.stream()
                .max(Comparator.comparingInt(BatterStatsDto::runs)
                        .thenComparingDouble(BatterStatsDto::strikeRate))
                .orElse(batters.get(0));
        return String.format(
                Locale.ROOT,
                "Leading batter in innings %d: %s with %d runs off %d balls (%d fours, %d sixes, SR %.2f, %s).",
                snapshot.currentInnings(),
                leader.batter(),
                leader.runs(),
                leader.balls(),
                leader.fours(),
                leader.sixes(),
                leader.strikeRate(),
                leader.out() ? "out" : "not out"
        );
    }

    private String answerBowling(MatchQaSnapshot snapshot) {
        List<BowlerStatsDto> bowlers = snapshot.currentScorecard().bowlingStats();
        if (bowlers.isEmpty()) {
            return "No bowling deliveries have been recorded yet in innings " + snapshot.currentInnings() + ".";
        }
        BowlerStatsDto leader = bowlers.stream()
                .max(Comparator.comparingInt(BowlerStatsDto::wickets)
                        .thenComparing(Comparator.comparingDouble(BowlerStatsDto::economy).reversed()))
                .orElse(bowlers.get(0));
        return String.format(
                Locale.ROOT,
                "Top bowler in innings %d: %s with %d %s for %d runs in %s overs (economy %.2f).",
                snapshot.currentInnings(),
                leader.bowler(),
                leader.wickets(),
                leader.wickets() == 1 ? "wicket" : "wickets",
                leader.runsConceded(),
                leader.overs(),
                leader.economy()
        );
    }

    private String answerRecentDeliveries(MatchQaSnapshot snapshot) {
        List<BallDto> recent = snapshot.recentBalls();
        if (recent.isEmpty()) {
            return "No deliveries have been bowled yet in the current match cycle.";
        }
        int start = Math.max(0, recent.size() - 6);
        List<BallDto> tail = recent.subList(start, recent.size());
        StringBuilder sb = new StringBuilder();
        sb.append("Last ").append(tail.size()).append(tail.size() == 1 ? " delivery: " : " deliveries: ");
        for (int i = 0; i < tail.size(); i++) {
            BallDto b = tail.get(i);
            if (i > 0) {
                sb.append("; ");
            }
            sb.append(b.overNumber()).append('.').append(b.ballInOver()).append(' ')
                    .append(b.bowler()).append(" to ").append(b.batter()).append(" — ");
            if (b.isWicket()) {
                sb.append("WICKET");
            } else if (b.extraType() != null) {
                sb.append(b.totalRuns()).append(" (").append(b.extraType()).append(')');
            } else {
                sb.append(b.runsBatter()).append(b.runsBatter() == 1 ? " run" : " runs");
            }
        }
        return sb.append('.').toString();
    }

    private static boolean mentionsName(String normalizedQuestion, String fullName) {
        if (fullName == null || fullName.isBlank()) {
            return false;
        }
        String lowerFull = fullName.trim().toLowerCase(Locale.ROOT);
        if (containsWord(normalizedQuestion, lowerFull)) {
            return true;
        }
        String[] parts = lowerFull.split("\\s+");
        String last = parts[parts.length - 1];
        return last.length() >= 3 && containsWord(normalizedQuestion, last);
    }

    private static boolean containsWord(String text, String word) {
        return Pattern.compile("(?<![a-z0-9])" + Pattern.quote(word) + "(?![a-z0-9])")
                .matcher(text)
                .find();
    }

    private static boolean containsAny(String text, String... needles) {
        for (String needle : needles) {
            if (text.contains(needle)) {
                return true;
            }
        }
        return false;
    }

    private static String unavailableMessage() {
        return REFUSAL_PREFIX
                + "I can only answer using computed stats from this match "
                + "(score, overs, wickets, run rate, target, batting/bowling stats, extras, boundaries, recent balls, and match status).";
    }
}

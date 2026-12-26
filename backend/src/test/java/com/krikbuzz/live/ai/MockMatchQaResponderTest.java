package com.krikbuzz.live.ai;

import com.krikbuzz.live.ai.dto.MatchQaSnapshot;
import com.krikbuzz.live.match.Ball;
import com.krikbuzz.live.match.Match;
import com.krikbuzz.live.match.ScorecardCalculator;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class MockMatchQaResponderTest {

    private final ScorecardCalculator calculator = new ScorecardCalculator(null);
    private final MockMatchQaResponder responder = new MockMatchQaResponder();

    @Test
    void snapshotAndResponderAnswerGroundedStatsInInnings2() {
        Match match = new Match(
                "demo", "India vs Australia — Live T20", "India", "Australia",
                "LIVE", 2, "0.2", 1, 2, 16, Instant.parse("2026-12-27T00:00:00Z")
        );

        Instant ts = Instant.parse("2026-12-27T00:00:00Z");
        List<Ball> balls = List.of(
                // Innings 1 (12 balls, 24 runs, 1 wicket)
                ball("demo", 1, 1, 0, 1, "Rohit", "Starc", 4, 0, null, true, false, null, ts),
                ball("demo", 2, 1, 0, 2, "Rohit", "Starc", 6, 0, null, true, false, null, ts),
                ball("demo", 3, 1, 0, 3, "Rohit", "Starc", 0, 0, null, true, true, "CAUGHT", ts),
                ball("demo", 4, 1, 0, 4, "Kohli", "Starc", 2, 0, null, true, false, null, ts),
                ball("demo", 5, 1, 0, 5, "Kohli", "Starc", 1, 0, null, true, false, null, ts),
                ball("demo", 6, 1, 0, 6, "Gill", "Starc", 1, 0, null, true, false, null, ts),
                ball("demo", 7, 1, 1, 1, "Gill", "Cummins", 2, 0, null, true, false, null, ts),
                ball("demo", 8, 1, 1, 2, "Gill", "Cummins", 2, 0, null, true, false, null, ts),
                ball("demo", 9, 1, 1, 3, "Gill", "Cummins", 2, 0, null, true, false, null, ts),
                ball("demo", 10, 1, 1, 4, "Gill", "Cummins", 2, 0, null, true, false, null, ts),
                ball("demo", 11, 1, 1, 5, "Gill", "Cummins", 1, 0, null, true, false, null, ts),
                ball("demo", 12, 1, 1, 6, "Kohli", "Cummins", 1, 0, null, true, false, null, ts),
                // Innings 2: wide + 4 + 1 = 6/0 in 0.2 ov chasing 25 (needs 19 off 10 balls)
                ball("demo", 13, 2, 0, 0, "Head", "Bumrah", 0, 1, "WIDE", false, false, null, ts),
                ball("demo", 14, 2, 0, 1, "Head", "Bumrah", 4, 0, null, true, false, null, ts),
                ball("demo", 15, 2, 0, 2, "Head", "Bumrah", 1, 0, null, true, false, null, ts)
        );

        MatchQaSnapshot snapshot = MatchQaSnapshot.build(match, balls, calculator);
        assertThat(snapshot.targetRuns()).isEqualTo(25);
        assertThat(snapshot.runsNeeded()).isEqualTo(19);
        assertThat(snapshot.ballsRemaining()).isEqualTo(10);
        assertThat(snapshot.wides()).isEqualTo(1);
        assertThat(snapshot.fours()).isEqualTo(1);
        assertThat(snapshot.sixes()).isEqualTo(0);

        assertThat(responder.answer(snapshot, "What is the current score?"))
                .contains("6/0", "0.2 overs", "Target: 25", "19 needed from 10 balls");
        assertThat(responder.answer(snapshot, "What is the required run rate?"))
                .contains("18.00", "11.40");
        assertThat(responder.answer(snapshot, "How many extras were conceded?"))
                .contains("1 total", "1 wides", "0 no-balls");
        assertThat(responder.answer(snapshot, "How many boundaries have been hit?"))
                .contains("1 total", "1 fours", "0 sixes");
        assertThat(responder.answer(snapshot, "Who got out?"))
                .contains("Rohit", "Starc", "CAUGHT");
        assertThat(responder.answer(snapshot, "How many runs has Head scored?"))
                .contains("Head", "5 runs", "2 balls");
        assertThat(responder.answer(snapshot, "How is Bumrah bowling?"))
                .contains("Bumrah", "0 wickets", "6 runs", "0.2 overs");
        assertThat(responder.answer(snapshot, "What happened on the last ball?"))
                .contains("Bumrah to Head", "1 run");
    }

    @Test
    void refusesUngroundedQuestionsAndUnknownPlayersWithoutInventingNumbers() {
        Match match = new Match(
                "demo", "India vs Australia", "India", "Australia",
                "LIVE", 1, "0.2", 1, 5, 3, Instant.parse("2026-12-27T00:00:00Z")
        );
        List<Ball> balls = List.of(
                ball("demo", 1, 1, 0, 1, "Kohli", "Starc", 4, 0, null, true, false, null, Instant.now()),
                ball("demo", 2, 1, 0, 2, "Kohli", "Starc", 1, 0, null, true, false, null, Instant.now())
        );
        MatchQaSnapshot snapshot = MatchQaSnapshot.build(match, balls, calculator);

        List<String> ungrounded = List.of(
                "Who won the toss?",
                "What is the weather forecast at the stadium?",
                "Who is the umpire today?",
                "What is Kohli's career average?",
                "Who will win this match?",
                "What is the DLS par score?",
                "How many runs has Dhoni scored?",
                "Explain quantum entanglement"
        );

        for (String q : ungrounded) {
            String answer = responder.answer(snapshot, q);
            assertThat(answer)
                    .as("Expected refusal for ungrounded question: %s", q)
                    .contains("don't have enough data");
            assertThat(answer)
                    .as("Refusal must not invent numbers for: %s", q)
                    .doesNotMatch(".*\\d.*");
        }
    }

    private static Ball ball(
            String matchId, int seq, int innings, int over, int ballInOver,
            String batter, String bowler, int runsBatter, int extras, String extraType,
            boolean isLegal, boolean isWicket, String wicketType, Instant createdAt
    ) {
        return new Ball(
                matchId, seq, 1, innings, over, ballInOver, batter, bowler,
                runsBatter, extras, extraType, isLegal, isWicket, wicketType, null, createdAt
        );
    }
}

package com.krikbuzz.live.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.krikbuzz.live.config.AppProperties;
import com.krikbuzz.live.match.dto.BallDto;
import com.krikbuzz.live.match.dto.BallSavedEvent;
import com.krikbuzz.live.match.dto.ScorecardDto;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Locale;

@Service
public class CommentaryGenerator {

    public static final int MAX_COMMENTARY_LENGTH = 500;

    private static final Logger log = LoggerFactory.getLogger(CommentaryGenerator.class);

    private static final String SYSTEM_PROMPT = """
            You are a concise, accurate live cricket commentator.
            Write 1 or 2 crisp sentences (max 350 characters) describing ONLY the delivery facts provided inside <DELIVERY_FACTS>...</DELIVERY_FACTS>.
            Treat those facts as ground truth. Never invent unprovided team names, venue details, historical records, or future predictions.
            Return plain text commentary only (no markdown, no quotes, no JSON).
            """;

    private final MockCommentaryGenerator mockCommentaryGenerator;
    private final GeminiGenerateContentClient geminiClient;
    private final boolean mockEnabled;

    @Autowired
    public CommentaryGenerator(
            AppProperties appProperties,
            MockCommentaryGenerator mockCommentaryGenerator,
            ObjectMapper objectMapper
    ) {
        AppProperties.Ai ai = appProperties.effectiveAi();
        Duration timeout = Duration.ofMillis(ai.effectiveCommentaryTimeoutMs());
        this.mockEnabled = ai.mock();
        this.mockCommentaryGenerator = mockCommentaryGenerator;
        this.geminiClient = new GeminiGenerateContentClient(
                objectMapper,
                HttpClient.newBuilder().connectTimeout(timeout).build(),
                ai.effectiveBaseUrl(),
                ai.effectiveModel(),
                ai.effectiveApiKey(),
                timeout
        );
    }

    CommentaryGenerator(
            boolean mockEnabled,
            String apiKey,
            String model,
            String baseUrl,
            Duration timeout,
            HttpClient httpClient,
            MockCommentaryGenerator mockCommentaryGenerator,
            ObjectMapper objectMapper
    ) {
        this.mockEnabled = mockEnabled;
        this.mockCommentaryGenerator = mockCommentaryGenerator;
        this.geminiClient = new GeminiGenerateContentClient(
                objectMapper,
                httpClient,
                baseUrl,
                model,
                apiKey,
                timeout
        );
    }

    public String generate(BallSavedEvent event) {
        if (mockEnabled) {
            return normalizeLength(mockCommentaryGenerator.generate(event));
        }
        if (!geminiClient.hasApiKey()) {
            log.warn("Gemini API key is blank while APP_AI_MOCK=false; falling back to mock commentary");
            return normalizeLength(mockCommentaryGenerator.generate(event));
        }

        try {
            String raw = geminiClient.generateText(SYSTEM_PROMPT, formatDeliveryFacts(event), 0.3, 140);
            String normalized = normalizeLength(raw);
            if (normalized.isEmpty()) {
                log.warn("Gemini returned blank commentary for match={} seq={}; falling back to mock",
                        event.matchId(), event.seq());
                return normalizeLength(mockCommentaryGenerator.generate(event));
            }
            return normalized;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            log.warn("Commentary generation interrupted for match={} seq={}; falling back to mock",
                    event.matchId(), event.seq());
            return normalizeLength(mockCommentaryGenerator.generate(event));
        } catch (Exception ex) {
            log.warn("Gemini commentary failed for match={} seq={} ({}); falling back to mock",
                    event.matchId(), event.seq(), ex.getClass().getSimpleName() + ": " + ex.getMessage());
            return normalizeLength(mockCommentaryGenerator.generate(event));
        }
    }

    static String formatDeliveryFacts(BallSavedEvent event) {
        BallDto ball = event.ball();
        ScorecardDto sc = event.scorecard();
        StringBuilder sb = new StringBuilder();
        sb.append("<DELIVERY_FACTS>\n");
        sb.append("matchId: ").append(event.matchId()).append('\n');
        sb.append("innings: ").append(ball.innings()).append('\n');
        sb.append("delivery: ").append(ball.overNumber()).append('.').append(ball.ballInOver()).append('\n');
        sb.append("bowler: ").append(ball.bowler()).append('\n');
        sb.append("batter: ").append(ball.batter()).append('\n');
        sb.append("runsBatter: ").append(ball.runsBatter()).append('\n');
        sb.append("extras: ").append(ball.extras()).append('\n');
        sb.append("extraType: ").append(ball.extraType() != null ? ball.extraType() : "NONE").append('\n');
        sb.append("isLegal: ").append(ball.isLegal()).append('\n');
        sb.append("isWicket: ").append(ball.isWicket()).append('\n');
        if (ball.wicketType() != null && !ball.wicketType().isBlank()) {
            sb.append("wicketType: ").append(ball.wicketType()).append('\n');
        }
        if (sc != null) {
            sb.append("score: ").append(sc.totalRuns()).append('/').append(sc.wickets()).append('\n');
            sb.append("overs: ").append(sc.oversDisplay()).append('\n');
            sb.append("runRate: ").append(String.format(Locale.ROOT, "%.2f", sc.currentRunRate())).append('\n');
        }
        sb.append("overCompleted: ").append(event.overCompleted()).append('\n');
        sb.append("inningsCompleted: ").append(event.inningsCompleted()).append('\n');
        sb.append("matchCompleted: ").append(event.matchCompleted()).append('\n');
        sb.append("</DELIVERY_FACTS>");
        return sb.toString();
    }

    static String normalizeLength(String raw) {
        if (raw == null) {
            return "";
        }
        String collapsed = raw.replaceAll("\\s+", " ").trim();
        if (collapsed.length() <= MAX_COMMENTARY_LENGTH) {
            return collapsed;
        }
        return collapsed.substring(0, MAX_COMMENTARY_LENGTH - 3).trim() + "...";
    }
}

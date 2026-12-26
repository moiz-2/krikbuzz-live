package com.krikbuzz.live.prediction;

import com.krikbuzz.live.common.ApiException;
import com.krikbuzz.live.match.Ball;
import com.krikbuzz.live.match.BallRepository;
import com.krikbuzz.live.match.Match;
import com.krikbuzz.live.match.MatchRepository;
import com.krikbuzz.live.match.MatchService;
import com.krikbuzz.live.prediction.dto.CreatePredictionRequest;
import com.krikbuzz.live.prediction.dto.LeaderboardEntryDto;
import com.krikbuzz.live.prediction.dto.LeaderboardProjection;
import com.krikbuzz.live.prediction.dto.PredictionResponse;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Service
public class PredictionService {

    public static final String LOCKED_MESSAGE = "Predictions for this over are locked";
    public static final String DUPLICATE_MESSAGE = "Prediction already submitted for this over";

    private final MatchRepository matchRepository;
    private final BallRepository ballRepository;
    private final PredictionRepository predictionRepository;

    public PredictionService(
            MatchRepository matchRepository,
            BallRepository ballRepository,
            PredictionRepository predictionRepository
    ) {
        this.matchRepository = matchRepository;
        this.ballRepository = ballRepository;
        this.predictionRepository = predictionRepository;
    }

    @Transactional
    public PredictionResponse createPrediction(String matchId, UUID userId, CreatePredictionRequest request) {
        if (request == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Prediction request body is required");
        }
        Integer innings = request.innings();
        Integer over = request.over();
        if (innings == null || (innings != 1 && innings != 2)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "innings must be 1 or 2");
        }
        if (over == null || over < 0) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "over must be >= 0");
        }
        PredictionBucket bucket = PredictionBucket.parseStrict(request.bucket())
                .orElseThrow(() -> new ApiException(
                        HttpStatus.BAD_REQUEST,
                        "bucket must be one of: 0-5, 6-10, 11+"
                ));

        // Lock match row to serialize prediction placement with concurrent ball saves.
        Match match = matchRepository.findByIdForUpdate(matchId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Match not found: " + matchId));

        if (over >= match.getOversPerInnings()) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    "over must be between 0 and " + (match.getOversPerInnings() - 1)
            );
        }

        ensureOverOpen(match, innings, over);

        if (predictionRepository.existsByMatchIdAndUserIdAndInningsAndOverNumber(matchId, userId, innings, over)) {
            throw new ApiException(HttpStatus.CONFLICT, DUPLICATE_MESSAGE);
        }

        Prediction prediction = new Prediction(
                matchId,
                userId,
                match.getCurrentCycle(),
                innings,
                over,
                bucket.label(),
                Instant.now()
        );
        try {
            prediction = predictionRepository.saveAndFlush(prediction);
        } catch (DataIntegrityViolationException ex) {
            throw new ApiException(HttpStatus.CONFLICT, DUPLICATE_MESSAGE);
        }
        return PredictionResponse.from(prediction);
    }

    @Transactional(readOnly = true)
    public List<LeaderboardEntryDto> getLeaderboard(String matchId) {
        if (!matchRepository.existsById(matchId)) {
            throw new ApiException(HttpStatus.NOT_FOUND, "Match not found: " + matchId);
        }
        return toRankedEntries(predictionRepository.findLeaderboard(matchId));
    }

    @Transactional(readOnly = true)
    public List<LeaderboardEntryDto> getTopLeaderboard(String matchId, int limit) {
        return toRankedEntries(predictionRepository.findLeaderboard(matchId, PageRequest.of(0, limit)));
    }

    private void ensureOverOpen(Match match, int targetInnings, int targetOver) {
        if ("COMPLETED".equalsIgnoreCase(match.getStatus())) {
            throw new ApiException(HttpStatus.CONFLICT, LOCKED_MESSAGE);
        }
        if (targetInnings < match.getCurrentInnings()) {
            throw new ApiException(HttpStatus.CONFLICT, LOCKED_MESSAGE);
        }

        int cycle = match.getCurrentCycle();
        int maxLegalBalls = match.getOversPerInnings() * 6;
        List<Ball> cycleBalls = ballRepository.findByMatchIdAndCycleNumberOrderBySeqAsc(match.getId(), cycle);
        List<Ball> innings1Balls = filterByInnings(cycleBalls, 1);
        List<Ball> innings2Balls = filterByInnings(cycleBalls, 2);

        if (targetInnings == 1) {
            if (MatchService.isInningsOver(innings1Balls, maxLegalBalls, null)) {
                throw new ApiException(HttpStatus.CONFLICT, LOCKED_MESSAGE);
            }
        } else {
            boolean innings1Finished = match.getCurrentInnings() == 2
                    || MatchService.isInningsOver(innings1Balls, maxLegalBalls, null);
            Integer targetToBeat = innings1Finished ? sumTotalRuns(innings1Balls) : null;
            if (MatchService.isInningsOver(innings2Balls, maxLegalBalls, targetToBeat)) {
                throw new ApiException(HttpStatus.CONFLICT, LOCKED_MESSAGE);
            }
        }

        if (ballRepository.existsByMatchIdAndCycleNumberAndInningsAndOverNumberGreaterThanEqual(
                match.getId(),
                cycle,
                targetInnings,
                targetOver
        )) {
            throw new ApiException(HttpStatus.CONFLICT, LOCKED_MESSAGE);
        }
    }

    private static List<LeaderboardEntryDto> toRankedEntries(List<LeaderboardProjection> rows) {
        List<LeaderboardEntryDto> entries = new ArrayList<>(rows.size());
        for (int i = 0; i < rows.size(); i++) {
            LeaderboardProjection row = rows.get(i);
            long points = row.getPoints() != null ? row.getPoints() : 0L;
            long correct = row.getCorrectPredictions() != null ? row.getCorrectPredictions() : 0L;
            entries.add(new LeaderboardEntryDto(i + 1, row.getUserId(), row.getName(), points, correct));
        }
        return entries;
    }

    private static List<Ball> filterByInnings(List<Ball> balls, int innings) {
        return balls.stream()
                .filter(ball -> ball.getInnings() == innings)
                .toList();
    }

    private static int sumTotalRuns(List<Ball> balls) {
        int total = 0;
        for (Ball ball : balls) {
            total += ball.getTotalRuns();
        }
        return total;
    }
}

package com.krikbuzz.live.match;

import com.krikbuzz.live.common.ApiException;
import com.krikbuzz.live.match.dto.BallDto;
import com.krikbuzz.live.match.dto.BallSavedEvent;
import com.krikbuzz.live.match.dto.BallsResponse;
import com.krikbuzz.live.match.dto.DeliveryCommand;
import com.krikbuzz.live.match.dto.MatchSummaryDto;
import com.krikbuzz.live.match.dto.ScorecardDto;
import com.krikbuzz.live.match.dto.SimulateDeliveryRequest;
import com.krikbuzz.live.match.dto.SimulateDeliveryResponse;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

@Service
public class MatchService {

    public static final String DEMO_MATCH_ID = "demo";
    private static final int MAX_WICKETS = 10;

    private final MatchRepository matchRepository;
    private final BallRepository ballRepository;
    private final ScorecardCalculator scorecardCalculator;
    private final DemoDeliveryGenerator deliveryGenerator;
    private final ApplicationEventPublisher eventPublisher;

    public MatchService(
            MatchRepository matchRepository,
            BallRepository ballRepository,
            ScorecardCalculator scorecardCalculator,
            DemoDeliveryGenerator deliveryGenerator,
            ApplicationEventPublisher eventPublisher
    ) {
        this.matchRepository = matchRepository;
        this.ballRepository = ballRepository;
        this.scorecardCalculator = scorecardCalculator;
        this.deliveryGenerator = deliveryGenerator;
        this.eventPublisher = eventPublisher;
    }

    @Transactional(readOnly = true)
    public List<MatchSummaryDto> getMatches() {
        List<Match> matches = new ArrayList<>(matchRepository.findAllByOrderByCreatedAtAsc());
        matches.sort(Comparator.comparing((Match m) -> !DEMO_MATCH_ID.equals(m.getId())));
        return matches.stream()
                .map(this::toSummary)
                .toList();
    }

    @Transactional(readOnly = true)
    public MatchSummaryDto getMatch(String matchId) {
        Match match = matchRepository.findById(matchId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Match not found: " + matchId));
        return toSummary(match);
    }

    @Transactional(readOnly = true)
    public BallsResponse getBalls(String matchId, Integer since, Integer afterSeq) {
        if (since != null && since < 0) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "since must be >= 0");
        }
        if (afterSeq != null && afterSeq < 0) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "afterSeq must be >= 0");
        }
        if (since != null && afterSeq != null && !since.equals(afterSeq)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "since and afterSeq must match when both are provided");
        }

        Match match = matchRepository.findById(matchId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Match not found: " + matchId));

        List<Ball> balls;
        if (afterSeq != null) {
            // Explicit replay cursor: stream every ball with seq > afterSeq across cycles in order.
            balls = ballRepository.findByMatchIdAndSeqGreaterThanOrderBySeqAsc(matchId, afterSeq);
        } else if (since != null && since > 0) {
            // Catch-up cursor per AGENTS.md: never drop balls across a cycle boundary.
            balls = ballRepository.findByMatchIdAndSeqGreaterThanOrderBySeqAsc(matchId, since);
        } else {
            // Default view: current cycle only so demo restarts show a clean ball timeline.
            balls = ballRepository.findByMatchIdAndCycleNumberAndSeqGreaterThanOrderBySeqAsc(
                    matchId, match.getCurrentCycle(), 0
            );
        }

        return new BallsResponse(balls.stream().map(BallDto::from).toList());
    }

    @Transactional
    public BallSavedEvent recordBall(String matchId, DeliveryCommand command) {
        Match match = lockMatch(matchId);
        TargetInningsState target = resolveTargetState(match);
        return saveBallLocked(match, target, command);
    }

    @Transactional
    public SimulateDeliveryResponse simulateDelivery(String matchId, SimulateDeliveryRequest request) {
        Match match = lockMatch(matchId);
        TargetInningsState target = resolveTargetState(match);

        DeliveryCommand command;
        if (request == null || request.isEmpty()) {
            command = deliveryGenerator.nextDelivery(match, target.innings(), target.inningsBalls());
        } else {
            command = toDeliveryCommand(match, target, request);
        }

        BallSavedEvent event = saveBallLocked(match, target, command);
        return new SimulateDeliveryResponse("ok", matchId, event.ball(), event.scorecard());
    }

    private Match lockMatch(String matchId) {
        return matchRepository.findByIdForUpdate(matchId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Match not found: " + matchId));
    }

    private TargetInningsState resolveTargetState(Match match) {
        int cycle = match.getCurrentCycle();
        int innings = match.getCurrentInnings();
        int maxLegalBalls = match.getOversPerInnings() * 6;

        List<Ball> cycleBalls = ballRepository.findByMatchIdAndCycleNumberOrderBySeqAsc(match.getId(), cycle);
        List<Ball> innings1Balls = filterByInnings(cycleBalls, 1);
        List<Ball> innings2Balls = filterByInnings(cycleBalls, 2);

        if (innings == 1) {
            if (isInningsOver(innings1Balls, maxLegalBalls, null)) {
                return new TargetInningsState(cycle, 2, new ArrayList<>(innings2Balls), totalRuns(innings1Balls));
            }
            return new TargetInningsState(cycle, 1, new ArrayList<>(innings1Balls), null);
        }

        Integer innings1Total = totalRuns(innings1Balls);
        if (isInningsOver(innings2Balls, maxLegalBalls, innings1Total)) {
            return new TargetInningsState(cycle + 1, 1, new ArrayList<>(), null);
        }
        return new TargetInningsState(cycle, 2, new ArrayList<>(innings2Balls), innings1Total);
    }

    private BallSavedEvent saveBallLocked(Match match, TargetInningsState target, DeliveryCommand rawCommand) {
        NormalizedDelivery delivery = normalizeAndValidate(rawCommand);

        int prevLegalBalls = countLegalBalls(target.inningsBalls());
        int prevWickets = countWickets(target.inningsBalls());
        int prevRuns = totalRuns(target.inningsBalls());

        int overNumber = prevLegalBalls / 6;
        int ballInOver = delivery.isLegal() ? (prevLegalBalls % 6) + 1 : (prevLegalBalls % 6);
        int newLegalBalls = delivery.isLegal() ? prevLegalBalls + 1 : prevLegalBalls;

        int nextSeq = Math.max(match.getNextSeq(), ballRepository.findMaxSeqByMatchId(match.getId()) + 1);

        Ball ball = new Ball(
                match.getId(),
                nextSeq,
                target.cycleNumber(),
                target.innings(),
                overNumber,
                ballInOver,
                delivery.batter(),
                delivery.bowler(),
                delivery.runsBatter(),
                delivery.extras(),
                delivery.extraType(),
                delivery.isLegal(),
                delivery.isWicket(),
                delivery.wicketType(),
                delivery.commentary(),
                Instant.now()
        );
        ball = ballRepository.saveAndFlush(ball);

        String currentOver = ScorecardCalculator.formatOvers(newLegalBalls);
        match.setCurrentCycle(target.cycleNumber());
        match.setCurrentInnings(target.innings());
        match.setCurrentOver(currentOver);
        match.setNextSeq(nextSeq + 1);
        match.setStatus("LIVE");
        matchRepository.saveAndFlush(match);

        List<Ball> updatedInningsBalls = target.inningsBalls();
        updatedInningsBalls.add(ball);
        ScorecardDto scorecard = scorecardCalculator.calculate(
                match.getId(),
                target.cycleNumber(),
                target.innings(),
                updatedInningsBalls
        );

        int maxLegalBalls = match.getOversPerInnings() * 6;
        int newTotalRuns = prevRuns + ball.getTotalRuns();
        int newWickets = prevWickets + (ball.isWicket() ? 1 : 0);
        boolean chaseAchieved = target.innings() == 2
                && target.innings1Runs() != null
                && newTotalRuns > target.innings1Runs();

        boolean overCompleted = delivery.isLegal() && newLegalBalls % 6 == 0;
        boolean inningsCompleted = newLegalBalls >= maxLegalBalls || newWickets >= MAX_WICKETS || chaseAchieved;
        boolean matchCompleted = target.innings() == 2 && inningsCompleted;

        BallSavedEvent event = new BallSavedEvent(
                match.getId(),
                target.cycleNumber(),
                nextSeq,
                BallDto.from(ball),
                scorecard,
                overCompleted,
                inningsCompleted,
                matchCompleted
        );
        publishAfterCommit(event);
        return event;
    }

    private DeliveryCommand toDeliveryCommand(
            Match match,
            TargetInningsState target,
            SimulateDeliveryRequest request
    ) {
        if (!ExtraType.isValidOrBlank(request.extraType())) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Invalid extraType: " + request.extraType());
        }
        Optional<ExtraType> parsedExtra = ExtraType.parse(request.extraType());

        String batter = request.batter();
        String bowler = request.bowler();
        if (batter == null || batter.isBlank() || bowler == null || bowler.isBlank()) {
            DemoDeliveryGenerator.CreaseState crease = deliveryGenerator.reconstructCreaseState(
                    match, target.innings(), target.inningsBalls()
            );
            if (batter == null || batter.isBlank()) {
                batter = crease.striker();
            }
            if (bowler == null || bowler.isBlank()) {
                bowler = crease.bowler();
            }
        }

        int runsBatter = request.runsBatter() != null ? request.runsBatter() : 0;
        int extras;
        if (request.extras() != null) {
            extras = request.extras();
        } else if (parsedExtra.isPresent() && (parsedExtra.get() == ExtraType.WIDE || parsedExtra.get() == ExtraType.NO_BALL)) {
            extras = 1;
        } else {
            extras = 0;
        }

        boolean isWicket = Boolean.TRUE.equals(request.isWicket());
        String canonicalExtra = parsedExtra.map(Enum::name).orElse(null);
        return new DeliveryCommand(
                batter,
                bowler,
                runsBatter,
                extras,
                canonicalExtra,
                request.isLegal(),
                isWicket,
                request.wicketType(),
                request.commentary()
        );
    }

    private NormalizedDelivery normalizeAndValidate(DeliveryCommand command) {
        if (command == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Delivery payload is required");
        }
        if (command.batter() == null || command.batter().isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "batter is required");
        }
        if (command.bowler() == null || command.bowler().isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "bowler is required");
        }
        if (command.runsBatter() < 0) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "runsBatter must be >= 0");
        }
        if (command.extras() < 0) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "extras must be >= 0");
        }
        if (!ExtraType.isValidOrBlank(command.extraType())) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Invalid extraType: " + command.extraType());
        }

        Optional<ExtraType> parsedExtra = ExtraType.parse(command.extraType());
        boolean isLegal;
        if (parsedExtra.isPresent()) {
            boolean expectedLegal = parsedExtra.get().isLegal();
            if (command.isLegal() != null && command.isLegal() != expectedLegal) {
                throw new ApiException(
                        HttpStatus.BAD_REQUEST,
                        "isLegal must be " + expectedLegal + " for extraType " + parsedExtra.get().name()
                );
            }
            isLegal = expectedLegal;
        } else {
            isLegal = command.isLegal() == null || command.isLegal();
        }

        String wicketType = (command.isWicket() && command.wicketType() != null && !command.wicketType().isBlank())
                ? command.wicketType().trim()
                : null;
        String commentary = (command.commentary() != null && !command.commentary().isBlank())
                ? command.commentary().trim()
                : null;

        return new NormalizedDelivery(
                command.batter().trim(),
                command.bowler().trim(),
                command.runsBatter(),
                command.extras(),
                parsedExtra.map(Enum::name).orElse(null),
                isLegal,
                command.isWicket(),
                wicketType,
                commentary
        );
    }

    private void publishAfterCommit(BallSavedEvent event) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    eventPublisher.publishEvent(event);
                }
            });
        } else {
            eventPublisher.publishEvent(event);
        }
    }

    private MatchSummaryDto toSummary(Match match) {
        List<Ball> cycleBalls = ballRepository.findByMatchIdAndCycleNumberOrderBySeqAsc(
                match.getId(), match.getCurrentCycle()
        );
        List<ScorecardDto> inningsScorecards = scorecardCalculator.calculateInningsScorecards(match, cycleBalls);
        ScorecardDto currentScorecard = inningsScorecards.stream()
                .filter(sc -> sc.innings() == match.getCurrentInnings())
                .findFirst()
                .orElseGet(() -> scorecardCalculator.calculate(
                        match.getId(), match.getCurrentCycle(), match.getCurrentInnings(), List.of()
                ));
        int lastSeq = ballRepository.findMaxSeqByMatchId(match.getId());

        return new MatchSummaryDto(
                match.getId(),
                match.getTitle(),
                match.getTeamA(),
                match.getTeamB(),
                match.getStatus(),
                match.getCurrentInnings(),
                match.getCurrentOver(),
                match.getCurrentCycle(),
                match.getOversPerInnings(),
                lastSeq,
                currentScorecard,
                inningsScorecards
        );
    }

    private static boolean isInningsOver(List<Ball> inningsBalls, int maxLegalBalls, Integer targetToBeat) {
        if (countLegalBalls(inningsBalls) >= maxLegalBalls) {
            return true;
        }
        if (countWickets(inningsBalls) >= MAX_WICKETS) {
            return true;
        }
        return targetToBeat != null && totalRuns(inningsBalls) > targetToBeat;
    }

    private static List<Ball> filterByInnings(List<Ball> balls, int innings) {
        return balls.stream()
                .filter(ball -> ball.getInnings() == innings)
                .toList();
    }

    private static int countLegalBalls(List<Ball> balls) {
        int count = 0;
        for (Ball ball : balls) {
            if (ball.isLegal()) {
                count++;
            }
        }
        return count;
    }

    private static int countWickets(List<Ball> balls) {
        int count = 0;
        for (Ball ball : balls) {
            if (ball.isWicket()) {
                count++;
            }
        }
        return count;
    }

    private static int totalRuns(List<Ball> balls) {
        int sum = 0;
        for (Ball ball : balls) {
            sum += ball.getTotalRuns();
        }
        return sum;
    }

    private record TargetInningsState(
            int cycleNumber,
            int innings,
            List<Ball> inningsBalls,
            Integer innings1Runs
    ) {
    }

    private record NormalizedDelivery(
            String batter,
            String bowler,
            int runsBatter,
            int extras,
            String extraType,
            boolean isLegal,
            boolean isWicket,
            String wicketType,
            String commentary
    ) {
    }
}

package com.krikbuzz.live.ai;

import com.krikbuzz.live.ai.dto.CommentaryRealtimeMessage;
import com.krikbuzz.live.match.BallRepository;
import com.krikbuzz.live.match.dto.BallDto;
import com.krikbuzz.live.match.dto.BallSavedEvent;
import com.krikbuzz.live.realtime.MatchEventBridge;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;

@Service
public class BallCommentaryService {

    private static final Logger log = LoggerFactory.getLogger(BallCommentaryService.class);

    private final CommentaryGenerator commentaryGenerator;
    private final BallRepository ballRepository;
    private final TransactionTemplate requiresNewTx;
    private final ObjectProvider<MatchEventBridge> matchEventBridgeProvider;

    public BallCommentaryService(
            CommentaryGenerator commentaryGenerator,
            BallRepository ballRepository,
            PlatformTransactionManager transactionManager,
            ObjectProvider<MatchEventBridge> matchEventBridgeProvider
    ) {
        this.commentaryGenerator = commentaryGenerator;
        this.ballRepository = ballRepository;
        this.requiresNewTx = new TransactionTemplate(transactionManager);
        this.requiresNewTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.matchEventBridgeProvider = matchEventBridgeProvider;
    }

    // Intentionally NOT annotated with @Transactional: AI commentary generation MUST run outside any DB transaction.
    public void generateAndPersist(BallSavedEvent event) {
        if (shouldSkip(event)) {
            return;
        }
        BallDto ball = event.ball();

        String commentary;
        try {
            commentary = CommentaryGenerator.normalizeLength(commentaryGenerator.generate(event));
        } catch (Exception ex) {
            log.warn("Async commentary generation failed for match={} seq={} ballId={}: {}",
                    event.matchId(), event.seq(), ball.id(), ex.getMessage());
            return;
        }
        if (commentary.isEmpty()) {
            return;
        }

        try {
            Integer updated = requiresNewTx.execute(status -> {
                int rows = ballRepository.updateCommentaryIfBlankInCurrentCycle(
                        ball.id(),
                        event.matchId(),
                        event.cycleNumber(),
                        commentary
                );
                if (rows == 1) {
                    CommentaryRealtimeMessage message = CommentaryRealtimeMessage.of(
                            event.matchId(),
                            ball.id(),
                            ball.seq(),
                            event.cycleNumber(),
                            ball.innings(),
                            ball.overNumber(),
                            ball.ballInOver(),
                            commentary,
                            Instant.now()
                    );
                    publishAfterCommit(event.matchId(), ball.seq(), message);
                }
                return rows;
            });

            if (updated == null || updated == 0) {
                log.debug("Skipped commentary update for match={} cycle={} seq={} (already populated or cycle reset)",
                        event.matchId(), event.cycleNumber(), ball.seq());
            }
        } catch (Exception ex) {
            log.error("Failed to persist commentary for match={} cycle={} seq={} ballId={}",
                    event.matchId(), event.cycleNumber(), ball.seq(), ball.id(), ex);
        }
    }

    static boolean shouldSkip(BallSavedEvent event) {
        if (event == null || event.ball() == null || event.ball().id() == null) {
            return true;
        }
        String existing = event.ball().commentary();
        return existing != null && !existing.isBlank();
    }

    private void publishAfterCommit(String matchId, int ballSeq, CommentaryRealtimeMessage message) {
        Runnable publishTask = () -> {
            try {
                MatchEventBridge bridge = matchEventBridgeProvider.getIfAvailable();
                if (bridge != null) {
                    bridge.publishEvent(matchId, message);
                }
            } catch (Exception ex) {
                log.error("Failed to publish commentary event for match={} seq={}", matchId, ballSeq, ex);
            }
        };

        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    publishTask.run();
                }
            });
        } else {
            publishTask.run();
        }
    }
}

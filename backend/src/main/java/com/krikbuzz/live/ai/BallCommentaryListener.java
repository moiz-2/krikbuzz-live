package com.krikbuzz.live.ai;

import com.krikbuzz.live.config.AppProperties;
import com.krikbuzz.live.match.dto.BallSavedEvent;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;

@Component
@ConditionalOnProperty(name = "app.ai.commentary-enabled", havingValue = "true", matchIfMissing = true)
public class BallCommentaryListener {

    private static final Logger log = LoggerFactory.getLogger(BallCommentaryListener.class);

    private final BallCommentaryService commentaryService;
    private final boolean asyncEnabled;
    private final ExecutorService executorService;
    private final boolean ownsExecutor;

    @Autowired
    public BallCommentaryListener(
            BallCommentaryService commentaryService,
            AppProperties appProperties
    ) {
        this(
                commentaryService,
                appProperties.effectiveAi().isCommentaryAsync(),
                Executors.newVirtualThreadPerTaskExecutor(),
                true
        );
    }

    BallCommentaryListener(
            BallCommentaryService commentaryService,
            boolean asyncEnabled,
            ExecutorService executorService,
            boolean ownsExecutor
    ) {
        this.commentaryService = commentaryService;
        this.asyncEnabled = asyncEnabled;
        this.executorService = executorService;
        this.ownsExecutor = ownsExecutor;
    }

    // MatchService emits BallSavedEvent inside TransactionSynchronization.afterCommit(),
    // where TransactionSynchronizationManager.isActualTransactionActive() can still be true until cleanup.
    // MatchEventBridge and PredictionScoringListener likewise use @EventListener directly here.
    @EventListener
    public void onBallSaved(BallSavedEvent event) {
        if (BallCommentaryService.shouldSkip(event)) {
            return;
        }
        dispatch(event);
    }

    private void dispatch(BallSavedEvent event) {
        if (!asyncEnabled) {
            safeGenerate(event);
            return;
        }
        try {
            executorService.execute(() -> safeGenerate(event));
        } catch (RejectedExecutionException ex) {
            log.debug("Skipped async commentary task for match={} seq={} during shutdown",
                    event.matchId(), event.seq());
        }
    }

    private void safeGenerate(BallSavedEvent event) {
        try {
            commentaryService.generateAndPersist(event);
        } catch (Exception ex) {
            log.error("Unexpected error during async commentary execution for match={} seq={}",
                    event.matchId(), event.seq(), ex);
        }
    }

    @PreDestroy
    public void shutdown() {
        if (ownsExecutor && executorService != null) {
            executorService.shutdownNow();
        }
    }
}

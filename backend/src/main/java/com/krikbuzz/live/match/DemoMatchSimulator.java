package com.krikbuzz.live.match;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@EnableScheduling
@ConditionalOnProperty(name = "app.simulator.enabled", havingValue = "true", matchIfMissing = true)
public class DemoMatchSimulator {

    private static final Logger log = LoggerFactory.getLogger(DemoMatchSimulator.class);

    private final MatchService matchService;

    public DemoMatchSimulator(MatchService matchService) {
        this.matchService = matchService;
    }

    @Scheduled(
            fixedRateString = "${app.simulator.rate-ms:3000}",
            initialDelayString = "${app.simulator.rate-ms:3000}"
    )
    public void bowlNextDemoDelivery() {
        try {
            matchService.simulateDelivery(MatchService.DEMO_MATCH_ID, null);
        } catch (Exception ex) {
            log.error("Demo match simulator tick failed", ex);
        }
    }
}

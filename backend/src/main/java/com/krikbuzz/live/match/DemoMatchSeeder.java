package com.krikbuzz.live.match;

import com.krikbuzz.live.config.AppProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;

@Component
public class DemoMatchSeeder implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(DemoMatchSeeder.class);
    private static final int DEFAULT_DEMO_OVERS = 5;

    private final MatchRepository matchRepository;
    private final AppProperties appProperties;

    public DemoMatchSeeder(MatchRepository matchRepository, AppProperties appProperties) {
        this.matchRepository = matchRepository;
        this.appProperties = appProperties;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        if (matchRepository.existsById(MatchService.DEMO_MATCH_ID)) {
            return;
        }

        int oversPerInnings = DEFAULT_DEMO_OVERS;
        if (appProperties.simulator() != null && appProperties.simulator().demoOversPerInnings() > 0) {
            oversPerInnings = appProperties.simulator().demoOversPerInnings();
        }

        Match demo = new Match(
                MatchService.DEMO_MATCH_ID,
                "India vs Australia — Live T20",
                "India",
                "Australia",
                "LIVE",
                1,
                "0.0",
                1,
                oversPerInnings,
                1,
                Instant.now()
        );
        try {
            matchRepository.saveAndFlush(demo);
            log.info("Seeded demo match '{}' ({} overs/innings)", demo.getId(), oversPerInnings);
        } catch (DataIntegrityViolationException ex) {
            log.debug("Demo match '{}' was seeded concurrently", demo.getId());
        }
    }
}

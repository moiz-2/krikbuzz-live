package com.krikbuzz.live.auth;

import com.krikbuzz.live.config.AppProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.UUID;

@Component
public class AdminUserSeeder implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(AdminUserSeeder.class);

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final AppProperties appProperties;

    public AdminUserSeeder(
            UserRepository userRepository,
            PasswordEncoder passwordEncoder,
            AppProperties appProperties
    ) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.appProperties = appProperties;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        AppProperties.Admin admin = appProperties.admin();
        String rawEmail = admin != null ? admin.email() : null;
        String rawPassword = admin != null ? admin.password() : null;
        boolean emailBlank = rawEmail == null || rawEmail.isBlank();
        boolean passwordBlank = rawPassword == null || rawPassword.isBlank();

        if (emailBlank && passwordBlank) {
            log.warn("ADMIN_EMAIL and ADMIN_PASSWORD are not set; skipping admin user seeding");
            return;
        }
        if (emailBlank || passwordBlank) {
            throw new IllegalStateException("Both ADMIN_EMAIL and ADMIN_PASSWORD must be configured");
        }

        String normalizedEmail = AuthService.normalizeEmail(rawEmail);
        var existing = userRepository.findByEmail(normalizedEmail);
        if (existing.isPresent()) {
            if (existing.get().getRole() != Role.ADMIN) {
                log.warn("User with ADMIN_EMAIL {} already exists with role {}; refusing to escalate",
                        normalizedEmail, existing.get().getRole());
            }
            return;
        }

        String displayName = (admin.name() == null || admin.name().isBlank()) ? "Admin" : admin.name().trim();
        User adminUser = new User(
                UUID.randomUUID(),
                normalizedEmail,
                passwordEncoder.encode(rawPassword),
                displayName,
                Role.ADMIN,
                Instant.now()
        );
        userRepository.save(adminUser);
        log.info("Seeded ADMIN user {}", normalizedEmail);
    }
}

package com.krikbuzz.live.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "app")
public record AppProperties(
        Ai ai,
        Jwt jwt,
        Admin admin,
        Simulator simulator
) {
    public record Ai(boolean mock, String geminiApiKey) {}

    public record Jwt(String secret, long expirationMs) {}

    public record Admin(String email, String password, String name) {}

    public record Simulator(boolean enabled, long rateMs, int demoOversPerInnings) {}
}

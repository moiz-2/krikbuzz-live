package com.krikbuzz.live.match;

import java.util.Locale;
import java.util.Optional;

public enum ExtraType {
    WIDE(false, true),
    NO_BALL(false, true),
    BYE(true, false),
    LEG_BYE(true, false);

    private final boolean legal;
    private final boolean chargesBowler;

    ExtraType(boolean legal, boolean chargesBowler) {
        this.legal = legal;
        this.chargesBowler = chargesBowler;
    }

    public boolean isLegal() {
        return legal;
    }

    public boolean chargesBowler() {
        return chargesBowler;
    }

    public static Optional<ExtraType> parse(String raw) {
        if (raw == null || raw.isBlank()) {
            return Optional.empty();
        }
        String normalized = raw.trim()
                .toUpperCase(Locale.ROOT)
                .replace('-', '_')
                .replace(' ', '_');
        return switch (normalized) {
            case "WIDE", "WD" -> Optional.of(WIDE);
            case "NO_BALL", "NOBALL", "NB" -> Optional.of(NO_BALL);
            case "BYE", "B" -> Optional.of(BYE);
            case "LEG_BYE", "LEGBYE", "LB" -> Optional.of(LEG_BYE);
            default -> Optional.empty();
        };
    }

    public static boolean isValidOrBlank(String raw) {
        return raw == null || raw.isBlank() || parse(raw).isPresent();
    }
}

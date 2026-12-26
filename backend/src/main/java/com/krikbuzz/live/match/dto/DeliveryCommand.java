package com.krikbuzz.live.match.dto;

public record DeliveryCommand(
        String batter,
        String bowler,
        int runsBatter,
        int extras,
        String extraType,
        Boolean isLegal,
        boolean isWicket,
        String wicketType,
        String commentary
) {
}

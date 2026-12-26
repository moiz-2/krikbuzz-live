package com.krikbuzz.live.match.dto;

import jakarta.validation.constraints.Min;

public record SimulateDeliveryRequest(
        String batter,
        String bowler,
        @Min(0) Integer runsBatter,
        @Min(0) Integer extras,
        String extraType,
        Boolean isLegal,
        Boolean isWicket,
        String wicketType,
        String commentary
) {
    public boolean isEmpty() {
        return batter == null
                && bowler == null
                && runsBatter == null
                && extras == null
                && extraType == null
                && isLegal == null
                && isWicket == null
                && wicketType == null
                && commentary == null;
    }
}

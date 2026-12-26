package com.krikbuzz.live.realtime;

import org.springframework.web.socket.TextMessage;

public record RealtimeMessageEnvelope(
        String matchId,
        String type,
        Integer seq,
        String payloadJson,
        TextMessage textMessage
) {
    public static RealtimeMessageEnvelope of(String matchId, String type, Integer seq, String payloadJson) {
        return new RealtimeMessageEnvelope(matchId, type, seq, payloadJson, new TextMessage(payloadJson));
    }
}

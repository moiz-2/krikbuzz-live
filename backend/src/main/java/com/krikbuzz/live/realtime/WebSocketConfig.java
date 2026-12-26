package com.krikbuzz.live.realtime;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;

@Configuration
@EnableWebSocket
public class WebSocketConfig implements WebSocketConfigurer {

    public static final String WS_PATH = "/ws";

    private final MatchWebSocketHandler matchWebSocketHandler;
    private final MatchHandshakeInterceptor matchHandshakeInterceptor;

    public WebSocketConfig(
            MatchWebSocketHandler matchWebSocketHandler,
            MatchHandshakeInterceptor matchHandshakeInterceptor
    ) {
        this.matchWebSocketHandler = matchWebSocketHandler;
        this.matchHandshakeInterceptor = matchHandshakeInterceptor;
    }

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        registry.addHandler(matchWebSocketHandler, WS_PATH)
                .addInterceptors(matchHandshakeInterceptor)
                .setAllowedOrigins("*");
    }
}

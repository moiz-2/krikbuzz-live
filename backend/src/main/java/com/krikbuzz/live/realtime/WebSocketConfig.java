package com.krikbuzz.live.realtime;

import com.krikbuzz.live.config.AppProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;

import java.util.List;

@Configuration
@EnableWebSocket
public class WebSocketConfig implements WebSocketConfigurer {

    public static final String WS_PATH = "/ws";

    private final MatchWebSocketHandler matchWebSocketHandler;
    private final MatchHandshakeInterceptor matchHandshakeInterceptor;
    private final AppProperties appProperties;

    public WebSocketConfig(
            MatchWebSocketHandler matchWebSocketHandler,
            MatchHandshakeInterceptor matchHandshakeInterceptor,
            AppProperties appProperties
    ) {
        this.matchWebSocketHandler = matchWebSocketHandler;
        this.matchHandshakeInterceptor = matchHandshakeInterceptor;
        this.appProperties = appProperties;
    }

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        List<String> allowedOrigins = appProperties.effectiveCors().effectiveAllowedOrigins();
        registry.addHandler(matchWebSocketHandler, WS_PATH)
                .addInterceptors(matchHandshakeInterceptor)
                .setAllowedOriginPatterns(allowedOrigins.toArray(String[]::new));
    }
}

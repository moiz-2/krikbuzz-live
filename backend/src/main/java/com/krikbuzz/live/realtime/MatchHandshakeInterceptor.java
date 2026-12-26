package com.krikbuzz.live.realtime;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.krikbuzz.live.auth.JwtService;
import com.krikbuzz.live.match.MatchRepository;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.http.server.ServletServerHttpRequest;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.server.HandshakeInterceptor;

import java.io.IOException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Optional;

@Component
public class MatchHandshakeInterceptor implements HandshakeInterceptor {

    public static final String ATTR_MATCH_ID = "krikbuzz.matchId";
    public static final String ATTR_SINCE = "krikbuzz.since";
    public static final String ATTR_USER_PRINCIPAL = "krikbuzz.userPrincipal";

    private static final String BEARER_PREFIX = "Bearer ";

    private final MatchRepository matchRepository;
    private final JwtService jwtService;
    private final ObjectMapper objectMapper;

    public MatchHandshakeInterceptor(
            MatchRepository matchRepository,
            JwtService jwtService,
            ObjectMapper objectMapper
    ) {
        this.matchRepository = matchRepository;
        this.jwtService = jwtService;
        this.objectMapper = objectMapper;
    }

    @Override
    public boolean beforeHandshake(
            ServerHttpRequest request,
            ServerHttpResponse response,
            WebSocketHandler wsHandler,
            Map<String, Object> attributes
    ) {
        MultiValueMap<String, String> queryParams;
        try {
            queryParams = parseQueryParams(request);
        } catch (IllegalArgumentException ex) {
            reject(response, HttpStatus.BAD_REQUEST, "Malformed query parameter encoding");
            return false;
        }

        String rawMatchId = queryParams.getFirst("matchId");
        if (rawMatchId == null || rawMatchId.isBlank()) {
            reject(response, HttpStatus.BAD_REQUEST, "matchId query parameter is required");
            return false;
        }
        String matchId = rawMatchId.trim();
        if (!matchRepository.existsById(matchId)) {
            reject(response, HttpStatus.NOT_FOUND, "Match not found: " + matchId);
            return false;
        }

        Integer since = null;
        if (queryParams.containsKey("since")) {
            String rawSince = queryParams.getFirst("since");
            if (rawSince == null || rawSince.isBlank()) {
                reject(response, HttpStatus.BAD_REQUEST, "since must be a non-negative integer");
                return false;
            }
            try {
                int parsed = Integer.parseInt(rawSince.trim());
                if (parsed < 0) {
                    reject(response, HttpStatus.BAD_REQUEST, "since must be >= 0");
                    return false;
                }
                since = parsed;
            } catch (NumberFormatException ex) {
                reject(response, HttpStatus.BAD_REQUEST, "since must be a non-negative integer");
                return false;
            }
        }

        attributes.put(ATTR_MATCH_ID, matchId);
        if (since != null) {
            attributes.put(ATTR_SINCE, since);
        }

        parseOptionalToken(request, queryParams)
                .flatMap(jwtService::parseToken)
                .ifPresent(principal -> attributes.put(ATTR_USER_PRINCIPAL, principal));

        return true;
    }

    @Override
    public void afterHandshake(
            ServerHttpRequest request,
            ServerHttpResponse response,
            WebSocketHandler wsHandler,
            Exception exception
    ) {
        // No-op: connection registration happens in MatchWebSocketHandler.afterConnectionEstablished.
    }

    private Optional<String> parseOptionalToken(
            ServerHttpRequest request,
            MultiValueMap<String, String> queryParams
    ) {
        String authHeader = request.getHeaders().getFirst(HttpHeaders.AUTHORIZATION);
        if (authHeader != null && authHeader.startsWith(BEARER_PREFIX)) {
            String bearer = authHeader.substring(BEARER_PREFIX.length()).trim();
            if (!bearer.isEmpty()) {
                return Optional.of(bearer);
            }
        }

        String queryToken = queryParams.getFirst("token");
        if (queryToken != null && !queryToken.isBlank()) {
            return Optional.of(queryToken.trim());
        }
        return Optional.empty();
    }

    private MultiValueMap<String, String> parseQueryParams(ServerHttpRequest request) {
        String rawQuery = request instanceof ServletServerHttpRequest servletRequest
                ? servletRequest.getServletRequest().getQueryString()
                : request.getURI().getRawQuery();
        MultiValueMap<String, String> params = new LinkedMultiValueMap<>();
        if (rawQuery == null || rawQuery.isEmpty()) {
            return params;
        }
        for (String pair : rawQuery.split("&")) {
            if (pair.isEmpty()) {
                continue;
            }
            int eqIndex = pair.indexOf('=');
            String rawKey = eqIndex >= 0 ? pair.substring(0, eqIndex) : pair;
            String rawValue = eqIndex >= 0 ? pair.substring(eqIndex + 1) : "";
            String key = URLDecoder.decode(rawKey, StandardCharsets.UTF_8);
            String value = URLDecoder.decode(rawValue, StandardCharsets.UTF_8);
            params.add(key, value);
        }
        return params;
    }

    private void reject(ServerHttpResponse response, HttpStatus status, String message) {
        response.setStatusCode(status);
        response.getHeaders().setContentType(MediaType.APPLICATION_JSON);
        try {
            objectMapper.writeValue(response.getBody(), Map.of("error", message));
            response.getBody().flush();
        } catch (IOException ignored) {
            // Client may have already closed the upgrade connection.
        }
    }
}

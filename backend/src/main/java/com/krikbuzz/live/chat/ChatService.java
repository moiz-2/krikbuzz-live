package com.krikbuzz.live.chat;

import com.krikbuzz.live.auth.UserPrincipal;
import com.krikbuzz.live.chat.dto.ChatMessageDto;
import com.krikbuzz.live.chat.dto.ChatRealtimeMessage;
import com.krikbuzz.live.chat.dto.CreateChatMessageRequest;
import com.krikbuzz.live.chat.dto.ModerationResult;
import com.krikbuzz.live.common.ApiException;
import com.krikbuzz.live.config.AppProperties;
import com.krikbuzz.live.match.MatchRepository;
import com.krikbuzz.live.realtime.MatchEventBridge;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

@Service
public class ChatService {

    private static final Logger log = LoggerFactory.getLogger(ChatService.class);
    private static final int MAX_USER_NAME_LENGTH = 255;

    private final MatchRepository matchRepository;
    private final ChatMessageRepository chatMessageRepository;
    private final ChatRateLimiter chatRateLimiter;
    private final ChatModerationService chatModerationService;
    private final TransactionTemplate transactionTemplate;
    private final ObjectProvider<MatchEventBridge> matchEventBridgeProvider;
    private final AppProperties.Chat chatProperties;

    public ChatService(
            MatchRepository matchRepository,
            ChatMessageRepository chatMessageRepository,
            ChatRateLimiter chatRateLimiter,
            ChatModerationService chatModerationService,
            TransactionTemplate transactionTemplate,
            ObjectProvider<MatchEventBridge> matchEventBridgeProvider,
            AppProperties appProperties
    ) {
        this.matchRepository = matchRepository;
        this.chatMessageRepository = chatMessageRepository;
        this.chatRateLimiter = chatRateLimiter;
        this.chatModerationService = chatModerationService;
        this.transactionTemplate = transactionTemplate;
        this.matchEventBridgeProvider = matchEventBridgeProvider;
        this.chatProperties = appProperties.effectiveChat();
    }

    // Intentionally NOT annotated with @Transactional: rate limiting and AI moderation MUST run outside any DB transaction.
    public ChatMessageDto postMessage(String matchId, UserPrincipal principal, CreateChatMessageRequest request) {
        if (principal == null) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "Unauthorized");
        }

        // 1. Validate & trim text.
        String trimmedText = validateAndTrim(request);

        // 2. Verify match exists.
        if (!matchRepository.existsById(matchId)) {
            throw new ApiException(HttpStatus.NOT_FOUND, "Match not found: " + matchId);
        }

        // 3. Enforce per-user sliding-window rate limit in Redis (fails open if Redis is unavailable).
        chatRateLimiter.checkAndConsume(principal.id());

        // 4. Moderate message outside any open DB transaction.
        ModerationResult moderation = chatModerationService.moderate(trimmedText);

        // 5. Reject flagged messages without saving or broadcasting (per AGENTS.md).
        if (moderation.flagged()) {
            throw new ChatModerationException(moderation.reason());
        }

        // 6. Persist allowed message in a short transaction and broadcast via Redis Pub/Sub after commit.
        String safeUserName = truncateUserName(principal.name());
        return transactionTemplate.execute(status -> {
            ChatMessage saved = chatMessageRepository.saveAndFlush(new ChatMessage(
                    matchId,
                    principal.id(),
                    safeUserName,
                    trimmedText,
                    Instant.now()
            ));
            ChatMessageDto dto = ChatMessageDto.from(saved);
            publishAfterCommit(matchId, dto);
            return dto;
        });
    }

    @Transactional(readOnly = true)
    public List<ChatMessageDto> getMessages(String matchId, Integer limitParam) {
        int limit = resolveHistoryLimit(limitParam);
        if (!matchRepository.existsById(matchId)) {
            throw new ApiException(HttpStatus.NOT_FOUND, "Match not found: " + matchId);
        }

        List<ChatMessage> latestDesc = new ArrayList<>(
                chatMessageRepository.findByMatchIdOrderByCreatedAtDescIdDesc(matchId, PageRequest.of(0, limit))
        );
        Collections.reverse(latestDesc);
        return latestDesc.stream()
                .map(ChatMessageDto::from)
                .toList();
    }

    private String validateAndTrim(CreateChatMessageRequest request) {
        if (request == null || request.text() == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Chat message text must not be blank");
        }
        String trimmed = request.text().trim();
        if (trimmed.isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Chat message text must not be blank");
        }
        int maxLength = chatProperties.effectiveMaxMessageLength();
        if (trimmed.length() > maxLength) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    "Chat message text must not exceed " + maxLength + " characters"
            );
        }
        return trimmed;
    }

    private int resolveHistoryLimit(Integer limitParam) {
        if (limitParam == null) {
            return chatProperties.effectiveDefaultHistoryLimit();
        }
        if (limitParam <= 0) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "limit must be >= 1");
        }
        return Math.min(limitParam, chatProperties.effectiveMaxHistoryLimit());
    }

    private void publishAfterCommit(String matchId, ChatMessageDto dto) {
        Runnable publishTask = () -> {
            try {
                MatchEventBridge bridge = matchEventBridgeProvider.getIfAvailable();
                if (bridge != null) {
                    bridge.publishEvent(matchId, ChatRealtimeMessage.of(matchId, dto));
                }
            } catch (Exception ex) {
                log.error("Failed to publish chat message {} for match {}", dto.id(), matchId, ex);
            }
        };

        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    publishTask.run();
                }
            });
        } else {
            publishTask.run();
        }
    }

    private static String truncateUserName(String name) {
        if (name == null || name.isBlank()) {
            return "Fan";
        }
        String trimmed = name.trim();
        return trimmed.length() <= MAX_USER_NAME_LENGTH
                ? trimmed
                : trimmed.substring(0, MAX_USER_NAME_LENGTH);
    }
}

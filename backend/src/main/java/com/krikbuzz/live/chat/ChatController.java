package com.krikbuzz.live.chat;

import com.krikbuzz.live.auth.UserPrincipal;
import com.krikbuzz.live.chat.dto.ChatMessageDto;
import com.krikbuzz.live.chat.dto.CreateChatMessageRequest;
import com.krikbuzz.live.common.ApiException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/matches/{id}/chat")
public class ChatController {

    private final ChatService chatService;

    public ChatController(ChatService chatService) {
        this.chatService = chatService;
    }

    @PostMapping
    public ResponseEntity<ChatMessageDto> postMessage(
            @PathVariable String id,
            @AuthenticationPrincipal UserPrincipal principal,
            @RequestBody(required = false) CreateChatMessageRequest request
    ) {
        if (principal == null) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "Unauthorized");
        }
        ChatMessageDto response = chatService.postMessage(id, principal, request);
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    @GetMapping
    public ResponseEntity<List<ChatMessageDto>> getMessages(
            @PathVariable String id,
            @RequestParam(name = "limit", required = false) Integer limit
    ) {
        return ResponseEntity.ok(chatService.getMessages(id, limit));
    }
}

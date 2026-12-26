package com.krikbuzz.live.ai;

import com.krikbuzz.live.ai.dto.AskMatchRequest;
import com.krikbuzz.live.ai.dto.AskMatchResponse;
import com.krikbuzz.live.auth.UserPrincipal;
import com.krikbuzz.live.common.ApiException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/matches/{id}/ask")
public class MatchQaController {

    private final MatchQaService matchQaService;

    public MatchQaController(MatchQaService matchQaService) {
        this.matchQaService = matchQaService;
    }

    @PostMapping
    public ResponseEntity<AskMatchResponse> ask(
            @PathVariable String id,
            @AuthenticationPrincipal UserPrincipal principal,
            @RequestBody(required = false) AskMatchRequest request
    ) {
        if (principal == null) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "Unauthorized");
        }
        return ResponseEntity.ok(matchQaService.ask(id, principal, request));
    }
}

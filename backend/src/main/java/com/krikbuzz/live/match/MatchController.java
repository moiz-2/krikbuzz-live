package com.krikbuzz.live.match;

import com.krikbuzz.live.match.dto.BallsResponse;
import com.krikbuzz.live.match.dto.MatchSummaryDto;
import com.krikbuzz.live.match.dto.SimulateDeliveryRequest;
import com.krikbuzz.live.match.dto.SimulateDeliveryResponse;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/matches")
public class MatchController {

    private final MatchService matchService;

    public MatchController(MatchService matchService) {
        this.matchService = matchService;
    }

    @GetMapping
    public ResponseEntity<List<MatchSummaryDto>> listMatches() {
        return ResponseEntity.ok(matchService.getMatches());
    }

    @GetMapping("/{id}")
    public ResponseEntity<MatchSummaryDto> getMatch(@PathVariable String id) {
        return ResponseEntity.ok(matchService.getMatch(id));
    }

    @GetMapping("/{id}/balls")
    public ResponseEntity<BallsResponse> getBalls(
            @PathVariable String id,
            @RequestParam(name = "since", required = false) Integer since,
            @RequestParam(name = "afterSeq", required = false) Integer afterSeq
    ) {
        return ResponseEntity.ok(matchService.getBalls(id, since, afterSeq));
    }

    @PostMapping("/{id}/simulate")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<SimulateDeliveryResponse> simulate(
            @PathVariable String id,
            @Valid @RequestBody(required = false) SimulateDeliveryRequest request
    ) {
        return ResponseEntity.ok(matchService.simulateDelivery(id, request));
    }
}

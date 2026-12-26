package com.krikbuzz.live.match;

import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping("/api/matches")
public class MatchController {

    @PostMapping("/{id}/simulate")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<Map<String, String>> simulate(@PathVariable String id) {
        return ResponseEntity.ok(Map.of(
                "status", "ok",
                "matchId", id,
                "message", "Simulation stub"
        ));
    }
}

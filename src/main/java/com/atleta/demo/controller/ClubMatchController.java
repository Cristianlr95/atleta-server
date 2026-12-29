package com.atleta.demo.controller;

import com.atleta.demo.dto.response.MatchResponse;
import com.atleta.demo.security.AuthenticatedUserUtils;
import com.atleta.demo.service.ClubMatchWorkflowService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/matches")
public class ClubMatchController {
    private final ClubMatchWorkflowService workflow;

    public ClubMatchController(ClubMatchWorkflowService workflow) {
        this.workflow = workflow;
    }

    public record Decision(@NotNull Boolean accept) {}
    public record Roster(@NotNull @Size(max = 100) List<@NotNull UUID> targetUuids) {}
    public record Lineup(@NotNull @Size(max = 100) List<@NotNull UUID> starterUuids) {}
    public record Participation(@NotNull @Size(max = 100) List<@NotNull UUID> playedUuids) {}
    public record ResultConfirmation(@NotNull @Min(0) Integer finalScoreLocal,
                                     @NotNull @Min(0) Integer finalScoreAway) {}

    @GetMapping("/club-challenges")
    public List<MatchResponse> challenges(@AuthenticationPrincipal Jwt jwt) {
        return workflow.list(AuthenticatedUserUtils.currentUserUuid(jwt));
    }

    @GetMapping("/{id}/club-management")
    public ResponseEntity<?> management(@PathVariable Long id, @AuthenticationPrincipal Jwt jwt) {
        return ResponseEntity.ok(workflow.management(id, AuthenticatedUserUtils.currentUserUuid(jwt)));
    }

    @PutMapping("/{id}/club-challenge")
    public MatchResponse decide(@PathVariable Long id, @AuthenticationPrincipal Jwt jwt, @Valid @RequestBody Decision body) {
        return workflow.decide(id, AuthenticatedUserUtils.currentUserUuid(jwt), body.accept());
    }

    @PostMapping("/{id}/club-roster")
    public MatchResponse invite(@PathVariable Long id, @AuthenticationPrincipal Jwt jwt, @Valid @RequestBody Roster body) {
        return workflow.invite(id, AuthenticatedUserUtils.currentUserUuid(jwt), body.targetUuids());
    }

    @PutMapping("/{id}/club-lineup")
    public MatchResponse lineup(@PathVariable Long id, @AuthenticationPrincipal Jwt jwt, @Valid @RequestBody Lineup body) {
        return workflow.lineup(id, AuthenticatedUserUtils.currentUserUuid(jwt), body.starterUuids());
    }

    @PutMapping("/{id}/club-participation")
    public MatchResponse participation(@PathVariable Long id, @AuthenticationPrincipal Jwt jwt, @Valid @RequestBody Participation body) {
        return workflow.participation(id, AuthenticatedUserUtils.currentUserUuid(jwt), body.playedUuids());
    }

    @PutMapping("/{id}/club-result-confirmation")
    public MatchResponse confirmResult(@PathVariable Long id, @AuthenticationPrincipal Jwt jwt,
                                       @Valid @RequestBody ResultConfirmation body) {
        return workflow.confirmResult(id, AuthenticatedUserUtils.currentUserUuid(jwt),
                body.finalScoreLocal(), body.finalScoreAway());
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Map<String, String>> badRequest(IllegalArgumentException ex) {
        return ResponseEntity.badRequest().body(Map.of("message", ex.getMessage()));
    }

    @ExceptionHandler(IllegalStateException.class)
    public ResponseEntity<Map<String, String>> conflict(IllegalStateException ex) {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("message", ex.getMessage()));
    }
}

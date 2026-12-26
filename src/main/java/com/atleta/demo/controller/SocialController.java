package com.atleta.demo.controller;

import com.atleta.demo.dto.request.CreateFriendRequest;
import com.atleta.demo.dto.request.CreateMatchInviteRequest;
import com.atleta.demo.dto.request.CreateMatchInvitesBatchRequest;
import com.atleta.demo.dto.response.MatchInviteDeliveryResponse;
import com.atleta.demo.dto.request.CreateTeamInviteRequest;
import com.atleta.demo.dto.request.RegisterPushTokenRequest;
import com.atleta.demo.dto.request.RespondRequestDecision;
import com.atleta.demo.dto.response.AppNotificationResponse;
import com.atleta.demo.dto.response.PushTokenResponse;
import com.atleta.demo.dto.response.SocialPlayerLookupResponse;
import com.atleta.demo.dto.response.SocialRequestResponse;
import com.atleta.demo.dto.response.UnreadNotificationCountResponse;
import com.atleta.demo.security.AuthenticatedUserUtils;
import com.atleta.demo.service.SocialService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/social")
@Tag(name = "Social", description = "Amistades, invitaciones y notificaciones")
public class SocialController {
    private final SocialService socialService;

    public SocialController(SocialService socialService) {
        this.socialService = socialService;
    }

    // Social input and already-resolved requests are expected client errors, not rating
    // failures or server outages. Keep the contract local to Social and omit internals.
    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Map<String, Object>> handleInvalidSocialRequest(IllegalArgumentException ignored) {
        return ResponseEntity.badRequest().body(Map.of(
                "status", 400,
                "errorCode", "SOCIAL_REQUEST_INVALID",
                "message", "No se puede realizar esta acción con los datos o el estado actual. Actualiza e inténtalo nuevamente."));
    }

    @ExceptionHandler(OptimisticLockingFailureException.class)
    public ResponseEntity<Map<String, Object>> handleConcurrentSocialRequest(OptimisticLockingFailureException ignored) {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of(
                "status", 409,
                "errorCode", "SOCIAL_CONFLICT",
                "message", "La solicitud cambió en otra sesión. Actualiza antes de volver a responder."));
    }

    @PostMapping("/friendships/requests")
    @Operation(summary = "Enviar solicitud de amistad")
    public ResponseEntity<SocialRequestResponse> createFriendRequest(
            @AuthenticationPrincipal Jwt jwt,
            @Valid @RequestBody CreateFriendRequest request
    ) {
        request.setRequesterUuid(AuthenticatedUserUtils.currentUserUuid(jwt));
        return ResponseEntity.status(HttpStatus.CREATED).body(socialService.createFriendRequest(request));
    }

    @PutMapping("/friendships/requests/{requestId}/decision")
    @Operation(summary = "Responder solicitud de amistad")
    public ResponseEntity<SocialRequestResponse> respondFriendRequest(
            @PathVariable Long requestId,
            @AuthenticationPrincipal Jwt jwt,
            @Valid @RequestBody RespondRequestDecision decision
    ) {
        decision.setActorUuid(AuthenticatedUserUtils.currentUserUuid(jwt));
        return ResponseEntity.ok(socialService.respondFriendRequest(requestId, decision));
    }

    @GetMapping("/friendships/{playerUuid}")
    @Operation(summary = "Listar amistades y solicitudes")
    public ResponseEntity<List<SocialRequestResponse>> getFriendships(
            @PathVariable UUID playerUuid,
            @AuthenticationPrincipal Jwt jwt
    ) {
        AuthenticatedUserUtils.requireSameUser(jwt, playerUuid);
        return ResponseEntity.ok(socialService.getFriendships(playerUuid));
    }

    @PostMapping("/team-invites")
    @Operation(summary = "Enviar invitación a equipo como capitán activo")
    public ResponseEntity<SocialRequestResponse> createTeamInvite(
            @AuthenticationPrincipal Jwt jwt,
            @Valid @RequestBody CreateTeamInviteRequest request
    ) {
        UUID actorUuid = AuthenticatedUserUtils.currentUserUuid(jwt);
        return ResponseEntity.status(HttpStatus.CREATED).body(socialService.createTeamInvite(actorUuid, request));
    }

    @PutMapping("/team-invites/{inviteId}/decision")
    @Operation(summary = "Responder invitacion de equipo")
    public ResponseEntity<SocialRequestResponse> respondTeamInvite(
            @PathVariable Long inviteId,
            @AuthenticationPrincipal Jwt jwt,
            @Valid @RequestBody RespondRequestDecision decision
    ) {
        decision.setActorUuid(AuthenticatedUserUtils.currentUserUuid(jwt));
        return ResponseEntity.ok(socialService.respondTeamInvite(inviteId, decision));
    }

    @GetMapping("/team-invites/{playerUuid}")
    @Operation(summary = "Listar invitaciones de equipo")
    public ResponseEntity<List<SocialRequestResponse>> getTeamInvites(
            @PathVariable UUID playerUuid,
            @AuthenticationPrincipal Jwt jwt
    ) {
        AuthenticatedUserUtils.requireSameUser(jwt, playerUuid);
        return ResponseEntity.ok(socialService.getTeamInvites(playerUuid));
    }

    @PostMapping("/match-invites")
    @Operation(summary = "Enviar invitacion de partido")
    public ResponseEntity<SocialRequestResponse> createMatchInvite(
            @AuthenticationPrincipal Jwt jwt,
            @Valid @RequestBody CreateMatchInviteRequest request
    ) {
        request.setRequesterUuid(AuthenticatedUserUtils.currentUserUuid(jwt));
        return ResponseEntity.status(HttpStatus.CREATED).body(socialService.createMatchInvite(request));
    }

    @PostMapping("/match-invites/batch")
    @Operation(summary = "Enviar invitaciones de partido en lote")
    public ResponseEntity<List<SocialRequestResponse>> createMatchInvitesBatch(
            @AuthenticationPrincipal Jwt jwt,
            @Valid @RequestBody CreateMatchInvitesBatchRequest request
    ) {
        request.setRequesterUuid(AuthenticatedUserUtils.currentUserUuid(jwt));
        return ResponseEntity.status(HttpStatus.CREATED).body(socialService.createMatchInvitesBatch(request));
    }

    @PostMapping("/match-invites/batch/detailed")
    @Operation(summary = "Enviar invitaciones de partido con resultado por destinatario")
    public ResponseEntity<List<MatchInviteDeliveryResponse>> createMatchInvitesBatchDetailed(
            @AuthenticationPrincipal Jwt jwt,
            @Valid @RequestBody CreateMatchInvitesBatchRequest request
    ) {
        request.setRequesterUuid(AuthenticatedUserUtils.currentUserUuid(jwt));
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(socialService.createMatchInvitesBatchDetailed(request));
    }

    @PutMapping("/match-invites/{inviteId}/decision")
    @Operation(summary = "Responder invitacion de partido")
    public ResponseEntity<SocialRequestResponse> respondMatchInvite(
            @PathVariable Long inviteId,
            @AuthenticationPrincipal Jwt jwt,
            @Valid @RequestBody RespondRequestDecision decision
    ) {
        decision.setActorUuid(AuthenticatedUserUtils.currentUserUuid(jwt));
        return ResponseEntity.ok(socialService.respondMatchInvite(inviteId, decision));
    }

    @GetMapping("/match-invites/{playerUuid}")
    @Operation(summary = "Listar invitaciones de partido")
    public ResponseEntity<List<SocialRequestResponse>> getMatchInvites(
            @PathVariable UUID playerUuid,
            @AuthenticationPrincipal Jwt jwt
    ) {
        AuthenticatedUserUtils.requireSameUser(jwt, playerUuid);
        return ResponseEntity.ok(socialService.getMatchInvites(playerUuid));
    }

    @GetMapping("/match-invites/by-match/{matchId}")
    @Operation(summary = "Listar invitaciones de partido por matchId")
    public ResponseEntity<List<SocialRequestResponse>> getMatchInvitesByMatch(
            @PathVariable Long matchId,
            @AuthenticationPrincipal Jwt jwt
    ) {
        return ResponseEntity.ok(socialService.getMatchInvitesByMatch(
                matchId,
                AuthenticatedUserUtils.currentUserUuid(jwt)
        ));
    }

    @GetMapping("/notifications/{playerUuid}")
    @Operation(summary = "Listar notificaciones de usuario")
    public ResponseEntity<List<AppNotificationResponse>> getNotifications(
            @PathVariable UUID playerUuid,
            @AuthenticationPrincipal Jwt jwt
    ) {
        AuthenticatedUserUtils.requireSameUser(jwt, playerUuid);
        return ResponseEntity.ok(socialService.getNotifications(playerUuid));
    }

    @PutMapping("/notifications/{notificationId}/read")
    @Operation(summary = "Marcar notificacion como leida")
    public ResponseEntity<AppNotificationResponse> markNotificationAsRead(
            @PathVariable Long notificationId,
            @RequestParam UUID playerUuid,
            @AuthenticationPrincipal Jwt jwt
    ) {
        UUID authenticatedUserUuid = AuthenticatedUserUtils.requireSameUser(jwt, playerUuid);
        return ResponseEntity.ok(socialService.markNotificationAsRead(notificationId, authenticatedUserUuid));
    }

    @PostMapping("/notifications/reminders/forms/{playerUuid}")
    @Operation(summary = "Emitir recordatorio de formulario incompleto")
    public ResponseEntity<AppNotificationResponse> sendIncompleteFormReminder(
            @PathVariable UUID playerUuid,
            @AuthenticationPrincipal Jwt jwt
    ) {
        UUID authenticatedUserUuid = AuthenticatedUserUtils.requireSameUser(jwt, playerUuid);
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(socialService.sendIncompleteFormReminder(authenticatedUserUuid));
    }

    @PostMapping("/notifications/push-tokens")
    @Operation(summary = "Registrar o refrescar push token del usuario autenticado")
    public ResponseEntity<PushTokenResponse> registerPushToken(
            @AuthenticationPrincipal Jwt jwt,
            @Valid @RequestBody RegisterPushTokenRequest request
    ) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(socialService.registerPushToken(AuthenticatedUserUtils.currentUserUuid(jwt), request));
    }

    @DeleteMapping("/notifications/push-tokens")
    @Operation(summary = "Revocar push token del dispositivo actual")
    public ResponseEntity<Void> revokePushToken(
            @AuthenticationPrincipal Jwt jwt,
            @RequestParam String deviceId
    ) {
        socialService.revokePushToken(AuthenticatedUserUtils.currentUserUuid(jwt), deviceId);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/notifications/unread-count")
    @Operation(summary = "Obtener contador de notificaciones no leidas del usuario autenticado")
    public ResponseEntity<UnreadNotificationCountResponse> getUnreadNotificationCount(
            @AuthenticationPrincipal Jwt jwt
    ) {
        return ResponseEntity.ok(socialService.getUnreadNotificationCount(AuthenticatedUserUtils.currentUserUuid(jwt)));
    }

    @GetMapping("/players/search")
    @Operation(summary = "Buscar jugadores para invitaciones")
    public ResponseEntity<List<SocialPlayerLookupResponse>> searchPlayers(@RequestParam String q) {
        return ResponseEntity.ok(socialService.searchPlayers(q));
    }
}

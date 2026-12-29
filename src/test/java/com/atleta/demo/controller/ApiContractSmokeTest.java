package com.atleta.demo.controller;

import com.atleta.demo.dto.request.CreatePlayerProfileRequest;
import com.atleta.demo.dto.request.CreateMatchEventRequest;
import com.atleta.demo.dto.request.CreateMatchInviteRequest;
import com.atleta.demo.dto.request.CreateMatchInvitesBatchRequest;
import com.atleta.demo.dto.request.UpdatePlayerProfileRequest;
import com.atleta.demo.dto.response.AthleteResponse;
import com.atleta.demo.dto.response.AuthResponse;
import com.atleta.demo.dto.response.LeaderboardEntryResponse;
import com.atleta.demo.dto.response.MatchClosePreviewResponse;
import com.atleta.demo.dto.response.MatchEventResponse;
import com.atleta.demo.dto.response.MatchMvpResponse;
import com.atleta.demo.dto.response.MatchInviteDeliveryResponse;
import com.atleta.demo.dto.response.MatchResponse;
import com.atleta.demo.dto.response.PlayerPositionResponse;
import com.atleta.demo.dto.response.PlayerProfileResponse;
import com.atleta.demo.dto.response.PositionResponse;
import com.atleta.demo.dto.response.SocialRequestResponse;
import com.atleta.demo.dto.response.TeamActiveMemberResponse;
import com.atleta.demo.dto.response.TeamLeaderboardEntryResponse;
import com.atleta.demo.dto.response.TeamExternalRecordResponse;
import com.atleta.demo.dto.response.TeamResponse;
import com.atleta.demo.dto.response.TrustLogResponse;
import com.atleta.demo.config.SecurityConfig;
import com.atleta.demo.security.ActiveSessionTokenValidator;
import com.atleta.demo.entity.Athlete;
import com.atleta.demo.entity.Match;
import com.atleta.demo.entity.PlayerProfile;
import com.atleta.demo.entity.PlayerRating;
import com.atleta.demo.entity.RatingHistory;
import com.atleta.demo.enums.EventType;
import com.atleta.demo.enums.GenderType;
import com.atleta.demo.enums.MatchGenderCategory;
import com.atleta.demo.enums.MatchMode;
import com.atleta.demo.enums.MatchResultType;
import com.atleta.demo.enums.MatchStatus;
import com.atleta.demo.enums.PlayerRole;
import com.atleta.demo.enums.PriorityLevel;
import com.atleta.demo.enums.RoleType;
import com.atleta.demo.repository.PlayerProfileRepository;
import com.atleta.demo.service.AthleteService;
import com.atleta.demo.service.GoogleAuthService;
import com.atleta.demo.service.JwtService;
import com.atleta.demo.service.MatchLiveEventService;
import com.atleta.demo.service.MatchMvpService;
import com.atleta.demo.service.MatchService;
import com.atleta.demo.service.OrchestratedMatchCreationService;
import com.atleta.demo.service.PlayerProfileService;
import com.atleta.demo.service.PlayerAchievementService;
import com.atleta.demo.service.RatingService;
import com.atleta.demo.service.SocialService;
import com.atleta.demo.service.SessionLifecycleService;
import com.atleta.demo.service.TeamService;
import com.atleta.demo.service.TeamLeaderboardService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = {
        AthleteController.class,
        TeamController.class,
        TeamLeaderboardController.class,
        MatchController.class,
        SocialController.class,
        RatingController.class,
        PlayerProfileController.class
})
@AutoConfigureMockMvc
@Import(SecurityConfig.class)
class ApiContractSmokeTest {

    private static final UUID USER_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID OTHER_USER_ID = UUID.fromString("22222222-2222-2222-2222-222222222222");

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @MockBean
    private AthleteService athleteService;

    @MockBean
    private GoogleAuthService googleAuthService;

    @MockBean
    private JwtService jwtService;

    @MockBean
    private SessionLifecycleService sessionLifecycleService;

    @MockBean
    private JwtDecoder jwtDecoder;

    @MockBean
    private ActiveSessionTokenValidator activeSessionTokenValidator;

    @MockBean
    private TeamService teamService;

    @MockBean
    private TeamLeaderboardService teamLeaderboardService;

    @MockBean
    private MatchService matchService;

    @MockBean
    private OrchestratedMatchCreationService orchestratedMatchCreationService;

    @MockBean
    private MatchLiveEventService matchLiveEventService;

    @MockBean
    private MatchMvpService matchMvpService;

    @MockBean
    private RatingService ratingService;

    @MockBean
    private SocialService socialService;

    @MockBean
    private PlayerProfileService playerProfileService;

    @MockBean
    private PlayerAchievementService playerAchievementService;

    @MockBean
    private PlayerProfileRepository playerProfileRepository;

    @Test
    void authRoutesKeepFrontendContract() throws Exception {
        AthleteResponse registered = new AthleteResponse(
                USER_ID,
                "demo@atleta.test",
                "Jugador Demo",
                GenderType.MASCULINO,
                LocalDateTime.now()
        );
        Athlete athlete = athlete(USER_ID, "demo@atleta.test", "Jugador Demo");

        when(athleteService.registerAthlete(any())).thenReturn(registered);
        when(athleteService.authenticateEntity("demo@atleta.test", "secret123"))
                .thenReturn(Optional.of(athlete));
        when(googleAuthService.authenticateWithGoogle("google-token")).thenReturn(athlete);
        var issuedSession = new com.atleta.demo.dto.response.AuthResponse(
                USER_ID, "demo@atleta.test", "Jugador Demo", GenderType.MASCULINO,
                "LOCAL", "jwt-token", "refresh-token");
        when(sessionLifecycleService.createPasswordSession(athlete.getAtletaUuid(), athlete.getPasswordHash()))
                .thenReturn(issuedSession);
        when(sessionLifecycleService.createSession(athlete)).thenReturn(issuedSession);

        mockMvc.perform(post("/api/v1/athletes/register")
                        .with(jwtFor(USER_ID))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of(
                                "email", "demo@atleta.test",
                                "password", "secret123",
                                "nombre", "Jugador Demo",
                                "genero", "MASCULINO"
                        ))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.atletaUuid").value(USER_ID.toString()))
                .andExpect(jsonPath("$.email").value("demo@atleta.test"))
                .andExpect(jsonPath("$.genero").value("MASCULINO"));

        mockMvc.perform(post("/api/v1/athletes/login")
                        .with(jwtFor(USER_ID))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of(
                                "email", "demo@atleta.test",
                                "password", "secret123"
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.atletaUuid").value(USER_ID.toString()))
                .andExpect(jsonPath("$.accessToken").value("jwt-token"));

        mockMvc.perform(post("/api/v1/athletes/auth/google")
                        .with(jwtFor(USER_ID))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("idToken", "google-token"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.atletaUuid").value(USER_ID.toString()))
                .andExpect(jsonPath("$.accessToken").value("jwt-token"));
    }

    @Test
    void sessionLifecycleRoutesKeepRotationRevocationAndResetContract() throws Exception {
        AuthResponse refreshed = new AuthResponse(
                USER_ID, "demo@atleta.test", "Jugador Demo", GenderType.MASCULINO,
                "LOCAL", "access-2", "refresh-2");
        when(sessionLifecycleService.rotateRefreshToken("refresh-1")).thenReturn(refreshed);

        mockMvc.perform(post("/api/v1/athletes/auth/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("refreshToken", "refresh-1"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken").value("access-2"))
                .andExpect(jsonPath("$.refreshToken").value("refresh-2"));

        mockMvc.perform(post("/api/v1/athletes/auth/logout")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("refreshToken", "refresh-2"))))
                .andExpect(status().isNoContent());

        mockMvc.perform(post("/api/v1/athletes/password-reset/request")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("email", "demo@atleta.test"))))
                .andExpect(status().isAccepted());

        mockMvc.perform(post("/api/v1/athletes/password-reset/confirm")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("token", "reset-token", "newPassword", "new-secret-123"))))
                .andExpect(status().isNoContent());

        verify(sessionLifecycleService).revoke("refresh-2");
        verify(sessionLifecycleService).requestPasswordReset("demo@atleta.test");
        verify(sessionLifecycleService).confirmPasswordReset("reset-token", "new-secret-123");
    }

    @Test
    void playerProfileRoutesKeepFrontendContract() throws Exception {
        PlayerProfileResponse profile = profileResponse(USER_ID, "Demo10");
        PlayerPositionResponse position = new PlayerPositionResponse(
                7L,
                new PositionResponse(9L, "Delantero"),
                1,
                120
        );
        TrustLogResponse trustLog = new TrustLogResponse(
                11L,
                profile,
                matchResponse(42L),
                10,
                "Good behavior",
                LocalDateTime.now()
        );

        when(playerProfileService.createPlayerProfile(any())).thenReturn(profile);
        when(playerProfileService.findByAtletaUuid(USER_ID)).thenReturn(Optional.of(profile));
        when(playerProfileService.updateProfile(eq(USER_ID), any(UpdatePlayerProfileRequest.class))).thenReturn(profile);
        when(playerProfileService.getPlayerPositions(USER_ID)).thenReturn(List.of(position));
        when(playerProfileService.getTrustScoreHistory(USER_ID)).thenReturn(List.of(trustLog));

        mockMvc.perform(post("/api/v1/player-profiles")
                        .with(jwtFor(USER_ID))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of(
                                "atletaUuid", OTHER_USER_ID.toString(),
                                "alias", "Demo10",
                                "genero", "MASCULINO"
                        ))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.atletaUuid").value(USER_ID.toString()))
                .andExpect(jsonPath("$.alias").value("Demo10"))
                .andExpect(jsonPath("$.trustScore").value(100));

        ArgumentCaptor<CreatePlayerProfileRequest> createProfileCaptor =
                ArgumentCaptor.forClass(CreatePlayerProfileRequest.class);
        verify(playerProfileService).createPlayerProfile(createProfileCaptor.capture());
        assertEquals(USER_ID, createProfileCaptor.getValue().getAtletaUuid());

        mockMvc.perform(get("/api/v1/player-profiles/{atletaUuid}", USER_ID)
                        .with(jwtFor(USER_ID)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.atletaUuid").value(USER_ID.toString()));

        mockMvc.perform(put("/api/v1/player-profiles/{atletaUuid}", USER_ID)
                        .with(jwtFor(USER_ID))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("alias", "Demo11"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.atletaUuid").value(USER_ID.toString()));

        mockMvc.perform(get("/api/v1/player-profiles/{atletaUuid}/positions", USER_ID)
                        .with(jwtFor(USER_ID)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(7))
                .andExpect(jsonPath("$[0].position.id").value(9))
                .andExpect(jsonPath("$[0].prioridad").value(1));

        mockMvc.perform(put("/api/v1/player-profiles/trust-score")
                        .with(jwtFor(USER_ID))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of(
                                "cambio", 10,
                                "motivo", "Good behavior",
                                "matchId", 42
                        ))))
                .andExpect(status().isForbidden());
        verify(playerProfileService, never()).updateTrustScore(any());

        mockMvc.perform(get("/api/v1/player-profiles/{atletaUuid}/trust-history", USER_ID)
                        .with(jwtFor(USER_ID)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(11))
                .andExpect(jsonPath("$[0].player.atletaUuid").value(USER_ID.toString()))
                .andExpect(jsonPath("$[0].cambio").value(10));
    }

    @Test
    void playerProfilePersonalRoutesRejectOtherUserUuid() throws Exception {
        mockMvc.perform(get("/api/v1/player-profiles/{atletaUuid}", OTHER_USER_ID)
                        .with(jwtFor(USER_ID)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("ACCESS_DENIED"));

        mockMvc.perform(put("/api/v1/player-profiles/{atletaUuid}", OTHER_USER_ID)
                        .with(jwtFor(USER_ID))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("alias", "Rival9"))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("ACCESS_DENIED"));

        mockMvc.perform(get("/api/v1/player-profiles/{atletaUuid}/positions", OTHER_USER_ID)
                        .with(jwtFor(USER_ID)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("ACCESS_DENIED"));

        mockMvc.perform(get("/api/v1/player-profiles/{atletaUuid}/trust-history", OTHER_USER_ID)
                        .with(jwtFor(USER_ID)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("ACCESS_DENIED"));

        verify(playerProfileService, never()).findByAtletaUuid(OTHER_USER_ID);
        verify(playerProfileService, never()).updateProfile(eq(OTHER_USER_ID), any(UpdatePlayerProfileRequest.class));
        verify(playerProfileService, never()).getPlayerPositions(OTHER_USER_ID);
        verify(playerProfileService, never()).getTrustScoreHistory(OTHER_USER_ID);
    }

    @Test
    void activeRosterEnrichmentHasAuthenticatedMinimalContractAndStableErrors() throws Exception {
        var member = new com.atleta.demo.dto.response.TeamRosterEnrichmentResponse.Member(
                OTHER_USER_ID, null, new com.atleta.demo.dto.response.TeamRosterEnrichmentResponse.Rating(
                BigDecimal.ZERO, 0, Map.of(RoleType.ATAQUE, BigDecimal.ZERO)),
                com.atleta.demo.dto.response.TeamRosterEnrichmentResponse.RatingStatus.RATED, false);
        when(teamService.getActiveMemberEnrichment(77L)).thenReturn(Optional.of(
                new com.atleta.demo.dto.response.TeamRosterEnrichmentResponse(77L, List.of(member))));
        mockMvc.perform(get("/api/v1/teams/77/members/active/enrichment"))
                .andExpect(status().isUnauthorized());
        verify(teamService, never()).getActiveMemberEnrichment(77L);
        mockMvc.perform(get("/api/v1/teams/77/members/active/enrichment").with(jwtFor(USER_ID)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.teamId").value(77))
                .andExpect(jsonPath("$.members[0].playerUuid").value(OTHER_USER_ID.toString()))
                .andExpect(jsonPath("$.members[0].rating.hybridOVR").value(0))
                .andExpect(jsonPath("$.members[0].rating.totalMatchesPlayed").value(0))
                .andExpect(jsonPath("$.members[0].rating.roleBreakdown.ATAQUE").value(0))
                .andExpect(jsonPath("$.members[0].ratingStatus").value("rated"))
                .andExpect(jsonPath("$.members[0].ratingUnavailable").value(false))
                .andExpect(jsonPath("$.members[0].email").doesNotExist())
                .andExpect(jsonPath("$.members[0].alias").doesNotExist());
        when(teamService.getActiveMemberEnrichment(78L)).thenReturn(Optional.empty());
        mockMvc.perform(get("/api/v1/teams/78/members/active/enrichment").with(jwtFor(USER_ID)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode").value("TEAM_NOT_FOUND"))
                .andExpect(jsonPath("$.members").doesNotExist());
        when(teamService.getActiveMemberEnrichment(79L)).thenThrow(new TeamService.RosterSnapshotChangedException());
        mockMvc.perform(get("/api/v1/teams/79/members/active/enrichment").with(jwtFor(USER_ID)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("ROSTER_CHANGED"))
                .andExpect(jsonPath("$.members").doesNotExist());
    }

    @Test
    void teamRoutesKeepFrontendContract() throws Exception {
        TeamResponse team = teamResponse(77L, "Atleta FC");
        TeamActiveMemberResponse member = new TeamActiveMemberResponse(
                USER_ID,
                "Demo10",
                PlayerRole.CAPITAN,
                9L,
                "Delantero",
                BigDecimal.valueOf(82.5)
        );

        member.setTeamGoals(0L);
        member.setTeamMatches(3L);
        member.setTotalGoals(12L);
        when(teamService.createTeam(any())).thenReturn(team);
        when(teamService.getTeamsByCreator(USER_ID)).thenReturn(List.of(team));
        when(teamService.getTeamsByPlayer(USER_ID)).thenReturn(List.of(team));
        when(teamService.getActiveMembersByTeam(77L)).thenReturn(List.of(member));

        mockMvc.perform(post("/api/v1/teams")
                        .with(jwtFor(USER_ID))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of(
                                "nombre", "Atleta FC",
                                "creadorUuid", USER_ID.toString()
                        ))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(77))
                .andExpect(jsonPath("$.nombre").value("Atleta FC"))
                .andExpect(jsonPath("$.creador.atletaUuid").value(USER_ID.toString()));

        mockMvc.perform(get("/api/v1/teams/by-creator/{creatorUuid}", USER_ID)
                        .with(jwtFor(USER_ID)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(77));

        mockMvc.perform(get("/api/v1/teams/by-player/{playerUuid}", USER_ID)
                        .with(jwtFor(USER_ID)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].nombre").value("Atleta FC"));

        mockMvc.perform(get("/api/v1/teams/{teamId}/members/active", 77L)
                        .with(jwtFor(USER_ID)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].playerUuid").value(USER_ID.toString()))
                .andExpect(jsonPath("$[0].primaryPositionName").value("Delantero"))
                .andExpect(jsonPath("$[0].ovr").value(82.5))
                .andExpect(jsonPath("$[0].teamGoals").value(0))
                .andExpect(jsonPath("$[0].teamMatches").value(3))
                .andExpect(jsonPath("$[0].totalGoals").value(12));

        mockMvc.perform(delete("/api/v1/teams/{teamId}", 77L)
                        .with(jwtFor(USER_ID))
                        .param("actorUuid", USER_ID.toString()))
                .andExpect(status().isNoContent());

        verify(teamService).deleteTeam(77L, USER_ID);
    }

    @Test
    void teamLeaderboardUsesAuthenticatedViewerAndStableContract() throws Exception {
        when(teamLeaderboardService.getLeaderboard(77L, USER_ID)).thenReturn(List.of(
                new TeamLeaderboardEntryResponse(1, USER_ID, "Demo10", BigDecimal.valueOf(82.5), 9, true, 2L, 3L, 1L, List.of("VICTORIA", "EMPATE")),
                new TeamLeaderboardEntryResponse(2, OTHER_USER_ID, "Rival9", null, 0, false)
        ));

        mockMvc.perform(get("/api/v1/teams/{teamId}/leaderboard", 77L).with(jwtFor(USER_ID)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].playerProfileId").value(USER_ID.toString()))
                .andExpect(jsonPath("$[0].score").value(82.5))
                .andExpect(jsonPath("$[0].goalsScored").value(2))
                .andExpect(jsonPath("$[0].assistsMade").value(3))
                .andExpect(jsonPath("$[0].mvpCount").value(1))
                .andExpect(jsonPath("$[0].recentResults[1]").value("EMPATE"))
                .andExpect(jsonPath("$[1].rated").value(false))
                .andExpect(jsonPath("$[1].score").doesNotExist());

        verify(teamLeaderboardService).getLeaderboard(77L, USER_ID);
    }

    @Test
    void teamExternalRecordKeepsInternalMatchesOutOfTheCompetitiveContract() throws Exception {
        when(teamLeaderboardService.getExternalRecord(77L, USER_ID)).thenReturn(
                new TeamExternalRecordResponse(77L, "Atleta FC", 8, 5, 1, 2, 16));

        mockMvc.perform(get("/api/v1/teams/{teamId}/external-record", 77L).with(jwtFor(USER_ID)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.teamId").value(77))
                .andExpect(jsonPath("$.wins").value(5))
                .andExpect(jsonPath("$.matchesPlayed").value(8))
                .andExpect(jsonPath("$.points").value(16));

        verify(teamLeaderboardService).getExternalRecord(77L, USER_ID);
    }

    @Test
    void teamLeaderboardReturnsForbiddenForNonMembers() throws Exception {
        when(teamLeaderboardService.getLeaderboard(77L, USER_ID))
                .thenThrow(new AccessDeniedException("No pertenece al equipo"));

        mockMvc.perform(get("/api/v1/teams/{teamId}/leaderboard", 77L).with(jwtFor(USER_ID)))
                .andExpect(status().isForbidden());
    }

    @Test
    void matchAndMvpRoutesKeepFrontendContract() throws Exception {
        MatchResponse match = matchResponse(42L);
        MatchClosePreviewResponse preview = new MatchClosePreviewResponse();
        preview.setMatchId(42L);
        preview.setFinalScoreLocal(2);
        preview.setFinalScoreAway(1);

        MatchMvpResponse mvp = new MatchMvpResponse();
        mvp.setMatchId(42L);
        mvp.setOpen(true);

        when(matchService.createMatch(any())).thenReturn(match);
        when(matchService.getMatchById(42L)).thenReturn(match);
        when(matchService.getMatchesByPlayer(USER_ID)).thenReturn(List.of(match));
        when(matchService.getMatchesByPlayerOrCreator(USER_ID)).thenReturn(List.of(match));
        when(matchService.changeMatchStatus(42L, MatchStatus.FINALIZADO, USER_ID)).thenReturn(match);
        when(matchService.updateTeamAssignments(eq(42L), eq(USER_ID), any(), any())).thenReturn(match);
        when(matchService.getClosePreview(eq(42L), any(), eq(USER_ID))).thenReturn(preview);
        when(matchMvpService.getMvpState(42L, USER_ID)).thenReturn(mvp);
        when(matchMvpService.vote(42L, USER_ID, OTHER_USER_ID)).thenReturn(mvp);

        mockMvc.perform(post("/api/v1/matches")
                        .with(jwtFor(USER_ID))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of(
                                "creadorUuid", USER_ID.toString(),
                                "modalidad", "CINCO_VS_CINCO",
                                "categoriaGenero", "MIXTO",
                                "fechaHoraProgramada", "2026-05-07T20:00:00"
                        ))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(42))
                .andExpect(jsonPath("$.modalidad").value("CINCO_VS_CINCO"))
                .andExpect(jsonPath("$.categoriaGenero").value("MIXTO"));

        mockMvc.perform(get("/api/v1/matches/{matchId}", 42L)
                        .with(jwtFor(USER_ID)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(42));

        mockMvc.perform(get("/api/v1/matches/by-player/{playerUuid}", USER_ID)
                        .with(jwtFor(USER_ID)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(42));

        mockMvc.perform(get("/api/v1/matches/by-player-or-creator/{playerUuid}", USER_ID)
                        .with(jwtFor(USER_ID)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(42));

        mockMvc.perform(put("/api/v1/matches/{matchId}/status", 42L)
                        .with(jwtFor(USER_ID))
                        .param("status", "FINALIZADO")
                        .param("actorUuid", USER_ID.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.estado").value("CREADO"));

        mockMvc.perform(put("/api/v1/matches/{matchId}/teams/assignment", 42L)
                        .with(jwtFor(USER_ID))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of(
                                "actorUuid", USER_ID.toString(),
                                "homePlayerUuids", List.of(USER_ID.toString()),
                                "awayPlayerUuids", List.of(OTHER_USER_ID.toString())
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(42));

        mockMvc.perform(post("/api/v1/matches/{matchId}/close/preview", 42L)
                        .with(jwtFor(USER_ID))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of(
                                "finalScoreLocal", 2,
                                "finalScoreAway", 1
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.matchId").value(42))
                .andExpect(jsonPath("$.finalScoreLocal").value(2));

        mockMvc.perform(get("/api/v1/matches/{matchId}/mvp", 42L)
                        .with(jwtFor(USER_ID)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.matchId").value(42))
                .andExpect(jsonPath("$.open").value(true));

        mockMvc.perform(post("/api/v1/matches/{matchId}/mvp/vote", 42L)
                        .with(jwtFor(USER_ID))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("votedUserId", OTHER_USER_ID.toString()))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.matchId").value(42));
    }

    @Test
    void liveStreamAuthorizesJwtViewerBeforeSubscribing() throws Exception {
        when(matchLiveEventService.subscribe(42L)).thenReturn(new SseEmitter());

        mockMvc.perform(get("/api/v1/matches/{matchId}/live", 42L)
                        .with(jwtFor(USER_ID)))
                .andExpect(status().isOk());

        verify(matchService).requireLiveStreamAccess(42L, USER_ID);
        verify(matchLiveEventService).subscribe(42L);
    }

    @Test
    void sensitiveRoutesUseJwtSubjectInsteadOfClientActorUuid() throws Exception {
        MatchResponse match = matchResponse(42L);
        MatchEventResponse event = matchEventResponse(500L);
        MatchMvpResponse mvp = new MatchMvpResponse();
        mvp.setMatchId(42L);

        when(matchService.createMatch(any())).thenReturn(match);
        when(matchService.changeMatchStatus(42L, MatchStatus.FINALIZADO, USER_ID)).thenReturn(match);
        when(matchService.updateTeamAssignments(eq(42L), eq(USER_ID), any(), any())).thenReturn(match);
        when(matchService.getClosePreview(eq(42L), any(), eq(USER_ID))).thenReturn(new MatchClosePreviewResponse());
        when(matchService.registerEvent(any())).thenReturn(event);
        when(matchMvpService.vote(42L, USER_ID, OTHER_USER_ID)).thenReturn(mvp);

        mockMvc.perform(post("/api/v1/matches")
                        .with(jwtFor(USER_ID))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of(
                                "creadorUuid", OTHER_USER_ID.toString(),
                                "modalidad", "CINCO_VS_CINCO",
                                "categoriaGenero", "MIXTO",
                                "fechaHoraProgramada", "2026-05-07T20:00:00"
                        ))))
                .andExpect(status().isCreated());

        ArgumentCaptor<com.atleta.demo.dto.request.CreateMatchRequest> createMatchCaptor =
                ArgumentCaptor.forClass(com.atleta.demo.dto.request.CreateMatchRequest.class);
        verify(matchService).createMatch(createMatchCaptor.capture());
        assertEquals(USER_ID, createMatchCaptor.getValue().getCreadorUuid());

        mockMvc.perform(put("/api/v1/matches/{matchId}/status", 42L)
                        .with(jwtFor(USER_ID))
                        .param("status", "FINALIZADO")
                        .param("actorUuid", OTHER_USER_ID.toString()))
                .andExpect(status().isOk());
        verify(matchService).changeMatchStatus(42L, MatchStatus.FINALIZADO, USER_ID);

        mockMvc.perform(put("/api/v1/matches/{matchId}/teams/assignment", 42L)
                        .with(jwtFor(USER_ID))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of(
                                "actorUuid", OTHER_USER_ID.toString(),
                                "homePlayerUuids", List.of(USER_ID.toString()),
                                "awayPlayerUuids", List.of(OTHER_USER_ID.toString())
                        ))))
                .andExpect(status().isOk());
        verify(matchService).updateTeamAssignments(eq(42L), eq(USER_ID), any(), any());

        mockMvc.perform(post("/api/v1/matches/{matchId}/close/preview", 42L)
                        .with(jwtFor(USER_ID))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of(
                                "finalScoreLocal", 2,
                                "finalScoreAway", 1
                        ))))
                .andExpect(status().isOk());
        verify(matchService).getClosePreview(eq(42L), any(), eq(USER_ID));

        mockMvc.perform(post("/api/v1/matches/events")
                        .with(jwtFor(USER_ID))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of(
                                "matchId", 42,
                                "playerUuid", OTHER_USER_ID.toString(),
                                "teamId", 77,
                                "eventType", "GOL",
                                "registeredByUuid", OTHER_USER_ID.toString(),
                                "minuto", 12
                        ))))
                .andExpect(status().isCreated());

        ArgumentCaptor<CreateMatchEventRequest> eventCaptor =
                ArgumentCaptor.forClass(CreateMatchEventRequest.class);
        verify(matchService).registerEvent(eventCaptor.capture());
        assertEquals(USER_ID, eventCaptor.getValue().getRegisteredByUuid());

        mockMvc.perform(post("/api/v1/matches/{matchId}/mvp/vote", 42L)
                        .with(jwtFor(USER_ID))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("votedUserId", OTHER_USER_ID.toString()))))
                .andExpect(status().isOk());
        verify(matchMvpService).vote(42L, USER_ID, OTHER_USER_ID);
    }

    @Test
    void socialMatchInviteRoutesUseJwtSubjectAsViewer() throws Exception {
        SocialRequestResponse invite = new SocialRequestResponse();
        invite.setId(800L);
        invite.setType("MATCH_INVITE");
        invite.setRequesterUuid(USER_ID);
        invite.setTargetUuid(OTHER_USER_ID);
        invite.setMatchId(42L);

        when(socialService.getMatchInvitesByMatch(42L, USER_ID)).thenReturn(List.of(invite));

        mockMvc.perform(get("/api/v1/social/match-invites/by-match/{matchId}", 42L)
                        .with(jwtFor(USER_ID)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(800))
                .andExpect(jsonPath("$[0].matchId").value(42));

        verify(socialService).getMatchInvitesByMatch(42L, USER_ID);
    }

    @Test
    void socialMatchInviteDecisionExplainsMissingTeam() throws Exception {
        when(socialService.respondMatchInvite(org.mockito.ArgumentMatchers.eq(801L), any()))
                .thenThrow(new com.atleta.demo.exception.MatchTeamRequiredException());
        mockMvc.perform(put("/api/v1/social/match-invites/{id}/decision", 801L)
                        .with(jwtFor(USER_ID))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"accept\":true}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("MATCH_TEAM_REQUIRED"));
    }

    @Test
    void socialMatchInviteDecisionReturnsForbiddenForNonRecipient() throws Exception {
        when(socialService.respondMatchInvite(org.mockito.ArgumentMatchers.eq(801L), any()))
                .thenThrow(new AccessDeniedException("Solo el receptor"));

        mockMvc.perform(put("/api/v1/social/match-invites/{id}/decision", 801L)
                        .with(jwtFor(USER_ID))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"accept\":true}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("ACCESS_DENIED"));
    }

    @Test
    void socialMatchInviteWritesUseJwtSubjectAsRequester() throws Exception {
        SocialRequestResponse invite = new SocialRequestResponse();
        invite.setId(801L);
        invite.setType("MATCH_INVITE");
        invite.setRequesterUuid(USER_ID);
        invite.setTargetUuid(OTHER_USER_ID);
        invite.setMatchId(42L);

        when(socialService.createMatchInvite(any(CreateMatchInviteRequest.class))).thenReturn(invite);
        when(socialService.createMatchInvitesBatch(any(CreateMatchInvitesBatchRequest.class))).thenReturn(List.of(invite));
        when(socialService.createMatchInvitesBatchDetailed(any(CreateMatchInvitesBatchRequest.class)))
                .thenReturn(List.of(new MatchInviteDeliveryResponse(
                        OTHER_USER_ID,
                        MatchInviteDeliveryResponse.DeliveryStatus.SENT,
                        invite,
                        null
                )));

        mockMvc.perform(post("/api/v1/social/match-invites")
                        .with(jwtFor(USER_ID))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of(
                                "matchId", 42,
                                "teamId", 77,
                                "requesterUuid", OTHER_USER_ID.toString(),
                                "targetUuid", OTHER_USER_ID.toString()
                        ))))
                .andExpect(status().isCreated());

        ArgumentCaptor<CreateMatchInviteRequest> inviteCaptor =
                ArgumentCaptor.forClass(CreateMatchInviteRequest.class);
        verify(socialService).createMatchInvite(inviteCaptor.capture());
        assertEquals(USER_ID, inviteCaptor.getValue().getRequesterUuid());

        mockMvc.perform(post("/api/v1/social/match-invites/batch")
                        .with(jwtFor(USER_ID))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of(
                                "matchId", 42,
                                "teamId", 77,
                                "requesterUuid", OTHER_USER_ID.toString(),
                                "targetUuids", List.of(OTHER_USER_ID.toString())
                        ))))
                .andExpect(status().isCreated());

        ArgumentCaptor<CreateMatchInvitesBatchRequest> batchCaptor =
                ArgumentCaptor.forClass(CreateMatchInvitesBatchRequest.class);
        verify(socialService).createMatchInvitesBatch(batchCaptor.capture());
        assertEquals(USER_ID, batchCaptor.getValue().getRequesterUuid());

        mockMvc.perform(post("/api/v1/social/match-invites/batch/detailed")
                        .with(jwtFor(USER_ID))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of(
                                "matchId", 42,
                                "teamId", 77,
                                "requesterUuid", OTHER_USER_ID.toString(),
                                "targetUuids", List.of(OTHER_USER_ID.toString())
                        ))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$[0].status").value("SENT"));

        ArgumentCaptor<CreateMatchInvitesBatchRequest> detailedCaptor =
                ArgumentCaptor.forClass(CreateMatchInvitesBatchRequest.class);
        verify(socialService).createMatchInvitesBatchDetailed(detailedCaptor.capture());
        assertEquals(USER_ID, detailedCaptor.getValue().getRequesterUuid());
    }

    @Test
    void teamDeleteRejectsActorUuidDifferentFromJwtSubject() throws Exception {
        mockMvc.perform(delete("/api/v1/teams/{teamId}", 77L)
                        .with(jwtFor(USER_ID))
                        .param("actorUuid", OTHER_USER_ID.toString()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("ACCESS_DENIED"));

        verify(teamService, never()).deleteTeam(any(), any());
    }

    @Test
    void ratingsRoutesKeepFrontendContract() throws Exception {
        PlayerProfile profile = playerProfile(USER_ID, "Demo10");
        PlayerRating rating = playerRating(profile);
        RatingHistory history = ratingHistory(rating);
        RatingService.PlayerOverallStats stats = overallStats(USER_ID);
        LeaderboardEntryResponse leaderboardEntry = leaderboardEntry(USER_ID);

        when(ratingService.getPlayerRatings(USER_ID)).thenReturn(List.of(rating));
        when(ratingService.getRatingHistory(USER_ID)).thenReturn(List.of(history));
        when(ratingService.initializeBaseRatings(USER_ID)).thenReturn(List.of(rating));
        when(ratingService.calculateCompleteOverall(USER_ID)).thenReturn(stats);
        when(ratingService.getLeaderboard(RoleType.ATAQUE, null)).thenReturn(List.of(leaderboardEntry));
        when(playerProfileRepository.findById(USER_ID)).thenReturn(Optional.of(profile));

        mockMvc.perform(get("/api/v1/ratings/player/{playerProfileId}", USER_ID)
                        .with(jwtFor(USER_ID)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].playerProfileId").value(USER_ID.toString()))
                .andExpect(jsonPath("$[0].roleType").value("ATAQUE"));

        mockMvc.perform(get("/api/v1/ratings/player/{playerProfileId}/history", USER_ID)
                        .with(jwtFor(USER_ID)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].playerProfileId").value(USER_ID.toString()))
                .andExpect(jsonPath("$[0].matchResult").value("GANADO"));

        mockMvc.perform(post("/api/v1/ratings/player/{playerProfileId}/initialize-base", USER_ID)
                        .with(jwtFor(USER_ID)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].currentRating").value(72));

        mockMvc.perform(get("/api/v1/ratings/player/{playerProfileId}/overall", USER_ID)
                        .with(jwtFor(USER_ID)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.playerProfileId").value(USER_ID.toString()))
                .andExpect(jsonPath("$.alias").value("Demo10"))
                .andExpect(jsonPath("$.hybridOVR").value(72))
                .andExpect(jsonPath("$.roleBreakdown.ATAQUE").value(72));

        mockMvc.perform(get("/api/v1/ratings/leaderboard")
                        .with(jwtFor(USER_ID))
                        .param("roleType", "ATAQUE"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].playerProfileId").value(USER_ID.toString()))
                .andExpect(jsonPath("$[0].alias").value("Demo10"));
    }

    @Test
    void ratingPersonalRoutesRejectOtherPlayerUuid() throws Exception {
        mockMvc.perform(get("/api/v1/ratings/player/{playerProfileId}", OTHER_USER_ID)
                        .with(jwtFor(USER_ID)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("ACCESS_DENIED"));

        mockMvc.perform(post("/api/v1/ratings/player/{playerProfileId}/initialize-base", OTHER_USER_ID)
                        .with(jwtFor(USER_ID)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("ACCESS_DENIED"));

        mockMvc.perform(post("/api/v1/ratings/update")
                        .with(jwtFor(USER_ID))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of(
                                "matchId", 42,
                                "performances", List.of(Map.of(
                                        "playerProfileId", OTHER_USER_ID.toString(),
                                        "roleType", "ATAQUE",
                                        "priorityLevel", "PRINCIPAL",
                                        "goalsScored", 1,
                                        "assistsMade", 0,
                                        "goalsConceded", 0,
                                        "wasMvp", false,
                                        "matchResult", "GANADO"
                                ))
                        ))))
                .andExpect(status().isForbidden());

        verify(ratingService, never()).initializeBaseRatings(OTHER_USER_ID);
        verify(ratingService, never()).updatePlayerRatings(eq(42L), any());
    }

    private String json(Object value) throws Exception {
        return objectMapper.writeValueAsString(value);
    }

    @Test
    void rotativeGoalkeeperManualWriteIsForbidden() throws Exception {
        mockMvc.perform(post("/api/v1/ratings/update-rotative-goalkeeper")
                        .with(jwtFor(USER_ID))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"matchId\":42,\"matchResult\":\"GANADO\"}"))
                .andExpect(status().isForbidden());

        verify(ratingService, never()).updateRotativeGoalkeeperRatings(any(), any());
    }

    private SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor jwtFor(UUID subject) {
        return jwt().jwt(jwt -> jwt.subject(subject.toString()));
    }

    private Athlete athlete(UUID uuid, String email, String nombre) {
        Athlete athlete = new Athlete();
        athlete.setAtletaUuid(uuid);
        athlete.setEmail(email);
        athlete.setNombre(nombre);
        athlete.setGenero(GenderType.MASCULINO);
        return athlete;
    }

    private PlayerProfileResponse profileResponse(UUID uuid, String alias) {
        return new PlayerProfileResponse(uuid, alias, GenderType.MASCULINO, 100, LocalDateTime.now());
    }

    private TeamResponse teamResponse(Long id, String nombre) {
        return new TeamResponse(id, nombre, null, null, profileResponse(USER_ID, "Demo10"), LocalDateTime.now());
    }

    private MatchResponse matchResponse(Long id) {
        MatchResponse response = new MatchResponse();
        response.setId(id);
        response.setModalidad(MatchMode.CINCO_VS_CINCO);
        response.setCategoriaGenero(MatchGenderCategory.MIXTO);
        response.setFechaHoraProgramada(LocalDateTime.of(2026, 5, 7, 20, 0));
        response.setCreador(profileResponse(USER_ID, "Demo10"));
        response.setEstado(MatchStatus.CREADO);
        response.setCreatedAt(LocalDateTime.now());
        return response;
    }

    private MatchEventResponse matchEventResponse(Long id) {
        MatchEventResponse response = new MatchEventResponse();
        response.setId(id);
        response.setPlayer(profileResponse(OTHER_USER_ID, "Rival9"));
        response.setTeam(teamResponse(77L, "Atleta FC"));
        response.setEventType(EventType.GOL);
        response.setMinuto(12);
        response.setConfirmedByLocal(false);
        response.setConfirmedByVisitante(false);
        response.setCreatedAt(LocalDateTime.now());
        return response;
    }

    private PlayerProfile playerProfile(UUID uuid, String alias) {
        PlayerProfile profile = new PlayerProfile();
        profile.setAtletaUuid(uuid);
        profile.setAlias(alias);
        return profile;
    }

    private PlayerRating playerRating(PlayerProfile profile) {
        PlayerRating rating = new PlayerRating(profile, RoleType.ATAQUE, PriorityLevel.PRINCIPAL, BigDecimal.valueOf(72));
        rating.setId(10L);
        rating.setMatchesPlayed(5);
        return rating;
    }

    private RatingHistory ratingHistory(PlayerRating rating) {
        Match match = new Match();
        match.setId(42L);
        RatingHistory history = new RatingHistory(
                rating,
                match,
                BigDecimal.valueOf(70),
                BigDecimal.valueOf(72),
                BigDecimal.valueOf(2),
                2,
                1,
                true,
                MatchResultType.GANADO
        );
        history.setId(99L);
        return history;
    }

    private RatingService.PlayerOverallStats overallStats(UUID playerProfileId) {
        RatingService.PlayerOverallStats stats = new RatingService.PlayerOverallStats();
        stats.setPlayerProfileId(playerProfileId);
        stats.setHybridOVR(BigDecimal.valueOf(72));
        stats.setWeightedOVR(BigDecimal.valueOf(71));
        stats.setSimpleOVR(BigDecimal.valueOf(70));
        stats.setClassification("INTERMEDIO");
        stats.setVersatilityIndex(BigDecimal.valueOf(0.65));
        stats.setConsistencyScore(BigDecimal.valueOf(0.8));
        stats.setBestRole(RoleType.ATAQUE);
        stats.setBestRoleRating(BigDecimal.valueOf(72));
        stats.setRoleBreakdown(java.util.Map.of(RoleType.ATAQUE, BigDecimal.valueOf(72)));
        stats.setTotalRatings(1);
        stats.setTotalMatchesPlayed(5);
        return stats;
    }

    private LeaderboardEntryResponse leaderboardEntry(UUID playerProfileId) {
        LeaderboardEntryResponse entry = new LeaderboardEntryResponse();
        entry.setPlayerProfileId(playerProfileId);
        entry.setPlayerId(playerProfileId.toString());
        entry.setAlias("Demo10");
        entry.setName("Jugador Demo");
        entry.setScore(BigDecimal.valueOf(72));
        entry.setRating(BigDecimal.valueOf(72));
        entry.setRoleType(RoleType.ATAQUE);
        entry.setMatchesPlayed(5);
        return entry;
    }
}

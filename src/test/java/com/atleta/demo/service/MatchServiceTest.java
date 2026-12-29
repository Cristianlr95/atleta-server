package com.atleta.demo.service;

import com.atleta.demo.dto.request.CreateMatchRequest;
import com.atleta.demo.dto.request.CreateMatchEventRequest;
import com.atleta.demo.dto.request.JoinMatchRequest;
import com.atleta.demo.dto.request.MatchClosePreviewRequest;
import com.atleta.demo.dto.response.MatchResponse;
import com.atleta.demo.dto.response.MatchPlayerResponse;
import com.atleta.demo.entity.*;
import com.atleta.demo.enums.EventType;
import com.atleta.demo.enums.MatchMode;
import com.atleta.demo.enums.MatchType;
import com.atleta.demo.enums.MatchTeamSide;
import com.atleta.demo.enums.MatchStatus;
import com.atleta.demo.enums.PlayerRole;
import com.atleta.demo.repository.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.access.AccessDeniedException;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * Tests unitarios para MatchService.
 * Valida la lógica de negocio para gestión de partidos, participación y eventos.
 */
@ExtendWith(MockitoExtension.class)
@TestInstance(TestInstance.Lifecycle.PER_METHOD)
class MatchServiceTest {

    @Mock
    private MatchRepository matchRepository;

    @Mock
    private MatchTeamRepository matchTeamRepository;

    @Mock
    private MatchPlayerRepository matchPlayerRepository;

    @Mock
    private MatchEventRepository matchEventRepository;

    @Mock
    private PlayerProfileRepository playerProfileRepository;

    @Mock
    private TeamRepository teamRepository;

    @Mock
    private PositionRepository positionRepository;

    @Mock
    private TeamMemberRepository teamMemberRepository;

    @Mock
    private PlayerPositionRepository playerPositionRepository;

    @Mock
    private PlayerHistoryRepository playerHistoryRepository;

    @Mock
    private RatingService ratingService;

    @Spy
    private MatchRosterPolicy matchRosterPolicy = new MatchRosterPolicy();

    private MatchStatusPolicy matchStatusPolicy;
    private MatchFinalScoreService matchFinalScoreService;
    private MatchPlayerHistoryService matchPlayerHistoryService;
    private MatchPendingEventClosureService matchPendingEventClosureService;

    private MatchService matchService;

    private CreateMatchRequest validCreateRequest;
    private JoinMatchRequest validJoinRequest;
    private PlayerProfile samplePlayer;
    private Team sampleTeam;
    private Position samplePosition;
    private Match sampleMatch;

    @Test
    void liveStreamAllowsCreator() {
        when(matchRepository.findById(1L)).thenReturn(Optional.of(sampleMatch));
        when(matchPlayerRepository.findByMatchAndPlayerAtletaUuid(sampleMatch, samplePlayer.getAtletaUuid()))
                .thenReturn(Optional.empty());

        assertDoesNotThrow(() -> matchService.requireLiveStreamAccess(1L, samplePlayer.getAtletaUuid()));
    }

    @Test
    void liveStreamAllowsParticipant() {
        PlayerProfile participant = new PlayerProfile();
        participant.setAtletaUuid(UUID.randomUUID());
        when(matchRepository.findById(1L)).thenReturn(Optional.of(sampleMatch));
        when(matchPlayerRepository.findByMatchAndPlayerAtletaUuid(sampleMatch, participant.getAtletaUuid()))
                .thenReturn(Optional.of(new MatchPlayer()));

        assertDoesNotThrow(() -> matchService.requireLiveStreamAccess(1L, participant.getAtletaUuid()));
    }

    @Test
    void liveStreamRejectsOutsider() {
        UUID outsider = UUID.randomUUID();
        when(matchRepository.findById(1L)).thenReturn(Optional.of(sampleMatch));
        when(matchPlayerRepository.findByMatchAndPlayerAtletaUuid(sampleMatch, outsider))
                .thenReturn(Optional.empty());

        assertThrows(AccessDeniedException.class,
                () -> matchService.requireLiveStreamAccess(1L, outsider));
    }

    @BeforeEach
    void setUp() {
        matchStatusPolicy = new MatchStatusPolicy();
        matchFinalScoreService = new MatchFinalScoreService(
                matchEventRepository,
                matchPlayerRepository,
                matchTeamRepository
        );
        matchPlayerHistoryService = new MatchPlayerHistoryService(
                matchPlayerRepository,
                matchEventRepository,
                matchTeamRepository,
                playerHistoryRepository,
                playerPositionRepository
        );
        matchPendingEventClosureService = new MatchPendingEventClosureService(
                matchEventRepository,
                matchTeamRepository
        );
        matchService = new MatchService(
                matchRepository,
                matchTeamRepository,
                matchPlayerRepository,
                matchEventRepository,
                playerProfileRepository,
                teamRepository,
                positionRepository,
                teamMemberRepository,
                playerPositionRepository,
                ratingService,
                matchStatusPolicy,
                matchFinalScoreService,
                matchPlayerHistoryService,
                matchPendingEventClosureService,
                matchRosterPolicy,
                new MatchPostMatchRatingService(
                        matchTeamRepository,
                        matchPlayerRepository,
                        matchEventRepository,
                        ratingService
                ),
                new MatchResponseMapper(
                        matchTeamRepository,
                        matchPlayerRepository,
                        matchEventRepository,
                        matchStatusPolicy
                ),
                new MatchQueryService(
                        matchRepository,
                        matchTeamRepository,
                        matchPlayerRepository,
                        matchEventRepository,
                        playerProfileRepository,
                        teamRepository,
                        positionRepository,
                        playerPositionRepository,
                        new MatchAutomatedStatusService(
                                matchRepository,
                                matchTeamRepository,
                                matchPlayerRepository,
                                matchPlayerHistoryService,
                                new MatchRosterPolicy()
                        ),
                        new MatchResponseMapper(
                                matchTeamRepository,
                                matchPlayerRepository,
                                matchEventRepository,
                                matchStatusPolicy
                        )
                )
        );

        UUID playerId = UUID.randomUUID();
        
        samplePlayer = new PlayerProfile();
        samplePlayer.setAtletaUuid(playerId);
        samplePlayer.setAlias("TestPlayer");
        samplePlayer.setTrustScore(100);

        sampleTeam = new Team();
        sampleTeam.setId(1L);
        sampleTeam.setNombre("Test Team");
        sampleTeam.setCreador(samplePlayer);

        samplePosition = new Position();
        samplePosition.setId(1L);
        samplePosition.setNombre("Delantero");

        validCreateRequest = new CreateMatchRequest();
        validCreateRequest.setModalidad(MatchMode.CINCO_VS_CINCO);
        validCreateRequest.setFechaHoraProgramada(LocalDateTime.now().plusDays(1));
        validCreateRequest.setLatitud(new BigDecimal("40.7128"));
        validCreateRequest.setLongitud(new BigDecimal("-74.0060"));
        validCreateRequest.setCuota(new BigDecimal("25.00"));
        validCreateRequest.setCreadorUuid(playerId);

        sampleMatch = new Match();
        sampleMatch.setId(1L);
        sampleMatch.setModalidad(MatchMode.CINCO_VS_CINCO);
        sampleMatch.setFechaHoraProgramada(validCreateRequest.getFechaHoraProgramada());
        sampleMatch.setLatitud(validCreateRequest.getLatitud());
        sampleMatch.setLongitud(validCreateRequest.getLongitud());
        sampleMatch.setCuota(validCreateRequest.getCuota());
        sampleMatch.setCreador(samplePlayer);
        sampleMatch.setEstado(MatchStatus.CREADO);

        validJoinRequest = new JoinMatchRequest();
        validJoinRequest.setPlayerUuid(playerId);
        validJoinRequest.setMatchId(1L);
        validJoinRequest.setTeamId(1L);
        validJoinRequest.setPositionId(1L);
        validJoinRequest.setRol(PlayerRole.JUGADOR);
    }

    @Test
    void createMatch_ValidRequest_ShouldCreateMatch() {
        // Arrange
        when(playerProfileRepository.findById(validCreateRequest.getCreadorUuid())).thenReturn(Optional.of(samplePlayer));
        when(matchRepository.save(any(Match.class))).thenReturn(sampleMatch);
        when(matchTeamRepository.findByMatch(sampleMatch)).thenReturn(java.util.Collections.emptyList());
        when(matchPlayerRepository.findByMatch(sampleMatch)).thenReturn(java.util.Collections.emptyList());
        when(matchEventRepository.findByMatchOrderByCreatedAt(sampleMatch)).thenReturn(java.util.Collections.emptyList());

        // Act
        MatchResponse response = matchService.createMatch(validCreateRequest);

        // Assert
        assertNotNull(response);
        assertEquals(sampleMatch.getModalidad(), response.getModalidad());
        assertEquals(sampleMatch.getFechaHoraProgramada(), response.getFechaHoraProgramada());
        assertEquals(sampleMatch.getLatitud(), response.getLatitud());
        assertEquals(sampleMatch.getLongitud(), response.getLongitud());
        assertEquals(sampleMatch.getCuota(), response.getCuota());
        assertEquals(MatchStatus.CREADO, response.getEstado());

        verify(playerProfileRepository).findById(validCreateRequest.getCreadorUuid());
        verify(matchRepository).save(any(Match.class));
    }

    @Test
    void createMatch_CreatorNotFound_ShouldThrowException() {
        // Arrange
        when(playerProfileRepository.findById(validCreateRequest.getCreadorUuid())).thenReturn(Optional.empty());

        // Act & Assert
        IllegalArgumentException exception = assertThrows(
                IllegalArgumentException.class,
                () -> matchService.createMatch(validCreateRequest)
        );

        assertEquals("Creador no encontrado: " + validCreateRequest.getCreadorUuid(), exception.getMessage());
        verify(playerProfileRepository).findById(validCreateRequest.getCreadorUuid());
        verify(matchRepository, never()).save(any(Match.class));
    }

    @ParameterizedTest
    @CsvSource({"JUGADOR,JUGADOR", "CAPITAN,JUGADOR", "DT,DT"})
    void joinMatchPersistsOnlyRolesAllowedForSelfEnrollment(PlayerRole requestedRole, PlayerRole expectedRole) {
        // Arrange
        validJoinRequest.setRol(requestedRole);
        when(matchRepository.findByIdForUpdate(validJoinRequest.getMatchId())).thenReturn(Optional.of(sampleMatch));
        when(playerProfileRepository.findById(validJoinRequest.getPlayerUuid())).thenReturn(Optional.of(samplePlayer));
        when(teamRepository.findById(validJoinRequest.getTeamId())).thenReturn(Optional.of(sampleTeam));
        when(positionRepository.findById(validJoinRequest.getPositionId())).thenReturn(Optional.of(samplePosition));
        when(matchPlayerRepository.existsByMatchAndPlayer(sampleMatch, samplePlayer)).thenReturn(false);
        when(matchTeamRepository.existsByMatchAndTeam(sampleMatch, sampleTeam)).thenReturn(true);
        
        when(matchPlayerRepository.save(any(MatchPlayer.class))).thenAnswer(invocation -> {
            MatchPlayer participation = invocation.getArgument(0);
            assertEquals(expectedRole, participation.getRol());
            participation.setId(1L);
            return participation;
        });

        // Act
        MatchPlayerResponse response = matchService.joinMatch(validJoinRequest);

        // Assert
        assertNotNull(response);
        assertEquals(expectedRole, response.getRol());
        assertFalse(response.getConfirmado()); // Initially not confirmed

        verify(matchRepository).findByIdForUpdate(validJoinRequest.getMatchId());
        verify(playerProfileRepository).findById(validJoinRequest.getPlayerUuid());
        verify(teamRepository).findById(validJoinRequest.getTeamId());
        verify(positionRepository).findById(validJoinRequest.getPositionId());
        verify(matchPlayerRepository).existsByMatchAndPlayer(sampleMatch, samplePlayer);
        verify(matchTeamRepository).existsByMatchAndTeam(sampleMatch, sampleTeam);
        verify(matchPlayerRepository).save(any(MatchPlayer.class));
    }

    @Test
    void joinMatch_MatchNotFound_ShouldThrowException() {
        // Arrange
        when(matchRepository.findByIdForUpdate(validJoinRequest.getMatchId())).thenReturn(Optional.empty());

        // Act & Assert
        IllegalArgumentException exception = assertThrows(
                IllegalArgumentException.class,
                () -> matchService.joinMatch(validJoinRequest)
        );

        assertEquals("Partido no encontrado: " + validJoinRequest.getMatchId(), exception.getMessage());
        verify(matchRepository).findByIdForUpdate(validJoinRequest.getMatchId());
        verify(playerProfileRepository, never()).findById(any());
    }

    @Test
    void joinMatch_PlayerAlreadyRegistered_ShouldThrowException() {
        // Arrange
        when(matchRepository.findByIdForUpdate(validJoinRequest.getMatchId())).thenReturn(Optional.of(sampleMatch));
        when(playerProfileRepository.findById(validJoinRequest.getPlayerUuid())).thenReturn(Optional.of(samplePlayer));
        when(teamRepository.findById(validJoinRequest.getTeamId())).thenReturn(Optional.of(sampleTeam));
        when(positionRepository.findById(validJoinRequest.getPositionId())).thenReturn(Optional.of(samplePosition));
        when(matchPlayerRepository.existsByMatchAndPlayer(sampleMatch, samplePlayer)).thenReturn(true);

        // Act & Assert
        IllegalArgumentException exception = assertThrows(
                IllegalArgumentException.class,
                () -> matchService.joinMatch(validJoinRequest)
        );

        assertEquals("El jugador ya está registrado en este partido", exception.getMessage());
        verify(matchPlayerRepository).existsByMatchAndPlayer(sampleMatch, samplePlayer);
        verify(matchPlayerRepository, never()).save(any(MatchPlayer.class));
    }

    @Test
    void joinMatch_TeamNotInMatch_ShouldThrowException() {
        // Arrange
        when(matchRepository.findByIdForUpdate(validJoinRequest.getMatchId())).thenReturn(Optional.of(sampleMatch));
        when(playerProfileRepository.findById(validJoinRequest.getPlayerUuid())).thenReturn(Optional.of(samplePlayer));
        when(teamRepository.findById(validJoinRequest.getTeamId())).thenReturn(Optional.of(sampleTeam));
        when(positionRepository.findById(validJoinRequest.getPositionId())).thenReturn(Optional.of(samplePosition));
        when(matchPlayerRepository.existsByMatchAndPlayer(sampleMatch, samplePlayer)).thenReturn(false);
        when(matchTeamRepository.existsByMatchAndTeam(sampleMatch, sampleTeam)).thenReturn(false);

        // Act & Assert
        IllegalArgumentException exception = assertThrows(
                IllegalArgumentException.class,
                () -> matchService.joinMatch(validJoinRequest)
        );

        assertEquals("El equipo no participa en este partido", exception.getMessage());
        verify(matchTeamRepository).existsByMatchAndTeam(sampleMatch, sampleTeam);
        verify(matchPlayerRepository, never()).save(any(MatchPlayer.class));
    }

    @Test
    void confirmParticipation_ValidRequest_ShouldConfirmPlayer() {
        // Arrange
        Long matchId = 1L;
        UUID playerUuid = samplePlayer.getAtletaUuid();
        MatchPlayer matchPlayer = new MatchPlayer(sampleMatch, sampleTeam, samplePlayer, samplePosition, PlayerRole.JUGADOR);
        matchPlayer.setId(1L);
        matchPlayer.setConfirmado(false);

        when(matchRepository.findById(matchId)).thenReturn(Optional.of(sampleMatch));
        when(playerProfileRepository.findById(playerUuid)).thenReturn(Optional.of(samplePlayer));
        when(matchPlayerRepository.findByMatchAndPlayer(sampleMatch, samplePlayer)).thenReturn(Optional.of(matchPlayer));
        when(matchPlayerRepository.save(any(MatchPlayer.class))).thenReturn(matchPlayer);

        // Act
        MatchPlayerResponse response = matchService.confirmParticipation(matchId, playerUuid);

        // Assert
        assertNotNull(response);
        assertTrue(response.getConfirmado());

        verify(matchRepository).findById(matchId);
        verify(playerProfileRepository).findById(playerUuid);
        verify(matchPlayerRepository).findByMatchAndPlayer(sampleMatch, samplePlayer);
        verify(matchPlayerRepository).save(matchPlayer);
    }

    @Test
    void addTeamToMatch_ValidRequest_ShouldAddTeam() {
        // Arrange
        Long matchId = 1L;
        Long teamId = 1L;
        Boolean esLocal = true;

        when(matchRepository.findById(matchId)).thenReturn(Optional.of(sampleMatch));
        when(teamRepository.findById(teamId)).thenReturn(Optional.of(sampleTeam));
        when(matchTeamRepository.countByMatch(sampleMatch)).thenReturn(0L);
        when(matchTeamRepository.findLocalTeamByMatch(sampleMatch)).thenReturn(Optional.empty());
        when(matchTeamRepository.existsByMatchAndTeam(sampleMatch, sampleTeam)).thenReturn(false);
        when(matchPlayerRepository.existsByMatchAndPlayer(sampleMatch, samplePlayer)).thenReturn(false);
        when(positionRepository.findAllOrderByNombre()).thenReturn(List.of(samplePosition));
        when(matchTeamRepository.save(any(MatchTeam.class))).thenReturn(new MatchTeam());
        when(matchTeamRepository.findByMatch(sampleMatch)).thenReturn(java.util.Collections.emptyList());
        when(matchPlayerRepository.findByMatch(sampleMatch)).thenReturn(java.util.Collections.emptyList());
        when(matchEventRepository.findByMatchOrderByCreatedAt(sampleMatch)).thenReturn(java.util.Collections.emptyList());

        // Act
        MatchResponse response = matchService.addTeamToMatch(matchId, teamId, esLocal);

        // Assert
        assertNotNull(response);
        assertEquals(sampleMatch.getId(), response.getId());

        verify(matchRepository).findById(matchId);
        verify(teamRepository).findById(teamId);
        verify(matchTeamRepository).countByMatch(sampleMatch);
        verify(matchTeamRepository).findLocalTeamByMatch(sampleMatch);
        verify(matchTeamRepository).existsByMatchAndTeam(sampleMatch, sampleTeam);
        verify(matchTeamRepository).save(any(MatchTeam.class));
    }

    @Test
    void updateLegacyTeamAssignmentsUsesResolvedDefaultTeamAndExistingOrganizer() {
        sampleMatch.setMatchType(MatchType.INTERNAL);
        MatchTeam home = new MatchTeam(sampleMatch, sampleTeam, true);
        MatchPlayer existing = new MatchPlayer(sampleMatch, sampleTeam, samplePlayer, samplePosition, PlayerRole.CAPITAN);
        existing.setConfirmado(true);
        when(matchRepository.findById(1L)).thenReturn(Optional.of(sampleMatch));
        when(matchTeamRepository.findLocalTeamByMatch(sampleMatch)).thenReturn(Optional.of(home));
        when(matchPlayerRepository.existsByMatchAndPlayer(sampleMatch, samplePlayer)).thenReturn(true);
        when(matchPlayerRepository.findByMatch(sampleMatch)).thenReturn(List.of(existing));
        when(matchTeamRepository.findByMatch(sampleMatch)).thenReturn(List.of(home));

        var response = matchService.updateTeamAssignments(1L, samplePlayer.getAtletaUuid(),
                List.of(samplePlayer.getAtletaUuid()), List.of());
        assertNotNull(response);
        assertEquals(MatchTeamSide.LOCAL, existing.getTeamSide());
        verify(matchPlayerRepository).saveAll(List.of(existing));
        verify(matchPlayerRepository, never()).save(any(MatchPlayer.class));
        verify(matchTeamRepository, never()).findVisitingTeamByMatch(sampleMatch);
    }

    @Test
    void clubChallengeDoesNotUseLegacyAssignmentWritePath() {
        sampleMatch.setClubChallengeStatus(com.atleta.demo.enums.ClubChallengeStatus.ACCEPTED);
        when(matchRepository.findById(1L)).thenReturn(Optional.of(sampleMatch));
        assertThrows(AccessDeniedException.class, () -> matchService.updateTeamAssignments(1L,
                samplePlayer.getAtletaUuid(), List.of(samplePlayer.getAtletaUuid()), List.of()));
        verifyNoInteractions(matchTeamRepository, matchPlayerRepository, playerPositionRepository, positionRepository);
    }

    @Test
    void addTeamToMatch_TooManyTeams_ShouldThrowException() {
        // Arrange
        Long matchId = 1L;
        Long teamId = 1L;
        Boolean esLocal = true;

        when(matchRepository.findById(matchId)).thenReturn(Optional.of(sampleMatch));
        when(teamRepository.findById(teamId)).thenReturn(Optional.of(sampleTeam));
        when(matchTeamRepository.countByMatch(sampleMatch)).thenReturn(2L);

        // Act & Assert
        IllegalArgumentException exception = assertThrows(
                IllegalArgumentException.class,
                () -> matchService.addTeamToMatch(matchId, teamId, esLocal)
        );

        assertEquals("Un partido no puede tener más de 2 equipos", exception.getMessage());
        verify(matchTeamRepository).countByMatch(sampleMatch);
        verify(matchTeamRepository, never()).save(any(MatchTeam.class));
    }

    @Test
    void cannotLockAnInternalMatchWithUnassignedConfirmedPlayers() {
        sampleMatch.setMatchType(MatchType.INTERNAL);
        sampleMatch.getMatchTeams().add(new MatchTeam(sampleMatch, sampleTeam, true));
        var roster = new java.util.ArrayList<MatchPlayer>();
        for (int i = 0; i < 10; i++) {
            var player = new MatchPlayer();
            player.setConfirmado(true);
            player.setPlayer(i == 0 ? samplePlayer : new PlayerProfile());
            player.setTeamSide(i < 5 ? MatchTeamSide.LOCAL : MatchTeamSide.VISITA);
            roster.add(player);
        }
        roster.getLast().setTeamSide(null);
        when(matchRepository.findById(1L)).thenReturn(Optional.of(sampleMatch));
        when(matchPlayerRepository.findByMatch(sampleMatch)).thenReturn(roster);
        var error = assertThrows(IllegalArgumentException.class, () ->
                matchService.changeMatchStatus(1L, MatchStatus.INICIADO, samplePlayer.getAtletaUuid()));
        assertTrue(error.getMessage().contains("asignar"));
        assertNull(sampleMatch.getStartedAt());
        assertEquals(MatchStatus.CREADO, sampleMatch.getEstado());
        verify(matchRepository, never()).save(any());
    }

    @Test
    void changeMatchStatus_ValidTransition_ShouldChangeStatus() {
        // Arrange
        Long matchId = 1L;
        MatchStatus newStatus = MatchStatus.INICIADO;
        sampleMatch.setEstado(MatchStatus.CREADO);
        sampleMatch.getMatchTeams().add(new MatchTeam(sampleMatch, sampleTeam, true));

        when(matchRepository.findById(matchId)).thenReturn(Optional.of(sampleMatch));
        when(matchRepository.save(any(Match.class))).thenReturn(sampleMatch);
        when(matchTeamRepository.findByMatch(sampleMatch)).thenReturn(java.util.Collections.emptyList());
        when(matchPlayerRepository.findByMatch(sampleMatch)).thenReturn(java.util.Collections.emptyList());
        doReturn(true).when(matchRosterPolicy)
                .hasMinimumConfirmedPlayers(sampleMatch, java.util.Collections.emptyList());
        when(matchEventRepository.findByMatchOrderByCreatedAt(sampleMatch)).thenReturn(java.util.Collections.emptyList());

        // Act
        MatchResponse response = matchService.changeMatchStatus(matchId, newStatus, samplePlayer.getAtletaUuid());

        // Assert
        assertNotNull(response);
        assertEquals(newStatus, response.getEstado());
        assertNotNull(response.getStartedAt()); // Should be set when status changes to INICIADO

        verify(matchRepository).findById(matchId);
        verify(matchRepository).save(sampleMatch);
    }

    @Test
    void closePreview_RejectsInvalidMatchBeforeLoadingPlayers() {
        sampleMatch.setEstado(MatchStatus.INVALIDO);
        sampleMatch.setValidationReason("Partido vencido automaticamente por no cerrarse en la ventana permitida");
        when(matchRepository.findById(1L)).thenReturn(Optional.of(sampleMatch));

        IllegalStateException exception = assertThrows(
                IllegalStateException.class,
                () -> matchService.getClosePreview(1L, new MatchClosePreviewRequest())
        );

        assertEquals(sampleMatch.getValidationReason(), exception.getMessage());
        verify(matchPlayerRepository, never()).findByMatch(sampleMatch);
    }

    @Test
    void closePreview_RejectsFinalizedMatchBeforeLoadingPlayers() {
        sampleMatch.setEstado(MatchStatus.FINALIZADO);
        when(matchRepository.findById(1L)).thenReturn(Optional.of(sampleMatch));

        IllegalStateException exception = assertThrows(
                IllegalStateException.class,
                () -> matchService.getClosePreview(1L, new MatchClosePreviewRequest())
        );

        assertTrue(exception.getMessage().contains("ya fue finalizado"));
        verify(matchPlayerRepository, never()).findByMatch(sampleMatch);
    }

    @Test
    void closePreviewPreservesRequestedGoalsPersistedFallbackAndMissingRatings() {
        PlayerProfile visitor = new PlayerProfile();
        visitor.setAtletaUuid(UUID.randomUUID());
        visitor.setAlias("Visita");
        MatchPlayer home = new MatchPlayer(sampleMatch, sampleTeam, samplePlayer, samplePosition, PlayerRole.JUGADOR);
        home.setConfirmado(true); // Legacy null side falls back to LOCAL.
        MatchPlayer away = new MatchPlayer(sampleMatch, sampleTeam, visitor, samplePosition, PlayerRole.JUGADOR);
        away.setConfirmado(true);
        away.setTeamSide(MatchTeamSide.VISITA);
        MatchEvent goal = new MatchEvent(sampleMatch, EventType.GOL, visitor, sampleTeam, visitor);
        goal.setConfirmedByHome(true);
        goal.setConfirmedByAway(true);
        MatchEvent pending = new MatchEvent(sampleMatch, EventType.GOL, visitor, sampleTeam, visitor);
        pending.setConfirmedByHome(true);
        pending.setConfirmedByAway(false);
        when(matchRepository.findById(1L)).thenReturn(Optional.of(sampleMatch));
        when(matchPlayerRepository.findByMatch(sampleMatch)).thenReturn(List.of(home, away));
        when(matchEventRepository.findByMatchOrderByCreatedAt(sampleMatch)).thenReturn(List.of(goal, pending));
        when(ratingService.calculateHybridOVRBatch(List.of(samplePlayer.getAtletaUuid(), visitor.getAtletaUuid())))
                .thenReturn(Map.of(samplePlayer.getAtletaUuid(), new BigDecimal("72.5")));
        MatchClosePreviewRequest request = new MatchClosePreviewRequest();
        request.setGoalsByPlayer(Map.of(samplePlayer.getAtletaUuid(), 2));
        var preview = matchService.getClosePreview(1L, request, samplePlayer.getAtletaUuid());
        assertEquals(2, preview.getFinalScoreLocal());
        assertEquals(1, preview.getFinalScoreAway());
        assertEquals(List.of(samplePlayer.getAtletaUuid(),visitor.getAtletaUuid()),preview.getPlayers().stream().map(p->p.getPlayerUuid()).toList());
        assertEquals(MatchTeamSide.LOCAL, preview.getPlayers().get(0).getTeamSide());
        assertEquals(new BigDecimal("72.5"), preview.getPlayers().get(0).getCurrentHybridOvr());
        assertNull(preview.getPlayers().get(1).getCurrentHybridOvr());
        assertEquals(18,preview.getPlayers().get(0).getEstimatedXp());
        assertEquals(11,preview.getPlayers().get(1).getEstimatedXp());
        verify(matchEventRepository).findByMatchOrderByCreatedAt(sampleMatch);
        verify(ratingService).calculateHybridOVRBatch(List.of(samplePlayer.getAtletaUuid(),visitor.getAtletaUuid()));
        verify(matchRepository, never()).save(any());
        verify(matchPlayerRepository, never()).save(any());
    }

    @Test
    void closePreviewRejectsNegativeAndMismatchedScoresBeforeRatings() {
        MatchPlayer home = new MatchPlayer(sampleMatch, sampleTeam, samplePlayer, samplePosition, PlayerRole.JUGADOR);
        home.setConfirmado(true);
        when(matchRepository.findById(1L)).thenReturn(Optional.of(sampleMatch));
        when(matchPlayerRepository.findByMatch(sampleMatch)).thenReturn(List.of(home));
        MatchClosePreviewRequest request = new MatchClosePreviewRequest();
        request.setGoalsByPlayer(Map.of(samplePlayer.getAtletaUuid(), -1));
        assertEquals("Los goles por jugador no pueden ser negativos", assertThrows(IllegalArgumentException.class, ()-> matchService.getClosePreview(1L, request)).getMessage());
        request.setGoalsByPlayer(Map.of(samplePlayer.getAtletaUuid(), 1));
        request.setFinalScoreLocal(-1);
        assertEquals("El marcador final no puede contener valores negativos", assertThrows(IllegalArgumentException.class, ()-> matchService.getClosePreview(1L, request)).getMessage());
        when(matchEventRepository.findByMatchOrderByCreatedAt(sampleMatch)).thenReturn(List.of());
        request.setFinalScoreLocal(3);
        assertEquals("Los goles individuales deben coincidir con el marcador final", assertThrows(IllegalArgumentException.class, ()-> matchService.getClosePreview(1L, request)).getMessage());
        verify(ratingService, never()).calculateHybridOVRBatch(any());
    }

    @Test
    void closePreviewRejectsUnconfirmedClubParticipationBeforeAnyScoreLookup() {
        sampleMatch.setClubChallengeStatus(com.atleta.demo.enums.ClubChallengeStatus.ACCEPTED);
        when(matchRepository.findById(1L)).thenReturn(Optional.of(sampleMatch));
        when(matchPlayerRepository.findByMatch(sampleMatch)).thenReturn(List.of());
        assertEquals("Ambos capitanes deben confirmar quienes jugaron", assertThrows(IllegalStateException.class, ()-> matchService.getClosePreview(1L, new MatchClosePreviewRequest())).getMessage());
        verify(matchEventRepository, never()).findByMatchOrderByCreatedAt(any());
        verify(ratingService, never()).calculateHybridOVRBatch(any());
    }

    @Test
    void closePreviewRejectsNonParticipantGoalsForClubAndKeepsZeroScore() {
        sampleMatch.setClubChallengeStatus(com.atleta.demo.enums.ClubChallengeStatus.ACCEPTED);
        sampleMatch.setHomeParticipationConfirmed(true); sampleMatch.setAwayParticipationConfirmed(true);
        List<MatchPlayer> roster = new java.util.ArrayList<>();
        for (int i=0; i<11; i++) {
            PlayerProfile player = new PlayerProfile(); player.setAtletaUuid(UUID.randomUUID()); player.setAlias("QA"+i);
            MatchPlayer member = new MatchPlayer(sampleMatch, sampleTeam, player, samplePosition, PlayerRole.JUGADOR);
            member.setConfirmado(true); member.setPlayed(i<10); member.setTeamSide(i<5?MatchTeamSide.LOCAL:MatchTeamSide.VISITA); roster.add(member);
        }
        when(matchRepository.findById(1L)).thenReturn(Optional.of(sampleMatch));
        when(matchPlayerRepository.findByMatch(sampleMatch)).thenReturn(roster);
        MatchClosePreviewRequest request = new MatchClosePreviewRequest();
        request.setGoalsByPlayer(Map.of(roster.get(10).getPlayer().getAtletaUuid(),0));
        assertEquals("Solo los participantes efectivos pueden recibir goles", assertThrows(IllegalArgumentException.class, ()-> matchService.getClosePreview(1L, request)).getMessage());
        request.setGoalsByPlayer(Map.of()); request.setFinalScoreLocal(0); request.setFinalScoreAway(0);
        when(matchEventRepository.findByMatchOrderByCreatedAt(sampleMatch)).thenReturn(List.of());
        when(ratingService.calculateHybridOVRBatch(any())).thenReturn(Map.of());
        var preview=matchService.getClosePreview(1L, request);
        assertEquals(10,preview.getPlayers().size()); assertEquals(0,preview.getFinalScoreLocal()); assertEquals(0,preview.getFinalScoreAway());
        assertTrue(preview.getPlayers().stream().allMatch(p->p.getEstimatedXp()==5 && p.getCurrentHybridOvr()==null));
        verify(matchRepository, never()).save(any());
    }

    @Test
    void closePreviewRejectsUnauthorizedActorBeforeReadingRoster() {
        when(matchRepository.findById(1L)).thenReturn(Optional.of(sampleMatch));
        when(matchPlayerRepository.findCaptainsByMatch(sampleMatch)).thenReturn(List.of());
        assertThrows(IllegalArgumentException.class, ()->matchService.getClosePreview(1L,null,UUID.randomUUID()));
        verify(matchPlayerRepository, never()).findByMatch(any());
    }

    @Test
    void closePreviewAllowsNullRequestAndUnknownPositionWithoutInventingScores() {
        MatchPlayer home = new MatchPlayer(sampleMatch, sampleTeam, samplePlayer, null, PlayerRole.JUGADOR);
        home.setConfirmado(true);
        when(matchRepository.findById(1L)).thenReturn(Optional.of(sampleMatch));
        when(matchPlayerRepository.findByMatch(sampleMatch)).thenReturn(List.of(home));
        when(matchEventRepository.findByMatchOrderByCreatedAt(sampleMatch)).thenReturn(List.of());
        when(ratingService.calculateHybridOVRBatch(any())).thenReturn(Map.of());
        var preview=matchService.getClosePreview(1L, null);
        assertEquals(0,preview.getFinalScoreLocal());assertEquals(0,preview.getFinalScoreAway());
        assertEquals("Sin posicion",preview.getPlayers().get(0).getPosition());
        assertEquals(5,preview.getPlayers().get(0).getEstimatedXp());
    }

    @Test
    void closePreviewRejectsEmptyLegacyRosterAndNullGoalValues() {
        when(matchRepository.findById(1L)).thenReturn(Optional.of(sampleMatch));
        when(matchPlayerRepository.findByMatch(sampleMatch)).thenReturn(List.of());
        assertEquals("No hay jugadores confirmados en el partido",assertThrows(IllegalArgumentException.class,()->matchService.getClosePreview(1L,null)).getMessage());
        MatchPlayer home = new MatchPlayer(sampleMatch, sampleTeam, samplePlayer, samplePosition, PlayerRole.JUGADOR);
        home.setConfirmado(true);
        when(matchPlayerRepository.findByMatch(sampleMatch)).thenReturn(List.of(home));
        MatchClosePreviewRequest request=new MatchClosePreviewRequest();
        Map<UUID,Integer> invalid=new java.util.HashMap<>();invalid.put(samplePlayer.getAtletaUuid(),null);request.setGoalsByPlayer(invalid);
        assertEquals("Los goles por jugador no pueden ser negativos",assertThrows(IllegalArgumentException.class,()->matchService.getClosePreview(1L,request)).getMessage());
        request.setGoalsByPlayer(null);request.setFinalScoreAway(-1);
        assertEquals("El marcador final no puede contener valores negativos",assertThrows(IllegalArgumentException.class,()->matchService.getClosePreview(1L,request)).getMessage());
        verify(matchEventRepository,never()).findByMatchOrderByCreatedAt(any());
    }

    @Test
    void changeMatchStatus_StartWithoutMinimumConfirmedPlayers_ShouldFail() {
        Long matchId = 2L;
        sampleMatch.setEstado(MatchStatus.CREADO);
        sampleMatch.getMatchTeams().add(new MatchTeam(sampleMatch, sampleTeam, true));

        when(matchRepository.findById(matchId)).thenReturn(Optional.of(sampleMatch));
        when(matchPlayerRepository.findByMatch(sampleMatch)).thenReturn(java.util.Collections.emptyList());
        when(matchRosterPolicy.hasMinimumConfirmedPlayers(sampleMatch, java.util.Collections.emptyList()))
                .thenReturn(false);

        IllegalArgumentException exception = assertThrows(
                IllegalArgumentException.class,
                () -> matchService.changeMatchStatus(matchId, MatchStatus.INICIADO)
        );

        assertEquals("No se puede iniciar: faltan jugadores confirmados para la modalidad", exception.getMessage());
        verify(matchRepository, never()).save(any(Match.class));
    }

    @Test
    void registerEvent_OutsideCaptureWindow_ShouldThrowException() {
        // Arrange
        Match startedMatch = new Match();
        startedMatch.setId(99L);
        startedMatch.setEstado(MatchStatus.INICIADO);
        startedMatch.setStartedAt(LocalDateTime.now().minusHours(4));
        startedMatch.setCreador(samplePlayer);

        CreateMatchEventRequest request = new CreateMatchEventRequest();
        request.setMatchId(99L);
        request.setPlayerUuid(samplePlayer.getAtletaUuid());
        request.setTeamId(sampleTeam.getId());
        request.setEventType(EventType.GOL);
        request.setRegisteredByUuid(samplePlayer.getAtletaUuid());

        when(matchRepository.findByIdForUpdate(99L)).thenReturn(Optional.of(startedMatch));

        // Act + Assert
        IllegalArgumentException exception = assertThrows(
                IllegalArgumentException.class,
                () -> matchService.registerEvent(request)
        );
        assertEquals("Se supero la ventana de 3 horas para cargar/cerrar datos", exception.getMessage());
    }

    @Test
    void changeMatchStatus_FinalizeByUnauthorizedActor_ShouldThrowException() {
        // Arrange
        UUID unauthorizedUuid = UUID.randomUUID();
        Match startedMatch = new Match();
        startedMatch.setId(100L);
        startedMatch.setEstado(MatchStatus.INICIADO);
        startedMatch.setStartedAt(LocalDateTime.now().minusMinutes(10));
        startedMatch.setCreador(samplePlayer);

        when(matchRepository.findByIdForUpdate(100L)).thenReturn(Optional.of(startedMatch));
        when(matchPlayerRepository.findCaptainsByMatch(startedMatch)).thenReturn(java.util.Collections.emptyList());

        // Act + Assert
        IllegalArgumentException exception = assertThrows(
                IllegalArgumentException.class,
                () -> matchService.changeMatchStatus(100L, MatchStatus.FINALIZADO, unauthorizedUuid)
        );
        assertEquals("Solo el creador o capitanes pueden registrar/confirmar/finalizar", exception.getMessage());
    }

    @ParameterizedTest
    @CsvSource({"CREADO,INICIADO", "CREADO,INVALIDO", "INICIADO,INVALIDO"})
    void changeMatchStatus_RejectsUnauthorizedActorBeforeMutation(MatchStatus initial, MatchStatus target) {
        sampleMatch.setEstado(initial);
        UUID outsider = UUID.randomUUID();
        when(matchRepository.findById(1L)).thenReturn(Optional.of(sampleMatch));
        when(matchPlayerRepository.findCaptainsByMatch(sampleMatch)).thenReturn(List.of());

        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> matchService.changeMatchStatus(1L, target, outsider));

        assertEquals("Solo el creador o capitanes pueden registrar/confirmar/finalizar", error.getMessage());
        assertEquals(initial, sampleMatch.getEstado());
        verify(matchRepository, never()).save(any(Match.class));
        verify(matchPlayerRepository, never()).findByMatch(sampleMatch);
        verifyNoInteractions(ratingService);
    }

    @Test
    void changeMatchStatus_InvalidTransition_ShouldThrowException() {
        // Arrange
        Long matchId = 1L;
        MatchStatus newStatus = MatchStatus.FINALIZADO;
        sampleMatch.setEstado(MatchStatus.CREADO); // Can't go directly from CREADO to FINALIZADO

        when(matchRepository.findByIdForUpdate(matchId)).thenReturn(Optional.of(sampleMatch));

        // Act & Assert
        IllegalArgumentException exception = assertThrows(
                IllegalArgumentException.class,
                () -> matchService.changeMatchStatus(matchId, newStatus)
        );

        assertEquals("Desde CREADO solo se puede pasar a INICIADO o INVALIDO", exception.getMessage());
        verify(matchRepository).findByIdForUpdate(matchId);
        verify(matchRepository, never()).save(any(Match.class));
    }
}

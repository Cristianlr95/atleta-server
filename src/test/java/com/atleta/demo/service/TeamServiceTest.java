package com.atleta.demo.service;

import com.atleta.demo.dto.request.CreateTeamRequest;
import com.atleta.demo.dto.request.UpdateTeamRequest;
import com.atleta.demo.dto.response.TeamActiveMemberResponse;
import com.atleta.demo.dto.response.TeamResponse;
import com.atleta.demo.entity.*;
import com.atleta.demo.enums.PlayerRole;
import com.atleta.demo.repository.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.access.AccessDeniedException;

import java.nio.file.Files;
import java.nio.file.Path;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * Tests unitarios para TeamService.
 * Valida la lógica de negocio para gestión de equipos, membresías y estadísticas.
 */
@ExtendWith(MockitoExtension.class)
@TestInstance(TestInstance.Lifecycle.PER_METHOD)
class TeamServiceTest {

    @Mock
    private TeamRepository teamRepository;

    @Mock
    private TeamMemberRepository teamMemberRepository;

    @Mock
    private TeamStatsRepository teamStatsRepository;

    @Mock
    private PlayerProfileRepository playerProfileRepository;

    @Mock
    private PlayerPositionRepository playerPositionRepository;

    @Mock
    private TeamInviteRepository teamInviteRepository;

    @Mock
    private MatchInviteRepository matchInviteRepository;

    @Mock
    private RatingService ratingService;

    @Mock
    private PlayerHistoryRepository playerHistoryRepository;

    @Mock
    private AthleteRepository athleteRepository;

    private TeamService teamService;

    private CreateTeamRequest validCreateRequest;
    private PlayerProfile samplePlayer;
    private Team sampleTeam;
    private TeamStats sampleStats;

    @Test
    void updatesTheTeamNameAfterLockingAndCheckingTheCaptain() {
        sampleTeam.setCreador(new PlayerProfile());
        when(teamRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(sampleTeam));
        when(teamMemberRepository.findCaptainsByTeam(sampleTeam))
                .thenReturn(List.of(new TeamMember(sampleTeam, samplePlayer, PlayerRole.CAPITAN)));

        TeamResponse updated = teamService.updateTeam(1L, samplePlayer.getAtletaUuid(), new UpdateTeamRequest("Nuevo FC"));

        assertEquals("Nuevo FC", updated.getNombre());
        assertEquals("http://example.com/logo.png", updated.getLogoUrl());
        assertEquals(2024, updated.getAnioFundacion());
        var calls = inOrder(teamRepository, teamMemberRepository);
        calls.verify(teamRepository).findByIdForUpdate(1L);
        calls.verify(teamMemberRepository).findCaptainsByTeam(sampleTeam);
        calls.verify(teamRepository).flush();
        verifyNoInteractions(teamInviteRepository, matchInviteRepository, teamStatsRepository);
    }

    @Test
    void deniesEditingBeforeCheckingNameAvailabilityForAFormerFounder() {
        when(teamRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(sampleTeam));
        when(teamMemberRepository.findCaptainsByTeam(sampleTeam)).thenReturn(List.of());

        assertThrows(AccessDeniedException.class,
                () -> teamService.updateTeam(1L, samplePlayer.getAtletaUuid(), new UpdateTeamRequest("Nuevo FC")));

        assertEquals("Test Team", sampleTeam.getNombre());
        verify(teamRepository, never()).existsByNombre(anyString());
        verify(teamRepository, never()).flush();
    }

    @Test
    void archivesAfterLockingTheTeamAndCheckingItsCaptain() {
        sampleTeam.setCreador(new PlayerProfile());
        when(teamRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(sampleTeam));
        when(teamMemberRepository.findCaptainsByTeam(sampleTeam))
                .thenReturn(List.of(new TeamMember(sampleTeam, samplePlayer, PlayerRole.CAPITAN)));

        teamService.deleteTeam(1L, samplePlayer.getAtletaUuid());

        var calls = inOrder(teamRepository, teamMemberRepository, teamInviteRepository, matchInviteRepository);
        calls.verify(teamRepository).findByIdForUpdate(1L);
        calls.verify(teamMemberRepository).findCaptainsByTeam(sampleTeam);
        calls.verify(teamInviteRepository).deleteByTeam(sampleTeam);
        calls.verify(matchInviteRepository).deleteByTeam(sampleTeam);
        calls.verify(teamRepository).save(sampleTeam);
        assertTrue(sampleTeam.getArchived());
    }

    @Test
    void deniesAFounderWithoutCaptaincyBeforeWritingAnything() {
        when(teamRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(sampleTeam));
        when(teamMemberRepository.findCaptainsByTeam(sampleTeam)).thenReturn(List.of());

        assertThrows(SecurityException.class, () -> teamService.deleteTeam(1L, samplePlayer.getAtletaUuid()));

        verifyNoInteractions(teamInviteRepository, matchInviteRepository);
        verify(teamRepository, never()).save(any());
        assertFalse(sampleTeam.getArchived());
    }

    @BeforeEach
    void setUp() {
        teamService = new TeamService(
                teamRepository,
                playerProfileRepository,
                teamMemberRepository,
                teamStatsRepository,
                playerPositionRepository,
                teamInviteRepository,
                matchInviteRepository,
                ratingService,
                playerHistoryRepository,
                athleteRepository
        );

        UUID playerId = UUID.randomUUID();
        
        samplePlayer = new PlayerProfile();
        samplePlayer.setAtletaUuid(playerId);
        samplePlayer.setAlias("TestPlayer");
        samplePlayer.setTrustScore(100);

        validCreateRequest = new CreateTeamRequest();
        validCreateRequest.setNombre("Test Team");
        validCreateRequest.setCreadorUuid(playerId);
        validCreateRequest.setLogoUrl("http://example.com/logo.png");
        validCreateRequest.setAnioFundacion(2024);

        sampleTeam = new Team();
        sampleTeam.setId(1L);
        sampleTeam.setNombre("Test Team");
        sampleTeam.setCreador(samplePlayer);
        sampleTeam.setLogoUrl("http://example.com/logo.png");
        sampleTeam.setAnioFundacion(2024);

        sampleStats = new TeamStats();
        sampleStats.setId(1L);
        sampleStats.setTeam(sampleTeam);

    }

    @Test
    void getActiveMembersByTeamReturnsAggregatedOvrWithoutPerPlayerRatingCalls() {
        TeamMember member = new TeamMember(sampleTeam, samplePlayer, com.atleta.demo.enums.PlayerRole.JUGADOR);
        when(teamRepository.findById(sampleTeam.getId())).thenReturn(Optional.of(sampleTeam));
        when(teamMemberRepository.findActiveRosterByTeam(sampleTeam)).thenReturn(List.of(member));
        when(playerPositionRepository.findPrimaryPositionRows(List.of(samplePlayer.getAtletaUuid()))).thenReturn(List.of());
        when(ratingService.calculateHybridOVRBatch(List.of(samplePlayer.getAtletaUuid())))
                .thenReturn(Map.of(samplePlayer.getAtletaUuid(), BigDecimal.valueOf(78.25)));
        var goals = mock(PlayerHistoryRepository.GoalTotals.class);
        when(goals.getPlayerUuid()).thenReturn(samplePlayer.getAtletaUuid());
        when(goals.getTeamMatches()).thenReturn(1L);
        when(goals.getTeamGoals()).thenReturn(0L);
        when(goals.getTotalGoals()).thenReturn(12L);
        when(playerHistoryRepository.summarizeGoals(List.of(samplePlayer.getAtletaUuid()), sampleTeam.getId()))
                .thenReturn(List.of(goals));

        List<TeamActiveMemberResponse> members = teamService.getActiveMembersByTeam(sampleTeam.getId());

        assertEquals(1, members.size());
        assertEquals(BigDecimal.valueOf(78.25), members.getFirst().getOvr());
        assertEquals(0L, members.getFirst().getTeamGoals());
        assertEquals(12L, members.getFirst().getTotalGoals());
        assertEquals(1L, members.getFirst().getTeamMatches());
        verify(playerHistoryRepository).summarizeGoals(List.of(samplePlayer.getAtletaUuid()), sampleTeam.getId());
        verify(ratingService).calculateHybridOVRBatch(List.of(samplePlayer.getAtletaUuid()));

        when(goals.getTeamMatches()).thenReturn(0L);
        var withoutTeamHistory = teamService.getActiveMembersByTeam(sampleTeam.getId()).getFirst();
        assertNull(withoutTeamHistory.getTeamGoals());
        assertEquals(12L, withoutTeamHistory.getTotalGoals());
        assertNull(withoutTeamHistory.getTeamMatches());
    }

    @Test
    void memberWithoutHistoryKeepsMissingGoalsAndEmptyTeamSkipsAggregation() {
        when(teamRepository.findById(1L)).thenReturn(Optional.of(sampleTeam));
        when(teamMemberRepository.findActiveRosterByTeam(sampleTeam)).thenReturn(List.of(new TeamMember(sampleTeam, samplePlayer, com.atleta.demo.enums.PlayerRole.JUGADOR)));
        when(ratingService.calculateHybridOVRBatch(any())).thenReturn(Map.of());
        var member = teamService.getActiveMembersByTeam(1L).getFirst();
        assertNull(member.getTeamGoals());
        assertNull(member.getTotalGoals());
        assertNull(member.getTeamMatches());
        clearInvocations(playerHistoryRepository);
        when(teamMemberRepository.findActiveRosterByTeam(sampleTeam)).thenReturn(List.of());
        assertTrue(teamService.getActiveMembersByTeam(1L).isEmpty());
        verifyNoInteractions(playerHistoryRepository);
    }

    @Test
    void createTeam_ValidRequest_ShouldCreateTeam() {
        // Arrange
        when(teamRepository.existsByNombre(validCreateRequest.getNombre())).thenReturn(false);
        when(playerProfileRepository.findById(validCreateRequest.getCreadorUuid())).thenReturn(Optional.of(samplePlayer));
        when(athleteRepository.findByIdForUpdate(validCreateRequest.getCreadorUuid())).thenReturn(Optional.of(new Athlete()));
        when(teamRepository.saveAndFlush(any(Team.class))).thenReturn(sampleTeam);
        when(teamStatsRepository.save(any(TeamStats.class))).thenReturn(sampleStats);
        when(teamMemberRepository.save(any(TeamMember.class))).thenReturn(new TeamMember());

        // Act
        TeamResponse response = teamService.createTeam(validCreateRequest);

        // Assert
        assertNotNull(response);
        assertEquals(sampleTeam.getNombre(), response.getNombre());
        assertEquals(sampleTeam.getLogoUrl(), response.getLogoUrl());
        assertEquals(sampleTeam.getAnioFundacion(), response.getAnioFundacion());

        verify(teamRepository).existsByNombre(validCreateRequest.getNombre());
        verify(playerProfileRepository).findById(validCreateRequest.getCreadorUuid());
        verify(teamRepository).saveAndFlush(any(Team.class));
        verify(teamStatsRepository).save(any(TeamStats.class));
        verify(teamMemberRepository).save(any(TeamMember.class));
    }

    @Test
    void createTeam_DuplicateName_ShouldThrowException() {
        // Arrange
        when(teamRepository.existsByNombre(validCreateRequest.getNombre())).thenReturn(true);

        // Act & Assert
        IllegalArgumentException exception = assertThrows(
                IllegalArgumentException.class,
                () -> teamService.createTeam(validCreateRequest)
        );

        assertEquals("Ya existe un equipo con ese nombre", exception.getMessage());
        verify(teamRepository).existsByNombre(validCreateRequest.getNombre());
        verify(playerProfileRepository, never()).findById(any());
        verify(teamRepository, never()).saveAndFlush(any(Team.class));
    }

    @Test
    void createTeam_CreatorNotFound_ShouldThrowException() {
        // Arrange
        when(teamRepository.existsByNombre(validCreateRequest.getNombre())).thenReturn(false);
        when(athleteRepository.findByIdForUpdate(validCreateRequest.getCreadorUuid())).thenReturn(Optional.of(new Athlete()));
        when(playerProfileRepository.findById(validCreateRequest.getCreadorUuid())).thenReturn(Optional.empty());

        // Act & Assert
        IllegalArgumentException exception = assertThrows(
                IllegalArgumentException.class,
                () -> teamService.createTeam(validCreateRequest)
        );

        assertEquals("Creador no encontrado: " + validCreateRequest.getCreadorUuid(), exception.getMessage());
        verify(teamRepository).existsByNombre(validCreateRequest.getNombre());
        verify(playerProfileRepository).findById(validCreateRequest.getCreadorUuid());
        verify(teamRepository, never()).saveAndFlush(any(Team.class));
    }

    @Test
    void getTeamById_ActiveTeam_ShouldReturnPublicDetail() {
        when(teamRepository.findById(1L)).thenReturn(Optional.of(sampleTeam));

        TeamResponse response = teamService.getTeamById(1L);

        assertEquals(1L, response.getId());
        assertEquals("Test Team", response.getNombre());
        assertEquals(samplePlayer.getAtletaUuid(), response.getCreador().getAtletaUuid());
    }

    @Test
    void getTeamById_ArchivedTeam_ShouldBehaveAsMissing() {
        sampleTeam.setArchived(true);
        when(teamRepository.findById(1L)).thenReturn(Optional.of(sampleTeam));

        assertThrows(IllegalArgumentException.class, () -> teamService.getTeamById(1L));
    }

    @Test
    void storeTeamLogo_ValidPng_ShouldStoreFile() throws Exception {
        MockMultipartFile file = new MockMultipartFile(
                "file",
                "logo.png",
                "image/png",
                ImageUploadContractTest.fixture("rgba.png")
        );

        String storedPath = teamService.storeTeamLogo(file);

        assertTrue(storedPath.startsWith("/uploads/team-logos/"));
        assertTrue(storedPath.endsWith(".png"));
        Path created = Path.of(storedPath.substring(1));
        assertTrue(Files.exists(created));
        Files.deleteIfExists(created);
    }

    @Test
    void storeTeamLogo_SpoofedContentType_ShouldThrowException() {
        MockMultipartFile file = new MockMultipartFile(
                "file",
                "logo.png",
                "image/png",
                "not-an-image".getBytes()
        );

        IllegalArgumentException exception = assertThrows(
                IllegalArgumentException.class,
                () -> teamService.storeTeamLogo(file)
        );

        assertEquals("El contenido del logo no coincide con una imagen valida", exception.getMessage());
    }

}

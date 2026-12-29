package com.atleta.demo.service;

import com.atleta.demo.dto.response.MatchEventResponse;
import com.atleta.demo.dto.response.MatchResponse;
import com.atleta.demo.entity.Match;
import com.atleta.demo.entity.MatchPlayer;
import com.atleta.demo.entity.MatchEvent;
import com.atleta.demo.entity.MatchTeam;
import com.atleta.demo.entity.PlayerProfile;
import com.atleta.demo.entity.PlayerPosition;
import com.atleta.demo.enums.ClubChallengeStatus;
import com.atleta.demo.enums.PlayerRole;
import com.atleta.demo.entity.Position;
import com.atleta.demo.entity.Team;
import com.atleta.demo.enums.MatchMode;
import com.atleta.demo.repository.MatchEventRepository;
import com.atleta.demo.repository.MatchPlayerRepository;
import com.atleta.demo.repository.MatchRepository;
import com.atleta.demo.repository.MatchTeamRepository;
import com.atleta.demo.repository.PlayerPositionRepository;
import com.atleta.demo.repository.PlayerProfileRepository;
import com.atleta.demo.repository.PositionRepository;
import com.atleta.demo.repository.TeamRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.times;

@ExtendWith(MockitoExtension.class)
@TestInstance(TestInstance.Lifecycle.PER_METHOD)
class MatchQueryServiceTest {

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
    private PlayerPositionRepository playerPositionRepository;
    @Mock
    private MatchAutomatedStatusService matchAutomatedStatusService;
    @Mock
    private MatchResponseMapper matchResponseMapper;

    private MatchQueryService queryService;

    @BeforeEach
    void setUp() {
        queryService = new MatchQueryService(
                matchRepository,
                matchTeamRepository,
                matchPlayerRepository,
                matchEventRepository,
                playerProfileRepository,
                teamRepository,
                positionRepository,
                playerPositionRepository,
                matchAutomatedStatusService,
                matchResponseMapper
        );
    }

    @Test
    void getMatchesByPlayerOrCreator_MergesDuplicatesAndEnsuresCreatorParticipation() {
        PlayerProfile creator = player("Creador");
        Team team = team(1L, "Local");
        Position position = new Position("Delantero");
        Match match = match(10L, creator);
        Match creatorOnlyMatch = match(11L, creator);

        MatchTeam matchTeam = new MatchTeam(match, team, true);
        MatchTeam creatorOnlyMatchTeam = new MatchTeam(creatorOnlyMatch, team, true);
        MatchResponse firstResponse = response(10L);
        MatchResponse secondResponse = response(11L);

        when(playerProfileRepository.findById(creator.getAtletaUuid())).thenReturn(Optional.of(creator));
        when(matchRepository.findByPlayer(creator)).thenReturn(List.of(match));
        when(matchRepository.findByCreador(creator)).thenReturn(List.of(match, creatorOnlyMatch));
        when(matchTeamRepository.findLocalTeamByMatch(match)).thenReturn(Optional.of(matchTeam));
        when(matchTeamRepository.findLocalTeamByMatch(creatorOnlyMatch)).thenReturn(Optional.of(creatorOnlyMatchTeam));
        when(matchPlayerRepository.existsByMatchAndPlayer(match, creator)).thenReturn(false);
        when(matchPlayerRepository.existsByMatchAndPlayer(creatorOnlyMatch, creator)).thenReturn(false);
        when(playerPositionRepository.findPrimaryPositionByPlayer(creator)).thenReturn(Optional.empty());
        when(positionRepository.findAllOrderByNombre()).thenReturn(List.of(position));
        when(matchResponseMapper.toMatchResponses(List.of(match, creatorOnlyMatch)))
                .thenReturn(List.of(firstResponse, secondResponse));

        List<MatchResponse> responses = queryService.getMatchesByPlayerOrCreator(creator.getAtletaUuid());

        assertEquals(List.of(firstResponse, secondResponse), responses);
        verify(matchAutomatedStatusService).refreshAutomatedMatchStates();
        verify(matchPlayerRepository).save(org.mockito.ArgumentMatchers.argThat(saved ->
                saved.getMatch().equals(match)
                        && saved.getTeam().equals(team)
                        && saved.getPlayer().equals(creator)
                        && saved.getConfirmado()
        ));
        verify(matchPlayerRepository).save(org.mockito.ArgumentMatchers.argThat(saved ->
                saved.getMatch().equals(creatorOnlyMatch)
                        && saved.getTeam().equals(team)
                        && saved.getPlayer().equals(creator)
                        && saved.getConfirmado()
        ));
    }

    @Test
    void getMatchEvents_MapsEventsWithoutRefreshingAutomatedStates() {
        Match match = match(10L, player("Creador"));
        MatchEvent event = new MatchEvent();
        MatchEventResponse response = new MatchEventResponse();

        when(matchRepository.findById(10L)).thenReturn(Optional.of(match));
        when(matchEventRepository.findByMatchOrderByCreatedAt(match)).thenReturn(List.of(event));
        when(matchResponseMapper.toMatchEventResponse(event)).thenReturn(response);

        List<MatchEventResponse> responses = queryService.getMatchEvents(10L);

        assertEquals(List.of(response), responses);
        verify(matchAutomatedStatusService, never()).refreshAutomatedMatchStates();
    }

    @Test
    void usesVisitingTeamAndPrimaryPositionWhenLocalTeamIsUnavailable() {
        PlayerProfile creator = player("Creador");
        Match match = match(12L, creator);
        Team away = team(2L, "Visita");
        Position primary = new Position("Defensa");
        when(matchRepository.findById(12L)).thenReturn(Optional.of(match));
        when(matchTeamRepository.findLocalTeamByMatch(match)).thenReturn(Optional.of(new MatchTeam(match, null, true)));
        when(matchTeamRepository.findVisitingTeamByMatch(match)).thenReturn(Optional.of(new MatchTeam(match, away, false)));
        when(playerPositionRepository.findPrimaryPositionByPlayer(creator))
                .thenReturn(Optional.of(new PlayerPosition(creator, primary, 1, 0)));
        when(matchResponseMapper.toMatchResponse(match)).thenReturn(response(12L));

        assertEquals(12L, queryService.getMatchById(12L).getId());
        verify(matchPlayerRepository).save(org.mockito.ArgumentMatchers.argThat(saved ->
                saved.getTeam() == away && saved.getPosition() == primary && saved.getPlayer() == creator
                        && saved.getRol() == PlayerRole.CAPITAN && saved.getConfirmado()
                        && saved.getTeamSide() == null));
        verify(matchTeamRepository, never()).findByMatch(match);
        verify(positionRepository, never()).findAllOrderByNombre();
        var order = inOrder(matchTeamRepository);
        order.verify(matchTeamRepository).findLocalTeamByMatch(match);
        order.verify(matchTeamRepository).findVisitingTeamByMatch(match);
    }

    @Test
    void usesFirstLegacyTeamAndFirstAlphabeticalPositionWhenPrimaryRowHasNoPosition() {
        PlayerProfile creator = player("Creador");
        Match match = match(13L, creator);
        Team first = team(3L, "A");
        Team second = team(4L, "B");
        Position alphabetical = new Position("Arquero");
        when(matchRepository.findById(13L)).thenReturn(Optional.of(match));
        when(matchTeamRepository.findLocalTeamByMatch(match)).thenReturn(Optional.empty());
        when(matchTeamRepository.findVisitingTeamByMatch(match)).thenReturn(Optional.of(new MatchTeam(match, null, false)));
        when(matchTeamRepository.findByMatch(match)).thenReturn(List.of(
                new MatchTeam(match, first, true), new MatchTeam(match, second, false)));
        when(playerPositionRepository.findPrimaryPositionByPlayer(creator))
                .thenReturn(Optional.of(new PlayerPosition()));
        when(positionRepository.findAllOrderByNombre()).thenReturn(List.of(alphabetical, new Position("Delantero")));
        when(matchResponseMapper.toMatchResponse(match)).thenReturn(response(13L));

        assertEquals(13L, queryService.getMatchById(13L).getId());
        verify(matchPlayerRepository).save(org.mockito.ArgumentMatchers.argThat(saved ->
                saved.getTeam() == first && saved.getPosition() == alphabetical));
    }

    @Test
    void retainsFirstLegacyRowEvenIfLaterRowHasTeamWithoutCreatingParticipation() {
        PlayerProfile creator = player("Creador");
        Match match = match(14L, creator);
        Team later = team(4L, "Posterior");
        when(matchRepository.findById(14L)).thenReturn(Optional.of(match));
        when(matchTeamRepository.findByMatch(match)).thenReturn(List.of(
                new MatchTeam(match, null, true), new MatchTeam(match, later, false)));
        when(matchResponseMapper.toMatchResponse(match)).thenReturn(response(14L));

        assertEquals(14L, queryService.getMatchById(14L).getId());
        verify(matchPlayerRepository, never()).save(any());
        verify(playerPositionRepository, never()).findPrimaryPositionByPlayer(any());
    }

    @Test
    void failsWhenResolvedTeamHasNoPrimaryOrCatalogPosition() {
        PlayerProfile creator = player("Creador");
        Match match = match(15L, creator);
        when(matchRepository.findById(15L)).thenReturn(Optional.of(match));
        when(matchTeamRepository.findLocalTeamByMatch(match))
                .thenReturn(Optional.of(new MatchTeam(match, team(1L, "A"), true)));
        var ex = assertThrows(IllegalStateException.class, () -> queryService.getMatchById(15L));
        assertEquals("No se pudo resolver una posicion para el creador del partido", ex.getMessage());
        verify(matchPlayerRepository, never()).save(any());
    }

    @Test
    void clubChallengeReadDoesNotCreateOrganizerParticipation() {
        PlayerProfile creator = player("Creador");
        Match match = match(16L, creator);
        match.setClubChallengeStatus(ClubChallengeStatus.ACCEPTED);
        when(matchRepository.findById(16L)).thenReturn(Optional.of(match));
        when(matchResponseMapper.toMatchResponse(match)).thenReturn(response(16L));

        assertEquals(16L, queryService.getMatchById(16L).getId());
        verify(matchPlayerRepository, never()).save(any());
        verify(matchPlayerRepository, never()).existsByMatchAndPlayer(any(), any());
        verifyNoInteractions(matchTeamRepository, playerPositionRepository, positionRepository);
    }

    @Test
    void existingLegacyParticipationNeedsNoTeamOrPositionLookupAcrossAllReadEntrypoints() {
        PlayerProfile creator = player("Creador");
        Match match = match(17L, creator);
        Team team = team(1L, "Local");
        MatchResponse result = response(17L);
        when(matchRepository.findById(17L)).thenReturn(Optional.of(match));
        when(matchRepository.findAll()).thenReturn(List.of(match));
        when(matchRepository.findUpcomingMatches()).thenReturn(List.of(match));
        when(playerProfileRepository.findById(creator.getAtletaUuid())).thenReturn(Optional.of(creator));
        when(matchRepository.findByPlayer(creator)).thenReturn(List.of(match));
        when(matchRepository.findByCreador(creator)).thenReturn(List.of(match));
        when(teamRepository.findById(1L)).thenReturn(Optional.of(team));
        when(matchRepository.findByTeam(team)).thenReturn(List.of(match));
        when(matchPlayerRepository.existsByMatchAndPlayer(match, creator)).thenReturn(true);
        when(matchResponseMapper.toMatchResponse(match)).thenReturn(result);
        when(matchResponseMapper.toMatchResponses(List.of(match))).thenReturn(List.of(result));

        assertEquals(result, queryService.getMatchById(17L));
        assertEquals(List.of(result), queryService.getAllMatches());
        assertEquals(List.of(result), queryService.getUpcomingMatches());
        assertEquals(List.of(result), queryService.getMatchesByPlayer(creator.getAtletaUuid()));
        assertEquals(List.of(result), queryService.getMatchesByPlayerOrCreator(creator.getAtletaUuid()));
        assertEquals(List.of(result), queryService.getMatchesByTeam(1L));

        verify(matchPlayerRepository, times(6)).existsByMatchAndPlayer(match, creator);
        verify(matchPlayerRepository, never()).save(any());
        verifyNoInteractions(matchTeamRepository, playerPositionRepository, positionRepository);
    }

    @Test
    void mixedMatchListOnlyRepairsMissingLegacyCreatorAndKeepsOrder() {
        PlayerProfile creator = player("Creador");
        Match existing = match(18L, creator);
        Match challenge = match(19L, creator);
        challenge.setClubChallengeStatus(ClubChallengeStatus.ACCEPTED);
        Match orphan = new Match();
        orphan.setId(20L);
        Match repair = match(21L, creator);
        Team home = team(1L, "Local");
        Position primary = new Position("Arquero");
        when(matchRepository.findAll()).thenReturn(List.of(existing, challenge, orphan, repair));
        when(matchPlayerRepository.existsByMatchAndPlayer(existing, creator)).thenReturn(true);
        when(matchTeamRepository.findLocalTeamByMatch(repair))
                .thenReturn(Optional.of(new MatchTeam(repair, home, true)));
        when(playerPositionRepository.findPrimaryPositionByPlayer(creator))
                .thenReturn(Optional.of(new PlayerPosition(creator, primary, 1, 0)));
        when(matchResponseMapper.toMatchResponses(List.of(existing, challenge, orphan, repair)))
                .thenReturn(List.of(response(18L), response(19L), response(20L), response(21L)));

        assertEquals(List.of(18L, 19L, 20L, 21L), queryService.getAllMatches().stream().map(MatchResponse::getId).toList());
        verify(matchPlayerRepository).save(org.mockito.ArgumentMatchers.argThat(saved ->
                saved.getMatch() == repair && saved.getPlayer() == creator && saved.getTeam() == home
                        && saved.getPosition() == primary && saved.getConfirmado() && saved.getRol() == PlayerRole.CAPITAN));
        org.mockito.InOrder repairBeforeMapping = org.mockito.Mockito.inOrder(matchPlayerRepository, matchResponseMapper);
        repairBeforeMapping.verify(matchPlayerRepository).save(any(MatchPlayer.class));
        repairBeforeMapping.verify(matchResponseMapper).toMatchResponses(List.of(existing, challenge, orphan, repair));
        verify(matchTeamRepository).findLocalTeamByMatch(repair);
        verify(matchTeamRepository, times(1)).findLocalTeamByMatch(any());
        verify(matchTeamRepository, never()).findVisitingTeamByMatch(any());
        verify(matchTeamRepository, never()).findByMatch(any());
        verify(playerPositionRepository).findPrimaryPositionByPlayer(creator);
        verify(matchPlayerRepository, never()).existsByMatchAndPlayer(challenge, creator);
        verify(matchPlayerRepository, never()).existsByMatchAndPlayer(org.mockito.ArgumentMatchers.eq(orphan), any());
    }

    @Test
    void missingTeamIsNotLookedUpTwiceAndDoesNotAttemptPositionOrWrite() {
        PlayerProfile creator = player("Creador");
        Match match = match(22L, creator);
        when(matchRepository.findById(22L)).thenReturn(Optional.of(match));
        when(matchResponseMapper.toMatchResponse(match)).thenReturn(response(22L));

        assertEquals(22L, queryService.getMatchById(22L).getId());
        verify(matchTeamRepository).findLocalTeamByMatch(match);
        verify(matchTeamRepository).findVisitingTeamByMatch(match);
        verify(matchTeamRepository).findByMatch(match);
        verifyNoInteractions(playerPositionRepository, positionRepository);
        verify(matchPlayerRepository, never()).save(any());
    }

    private PlayerProfile player(String alias) {
        PlayerProfile player = new PlayerProfile();
        player.setAtletaUuid(UUID.randomUUID());
        player.setAlias(alias);
        return player;
    }

    private Team team(Long id, String name) {
        Team team = new Team();
        team.setId(id);
        team.setNombre(name);
        return team;
    }

    private Match match(Long id, PlayerProfile creator) {
        Match match = new Match(MatchMode.CINCO_VS_CINCO, LocalDateTime.now().plusDays(1), creator);
        match.setId(id);
        return match;
    }

    private MatchResponse response(Long id) {
        MatchResponse response = new MatchResponse();
        response.setId(id);
        return response;
    }
}

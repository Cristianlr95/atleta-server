package com.atleta.demo.service;

import com.atleta.demo.entity.Match;
import com.atleta.demo.entity.MatchEvent;
import com.atleta.demo.entity.MatchPlayer;
import com.atleta.demo.entity.MatchTeam;
import com.atleta.demo.entity.PlayerProfile;
import com.atleta.demo.entity.Team;
import com.atleta.demo.enums.EventType;
import com.atleta.demo.enums.MatchTeamSide;
import com.atleta.demo.enums.MatchType;
import com.atleta.demo.repository.MatchEventRepository;
import com.atleta.demo.repository.MatchPlayerRepository;
import com.atleta.demo.repository.MatchTeamRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class MatchFinalScoreServiceTest {

    @Mock
    private MatchEventRepository matchEventRepository;

    @Mock
    private MatchPlayerRepository matchPlayerRepository;

    @Mock
    private MatchTeamRepository matchTeamRepository;

    private MatchFinalScoreService service;

    @BeforeEach
    void setUp() {
        service = new MatchFinalScoreService(
                matchEventRepository,
                matchPlayerRepository,
                matchTeamRepository
        );
    }

    @Test
    void applyFinalScoreSnapshot_CountsOnlyConfirmedGoalsBySide() {
        Match match = new Match();
        match.setId(42L);

        Team localTeam = team(1L);
        Team awayTeam = team(2L);
        MatchTeam localMatchTeam = new MatchTeam(match, localTeam, true);
        MatchTeam awayMatchTeam = new MatchTeam(match, awayTeam, false);

        PlayerProfile localPlayer = player();
        PlayerProfile awayPlayer = player();
        PlayerProfile ignoredPlayer = player();

        MatchPlayer localMatchPlayer = matchPlayer(match, localTeam, localPlayer, MatchTeamSide.LOCAL);
        MatchPlayer awayMatchPlayer = matchPlayer(match, awayTeam, awayPlayer, MatchTeamSide.VISITA);

        MatchEvent localGoal = goal(match, localTeam, localPlayer, true);
        MatchEvent awayGoal = goal(match, awayTeam, awayPlayer, true);
        MatchEvent pendingGoal = goal(match, localTeam, ignoredPlayer, false);
        MatchEvent assistOnly = new MatchEvent(match, EventType.ASISTENCIA, localPlayer, localTeam, localPlayer);
        assistOnly.confirmByHome();
        assistOnly.confirmByAway();

        when(matchEventRepository.findByMatchOrderByCreatedAt(match))
                .thenReturn(List.of(localGoal, awayGoal, pendingGoal, assistOnly));
        when(matchPlayerRepository.findByMatchAndPlayer(match, localPlayer)).thenReturn(Optional.of(localMatchPlayer));
        when(matchPlayerRepository.findByMatchAndPlayer(match, awayPlayer)).thenReturn(Optional.of(awayMatchPlayer));
        when(matchTeamRepository.findByMatch(match)).thenReturn(List.of(localMatchTeam, awayMatchTeam));

        service.applyFinalScoreSnapshot(match);

        assertEquals(1, match.getFinalScoreLocal());
        assertEquals(1, match.getFinalScoreAway());
        assertEquals(1, localMatchTeam.getGoles());
        assertEquals(1, awayMatchTeam.getGoles());
        verify(matchTeamRepository).saveAll(anyList());
    }

    @Test
    void rejectsConfirmedGoalWithoutResolvableSideBeforePersistingScore() {
        Match match = new Match();
        match.setId(43L);
        match.setFinalScoreLocal(2);
        match.setFinalScoreAway(1);
        PlayerProfile scorer = player();
        Team unrelated = team(99L);
        MatchEvent event = goal(match, unrelated, scorer, true);
        when(matchEventRepository.findByMatchOrderByCreatedAt(match)).thenReturn(List.of(event));
        when(matchPlayerRepository.findByMatchAndPlayer(match, scorer)).thenReturn(Optional.empty());
        when(matchTeamRepository.findLocalTeamByMatch(match)).thenReturn(Optional.of(new MatchTeam(match, team(1L), true)));
        when(matchTeamRepository.findVisitingTeamByMatch(match)).thenReturn(Optional.of(new MatchTeam(match, team(2L), false)));

        assertThrows(IllegalArgumentException.class, () -> service.applyFinalScoreSnapshot(match));
        assertEquals(2, match.getFinalScoreLocal());
        assertEquals(1, match.getFinalScoreAway());
        verify(matchTeamRepository, never()).saveAll(anyList());
    }

    @Test
    void rejectsInternalGoalWithoutExplicitSideEvenWhenClubIsKnown() {
        Match match = new Match();
        match.setId(44L);
        match.setMatchType(MatchType.INTERNAL);
        Team club = team(1L);
        PlayerProfile scorer = player();
        MatchPlayer participant = matchPlayer(match, club, scorer, null);
        MatchEvent event = goal(match, club, scorer, true);
        when(matchEventRepository.findByMatchOrderByCreatedAt(match)).thenReturn(List.of(event));
        when(matchPlayerRepository.findByMatchAndPlayer(match, scorer)).thenReturn(Optional.of(participant));

        assertThrows(IllegalArgumentException.class, () -> service.applyFinalScoreSnapshot(match));
        verify(matchTeamRepository, never()).saveAll(anyList());
    }

    @Test
    void internalGoalWithExplicitAwaySideCountsForAway() {
        Match match = new Match();
        match.setId(45L);
        match.setMatchType(MatchType.INTERNAL);
        Team club = team(1L);
        PlayerProfile scorer = player();
        MatchEvent event = goal(match, club, scorer, true);
        when(matchEventRepository.findByMatchOrderByCreatedAt(match)).thenReturn(List.of(event));
        when(matchPlayerRepository.findByMatchAndPlayer(match, scorer))
                .thenReturn(Optional.of(matchPlayer(match, club, scorer, MatchTeamSide.VISITA)));
        when(matchTeamRepository.findByMatch(match)).thenReturn(List.of(new MatchTeam(match, club, true)));

        service.applyFinalScoreSnapshot(match);

        assertEquals(0, match.getFinalScoreLocal());
        assertEquals(1, match.getFinalScoreAway());
    }

    @Test
    void friendlyLegacyGoalResolvesAwayFromEventTeam() {
        Match match = new Match();
        match.setId(46L);
        Team home = team(1L);
        Team away = team(2L);
        PlayerProfile scorer = player();
        MatchTeam local = new MatchTeam(match, home, true);
        MatchTeam visiting = new MatchTeam(match, away, false);
        when(matchEventRepository.findByMatchOrderByCreatedAt(match)).thenReturn(List.of(goal(match, away, scorer, true)));
        when(matchPlayerRepository.findByMatchAndPlayer(match, scorer)).thenReturn(Optional.empty());
        when(matchTeamRepository.findLocalTeamByMatch(match)).thenReturn(Optional.of(local));
        when(matchTeamRepository.findVisitingTeamByMatch(match)).thenReturn(Optional.of(visiting));
        when(matchTeamRepository.findByMatch(match)).thenReturn(List.of(local, visiting));

        service.applyFinalScoreSnapshot(match);

        assertEquals(0, match.getFinalScoreLocal());
        assertEquals(1, match.getFinalScoreAway());
    }

    @Test
    void legacyParticipantTeamPrecedesContradictoryEventTeam() {
        Match match = new Match();
        Team home = team(1L);
        Team away = team(2L);
        PlayerProfile scorer = player();
        MatchTeam local = new MatchTeam(match, home, true);
        MatchTeam visiting = new MatchTeam(match, away, false);
        when(matchEventRepository.findByMatchOrderByCreatedAt(match)).thenReturn(List.of(goal(match, away, scorer, true)));
        when(matchPlayerRepository.findByMatchAndPlayer(match, scorer))
                .thenReturn(Optional.of(matchPlayer(match, home, scorer, null)));
        when(matchTeamRepository.findLocalTeamByMatch(match)).thenReturn(Optional.of(local));
        when(matchTeamRepository.findVisitingTeamByMatch(match)).thenReturn(Optional.of(visiting));
        when(matchTeamRepository.findByMatch(match)).thenReturn(List.of(local, visiting));

        service.applyFinalScoreSnapshot(match);
        assertEquals(1, match.getFinalScoreLocal());
        assertEquals(0, match.getFinalScoreAway());
        verify(matchTeamRepository).findLocalTeamByMatch(match);
        verify(matchTeamRepository).findVisitingTeamByMatch(match);
    }

    @Test
    void preservesLocalPrecedenceForLegacyDuplicateClubAcrossSides() {
        Match match = new Match();
        Team club = team(1L);
        PlayerProfile scorer = player();
        MatchTeam local = new MatchTeam(match, club, true);
        MatchTeam visiting = new MatchTeam(match, club, false);
        when(matchEventRepository.findByMatchOrderByCreatedAt(match)).thenReturn(List.of(goal(match, club, scorer, true)));
        when(matchPlayerRepository.findByMatchAndPlayer(match, scorer)).thenReturn(Optional.empty());
        when(matchTeamRepository.findLocalTeamByMatch(match)).thenReturn(Optional.of(local));
        when(matchTeamRepository.findVisitingTeamByMatch(match)).thenReturn(Optional.of(visiting));
        when(matchTeamRepository.findByMatch(match)).thenReturn(List.of(local, visiting));
        service.applyFinalScoreSnapshot(match);
        assertEquals(1, match.getFinalScoreLocal());
        assertEquals(0, match.getFinalScoreAway());
    }

    @Test
    void usesEventTeamWhenLegacyParticipantTeamCannotResolveAndLocalRowLacksTeam() {
        Match match = new Match();
        Team away = team(2L);
        PlayerProfile scorer = player();
        MatchTeam local = new MatchTeam(match, null, true);
        MatchTeam visiting = new MatchTeam(match, away, false);
        when(matchEventRepository.findByMatchOrderByCreatedAt(match)).thenReturn(List.of(goal(match, away, scorer, true)));
        when(matchPlayerRepository.findByMatchAndPlayer(match, scorer))
                .thenReturn(Optional.of(matchPlayer(match, team(3L), scorer, null)));
        when(matchTeamRepository.findLocalTeamByMatch(match)).thenReturn(Optional.of(local));
        when(matchTeamRepository.findVisitingTeamByMatch(match)).thenReturn(Optional.of(visiting));
        when(matchTeamRepository.findByMatch(match)).thenReturn(List.of(local, visiting));

        service.applyFinalScoreSnapshot(match);
        assertEquals(0, match.getFinalScoreLocal());
        assertEquals(1, match.getFinalScoreAway());
        verify(matchTeamRepository, org.mockito.Mockito.times(2)).findLocalTeamByMatch(match);
        verify(matchTeamRepository, org.mockito.Mockito.times(2)).findVisitingTeamByMatch(match);
    }

    @Test
    void withoutAssignedTeamsStillUpdatesMatchScoreButDoesNotSaveEmptyTeamList() {
        Match match = new Match();
        Team club = team(1L);
        PlayerProfile scorer = player();
        when(matchEventRepository.findByMatchOrderByCreatedAt(match)).thenReturn(List.of(goal(match, club, scorer, true)));
        when(matchPlayerRepository.findByMatchAndPlayer(match, scorer))
                .thenReturn(Optional.of(matchPlayer(match, club, scorer, MatchTeamSide.LOCAL)));
        service.applyFinalScoreSnapshot(match);
        assertEquals(1, match.getFinalScoreLocal());
        assertEquals(0, match.getFinalScoreAway());
        verify(matchTeamRepository, never()).saveAll(anyList());
        verify(matchTeamRepository, never()).findLocalTeamByMatch(any());
        verify(matchTeamRepository, never()).findVisitingTeamByMatch(any());
    }

    @Test
    void rejectsUnknownInternalSideWhenParticipantRowDoesNotExist() {
        Match match = new Match();
        match.setMatchType(MatchType.INTERNAL);
        PlayerProfile scorer = player();
        when(matchEventRepository.findByMatchOrderByCreatedAt(match))
                .thenReturn(List.of(goal(match, team(1L), scorer, true)));
        var ex = assertThrows(IllegalArgumentException.class, () -> service.applyFinalScoreSnapshot(match));
        assertEquals("No se puede cerrar el partido: gol confirmado sin lado identificable", ex.getMessage());
        verify(matchTeamRepository, never()).findLocalTeamByMatch(any());
        verify(matchTeamRepository, never()).saveAll(anyList());
    }

    private MatchEvent goal(Match match, Team team, PlayerProfile player, boolean confirmed) {
        MatchEvent event = new MatchEvent(match, EventType.GOL, player, team, player);
        if (confirmed) {
            event.confirmByHome();
            event.confirmByAway();
        }
        return event;
    }

    private MatchPlayer matchPlayer(Match match, Team team, PlayerProfile player, MatchTeamSide side) {
        MatchPlayer matchPlayer = new MatchPlayer();
        matchPlayer.setMatch(match);
        matchPlayer.setTeam(team);
        matchPlayer.setPlayer(player);
        matchPlayer.setTeamSide(side);
        return matchPlayer;
    }

    private PlayerProfile player() {
        PlayerProfile player = new PlayerProfile();
        player.setAtletaUuid(UUID.randomUUID());
        return player;
    }

    private Team team(Long id) {
        Team team = new Team();
        team.setId(id);
        return team;
    }
}

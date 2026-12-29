package com.atleta.demo.service;

import com.atleta.demo.entity.Match;
import com.atleta.demo.entity.MatchTeam;
import com.atleta.demo.entity.PlayerPosition;
import com.atleta.demo.entity.PlayerProfile;
import com.atleta.demo.entity.Position;
import com.atleta.demo.entity.Team;
import com.atleta.demo.enums.MatchTeamSide;
import com.atleta.demo.repository.MatchTeamRepository;
import com.atleta.demo.repository.PlayerPositionRepository;
import com.atleta.demo.repository.PositionRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.Mockito.*;

// This suite depends on fresh repository mocks for each independent lookup contract.
@TestInstance(TestInstance.Lifecycle.PER_METHOD)
class LegacyMatchAssignmentsTest {
    private final Match match = new Match();
    private final MatchTeamRepository teams = mock(MatchTeamRepository.class);
    private final PlayerPositionRepository playerPositions = mock(PlayerPositionRepository.class);
    private final PositionRepository positions = mock(PositionRepository.class);

    @Test
    void defaultTeamPreservesPrecedenceAndShortCircuit() {
        Team local = team(1L);
        when(teams.findLocalTeamByMatch(match)).thenReturn(Optional.of(new MatchTeam(match, local, true)));
        assertSame(local, assertDoesNotThrow(() -> LegacyMatchAssignments.defaultTeam(match, teams)));
        verify(teams, never()).findVisitingTeamByMatch(match);
        verify(teams, never()).findByMatch(match);

        reset(teams);
        Team away = team(2L);
        when(teams.findLocalTeamByMatch(match)).thenReturn(Optional.of(new MatchTeam(match, null, true)));
        when(teams.findVisitingTeamByMatch(match)).thenReturn(Optional.of(new MatchTeam(match, away, false)));
        assertSame(away, assertDoesNotThrow(() -> LegacyMatchAssignments.defaultTeam(match, teams)));
        verify(teams, never()).findByMatch(match);
    }

    @Test
    void defaultTeamRetainsFirstLegacyRowAndEmptyCatalog() {
        Team first = team(8L);
        Team later = team(9L);
        when(teams.findByMatch(match)).thenReturn(List.of(new MatchTeam(match, first, true), new MatchTeam(match, later, false)));
        assertSame(first, assertDoesNotThrow(() -> LegacyMatchAssignments.defaultTeam(match, teams)));

        when(teams.findByMatch(match)).thenReturn(List.of(new MatchTeam(match, null, true), new MatchTeam(match, later, false)));
        assertNull(assertDoesNotThrow(() -> LegacyMatchAssignments.defaultTeam(match, teams)));

        when(teams.findByMatch(match)).thenReturn(List.of());
        assertNull(assertDoesNotThrow(() -> LegacyMatchAssignments.defaultTeam(match, teams)));
    }

    @Test
    void positionPolicyKeepsNullGuardAndFirstValidPrimary() {
        assertNull(assertDoesNotThrow(() -> LegacyMatchAssignments.defaultPosition(null, playerPositions, positions)));
        verifyNoInteractions(playerPositions, positions);

        PlayerProfile player = new PlayerProfile();
        Position primary = new Position("Defensa");
        when(playerPositions.findPrimaryPositionByPlayer(player)).thenReturn(Optional.of(new PlayerPosition(player, primary, 1, 0)));
        assertSame(primary, assertDoesNotThrow(() -> LegacyMatchAssignments.defaultPosition(player, playerPositions, positions)));
        verifyNoInteractions(positions);
    }

    @Test
    void positionLookupFallsBackToFirstCatalogAndKeepsSocialLookupContract() {
        PlayerProfile player = new PlayerProfile();
        Position first = new Position("Arquero");
        Position later = new Position("Defensa");
        when(playerPositions.findPrimaryPositionByPlayer(player)).thenReturn(Optional.of(new PlayerPosition()));
        when(positions.findAllOrderByNombre()).thenReturn(List.of(first, later));
        assertSame(first, assertDoesNotThrow(() -> LegacyMatchAssignments.primaryOrFirstPosition(player, playerPositions, positions)));
        when(positions.findAllOrderByNombre()).thenReturn(List.of());
        assertNull(assertDoesNotThrow(() -> LegacyMatchAssignments.primaryOrFirstPosition(player, playerPositions, positions)));
        assertNull(assertDoesNotThrow(() -> LegacyMatchAssignments.primaryOrFirstPosition(null, playerPositions, positions)));
        verify(playerPositions).findPrimaryPositionByPlayer(null);
    }

    @Test
    void teamSideRequiresBothReadsAndPrefersLocalForDuplicateClub() {
        Team shared = team(1L);
        when(teams.findLocalTeamByMatch(match)).thenReturn(Optional.of(new MatchTeam(match, shared, true)));
        when(teams.findVisitingTeamByMatch(match)).thenReturn(Optional.of(new MatchTeam(match, shared, false)));
        assertSame(MatchTeamSide.LOCAL, assertDoesNotThrow(() -> LegacyMatchAssignments.teamSide(match, team(1L), teams)));
        var order = inOrder(teams);
        order.verify(teams).findLocalTeamByMatch(match);
        order.verify(teams).findVisitingTeamByMatch(match);
    }

    @Test
    void teamSideVisitorAndUnknownTeamAreNotConfused() {
        Team away = team(2L);
        when(teams.findLocalTeamByMatch(match)).thenReturn(Optional.of(new MatchTeam(match, null, true)));
        when(teams.findVisitingTeamByMatch(match)).thenReturn(Optional.of(new MatchTeam(match, away, false)));
        assertSame(MatchTeamSide.VISITA, assertDoesNotThrow(() -> LegacyMatchAssignments.teamSide(match, team(2L), teams)));
        assertNull(assertDoesNotThrow(() -> LegacyMatchAssignments.teamSide(match, team(3L), teams)));
        reset(teams);
        assertNull(assertDoesNotThrow(() -> LegacyMatchAssignments.teamSide(match, team(3L), teams)));
    }

    private static Team team(Long id) {
        Team team = new Team();
        team.setId(id);
        return team;
    }
}

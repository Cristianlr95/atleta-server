package com.atleta.demo.service;

import com.atleta.demo.dto.response.TeamActiveMemberResponse;
import com.atleta.demo.dto.response.TeamExternalRecordResponse;
import com.atleta.demo.entity.Match;
import com.atleta.demo.entity.MatchTeam;
import com.atleta.demo.entity.PlayerPosition;
import com.atleta.demo.entity.PlayerProfile;
import com.atleta.demo.entity.Position;
import com.atleta.demo.entity.Team;
import com.atleta.demo.entity.TeamMember;
import com.atleta.demo.enums.MatchStatus;
import com.atleta.demo.enums.MatchType;
import com.atleta.demo.enums.PlayerRole;
import com.atleta.demo.repository.MatchTeamRepository;
import com.atleta.demo.repository.PlayerHistoryRepository;
import com.atleta.demo.repository.PlayerPositionRepository;
import com.atleta.demo.repository.TeamMemberRepository;
import com.atleta.demo.repository.TeamRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.dao.IncorrectResultSizeDataAccessException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

@TestInstance(TestInstance.Lifecycle.PER_METHOD)
class TeamReadPerformanceContractTest {
    private final TeamRepository teams = mock(TeamRepository.class);
    private final TeamMemberRepository members = mock(TeamMemberRepository.class);
    private final PlayerPositionRepository positions = mock(PlayerPositionRepository.class);
    private final PlayerHistoryRepository history = mock(PlayerHistoryRepository.class);
    private final RatingService ratings = mock(RatingService.class);
    private final MatchTeamRepository matchTeams = mock(MatchTeamRepository.class);
    private final TeamService rosterService = new TeamService(teams, null, members, null, positions, null, null, ratings, history, null);
    private final TeamLeaderboardService leaderboard = new TeamLeaderboardService(teams, members, ratings, matchTeams, null);
    private final PlayerProfile captain = player("Capitan");
    private final Team team = new Team("Equipo", captain);

    TeamReadPerformanceContractTest() {
        team.setId(1L);
        when(teams.findById(1L)).thenReturn(Optional.of(team));
    }

    @Test
    void rosterPreservesOrderDuplicateMembersMissingPositionsOvrAndHistory() {
        PlayerProfile beta = player("Beta");
        PlayerProfile gamma = player("Gamma");
        List<TeamMember> roster = List.of(member(beta), member(captain), member(captain), member(gamma));
        Position defense = new Position("Defensa");
        defense.setId(88L);
        PlayerPosition legacyBeta = new PlayerPosition(beta, defense, 1);
        PlayerPosition legacyGamma = new PlayerPosition(gamma, null, 1);
        // Baseline and batched path have the same input values.
        when(members.findActiveByTeam(team)).thenReturn(roster);
        when(members.findActiveRosterByTeam(team)).thenReturn(roster);
        when(positions.findPrimaryPositionByPlayer(beta)).thenReturn(Optional.of(legacyBeta));
        when(positions.findPrimaryPositionByPlayer(captain)).thenReturn(Optional.empty());
        when(positions.findPrimaryPositionByPlayer(gamma)).thenReturn(Optional.of(legacyGamma));
        List<UUID> uniqueIds = List.of(beta.getAtletaUuid(), captain.getAtletaUuid(), gamma.getAtletaUuid());
        when(positions.findPrimaryPositionRows(uniqueIds)).thenReturn(List.of(primary(beta, 88L, "Defensa"), primary(gamma, null, null)));
        when(ratings.calculateHybridOVRBatch(roster.stream().map(m -> m.getPlayer().getAtletaUuid()).toList()))
                .thenReturn(Map.of(beta.getAtletaUuid(), new BigDecimal("81.25")));
        var totals = mock(PlayerHistoryRepository.GoalTotals.class);
        when(totals.getPlayerUuid()).thenReturn(beta.getAtletaUuid());
        when(totals.getTotalGoals()).thenReturn(12L);
        when(totals.getTotalAssists()).thenReturn(4L);
        when(totals.getTeamMatches()).thenReturn(0L);
        when(history.summarizeGoals(uniqueIds, 1L)).thenReturn(List.of(totals));

        List<TeamActiveMemberResponse> result = rosterService.getActiveMembersByTeam(1L);

        assertThat(result).extracting(TeamActiveMemberResponse::getAlias).containsExactly("Beta", "Capitan", "Capitan", "Gamma");
        assertThat(result).extracting(TeamActiveMemberResponse::getPrimaryPositionId).containsExactly(88L, null, null, null);
        assertThat(result).extracting(TeamActiveMemberResponse::getPrimaryPositionName).containsExactly("Defensa", null, null, null);
        assertThat(result).extracting(TeamActiveMemberResponse::getOvr).containsExactly(new BigDecimal("81.25"), BigDecimal.valueOf(65), BigDecimal.valueOf(65), BigDecimal.valueOf(65));
        assertThat(result.getFirst().getTotalGoals()).isEqualTo(12L);
        assertThat(result.getFirst().getTotalAssists()).isEqualTo(4L);
        assertThat(result.getFirst().getTeamMatches()).isNull();
        assertThat(result.getFirst().getTeamGoals()).isNull();
        assertThat(result.get(1).getTotalGoals()).isNull();
        verify(positions, never()).findPrimaryPositionByPlayer(any());
        verify(positions).findPrimaryPositionRows(uniqueIds);
        verify(members).findActiveRosterByTeam(team);
        verify(history).summarizeGoals(uniqueIds, 1L);
        verify(ratings).calculateHybridOVRBatch(roster.stream().map(m -> m.getPlayer().getAtletaUuid()).toList());
    }

    @Test
    void rosterBatchIsBoundedAndEmptyRosterDoesNotReadPositions() {
        List<TeamMember> roster = IntStream.range(0, 501).mapToObj(i -> member(player("fixture-" + i))).toList();
        List<UUID> ids = roster.stream().map(m -> m.getPlayer().getAtletaUuid()).toList();
        when(members.findActiveByTeam(team)).thenReturn(roster);
        when(members.findActiveRosterByTeam(team)).thenReturn(roster);
        when(ratings.calculateHybridOVRBatch(ids)).thenReturn(Map.of());

        assertThat(rosterService.getActiveMembersByTeam(1L)).hasSize(501);

        verify(positions).findPrimaryPositionRows(ids.subList(0, 500));
        verify(positions).findPrimaryPositionRows(ids.subList(500, 501));
        verify(positions, never()).findPrimaryPositionByPlayer(any());
        clearInvocations(positions, ratings, history);
        when(members.findActiveByTeam(team)).thenReturn(List.of());
        when(members.findActiveRosterByTeam(team)).thenReturn(List.of());
        assertThat(rosterService.getActiveMembersByTeam(1L)).isEmpty();
        verifyNoInteractions(positions, history, ratings);
    }

    @Test
    void duplicatePrimaryPositionsRetainThePriorFailClosedSingleResultContract() {
        when(members.findActiveByTeam(team)).thenReturn(List.of(member(captain)));
        when(members.findActiveRosterByTeam(team)).thenReturn(List.of(member(captain)));
        when(ratings.calculateHybridOVRBatch(any())).thenReturn(Map.of());
        when(positions.findPrimaryPositionByPlayer(captain)).thenThrow(new IncorrectResultSizeDataAccessException(1));
        when(positions.findPrimaryPositionRows(List.of(captain.getAtletaUuid())))
                .thenReturn(List.of(primary(captain, 1L, "A"), primary(captain, 2L, "B")));
        assertThatThrownBy(() -> rosterService.getActiveMembersByTeam(1L))
                .isInstanceOf(IncorrectResultSizeDataAccessException.class);
    }

    @Test
    void externalRecordPreservesWdlLegacyNullsCardinalityAndAclWithoutPerMatchReads() {
        Team rival = new Team("Rival", player("Rival"));
        rival.setId(2L);
        Team extra = new Team("Otro", player("Otro"));
        extra.setId(3L);
        List<MatchTeam> own = new ArrayList<>();
        addFixture(own, MatchType.FRIENDLY, MatchStatus.FINALIZADO, 4, rival, 2);
        addFixture(own, MatchType.POINTS, MatchStatus.FINALIZADO, null, rival, null);
        addFixture(own, null, MatchStatus.FINALIZADO, 0, rival, 1);
        addFixture(own, MatchType.INTERNAL, MatchStatus.FINALIZADO, 5, rival, 0);
        addFixture(own, MatchType.POINTS, MatchStatus.CREADO, 5, rival, 0);
        Match incomplete = match(MatchType.POINTS, MatchStatus.FINALIZADO);
        MatchTeam incompleteSide = side(incomplete, team, 5);
        own.add(incompleteSide);
        when(matchTeams.findByMatch(incomplete)).thenReturn(List.of(incompleteSide));
        Match duplicate = match(MatchType.POINTS, MatchStatus.FINALIZADO);
        MatchTeam duplicateSide = side(duplicate, team, 5);
        own.add(duplicateSide);
        when(matchTeams.findByMatch(duplicate)).thenReturn(List.of(duplicateSide, side(duplicate, team, 0)));
        Match crowded = match(MatchType.POINTS, MatchStatus.FINALIZADO);
        MatchTeam crowdedSide = side(crowded, team, 5);
        own.add(crowdedSide);
        when(matchTeams.findByMatch(crowded)).thenReturn(List.of(crowdedSide, side(crowded, rival, 0), side(crowded, extra, 0)));
        when(matchTeams.findByTeam(team)).thenReturn(own);
        when(members.findActiveByTeam(team)).thenReturn(List.of(member(captain)));
        when(matchTeams.findExternalScoreRows(team, MatchStatus.FINALIZADO, MatchType.INTERNAL))
                .thenReturn(List.of(score(4, 2), score(null, null), score(0, 1)));

        assertThat(leaderboard.getExternalRecord(1L, captain.getAtletaUuid()))
                .isEqualTo(new TeamExternalRecordResponse(1L, "Equipo", 3, 1, 1, 1, 4));
        verify(matchTeams).findExternalScoreRows(team, MatchStatus.FINALIZADO, MatchType.INTERNAL);
        verify(matchTeams, never()).findByMatch(any());
        verify(matchTeams, never()).findByTeam(any());
        clearInvocations(matchTeams);
        assertThatThrownBy(() -> leaderboard.getExternalRecord(1L, UUID.randomUUID()))
                .isInstanceOf(AccessDeniedException.class);
        verifyNoInteractions(matchTeams);
    }

    private void addFixture(List<MatchTeam> own, MatchType type, MatchStatus status, Integer goals, Team rival, Integer against) {
        Match match = match(type, status);
        MatchTeam participation = side(match, team, goals);
        own.add(participation);
        when(matchTeams.findByMatch(match)).thenReturn(List.of(participation, side(match, rival, against)));
    }

    private static PlayerProfile player(String alias) {
        PlayerProfile player = new PlayerProfile();
        player.setAtletaUuid(UUID.randomUUID());
        player.setAlias(alias);
        return player;
    }

    private TeamMember member(PlayerProfile player) {
        return new TeamMember(team, player, PlayerRole.JUGADOR);
    }

    private static PlayerPositionRepository.PrimaryPositionRow primary(PlayerProfile player, Long id, String name) {
        return new PlayerPositionRepository.PrimaryPositionRow() {
            public UUID getPlayerUuid() { return player.getAtletaUuid(); }
            public Long getPositionId() { return id; }
            public String getPositionName() { return name; }
        };
    }

    private static MatchTeamRepository.ExternalScoreRow score(Integer goals, Integer against) {
        return new MatchTeamRepository.ExternalScoreRow() {
            public Integer getGoalsFor() { return goals; }
            public Integer getGoalsAgainst() { return against; }
        };
    }

    private static Match match(MatchType type, MatchStatus status) {
        Match match = new Match();
        match.setEstado(status);
        ReflectionTestUtils.setField(match, "matchType", type);
        return match;
    }

    private static MatchTeam side(Match match, Team side, Integer goals) {
        MatchTeam matchTeam = new MatchTeam(match, side, true);
        matchTeam.setGoles(goals);
        return matchTeam;
    }
}

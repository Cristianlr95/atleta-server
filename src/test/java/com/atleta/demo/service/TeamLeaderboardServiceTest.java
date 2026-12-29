package com.atleta.demo.service;

import com.atleta.demo.dto.response.TeamLeaderboardEntryResponse;
import com.atleta.demo.dto.response.TeamExternalRecordResponse;
import com.atleta.demo.entity.PlayerProfile;
import com.atleta.demo.entity.Team;
import com.atleta.demo.entity.TeamMember;
import com.atleta.demo.enums.MatchStatus;
import com.atleta.demo.enums.MatchType;
import com.atleta.demo.repository.MatchTeamRepository;
import com.atleta.demo.repository.TeamMemberRepository;
import com.atleta.demo.repository.TeamRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.access.AccessDeniedException;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@TestInstance(TestInstance.Lifecycle.PER_METHOD)
class TeamLeaderboardServiceTest {
    @Mock private TeamRepository teamRepository;
    @Mock private TeamMemberRepository teamMemberRepository;
    @Mock private RatingService ratingService;
    @Mock private MatchTeamRepository matchTeamRepository;
    @Mock private RankingStatsService rankingGoalsService;

    private TeamLeaderboardService service;
    private Team team;
    private PlayerProfile alpha;
    private PlayerProfile beta;
    private PlayerProfile unrated;

    @BeforeEach
    void setUp() {
        service = new TeamLeaderboardService(teamRepository, teamMemberRepository, ratingService, matchTeamRepository, rankingGoalsService);
        alpha = player("11111111-1111-1111-1111-111111111111", "Alpha");
        beta = player("22222222-2222-2222-2222-222222222222", "Beta");
        unrated = player("33333333-3333-3333-3333-333333333333", "Sin rating");
        team = new Team("Atleta FC", alpha);
        team.setId(77L);
        when(teamRepository.findById(77L)).thenReturn(Optional.of(team));
    }

    @Test
    void ranksTiesStablyAndKeepsUnratedMembersWithoutInventingOvr() {
        List<TeamMember> members = List.of(member(alpha), member(beta), member(unrated));
        when(teamMemberRepository.findActiveByTeam(team)).thenReturn(members);
        when(ratingService.calculateHybridOVRBatch(List.of(
                alpha.getAtletaUuid(), beta.getAtletaUuid(), unrated.getAtletaUuid())))
                .thenReturn(Map.of(alpha.getAtletaUuid(), new BigDecimal("80.37"),
                        beta.getAtletaUuid(), new BigDecimal("80.37")));
        when(rankingGoalsService.calculate(List.of(alpha.getAtletaUuid(), beta.getAtletaUuid(), unrated.getAtletaUuid()), 77L, null))
                .thenReturn(java.util.Map.of(alpha.getAtletaUuid(), new RankingStatsService.Goals(0L, null, 0L, null, List.of(), null, 2L, 1L, 0L, 1L)));

        List<TeamLeaderboardEntryResponse> result = service.getLeaderboard(77L, alpha.getAtletaUuid());

        assertEquals(List.of("Alpha", "Beta", "Sin rating"), result.stream().map(TeamLeaderboardEntryResponse::alias).toList());
        assertEquals(1, result.get(0).rank());
        assertEquals(1, result.get(1).rank());
        assertEquals(2, result.get(0).matchesPlayed());
        assertEquals(0, result.get(1).matchesPlayed());
        assertEquals(0L, result.get(0).goalsScored());
        assertNull(result.get(1).goalsScored());
        assertEquals(new BigDecimal("80.37"), result.get(0).score());
        assertNull(result.get(2).score());
        assertEquals(false, result.get(2).rated());
        verify(ratingService).calculateHybridOVRBatch(List.of(
                alpha.getAtletaUuid(), beta.getAtletaUuid(), unrated.getAtletaUuid()));
    }

    @Test
    void rejectsUsersOutsideTheTeamBeforeReadingRatings() {
        when(teamMemberRepository.findActiveByTeam(team)).thenReturn(List.of(member(alpha)));

        assertThrows(AccessDeniedException.class,
                () -> service.getLeaderboard(77L, UUID.fromString("99999999-9999-9999-9999-999999999999")));
    }

    @Test
    void returnsEmptyLeaderboardForAuthorizedCreatorOfEmptyTeam() {
        when(teamMemberRepository.findActiveByTeam(team)).thenReturn(List.of());

        assertEquals(List.of(), service.getLeaderboard(77L, alpha.getAtletaUuid()));
    }

    @Test
    void externalRecordCountsOnlyFinalizedMatchesAgainstAnotherTeam() {
        when(teamMemberRepository.findActiveByTeam(team)).thenReturn(List.of(member(alpha)));
        when(matchTeamRepository.findExternalScoreRows(team, MatchStatus.FINALIZADO, MatchType.INTERNAL))
                .thenReturn(List.of(score(3, 1), score(0, 0)));

        TeamExternalRecordResponse record = service.getExternalRecord(77L, alpha.getAtletaUuid());

        assertEquals(2, record.matchesPlayed());
        assertEquals(1, record.wins());
        assertEquals(1, record.draws());
        assertEquals(0, record.losses());
        assertEquals(4, record.points());
        verify(matchTeamRepository).findExternalScoreRows(team, MatchStatus.FINALIZADO, MatchType.INTERNAL);
        verify(matchTeamRepository, org.mockito.Mockito.never()).findByMatch(org.mockito.ArgumentMatchers.any());
        verify(matchTeamRepository, org.mockito.Mockito.never()).findByTeam(org.mockito.ArgumentMatchers.any());
    }

    private PlayerProfile player(String uuid, String alias) {
        PlayerProfile player = new PlayerProfile();
        player.setAtletaUuid(UUID.fromString(uuid));
        player.setAlias(alias);
        return player;
    }

    private TeamMember member(PlayerProfile player) {
        TeamMember member = new TeamMember(team, player);
        member.setActivo(true);
        return member;
    }

    private MatchTeamRepository.ExternalScoreRow score(Integer goals, Integer against) {
        return new MatchTeamRepository.ExternalScoreRow() {
            public Integer getGoalsFor() { return goals; }
            public Integer getGoalsAgainst() { return against; }
        };
    }
}

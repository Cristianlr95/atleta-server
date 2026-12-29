package com.atleta.demo.service;

import com.atleta.demo.dto.response.TeamRosterEnrichmentResponse.RatingStatus;
import com.atleta.demo.entity.PlayerProfile;
import com.atleta.demo.entity.PlayerRating;
import com.atleta.demo.enums.PriorityLevel;
import com.atleta.demo.enums.RoleType;
import com.atleta.demo.repository.*;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.anyList;

class TeamRosterEnrichmentUnitTest {
    @Test
    void absentAndOverflowAreDistinctFromZeroRating() {
        UUID absent = UUID.randomUUID(), overflow = UUID.randomUUID(), zero = UUID.randomUUID();
        PlayerRatingRepository ratingRepo = mock(PlayerRatingRepository.class);
        RankingStatsService stats = mock(RankingStatsService.class);
        RatingService service = new RatingService(mock(RatingCalculationEngine.class), ratingRepo,
                mock(RatingHistoryRepository.class), mock(PlayerProfileRepository.class),
                mock(PlayerPositionRepository.class), mock(MatchRepository.class), stats);
        when(ratingRepo.findOrderedByPlayerProfileIds(List.of(zero, absent, overflow)))
                .thenReturn(List.of(rating(zero, BigDecimal.ZERO), rating(overflow, BigDecimal.valueOf(80))));
        when(stats.countFinalizedMatchesBatch(List.of(zero, overflow)))
                .thenReturn(Map.of(overflow, (long) Integer.MAX_VALUE + 1));
        var result = service.calculateRosterRatings(List.of(zero, absent, overflow));
        assertEquals(RatingStatus.UNRATED, result.get(absent).status());
        assertNull(result.get(absent).rating());
        assertEquals(RatingStatus.UNAVAILABLE, result.get(overflow).status());
        assertNull(result.get(overflow).rating());
        assertEquals(RatingStatus.RATED, result.get(zero).status());
        assertEquals(0, result.get(zero).rating().hybridOVR().compareTo(BigDecimal.ZERO));
        assertEquals(0, result.get(zero).rating().totalMatchesPlayed());
        verify(stats, never()).countFinalizedMatches(any());
    }

    @Test
    void duplicateRosterRowsKeepFirstOccurrenceAndMembershipChangesRejectPayload() {
        UUID first = UUID.randomUUID(), second = UUID.randomUUID();
        TeamMemberRepository teamMembers = mock(TeamMemberRepository.class);
        RatingService ratings = mock(RatingService.class);
        TeamService teams = new TeamService(mock(TeamRepository.class), mock(PlayerProfileRepository.class), teamMembers,
                mock(TeamStatsRepository.class), mock(PlayerPositionRepository.class), mock(TeamInviteRepository.class),
                mock(MatchInviteRepository.class), ratings, mock(PlayerHistoryRepository.class), mock(AthleteRepository.class));
        List<TeamMemberRepository.RosterAvatarRow> rows = List.of(row(1L, first, null), row(2L, second, ""), row(3L, first, null));
        when(teamMembers.findVisibleRosterAvatars(77L)).thenReturn(rows, rows);
        when(ratings.calculateRosterRatings(List.of(first, second))).thenReturn(Map.of(first,
                new RatingService.RosterRating(null, RatingStatus.UNRATED), second,
                new RatingService.RosterRating(null, RatingStatus.UNAVAILABLE)));
        var result = teams.getActiveMemberEnrichment(77L).orElseThrow();
        assertEquals(List.of(first, second), result.members().stream().map(m -> m.playerUuid()).toList());
        assertNull(result.members().getFirst().pictureUrl());
        assertEquals("", result.members().getLast().pictureUrl());
        assertTrue(result.members().getLast().ratingUnavailable());
        assertFalse(result.members().getFirst().ratingUnavailable());
        verify(ratings, times(1)).calculateRosterRatings(List.of(first, second));
        when(teamMembers.findVisibleRosterAvatars(77L)).thenReturn(rows, List.of(row(1L, first, null), row(2L, second, "")));
        assertThrows(TeamService.RosterSnapshotChangedException.class, () -> teams.getActiveMemberEnrichment(77L));
        when(teamMembers.findVisibleRosterAvatars(77L)).thenReturn(rows, List.of(row(1L, first, "changed"), row(2L, second, ""), row(3L, first, "changed")));
        assertThrows(TeamService.RosterSnapshotChangedException.class, () -> teams.getActiveMemberEnrichment(77L));
    }

    private PlayerRating rating(UUID id, BigDecimal score) {
        PlayerProfile profile = new PlayerProfile();
        profile.setAtletaUuid(id);
        return new PlayerRating(profile, RoleType.ATAQUE, PriorityLevel.PRINCIPAL, score);
    }

    private TeamMemberRepository.RosterAvatarRow row(Long memberId, UUID playerId, String pictureUrl) {
        return new TeamMemberRepository.RosterAvatarRow() {
            public Long getMemberId() { return memberId; }
            public UUID getPlayerUuid() { return playerId; }
            public String getPictureUrl() { return pictureUrl; }
        };
    }
}

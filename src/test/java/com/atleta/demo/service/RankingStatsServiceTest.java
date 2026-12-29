package com.atleta.demo.service;

import com.atleta.demo.enums.RoleType;
import com.atleta.demo.repository.PlayerHistoryRepository;
import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class RankingStatsServiceTest {
    @Test
    void separatesCareerAndPositionAndDoesNotInventMissingHistory() {
        var history = mock(PlayerHistoryRepository.class);
        var id = UUID.randomUUID();
        var other = UUID.randomUUID();
        var forward = group(id, "Delantero", 3L);
        var defence = group(id, "Defensa", 2L);
        when(forward.getMvps()).thenReturn(1L);
        when(history.summarizeRankingGoals(List.of(id, other), -1L)).thenReturn(List.of(forward, defence));
        var result = new RankingStatsService(history).calculate(List.of(id, other), null, RoleType.ATAQUE);
        assertEquals(5, result.get(id).total());
        assertEquals(3L, result.get(id).role());
        assertEquals(1L, result.get(id).mvpTotal());
        assertEquals(1L, result.get(id).mvpRole());
        assertFalse(result.containsKey(other));
    }

    @Test
    void unknownPositionLeavesRoleUnknownAndPreservesCareer() {
        var history = mock(PlayerHistoryRepository.class);
        var id = UUID.randomUUID();
        var unknown = group(id, "Sin clasificar", 2L);
        when(history.summarizeRankingGoals(List.of(id), 77L)).thenReturn(List.of(unknown));
        var goals = new RankingStatsService(history).calculate(List.of(id), 77L, RoleType.ATAQUE).get(id);
        assertEquals(2, goals.total());
        assertNull(goals.role());
    }

    @Test
    void separatesZeroGoalsFromNoMatchesInTheSelectedPosition() {
        var history = mock(PlayerHistoryRepository.class);
        var id = UUID.randomUUID();
        var zero = group(id, "Delantero", 0L);
        var other = group(id, "Defensa", 2L);
        when(history.summarizeRankingGoals(List.of(id), -1L)).thenReturn(List.of(zero, other)).thenReturn(List.of(other));
        var service = new RankingStatsService(history);
        assertEquals(0L, service.calculate(List.of(id), null, RoleType.ATAQUE).get(id).role());
        assertNull(service.calculate(List.of(id), null, RoleType.ATAQUE).get(id).role());
    }

    @Test
    void returnsLastFiveChronologicallyForCareerAndPosition() {
        var history = mock(PlayerHistoryRepository.class);
        var id = UUID.randomUUID();
        var forward = group(id, "Delantero", 1L);
        var defence = group(id, "Defensa", 0L);
        when(history.summarizeRankingGoals(List.of(id), -1L)).thenReturn(List.of(forward, defence));
        var matches = new java.util.ArrayList<PlayerHistoryRepository.RankingResult>();
        for (int i = 1; i <= 6; i++) {
            var item = mock(PlayerHistoryRepository.RankingResult.class);
            when(item.getPlayerUuid()).thenReturn(id.toString());
            when(item.getPositionName()).thenReturn(i == 6 ? "Defensa" : "Delantero");
            when(item.getMatchDate()).thenReturn(java.time.LocalDateTime.of(2026, 1, i, 12, 0));
            when(item.getMatchId()).thenReturn((long) i);
            when(item.getResult()).thenReturn(i == 6 ? "DERROTA" : "VICTORIA");
            matches.add(item);
        }
        when(history.findRecentRankingResults(List.of(id))).thenReturn(matches);
        var result = new RankingStatsService(history).calculate(List.of(id), null, RoleType.ATAQUE).get(id);
        assertEquals(List.of("VICTORIA", "VICTORIA", "VICTORIA", "VICTORIA", "DERROTA"), result.recentResults());
        assertEquals(List.of("VICTORIA", "VICTORIA", "VICTORIA", "VICTORIA", "VICTORIA"), result.roleResults());
    }

    @Test
    void ordersResultsWithEqualDatesByMatchId() {
        var history = mock(PlayerHistoryRepository.class);
        var id = UUID.randomUUID();
        var forward = group(id, "Delantero", 0L);
        when(history.summarizeRankingGoals(List.of(id), -1L)).thenReturn(List.of(forward));
        var first = mock(PlayerHistoryRepository.RankingResult.class);
        var second = mock(PlayerHistoryRepository.RankingResult.class);
        for (var item : List.of(first, second)) {
            when(item.getPlayerUuid()).thenReturn(id.toString());
            when(item.getPositionName()).thenReturn("Delantero");
            when(item.getMatchDate()).thenReturn(java.time.LocalDateTime.of(2026, 1, 1, 12, 0));
        }
        when(first.getMatchId()).thenReturn(1L);
        when(second.getMatchId()).thenReturn(2L);
        when(first.getResult()).thenReturn("VICTORIA");
        when(second.getResult()).thenReturn("DERROTA");
        when(history.findRecentRankingResults(List.of(id))).thenReturn(List.of(second, first));
        var result = new RankingStatsService(history).calculate(List.of(id), null, RoleType.ATAQUE).get(id);
        assertEquals(List.of("VICTORIA", "DERROTA"), result.recentResults());
    }

    @Test
    void countsOnlyRecordedPositionsWithoutCountingRotativeRatingUpdates() {
        var history = mock(PlayerHistoryRepository.class);
        var id = UUID.randomUUID();
        var forward = group(id, "Delantero", 2L);
        var defence = group(id, "Defensa", 0L);
        var unknown = group(id, "Sin clasificar", 0L);
        when(forward.getMatches()).thenReturn(3L);
        when(forward.getWins()).thenReturn(1L);
        when(forward.getDraws()).thenReturn(1L);
        when(forward.getLosses()).thenReturn(1L);
        when(defence.getMatches()).thenReturn(2L);
        when(defence.getWins()).thenReturn(2L);
        when(unknown.getMatches()).thenReturn(1L);
        when(unknown.getLosses()).thenReturn(1L);
        when(history.summarizeRankingGoals(List.of(id), -1L)).thenReturn(List.of(forward, defence, unknown));
        var service = new RankingStatsService(history);
        var attack = service.calculate(List.of(id), null, RoleType.ATAQUE).get(id);
        assertEquals(6L, attack.matches());
        assertEquals(3L, attack.roleMatches());
        assertEquals(1L, attack.roleWins());
        assertEquals(1L, attack.roleLosses());
        assertEquals(1L, attack.roleDraws());
        assertNull(attack.role()); // unknown historical position must not be assigned to a role
        var keeper = service.calculate(List.of(id), null, RoleType.ARQUERO).get(id);
        assertEquals(0L, keeper.roleMatches());
        assertEquals(6L, keeper.matches());
    }

    @Test
    void preservesAllAggregatesAndNullRoleVisibilityOnTeamQueries() {
        var history = mock(PlayerHistoryRepository.class);
        var mixed = UUID.randomUUID();
        var zero = UUID.randomUUID();
        var other = UUID.randomUUID();
        var missing = UUID.randomUUID();
        var ids = List.of(mixed, zero, other, missing);
        var groups = List.of(
                fullGroup(mixed, "Delantero", 2, 3, 1, 4, 2, 1, 1),
                fullGroup(mixed, "Ataque", 5, 4, 0, 3, 1, 2, 0),
                fullGroup(mixed, "Sin clasificar", 1, 2, 2, 3, 0, 1, 2),
                fullGroup(zero, "Delantero", 0, 0, 0, 1, 0, 0, 1),
                fullGroup(other, "Defensa", 7, 8, 1, 2, 1, 0, 1));
        when(history.summarizeRankingGoals(ids, 7L)).thenReturn(groups);
        var recent = List.of(
                recent(mixed, "Delantero", "VICTORIA"),
                recent(zero, "Delantero", "EMPATE"),
                recent(other, "Defensa", "DERROTA"),
                recent(missing, "Ataque", "VICTORIA"));
        when(history.findRecentRankingTeamResults(ids, 7L)).thenReturn(recent);
        var service = new RankingStatsService(history);
        var result = service.calculate(ids, 7L, RoleType.ATAQUE);
        assertEquals(new RankingStatsService.Goals(8, null, 3, null,
                List.of("VICTORIA"), null, 10, 3, 4, 3, 7, 3, 3, 1, 9, null), result.get(mixed));
        assertEquals(new RankingStatsService.Goals(0, 0L, 0, 0L,
                List.of("EMPATE"), List.of("EMPATE"), 1, 0, 0, 1, 1, 0, 0, 1, 0, 0L), result.get(zero));
        assertEquals(new RankingStatsService.Goals(7, null, 1, null,
                List.of("DERROTA"), null, 2, 1, 0, 1, 0, 0, 0, 0, 8, null), result.get(other));
        assertFalse(result.containsKey(missing));
        var career = service.calculate(ids, 7L, null).get(mixed);
        assertEquals(new RankingStatsService.Goals(8, null, 3, null,
                List.of("VICTORIA"), null, 10, 3, 4, 3, 0, 0, 0, 0, 9, null), career);
        verify(history, times(2)).summarizeRankingGoals(ids, 7L);
        verify(history, times(2)).findRecentRankingTeamResults(ids, 7L);
        verifyNoMoreInteractions(history);
    }

    @Test
    void emptyPlayerListDoesNotQueryHistory() {
        var history = mock(PlayerHistoryRepository.class);
        assertTrue(new RankingStatsService(history).calculate(List.of(), null, RoleType.ATAQUE).isEmpty());
        verifyNoInteractions(history);
    }

    private PlayerHistoryRepository.RankingGoals fullGroup(UUID id, String position, long goals,
            long assists, long mvps, long matches, long wins, long losses, long draws) {
        var result = group(id, position, goals);
        when(result.getAssists()).thenReturn(assists);
        when(result.getMvps()).thenReturn(mvps);
        when(result.getMatches()).thenReturn(matches);
        when(result.getWins()).thenReturn(wins);
        when(result.getLosses()).thenReturn(losses);
        when(result.getDraws()).thenReturn(draws);
        return result;
    }

    private PlayerHistoryRepository.RankingResult recent(UUID id, String position, String result) {
        var item = mock(PlayerHistoryRepository.RankingResult.class);
        when(item.getPlayerUuid()).thenReturn(id.toString());
        when(item.getPositionName()).thenReturn(position);
        when(item.getMatchDate()).thenReturn(java.time.LocalDateTime.of(2026, 1, 1, 12, 0));
        when(item.getMatchId()).thenReturn(1L);
        when(item.getResult()).thenReturn(result);
        return item;
    }

    private PlayerHistoryRepository.RankingGoals group(UUID id, String position, long goals) {
        var result = mock(PlayerHistoryRepository.RankingGoals.class);
        when(result.getPlayerUuid()).thenReturn(id);
        when(result.getPositionName()).thenReturn(position);
        when(result.getGoals()).thenReturn(goals);
        when(result.getMvps()).thenReturn(0L);
        return result;
    }
}

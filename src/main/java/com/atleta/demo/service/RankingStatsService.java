package com.atleta.demo.service;

import com.atleta.demo.enums.RoleType;
import com.atleta.demo.repository.PlayerHistoryRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.HashMap;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class RankingStatsService {
    private static final long ALL_TEAMS = -1L;
    public record Goals(long total, Long role, long mvpTotal, Long mvpRole,
                        List<String> recentResults, List<String> roleResults,
                        long matches, long wins, long losses, long draws,
                        long roleMatches, long roleWins, long roleLosses, long roleDraws,
                        long assists, Long roleAssists) {
        public Goals(long total, Long role, long mvpTotal, Long mvpRole,
                     List<String> recentResults, List<String> roleResults,
                     long matches, long wins, long losses, long draws,
                     long roleMatches, long roleWins, long roleLosses, long roleDraws) {
            this(total, role, mvpTotal, mvpRole, recentResults, roleResults, matches, wins, losses, draws,
                    roleMatches, roleWins, roleLosses, roleDraws, 0L, null);
        }
        public Goals(long total, Long role, long mvpTotal, Long mvpRole,
                     List<String> recentResults, List<String> roleResults,
                     long matches, long wins, long losses, long draws) {
            this(total, role, mvpTotal, mvpRole, recentResults, roleResults,
                    matches, wins, losses, draws, 0L, 0L, 0L, 0L);
        }
        public Goals(long total, Long role) { this(total, role, 0L, null, List.of(), null, 0L, 0L, 0L, 0L); }
        public Goals(long total, Long role, long mvpTotal, Long mvpRole,
                     List<String> recentResults, List<String> roleResults) {
            this(total, role, mvpTotal, mvpRole, recentResults, roleResults, 0L, 0L, 0L, 0L);
        }
    }
    private static class MatchTotals {
        long goals;
        long assists;
        long mvps;
        long matches;
        long wins;
        long losses;
        long draws;

        void add(PlayerHistoryRepository.RankingGoals group) {
            goals += group.getGoals();
            assists += group.getAssists();
            mvps += group.getMvps();
            matches += group.getMatches();
            wins += group.getWins();
            losses += group.getLosses();
            draws += group.getDraws();
        }
    }

    private static class Accumulator {
        final MatchTotals career = new MatchTotals();
        final MatchTotals selectedRole = new MatchTotals();
        boolean hasRole;
        boolean unknownPosition;
        final List<PlayerHistoryRepository.RankingResult> recent = new ArrayList<>();
        final List<PlayerHistoryRepository.RankingResult> recentRole = new ArrayList<>();
    }
    private final PlayerHistoryRepository history;

    public RankingStatsService(PlayerHistoryRepository history) { this.history = history; }

    @Transactional(readOnly = true)
    public long countFinalizedMatches(UUID playerId) {
        return history.countFinalizedMatches(playerId);
    }

    @Transactional(readOnly = true)
    public Map<UUID, Long> countFinalizedMatchesBatch(List<UUID> playerIds) {
        if (playerIds.isEmpty()) return Map.of();
        Map<UUID, Long> counts = new HashMap<>();
        for (var row : history.countFinalizedMatchesByPlayer(playerIds)) {
            counts.put(row.getPlayerUuid(), row.getMatchCount());
        }
        return counts;
    }


    @Transactional(readOnly = true)
    public Map<UUID, Goals> calculate(List<UUID> playerIds, Long teamId, RoleType role) {
        if (playerIds.isEmpty()) return Map.of();
        Map<UUID, Accumulator> totals = summarize(playerIds, teamId, role);
        var recent = teamId == null ? history.findRecentRankingResults(playerIds)
                : history.findRecentRankingTeamResults(playerIds, teamId);
        accumulateRecent(totals, recent, role);
        Map<UUID, Goals> result = new HashMap<>();
        totals.forEach((id, entry) -> result.put(id, toGoals(entry, role)));
        return result;
    }

    private Map<UUID, Accumulator> summarize(List<UUID> playerIds, Long teamId, RoleType role) {
        Map<UUID, Accumulator> totals = new HashMap<>();
        for (var group : history.summarizeRankingGoals(playerIds, teamId == null ? ALL_TEAMS : teamId)) {
            RoleType positionRole = RatingService.mapPositionToRole(group.getPositionName());
            Accumulator entry = totals.computeIfAbsent(group.getPlayerUuid(), ignored -> new Accumulator());
            entry.career.add(group);
            if (positionRole == null) entry.unknownPosition = true;
            if (role != null && positionRole == role) {
                entry.hasRole = true;
                entry.selectedRole.add(group);
            }
        }
        return totals;
    }

    private void accumulateRecent(Map<UUID, Accumulator> totals,
                                  List<PlayerHistoryRepository.RankingResult> recent, RoleType role) {
        for (var item : recent) {
            var entry = totals.get(UUID.fromString(item.getPlayerUuid()));
            if (entry == null) continue;
            entry.recent.add(item);
            if (role != null && RatingService.mapPositionToRole(item.getPositionName()) == role) entry.recentRole.add(item);
        }
    }

    private Goals toGoals(Accumulator entry, RoleType role) {
        var career = entry.career;
        var selected = entry.selectedRole;
        boolean roleKnown = role != null && entry.hasRole && !entry.unknownPosition;
        return new Goals(career.goals, roleKnown ? selected.goals : null,
                career.mvps, roleKnown ? selected.mvps : null,
                topFive(entry.recent), roleKnown ? topFive(entry.recentRole) : null,
                career.matches, career.wins, career.losses, career.draws,
                selected.matches, selected.wins, selected.losses, selected.draws,
                career.assists, roleKnown ? selected.assists : null);
    }

    private List<String> topFive(List<PlayerHistoryRepository.RankingResult> items) {
        Comparator<PlayerHistoryRepository.RankingResult> chronological = Comparator
                .comparing(PlayerHistoryRepository.RankingResult::getMatchDate)
                .thenComparing(PlayerHistoryRepository.RankingResult::getMatchId);
        return items.stream().sorted(chronological.reversed()).limit(5).sorted(chronological)
                .map(item -> com.atleta.demo.enums.MatchResult.valueOf(item.getResult()).name()).toList();
    }
}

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
    private static class Accumulator {
        long total;
        long roleGoals;
        long assists;
        long roleAssists;
        long mvpTotal;
        long mvpRole;
        long matches;
        long wins;
        long losses;
        long draws;
        long roleMatches;
        long roleWins;
        long roleLosses;
        long roleDraws;
        boolean hasRole;
        boolean unknownPosition;
        List<PlayerHistoryRepository.RankingResult> recent = new ArrayList<>();
        List<PlayerHistoryRepository.RankingResult> recentRole = new ArrayList<>();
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
        Map<UUID, Accumulator> totals = new HashMap<>();
        for (var group : history.summarizeRankingGoals(playerIds, teamId == null ? ALL_TEAMS : teamId)) {
            RoleType positionRole = RatingService.mapPositionToRole(group.getPositionName());
            Accumulator entry = totals.computeIfAbsent(group.getPlayerUuid(), ignored -> new Accumulator());
            entry.total += group.getGoals();
            entry.assists += group.getAssists();
            entry.mvpTotal += group.getMvps();
            entry.matches += group.getMatches();
            entry.wins += group.getWins();
            entry.losses += group.getLosses();
            entry.draws += group.getDraws();
            if (positionRole == null) entry.unknownPosition = true;
            if (role != null && positionRole == role) {
                entry.hasRole = true;
                entry.roleGoals += group.getGoals();
                entry.roleAssists += group.getAssists();
                entry.mvpRole += group.getMvps();
                entry.roleMatches += group.getMatches();
                entry.roleWins += group.getWins();
                entry.roleLosses += group.getLosses();
                entry.roleDraws += group.getDraws();
            }
        }
        var recent = teamId == null ? history.findRecentRankingResults(playerIds)
                : history.findRecentRankingTeamResults(playerIds, teamId);
        for (var item : recent) {
            var entry = totals.get(UUID.fromString(item.getPlayerUuid()));
            if (entry == null) continue;
            entry.recent.add(item);
            if (role != null && RatingService.mapPositionToRole(item.getPositionName()) == role) entry.recentRole.add(item);
        }
        Map<UUID, Goals> result = new HashMap<>();
        totals.forEach((id, entry) -> result.put(id, new Goals(entry.total,
                role != null && entry.hasRole && !entry.unknownPosition ? entry.roleGoals : null,
                entry.mvpTotal, role != null && entry.hasRole && !entry.unknownPosition ? entry.mvpRole : null,
                topFive(entry.recent), role != null && entry.hasRole && !entry.unknownPosition ? topFive(entry.recentRole) : null,
                entry.matches, entry.wins, entry.losses, entry.draws,
                entry.roleMatches, entry.roleWins, entry.roleLosses, entry.roleDraws,
                entry.assists, role != null && entry.hasRole && !entry.unknownPosition ? entry.roleAssists : null)));
        return result;
    }

    private List<String> topFive(List<PlayerHistoryRepository.RankingResult> items) {
        Comparator<PlayerHistoryRepository.RankingResult> chronological = Comparator
                .comparing(PlayerHistoryRepository.RankingResult::getMatchDate)
                .thenComparing(PlayerHistoryRepository.RankingResult::getMatchId);
        return items.stream().sorted(chronological.reversed()).limit(5).sorted(chronological)
                .map(item -> com.atleta.demo.enums.MatchResult.valueOf(item.getResult()).name()).toList();
    }
}

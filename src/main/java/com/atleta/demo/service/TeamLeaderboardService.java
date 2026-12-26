package com.atleta.demo.service;

import com.atleta.demo.dto.response.TeamLeaderboardEntryResponse;
import com.atleta.demo.dto.response.TeamExternalRecordResponse;
import com.atleta.demo.entity.MatchTeam;
import com.atleta.demo.entity.Team;
import com.atleta.demo.entity.TeamMember;
import com.atleta.demo.repository.MatchTeamRepository;
import com.atleta.demo.repository.TeamMemberRepository;
import com.atleta.demo.repository.TeamRepository;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class TeamLeaderboardService {
    private final TeamRepository teamRepository;
    private final TeamMemberRepository teamMemberRepository;
    private final RatingService ratingService;
    private final MatchTeamRepository matchTeamRepository;
    private final RankingStatsService rankingGoalsService;

    public TeamLeaderboardService(
            TeamRepository teamRepository,
            TeamMemberRepository teamMemberRepository,
            RatingService ratingService,
            MatchTeamRepository matchTeamRepository,
            RankingStatsService rankingGoalsService
    ) {
        this.teamRepository = teamRepository;
        this.teamMemberRepository = teamMemberRepository;
        this.ratingService = ratingService;
        this.matchTeamRepository = matchTeamRepository;
        this.rankingGoalsService = rankingGoalsService;
    }

    @Transactional(readOnly = true)
    public List<TeamLeaderboardEntryResponse> getLeaderboard(Long teamId, UUID viewerUuid) {
        Team team = requireAuthorizedTeam(teamId, viewerUuid);
        List<TeamMember> members = teamMemberRepository.findActiveByTeam(team);

        if (members.isEmpty()) {
            return List.of();
        }

        List<UUID> playerIds = members.stream()
                .map(member -> member.getPlayer().getAtletaUuid())
                .distinct()
                .toList();
        Map<UUID, BigDecimal> scores = ratingService.calculateHybridOVRBatch(playerIds);
        List<UnrankedEntry> entries = members.stream()
                .map(member -> {
                    UUID playerId = member.getPlayer().getAtletaUuid();
                    BigDecimal score = scores.get(playerId);
                    return new UnrankedEntry(playerId, member.getPlayer().getAlias(), score, score != null);
                })
                .sorted(Comparator
                        .comparing(UnrankedEntry::rated).reversed()
                        .thenComparing(UnrankedEntry::score, Comparator.nullsLast(Comparator.reverseOrder()))
                        .thenComparing(UnrankedEntry::alias, String.CASE_INSENSITIVE_ORDER)
                        .thenComparing(entry -> entry.playerProfileId().toString()))
                .toList();

        List<TeamLeaderboardEntryResponse> result = new ArrayList<>();
        var goals = rankingGoalsService.calculate(playerIds, teamId, null);
        BigDecimal previousScore = null;
        int currentRank = 0;
        for (int index = 0; index < entries.size(); index++) {
            UnrankedEntry entry = entries.get(index);
            if (entry.score() == null || previousScore == null || entry.score().compareTo(previousScore) != 0) {
                currentRank = index + 1;
            }
            result.add(new TeamLeaderboardEntryResponse(
                    currentRank,
                    entry.playerProfileId(),
                    entry.alias(),
                    entry.score(),
                    goals.containsKey(entry.playerProfileId()) ? Math.toIntExact(goals.get(entry.playerProfileId()).matches()) : 0,
                    entry.rated(),
                    goals.containsKey(entry.playerProfileId()) ? goals.get(entry.playerProfileId()).total() : null,
                    goals.containsKey(entry.playerProfileId()) ? goals.get(entry.playerProfileId()).assists() : null,
                    goals.containsKey(entry.playerProfileId()) ? goals.get(entry.playerProfileId()).mvpTotal() : null,
                    goals.containsKey(entry.playerProfileId()) ? goals.get(entry.playerProfileId()).recentResults() : null
            ));
            previousScore = entry.score();
        }
        return result;
    }

    @Transactional(readOnly = true)
    public TeamExternalRecordResponse getExternalRecord(Long teamId, UUID viewerUuid) {
        Team team = requireAuthorizedTeam(teamId, viewerUuid);
        int wins = 0;
        int draws = 0;
        int losses = 0;

        for (MatchTeam participation : matchTeamRepository.findByTeam(team)) {
            if (participation.getMatch().getEstado() != com.atleta.demo.enums.MatchStatus.FINALIZADO
                    || participation.getMatch().getMatchType() == com.atleta.demo.enums.MatchType.INTERNAL) {
                continue;
            }
            List<MatchTeam> sides = matchTeamRepository.findByMatch(participation.getMatch());
            if (sides.size() != 2 || sides.stream().map(side -> side.getTeam().getId()).distinct().count() != 2) {
                continue;
            }
            MatchTeam rival = sides.stream()
                    .filter(side -> !side.getTeam().getId().equals(team.getId()))
                    .findFirst()
                    .orElse(null);
            if (rival == null) {
                continue;
            }
            int goalsFor = participation.getGoles() == null ? 0 : participation.getGoles();
            int goalsAgainst = rival.getGoles() == null ? 0 : rival.getGoles();
            if (goalsFor > goalsAgainst) {
                wins++;
            } else if (goalsFor < goalsAgainst) {
                losses++;
            } else {
                draws++;
            }
        }
        int matchesPlayed = wins + draws + losses;
        return new TeamExternalRecordResponse(
                team.getId(), team.getNombre(), matchesPlayed, wins, draws, losses, wins * 3 + draws);
    }

    private Team requireAuthorizedTeam(Long teamId, UUID viewerUuid) {
        Team team = teamRepository.findById(teamId)
                .filter(candidate -> !Boolean.TRUE.equals(candidate.getArchived()))
                .orElseThrow(() -> new IllegalArgumentException("Equipo no encontrado: " + teamId));
        List<TeamMember> members = teamMemberRepository.findActiveByTeam(team);
        boolean isCreator = team.getCreador() != null
                && team.getCreador().getAtletaUuid().equals(viewerUuid);
        boolean isMember = members.stream()
                .anyMatch(member -> member.getPlayer().getAtletaUuid().equals(viewerUuid));
        if (!isCreator && !isMember) {
            throw new AccessDeniedException("El ranking del equipo es visible solo para sus miembros");
        }
        return team;
    }

    private record UnrankedEntry(
            UUID playerProfileId,
            String alias,
            BigDecimal score,
            boolean rated
    ) {
    }
}

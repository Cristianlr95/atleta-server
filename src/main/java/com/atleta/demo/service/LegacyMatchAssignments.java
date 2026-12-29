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

import java.util.List;

/**
 * Shared lookup rules for legacy assignment. These methods do not select invitation
 * sides, infer internal-match sides or create player participation.
 */
final class LegacyMatchAssignments {
    private LegacyMatchAssignments() {}

    static Team defaultTeam(Match match, MatchTeamRepository teamsRepository) {
        MatchTeam localTeam = teamsRepository.findLocalTeamByMatch(match).orElse(null);
        if (localTeam != null && localTeam.getTeam() != null) {
            return localTeam.getTeam();
        }
        MatchTeam awayTeam = teamsRepository.findVisitingTeamByMatch(match).orElse(null);
        if (awayTeam != null && awayTeam.getTeam() != null) {
            return awayTeam.getTeam();
        }
        // Legacy matches may lack side labels. Preserve the first row, even if incomplete.
        List<MatchTeam> teams = teamsRepository.findByMatch(match);
        return !teams.isEmpty() ? teams.getFirst().getTeam() : null;
    }

    static Position defaultPosition(PlayerProfile player, PlayerPositionRepository playerPositions,
                                    PositionRepository positions) {
        if (player == null) {
            return null;
        }
        return primaryOrFirstPosition(player, playerPositions, positions);
    }

    /** No null-player policy here; callers retain their existing guard (or lack thereof). */
    static Position primaryOrFirstPosition(PlayerProfile player, PlayerPositionRepository playerPositions,
                                           PositionRepository positions) {
        PlayerPosition primary = playerPositions.findPrimaryPositionByPlayer(player).orElse(null);
        if (primary != null && primary.getPosition() != null) {
            return primary.getPosition();
        }
        return positions.findAllOrderByNombre().stream().findFirst().orElse(null);
    }

    /** Both reads always execute; when both sides have the same club, local wins the legacy lookup. */
    static MatchTeamSide teamSide(Match match, Team team, MatchTeamRepository teamsRepository) {
        MatchTeam localTeam = teamsRepository.findLocalTeamByMatch(match).orElse(null);
        MatchTeam awayTeam = teamsRepository.findVisitingTeamByMatch(match).orElse(null);
        if (sameAssignedTeam(localTeam, team)) {
            return MatchTeamSide.LOCAL;
        }
        if (sameAssignedTeam(awayTeam, team)) {
            return MatchTeamSide.VISITA;
        }
        return null;
    }

    private static boolean sameAssignedTeam(MatchTeam assignedTeam, Team requested) {
        return assignedTeam != null && assignedTeam.getTeam() != null
                && assignedTeam.getTeam().getId().equals(requested.getId());
    }
}

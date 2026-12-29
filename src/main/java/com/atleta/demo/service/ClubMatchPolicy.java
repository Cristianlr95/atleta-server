package com.atleta.demo.service;

import com.atleta.demo.entity.*;
import com.atleta.demo.enums.ClubChallengeStatus;
import com.atleta.demo.enums.MatchStatus;
import com.atleta.demo.enums.MatchTeamSide;
import com.atleta.demo.repository.TeamMemberRepository;
import com.atleta.demo.repository.TeamRepository;
import org.springframework.security.access.AccessDeniedException;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** Rules for new club challenges only; legacy matches keep their original contract. */
final class ClubMatchPolicy {
    private ClubMatchPolicy() {}

    static boolean applies(Match match) { return match.getClubChallengeStatus() != null; }

    static Team team(Match match, MatchTeamSide side) {
        return match.getMatchTeams().stream()
                .filter(mt -> Objects.equals(mt.getEsLocal(), side == MatchTeamSide.LOCAL))
                .map(MatchTeam::getTeam).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("El club no pertenece al partido"));
    }

    /** Club mutations lock the match first, then club rows by ascending ID, serializing captain transfer. */
    static void lockClubs(Match match, TeamRepository teams) {
        if (!applies(match)) return;
        List.of(team(match, MatchTeamSide.LOCAL).getId(), team(match, MatchTeamSide.VISITA).getId()).stream()
                .sorted().forEach(id -> teams.findByIdForUpdate(id)
                        .filter(t -> !Boolean.TRUE.equals(t.getArchived()))
                        .orElseThrow(() -> new IllegalArgumentException("Un club ya no esta activo")));
    }

    static MatchTeamSide captainSide(Match match, UUID actorUuid, TeamMemberRepository members) {
        if (actorUuid == null || !applies(match)) return null;
        List<Long> captainTeams = members.findActiveCaptainTeamIds(actorUuid);
        boolean home = captainTeams.contains(team(match, MatchTeamSide.LOCAL).getId());
        boolean away = captainTeams.contains(team(match, MatchTeamSide.VISITA).getId());
        return home == away ? null : home ? MatchTeamSide.LOCAL : MatchTeamSide.VISITA;
    }

    static MatchTeamSide requireCaptain(Match match, UUID actorUuid, TeamMemberRepository members) {
        MatchTeamSide side = captainSide(match, actorUuid, members);
        if (side == null) throw new AccessDeniedException("Solo el capitan activo de uno de estos clubes puede gestionar su plantel");
        return side;
    }

    static void validateInviteWindow(Match match, MatchTeamSide side) {
        if (match.getEstado() != MatchStatus.CREADO || match.getClubChallengeStatus() == ClubChallengeStatus.DECLINED
                || (side == MatchTeamSide.VISITA && match.getClubChallengeStatus() != ClubChallengeStatus.ACCEPTED)) {
            throw new IllegalArgumentException("La convocatoria del club no esta disponible");
        }
    }

    static void requireOwnTarget(Match match, Team requestedTeam, PlayerProfile requester,
                                 PlayerProfile target, TeamMemberRepository members) {
        MatchTeamSide side = requireCaptain(match, requester.getAtletaUuid(), members);
        Team own = team(match, side);
        validateInviteWindow(match, side);
        if (requestedTeam == null || !own.getId().equals(requestedTeam.getId()) ||
                !members.isActiveMember(own, target)) {
            throw new AccessDeniedException("Cada capitan solo puede convocar integrantes activos de su propio club");
        }
    }

    static void invalidateLineup(Match match, Team team) {
        if (!applies(match) || team == null) return;
        if (team(match, MatchTeamSide.LOCAL).getId().equals(team.getId())) {
            match.setHomeLineupReady(false);
        } else if (team(match, MatchTeamSide.VISITA).getId().equals(team.getId())) {
            match.setAwayLineupReady(false);
        }
    }

    static boolean canStart(Match match, List<MatchPlayer> players, int perSide) {
        return match.getClubChallengeStatus() == ClubChallengeStatus.ACCEPTED
                && match.isHomeLineupReady() && match.isAwayLineupReady()
                && starterCount(players, MatchTeamSide.LOCAL) == perSide
                && starterCount(players, MatchTeamSide.VISITA) == perSide;
    }

    static boolean startersStillActive(List<MatchPlayer> players, TeamMemberRepository members) {
        return players.stream().filter(p -> p.isConfirmado() && Boolean.TRUE.equals(p.getStarter()))
                .allMatch(p -> members.isActiveMember(p.getTeam(), p.getPlayer()));
    }

    private static long starterCount(List<MatchPlayer> players, MatchTeamSide side) {
        return players.stream().filter(p -> p.getTeamSide() == side
                && p.isConfirmado() && Boolean.TRUE.equals(p.getStarter())).count();
    }

    static boolean canClose(Match match, List<MatchPlayer> players, int perSide) {
        return match.isHomeParticipationConfirmed() && match.isAwayParticipationConfirmed()
                && playedCount(players, MatchTeamSide.LOCAL) >= perSide
                && playedCount(players, MatchTeamSide.VISITA) >= perSide;
    }

    private static long playedCount(List<MatchPlayer> players, MatchTeamSide side) {
        return players.stream().filter(p -> p.getTeamSide() == side && p.isEligibleForResult()).count();
    }

    static void invalidateResultConfirmation(Match match) {
        if (applies(match)) {
            match.setHomeResultConfirmed(false);
            match.setAwayResultConfirmed(false);
        }
    }

    static void validateEventPlayer(Match match, MatchPlayer player) {
        if (!applies(match)) return;
        boolean sideConfirmed = player.getTeamSide() == MatchTeamSide.LOCAL
                ? match.isHomeParticipationConfirmed() : match.isAwayParticipationConfirmed();
        if (sideConfirmed && !Boolean.TRUE.equals(player.getPlayed())) {
            throw new IllegalArgumentException("Este jugador no fue marcado como participante efectivo");
        }
    }
}

package com.atleta.demo.service;

import com.atleta.demo.dto.request.CreateMatchInviteRequest;
import com.atleta.demo.dto.response.MatchResponse;
import com.atleta.demo.entity.*;
import com.atleta.demo.enums.ClubChallengeStatus;
import com.atleta.demo.enums.EventType;
import com.atleta.demo.enums.MatchStatus;
import com.atleta.demo.enums.MatchTeamSide;
import com.atleta.demo.enums.MatchValidationStatus;
import com.atleta.demo.repository.*;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

/** Club captains independently prepare and attest their own squad, without a minute/swap log. */
@Service
@Transactional
public class ClubMatchWorkflowService {
    private final MatchRepository matches;
    private final MatchPlayerRepository players;
    private final PlayerProfileRepository profiles;
    private final TeamMemberRepository members;
    private final TeamRepository teams;
    private final MatchEventRepository events;
    private final SocialService social;
    private final MatchResponseMapper mapper;
    private final MatchRosterPolicy rosterPolicy;
    private final MatchStatusPolicy statusPolicy;

    public ClubMatchWorkflowService(MatchRepository matches, MatchPlayerRepository players,
                                    PlayerProfileRepository profiles, TeamMemberRepository members,
                                    TeamRepository teams, MatchEventRepository events, SocialService social, MatchResponseMapper mapper,
                                    MatchRosterPolicy rosterPolicy, MatchStatusPolicy statusPolicy) {
        this.matches = matches;
        this.players = players;
        this.profiles = profiles;
        this.members = members;
        this.teams = teams;
        this.events = events;
        this.social = social;
        this.mapper = mapper;
        this.rosterPolicy = rosterPolicy;
        this.statusPolicy = statusPolicy;
    }

    @Transactional(readOnly = true)
    public List<MatchResponse> list(UUID actor) {
        List<Long> teamIds = members.findActiveCaptainTeamIds(actor);
        if (teamIds.isEmpty()) return List.of();
        return matches.findOpenClubChallenges(teamIds).stream()
                .filter(match -> ClubMatchPolicy.captainSide(match, actor, members) != null)
                .map(match -> response(match, actor)).toList();
    }

    @Transactional(readOnly = true)
    public MatchResponse management(Long id, UUID actor) {
        Match match = matches.findById(id).orElseThrow(() -> new IllegalArgumentException("Partido no encontrado"));
        requireClub(match);
        MatchResponse response = response(match, actor);
        if (response.getMyClubSide() == null) {
            throw new AccessDeniedException("El desafio solo es gestionable por sus capitanes e integrantes convocados");
        }
        return response;
    }

    public MatchResponse decide(Long id, UUID actor, boolean accept) {
        Match match = locked(id);
        if (ClubMatchPolicy.requireCaptain(match, actor, members) != MatchTeamSide.VISITA) {
            throw new AccessDeniedException("Solo el capitan visitante puede responder el desafio");
        }
        ClubChallengeStatus desired = accept ? ClubChallengeStatus.ACCEPTED : ClubChallengeStatus.DECLINED;
        if (match.getClubChallengeStatus() == desired) return response(match, actor);
        if (match.getEstado() != MatchStatus.CREADO || match.getClubChallengeStatus() != ClubChallengeStatus.PENDING) {
            throw new IllegalStateException("El desafio ya fue respondido o el partido no esta disponible");
        }
        match.setClubChallengeStatus(desired);
        if (!accept) {
            match.setEstado(MatchStatus.INVALIDO);
            match.setValidationStatus(MatchValidationStatus.INVALID_STATE);
            match.setValidationReason("Desafio rechazado por el capitan visitante");
        }
        matches.saveAndFlush(match);
        // Notify the captain at the time of decision, not an old captain account after transfer.
        var currentHomeCaptains = members.findCaptainsByTeam(ClubMatchPolicy.team(match, MatchTeamSide.LOCAL));
        if (currentHomeCaptains.size() == 1) {
            social.notifyClubChallengeDecision(currentHomeCaptains.get(0).getPlayer(), id, accept);
        }
        return response(match, actor);
    }

    public MatchResponse invite(Long id, UUID actor, List<UUID> targets) {
        Match match = locked(id);
        MatchTeamSide side = ClubMatchPolicy.requireCaptain(match, actor, members);
        ClubMatchPolicy.validateInviteWindow(match, side);
        Team own = ClubMatchPolicy.team(match, side);
        Set<UUID> requested = ids(targets);
        List<PlayerProfile> selected = profiles.findAllById(requested);
        if (selected.size() != requested.size()) throw new IllegalArgumentException("Jugador no encontrado");
        for (PlayerProfile target : selected) {
            if (!members.isActiveMember(own, target) || target.getAthlete() == null
                    || target.getAthlete().getDeletedAt() != null) {
                throw new AccessDeniedException("Solo puedes convocar integrantes activos de tu club");
            }
            var previous = players.findByMatchAndPlayer(match, target);
            if (previous.isPresent() && !own.getId().equals(previous.get().getTeam().getId())) {
                throw new IllegalArgumentException("El jugador ya pertenece al plantel contrario");
            }
        }
        for (PlayerProfile target : selected) {
            var previous = players.findByMatchAndPlayer(match, target);
            if (previous.isPresent() && previous.get().isConfirmado()) continue;
            CreateMatchInviteRequest request = new CreateMatchInviteRequest();
            request.setMatchId(id);
            request.setTeamId(own.getId());
            request.setRequesterUuid(actor);
            request.setTargetUuid(target.getAtletaUuid());
            social.createMatchInvite(request);
        }
        return response(match, actor);
    }

    public MatchResponse lineup(Long id, UUID actor, List<UUID> starters) {
        Match match = locked(id);
        MatchTeamSide side = ClubMatchPolicy.requireCaptain(match, actor, members);
        ClubMatchPolicy.validateInviteWindow(match, side);
        Set<UUID> requested = ids(starters);
        int count = rosterPolicy.playersPerTeamByModality(match.getModalidad());
        if (requested.size() != count) throw new IllegalArgumentException("Selecciona exactamente " + count + " titulares");
        List<MatchPlayer> own = confirmedOwn(match, side);
        requireOwnSelection(own, requested);
        Team team = ClubMatchPolicy.team(match, side);
        if (own.stream().filter(p -> requested.contains(p.getPlayer().getAtletaUuid()))
                .anyMatch(p -> !members.isActiveMember(team, p.getPlayer()))) {
            throw new IllegalArgumentException("Los titulares deben seguir siendo integrantes activos del club");
        }
        rosterPolicy.validateGenderAssignmentRules(match, own,
                side == MatchTeamSide.LOCAL ? requested : Set.of(), side == MatchTeamSide.VISITA ? requested : Set.of());

        for (MatchPlayer player : own) {
            player.setStarter(requested.contains(player.getPlayer().getAtletaUuid()));
        }
        players.saveAllAndFlush(own);
        if (side == MatchTeamSide.LOCAL) match.setHomeLineupReady(true);
        else match.setAwayLineupReady(true);
        matches.saveAndFlush(match);
        return response(match, actor);
    }

    public MatchResponse participation(Long id, UUID actor, List<UUID> playedUuids) {
        Match match = locked(id);
        MatchTeamSide side = ClubMatchPolicy.requireCaptain(match, actor, members);
        if (match.getEstado() != MatchStatus.INICIADO) {
            throw new IllegalStateException("La participacion efectiva solo se confirma antes del cierre de un partido iniciado");
        }
        statusPolicy.validateCloseWindow(match, LocalDateTime.now());
        List<MatchPlayer> own = confirmedOwn(match, side);
        Set<UUID> selected = ids(playedUuids);
        int count = rosterPolicy.playersPerTeamByModality(match.getModalidad());
        if (selected.size() < count) throw new IllegalArgumentException("Confirma al menos " + count + " jugadores que jugaron");
        requireOwnSelection(own, selected);
        Set<UUID> ownIds = own.stream().map(p -> p.getPlayer().getAtletaUuid()).collect(Collectors.toSet());
        // A scorer/assister already recorded cannot later be declared absent.
        for (MatchEvent event : events.findByMatchOrderByCreatedAt(match)) {
            requirePlayedIfOwn(event.getPlayer(), ownIds, selected);
            requirePlayedIfOwn(event.getAssistPlayer(), ownIds, selected);
        }
        boolean changed = own.stream().anyMatch(player -> !Objects.equals(player.getPlayed(),
                selected.contains(player.getPlayer().getAtletaUuid())));
        for (MatchPlayer player : own) {
            player.setPlayed(selected.contains(player.getPlayer().getAtletaUuid()));
        }
        if (changed) ClubMatchPolicy.invalidateResultConfirmation(match);
        players.saveAllAndFlush(own);
        if (side == MatchTeamSide.LOCAL) match.setHomeParticipationConfirmed(true);
        else match.setAwayParticipationConfirmed(true);
        matches.saveAndFlush(match);
        return response(match, actor);
    }

    /** Explicitly attest the exact score, including a genuine goalless match. */
    public MatchResponse confirmResult(Long id, UUID actor, int homeScore, int awayScore) {
        Match match = locked(id);
        MatchTeamSide side = ClubMatchPolicy.requireCaptain(match, actor, members);
        if (match.getEstado() != MatchStatus.INICIADO) throw new IllegalStateException("El partido no esta en cierre");
        statusPolicy.validateCloseWindow(match, LocalDateTime.now());
        if (!ClubMatchPolicy.canClose(match, players.findByMatch(match),
                rosterPolicy.playersPerTeamByModality(match.getModalidad()))) {
            throw new IllegalStateException("Ambos capitanes deben confirmar los participantes efectivos");
        }
        Long homeId = ClubMatchPolicy.team(match, MatchTeamSide.LOCAL).getId();
        Long awayId = ClubMatchPolicy.team(match, MatchTeamSide.VISITA).getId();
        int home = 0;
        int away = 0;
        for (MatchEvent event : events.findByMatchOrderByCreatedAt(match)) {
            if (!event.isFullyConfirmed()) throw new IllegalStateException("Confirma o retira todos los eventos pendientes");
            if (event.getTipoEvento() != EventType.GOL) continue;
            if (event.getTeam() != null && homeId.equals(event.getTeam().getId())) home++;
            else if (event.getTeam() != null && awayId.equals(event.getTeam().getId())) away++;
            else throw new IllegalStateException("Gol sin club identificable");
        }
        if (home != homeScore || away != awayScore) {
            throw new IllegalArgumentException("El marcador ya cambio o no coincide con los goles confirmados");
        }
        if (side == MatchTeamSide.LOCAL) match.setHomeResultConfirmed(true);
        else match.setAwayResultConfirmed(true);
        matches.saveAndFlush(match);
        return response(match, actor);
    }

    private static void requirePlayedIfOwn(PlayerProfile player, Set<UUID> own, Set<UUID> selected) {
        if (player != null && own.contains(player.getAtletaUuid()) && !selected.contains(player.getAtletaUuid())) {
            throw new IllegalArgumentException("Un jugador con eventos registrados debe figurar como participante efectivo");
        }
    }

    private static Set<UUID> ids(List<UUID> values) {
        if (values == null || values.size() > 100 || values.stream().anyMatch(Objects::isNull)) {
            throw new IllegalArgumentException("Lista de integrantes invalida");
        }
        Set<UUID> distinct = new LinkedHashSet<>(values);
        if (distinct.size() != values.size()) throw new IllegalArgumentException("No repitas jugadores");
        return distinct;
    }

    private List<MatchPlayer> confirmedOwn(Match match, MatchTeamSide side) {
        Team team = ClubMatchPolicy.team(match, side);
        return players.findByMatchAndTeam(match, team).stream()
                .filter(MatchPlayer::isConfirmado).filter(player -> player.getTeamSide() == side).toList();
    }

    private static void requireOwnSelection(List<MatchPlayer> own, Set<UUID> selected) {
        Set<UUID> ownIds = own.stream().map(p -> p.getPlayer().getAtletaUuid()).collect(Collectors.toSet());
        if (!ownIds.containsAll(selected)) {
            throw new AccessDeniedException("Selecciona solo jugadores confirmados de tu club");
        }
    }

    private Match locked(Long id) {
        Match match = matches.findByIdForUpdate(id).orElseThrow(() -> new IllegalArgumentException("Partido no encontrado"));
        requireClub(match);
        ClubMatchPolicy.lockClubs(match, teams);
        return match;
    }

    private static void requireClub(Match match) {
        if (!ClubMatchPolicy.applies(match)) throw new IllegalArgumentException("Este partido no es un desafio entre clubes");
    }

    private MatchResponse response(Match match, UUID actor) {
        MatchResponse result = mapper.toMatchResponse(match);
        MatchTeamSide captainSide = ClubMatchPolicy.captainSide(match, actor, members);
        result.setCanManageClub(captainSide != null);
        result.setMyClubSide(captainSide != null ? captainSide : players.findByMatchAndPlayerAtletaUuid(match, actor)
                .map(MatchPlayer::getTeamSide).orElse(null));
        return result;
    }
}

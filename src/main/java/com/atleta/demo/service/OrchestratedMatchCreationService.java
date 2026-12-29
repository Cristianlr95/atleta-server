package com.atleta.demo.service;

import com.atleta.demo.dto.request.CreateMatchInvitesBatchRequest;
import com.atleta.demo.dto.request.CreateMatchOrchestratedRequest;
import com.atleta.demo.dto.response.MatchResponse;
import com.atleta.demo.dto.response.OrchestratedMatchCreationResponse;
import com.atleta.demo.dto.response.SocialRequestResponse;
import com.atleta.demo.entity.Match;
import com.atleta.demo.entity.PlayerProfile;
import com.atleta.demo.entity.Team;
import com.atleta.demo.enums.MatchType;
import com.atleta.demo.enums.ClubChallengeStatus;
import com.atleta.demo.entity.TeamMember;
import com.atleta.demo.repository.MatchRepository;
import com.atleta.demo.repository.PlayerProfileRepository;
import com.atleta.demo.repository.TeamMemberRepository;
import com.atleta.demo.repository.TeamRepository;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.UUID;

@Service
public class OrchestratedMatchCreationService {

    private final MatchRepository matchRepository;
    private final PlayerProfileRepository playerProfileRepository;
    private final TeamRepository teamRepository;
    private final TeamMemberRepository teamMemberRepository;
    private final MatchService matchService;
    private final SocialService socialService;

    public OrchestratedMatchCreationService(
            MatchRepository matchRepository,
            PlayerProfileRepository playerProfileRepository,
            TeamRepository teamRepository,
            TeamMemberRepository teamMemberRepository,
            MatchService matchService,
            SocialService socialService
    ) {
        this.matchRepository = matchRepository;
        this.playerProfileRepository = playerProfileRepository;
        this.teamRepository = teamRepository;
        this.teamMemberRepository = teamMemberRepository;
        this.matchService = matchService;
        this.socialService = socialService;
    }

    /**
     * Serializes commands in this node while the database uniqueness constraint
     * protects the same creator/key pair across nodes.
     */
    @Transactional
    public synchronized OrchestratedMatchCreationResponse create(
            CreateMatchOrchestratedRequest request,
            UUID actorUuid,
            String rawIdempotencyKey
    ) {
        String idempotencyKey = normalizeIdempotencyKey(rawIdempotencyKey);
        var existing = matchRepository.findByCreadorAtletaUuidAndCreationIdempotencyKey(actorUuid, idempotencyKey);
        if (existing.isPresent()) {
            return replay(existing.get(), actorUuid);
        }

        PlayerProfile actor = playerProfileRepository.findById(actorUuid)
                .orElseThrow(() -> new IllegalArgumentException("Creador no encontrado"));
        Team team = teamRepository.findById(request.getTeamId())
                .orElseThrow(() -> new IllegalArgumentException("Equipo no encontrado"));
        boolean canUseTeam = actor.equals(team.getCreador()) || teamMemberRepository.isActiveMember(team, actor);
        if (!canUseTeam || Boolean.TRUE.equals(team.getArchived())) {
            throw new AccessDeniedException("No puedes crear un partido con este equipo");
        }

        LinkedHashSet<UUID> distinctTargets = new LinkedHashSet<>(request.getTargetUuids());
        distinctTargets.remove(null);
        distinctTargets.remove(actorUuid);
        LinkedHashSet<UUID> awayTargets = new LinkedHashSet<>(
                request.getAwayTargetUuids() == null ? List.of() : request.getAwayTargetUuids());
        if (awayTargets.contains(actorUuid) || awayTargets.contains(null) ||
                awayTargets.stream().anyMatch(distinctTargets::contains)) {
            throw new IllegalArgumentException("Los convocados de local y visita deben ser distintos");
        }
        Team rival = null;
        if (request.getAwayTeamId() != null) {
            if (request.getMatch().getMatchType() == MatchType.INTERNAL ||
                    request.getAwayTeamId().equals(team.getId())) {
                throw new IllegalArgumentException("El equipo rival debe ser distinto y el partido externo");
            }
            rival = teamRepository.findById(request.getAwayTeamId())
                    .filter(candidate -> !Boolean.TRUE.equals(candidate.getArchived()))
                    .orElseThrow(() -> new IllegalArgumentException("Equipo rival no encontrado"));
        } else if (!awayTargets.isEmpty()) {
            throw new IllegalArgumentException("Selecciona un equipo rival para convocar visitantes");
        }

        LinkedHashSet<UUID> allTargets = new LinkedHashSet<>(distinctTargets);
        allTargets.addAll(awayTargets);
        List<PlayerProfile> targetProfiles = playerProfileRepository.findAllById(allTargets);
        if (targetProfiles.size() != allTargets.size()) {
            throw new IllegalArgumentException("Uno o mas jugadores invitados no existen");
        }
        TeamMember rivalCaptain = null;
        if (rival != null) {
            // New external matches are challenges, not unilateral selections of a rival roster.
            if (!awayTargets.isEmpty()) {
                throw new AccessDeniedException("El capitan visitante debe convocar su propio plantel");
            }
            List.of(team.getId(), rival.getId()).stream().sorted().forEach(id -> teamRepository.findByIdForUpdate(id)
                    .filter(candidate -> !Boolean.TRUE.equals(candidate.getArchived()))
                    .orElseThrow(() -> new IllegalArgumentException("El club ya no esta activo")));
            if (!teamMemberRepository.findActiveCaptainTeamIds(actorUuid).contains(team.getId())) {
                throw new AccessDeniedException("Solo el capitan activo del equipo local puede desafiar otro club");
            }
            List<TeamMember> rivalCaptains = teamMemberRepository.findCaptainsByTeam(rival);
            if (rivalCaptains.size() != 1 || actorUuid.equals(rivalCaptains.get(0).getPlayer().getAtletaUuid())) {
                throw new IllegalArgumentException("El rival debe tener un capitan activo distinto");
            }
            rivalCaptain = rivalCaptains.get(0);
            for (PlayerProfile player : targetProfiles) {
                if (!teamMemberRepository.isActiveMember(team, player) || player.getAthlete() == null
                        || player.getAthlete().getDeletedAt() != null) {
                    throw new AccessDeniedException("Los convocados deben pertenecer al club local");
                }
            }
        }

        request.getMatch().setCreadorUuid(actorUuid);
        MatchResponse created = matchService.createMatch(request.getMatch());
        Match persisted = matchRepository.findById(created.getId())
                .orElseThrow(() -> new IllegalStateException("El partido creado no pudo recuperarse"));
        persisted.setCreationIdempotencyKey(idempotencyKey);
        matchRepository.saveAndFlush(persisted);

        matchService.addTeamToMatch(created.getId(), team.getId(), true, actorUuid);

        if (rival != null) {
            // Trusted orchestration already validated both clubs and the local captain.
            matchService.addTeamToMatch(created.getId(), rival.getId(), false);
            persisted.setClubChallengeStatus(ClubChallengeStatus.PENDING);
            matchRepository.saveAndFlush(persisted);
        }
        List<SocialRequestResponse> invitations = new ArrayList<>();
        invitations.addAll(inviteRoster(created.getId(), team.getId(), actorUuid, distinctTargets, request.getInvitationMessage()));
        if (rivalCaptain != null) {
            socialService.notifyClubChallenge(rivalCaptain.getPlayer(), created.getId(), team.getNombre());
        }

        return new OrchestratedMatchCreationResponse(
                matchService.getMatchById(created.getId()),
                invitations,
                false
        );
    }

    private List<SocialRequestResponse> inviteRoster(Long matchId, Long teamId, UUID actorUuid,
                                                     LinkedHashSet<UUID> targets, String message) {
        if (targets.isEmpty()) return List.of();
        CreateMatchInvitesBatchRequest request = new CreateMatchInvitesBatchRequest();
        request.setMatchId(matchId);
        request.setTeamId(teamId);
        request.setRequesterUuid(actorUuid);
        request.setTargetUuids(List.copyOf(targets));
        request.setMessage(message);
        return socialService.createMatchInvitesBatch(request);
    }

    private OrchestratedMatchCreationResponse replay(Match match, UUID actorUuid) {
        return new OrchestratedMatchCreationResponse(
                matchService.getMatchById(match.getId()),
                socialService.getMatchInvitesByMatch(match.getId(), actorUuid),
                true
        );
    }

    private String normalizeIdempotencyKey(String rawKey) {
        if (rawKey == null) {
            throw new IllegalArgumentException("Idempotency-Key es obligatorio");
        }
        String normalized = rawKey.trim();
        if (normalized.length() < 8 || normalized.length() > 100) {
            throw new IllegalArgumentException("Idempotency-Key debe tener entre 8 y 100 caracteres");
        }
        return normalized;
    }
}

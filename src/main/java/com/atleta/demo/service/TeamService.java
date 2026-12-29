package com.atleta.demo.service;

import com.atleta.demo.dto.request.CreateTeamRequest;
import com.atleta.demo.dto.request.UpdateTeamRequest;
import com.atleta.demo.dto.response.PlayerProfileResponse;
import com.atleta.demo.dto.response.TeamActiveMemberResponse;
import com.atleta.demo.dto.response.TeamResponse;
import com.atleta.demo.dto.response.TeamStatsResponse;
import com.atleta.demo.dto.response.TeamRosterEnrichmentResponse;
import com.atleta.demo.entity.PlayerProfile;
import com.atleta.demo.entity.Team;
import com.atleta.demo.entity.TeamMember;
import com.atleta.demo.entity.TeamStats;
import com.atleta.demo.enums.PlayerRole;
import com.atleta.demo.exception.CaptainTransferRequiredException;
import com.atleta.demo.repository.AthleteRepository;
import com.atleta.demo.repository.PlayerProfileRepository;
import com.atleta.demo.repository.PlayerHistoryRepository;
import com.atleta.demo.repository.PlayerPositionRepository;
import com.atleta.demo.repository.MatchInviteRepository;
import com.atleta.demo.repository.TeamMemberRepository;
import com.atleta.demo.repository.TeamRepository;
import com.atleta.demo.repository.TeamInviteRepository;
import com.atleta.demo.repository.TeamStatsRepository;
import jakarta.persistence.EntityNotFoundException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.IncorrectResultSizeDataAccessException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Service
@Transactional
public class TeamService {
    private static final Logger logger = LoggerFactory.getLogger(TeamService.class);
    private static final int PRIMARY_POSITION_BATCH_SIZE = 500;
    private static final Path TEAM_LOGOS_DIR = Path.of("uploads", "team-logos");

    private final TeamRepository teamRepository;
    private final PlayerProfileRepository playerProfileRepository;
    private final TeamMemberRepository teamMemberRepository;
    private final TeamStatsRepository teamStatsRepository;
    private final PlayerPositionRepository playerPositionRepository;
    private final TeamInviteRepository teamInviteRepository;
    private final MatchInviteRepository matchInviteRepository;
    private final RatingService ratingService;
    private final PlayerHistoryRepository playerHistoryRepository;
    private final AthleteRepository athleteRepository;

    public TeamService(TeamRepository teamRepository,
                       PlayerProfileRepository playerProfileRepository,
                       TeamMemberRepository teamMemberRepository,
                       TeamStatsRepository teamStatsRepository,
                       PlayerPositionRepository playerPositionRepository,
                       TeamInviteRepository teamInviteRepository,
                       MatchInviteRepository matchInviteRepository,
                       RatingService ratingService,
                       PlayerHistoryRepository playerHistoryRepository,
                       AthleteRepository athleteRepository) {
        this.teamRepository = teamRepository;
        this.playerProfileRepository = playerProfileRepository;
        this.teamMemberRepository = teamMemberRepository;
        this.teamStatsRepository = teamStatsRepository;
        this.playerPositionRepository = playerPositionRepository;
        this.teamInviteRepository = teamInviteRepository;
        this.matchInviteRepository = matchInviteRepository;
        this.ratingService = ratingService;
        this.playerHistoryRepository = playerHistoryRepository;
        this.athleteRepository = athleteRepository;
    }

    public TeamResponse createTeam(CreateTeamRequest request) {
        String teamName = request.getNombre() == null ? "" : request.getNombre().trim();
        if (teamName.isBlank()) {
            throw new IllegalArgumentException("El nombre del equipo es obligatorio");
        }

        if (teamRepository.existsByNombre(teamName)) {
            throw new IllegalArgumentException("Ya existe un equipo con ese nombre");
        }

        if (!lockAvailableAccount(request.getCreadorUuid())) {
            throw new IllegalArgumentException("La cuenta del creador no está disponible");
        }
        PlayerProfile creator = playerProfileRepository.findById(request.getCreadorUuid())
                .orElseThrow(() -> new IllegalArgumentException("Creador no encontrado: " + request.getCreadorUuid()));

        Team team = new Team();
        team.setNombre(teamName);
        team.setCreador(creator);
        team.setLogoUrl(normalizeBlank(request.getLogoUrl()));
        team.setAnioFundacion(request.getAnioFundacion());
        team = teamRepository.saveAndFlush(team);

        TeamStats teamStats = new TeamStats(team);
        teamStatsRepository.save(teamStats);
        team.setStats(teamStats);

        TeamMember creatorMembership = new TeamMember(team, creator, PlayerRole.CAPITAN);
        creatorMembership.setActivo(true);
        teamMemberRepository.save(creatorMembership);
        team.addMember(creatorMembership);

        return toTeamResponse(team);
    }

    @Transactional(readOnly = true)
    public List<TeamResponse> getTeamsByPlayer(UUID playerUuid) {
        PlayerProfile player = playerProfileRepository.findById(playerUuid)
                .orElseThrow(() -> new IllegalArgumentException("Jugador no encontrado: " + playerUuid));

        List<Team> activeMemberTeams = teamRepository.findTeamsByActiveMember(player);
        List<Team> createdTeams = teamRepository.findByCreadorAndArchivedFalse(player);

        Map<Long, Team> uniqueTeams = new LinkedHashMap<>();
        for (Team team : activeMemberTeams) {
            uniqueTeams.put(team.getId(), team);
        }
        for (Team team : createdTeams) {
            uniqueTeams.put(team.getId(), team);
        }

        List<TeamResponse> response = new ArrayList<>();
        for (Team team : uniqueTeams.values()) {
            response.add(toTeamResponse(team));
        }

        return response;
    }

    @Transactional(readOnly = true)
    public List<TeamResponse> getTeamsByCreator(UUID creatorUuid) {
        PlayerProfile creator = playerProfileRepository.findById(creatorUuid)
                .orElseThrow(() -> new IllegalArgumentException("Jugador no encontrado: " + creatorUuid));

        return teamRepository.findByCreadorAndArchivedFalse(creator).stream()
                .map(this::toTeamResponse)
                .toList();
    }

    @Transactional(readOnly = true)
    public TeamResponse getTeamById(Long teamId) {
        Team team = teamRepository.findById(teamId)
                .orElseThrow(() -> new IllegalArgumentException("Equipo no encontrado: " + teamId));

        if (Boolean.TRUE.equals(team.getArchived())) {
            throw new IllegalArgumentException("Equipo no encontrado: " + teamId);
        }

        return toTeamResponse(team);
    }

    @Transactional(readOnly = true)
    public List<TeamActiveMemberResponse> getActiveMembersByTeam(Long teamId) {
        Team team = teamRepository.findById(teamId)
                .orElseThrow(() -> new IllegalArgumentException("Equipo no encontrado: " + teamId));

        if (Boolean.TRUE.equals(team.getArchived())) {
            throw new IllegalArgumentException("Equipo no encontrado: " + teamId);
        }

        List<TeamMember> activeMembers = teamMemberRepository.findActiveRosterByTeam(team);
        if (activeMembers.isEmpty()) {
            return List.of();
        }
        List<UUID> memberIds = activeMembers.stream().map(member -> member.getPlayer().getAtletaUuid()).toList();
        List<UUID> distinctIds = memberIds.stream().distinct().toList();
        Map<UUID, PlayerHistoryRepository.GoalTotals> goalsByPlayer = new LinkedHashMap<>();
        for (var totals : playerHistoryRepository.summarizeGoals(distinctIds, teamId)) {
            goalsByPlayer.put(totals.getPlayerUuid(), totals);
        }
        Map<UUID, BigDecimal> overallByPlayer = ratingService.calculateHybridOVRBatch(memberIds);
        var primaryByPlayer = primaryPositionsByPlayer(distinctIds);

        List<TeamActiveMemberResponse> response = new ArrayList<>();
        for (TeamMember member : activeMembers) {
            UUID playerId = member.getPlayer().getAtletaUuid();
            response.add(activeMemberResponse(member, primaryByPlayer.get(playerId),
                    overallByPlayer.getOrDefault(playerId, BigDecimal.valueOf(65)), goalsByPlayer.get(playerId)));
        }
        return response;
    }

    public static final class RosterSnapshotChangedException extends RuntimeException {}

    private record RosterAvatar(Long memberId, UUID playerId, String pictureUrl) {}

    @Transactional(readOnly = true)
    public Optional<TeamRosterEnrichmentResponse> getActiveMemberEnrichment(Long teamId) {
        return readVisibleRoster(teamId).flatMap(snapshot -> enrichActiveRoster(teamId, snapshot));
    }

    private Optional<List<RosterAvatar>> readVisibleRoster(Long teamId) {
        List<TeamMemberRepository.RosterAvatarRow> rows = teamMemberRepository.findVisibleRosterAvatars(teamId);
        if (rows.isEmpty()) return Optional.empty();
        return Optional.of(rows.stream().filter(row -> row.getMemberId() != null)
                .map(row -> new RosterAvatar(row.getMemberId(), row.getPlayerUuid(), row.getPictureUrl())).toList());
    }

    private Optional<TeamRosterEnrichmentResponse> enrichActiveRoster(Long teamId, List<RosterAvatar> snapshot) {
        Map<UUID, String> avatars = new LinkedHashMap<>();
        snapshot.forEach(row -> avatars.putIfAbsent(row.playerId(), row.pictureUrl()));
        Map<UUID, RatingService.RosterRating> ratings = ratingService.calculateRosterRatings(List.copyOf(avatars.keySet()));
        // Recheck current visibility after the potentially longer ratings/history read, before returning any member data.
        Optional<List<RosterAvatar>> current = readVisibleRoster(teamId);
        if (current.isEmpty()) return Optional.empty();
        if (!snapshot.equals(current.get())) throw new RosterSnapshotChangedException();
        return Optional.of(new TeamRosterEnrichmentResponse(teamId, buildEnrichedMembers(avatars, ratings)));
    }

    private List<TeamRosterEnrichmentResponse.Member> buildEnrichedMembers(Map<UUID, String> avatars,
                                                                          Map<UUID, RatingService.RosterRating> ratings) {
        List<TeamRosterEnrichmentResponse.Member> members = new ArrayList<>();
        avatars.forEach((id, pictureUrl) -> {
            RatingService.RosterRating value = ratings.get(id);
            members.add(new TeamRosterEnrichmentResponse.Member(id, pictureUrl, value.rating(), value.status(),
                    value.status() == TeamRosterEnrichmentResponse.RatingStatus.UNAVAILABLE));
        });
        return members;
    }

    private Map<UUID, PlayerPositionRepository.PrimaryPositionRow> primaryPositionsByPlayer(List<UUID> distinctIds) {
        Map<UUID, PlayerPositionRepository.PrimaryPositionRow> result = new LinkedHashMap<>();
        for (int start = 0; start < distinctIds.size(); start += PRIMARY_POSITION_BATCH_SIZE) {
            int end = Math.min(start + PRIMARY_POSITION_BATCH_SIZE, distinctIds.size());
            for (var position : playerPositionRepository.findPrimaryPositionRows(distinctIds.subList(start, end))) {
                if (result.putIfAbsent(position.getPlayerUuid(), position) != null) {
                    // Preserve the original Optional single-result contract for inconsistent legacy rows.
                    throw new IncorrectResultSizeDataAccessException(1);
                }
            }
        }
        return result;
    }

    private TeamActiveMemberResponse activeMemberResponse(TeamMember member,
                                                           PlayerPositionRepository.PrimaryPositionRow primary,
                                                           BigDecimal overall,
                                                           PlayerHistoryRepository.GoalTotals goals) {
        TeamActiveMemberResponse response = new TeamActiveMemberResponse(
                member.getPlayer().getAtletaUuid(), member.getPlayer().getAlias(), member.getRol(),
                primary != null ? primary.getPositionId() : null,
                primary != null ? primary.getPositionName() : null, overall);
        response.setEsDt(member.isDT());
        applyMemberHistory(response, goals);
        return response;
    }

    private void applyMemberHistory(TeamActiveMemberResponse response, PlayerHistoryRepository.GoalTotals goals) {
        if (goals == null) {
            return;
        }
        boolean hasTeamHistory = goals.getTeamMatches() > 0;
        response.setTeamMatches(hasTeamHistory ? goals.getTeamMatches() : null);
        response.setTotalGoals(goals.getTotalGoals());
        response.setTotalAssists(goals.getTotalAssists());
        response.setTeamAssists(hasTeamHistory ? goals.getTeamAssists() : null);
        response.setTeamGoals(hasTeamHistory ? goals.getTeamGoals() : null);
    }

    public String storeTeamLogo(MultipartFile file) {
        ImageUpload image = ImageUpload.read(file, ImageUpload.Use.LOGO);
        String fileName = UUID.randomUUID() + "." + image.extension();
        image.store(TEAM_LOGOS_DIR, fileName, ImageUpload.Use.LOGO);
        return "/uploads/team-logos/" + fileName;
    }

    public UUID transferCaptain(Long teamId, UUID actorUuid, UUID targetUuid) {
        // Lock the incoming account before the team, in the same order as account deletion.
        boolean targetAvailable = lockAvailableAccount(targetUuid);
        Team team = lockActiveTeam(teamId);

        List<TeamMember> members = teamMemberRepository.findActiveByTeam(team);
        TeamMember captain = members.stream()
                .filter(member -> member.isCapitan() && member.getPlayer().getAtletaUuid().equals(actorUuid))
                .findFirst()
                .orElseThrow(() -> new AccessDeniedException("Solo el capitán activo puede transferir la capitanía"));
        List<TeamMember> targets = members.stream()
                .filter(member -> member.getPlayer().getAtletaUuid().equals(targetUuid))
                .limit(2)
                .toList();
        if (!targetAvailable || actorUuid.equals(targetUuid) || targets.size() != 1) {
            throw new IllegalArgumentException("El destinatario debe ser otro integrante activo del equipo");
        }

        captain.setRol(PlayerRole.JUGADOR);
        // V029 checks uniqueness on each write, so persist the demotion before promoting the successor.
        teamMemberRepository.flush();
        TeamMember newCaptain = targets.getFirst();
        newCaptain.setRol(PlayerRole.CAPITAN);
        UUID successorUuid = newCaptain.getPlayer().getAtletaUuid();
        teamRepository.recordCaptainTransfer(teamId, captain.getPlayer().getAtletaUuid(), successorUuid,
                actorUuid, Instant.now());
        return successorUuid;
    }

    public void removeMember(Long teamId, UUID actorUuid, UUID targetUuid) {
        Team team = lockActiveTeam(teamId);
        List<TeamMember> members = teamMemberRepository.findActiveByTeam(team);
        boolean actorIsCaptain = members.stream()
                .anyMatch(member -> member.isCapitan() && member.getPlayer().getAtletaUuid().equals(actorUuid));
        if (!actorIsCaptain) {
            throw new AccessDeniedException("Solo el capitán activo puede retirar integrantes");
        }
        if (actorUuid.equals(targetUuid)) {
            throw new IllegalArgumentException("El capitán no puede retirarse mediante esta operación");
        }

        TeamMember target = requireActiveMembership(members, targetUuid);
        if (target.getRol() != PlayerRole.JUGADOR || target.isDT()) {
            throw new IllegalArgumentException("El destinatario debe ser un jugador activo sin función de DT");
        }
        target.desactivar();
    }

    public void leaveTeam(Long teamId, UUID actorUuid) {
        Team team = lockActiveTeam(teamId);
        TeamMember membership = requireActiveMembership(teamMemberRepository.findActiveByTeam(team), actorUuid);
        if (membership.isCapitan()) {
            throw new IllegalStateException("Transfiere la capitanía antes de abandonar el equipo");
        }
        membership.desactivar();
    }

    private TeamMember requireActiveMembership(List<TeamMember> members, UUID playerUuid) {
        List<TeamMember> matches = members.stream()
                .filter(member -> member.getPlayer().getAtletaUuid().equals(playerUuid))
                .limit(2)
                .toList();
        if (matches.isEmpty()) {
            throw new EntityNotFoundException("Integrante activo no encontrado");
        }
        if (matches.size() != 1) {
            throw new IllegalArgumentException("El integrante tiene más de una membresía activa");
        }
        return matches.getFirst();
    }

    private Team lockActiveTeam(Long teamId) {
        return teamRepository.findByIdForUpdate(teamId)
                .filter(current -> !Boolean.TRUE.equals(current.getArchived()))
                .orElseThrow(() -> new EntityNotFoundException("Equipo activo no encontrado"));
    }

    public TeamResponse updateTeam(Long teamId, UUID actorUuid, UpdateTeamRequest request) {
        Team team = lockActiveTeam(teamId);
        if (!isActiveCaptain(team, actorUuid)) {
            throw new AccessDeniedException("Solo el capitán activo puede editar el equipo");
        }

        String name = request.nombre();
        if (!team.getNombre().equals(name)) {
            if (teamRepository.existsByNombre(name)) {
                throw new DuplicateKeyException("Ya existe un equipo con ese nombre");
            }
            team.setNombre(name);
            // The unique constraint also covers concurrent edits on different teams.
            teamRepository.flush();
        }
        return toTeamResponse(team);
    }

    public void deleteTeam(Long teamId, UUID actorUuid) {
        Team team = teamRepository.findByIdForUpdate(teamId)
                .orElseThrow(() -> new IllegalArgumentException("Equipo no encontrado: " + teamId));

        if (!isActiveCaptain(team, actorUuid)) {
            throw new SecurityException("Solo el capitán activo puede archivar el equipo");
        }

        archiveLockedTeam(team, actorUuid);
    }

    private boolean isActiveCaptain(Team team, UUID actorUuid) {
        return teamMemberRepository.findCaptainsByTeam(team).stream()
                .anyMatch(member -> member.getPlayer().getAtletaUuid().equals(actorUuid));
    }

    void archiveTeamsForAccountDeletion(UUID actorUuid) {
        // AthleteService holds the account lock, preventing a concurrent captain assignment.
        List<Team> soloTeams = new ArrayList<>();
        for (Long teamId : teamMemberRepository.findActiveCaptainTeamIds(actorUuid)) {
            Team team = teamRepository.findByIdForUpdate(teamId).orElseThrow();
            if (Boolean.TRUE.equals(team.getArchived())) {
                continue;
            }
            if (teamMemberRepository.findCaptainsByTeam(team).stream()
                    .noneMatch(member -> member.getPlayer().getAtletaUuid().equals(actorUuid))) {
                continue;
            }
            if (teamMemberRepository.hasOtherAvailableMembers(team, actorUuid)) {
                throw new CaptainTransferRequiredException();
            }
            soloTeams.add(team);
        }
        soloTeams.forEach(team -> archiveLockedTeam(team, actorUuid));
    }

    private boolean lockAvailableAccount(UUID playerUuid) {
        return athleteRepository.findByIdForUpdate(playerUuid).filter(athlete -> athlete.getDeletedAt() == null).isPresent();
    }

    private void archiveLockedTeam(Team team, UUID actorUuid) {
        if (Boolean.TRUE.equals(team.getArchived())) {
            return;
        }

        long deletedTeamInvites = teamInviteRepository.deleteByTeam(team);
        long deletedMatchInvites = matchInviteRepository.deleteByTeam(team);

        team.setArchived(true);
        team.setArchivedAt(LocalDateTime.now());
        teamRepository.save(team);

        logger.info("Equipo {} archivado por {}. Invitaciones eliminadas: teamInvites={}, matchInvites={}",
                team.getId(), actorUuid, deletedTeamInvites, deletedMatchInvites);
    }

    private TeamResponse toTeamResponse(Team team) {
        TeamResponse response = new TeamResponse();
        response.setId(team.getId());
        response.setNombre(team.getNombre());
        response.setLogoUrl(team.getLogoUrl());
        response.setAnioFundacion(team.getAnioFundacion());
        response.setCreatedAt(team.getCreatedAt());

        if (team.getCreador() != null) {
            response.setCreador(new PlayerProfileResponse(
                    team.getCreador().getAtletaUuid(),
                    team.getCreador().getAlias(),
                    team.getCreador().getAthlete() != null ? team.getCreador().getAthlete().getGenero() : null,
                    team.getCreador().getTrustScore(),
                    team.getCreador().getCreatedAt()
            ));
        }

        if (team.getStats() != null) {
            response.setStats(toTeamStatsResponse(team.getStats()));
        }

        return response;
    }

    private TeamStatsResponse toTeamStatsResponse(TeamStats stats) {
        return new TeamStatsResponse(
                stats.getId(),
                stats.getPartidosJugados(),
                stats.getPartidosGanados(),
                stats.getPartidosEmpatados(),
                stats.getPartidosPerdidos(),
                stats.getGolesFavor(),
                stats.getGolesContra(),
                stats.getDiferenciaGoles(),
                stats.getPuntos()
        );
    }

    private String normalizeBlank(String value) {
        if (value == null) {
            return null;
        }
        String normalized = value.trim();
        return normalized.isEmpty() ? null : normalized;
    }

}

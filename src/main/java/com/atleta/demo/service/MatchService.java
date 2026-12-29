package com.atleta.demo.service;

import com.atleta.demo.service.xp.MatchXpCalculator;

import com.atleta.demo.dto.request.CreateMatchRequest;
import com.atleta.demo.dto.request.JoinMatchRequest;
import com.atleta.demo.dto.request.CreateMatchEventRequest;
import com.atleta.demo.dto.request.MatchClosePreviewRequest;
import com.atleta.demo.dto.response.*;
import com.atleta.demo.entity.*;
import com.atleta.demo.enums.MatchStatus;
import com.atleta.demo.enums.MatchValidationStatus;
import com.atleta.demo.enums.EventType;
import com.atleta.demo.enums.MatchGenderCategory;
import com.atleta.demo.enums.MatchType;
import com.atleta.demo.enums.PlayerRole;
import com.atleta.demo.enums.MatchTeamSide;
import com.atleta.demo.repository.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.Map;
import java.util.HashMap;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;
import java.math.BigDecimal;

/**
 * Servicio para la gestiÃƒÆ’Ã†â€™Ãƒâ€šÃ‚Â³n de partidos, participaciÃƒÆ’Ã†â€™Ãƒâ€šÃ‚Â³n y eventos.
 * Implementa la lÃƒÆ’Ã†â€™Ãƒâ€šÃ‚Â³gica de negocio para los requisitos 6.1, 6.2, 6.3, 6.4, 6.5, 7.1, 7.2, 7.3, 7.4, 7.5
 * Integrado con el sistema de calificaciones para actualizaciÃƒÆ’Ã†â€™Ãƒâ€šÃ‚Â³n automÃƒÆ’Ã†â€™Ãƒâ€šÃ‚Â¡tica al finalizar partidos.
 */
@Service
@Transactional
public class MatchService {

    private static final Logger logger = LoggerFactory.getLogger(MatchService.class);
    private static final long DATA_CAPTURE_WINDOW_HOURS = 3;

    private final MatchRepository matchRepository;
    private final MatchTeamRepository matchTeamRepository;
    private final MatchPlayerRepository matchPlayerRepository;
    private final MatchEventRepository matchEventRepository;
    private final PlayerProfileRepository playerProfileRepository;
    private final TeamRepository teamRepository;
    private final TeamMemberRepository teamMemberRepository;
    private final PositionRepository positionRepository;
    private final PlayerPositionRepository playerPositionRepository;
    private final RatingService ratingService;
    private final MatchStatusPolicy matchStatusPolicy;
    private final MatchFinalScoreService matchFinalScoreService;
    private final MatchPlayerHistoryService matchPlayerHistoryService;
    private final MatchPendingEventClosureService matchPendingEventClosureService;
    private final MatchRosterPolicy matchRosterPolicy;
    private final MatchPostMatchRatingService matchPostMatchRatingService;
    private final MatchResponseMapper matchResponseMapper;
    private final MatchQueryService matchQueryService;

    public MatchService(MatchRepository matchRepository,
                        MatchTeamRepository matchTeamRepository,
                        MatchPlayerRepository matchPlayerRepository,
                        MatchEventRepository matchEventRepository,
                        PlayerProfileRepository playerProfileRepository,
                        TeamRepository teamRepository,
                        PositionRepository positionRepository,
                        TeamMemberRepository teamMemberRepository,
                        PlayerPositionRepository playerPositionRepository,
                        RatingService ratingService,
                        MatchStatusPolicy matchStatusPolicy,
                        MatchFinalScoreService matchFinalScoreService,
                        MatchPlayerHistoryService matchPlayerHistoryService,
                        MatchPendingEventClosureService matchPendingEventClosureService,
                        MatchRosterPolicy matchRosterPolicy,
                        MatchPostMatchRatingService matchPostMatchRatingService,
                        MatchResponseMapper matchResponseMapper,
                        MatchQueryService matchQueryService) {
        this.matchRepository = matchRepository;
        this.matchTeamRepository = matchTeamRepository;
        this.matchPlayerRepository = matchPlayerRepository;
        this.matchEventRepository = matchEventRepository;
        this.playerProfileRepository = playerProfileRepository;
        this.teamRepository = teamRepository;
        this.positionRepository = positionRepository;
        this.teamMemberRepository = teamMemberRepository;
        this.playerPositionRepository = playerPositionRepository;
        this.ratingService = ratingService;
        this.matchStatusPolicy = matchStatusPolicy;
        this.matchFinalScoreService = matchFinalScoreService;
        this.matchPlayerHistoryService = matchPlayerHistoryService;
        this.matchPendingEventClosureService = matchPendingEventClosureService;
        this.matchRosterPolicy = matchRosterPolicy;
        this.matchPostMatchRatingService = matchPostMatchRatingService;
        this.matchResponseMapper = matchResponseMapper;
        this.matchQueryService = matchQueryService;
    }

    /**
     * Crea un nuevo partido con modalidad, fecha/hora, ubicaciÃƒÆ’Ã†â€™Ãƒâ€šÃ‚Â³n y cuota.
     * Requisitos: 6.1, 6.2, 6.3, 6.4, 6.5
     */
    public MatchResponse createMatch(CreateMatchRequest request) {
        validateKitColors(request.getHomeKitColor(), request.getAwayKitColor());
        // Buscar el creador (Requisito 6.1)
        PlayerProfile creador = playerProfileRepository.findById(request.getCreadorUuid())
                .orElseThrow(() -> new IllegalArgumentException("Creador no encontrado: " + request.getCreadorUuid()));

        // Crear el partido con estado inicial CREADO (Requisito 6.3)
        Match match = new Match(
                request.getModalidad(),
                request.getFechaHoraProgramada(),
                creador,
                request.getLatitud(),
                request.getLongitud(),
                request.getCuota()
        );
        match.setCategoriaGenero(
                request.getCategoriaGenero() != null ? request.getCategoriaGenero() : MatchGenderCategory.MIXTO
        );
        match.setMatchType(request.getMatchType() != null ? request.getMatchType() : MatchType.FRIENDLY);
        match.setRotativeGoalkeeper(request.isRotativeGoalkeeper());
        match.setHomeKitColor(request.getHomeKitColor());
        match.setAwayKitColor(request.getAwayKitColor());

        match = matchRepository.save(match);
        return matchResponseMapper.toMatchResponse(match);
    }

    private static void validateKitColors(String home, String away) {
        if (home == null && away == null) return; // Legacy client.
        if (home == null || away == null || home.equals(away)) {
            throw new IllegalArgumentException("Selecciona dos colores de equipacion distintos");
        }
        var allowed = java.util.Set.of("Azul", "Rojo", "Blanco", "Negro", "Verde", "Amarillo", "Naranjo", "Morado");
        if (!allowed.contains(home) || !allowed.contains(away)) {
            throw new IllegalArgumentException("Color de equipacion no valido");
        }
    }

    /**
     * Permite que un jugador se una a un partido con un equipo y posiciÃƒÆ’Ã†â€™Ãƒâ€šÃ‚Â³n especÃƒÆ’Ã†â€™Ãƒâ€šÃ‚Â­ficos.
     * Requisitos: 7.1, 7.2, 7.3, 7.4, 7.5
     */
    public MatchPlayerResponse joinMatch(JoinMatchRequest request) {
        // Buscar el partido
        Match match = matchRepository.findByIdForUpdate(request.getMatchId())
                .orElseThrow(() -> new IllegalArgumentException("Partido no encontrado: " + request.getMatchId()));

        if (ClubMatchPolicy.applies(match)) {
            throw new AccessDeniedException("En un desafio solo se ingresa mediante convocatoria del propio capitan");
        }

        // Buscar el jugador (Requisito 7.1)
        PlayerProfile player = playerProfileRepository.findById(request.getPlayerUuid())
                .orElseThrow(() -> new IllegalArgumentException("Jugador no encontrado: " + request.getPlayerUuid()));

        // Buscar el equipo (Requisito 7.1)
        Team team = teamRepository.findById(request.getTeamId())
                .orElseThrow(() -> new IllegalArgumentException("Equipo no encontrado: " + request.getTeamId()));

        // Buscar la posiciÃƒÆ’Ã†â€™Ãƒâ€šÃ‚Â³n (Requisito 7.2)
        Position position = positionRepository.findById(request.getPositionId())
                .orElseThrow(() -> new IllegalArgumentException("PosiciÃƒÆ’Ã†â€™Ãƒâ€šÃ‚Â³n no encontrada: " + request.getPositionId()));

        // Verificar que el jugador no estÃƒÆ’Ã†â€™Ãƒâ€šÃ‚Â© ya registrado en el partido
        if (matchPlayerRepository.existsByMatchAndPlayer(match, player)) {
            throw new IllegalArgumentException("El jugador ya está registrado en este partido");
        }

        // Verificar que el equipo participe en el partido
        if (!matchTeamRepository.existsByMatchAndTeam(match, team)) {
            throw new IllegalArgumentException("El equipo no participa en este partido");
        }

        int playersPerTeamLimit = matchRosterPolicy.playersPerTeamByModality(match.getModalidad());
        long currentPlayersInTeam = matchPlayerRepository.findByMatch(match).stream()
                .filter(item -> item.getTeam() != null && item.getTeam().getId().equals(team.getId()))
                .count();
        if (currentPlayersInTeam >= playersPerTeamLimit) {
            throw new IllegalArgumentException("El equipo ya completo su cupo para esta modalidad");
        }

        // Crear la participaciÃƒÆ’Ã†â€™Ãƒâ€šÃ‚Â³n (Requisito 7.3, 7.4, 7.5)
        // Captaincy is assigned by the server when it creates the organizer's participation.
        PlayerRole role = request.getRol() == PlayerRole.CAPITAN ? PlayerRole.JUGADOR : request.getRol();
        MatchPlayer matchPlayer = new MatchPlayer(match, team, player, position, role);
        matchPlayer.setTeamSide(resolveTeamSide(match, team));
        matchPlayer = matchPlayerRepository.save(matchPlayer);

        return matchResponseMapper.toMatchPlayerResponse(matchPlayer);
    }

    /**
     * Confirma la participaciÃƒÆ’Ã†â€™Ãƒâ€šÃ‚Â³n de un jugador en un partido.
     * Requisito 7.3
     */
    public MatchPlayerResponse confirmParticipation(Long matchId, UUID playerUuid) {
        Match match = matchRepository.findById(matchId)
                .orElseThrow(() -> new IllegalArgumentException("Partido no encontrado: " + matchId));

        if (ClubMatchPolicy.applies(match)) {
            throw new AccessDeniedException("Confirma la invitacion de tu capitan");
        }

        PlayerProfile player = playerProfileRepository.findById(playerUuid)
                .orElseThrow(() -> new IllegalArgumentException("Jugador no encontrado: " + playerUuid));

        MatchPlayer matchPlayer = matchPlayerRepository.findByMatchAndPlayer(match, player)
                .orElseThrow(() -> new IllegalArgumentException("El jugador no estÃƒÆ’Ã†â€™Ãƒâ€šÃ‚Â¡ registrado en este partido"));

        matchPlayer.confirmarParticipacion();
        matchPlayer = matchPlayerRepository.save(matchPlayer);

        return matchResponseMapper.toMatchPlayerResponse(matchPlayer);
    }

    public MatchPlayerResponse removePlayerFromMatch(Long matchId, UUID playerUuid) {
        Match match = matchRepository.findById(matchId)
                .orElseThrow(() -> new IllegalArgumentException("Partido no encontrado: " + matchId));

        if (ClubMatchPolicy.applies(match)) {
            throw new AccessDeniedException("Cancela tu convocatoria mediante la invitacion antes del inicio");
        }

        PlayerProfile player = playerProfileRepository.findById(playerUuid)
                .orElseThrow(() -> new IllegalArgumentException("Jugador no encontrado: " + playerUuid));

        MatchPlayer matchPlayer = matchPlayerRepository.findByMatchAndPlayer(match, player)
                .orElseThrow(() -> new IllegalArgumentException("El jugador no estÃƒÆ’Ã†â€™Ãƒâ€šÃ‚Â¡ registrado en este partido"));

        MatchPlayerResponse removed = matchResponseMapper.toMatchPlayerResponse(matchPlayer);
        matchPlayerRepository.delete(matchPlayer);
        return removed;
    }

    public List<MatchPlayerResponse> importTeamPlayers(Long matchId, Long teamId) {
        return importTeamPlayers(matchId, teamId, null);
    }

    public List<MatchPlayerResponse> importTeamPlayers(Long matchId, Long teamId, UUID actorUuid) {
        Match match = matchRepository.findById(matchId)
                .orElseThrow(() -> new IllegalArgumentException("Partido no encontrado: " + matchId));

        if (ClubMatchPolicy.applies(match)) {
            throw new AccessDeniedException("Cada capitan convoca exclusivamente a su club");
        }

        Team team = teamRepository.findById(teamId)
                .orElseThrow(() -> new IllegalArgumentException("Equipo no encontrado: " + teamId));

        if (actorUuid != null) {
            validateResponsibleActor(match, actorUuid);
        }

        if (!matchTeamRepository.existsByMatchAndTeam(match, team)) {
            throw new IllegalArgumentException("El equipo no participa en este partido");
        }

        List<TeamMember> activeMembers = teamMemberRepository.findActiveByTeam(team);
        int playersPerTeamLimit = matchRosterPolicy.playersPerTeamByModality(match.getModalidad());
        long currentPlayersInTeam = matchPlayerRepository.findByMatch(match).stream()
                .filter(item -> item.getTeam() != null && item.getTeam().getId().equals(team.getId()))
                .count();

        List<MatchPlayerResponse> imported = new ArrayList<>();

        for (TeamMember member : activeMembers) {
            if (currentPlayersInTeam >= playersPerTeamLimit) {
                break;
            }

            PlayerProfile player = member.getPlayer();
            if (matchPlayerRepository.existsByMatchAndPlayer(match, player)) {
                continue;
            }

            PlayerPosition playerPosition = playerPositionRepository.findPrimaryPositionByPlayer(player).orElse(null);
            if (playerPosition == null || playerPosition.getPosition() == null) {
                continue;
            }

            MatchPlayer matchPlayer = new MatchPlayer(match, team, player, playerPosition.getPosition(), PlayerRole.JUGADOR);
            matchPlayer.setTeamSide(resolveTeamSide(match, team));
            matchPlayer = matchPlayerRepository.save(matchPlayer);
            imported.add(matchResponseMapper.toMatchPlayerResponse(matchPlayer));
            currentPlayersInTeam += 1;
        }

        return imported;
    }

    /**
     * Agrega un equipo a un partido (local o visitante).
     * Un partido debe tener exactamente 2 equipos.
     */
    public MatchResponse addTeamToMatch(Long matchId, Long teamId, Boolean esLocal) {
        return addTeamToMatch(matchId, teamId, esLocal, null);
    }

    public MatchResponse addTeamToMatch(Long matchId, Long teamId, Boolean esLocal, UUID actorUuid) {
        Match match = matchRepository.findById(matchId)
                .orElseThrow(() -> new IllegalArgumentException("Partido no encontrado: " + matchId));

        Team team = teamRepository.findById(teamId)
                .orElseThrow(() -> new IllegalArgumentException("Equipo no encontrado: " + teamId));

        if (actorUuid != null) {
            if (ClubMatchPolicy.applies(match)
                    || (!Boolean.TRUE.equals(esLocal) && match.getMatchType() != MatchType.INTERNAL)) {
                throw new AccessDeniedException("Crea un desafio entre clubes mediante la convocatoria autorizada");
            }
            validateResponsibleActor(match, actorUuid);
        }

        // Verificar que no haya mÃƒÆ’Ã†â€™Ãƒâ€šÃ‚Â¡s de 2 equipos
        long teamCount = matchTeamRepository.countByMatch(match);
        if (teamCount >= 2) {
            throw new IllegalArgumentException("Un partido no puede tener más de 2 equipos");
        }

        // Verificar que no haya otro equipo con el mismo tipo (local/visitante)
        if (esLocal && matchTeamRepository.findLocalTeamByMatch(match).isPresent()) {
            throw new IllegalArgumentException("Ya existe un equipo local en este partido");
        }
        if (!esLocal && matchTeamRepository.findVisitingTeamByMatch(match).isPresent()) {
            throw new IllegalArgumentException("Ya existe un equipo visitante en este partido");
        }

        // Verificar que el equipo no estÃƒÆ’Ã†â€™Ãƒâ€šÃ‚Â© ya en el partido
        if (matchTeamRepository.existsByMatchAndTeam(match, team)) {
            throw new IllegalArgumentException("El equipo ya participa en este partido");
        }

        MatchTeam matchTeam = new MatchTeam(match, team, esLocal);
        matchTeamRepository.save(matchTeam);
        match.addMatchTeam(matchTeam);
        ensureCreatorParticipation(match, team);

        return matchResponseMapper.toMatchResponse(match);
    }

    public MatchResponse updateTeamAssignments(Long matchId, UUID actorUuid, List<UUID> homePlayerUuids, List<UUID> awayPlayerUuids) {
        Match match = matchRepository.findById(matchId)
                .orElseThrow(() -> new IllegalArgumentException("Partido no encontrado: " + matchId));

        if (ClubMatchPolicy.applies(match)) {
            throw new AccessDeniedException("Cada capitan define solo los titulares de su club");
        }
        ensureCreatorParticipation(match, resolveDefaultTeamForCreator(match));
        validateResponsibleActor(match, actorUuid);
        matchRosterPolicy.validateTeamAssignmentWindow(match);

        List<MatchPlayer> players = matchPlayerRepository.findByMatch(match);
        if (players.isEmpty()) {
            throw new IllegalArgumentException("El partido no tiene jugadores para asignar");
        }

        List<UUID> safeHome = homePlayerUuids != null ? homePlayerUuids : List.of();
        List<UUID> safeAway = awayPlayerUuids != null ? awayPlayerUuids : List.of();

        Set<UUID> overlap = new HashSet<>(safeHome);
        overlap.retainAll(new HashSet<>(safeAway));
        if (!overlap.isEmpty()) {
            throw new IllegalArgumentException("Un jugador no puede estar en local y visita al mismo tiempo");
        }

        Set<UUID> validPlayers = players.stream()
                .map(item -> item.getPlayer().getAtletaUuid())
                .collect(Collectors.toSet());

        for (UUID uuid : safeHome) {
            if (!validPlayers.contains(uuid)) {
                throw new IllegalArgumentException("Jugador no encontrado en partido: " + uuid);
            }
        }

        for (UUID uuid : safeAway) {
            if (!validPlayers.contains(uuid)) {
                throw new IllegalArgumentException("Jugador no encontrado en partido: " + uuid);
            }
        }

        Set<UUID> homeSet = new HashSet<>(safeHome);
        Set<UUID> awaySet = new HashSet<>(safeAway);
        matchRosterPolicy.validateExternalMembershipAssignments(match, players, homeSet, awaySet);

        for (MatchPlayer player : players) {
            UUID playerUuid = player.getPlayer().getAtletaUuid();
            if (homeSet.contains(playerUuid)) {
                player.setTeamSide(MatchTeamSide.LOCAL);
            } else if (awaySet.contains(playerUuid)) {
                player.setTeamSide(MatchTeamSide.VISITA);
            }
        }

        matchRosterPolicy.validateGenderAssignmentRules(match, players, homeSet, awaySet);

        matchPlayerRepository.saveAll(players);
        return matchResponseMapper.toMatchResponse(match);
    }

    @Transactional(readOnly = true)
    public MatchClosePreviewResponse getClosePreview(Long matchId, MatchClosePreviewRequest request) {
        return getClosePreview(matchId, request, null);
    }

    @Transactional(readOnly = true)
    public MatchClosePreviewResponse getClosePreview(Long matchId, MatchClosePreviewRequest request, UUID actorUuid) {
        Match match = matchRepository.findById(matchId)
                .orElseThrow(() -> new IllegalArgumentException("Partido no encontrado: " + matchId));

        if (actorUuid != null) {
            validateResponsibleActor(match, actorUuid);
        }
        validateClosePreviewState(match);

        List<MatchPlayer> players = closePreviewParticipants(match);
        Map<UUID, Integer> requestedGoals = validateClosePreviewRequest(match, request, players);
        Map<UUID, Integer> persistedGoals = buildPersistedGoalsMap(match);
        ClosePreviewScore score = resolveClosePreviewScore(request, players, requestedGoals, persistedGoals);

        MatchClosePreviewResponse response = new MatchClosePreviewResponse();
        response.setMatchId(matchId);
        response.setFinalScoreLocal(score.local());
        response.setFinalScoreAway(score.away());

        // Consultar en lote; un jugador sin calificaciones no bloquea el cierre.
        Map<UUID, BigDecimal> currentOvrByPlayer = ratingService.calculateHybridOVRBatch(
                players.stream().map(player -> player.getPlayer().getAtletaUuid()).toList()
        );
        List<MatchClosePreviewPlayerResponse> playerRows = new ArrayList<>();
        for (MatchPlayer player : players) {
            playerRows.add(closePreviewRow(player, response, requestedGoals, persistedGoals, currentOvrByPlayer));
        }
        response.setPlayers(playerRows);
        return response;
    }

    private List<MatchPlayer> closePreviewParticipants(Match match) {
        List<MatchPlayer> allParticipants = matchPlayerRepository.findByMatch(match);
        if (ClubMatchPolicy.applies(match) && !ClubMatchPolicy.canClose(match, allParticipants,
                matchRosterPolicy.playersPerTeamByModality(match.getModalidad()))) {
            throw new IllegalStateException("Ambos capitanes deben confirmar quienes jugaron");
        }
        List<MatchPlayer> players = allParticipants.stream()
                .filter(item -> Boolean.TRUE.equals(item.getConfirmado()))
                .filter(item -> !ClubMatchPolicy.applies(match) || Boolean.TRUE.equals(item.getPlayed()))
                .collect(Collectors.toList());
        if (players.isEmpty()) {
            throw new IllegalArgumentException("No hay jugadores confirmados en el partido");
        }
        return players;
    }

    private Map<UUID, Integer> validateClosePreviewRequest(Match match, MatchClosePreviewRequest request,
                                                           List<MatchPlayer> players) {
        Map<UUID, Integer> requestedGoals = request != null && request.getGoalsByPlayer() != null
                ? request.getGoalsByPlayer() : Map.of();
        if (ClubMatchPolicy.applies(match) && !players.stream().map(p -> p.getPlayer().getAtletaUuid())
                .collect(Collectors.toSet()).containsAll(requestedGoals.keySet())) {
            throw new IllegalArgumentException("Solo los participantes efectivos pueden recibir goles");
        }
        if (requestedGoals.values().stream().anyMatch(value -> value == null || value < 0)) {
            throw new IllegalArgumentException("Los goles por jugador no pueden ser negativos");
        }
        validateClosePreviewScore(request);
        return requestedGoals;
    }

    private void validateClosePreviewScore(MatchClosePreviewRequest request) {
        if (request != null && ((request.getFinalScoreLocal() != null && request.getFinalScoreLocal() < 0)
                || (request.getFinalScoreAway() != null && request.getFinalScoreAway() < 0))) {
            throw new IllegalArgumentException("El marcador final no puede contener valores negativos");
        }
    }

    private record ClosePreviewScore(int local, int away) { }

    private ClosePreviewScore resolveClosePreviewScore(MatchClosePreviewRequest request, List<MatchPlayer> players,
                                                        Map<UUID, Integer> requestedGoals, Map<UUID, Integer> persistedGoals) {
        int computedLocalGoals = 0;
        int computedAwayGoals = 0;
        for (MatchPlayer player : players) {
            int goals = closePreviewGoals(player, requestedGoals, persistedGoals);
            if (player.getTeamSide() == MatchTeamSide.VISITA) {
                computedAwayGoals += goals;
            } else {
                computedLocalGoals += goals;
            }
        }
        int finalScoreLocal = request != null && request.getFinalScoreLocal() != null
                ? request.getFinalScoreLocal() : computedLocalGoals;
        int finalScoreAway = request != null && request.getFinalScoreAway() != null
                ? request.getFinalScoreAway() : computedAwayGoals;
        validateClosePreviewConsistency(requestedGoals, finalScoreLocal, finalScoreAway, computedLocalGoals, computedAwayGoals);
        return new ClosePreviewScore(finalScoreLocal, finalScoreAway);
    }

    private void validateClosePreviewConsistency(Map<UUID, Integer> requestedGoals, int finalScoreLocal, int finalScoreAway,
                                                 int computedLocalGoals, int computedAwayGoals) {
        if (!requestedGoals.isEmpty()
                && (finalScoreLocal != computedLocalGoals || finalScoreAway != computedAwayGoals)) {
            throw new IllegalArgumentException("Los goles individuales deben coincidir con el marcador final");
        }
    }

    private int closePreviewGoals(MatchPlayer player, Map<UUID, Integer> requestedGoals, Map<UUID, Integer> persistedGoals) {
        UUID playerUuid = player.getPlayer().getAtletaUuid();
        return requestedGoals.getOrDefault(playerUuid, persistedGoals.getOrDefault(playerUuid, 0));
    }

    private MatchClosePreviewPlayerResponse closePreviewRow(MatchPlayer player, MatchClosePreviewResponse response,
            Map<UUID, Integer> requestedGoals, Map<UUID, Integer> persistedGoals, Map<UUID, BigDecimal> currentOvrByPlayer) {
        UUID playerUuid = player.getPlayer().getAtletaUuid();
        int goals = requestedGoals.getOrDefault(playerUuid, persistedGoals.getOrDefault(playerUuid, 0));
        MatchTeamSide side = player.getTeamSide() != null ? player.getTeamSide() : MatchTeamSide.LOCAL;
        int xp = MatchXpCalculator.calculate(player, goals, response.getFinalScoreLocal(), response.getFinalScoreAway(), side);
        BigDecimal currentOvr = currentOvrByPlayer.get(playerUuid);
        MatchClosePreviewPlayerResponse row = new MatchClosePreviewPlayerResponse();
        row.setPlayerUuid(playerUuid);
        row.setAlias(player.getPlayer() != null ? player.getPlayer().getAlias() : "Jugador");
        row.setPosition(player.getPosition() != null ? player.getPosition().getNombre() : "Sin posicion");
        row.setTeamSide(side);
        row.setGoals(goals);
        row.setEstimatedXp(xp);
        row.setCurrentHybridOvr(currentOvr);
        return row;
    }

    /**
     * Registra un evento durante un partido (gol o asistencia).
     * Requisitos: 8.1, 8.2, 8.3, 8.4, 8.5
     */
    public MatchEventResponse registerEvent(CreateMatchEventRequest request) {
        // Serialize event registration with confirmation and finalization.
        Match match = matchRepository.findByIdForUpdate(request.getMatchId())
                .orElseThrow(() -> new IllegalArgumentException("Partido no encontrado: " + request.getMatchId()));
        ClubMatchPolicy.lockClubs(match, teamRepository);
        validateMatchIniciado(match);
        validateDataCaptureWindow(match);

        // Buscar el jugador que realiza el evento (Requisito 8.1)
        PlayerProfile player = playerProfileRepository.findById(request.getPlayerUuid())
                .orElseThrow(() -> new IllegalArgumentException("Jugador no encontrado: " + request.getPlayerUuid()));

        // Buscar el equipo
        Team team = teamRepository.findById(request.getTeamId())
                .orElseThrow(() -> new IllegalArgumentException("Equipo no encontrado: " + request.getTeamId()));

        MatchPlayer scorerParticipation = matchPlayerRepository.findByMatchAndPlayer(match, player)
                .orElseThrow(() -> new IllegalArgumentException("El jugador no participa en este partido"));
        if (!Boolean.TRUE.equals(scorerParticipation.getConfirmado())) {
            throw new IllegalArgumentException("No se pueden registrar eventos para jugadores no confirmados");
        }
        ClubMatchPolicy.validateEventPlayer(match, scorerParticipation);
        if (scorerParticipation.getTeam() == null
                || scorerParticipation.getTeam().getId() == null
                || !scorerParticipation.getTeam().getId().equals(team.getId())) {
            throw new IllegalArgumentException("El equipo del evento no coincide con el equipo del jugador");
        }

        // Crear el evento (Requisito 8.3) - registeredBy serÃƒÆ’Ã†â€™Ãƒâ€šÃ‚Â¡ el mismo player por ahora
        UUID registeredByUuid = request.getRegisteredByUuid() != null
                ? request.getRegisteredByUuid()
                : request.getPlayerUuid();
        validateResponsibleActor(match, registeredByUuid);
        PlayerProfile registeredBy = playerProfileRepository.findById(registeredByUuid)
                .orElseThrow(() -> new IllegalArgumentException("Usuario responsable no encontrado: " + registeredByUuid));

        MatchEvent event = new MatchEvent(match, request.getEventType(), player, team, registeredBy);

        // Agregar asistente si es un gol y se especifica (Requisito 8.3)
        if (request.getEventType() == EventType.GOL && request.getAssistPlayerUuid() != null) {
            if (ClubMatchPolicy.applies(match) && request.getPlayerUuid().equals(request.getAssistPlayerUuid())) {
                throw new IllegalArgumentException("El goleador no puede ser su propio asistente");
            }
            PlayerProfile assistPlayer = playerProfileRepository.findById(request.getAssistPlayerUuid())
                    .orElseThrow(() -> new IllegalArgumentException("Jugador asistente no encontrado: " + request.getAssistPlayerUuid()));
            MatchPlayer assistParticipation = matchPlayerRepository.findByMatchAndPlayer(match, assistPlayer)
                    .orElseThrow(() -> new IllegalArgumentException("El asistente no participa en este partido"));
            if (!Boolean.TRUE.equals(assistParticipation.getConfirmado())) {
                throw new IllegalArgumentException("No se pueden asignar asistencias a jugadores no confirmados");
            }
            ClubMatchPolicy.validateEventPlayer(match, assistParticipation);
            if (assistParticipation.getTeam() == null
                    || assistParticipation.getTeam().getId() == null
                    || !assistParticipation.getTeam().getId().equals(team.getId())) {
                throw new IllegalArgumentException("El asistente debe pertenecer al mismo equipo del goleador");
            }
            event.setAssistPlayer(assistPlayer);
        }

        // En flujo de cierre centralizado (creador/capitan), dejamos el evento cerrado de inmediato
        // para evitar bloqueo por eventos pendientes al finalizar el partido.
        if (ClubMatchPolicy.applies(match)) {
            MatchTeamSide actorSide = ClubMatchPolicy.requireCaptain(match, registeredByUuid, teamMemberRepository);
            if (actorSide == MatchTeamSide.LOCAL) event.confirmByHome();
            else event.confirmByAway();
        } else {
            event.confirmByHome();
            event.confirmByAway();
        }

        event = matchEventRepository.save(event);
        ClubMatchPolicy.invalidateResultConfirmation(match);

        if (event.isGol() && event.isFullyConfirmed()) {
            matchPendingEventClosureService.applyGoalToTeamScore(event);
        }
        return matchResponseMapper.toMatchEventResponse(event);
    }

    /**
     * Confirma un evento por parte de un equipo (local o visitante).
     * Requisito 8.2
     */
    public void rejectPendingClubEvent(Long eventId, UUID actorUuid) {
        Long matchId = matchEventRepository.findMatchIdByEventId(eventId)
                .orElseThrow(() -> new IllegalArgumentException("Evento no encontrado"));
        Match match = matchRepository.findByIdForUpdate(matchId)
                .orElseThrow(() -> new IllegalArgumentException("Partido no encontrado"));
        if (!ClubMatchPolicy.applies(match)) {
            throw new AccessDeniedException("Solo se pueden retirar eventos pendientes en desafios entre clubes");
        }
        ClubMatchPolicy.lockClubs(match, teamRepository);
        ClubMatchPolicy.requireCaptain(match, actorUuid, teamMemberRepository);
        validateMatchIniciado(match);
        validateDataCaptureWindow(match);
        MatchEvent event = matchEventRepository.findById(eventId)
                .orElseThrow(() -> new IllegalArgumentException("Evento no encontrado"));
        if (event.isFullyConfirmed()) {
            throw new IllegalArgumentException("Un evento validado por ambos capitanes no se puede retirar");
        }
        matchEventRepository.delete(event);
        matchEventRepository.flush();
        ClubMatchPolicy.invalidateResultConfirmation(match);
    }

    public MatchEventResponse confirmEvent(Long eventId, UUID confirmingPlayerUuid, Boolean isLocalTeam) {
        // Read the scalar ID first: do not cache the event before acquiring the match lock.
        Long matchId = matchEventRepository.findMatchIdByEventId(eventId)
                .orElseThrow(() -> new IllegalArgumentException("Evento no encontrado: " + eventId));
        Match match = matchRepository.findByIdForUpdate(matchId)
                .orElseThrow(() -> new IllegalArgumentException("Partido no encontrado: " + matchId));
        ClubMatchPolicy.lockClubs(match, teamRepository);
        validateMatchIniciado(match);
        validateDataCaptureWindow(match);
        MatchEvent event = matchEventRepository.findById(eventId)
                .orElseThrow(() -> new IllegalArgumentException("Evento no encontrado: " + eventId));

        PlayerProfile confirmingPlayer = playerProfileRepository.findById(confirmingPlayerUuid)
                .orElseThrow(() -> new IllegalArgumentException("Jugador confirmador no encontrado: " + confirmingPlayerUuid));

        // Verificar que el jugador participe en el partido
        if (ClubMatchPolicy.applies(match)) {
            MatchTeamSide actorSide = ClubMatchPolicy.requireCaptain(match, confirmingPlayerUuid, teamMemberRepository);
            if (!Objects.equals(isLocalTeam, actorSide == MatchTeamSide.LOCAL)) {
                throw new AccessDeniedException("Solo puedes confirmar eventos por tu propio club");
            }
        } else {
            if (!matchPlayerRepository.existsByMatchAndPlayer(event.getMatch(), confirmingPlayer)) {
                throw new IllegalArgumentException("El jugador no participa en este partido");
            }
            validateResponsibleActor(event.getMatch(), confirmingPlayerUuid);
        }

        // Retrying a confirmation must not write the same goal a second time.
        if ((isLocalTeam && Boolean.TRUE.equals(event.getConfirmedByHome()))
                || (!isLocalTeam && Boolean.TRUE.equals(event.getConfirmedByAway()))) {
            return matchResponseMapper.toMatchEventResponse(event);
        }
        boolean wasFullyConfirmed = event.isFullyConfirmed();

        // Confirmar segÃƒÆ’Ã†â€™Ãƒâ€šÃ‚Âºn el equipo
        if (isLocalTeam) {
            event.confirmByHome();
        } else {
            event.confirmByAway();
        }

        event = matchEventRepository.save(event);
        ClubMatchPolicy.invalidateResultConfirmation(match);

        // Si estÃƒÆ’Ã†â€™Ãƒâ€šÃ‚Â¡ completamente confirmado, actualizar estadÃƒÆ’Ã†â€™Ãƒâ€šÃ‚Â­sticas (Requisito 8.5)
        if (!wasFullyConfirmed && event.isFullyConfirmed() && event.isGol()) {
            matchPendingEventClosureService.applyGoalToTeamScore(event);
        }

        return matchResponseMapper.toMatchEventResponse(event);
    }

    /**
     * Cambia el estado de un partido.
     * Cuando un partido se marca como FINALIZADO, se actualizan automÃƒÆ’Ã†â€™Ãƒâ€šÃ‚Â¡ticamente las calificaciones de los jugadores.
     * Requisito 6.5, 9.3
     */
    public MatchResponse changeMatchStatus(Long matchId, MatchStatus newStatus) {
        return changeMatchStatus(matchId, newStatus, null);
    }

    public MatchResponse changeMatchStatus(Long matchId, MatchStatus newStatus, UUID actorUuid) {
        Match loaded = (newStatus == MatchStatus.FINALIZADO
                ? matchRepository.findByIdForUpdate(matchId) : matchRepository.findById(matchId))
                .orElseThrow(() -> new IllegalArgumentException("Partido no encontrado: " + matchId));
        Match match = newStatus != MatchStatus.FINALIZADO && ClubMatchPolicy.applies(loaded)
                ? matchRepository.findByIdForUpdate(matchId).orElseThrow(() -> new IllegalArgumentException("Partido no encontrado"))
                : loaded;

        ClubMatchPolicy.lockClubs(match, teamRepository);
        // Validar transiciones de estado
        matchStatusPolicy.validateTransition(match.getEstado(), newStatus);

        // All externally requested state changes require a responsible actor.
        UUID effectiveActorUuid = actorUuid != null ? actorUuid
                : (match.getCreador() == null ? null : match.getCreador().getAtletaUuid());
        validateResponsibleActor(match, effectiveActorUuid);

        if (newStatus == MatchStatus.INICIADO && (match.getMatchTeams() == null || match.getMatchTeams().isEmpty())) {
            throw new IllegalArgumentException("El partido debe tener al menos 1 equipo para iniciar");
        }

        if (newStatus == MatchStatus.INICIADO) {
            List<MatchPlayer> players = matchPlayerRepository.findByMatch(match);
            if (ClubMatchPolicy.applies(match) && (match.getFechaHoraProgramada().isAfter(LocalDateTime.now())
                    || !ClubMatchPolicy.canStart(match, players, matchRosterPolicy.playersPerTeamByModality(match.getModalidad()))
                    || !ClubMatchPolicy.startersStillActive(players, teamMemberRepository))) {
                throw new IllegalArgumentException("Debe llegar la hora programada y ambos capitanes aceptar y definir titulares");
            }
            if (!matchRosterPolicy.hasMinimumConfirmedPlayers(match, players)) {
                throw new IllegalArgumentException("No se puede iniciar: faltan jugadores confirmados para la modalidad");
            }
            if (match.getMatchType() == MatchType.INTERNAL) {
                var confirmed = players.stream().filter(player -> Boolean.TRUE.equals(player.getConfirmado())).toList();
                if (confirmed.stream().anyMatch(player -> player.getTeamSide() == null)
                        || confirmed.stream().map(MatchPlayer::getTeamSide).distinct().count() < 2) {
                    throw new IllegalArgumentException("Debes asignar a todos los confirmados entre local y visita antes de iniciar");
                }
            }
            matchStatusPolicy.markStarted(match, LocalDateTime.now());
        }

        if (newStatus == MatchStatus.FINALIZADO) {
            validateMatchIniciado(match);
            matchStatusPolicy.validateCloseWindow(match, LocalDateTime.now());
            matchPostMatchRatingService.validateFriendlyMatchTeamCount(match);
            if (ClubMatchPolicy.applies(match) && !ClubMatchPolicy.canClose(match, matchPlayerRepository.findByMatch(match),
                    matchRosterPolicy.playersPerTeamByModality(match.getModalidad()))) {
                throw new IllegalArgumentException("Ambos capitanes deben confirmar los participantes efectivos");
            }
            if (ClubMatchPolicy.applies(match) && (!match.isHomeResultConfirmed() || !match.isAwayResultConfirmed())) {
                throw new IllegalArgumentException("Ambos capitanes deben confirmar el marcador definitivo");
            }
            if (!matchRosterPolicy.hasMinimumConfirmedPlayers(match, matchPlayerRepository.findByMatch(match))) {
                match.setEstado(MatchStatus.INVALIDO);
                match.setValidationStatus(MatchValidationStatus.INVALID_CONFIRMATION_THRESHOLD);
                match.setValidationReason("Partido invalidado: no se alcanzo el minimo de confirmados");
                match = matchRepository.save(match);
                return matchResponseMapper.toMatchResponse(match);
            }
            matchPendingEventClosureService.closePendingEventsForFinalization(match);
            matchFinalScoreService.applyFinalScoreSnapshot(match);
            matchPlayerHistoryService.persistForFinalization(match);
            match.setFinalizedAt(LocalDateTime.now());
            match.setValidationStatus(MatchValidationStatus.VALID);
            match.setValidationReason(null);
        }

        if (newStatus == MatchStatus.INVALIDO) {
            matchStatusPolicy.markManualInvalid(match);
        }

        match.setEstado(newStatus);

        match = matchRepository.save(match);

        // Actualizar calificaciones automÃƒÆ’Ã†â€™Ãƒâ€šÃ‚Â¡ticamente cuando el partido finaliza (Requisito 9.3)
        if (newStatus == MatchStatus.FINALIZADO) {
            matchPostMatchRatingService.updatePlayerRatingsAfterMatch(match);
            logger.info("Calificaciones actualizadas automaticamente para el partido {}", matchId);
        }

        return matchResponseMapper.toMatchResponse(match);
    }

    /**
     * Obtiene un partido por su ID con toda la informaciÃƒÆ’Ã†â€™Ãƒâ€šÃ‚Â³n.
     */
    @Transactional
    public MatchResponse getMatchById(Long matchId) {
        return matchQueryService.getMatchById(matchId);
    }

    /**
     * Obtiene todos los partidos.
     */
    @Transactional
    public List<MatchResponse> getAllMatches() {
        return matchQueryService.getAllMatches();
    }

    /**
     * Obtiene prÃƒÆ’Ã†â€™Ãƒâ€šÃ‚Â³ximos partidos.
     */
    @Transactional
    public List<MatchResponse> getUpcomingMatches() {
        return matchQueryService.getUpcomingMatches();
    }

    /**
     * Obtiene partidos donde participa un jugador.
     */
    @Transactional
    public List<MatchResponse> getMatchesByPlayer(UUID playerUuid) {
        return matchQueryService.getMatchesByPlayer(playerUuid);
    }

    /**
     * Obtiene partidos donde el usuario participa o es creador.
     */
    @Transactional
    public List<MatchResponse> getMatchesByPlayerOrCreator(UUID playerUuid) {
        return matchQueryService.getMatchesByPlayerOrCreator(playerUuid);
    }

    @Transactional(readOnly = true)
    public void requireLiveStreamAccess(Long matchId, UUID viewerUuid) {
        Match match = matchRepository.findById(matchId)
                .orElseThrow(() -> new IllegalArgumentException("Partido no encontrado: " + matchId));
        boolean isCreator = match.getCreador() != null
                && match.getCreador().getAtletaUuid().equals(viewerUuid);
        if (ClubMatchPolicy.applies(match) && ClubMatchPolicy.captainSide(match, viewerUuid, teamMemberRepository) != null) return;
        boolean isParticipant = matchPlayerRepository
                .findByMatchAndPlayerAtletaUuid(match, viewerUuid)
                .isPresent();
        if (!isCreator && !isParticipant) {
            throw new AccessDeniedException("El stream es visible solo para participantes del partido");
        }
    }

    /**
     * Obtiene partidos donde participa un equipo.
     */
    @Transactional
    public List<MatchResponse> getMatchesByTeam(Long teamId) {
        return matchQueryService.getMatchesByTeam(teamId);
    }

    /**
     * Obtiene eventos de un partido.
     */
    @Transactional(readOnly = true)
    public List<MatchEventResponse> getMatchEvents(Long matchId) {
        return matchQueryService.getMatchEvents(matchId);
    }

    // MÃƒÆ’Ã†â€™Ãƒâ€šÃ‚Â©todos privados de utilidad

    private Map<UUID, Integer> buildPersistedGoalsMap(Match match) {
        Map<UUID, Integer> goalsByPlayer = new HashMap<>();
        List<MatchEvent> events = matchEventRepository.findByMatchOrderByCreatedAt(match);
        for (MatchEvent event : events) {
            if (event.getTipoEvento() != EventType.GOL || event.getPlayer() == null || !event.isFullyConfirmed()) {
                continue;
            }
            UUID playerUuid = event.getPlayer().getAtletaUuid();
            goalsByPlayer.merge(playerUuid, 1, Integer::sum);
        }
        return goalsByPlayer;
    }

    private void validateMatchIniciado(Match match) {
        if (match.getEstado() != MatchStatus.INICIADO) {
            throw new IllegalArgumentException("Solo se pueden registrar/confirmar eventos con el partido INICIADO");
        }
    }

    private void validateClosePreviewState(Match match) {
        if (match.getEstado() == MatchStatus.FINALIZADO) {
            throw new IllegalStateException("El partido ya fue finalizado y no requiere un nuevo cierre");
        }
        if (match.getEstado() == MatchStatus.INVALIDO) {
            String reason = match.getValidationReason();
            throw new IllegalStateException(reason != null && !reason.isBlank()
                    ? reason
                    : "El partido fue invalidado y no puede cerrarse");
        }
        if (match.getEstado() != MatchStatus.CREADO && match.getEstado() != MatchStatus.INICIADO) {
            throw new IllegalStateException("El partido no se encuentra disponible para cierre");
        }
    }

    private void validateResponsibleActor(Match match, UUID actorUuid) {
        if (actorUuid == null) {
            throw new IllegalArgumentException("Se requiere usuario responsable");
        }

        if (ClubMatchPolicy.applies(match)) {
            ClubMatchPolicy.requireCaptain(match, actorUuid, teamMemberRepository);
            return;
        }
        if (match.getCreador() != null && actorUuid.equals(match.getCreador().getAtletaUuid())) {
            return;
        }

        List<MatchPlayer> captains = matchPlayerRepository.findCaptainsByMatch(match);
        boolean isCaptain = captains.stream()
                .anyMatch(mp -> mp.getPlayer() != null && actorUuid.equals(mp.getPlayer().getAtletaUuid()));
        if (!isCaptain) {
            throw new IllegalArgumentException("Solo el creador o capitanes pueden registrar/confirmar/finalizar");
        }
    }

    private void validateDataCaptureWindow(Match match) {
        if (match.getStartedAt() == null) {
            throw new IllegalArgumentException("El partido aun no tiene hora de inicio registrada");
        }

        LocalDateTime deadline = match.getStartedAt().plusHours(DATA_CAPTURE_WINDOW_HOURS);
        if (LocalDateTime.now().isAfter(deadline)) {
            throw new IllegalArgumentException("Se supero la ventana de 3 horas para cargar/cerrar datos");
        }
    }

    private void validateAllEventsClosed(Match match) {
        List<MatchEvent> pendingEvents = matchEventRepository.findPendingEventsByMatch(match);
        if (!pendingEvents.isEmpty()) {
            throw new IllegalArgumentException("No se puede finalizar: hay eventos pendientes de confirmacion");
        }
    }

    // MÃƒÆ’Ã†â€™Ãƒâ€šÃ‚Â©todos de conversiÃƒÆ’Ã†â€™Ãƒâ€šÃ‚Â³n

    private void ensureCreatorParticipation(Match match, Team preferredTeam) {
        if (match == null || match.getCreador() == null) {
            return;
        }

        if (matchPlayerRepository.existsByMatchAndPlayer(match, match.getCreador())) {
            return;
        }

        Team team = preferredTeam != null ? preferredTeam : resolveDefaultTeamForCreator(match);
        if (team == null) {
            return;
        }

        Position position = resolveDefaultPositionForPlayer(match.getCreador());
        if (position == null) {
            throw new IllegalStateException("No se pudo resolver una posicion para el creador del partido");
        }

        MatchPlayer creatorParticipation = new MatchPlayer(match, team, match.getCreador(), position, PlayerRole.CAPITAN);
        creatorParticipation.setConfirmado(true);
        if (match.getMatchType() != MatchType.INTERNAL) {
            // The associated team was already loaded (or just appended in addTeamToMatch).
            // Reuse it instead of querying local/visitor again.
            match.getMatchTeams().stream()
                    .filter(assigned -> assigned.getTeam() != null && team.getId().equals(assigned.getTeam().getId()))
                    .findFirst().ifPresent(assigned -> creatorParticipation.setTeamSide(Boolean.TRUE.equals(assigned.getEsLocal())
                            ? MatchTeamSide.LOCAL : MatchTeamSide.VISITA));
        }
        matchPlayerRepository.save(creatorParticipation);
    }

    private Team resolveDefaultTeamForCreator(Match match) {
        return LegacyMatchAssignments.defaultTeam(match, matchTeamRepository);
    }

    private Position resolveDefaultPositionForPlayer(PlayerProfile player) {
        return LegacyMatchAssignments.defaultPosition(player, playerPositionRepository, positionRepository);
    }

    private MatchTeamSide resolveTeamSide(Match match, Team team) {
        return LegacyMatchAssignments.teamSide(match, team, matchTeamRepository);
    }

}

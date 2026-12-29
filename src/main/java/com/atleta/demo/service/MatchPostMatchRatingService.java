package com.atleta.demo.service;

import com.atleta.demo.dto.request.PlayerPerformanceDto;
import com.atleta.demo.entity.Match;
import com.atleta.demo.entity.MatchEvent;
import com.atleta.demo.entity.MatchPlayer;
import com.atleta.demo.entity.MatchTeam;
import com.atleta.demo.entity.Position;
import com.atleta.demo.entity.Team;
import com.atleta.demo.enums.EventType;
import com.atleta.demo.enums.MatchResultType;
import com.atleta.demo.enums.MatchType;
import com.atleta.demo.enums.MatchTeamSide;
import com.atleta.demo.enums.PriorityLevel;
import com.atleta.demo.enums.RoleType;
import com.atleta.demo.repository.MatchEventRepository;
import com.atleta.demo.repository.MatchPlayerRepository;
import com.atleta.demo.repository.MatchTeamRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class MatchPostMatchRatingService {

    private static final Logger logger = LoggerFactory.getLogger(MatchPostMatchRatingService.class);

    private final MatchTeamRepository matchTeamRepository;
    private final MatchPlayerRepository matchPlayerRepository;
    private final MatchEventRepository matchEventRepository;
    private final RatingService ratingService;

    public MatchPostMatchRatingService(MatchTeamRepository matchTeamRepository,
                                       MatchPlayerRepository matchPlayerRepository,
                                       MatchEventRepository matchEventRepository,
                                       RatingService ratingService) {
        this.matchTeamRepository = matchTeamRepository;
        this.matchPlayerRepository = matchPlayerRepository;
        this.matchEventRepository = matchEventRepository;
        this.ratingService = ratingService;
    }

    public void validateFriendlyMatchTeamCount(Match match) {
        validateFriendlyMatchTeamCount(match, matchTeamRepository.findByMatch(match));
    }

    public void updatePlayerRatingsAfterMatch(Match match) {
        logger.debug("Iniciando actualizacion de calificaciones para el partido {}", match.getId());

        List<MatchTeam> matchTeams = matchTeamRepository.findByMatch(match);
        validateFriendlyMatchTeamCount(match, matchTeams);
        boolean internalMatch = match.getMatchType() == MatchType.INTERNAL;

        MatchResultType matchResult = internalMatch
                ? resultForScore(match.getFinalScoreLocal(), match.getFinalScoreAway())
                : determineMatchResult(matchTeams);
        logger.debug("Resultado del partido {}: {}", match.getId(), matchResult);

        List<MatchPlayer> matchPlayers = matchPlayerRepository.findByMatch(match);
        if (matchPlayers.isEmpty()) {
            if (match.isRotativeGoalkeeper()) {
                throw new IllegalStateException("Se requieren jugadores confirmados para calcular arquero rotativo");
            }
            logger.warn("No hay jugadores registrados en el partido {}", match.getId());
            return;
        }

        List<MatchEvent> matchEvents = matchEventRepository.findByMatchOrderByCreatedAt(match);
        List<PlayerPerformanceDto> performanceData = new ArrayList<>();

        for (MatchPlayer matchPlayer : matchPlayers) {
            PlayerPerformanceDto performance = preparePerformance(match, matchPlayer, matchEvents, matchTeams,
                    internalMatch, matchResult);
            if (performance == null) {
                continue;
            }
            performanceData.add(performance);

            logger.debug(
                    "Datos recopilados para jugador {}: {} goles, {} asistencias, MVP: {}",
                    performance.getPlayerProfileId(),
                    performance.getGoalsScored(),
                    performance.getAssistsMade(),
                    performance.getWasMvp()
            );
        }

        if (match.isRotativeGoalkeeper() && performanceData.isEmpty()) {
            throw new IllegalStateException("Se requieren jugadores confirmados para calcular arquero rotativo");
        }

        persistRatings(match, performanceData);
    }

    private void persistRatings(Match match, List<PlayerPerformanceDto> performanceData) {
        if (!performanceData.isEmpty()) {
            ratingService.updatePlayerRatings(match.getId(), performanceData);
            if (match.isRotativeGoalkeeper()) {
                ratingService.updateConfirmedRotativeGoalkeeperRatings(match, performanceData);
            }
            logger.info(
                    "Calificaciones actualizadas para {} jugadores del partido {}",
                    performanceData.size(),
                    match.getId()
            );
        }
    }

    private PlayerPerformanceDto preparePerformance(Match match, MatchPlayer matchPlayer,
                                                    List<MatchEvent> matchEvents, List<MatchTeam> matchTeams,
                                                    boolean internalMatch, MatchResultType matchResult) {
        if (!Boolean.TRUE.equals(matchPlayer.getConfirmado())
                || (ClubMatchPolicy.applies(match) && !Boolean.TRUE.equals(matchPlayer.getPlayed()))) {
            logger.debug("Saltando jugador {} - no confirmo participacion", matchPlayer.getPlayer().getAtletaUuid());
            return null;
        }
        if (internalMatch && matchPlayer.getTeamSide() == null) {
            throw new IllegalStateException("Jugador confirmado sin lado identificable en partido interno");
        }
        MatchResultType playerResult = internalMatch ? matchResult
                : resolveFriendlyPlayerResult(match, matchPlayer, matchTeams, matchResult);
        if (playerResult == null) {
            return null;
        }
        PlayerPerformanceDto performance = collectPlayerPerformance(matchPlayer, matchEvents, playerResult,
                matchTeams, ClubMatchPolicy.applies(match));
        if (internalMatch) {
            applyInternalResult(match, matchPlayer, matchResult, performance);
        }
        return performance;
    }

    private MatchResultType resolveFriendlyPlayerResult(Match match, MatchPlayer matchPlayer,
                                                       List<MatchTeam> matchTeams, MatchResultType matchResult) {
        Team playerTeam = matchPlayer.getTeam();
        MatchTeam assignedTeam = matchTeams.stream()
                .filter(team -> playerTeam != null && playerTeam.getId() != null
                        && team.getTeam() != null && playerTeam.getId().equals(team.getTeam().getId()))
                .findFirst().orElse(null);
        if (assignedTeam == null) {
            if (match.isRotativeGoalkeeper()) {
                throw new IllegalStateException("Jugador confirmado sin equipo valido para arquero rotativo");
            }
            logger.warn("Se omite rating de jugador {} en partido {}: equipo no asociado al partido",
                    matchPlayer.getPlayer().getAtletaUuid(), match.getId());
            return null;
        }
        MatchTeamSide assignedSide = validateAssignedSide(matchPlayer, assignedTeam);
        return assignedSide == MatchTeamSide.VISITA ? reverseResult(matchResult) : matchResult;
    }

    private MatchTeamSide validateAssignedSide(MatchPlayer matchPlayer, MatchTeam assignedTeam) {
        MatchTeamSide assignedSide = Boolean.TRUE.equals(assignedTeam.getEsLocal())
                ? MatchTeamSide.LOCAL : Boolean.FALSE.equals(assignedTeam.getEsLocal())
                ? MatchTeamSide.VISITA : null;
        if (assignedSide == null || (matchPlayer.getTeamSide() != null
                && matchPlayer.getTeamSide() != assignedSide)) {
            throw new IllegalStateException("Lado del jugador incompatible con su equipo en el partido");
        }
        return assignedSide;
    }

    private MatchResultType reverseResult(MatchResultType matchResult) {
        return matchResult == MatchResultType.GANADO ? MatchResultType.PERDIDO
                : matchResult == MatchResultType.PERDIDO ? MatchResultType.GANADO : MatchResultType.EMPATE;
    }

    private void applyInternalResult(Match match, MatchPlayer matchPlayer, MatchResultType matchResult,
                                     PlayerPerformanceDto performance) {
        boolean visiting = matchPlayer.getTeamSide() == MatchTeamSide.VISITA;
        performance.setMatchResult(visiting ? resultForScore(match.getFinalScoreAway(), match.getFinalScoreLocal())
                : matchResult);
        if (performance.getGoalsConceded() != null) {
            performance.setGoalsConceded(visiting ? match.getFinalScoreLocal() : match.getFinalScoreAway());
        }
    }

    private void validateFriendlyMatchTeamCount(Match match, List<MatchTeam> matchTeams) {
        if (match.getMatchType() != MatchType.INTERNAL && matchTeams.size() != 2) {
            if (match.isRotativeGoalkeeper()) {
                throw new IllegalStateException("Se requieren dos equipos para calcular arquero rotativo");
            }
            throw new IllegalArgumentException("Se requieren dos equipos para finalizar el partido y actualizar las calificaciones");
        }
    }

    private MatchResultType determineMatchResult(List<MatchTeam> matchTeams) {
        MatchTeam localTeam = matchTeams.stream()
                .filter(MatchTeam::getEsLocal)
                .findFirst()
                .orElse(null);

        MatchTeam visitingTeam = matchTeams.stream()
                .filter(mt -> !mt.getEsLocal())
                .findFirst()
                .orElse(null);

        if (localTeam == null || visitingTeam == null) {
            return MatchResultType.EMPATE;
        }

        int localGoals = localTeam.getGoles();
        int visitingGoals = visitingTeam.getGoles();

        return resultForScore(localGoals, visitingGoals);
    }

    private MatchResultType resultForScore(int localGoals, int visitingGoals) {
        if (localGoals > visitingGoals) {
            return MatchResultType.GANADO;
        }
        if (localGoals < visitingGoals) {
            return MatchResultType.PERDIDO;
        }
        return MatchResultType.EMPATE;
    }

    private PlayerPerformanceDto collectPlayerPerformance(MatchPlayer matchPlayer,
                                                          List<MatchEvent> matchEvents,
                                                          MatchResultType matchResult,
                                                          List<MatchTeam> matchTeams, boolean clubChallenge) {
        UUID playerUuid = matchPlayer.getPlayer().getAtletaUuid();

        int goalsScored = (int) matchEvents.stream()
                .filter(event -> event.getTipoEvento() == EventType.GOL)
                .filter(MatchEvent::isFullyConfirmed)
                .filter(event -> playerUuid.equals(event.getPlayer().getAtletaUuid()))
                .count();

        int assistsMade = (int) matchEvents.stream()
                .filter(event -> event.getTipoEvento() == EventType.GOL)
                .filter(MatchEvent::isFullyConfirmed)
                .filter(event -> event.getAssistPlayer() != null)
                .filter(event -> playerUuid.equals(event.getAssistPlayer().getAtletaUuid()))
                .count();

        boolean wasMvp = false;
        int playerContributions = goalsScored + assistsMade;
        // New club matches elect MVP only through eligible participant votes after finalization.
        // A scorer and assister can tie in contributions; do not fabricate two MVP ratings.
        if (!clubChallenge && playerContributions > 0) {
            wasMvp = isPlayerMvp(playerUuid, matchEvents);
        }

        RoleType roleType = mapPositionToRole(matchPlayer.getPosition());
        PriorityLevel priorityLevel = determinePriorityLevel();

        Integer goalsConceded = null;
        if (roleType == RoleType.DEFENSA || roleType == RoleType.ARQUERO) {
            goalsConceded = calculateGoalsConceded(matchPlayer, matchTeams);
        }

        return new PlayerPerformanceDto(
                playerUuid,
                roleType,
                priorityLevel,
                goalsScored,
                assistsMade,
                goalsConceded,
                wasMvp,
                matchResult
        );
    }

    private boolean isPlayerMvp(UUID playerUuid, List<MatchEvent> matchEvents) {
        Map<UUID, Integer> playerContributions = new HashMap<>();

        for (MatchEvent event : matchEvents) {
            if (event.getTipoEvento() == EventType.GOL && event.isFullyConfirmed()) {
                UUID goalScorer = event.getPlayer().getAtletaUuid();
                playerContributions.merge(goalScorer, 1, Integer::sum);

                if (event.getAssistPlayer() != null) {
                    UUID assistPlayer = event.getAssistPlayer().getAtletaUuid();
                    playerContributions.merge(assistPlayer, 1, Integer::sum);
                }
            }
        }

        int maxContributions = playerContributions.values().stream()
                .mapToInt(Integer::intValue)
                .max()
                .orElse(0);

        return maxContributions > 0
                && playerContributions.getOrDefault(playerUuid, 0) == maxContributions;
    }

    private RoleType mapPositionToRole(Position position) {
        if (position == null || position.getNombre() == null) {
            return RoleType.MEDIOCAMPO;
        }

        RoleType configuredRole = RatingService.mapPositionToRole(position.getNombre());
        if (configuredRole != null) {
            return configuredRole;
        }

        String positionName = position.getNombre().toLowerCase();

        if (positionName.contains("arquero") || positionName.contains("portero")) {
            return RoleType.ARQUERO;
        }
        if (positionName.contains("defensa") || positionName.contains("defensor")) {
            return RoleType.DEFENSA;
        }
        if (positionName.contains("delantero") || positionName.contains("atacante")) {
            return RoleType.ATAQUE;
        }
        return RoleType.MEDIOCAMPO;
    }

    private PriorityLevel determinePriorityLevel() {
        return PriorityLevel.PRINCIPAL;
    }

    private Integer calculateGoalsConceded(MatchPlayer matchPlayer, List<MatchTeam> matchTeams) {
        Team playerTeam = matchPlayer.getTeam();

        MatchTeam opposingTeam = matchTeams.stream()
                .filter(mt -> !mt.getTeam().getId().equals(playerTeam.getId()))
                .findFirst()
                .orElse(null);

        return opposingTeam != null ? opposingTeam.getGoles() : 0;
    }
}

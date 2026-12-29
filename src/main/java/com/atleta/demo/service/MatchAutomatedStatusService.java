package com.atleta.demo.service;

import com.atleta.demo.entity.Match;
import com.atleta.demo.entity.MatchPlayer;
import com.atleta.demo.entity.MatchTeam;
import com.atleta.demo.enums.MatchStatus;
import com.atleta.demo.enums.MatchValidationStatus;
import com.atleta.demo.repository.MatchPlayerRepository;
import com.atleta.demo.repository.MatchRepository;
import com.atleta.demo.repository.MatchTeamRepository;
import com.atleta.demo.repository.TeamMemberRepository;
import com.atleta.demo.repository.TeamRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

@Service
public class MatchAutomatedStatusService {

    private static final Logger logger = LoggerFactory.getLogger(MatchAutomatedStatusService.class);
    private static final long DATA_CAPTURE_WINDOW_HOURS = 3;
    private static final long MATCH_PLAY_WINDOW_HOURS = 1;

    private final MatchRepository matchRepository;
    private final MatchTeamRepository matchTeamRepository;
    private final MatchPlayerRepository matchPlayerRepository;
    private final MatchPlayerHistoryService matchPlayerHistoryService;
    private final MatchRosterPolicy matchRosterPolicy;
    // Only required for new club challenges; legacy callers/tests keep their original dependency contract.
    @Autowired
    private TeamMemberRepository teamMembers;
    @Autowired
    private TeamRepository teams;

    public MatchAutomatedStatusService(MatchRepository matchRepository,
                                       MatchTeamRepository matchTeamRepository,
                                       MatchPlayerRepository matchPlayerRepository,
                                       MatchPlayerHistoryService matchPlayerHistoryService,
                                       MatchRosterPolicy matchRosterPolicy) {
        this.matchRepository = matchRepository;
        this.matchTeamRepository = matchTeamRepository;
        this.matchPlayerRepository = matchPlayerRepository;
        this.matchPlayerHistoryService = matchPlayerHistoryService;
        this.matchRosterPolicy = matchRosterPolicy;
    }

    @Transactional
    public void refreshAutomatedMatchStates() {
        autoStartReadyMatches();
        autoInvalidateExpiredMatches();
    }

    @Transactional
    void autoStartReadyMatches() {
        LocalDateTime now = LocalDateTime.now();
        List<Match> readyMatches = matchRepository.findCreatedMatchesReadyToStart(now);
        if (readyMatches.isEmpty()) {
            return;
        }

        List<Match> toStart = new ArrayList<>();
        for (Match candidate : readyMatches) {
            Match match = ClubMatchPolicy.applies(candidate)
                    ? matchRepository.findByIdForUpdate(candidate.getId()).orElse(null) : candidate;
            if (match == null) continue;
            if (ClubMatchPolicy.applies(match)) {
                try { ClubMatchPolicy.lockClubs(match, teams); }
                catch (IllegalArgumentException unavailableClub) { continue; }
            }
            if (match.getEstado() != MatchStatus.CREADO || !canAutoStart(match, now)) {
                continue;
            }

            match.setEstado(MatchStatus.INICIADO);
            if (match.getStartedAt() == null) {
                LocalDateTime scheduledAt = match.getFechaHoraProgramada();
                match.setStartedAt(scheduledAt != null ? scheduledAt : now);
            }
            match.setValidationStatus(MatchValidationStatus.PENDING);
            match.setValidationReason(null);
            toStart.add(match);
        }

        if (!toStart.isEmpty()) {
            matchRepository.saveAll(toStart);
            logger.info("Partidos iniciados automaticamente por hora/cupo completo: {}", toStart.size());
        }
    }

    @Transactional
    void autoInvalidateExpiredMatches() {
        LocalDateTime now = LocalDateTime.now();
        LocalDateTime createdCutoff = now.minusHours(MATCH_PLAY_WINDOW_HOURS);
        LocalDateTime startedCutoff = now.minusHours(DATA_CAPTURE_WINDOW_HOURS);

        List<Match> expiredCreated = matchRepository.findExpiredCreatedMatches(createdCutoff);
        List<Match> expiredStarted = matchRepository.findExpiredStartedMatches(startedCutoff);
        List<Match> finalized = matchRepository.findFinalizedWithoutHistory();
        if (expiredCreated.isEmpty() && expiredStarted.isEmpty() && finalized.isEmpty()) {
            return;
        }

        int invalidated = invalidateExpired(expiredCreated, MatchStatus.CREADO,
                "Partido vencido automaticamente por no iniciar a tiempo");
        invalidated += invalidateExpired(expiredStarted, MatchStatus.INICIADO,
                "Partido vencido automaticamente por no cerrarse en la ventana permitida");
        invalidated += invalidateInconsistentFinalized(finalized);

        if (invalidated > 0) {
            List<Match> toSave = new ArrayList<>(expiredCreated.size() + expiredStarted.size() + finalized.size());
            toSave.addAll(expiredCreated);
            toSave.addAll(expiredStarted);
            toSave.addAll(finalized);
            matchRepository.saveAll(toSave);
            logger.info("Partidos invalidados automaticamente por tiempo: {}", invalidated);
        }
    }

    private int invalidateExpired(List<Match> candidates, MatchStatus expectedState, String reason) {
        int invalidated = 0;
        for (Match match : candidates) {
            if (match.getEstado() != expectedState) {
                continue;
            }
            markInvalid(match, MatchValidationStatus.INVALID_TIME_WINDOW, reason);
            invalidated += 1;
        }
        return invalidated;
    }

    private int invalidateInconsistentFinalized(List<Match> candidates) {
        int invalidated = 0;
        for (Match match : candidates) {
            // The NOT EXISTS query is only a candidate filter. History may appear after it.
            if (match.getEstado() != MatchStatus.FINALIZADO
                    || hasMinimumConfirmedPlayers(match)
                    || matchPlayerHistoryService.hasHistoryRows(match)) {
                continue;
            }
            markInvalid(match, MatchValidationStatus.INVALID_CONFIRMATION_THRESHOLD,
                    "Partido invalidado automaticamente por cierre inconsistente sin minimo de confirmados");
            invalidated += 1;
        }
        return invalidated;
    }

    private void markInvalid(Match match, MatchValidationStatus validation, String reason) {
        match.setEstado(MatchStatus.INVALIDO);
        match.setValidationStatus(validation);
        match.setValidationReason(reason);
    }

    private boolean canAutoStart(Match match, LocalDateTime now) {
        if (match == null || match.getEstado() != MatchStatus.CREADO) {
            return false;
        }

        if (match.getFechaHoraProgramada() == null || match.getFechaHoraProgramada().isAfter(now)) {
            return false;
        }

        List<MatchTeam> teams = matchTeamRepository.findByMatch(match);
        if (teams.isEmpty()) {
            return false;
        }

        if (ClubMatchPolicy.applies(match)) {
            List<MatchPlayer> players = matchPlayerRepository.findByMatch(match);
            return ClubMatchPolicy.canStart(match, players, matchRosterPolicy.playersPerTeamByModality(match.getModalidad()))
                    && ClubMatchPolicy.startersStillActive(players, teamMembers);
        }
        return hasMinimumConfirmedPlayers(match);
    }

    private boolean hasMinimumConfirmedPlayers(Match match) {
        List<MatchPlayer> players = matchPlayerRepository.findByMatch(match);
        return matchRosterPolicy.hasMinimumConfirmedPlayers(match, players);
    }
}

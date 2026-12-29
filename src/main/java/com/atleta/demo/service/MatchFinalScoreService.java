package com.atleta.demo.service;

import com.atleta.demo.entity.Match;
import com.atleta.demo.entity.MatchEvent;
import com.atleta.demo.entity.MatchPlayer;
import com.atleta.demo.entity.MatchTeam;
import com.atleta.demo.entity.Team;
import com.atleta.demo.enums.EventType;
import com.atleta.demo.enums.MatchTeamSide;
import com.atleta.demo.enums.MatchType;
import com.atleta.demo.repository.MatchEventRepository;
import com.atleta.demo.repository.MatchPlayerRepository;
import com.atleta.demo.repository.MatchTeamRepository;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.stream.Collectors;

@Service
public class MatchFinalScoreService {

    private final MatchEventRepository matchEventRepository;
    private final MatchPlayerRepository matchPlayerRepository;
    private final MatchTeamRepository matchTeamRepository;

    public MatchFinalScoreService(
            MatchEventRepository matchEventRepository,
            MatchPlayerRepository matchPlayerRepository,
            MatchTeamRepository matchTeamRepository
    ) {
        this.matchEventRepository = matchEventRepository;
        this.matchPlayerRepository = matchPlayerRepository;
        this.matchTeamRepository = matchTeamRepository;
    }

    public void applyFinalScoreSnapshot(Match match) {
        FinalGoals goals = countConfirmedGoals(match);
        saveTeamScores(match, goals);
        match.setFinalScoreLocal(goals.local());
        match.setFinalScoreAway(goals.away());
    }

    private FinalGoals countConfirmedGoals(Match match) {
        int localGoals = 0;
        int awayGoals = 0;
        for (MatchEvent event : matchEventRepository.findByMatchOrderByCreatedAt(match)) {
            if (event.getTipoEvento() != EventType.GOL || event.getPlayer() == null || !event.isFullyConfirmed()) {
                continue;
            }
            MatchTeamSide eventSide = resolveEventTeamSide(match, event);
            if (eventSide == MatchTeamSide.VISITA) {
                awayGoals += 1;
            } else if (eventSide == MatchTeamSide.LOCAL) {
                localGoals += 1;
            } else {
                throw new IllegalArgumentException("No se puede cerrar el partido: gol confirmado sin lado identificable");
            }
        }
        return new FinalGoals(localGoals, awayGoals);
    }

    private void saveTeamScores(Match match, FinalGoals goals) {
        List<MatchTeam> teams = matchTeamRepository.findByMatch(match);
        MatchTeam localTeam = teams.stream().filter(MatchTeam::getEsLocal).findFirst().orElse(null);
        MatchTeam awayTeam = teams.stream().filter(team -> !team.getEsLocal()).findFirst().orElse(null);
        if (localTeam != null) {
            localTeam.setGoles(goals.local());
        }
        if (awayTeam != null) {
            awayTeam.setGoles(goals.away());
        }
        if (localTeam != null || awayTeam != null) {
            matchTeamRepository.saveAll(
                    teams.stream().filter(team -> team == localTeam || team == awayTeam)
                            .collect(Collectors.toList()));
        }
    }

    private record FinalGoals(int local, int away) {}

    private MatchTeamSide resolveEventTeamSide(Match match, MatchEvent event) {
        if (event == null || event.getPlayer() == null) {
            return null;
        }
        MatchPlayer matchPlayer = matchPlayerRepository.findByMatchAndPlayer(match, event.getPlayer()).orElse(null);
        if (matchPlayer != null && matchPlayer.getTeamSide() != null) {
            return matchPlayer.getTeamSide();
        }
        // An internal match may use one club for both sides; only an explicit side is authoritative.
        if (match.getMatchType() == MatchType.INTERNAL) {
            return null;
        }
        MatchTeamSide playerSide = resolveParticipantTeamSide(match, matchPlayer);
        return playerSide != null ? playerSide : resolveEventTeamFallback(match, event);
    }

    private MatchTeamSide resolveParticipantTeamSide(Match match, MatchPlayer participant) {
        return participant != null && participant.getTeam() != null
                ? resolveTeamSide(match, participant.getTeam()) : null;
    }

    private MatchTeamSide resolveEventTeamFallback(Match match, MatchEvent event) {
        return event.getTeam() != null ? resolveTeamSide(match, event.getTeam()) : null;
    }

    private MatchTeamSide resolveTeamSide(Match match, Team team) {
        return LegacyMatchAssignments.teamSide(match, team, matchTeamRepository);
    }
}

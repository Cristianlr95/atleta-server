package com.atleta.demo.service;

import com.atleta.demo.entity.Match;
import com.atleta.demo.entity.MatchEvent;
import com.atleta.demo.entity.MatchPlayer;
import com.atleta.demo.entity.MatchTeam;
import com.atleta.demo.entity.PlayerHistory;
import com.atleta.demo.entity.PlayerPosition;
import com.atleta.demo.entity.PlayerProfile;
import com.atleta.demo.entity.Position;
import com.atleta.demo.entity.Team;
import com.atleta.demo.enums.EventType;
import com.atleta.demo.enums.MatchResult;
import com.atleta.demo.enums.MatchTeamSide;
import com.atleta.demo.enums.MatchType;
import com.atleta.demo.enums.PlayerRole;
import com.atleta.demo.repository.MatchEventRepository;
import com.atleta.demo.repository.MatchPlayerRepository;
import com.atleta.demo.repository.MatchTeamRepository;
import com.atleta.demo.repository.PlayerHistoryRepository;
import com.atleta.demo.repository.PlayerPositionRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verifyNoInteractions;

@ExtendWith(MockitoExtension.class)
class MatchPlayerHistoryServiceTest {

    @Mock
    private MatchPlayerRepository matchPlayerRepository;

    @Mock
    private MatchEventRepository matchEventRepository;

    @Mock
    private MatchTeamRepository matchTeamRepository;

    @Mock
    private PlayerHistoryRepository playerHistoryRepository;

    @Mock
    private PlayerPositionRepository playerPositionRepository;

    private MatchPlayerHistoryService service;

    @BeforeEach
    void setUp() {
        service = new MatchPlayerHistoryService(
                matchPlayerRepository,
                matchEventRepository,
                matchTeamRepository,
                playerHistoryRepository,
                playerPositionRepository
        );
    }

    @Test
    void persistForFinalization_CreatesHistoryAndAddsPositionXp() {
        Match match = new Match();
        match.setId(42L);
        match.setFinalScoreLocal(2);
        match.setFinalScoreAway(1);

        Team localTeam = team(1L);
        PlayerProfile scorer = player();
        PlayerProfile assistant = player();
        Position position = position("Delantero");
        MatchPlayer matchPlayer = new MatchPlayer(match, localTeam, scorer, position, PlayerRole.JUGADOR);
        matchPlayer.setConfirmado(true);
        matchPlayer.setTeamSide(MatchTeamSide.LOCAL);

        MatchEvent goal = new MatchEvent(match, EventType.GOL, scorer, localTeam, assistant, scorer);
        goal.confirmByHome();
        goal.confirmByAway();

        PlayerPosition playerPosition = new PlayerPosition(scorer, position, 1);

        when(matchPlayerRepository.findByMatch(match)).thenReturn(List.of(matchPlayer));
        when(matchEventRepository.findByMatchOrderByCreatedAt(match)).thenReturn(List.of(goal));
        when(playerHistoryRepository.findByMatchAndPlayer(match, scorer)).thenReturn(Optional.empty());
        when(playerPositionRepository.findByPlayerAndPosition(scorer, position)).thenReturn(Optional.of(playerPosition));

        service.persistForFinalization(match);

        ArgumentCaptor<PlayerHistory> historyCaptor = ArgumentCaptor.forClass(PlayerHistory.class);
        verify(playerHistoryRepository).save(historyCaptor.capture());
        verify(playerPositionRepository).save(playerPosition);

        PlayerHistory history = historyCaptor.getValue();
        assertEquals(scorer, history.getPlayer());
        assertEquals(localTeam, history.getTeam());
        assertEquals(position, history.getPosition());
        assertEquals(1, history.getGoles());
        assertEquals(0, history.getAsistencias());
        assertEquals(MatchResult.VICTORIA, history.getResultado());
        assertEquals(14, history.getXpGanada());
        assertEquals(14, playerPosition.getXp());
    }

    @Test
    void skipsUnconfirmedPlayersAndUnconfirmedGoals() {
        Match match = new Match();
        match.setId(43L);
        Team team = team(1L);
        Position position = position("Delantero");
        PlayerProfile confirmed = player();
        PlayerProfile unconfirmed = player();
        MatchPlayer active = new MatchPlayer(match, team, confirmed, position, PlayerRole.JUGADOR);
        active.setConfirmado(true);
        active.setTeamSide(MatchTeamSide.LOCAL);
        MatchPlayer pending = new MatchPlayer(match, team, unconfirmed, position, PlayerRole.JUGADOR);
        pending.setConfirmado(false);
        MatchEvent goal = new MatchEvent(match, EventType.GOL, confirmed, team, null, confirmed);
        goal.confirmByHome();
        when(matchPlayerRepository.findByMatch(match)).thenReturn(List.of(active, pending));
        when(matchEventRepository.findByMatchOrderByCreatedAt(match)).thenReturn(List.of(goal));
        when(playerHistoryRepository.findByMatchAndPlayer(match, confirmed)).thenReturn(Optional.empty());
        when(playerPositionRepository.findByPlayerAndPosition(confirmed, position)).thenReturn(Optional.empty());

        service.persistForFinalization(match);

        ArgumentCaptor<PlayerHistory> history = ArgumentCaptor.forClass(PlayerHistory.class);
        verify(playerHistoryRepository).save(history.capture());
        assertEquals(confirmed, history.getValue().getPlayer());
        assertEquals(0, history.getValue().getGoles());
        verify(playerHistoryRepository, never()).findByMatchAndPlayer(match, unconfirmed);
    }

    @Test
    void hasHistoryRows_ReturnsTrueWhenMatchAlreadyHasHistory() {
        Match match = new Match();
        PlayerHistory history = new PlayerHistory();

        when(playerHistoryRepository.findByMatch(match)).thenReturn(List.of(history));

        assertEquals(true, service.hasHistoryRows(match));
    }

    @Test
    void rejectsUnknownSideBeforeAnyHistoryOrXpWrite() {
        Match match = new Match();
        match.setId(44L);
        match.setFinalScoreLocal(2);
        match.setFinalScoreAway(1);
        Team home = team(1L);
        Team unknown = team(99L);
        Position position = position("Delantero");
        MatchPlayer valid = new MatchPlayer(match, home, player(), position, PlayerRole.JUGADOR);
        valid.setConfirmado(true);
        valid.setTeamSide(MatchTeamSide.LOCAL);
        MatchPlayer unresolved = new MatchPlayer(match, unknown, player(), position, PlayerRole.JUGADOR);
        unresolved.setConfirmado(true);
        unresolved.setTeamSide(null);
        when(matchPlayerRepository.findByMatch(match)).thenReturn(List.of(valid, unresolved));
        when(matchEventRepository.findByMatchOrderByCreatedAt(match)).thenReturn(List.of());
        when(matchTeamRepository.findLocalTeamByMatch(match))
                .thenReturn(Optional.of(new MatchTeam(match, home, true)));
        when(matchTeamRepository.findVisitingTeamByMatch(match)).thenReturn(Optional.empty());

        assertThrows(IllegalArgumentException.class, () -> service.persistForFinalization(match));
        verify(playerHistoryRepository, never()).save(any());
        verifyNoInteractions(playerPositionRepository);
    }

    @Test
    void rejectsInternalPlayerWithoutExplicitSide() {
        Match match = new Match();
        match.setId(45L);
        match.setMatchType(MatchType.INTERNAL);
        match.setFinalScoreLocal(1);
        match.setFinalScoreAway(2);
        Team club = team(1L);
        MatchPlayer unresolved = new MatchPlayer(match, club, player(), position("Delantero"), PlayerRole.JUGADOR);
        unresolved.setConfirmado(true);
        unresolved.setTeamSide(null);
        when(matchPlayerRepository.findByMatch(match)).thenReturn(List.of(unresolved));
        when(matchEventRepository.findByMatchOrderByCreatedAt(match)).thenReturn(List.of());

        assertThrows(IllegalArgumentException.class, () -> service.persistForFinalization(match));
        verify(playerHistoryRepository, never()).save(any());
        verifyNoInteractions(playerPositionRepository, matchTeamRepository);
    }

    @Test
    void internalPlayersInSameClubReceiveDifferentResultsAndXpByExplicitSide() {
        Match match = new Match();
        match.setId(46L);
        match.setMatchType(MatchType.INTERNAL);
        match.setFinalScoreLocal(1);
        match.setFinalScoreAway(2);
        Team club = team(1L);
        Position position = position("Delantero");
        PlayerProfile homePlayer = player();
        PlayerProfile awayPlayer = player();
        MatchPlayer home = new MatchPlayer(match, club, homePlayer, position, PlayerRole.JUGADOR);
        home.setConfirmado(true);
        home.setTeamSide(MatchTeamSide.LOCAL);
        MatchPlayer away = new MatchPlayer(match, club, awayPlayer, position, PlayerRole.JUGADOR);
        away.setConfirmado(true);
        away.setTeamSide(MatchTeamSide.VISITA);
        PlayerPosition homePosition = new PlayerPosition(homePlayer, position, 1);
        PlayerPosition awayPosition = new PlayerPosition(awayPlayer, position, 1);
        when(matchPlayerRepository.findByMatch(match)).thenReturn(List.of(home, away));
        when(matchEventRepository.findByMatchOrderByCreatedAt(match)).thenReturn(List.of());
        when(playerPositionRepository.findByPlayerAndPosition(homePlayer, position)).thenReturn(Optional.of(homePosition));
        when(playerPositionRepository.findByPlayerAndPosition(awayPlayer, position)).thenReturn(Optional.of(awayPosition));

        service.persistForFinalization(match);

        ArgumentCaptor<PlayerHistory> history = ArgumentCaptor.forClass(PlayerHistory.class);
        verify(playerHistoryRepository, times(2)).save(history.capture());
        assertEquals(MatchResult.DERROTA, history.getAllValues().get(0).getResultado());
        assertEquals(MatchResult.VICTORIA, history.getAllValues().get(1).getResultado());
        assertEquals(7, history.getAllValues().get(0).getXpGanada());
        assertEquals(10, history.getAllValues().get(1).getXpGanada());
        assertEquals(7, homePosition.getXp());
        assertEquals(10, awayPosition.getXp());
        verifyNoInteractions(matchTeamRepository);
    }

    @Test
    void resolvesLegacyFriendlyVisitorFromTeam() {
        Match match = new Match();
        match.setId(47L);
        match.setFinalScoreLocal(2);
        match.setFinalScoreAway(1);
        Team home = team(1L);
        Team away = team(2L);
        Position position = position("Delantero");
        PlayerProfile participant = player();
        MatchPlayer visitor = new MatchPlayer(match, away, participant, position, PlayerRole.JUGADOR);
        visitor.setConfirmado(true);
        visitor.setTeamSide(null);
        when(matchPlayerRepository.findByMatch(match)).thenReturn(List.of(visitor));
        when(matchEventRepository.findByMatchOrderByCreatedAt(match)).thenReturn(List.of());
        when(matchTeamRepository.findLocalTeamByMatch(match)).thenReturn(Optional.of(new MatchTeam(match, home, true)));
        when(matchTeamRepository.findVisitingTeamByMatch(match)).thenReturn(Optional.of(new MatchTeam(match, away, false)));

        service.persistForFinalization(match);

        ArgumentCaptor<PlayerHistory> history = ArgumentCaptor.forClass(PlayerHistory.class);
        verify(playerHistoryRepository).save(history.capture());
        assertEquals(MatchResult.DERROTA, history.getValue().getResultado());
        assertEquals(7, history.getValue().getXpGanada());
    }

    private PlayerProfile player() {
        PlayerProfile player = new PlayerProfile();
        player.setAtletaUuid(UUID.randomUUID());
        return player;
    }

    private Team team(Long id) {
        Team team = new Team();
        team.setId(id);
        return team;
    }

    private Position position(String name) {
        Position position = new Position();
        position.setId(1L);
        position.setNombre(name);
        return position;
    }
}

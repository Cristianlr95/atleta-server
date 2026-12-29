package com.atleta.demo.service;

import com.atleta.demo.dto.response.MatchResponse;
import com.atleta.demo.entity.Match;
import com.atleta.demo.entity.MatchEvent;
import com.atleta.demo.entity.MatchPlayer;
import com.atleta.demo.entity.MatchTeam;
import com.atleta.demo.entity.PlayerProfile;
import com.atleta.demo.entity.Position;
import com.atleta.demo.entity.Team;
import com.atleta.demo.enums.EventType;
import com.atleta.demo.enums.MatchMode;
import com.atleta.demo.enums.MatchStatus;
import com.atleta.demo.enums.MatchType;
import com.atleta.demo.enums.MatchTeamSide;
import com.atleta.demo.enums.PlayerRole;
import com.atleta.demo.repository.MatchEventRepository;
import com.atleta.demo.repository.MatchPlayerRepository;
import com.atleta.demo.repository.MatchTeamRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import java.util.ArrayList;
import java.util.stream.LongStream;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.never;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@TestInstance(TestInstance.Lifecycle.PER_METHOD)
class MatchResponseMapperTest {

    @Mock
    private MatchTeamRepository matchTeamRepository;

    @Mock
    private MatchPlayerRepository matchPlayerRepository;

    @Mock
    private MatchEventRepository matchEventRepository;

    @Mock
    private MatchStatusPolicy matchStatusPolicy;

    private MatchResponseMapper mapper;

    @BeforeEach
    void setUp() {
        mapper = new MatchResponseMapper(
                matchTeamRepository,
                matchPlayerRepository,
                matchEventRepository,
                matchStatusPolicy
        );
    }

    @Test
    void toMatchResponse_MapsNestedDataAndCreatorFallback() {
        PlayerProfile creator = player("Creador");
        PlayerProfile striker = player("Nueve");
        PlayerProfile assistant = player("Asistente");

        Match match = new Match(MatchMode.CINCO_VS_CINCO, LocalDateTime.now().plusDays(1), creator);
        match.setId(10L);
        match.setEstado(MatchStatus.INICIADO);
        match.setMatchType(MatchType.POINTS);
        match.setStartedAt(LocalDateTime.now().minusHours(2));

        Team local = team(1L, "Local", creator);
        Team away = team(2L, "Visita", assistant);

        MatchTeam localMatchTeam = new MatchTeam(match, local, true);
        localMatchTeam.setId(100L);
        localMatchTeam.setGoles(2);

        Position position = new Position("Delantero");
        position.setId(7L);

        MatchPlayer matchPlayer = new MatchPlayer(match, local, striker, position, PlayerRole.JUGADOR);
        matchPlayer.setId(200L);
        matchPlayer.setConfirmado(true);
        matchPlayer.setTeamSide(MatchTeamSide.LOCAL);

        MatchEvent goal = new MatchEvent(match, EventType.GOL, striker, local, assistant, creator);
        goal.setId(300L);
        goal.setConfirmedByHome(true);
        goal.setConfirmedByAway(false);

        when(matchTeamRepository.findByMatch(match)).thenReturn(List.of(localMatchTeam));
        when(matchPlayerRepository.findByMatch(match)).thenReturn(List.of(matchPlayer));
        when(matchEventRepository.findByMatchOrderByCreatedAt(match)).thenReturn(List.of(goal));
        when(matchStatusPolicy.isClosePending(eq(match), eq(1L), any(LocalDateTime.class))).thenReturn(true);

        MatchResponse response = mapper.toMatchResponse(match);

        assertEquals(10L, response.getId());
        assertEquals(MatchStatus.INICIADO, response.getEstado());
        assertEquals(MatchType.POINTS, response.getMatchType());
        assertTrue(response.getClosePending());
        assertEquals("Creador", response.getCreador().getAlias());
        assertEquals(1, response.getMatchTeams().size());
        assertEquals("Local", response.getMatchTeams().get(0).getTeam().getNombre());
        assertEquals(2, response.getPlayers().size());
        assertEquals("Nueve", response.getPlayers().get(0).getPlayer().getAlias());
        assertEquals(MatchTeamSide.LOCAL, response.getPlayers().get(0).getTeamSide());
        assertEquals("Creador", response.getPlayers().get(1).getPlayer().getAlias());
        assertEquals(PlayerRole.CAPITAN, response.getPlayers().get(1).getRol());
        assertEquals(EventType.GOL, response.getEvents().get(0).getEventType());
        assertEquals("Asistente", response.getEvents().get(0).getAssistPlayer().getAlias());
    }

    @Test
    void batchMatchesSingularJsonIncludingLegacyCaptainAndClubRoster() {
        PlayerProfile creator = player("Creador");
        PlayerProfile striker = player("Delantero");
        Match legacy = new Match(MatchMode.CINCO_VS_CINCO, LocalDateTime.now().plusDays(1), creator);
        legacy.setId(10L);
        Match club = new Match(MatchMode.CINCO_VS_CINCO, LocalDateTime.now().plusDays(1), creator);
        club.setId(11L);
        club.setClubChallengeStatus(com.atleta.demo.enums.ClubChallengeStatus.ACCEPTED);
        Team home = team(1L, "Local", creator);
        MatchTeam registered = new MatchTeam(legacy, home, true);
        registered.setId(100L);
        Position position = new Position("Delantero");
        position.setId(7L);
        MatchPlayer player = new MatchPlayer(legacy, home, striker, position, PlayerRole.JUGADOR);
        player.setId(200L);
        MatchEvent event = new MatchEvent(legacy, EventType.GOL, striker, home, creator, creator);
        event.setId(300L);
        when(matchTeamRepository.findByMatch(legacy)).thenReturn(List.of(registered));
        when(matchPlayerRepository.findByMatch(legacy)).thenReturn(List.of(player));
        when(matchEventRepository.findByMatchOrderByCreatedAt(legacy)).thenReturn(List.of(event));
        when(matchTeamRepository.findByMatch(club)).thenReturn(List.of());
        when(matchPlayerRepository.findByMatch(club)).thenReturn(List.of());
        when(matchEventRepository.findByMatchOrderByCreatedAt(club)).thenReturn(List.of());
        List<Match> input = List.of(club, legacy, club);
        List<Long> ids = List.of(11L, 10L);
        when(matchTeamRepository.findByMatchIdIn(ids)).thenReturn(List.of(registered));
        when(matchPlayerRepository.findByMatchIdIn(ids)).thenReturn(List.of(player));
        when(matchEventRepository.findByMatchIdsOrderByCreatedAt(ids)).thenReturn(List.of(event));
        ObjectMapper json = new ObjectMapper().registerModule(new JavaTimeModule());
        List<MatchResponse> expected = input.stream().map(mapper::toMatchResponse).toList();
        List<MatchResponse> actual = mapper.toMatchResponses(input);
        assertEquals(json.valueToTree(expected), json.valueToTree(actual));
        assertEquals(List.of(11L, 10L, 11L), actual.stream().map(MatchResponse::getId).toList());
        assertTrue(actual.get(0).getPlayers().isEmpty());
        assertEquals(-10L, actual.get(1).getPlayers().get(1).getId());
        assertEquals(1, actual.get(1).getEvents().get(0).getSchemaVersion());
        assertEquals(event.getRegisteredAt(), actual.get(1).getEvents().get(0).getCreatedAt());
        verify(matchTeamRepository).findByMatchIdIn(ids);
        verify(matchPlayerRepository).findByMatchIdIn(ids);
        verify(matchEventRepository).findByMatchIdsOrderByCreatedAt(ids);
    }

    @Test
    void emptyBatchNeedsNoRepositoryCalls() {
        assertTrue(mapper.toMatchResponses(List.of()).isEmpty());
        verifyNoInteractions(matchTeamRepository, matchPlayerRepository, matchEventRepository, matchStatusPolicy);
    }

    @Test
    void batchChunksDistinctIdsAndDoesNotReuseMutableResponses() {
        List<Match> matches = new ArrayList<>(LongStream.rangeClosed(1, 251).mapToObj(id -> {
            Match match = new Match();
            match.setId(id);
            return match;
        }).toList());
        matches.add(matches.get(0));
        List<Long> first = LongStream.rangeClosed(1, 250).boxed().toList();
        List<Long> last = List.of(251L);
        List<MatchResponse> responses = mapper.toMatchResponses(matches);
        assertEquals(252, responses.size());
        assertEquals(251L, responses.get(250).getId());
        assertEquals(1L, responses.get(251).getId());
        org.junit.jupiter.api.Assertions.assertNotSame(responses.get(0), responses.get(251));
        verify(matchTeamRepository).findByMatchIdIn(first);
        verify(matchTeamRepository).findByMatchIdIn(last);
        verify(matchPlayerRepository).findByMatchIdIn(first);
        verify(matchPlayerRepository).findByMatchIdIn(last);
        verify(matchEventRepository).findByMatchIdsOrderByCreatedAt(first);
        verify(matchEventRepository).findByMatchIdsOrderByCreatedAt(last);
        verify(matchTeamRepository, never()).findByMatch(any());
        verify(matchPlayerRepository, never()).findByMatch(any());
        verify(matchEventRepository, never()).findByMatchOrderByCreatedAt(any());
    }

    private PlayerProfile player(String alias) {
        PlayerProfile player = new PlayerProfile();
        player.setAtletaUuid(UUID.randomUUID());
        player.setAlias(alias);
        player.setTrustScore(100);
        return player;
    }

    private Team team(Long id, String name, PlayerProfile creator) {
        Team team = new Team();
        team.setId(id);
        team.setNombre(name);
        team.setCreador(creator);
        return team;
    }
}

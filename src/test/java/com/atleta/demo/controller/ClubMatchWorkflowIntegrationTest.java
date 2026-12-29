package com.atleta.demo.controller;

import com.atleta.demo.entity.*;
import com.atleta.demo.enums.GenderType;
import com.atleta.demo.enums.PlayerRole;
import com.atleta.demo.enums.RequestStatus;
import com.atleta.demo.repository.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Transactional
class ClubMatchWorkflowIntegrationTest {
    @Autowired WebApplicationContext context;
    @Autowired ObjectMapper json;
    @Autowired AthleteRepository athletes;
    @Autowired PlayerProfileRepository profiles;
    @Autowired TeamRepository teams;
    @Autowired TeamMemberRepository members;
    @Autowired PositionRepository positions;
    @Autowired PlayerPositionRepository playerPositions;
    @Autowired MatchRepository matches;
    @Autowired MatchInviteRepository invitations;
    @Autowired MatchPlayerRepository players;
    @Autowired PlayerHistoryRepository histories;
    MockMvc mvc;
    Position position;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).alwaysDo(org.springframework.test.web.servlet.result.MockMvcResultHandlers.print()).build();
        position = positions.findByNombre("Delantero").orElseGet(() -> positions.save(new Position("Delantero")));
    }

    @Test
    void independentCaptainLifecycleWithSevenAttendeesPerSideAndActualPlayedOnly() throws Exception {
        List<PlayerProfile> home = squad("h");
        List<PlayerProfile> away = squad("a");
        Team homeTeam = club("QA7 Local", home);
        Team awayTeam = club("QA7 Visita", away);
        UUID hc = home.get(0).getAtletaUuid(), ac = away.get(0).getAtletaUuid();
        Map<String, Object> payload = Map.of(
                "match", Map.of("creadorUuid", hc, "modalidad", "CINCO_VS_CINCO", "matchType", "FRIENDLY",
                        "categoriaGenero", "SOLO_HOMBRES", "fechaHoraProgramada", LocalDateTime.now().plusDays(1).toString(), "homeKitColor", "Blanco", "awayKitColor", "Azul"),
                "teamId", homeTeam.getId(), "awayTeamId", awayTeam.getId(), "targetUuids", ids(home.subList(1,7)));

        String created = mvc.perform(body(post("/api/v1/matches/orchestrated"), hc, payload)
                        .header("Idempotency-Key", "qa7-challenge-001"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.match.clubChallengeStatus").value("PENDING"))
                .andExpect(jsonPath("$.match.homeKitColor").value("Blanco"))
                .andExpect(jsonPath("$.match.awayKitColor").value("Azul"))
                .andExpect(jsonPath("$.match.matchTeams", hasSize(2)))
                .andExpect(jsonPath("$.invitations", hasSize(6))).andReturn().getResponse().getContentAsString();
        long id = json.readTree(created).get("match").get("id").asLong();
        String url = "/api/v1/matches/" + id;
        mvc.perform(body(post("/api/v1/matches/orchestrated"), hc, payload).header("Idempotency-Key", "qa7-challenge-001"))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.replayed").value(true))
                .andExpect(jsonPath("$.match.homeKitColor").value("Blanco"))
                .andExpect(jsonPath("$.match.awayKitColor").value("Azul"));
        assertEquals(6, invitations.findByMatchId(id).size());

        mvc.perform(get("/api/v1/matches/club-challenges").with(jwt(ac))).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].myClubSide").value("VISITA"))
                .andExpect(jsonPath("$[0].homeKitColor").value("Blanco"))
                .andExpect(jsonPath("$[0].awayKitColor").value("Azul"))
                .andExpect(jsonPath("$[0].canManageClub").value(true));
        mvc.perform(body(put(url + "/club-challenge"), hc, Map.of("accept", true))).andExpect(status().isForbidden());
        mvc.perform(body(post(url + "/club-roster"), ac, Map.of("targetUuids", ids(away)))).andExpect(status().isBadRequest());
        mvc.perform(body(post(url + "/club-roster"), hc, Map.of("targetUuids", List.of(ac)))).andExpect(status().isForbidden());

        mvc.perform(body(put(url + "/club-challenge"), ac, Map.of("accept", true)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.clubChallengeStatus").value("ACCEPTED"));
        mvc.perform(body(put(url + "/club-challenge"), ac, Map.of("accept", true))).andExpect(status().isOk());

        mvc.perform(body(post(url + "/club-roster"), ac, Map.of("targetUuids", ids(away)))).andExpect(status().isOk());
        mvc.perform(body(post(url + "/club-roster"), ac, Map.of("targetUuids", ids(away)))).andExpect(status().isOk());
        assertEquals(13, invitations.findByMatchId(id).size()); // 6 local + 7 away, including captain self-confirmation
        for (MatchInvite invitation : invitations.findByMatchId(id)) {
            if (invitation.getStatus() == RequestStatus.PENDIENTE) {
                mvc.perform(body(put("/api/v1/social/match-invites/" + invitation.getId() + "/decision"),
                                invitation.getTarget().getAtletaUuid(), Map.of("accept", true)))
                        .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("ACEPTADA"));
            }
        }
        Match match = matches.findById(id).orElseThrow();
        assertEquals(14, players.findByMatch(match).stream().filter(MatchPlayer::isConfirmado).count());
        mvc.perform(put(url + "/status").param("status", "INICIADO").with(jwt(hc))).andExpect(status().isBadRequest());

        List<UUID> homeStarters = ids(home.subList(1,6));
        List<UUID> awayStarters = ids(away.subList(0,5));
        mvc.perform(body(put(url + "/club-lineup"), hc, Map.of("starterUuids", awayStarters))).andExpect(status().isForbidden());
        mvc.perform(body(put(url + "/club-lineup"), hc, Map.of("starterUuids", homeStarters.subList(0,4)))).andExpect(status().isBadRequest());
        mvc.perform(body(put(url + "/club-lineup"), hc, Map.of("starterUuids", homeStarters)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.homeLineupReady").value(true));
        mvc.perform(body(put(url + "/club-lineup"), ac, Map.of("starterUuids", awayStarters)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.awayLineupReady").value(true));
        assertEquals(10, players.findByMatch(match).stream().filter(p -> Boolean.TRUE.equals(p.getStarter())).count());
        assertEquals(4, players.findByMatch(match).stream().filter(p -> Boolean.FALSE.equals(p.getStarter())).count());

        match.setFechaHoraProgramada(LocalDateTime.now().minusMinutes(1));
        matches.saveAndFlush(match);
        mvc.perform(put(url + "/status").param("status", "INICIADO").with(jwt(hc)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.estado").value("INICIADO"));
        match.setStartedAt(LocalDateTime.now().minusMinutes(70));
        matches.saveAndFlush(match);
        // Captain local is a nonplaying substitute. Other reserve played.
        List<UUID> homePlayed = ids(home.subList(1,7));
        List<UUID> awayPlayed = ids(away.subList(0,6));
        mvc.perform(body(put(url + "/club-participation"), hc, Map.of("playedUuids", awayPlayed))).andExpect(status().isForbidden());
        mvc.perform(body(put(url + "/club-participation"), hc, Map.of("playedUuids", homePlayed)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.homeParticipationConfirmed").value(true));
        mvc.perform(put(url + "/status").param("status", "FINALIZADO").with(jwt(hc))).andExpect(status().isBadRequest());
        mvc.perform(body(put(url + "/club-participation"), ac, Map.of("playedUuids", awayPlayed)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.awayParticipationConfirmed").value(true));
        mvc.perform(put(url + "/status").param("status", "FINALIZADO").with(jwt(hc))).andExpect(status().isBadRequest());

        // A genuine 0-0 needs both attestations, and a new goal invalidates both.
        Map<String, Integer> zero = Map.of("finalScoreLocal", 0, "finalScoreAway", 0);
        mvc.perform(body(put(url + "/club-result-confirmation"), hc, zero)).andExpect(status().isOk());
        mvc.perform(body(put(url + "/club-result-confirmation"), ac, zero)).andExpect(status().isOk());
        UUID scorer = home.get(1).getAtletaUuid(), helper = home.get(2).getAtletaUuid();
        Map<String, Object> baseGoal = Map.of("matchId", id, "teamId", homeTeam.getId(), "eventType", "GOL",
                "playerUuid", scorer, "assistPlayerUuid", helper);
        mvc.perform(body(post("/api/v1/matches/events"), hc, Map.of("matchId", id, "teamId", homeTeam.getId(),
                "eventType","GOL", "playerUuid", hc))).andExpect(status().isBadRequest());
        mvc.perform(body(post("/api/v1/matches/events"), hc, Map.of("matchId", id, "teamId", homeTeam.getId(),
                "eventType","GOL", "playerUuid", scorer, "assistPlayerUuid", scorer))).andExpect(status().isBadRequest());
        String goal = mvc.perform(body(post("/api/v1/matches/events"), hc, baseGoal))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.confirmedByLocal").value(true))
                .andExpect(jsonPath("$.confirmedByVisitante").value(false)).andReturn().getResponse().getContentAsString();
        long goalId = json.readTree(goal).get("id").asLong();
        mvc.perform(get(url + "/club-management").with(jwt(hc))).andExpect(status().isOk())
                .andExpect(jsonPath("$.homeResultConfirmed").value(false))
                .andExpect(jsonPath("$.awayResultConfirmed").value(false));
        String confirm = "/api/v1/matches/events/" + goalId + "/confirm";
        mvc.perform(put(confirm).with(jwt(hc)).param("confirmingPlayerUuid", hc.toString()).param("isLocalTeam", "false"))
                .andExpect(status().isForbidden());
        mvc.perform(put(confirm).with(jwt(ac)).param("confirmingPlayerUuid", ac.toString()).param("isLocalTeam", "false"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.confirmedByVisitante").value(true));
        mvc.perform(put(url + "/status").param("status", "FINALIZADO").with(jwt(hc))).andExpect(status().isBadRequest());

        // Pending disputed events can be withdrawn, but validated events cannot.
        String disputed = mvc.perform(body(post("/api/v1/matches/events"), ac, baseGoal))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        long disputedId = json.readTree(disputed).get("id").asLong();
        mvc.perform(delete("/api/v1/matches/events/" + disputedId).with(jwt(hc))).andExpect(status().isNoContent());
        mvc.perform(delete("/api/v1/matches/events/" + goalId).with(jwt(hc))).andExpect(status().isBadRequest());

        Map<String, Integer> one = Map.of("finalScoreLocal", 1, "finalScoreAway", 0);
        mvc.perform(body(put(url + "/club-result-confirmation"), hc, zero)).andExpect(status().isBadRequest());
        mvc.perform(body(put(url + "/club-result-confirmation"), hc, one)).andExpect(status().isOk());
        mvc.perform(body(put(url + "/club-result-confirmation"), ac, one)).andExpect(status().isOk());
        mvc.perform(put(url + "/status").param("status", "FINALIZADO").with(jwt(hc)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.estado").value("FINALIZADO"))
                .andExpect(jsonPath("$.finalScoreLocal").value(1)).andExpect(jsonPath("$.finalScoreAway").value(0));

        assertEquals(12, players.findByMatch(match).stream().filter(MatchPlayer::isEligibleForResult).count());
        assertTrue(histories.findByMatchAndPlayer(match, home.get(0)).isEmpty(), "no history or XP for absent captain");
        assertTrue(histories.findByMatchAndPlayer(match, away.get(6)).isEmpty());
        for (PlayerProfile profile : home.subList(1,7)) assertTrue(histories.findByMatchAndPlayer(match, profile).isPresent());
        for (PlayerProfile profile : away.subList(0,6)) assertTrue(histories.findByMatchAndPlayer(match, profile).isPresent());
        PlayerHistory scorerHistory = histories.findByMatchAndPlayer(match, home.get(1)).orElseThrow();
        PlayerHistory helperHistory = histories.findByMatchAndPlayer(match, home.get(2)).orElseThrow();
        assertEquals(1, scorerHistory.getGoles());
        assertEquals(0, scorerHistory.getAsistencias());
        assertEquals(0, helperHistory.getGoles());
        assertEquals(1, helperHistory.getAsistencias());
        assertNull(match.getMvpUser(), "MVP must not be automatically inferred from tied contributions");
        mvc.perform(body(post(url + "/mvp/vote"), hc, Map.of("votedUserId", scorer))).andExpect(status().isBadRequest());
        mvc.perform(body(post(url + "/mvp/vote"), scorer, Map.of("votedUserId", hc))).andExpect(status().isBadRequest());
        mvc.perform(body(post(url + "/mvp/vote"), helper, Map.of("votedUserId", scorer))).andExpect(status().isOk());
    }

    @Test
    void kitColorsAreOptionalForLegacyClientsAndRejectIncompleteEqualOrUnsupportedPairs() throws Exception {
        List<PlayerProfile> home = squad("kit");
        Team homeTeam = club("Kit compatibility", home);
        UUID hc = home.get(0).getAtletaUuid();
        Map<String, Object> base = Map.of(
                "creadorUuid", hc, "modalidad", "CINCO_VS_CINCO", "matchType", "INTERNAL",
                "fechaHoraProgramada", LocalDateTime.now().plusDays(1).toString());
        Map<String, Object> payload = Map.of("match", base, "teamId", homeTeam.getId(), "targetUuids", List.of());
        mvc.perform(body(post("/api/v1/matches/orchestrated"), hc, payload)
                        .header("Idempotency-Key", "qa8-kit-legacy"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.match.homeKitColor").doesNotExist())
                .andExpect(jsonPath("$.match.awayKitColor").doesNotExist());

        int i = 0;
        for (Map<String, String> invalidColors : List.of(
                Map.of("homeKitColor", "Blanco"),
                Map.of("homeKitColor", "Blanco", "awayKitColor", "Blanco"),
                Map.of("homeKitColor", "<invalid>", "awayKitColor", "Azul"))) {
            Map<String, Object> invalid = new java.util.HashMap<>(base);
            invalid.putAll(invalidColors);
            mvc.perform(body(post("/api/v1/matches/orchestrated"), hc,
                            Map.of("match", invalid, "teamId", homeTeam.getId(), "targetUuids", List.of()))
                            .header("Idempotency-Key", "qa8-kit-invalid-" + i++))
                    .andExpect(status().isBadRequest());
        }
    }

    private List<PlayerProfile> squad(String prefix) {
        List<PlayerProfile> result = new ArrayList<>();
        for (int i=0; i<7; i++) {
            String alias = "qa7-" + prefix + i;
            Athlete athlete = athletes.saveAndFlush(new Athlete(alias + "@example.test", "fixture-hash", alias, GenderType.MASCULINO));
            PlayerProfile profile = profiles.saveAndFlush(new PlayerProfile(athlete, alias));
            playerPositions.saveAndFlush(new PlayerPosition(profile, position, 1));
            result.add(profile);
        }
        return result;
    }

    private Team club(String name, List<PlayerProfile> squad) {
        Team team = teams.saveAndFlush(new Team(name, squad.get(0)));
        for (int i=0; i<squad.size(); i++) {
            members.saveAndFlush(new TeamMember(team, squad.get(i), i==0 ? PlayerRole.CAPITAN : PlayerRole.JUGADOR));
        }
        return team;
    }

    private List<UUID> ids(List<PlayerProfile> list) { return list.stream().map(PlayerProfile::getAtletaUuid).toList(); }
    private SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor jwt(UUID user) {
        return SecurityMockMvcRequestPostProcessors.jwt().jwt(token -> token.subject(user.toString()));
    }
    private MockHttpServletRequestBuilder body(MockHttpServletRequestBuilder request, UUID actor, Object value) throws Exception {
        return request.with(jwt(actor)).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(value));
    }
}

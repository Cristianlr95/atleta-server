package com.atleta.demo.integration;

import com.atleta.demo.entity.*;
import com.atleta.demo.dto.request.CreateMatchEventRequest;
import com.atleta.demo.enums.*;
import com.atleta.demo.service.MatchService;
import com.atleta.demo.service.MatchPostMatchRatingService;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@ActiveProfiles("test")
class RotativeGoalkeeperConcurrencyIntegrationTest {
    @Autowired EntityManager entities;
    @Autowired JdbcTemplate jdbc;
    @Autowired MatchService matches;
    @SpyBean MatchPostMatchRatingService postMatchRating;
    @Autowired PlatformTransactionManager transactions;
    private Fixture fixture;

    @Test
    void simultaneousClosuresCannotDuplicateGoalkeeperRatings() throws Exception {
        fixture = new TransactionTemplate(transactions).execute(ignored -> createFixture());
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var attempts = new ArrayList<java.util.concurrent.Future<Boolean>>();
            for (int i = 0; i < 2; i++) {
                attempts.add(executor.submit(() -> {
                    ready.countDown();
                    assertTrue(start.await(10, TimeUnit.SECONDS));
                    try {
                        matches.changeMatchStatus(fixture.matchId(), MatchStatus.FINALIZADO, fixture.players().get(0));
                        return true;
                    } catch (IllegalArgumentException rejected) {
                        assertTrue(rejected.getMessage().contains("FINALIZADO"));
                        return false;
                    }
                }));
            }
            assertTrue(ready.await(10, TimeUnit.SECONDS));
            start.countDown();
            int successes = 0;
            for (var attempt : attempts) if (attempt.get(60, TimeUnit.SECONDS)) successes++;
            assertEquals(1, successes);
        }
        assertFinalizedRewards();
        assertThrows(IllegalArgumentException.class,
                () -> matches.changeMatchStatus(fixture.matchId(), MatchStatus.FINALIZADO, fixture.players().get(0)));
        assertFinalizedRewards();
    }

    @Test
    void failureAfterRealRatingWritesRollsBackEntireClosureAndAllowsRetry() {
        fixture = new TransactionTemplate(transactions).execute(ignored -> createFixture());
        AtomicBoolean failOnce = new AtomicBoolean(true);
        org.mockito.Mockito.doAnswer(invocation -> {
            invocation.callRealMethod();
            if (failOnce.getAndSet(false)) {
                entities.flush();
                assertFinalizedRewards();
                throw new IllegalStateException("DS06C5A injected failure after rating writes");
            }
            return null;
        }).when(postMatchRating).updatePlayerRatingsAfterMatch(org.mockito.ArgumentMatchers.any(Match.class));

        IllegalStateException failure = assertThrows(IllegalStateException.class,
                () -> matches.changeMatchStatus(fixture.matchId(), MatchStatus.FINALIZADO, fixture.players().get(0)));
        assertEquals("DS06C5A injected failure after rating writes", failure.getMessage());

        assertEquals(1, count("select count(*) from matches where id=? and estado='INICIADO' "
                + "and validation_status='PENDING' and finalized_at is null and final_score_local=0 and final_score_away=0"));
        assertEquals(1, count("select count(*) from match_events where match_id=? and confirmed_by_home=true and confirmed_by_away=false"));
        assertEquals(1, count("select count(*) from match_teams where match_id=? and goles=0"));
        assertEquals(0, count("select count(*) from player_history where match_id=?"));
        assertEquals(0, count("select count(*) from rating_history where match_id=?"));
        assertEquals(0, count("select count(*) from player_ratings pr join match_players mp "
                + "on mp.user_id=pr.player_profile_id where mp.match_id=?"));
        assertEquals(10, count("select count(*) from player_positions pp join match_players mp "
                + "on mp.user_id=pp.player_id and mp.position_id=pp.position_id where mp.match_id=? and pp.xp=100"));

        matches.changeMatchStatus(fixture.matchId(), MatchStatus.FINALIZADO, fixture.players().get(0));
        assertFinalizedRewards();
    }

    @Test
    void simultaneousConfirmationsCountThePendingGoalOnce() throws Exception {
        fixture = new TransactionTemplate(transactions).execute(ignored -> createFixture());
        Long eventId = jdbc.queryForObject("select id from match_events where match_id=?", Long.class, fixture.matchId());
        var results = runTogether(() -> confirmPendingGoal(eventId), () -> confirmPendingGoal(eventId));
        assertEquals(List.of(true, true), results);
        assertEquals(1, count("select count(*) from match_events where match_id=? and confirmed_by_home=true and confirmed_by_away=true"));
        assertEquals(1, count("select count(*) from match_teams where match_id=? and goles=1"));
        matches.changeMatchStatus(fixture.matchId(), MatchStatus.FINALIZADO, fixture.players().get(0));
        assertFinalizedRewards();
    }

    @Test
    void simultaneousConfirmationAndClosureCannotDuplicateTheGoal() throws Exception {
        fixture = new TransactionTemplate(transactions).execute(ignored -> createFixture());
        Long eventId = jdbc.queryForObject("select id from match_events where match_id=?", Long.class, fixture.matchId());
        var results = runTogether(() -> confirmPendingGoal(eventId), this::closeFixture);
        assertTrue(results.get(1));
        assertFinalizedRewards();
        assertThrows(IllegalArgumentException.class,
                () -> matches.confirmEvent(eventId, fixture.players().get(0), false));
        assertFinalizedRewards();
    }

    @Test
    void simultaneousRegistrationAndClosurePreserveFinalScore() throws Exception {
        fixture = new TransactionTemplate(transactions).execute(ignored -> createFixture());
        var results = runTogether(this::registerNewGoal, this::closeFixture);
        assertTrue(results.get(1));
        assertFinalizedRewards(results.get(0) ? 2 : 1);
        assertFalse(registerNewGoal());
        assertFinalizedRewards(results.get(0) ? 2 : 1);
    }

    private List<Boolean> runTogether(java.util.concurrent.Callable<Boolean> first,
                                      java.util.concurrent.Callable<Boolean> second) throws Exception {
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var a = executor.submit(() -> { ready.countDown(); assertTrue(start.await(10, TimeUnit.SECONDS)); return first.call(); });
            var b = executor.submit(() -> { ready.countDown(); assertTrue(start.await(10, TimeUnit.SECONDS)); return second.call(); });
            try {
                assertTrue(ready.await(10, TimeUnit.SECONDS));
            } finally {
                start.countDown();
            }
            return List.of(a.get(60, TimeUnit.SECONDS), b.get(60, TimeUnit.SECONDS));
        }
    }

    private boolean confirmPendingGoal(Long eventId) {
        try {
            matches.confirmEvent(eventId, fixture.players().get(0), false);
            return true;
        } catch (IllegalArgumentException rejected) {
            assertEquals("Solo se pueden registrar/confirmar eventos con el partido INICIADO", rejected.getMessage());
            return false;
        }
    }

    private boolean closeFixture() {
        matches.changeMatchStatus(fixture.matchId(), MatchStatus.FINALIZADO, fixture.players().get(0));
        return true;
    }

    private boolean registerNewGoal() {
        CreateMatchEventRequest request = new CreateMatchEventRequest();
        request.setMatchId(fixture.matchId());
        request.setPlayerUuid(fixture.players().get(0));
        request.setTeamId(fixture.teamId());
        request.setEventType(EventType.GOL);
        request.setRegisteredByUuid(fixture.players().get(0));
        try {
            matches.registerEvent(request);
            return true;
        } catch (IllegalArgumentException rejected) {
            assertEquals("Solo se pueden registrar/confirmar eventos con el partido INICIADO", rejected.getMessage());
            return false;
        }
    }

    private int count(String sql) {
        return jdbc.queryForObject(sql, Integer.class, fixture.matchId());
    }

    private void assertFinalizedRewards() {
        assertFinalizedRewards(1);
    }

    private void assertFinalizedRewards(int expectedGoals) {
        assertEquals(1, count("select count(*) from matches where id=? and estado='FINALIZADO' "
                + "and validation_status='VALID' and finalized_at is not null and final_score_local=" + expectedGoals + " and final_score_away=0"));
        assertEquals(expectedGoals, count("select count(*) from match_events where match_id=? and confirmed_by_home=true and confirmed_by_away=true"));
        assertEquals(expectedGoals, count("select count(*) from match_events where match_id=?"));
        assertEquals(1, count("select count(*) from match_teams where match_id=? and goles=" + expectedGoals));
        assertEquals(10, count("select count(*) from player_history where match_id=?"));
        assertEquals(10, count("select count(*) from player_history ph join player_positions pp "
                + "on pp.player_id=ph.user_id and pp.position_id=ph.position_id "
                + "where ph.match_id=? and ph.xp_ganada>0 and pp.xp=100+ph.xp_ganada"));
        assertEquals(10, count("select count(*) from rating_history where match_id=? and rotative_goalkeeper_mode=false"));
        assertEquals(10, count("select count(*) from rating_history where match_id=? and rotative_goalkeeper_mode=true"));
        assertEquals(0, count("select count(*) from (select player_rating_id, rotative_goalkeeper_mode "
                + "from rating_history where match_id=? group by player_rating_id, rotative_goalkeeper_mode "
                + "having count(*)>1) duplicates"));
        assertEquals(20, count("select count(*) from player_ratings pr join match_players mp "
                + "on mp.user_id=pr.player_profile_id where mp.match_id=?"));
        assertEquals(20, count("select count(*) from player_ratings pr join rating_history rh "
                + "on rh.player_rating_id=pr.id where rh.match_id=? and pr.matches_played=1 "
                + "and pr.current_rating=rh.new_rating"));
    }

    private Fixture createFixture() {
        List<PlayerProfile> players = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            Athlete athlete = new Athlete(UUID.randomUUID() + "@rotative.test", "test-hash", "Jugador " + i);
            entities.persist(athlete);
            PlayerProfile profile = new PlayerProfile(athlete, "Jugador " + i);
            entities.persist(profile);
            players.add(profile);
        }
        Team team = new Team("Rotativo " + UUID.randomUUID(), players.get(0));
        entities.persist(team);
        Position position = new Position("Defensa " + UUID.randomUUID());
        entities.persist(position);
        Match match = new Match(MatchMode.CINCO_VS_CINCO, LocalDateTime.now().minusHours(2), players.get(0));
        match.setMatchType(MatchType.INTERNAL);
        match.setRotativeGoalkeeper(true);
        match.setEstado(MatchStatus.INICIADO);
        match.setStartedAt(LocalDateTime.now().minusHours(2));
        entities.persist(match);
        entities.persist(new MatchTeam(match, team, true));
        for (int i = 0; i < players.size(); i++) {
            MatchPlayer participant = new MatchPlayer(match, team, players.get(i), position,
                    i == 0 ? PlayerRole.CAPITAN : PlayerRole.JUGADOR);
            participant.setConfirmado(true);
            participant.setTeamSide(i < 5 ? MatchTeamSide.LOCAL : MatchTeamSide.VISITA);
            entities.persist(participant);
            entities.persist(new PlayerPosition(players.get(i), position, 1, 100));
        }
        MatchEvent goal = new MatchEvent(match, EventType.GOL, players.get(0), team, players.get(0));
        goal.setConfirmedByHome(true);
        goal.setConfirmedByAway(false);
        entities.persist(goal);
        entities.flush();
        return new Fixture(match.getId(), team.getId(), position.getId(), players.stream().map(PlayerProfile::getAtletaUuid).toList());
    }

    @AfterEach
    void cleanup() {
        if (fixture == null) return;
        new TransactionTemplate(transactions).executeWithoutResult(ignored -> {
            for (String table : List.of("rating_history", "player_history", "match_events", "match_players", "match_teams")) {
                jdbc.update("delete from " + table + " where match_id=?", fixture.matchId());
            }
            jdbc.update("delete from matches where id=?", fixture.matchId());
            jdbc.update("delete from teams where id=?", fixture.teamId());
            for (UUID player : fixture.players()) {
                jdbc.update("delete from player_positions where player_id=?", player);
                jdbc.update("delete from player_ratings where player_profile_id=?", player);
                jdbc.update("delete from player_profiles where atleta_uuid=?", player);
                jdbc.update("delete from athletes where atleta_uuid=?", player);
            }
            jdbc.update("delete from positions where id=?", fixture.positionId());
        });
    }

    private record Fixture(Long matchId, Long teamId, Long positionId, List<UUID> players) { }
}

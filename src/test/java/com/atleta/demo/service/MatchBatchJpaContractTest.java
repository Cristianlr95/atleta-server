package com.atleta.demo.service;

import com.atleta.demo.dto.response.MatchResponse;
import com.atleta.demo.entity.*;
import com.atleta.demo.enums.*;
import com.atleta.demo.repository.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import jakarta.persistence.EntityManager;
import org.h2.jdbcx.JdbcDataSource;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.Test;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

/** Isolated real JPA/H2 differential; never uses application server credentials or production schemas. */
class MatchBatchJpaContractTest {
    @Test
    void listMatchesPreserveJsonAndReduceActualQueries() {
        JdbcDataSource dataSource = new JdbcDataSource();
        dataSource.setURL("jdbc:h2:mem:matchbatch_" + UUID.randomUUID() + ";MODE=PostgreSQL;DB_CLOSE_DELAY=-1;NON_KEYWORDS=VALUE,USER");
        dataSource.setUser("sa");
        LocalContainerEntityManagerFactoryBean factory = new LocalContainerEntityManagerFactoryBean();
        factory.setDataSource(dataSource);
        factory.setPackagesToScan("com.atleta.demo.entity");
        factory.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
        factory.setJpaPropertyMap(Map.of("hibernate.hbm2ddl.auto", "create-drop",
                "hibernate.generate_statistics", "true", "hibernate.jdbc.time_zone", "UTC",
                "hibernate.physical_naming_strategy", "org.hibernate.boot.model.naming.CamelCaseToUnderscoresNamingStrategy"));
        factory.afterPropertiesSet();
        try (EntityManager em = factory.getObject().createEntityManager()) {
            em.getTransaction().begin();
            populate(em);
            JpaRepositoryFactory repositories = new JpaRepositoryFactory(em);
            MatchRepository matches = repositories.getRepository(MatchRepository.class);
            MatchTeamRepository teams = repositories.getRepository(MatchTeamRepository.class);
            MatchPlayerRepository players = repositories.getRepository(MatchPlayerRepository.class);
            MatchEventRepository events = repositories.getRepository(MatchEventRepository.class);
            MatchResponseMapper mapper = new MatchResponseMapper(teams, players, events, new MatchStatusPolicy());
            MatchQueryService service = new MatchQueryService(matches, teams, players, events,
                    repositories.getRepository(PlayerProfileRepository.class), repositories.getRepository(TeamRepository.class),
                    repositories.getRepository(PositionRepository.class), repositories.getRepository(PlayerPositionRepository.class),
                    mock(MatchAutomatedStatusService.class), mapper);
            Statistics statistics = factory.getObject().unwrap(SessionFactory.class).getStatistics();
            ObjectMapper json = new ObjectMapper().registerModule(new JavaTimeModule());
            em.clear();
            statistics.clear();
            // Previous list path: input lookup + creator guard for non-club, then individual mapping.
            List<MatchResponse> before = matches.findAll().stream().map(match -> {
                if (!ClubMatchPolicy.applies(match)) {
                    assertTrue(players.existsByMatchAndPlayer(match, match.getCreador()));
                }
                return mapper.toMatchResponse(match);
            }).toList();
            long baselineQueries = statistics.getQueryExecutionCount();
            long baselineStatements = statistics.getPrepareStatementCount();
            em.clear();
            statistics.clear();
            List<MatchResponse> after = service.getAllMatches();
            long batchQueries = statistics.getQueryExecutionCount();
            long batchStatements = statistics.getPrepareStatementCount();
            assertEquals(json.valueToTree(before), json.valueToTree(after));
            assertEquals(4, after.size());
            assertTrue(after.get(0).getEvents().get(0).getCreatedAt()
                    .isAfter(after.get(0).getEvents().get(1).getCreatedAt()));
            assertEquals(3L * (after.size() - 1), baselineQueries - batchQueries);
            assertTrue(batchStatements < baselineStatements);
            assertEquals(0L, statistics.getEntityInsertCount());
            assertEquals(0L, statistics.getEntityUpdateCount());
            assertEquals(0L, statistics.getEntityDeleteCount());
            System.out.printf("R6_MATCH_BATCH HQL %d -> %d; JDBC %d -> %d%n", baselineQueries, batchQueries,
                    baselineStatements, batchStatements);
            em.getTransaction().rollback();
        } finally {
            factory.destroy();
        }
    }

    private void populate(EntityManager em) {
        Athlete a = new Athlete("batch-owner@example.test", "hash", "Owner");
        em.persist(a);
        PlayerProfile owner = new PlayerProfile(a, "Owner");
        a.setPlayerProfile(owner);
        em.persist(owner);
        Athlete b = new Athlete("batch-striker@example.test", "hash", "Striker");
        em.persist(b);
        PlayerProfile striker = new PlayerProfile(b, "Striker");
        b.setPlayerProfile(striker);
        em.persist(striker);
        Team home = new Team("Home", owner);
        Team away = new Team("Away", striker);
        Position position = new Position("Forward");
        em.persist(home); em.persist(away); em.persist(position);
        LocalDateTime scheduled = LocalDateTime.now().plusDays(3);
        for (int i = 0; i < 4; i++) {
            Match match = new Match(MatchMode.CINCO_VS_CINCO, scheduled.plusHours(i), owner);
            if (i > 0) match.setClubChallengeStatus(ClubChallengeStatus.ACCEPTED);
            em.persist(match);
            if (i == 3) continue;
            em.persist(new MatchTeam(match, home, true));
            em.persist(new MatchTeam(match, away, false));
            MatchPlayer ownerRow = new MatchPlayer(match, home, owner, position, PlayerRole.CAPITAN);
            ownerRow.setConfirmado(true);
            em.persist(ownerRow);
            MatchPlayer strikerRow = new MatchPlayer(match, away, striker, position, PlayerRole.JUGADOR);
            strikerRow.setConfirmado(true);
            em.persist(strikerRow);
            MatchEvent first = new MatchEvent(match, EventType.GOL, striker, away, owner, owner);
            MatchEvent second = new MatchEvent(match, EventType.GOL, owner, home, striker, owner);
            em.persist(first);
            em.persist(second);
            // Reverse created and registered timestamps to exercise both ordering and wire-date contracts.
            em.createNativeQuery("update match_events set created_at = :created, registered_at = :registered where id = :id")
                    .setParameter("created", scheduled.plusMinutes(2)).setParameter("registered", scheduled)
                    .setParameter("id", first.getId()).executeUpdate();
            em.createNativeQuery("update match_events set created_at = :created, registered_at = :registered where id = :id")
                    .setParameter("created", scheduled.plusMinutes(1)).setParameter("registered", scheduled.plusMinutes(3))
                    .setParameter("id", second.getId()).executeUpdate();
        }
        em.flush();
    }
}

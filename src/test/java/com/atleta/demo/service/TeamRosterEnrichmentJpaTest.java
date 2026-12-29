package com.atleta.demo.service;

import com.atleta.demo.controller.PlayerProfileController;
import com.atleta.demo.controller.RatingController;
import com.atleta.demo.controller.TeamController;
import com.atleta.demo.dto.response.TeamRosterEnrichmentResponse;
import com.atleta.demo.dto.response.TeamRosterEnrichmentResponse.Member;
import com.atleta.demo.dto.response.TeamRosterEnrichmentResponse.Rating;
import com.atleta.demo.dto.response.TeamRosterEnrichmentResponse.RatingStatus;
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

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.anyList;

/** Private disposable H2: actual repositories and controller entry points, no real environment. */
class TeamRosterEnrichmentJpaTest {
    @Test
    void realJpaMatchesPublicEndpointsAndBoundsQueriesAtFourRosterSizes() {
        LocalContainerEntityManagerFactoryBean factory = isolatedFactory();
        try (EntityManager em = factory.getObject().createEntityManager()) {
            em.getTransaction().begin();
            Fixture fixture = populate(em);
            em.getTransaction().commit();
            em.getTransaction().begin();
            JpaRepositoryFactory repos = new JpaRepositoryFactory(em);
            RatingService ratings = ratings(repos);
            TeamService teams = teams(repos, ratings);
            TeamController endpoint = new TeamController(teams);
            PlayerProfileController legacyProfile = new PlayerProfileController(new PlayerProfileService(
                    repos.getRepository(PlayerProfileRepository.class), mock(AthleteRepository.class),
                    mock(PlayerPositionRepository.class), mock(PositionRepository.class), mock(TrustScoreService.class)),
                    mock(PlayerAchievementService.class));
            RatingController legacyRating = new RatingController(ratings, repos.getRepository(PlayerProfileRepository.class));
            Statistics statistics = factory.getObject().unwrap(SessionFactory.class).getStatistics();
            ObjectMapper json = new ObjectMapper().registerModule(new JavaTimeModule());
            for (var group : fixture.teamsBySize().entrySet()) {
                int size = group.getKey();
                Long teamId = group.getValue();
                em.clear();
                statistics.clear();
                List<Member> expected = fixture.athletes().subList(0, size).stream()
                        .map(id -> readIndividual(legacyProfile, legacyRating, id)).toList();
                long singleHql = statistics.getQueryExecutionCount();
                long singleJdbc = statistics.getPrepareStatementCount();
                em.clear();
                statistics.clear();
                var response = endpoint.getActiveMemberEnrichment(teamId);
                assertEquals(200, response.getStatusCode().value());
                var actual = (TeamRosterEnrichmentResponse) response.getBody();
                assertEquals(json.valueToTree(new TeamRosterEnrichmentResponse(teamId, expected)), json.valueToTree(actual));
                long batchHql = statistics.getQueryExecutionCount();
                long batchJdbc = statistics.getPrepareStatementCount();
                assertEquals(size, actual.members().size());
                assertFalse(actual.members().stream().anyMatch(member -> member.playerUuid().equals(fixture.outsider())));
                // Two scalar snapshots + (at most two queries per 250 distinct athlete IDs).
                assertEquals(2 + 2 * ((size + 249) / 250), batchHql);
                assertEquals(batchHql, batchJdbc);
                // The ordered rating query does hydrate matched entities, so no writes is the invariant.
                assertEquals(0L, statistics.getEntityInsertCount());
                assertEquals(0L, statistics.getEntityUpdateCount());
                assertEquals(0L, statistics.getEntityDeleteCount());
                System.out.printf("R7_ROSTER size=%d legacy HQL=%d JDBC=%d batch HQL=%d JDBC=%d%n",
                        size, singleHql, singleJdbc, batchHql, batchJdbc);
            }
            var empty = (TeamRosterEnrichmentResponse) endpoint.getActiveMemberEnrichment(fixture.emptyTeam()).getBody();
            assertEquals(List.of(), empty.members());
            assertEquals(404, endpoint.getActiveMemberEnrichment(fixture.archivedTeam()).getStatusCode().value());
            assertEquals(404, endpoint.getActiveMemberEnrichment(Long.MAX_VALUE).getStatusCode().value());
            var outsider = (TeamRosterEnrichmentResponse) endpoint.getActiveMemberEnrichment(fixture.outsideTeam()).getBody();
            assertEquals(List.of(fixture.outsider()), outsider.members().stream().map(Member::playerUuid).toList());
            em.getTransaction().rollback();
            verifyConcurrentChange(factory, em, fixture.teamsBySize().get(10), false);
            verifyConcurrentChange(factory, em, fixture.teamsBySize().get(31), true);
        } finally {
            factory.destroy();
        }
    }

    private Member readIndividual(PlayerProfileController profiles, RatingController ratings, UUID id) {
        var profile = profiles.getPublicPlayerProfile(id).getBody();
        var response = ratings.getOverallRating(id, null);
        var stats = response.getBody();
        Rating rating = stats == null ? null : new Rating(stats.getHybridOVR(), stats.getTotalMatchesPlayed(), stats.getRoleBreakdown());
        return new Member(id, profile.getPictureUrl(), rating,
                stats == null ? RatingStatus.UNRATED : RatingStatus.RATED, false);
    }

    private void verifyConcurrentChange(LocalContainerEntityManagerFactoryBean factory, EntityManager reader, Long teamId, boolean archive) {
        reader.clear();
        reader.getTransaction().begin();
        // Intentionally load the team entity into the first-level cache before another transaction removes members or archives it.
        reader.find(Team.class, teamId);
        JpaRepositoryFactory repos = new JpaRepositoryFactory(reader);
        RatingService delegate = ratings(repos);
        RatingService changesDuringRead = mock(RatingService.class);
        when(changesDuringRead.calculateRosterRatings(anyList())).thenAnswer(invocation -> {
            Map<UUID, RatingService.RosterRating> values = delegate.calculateRosterRatings(invocation.getArgument(0));
            try (EntityManager writer = factory.getObject().createEntityManager()) {
                writer.getTransaction().begin();
                String update = archive ? "UPDATE Team t SET t.archived=true WHERE t.id=:id"
                        : "UPDATE TeamMember tm SET tm.activo=false WHERE tm.team.id=:id";
                writer.createQuery(update).setParameter("id", teamId).executeUpdate();
                writer.getTransaction().commit();
            }
            return values;
        });
        var conflict = new TeamController(teams(repos, changesDuringRead)).getActiveMemberEnrichment(teamId);
        assertEquals(archive ? 404 : 409, conflict.getStatusCode().value());
        assertEquals(archive ? "TEAM_NOT_FOUND" : "ROSTER_CHANGED", ((Map<?, ?>) conflict.getBody()).get("errorCode"));
        assertFalse(((Map<?, ?>) conflict.getBody()).containsKey("members"));
        reader.getTransaction().rollback();
    }

    private RatingService ratings(JpaRepositoryFactory repos) {
        return new RatingService(mock(RatingCalculationEngine.class), repos.getRepository(PlayerRatingRepository.class),
                mock(RatingHistoryRepository.class), repos.getRepository(PlayerProfileRepository.class),
                mock(PlayerPositionRepository.class), mock(MatchRepository.class),
                new RankingStatsService(repos.getRepository(PlayerHistoryRepository.class)));
    }

    private TeamService teams(JpaRepositoryFactory repos, RatingService ratings) {
        return new TeamService(mock(TeamRepository.class), mock(PlayerProfileRepository.class),
                repos.getRepository(TeamMemberRepository.class), mock(TeamStatsRepository.class),
                mock(PlayerPositionRepository.class), mock(TeamInviteRepository.class), mock(MatchInviteRepository.class),
                ratings, mock(PlayerHistoryRepository.class), mock(AthleteRepository.class));
    }

    private LocalContainerEntityManagerFactoryBean isolatedFactory() {
        JdbcDataSource ds = new JdbcDataSource();
        ds.setURL("jdbc:h2:mem:roster_" + UUID.randomUUID() + ";MODE=PostgreSQL;DB_CLOSE_DELAY=-1;NON_KEYWORDS=VALUE,USER");
        ds.setUser("sa");
        LocalContainerEntityManagerFactoryBean factory = new LocalContainerEntityManagerFactoryBean();
        factory.setDataSource(ds);
        factory.setPackagesToScan("com.atleta.demo.entity");
        factory.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
        factory.setJpaPropertyMap(Map.of("hibernate.hbm2ddl.auto", "create-drop", "hibernate.generate_statistics", "true",
                "hibernate.jdbc.time_zone", "UTC", "hibernate.connection.isolation", "2",
                "hibernate.physical_naming_strategy", "org.hibernate.boot.model.naming.CamelCaseToUnderscoresNamingStrategy"));
        factory.afterPropertiesSet();
        return factory;
    }

    private record Fixture(List<UUID> athletes, Map<Integer, Long> teamsBySize, Long emptyTeam,
                           Long archivedTeam, Long outsideTeam, UUID outsider) {}

    private Fixture populate(EntityManager em) {
        List<PlayerProfile> profiles = new ArrayList<>();
        for (int i = 0; i <= 500; i++) {
            Athlete athlete = new Athlete("r7qa" + i + "@example.test", "hash", "R7 QA " + i);
            if (i % 3 == 0) athlete.setPictureUrl("https://example.test/avatar/" + i);
            else if (i % 3 == 1) athlete.setPictureUrl("");
            em.persist(athlete);
            PlayerProfile profile = new PlayerProfile(athlete, "R7QA" + i);
            athlete.setPlayerProfile(profile);
            em.persist(profile);
            profiles.add(profile);
            if (i % 4 != 3) {
                em.persist(new PlayerRating(profile, RoleType.ATAQUE, PriorityLevel.PRINCIPAL, BigDecimal.valueOf(i == 0 ? 0 : 91.11)));
                em.persist(new PlayerRating(profile, RoleType.ATAQUE, PriorityLevel.TERCIARIA, BigDecimal.valueOf(i == 0 ? 0 : 51.11)));
                em.persist(new PlayerRating(profile, RoleType.DEFENSA, PriorityLevel.SECUNDARIA, BigDecimal.valueOf(i == 0 ? 0 : 72.22)));
            }
        }
        PlayerProfile owner = profiles.getFirst();
        PlayerProfile outsider = profiles.getLast();
        Map<Integer, Long> teams = new LinkedHashMap<>();
        Team lastTeam = null;
        for (int size : List.of(1, 10, 31, 500)) {
            Team team = new Team("Size" + size, owner);
            em.persist(team);
            lastTeam = team;
            teams.put(size, team.getId());
            for (PlayerProfile profile : profiles.subList(0, size)) {
                em.persist(new TeamMember(team, profile));
            }
            TeamMember inactive = new TeamMember(team, outsider);
            inactive.desactivar();
            em.persist(inactive);
        }
        Team empty = new Team("Empty", owner);
        Team outside = new Team("Outside", outsider);
        Team archived = new Team("Archived", owner);
        archived.setArchived(true);
        em.persist(empty); em.persist(outside); em.persist(archived);
        em.persist(new TeamMember(outside, outsider));
        em.persist(new TeamMember(archived, owner));
        Position position = new Position("Forward");
        em.persist(position);
        Match finished = new Match(MatchMode.CINCO_VS_CINCO, LocalDateTime.now().minusDays(4), owner);
        finished.setEstado(MatchStatus.FINALIZADO);
        Match notFinished = new Match(MatchMode.CINCO_VS_CINCO, LocalDateTime.now().plusDays(4), owner);
        em.persist(finished); em.persist(notFinished);
        for (int i = 0; i < 10; i++) {
            em.persist(new PlayerHistory(finished, profiles.get(i), lastTeam, position, 0, 0, MatchResult.EMPATE, 0));
            em.persist(new PlayerHistory(notFinished, profiles.get(i), lastTeam, position, 0, 0, MatchResult.EMPATE, 0));
        }
        em.flush();
        return new Fixture(profiles.subList(0, 500).stream().map(PlayerProfile::getAtletaUuid).toList(), teams,
                empty.getId(), archived.getId(), outside.getId(), outsider.getAtletaUuid());
    }
}

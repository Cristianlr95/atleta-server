package com.atleta.demo.repository;

import com.atleta.demo.entity.*;
import com.atleta.demo.enums.MatchMode;
import com.atleta.demo.enums.MatchResult;
import com.atleta.demo.enums.MatchStatus;
import com.atleta.demo.enums.RoleType;
import com.atleta.demo.enums.PriorityLevel;
import com.atleta.demo.service.RatingService;
import java.math.BigDecimal;
import com.atleta.demo.service.RankingStatsService;
import com.atleta.demo.service.PlayerAchievementService;
import com.atleta.demo.dto.response.PlayerAchievementResponse;
import com.atleta.demo.enums.EventType;
import com.atleta.demo.enums.PlayerRole;
import com.atleta.demo.enums.MatchTeamSide;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Tests unitarios para PlayerHistoryRepository.
 * Verifica operaciones CRUD y consultas personalizadas.
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
class PlayerHistoryRepositoryTest {

    @Autowired
    private PlayerHistoryRepository playerHistoryRepository;

    @Autowired
    private RankingStatsService rankingStatsService;

    @Autowired
    private PlayerAchievementService playerAchievementService;

    @Autowired
    private MatchEventRepository matchEventRepository;

    @Autowired
    private MatchPlayerRepository matchPlayerRepository;

    @Autowired
    private RatingService ratingService;

    @Autowired
    private PlayerRatingRepository playerRatingRepository;

    @Autowired
    private AthleteRepository athleteRepository;

    @Autowired
    private PlayerProfileRepository playerProfileRepository;

    @Autowired
    private TeamRepository teamRepository;

    @Autowired
    private MatchRepository matchRepository;

    @Autowired
    private PositionRepository positionRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private PlayerProfile testPlayer1;
    private PlayerProfile testPlayer2;
    private Team testTeam1;
    private Team testTeam2;
    private Match testMatch1;
    private Match testMatch2;
    private Position testPosition;
    private PlayerHistory testHistory1;
    private PlayerHistory testHistory2;
    private PlayerHistory testHistory3;

    @BeforeEach
    void setUp() {
        cleanupData();

        // Crear atletas y perfiles
        Athlete athlete1 = new Athlete("player1@example.com", "hash1", "Player One");
        Athlete athlete2 = new Athlete("player2@example.com", "hash2", "Player Two");
        
        athlete1 = athleteRepository.save(athlete1);
        athlete2 = athleteRepository.save(athlete2);

        testPlayer1 = new PlayerProfile(athlete1, "Player1");
        testPlayer2 = new PlayerProfile(athlete2, "Player2");
        
        testPlayer1 = playerProfileRepository.save(testPlayer1);
        testPlayer2 = playerProfileRepository.save(testPlayer2);

        // Crear equipos
        testTeam1 = new Team("Team Alpha", testPlayer1);
        testTeam2 = new Team("Team Beta", testPlayer2);
        
        testTeam1 = teamRepository.save(testTeam1);
        testTeam2 = teamRepository.save(testTeam2);

        // Crear posición
        testPosition = findOrCreatePosition("Delantero");

        // Crear partidos
        testMatch1 = new Match(MatchMode.CINCO_VS_CINCO, LocalDateTime.now().minusDays(1), testPlayer1);
        testMatch1.setEstado(MatchStatus.FINALIZADO);
        
        testMatch2 = new Match(MatchMode.SEIS_VS_SEIS, LocalDateTime.now().minusDays(2), testPlayer2);
        testMatch2.setEstado(MatchStatus.FINALIZADO);
        
        testMatch1 = matchRepository.save(testMatch1);
        testMatch2 = matchRepository.save(testMatch2);

        // Crear historial de jugadores
        testHistory1 = new PlayerHistory(testMatch1, testPlayer1, testTeam1, testPosition, 2, 1, MatchResult.VICTORIA, 50);
        testHistory2 = new PlayerHistory(testMatch1, testPlayer2, testTeam2, testPosition, 1, 0, MatchResult.DERROTA, 20);
        testHistory3 = new PlayerHistory(testMatch2, testPlayer1, testTeam1, testPosition, 0, 2, MatchResult.EMPATE, 30);

        testHistory1 = playerHistoryRepository.save(testHistory1);
        testHistory2 = playerHistoryRepository.save(testHistory2);
        testHistory3 = playerHistoryRepository.save(testHistory3);
    }

    @Test
    void achievementsAreBasedOnImmutableFinalizedCareerHistoryNotRawEventsOrRoster() {
        // Existing fixtures: 2 matches, 2 goals, 3 assists, 1 win, 1 draw.
        Match playedAway = matchRepository.save(finalizedMatch(testPlayer2, 3));
        playerHistoryRepository.save(new PlayerHistory(playedAway, testPlayer1, testTeam2,
                testPosition, 5, 1, MatchResult.VICTORIA, 0));
        Match playedLost = matchRepository.save(finalizedMatch(testPlayer2, 4));
        playerHistoryRepository.save(new PlayerHistory(playedLost, testPlayer1, testTeam2,
                testPosition, 0, 0, MatchResult.DERROTA, 0));
        Match playedWon = matchRepository.save(finalizedMatch(testPlayer1, 5));
        playerHistoryRepository.save(new PlayerHistory(playedWon, testPlayer1, testTeam1,
                testPosition, 0, 0, MatchResult.VICTORIA, 0));

        // Assists are linked to goal events, not emitted as standalone ASISTENCIA events.
        MatchEvent assistedGoal = new MatchEvent(playedAway, EventType.GOL, testPlayer2,
                testTeam2, testPlayer1, testPlayer2);
        assistedGoal.setConfirmedByHome(true);
        assistedGoal.setConfirmedByAway(true);
        matchEventRepository.save(assistedGoal);
        assertThat(matchEventRepository.findAssistsByPlayer(testPlayer1)).isEmpty();

        // A confirmed roster entry alone is not proof of finalized participation.
        Match rosterOnly = matchRepository.save(finalizedMatch(testPlayer2, 6));
        MatchPlayer reserve = new MatchPlayer(rosterOnly, testTeam1, testPlayer1,
                testPosition, PlayerRole.JUGADOR);
        reserve.setConfirmado(true);
        reserve.setTeamSide(MatchTeamSide.LOCAL);
        matchPlayerRepository.save(reserve);

        // Even historical rows linked to unfinished or invalid matches must not inflate medals.
        Match pending = matchRepository.save(new Match(MatchMode.CINCO_VS_CINCO,
                LocalDateTime.now().plusDays(1), testPlayer1));
        playerHistoryRepository.save(new PlayerHistory(pending, testPlayer1, testTeam1,
                testPosition, 99, 99, MatchResult.VICTORIA, 0));
        Match invalid = finalizedMatch(testPlayer1, 7);
        invalid.setEstado(MatchStatus.INVALIDO);
        invalid = matchRepository.save(invalid);
        playerHistoryRepository.save(new PlayerHistory(invalid, testPlayer1, testTeam1,
                testPosition, 99, 99, MatchResult.VICTORIA, 0));

        var achievements = playerAchievementService.getAchievements(testPlayer1.getAtletaUuid());
        var career = rankingStatsService.calculate(List.of(testPlayer1.getAtletaUuid()), null, null)
                .get(testPlayer1.getAtletaUuid());
        assertThat(achievement(achievements, "TOP_ASSIST").getCurrentValue()).isEqualTo(4);
        assertThat(achievement(achievements, "TOP_ASSIST").getNextThreshold()).isEqualTo(5);
        assertThat(achievement(achievements, "TOP_ASSIST").getProgressPercent()).isEqualTo(80);
        assertThat(achievement(achievements, "TOP_SCORER").getCurrentValue()).isEqualTo(7);
        assertThat(achievement(achievements, "MATCH_VETERAN").getCurrentValue()).isEqualTo(5);
        assertThat(achievement(achievements, "MATCH_WINNER").getCurrentValue()).isEqualTo(3);
        assertThat(achievement(achievements, "MATCH_CREATOR").getCurrentValue()).isEqualTo(3);
        assertThat(achievement(achievements, "TOP_ASSIST").getCurrentValue()).isEqualTo(career.assists());
        assertThat(achievement(achievements, "TOP_SCORER").getCurrentValue()).isEqualTo(career.total());
        assertThat(achievement(achievements, "MATCH_VETERAN").getCurrentValue()).isEqualTo(career.matches());
        assertThat(achievement(achievements, "MATCH_WINNER").getCurrentValue()).isEqualTo(career.wins());
    }

    @Test
    void achievementsWithoutEligibleHistoryRemainZero() {
        Athlete newAthlete = athleteRepository.save(new Athlete("nohistory@example.com", "hash", "No History"));
        PlayerProfile newPlayer = playerProfileRepository.save(new PlayerProfile(newAthlete, "NoHistory"));
        assertThat(playerAchievementService.getAchievements(newPlayer.getAtletaUuid()))
                .hasSize(5)
                .allSatisfy(badge -> {
                    assertThat(badge.getCurrentValue()).isZero();
                    assertThat(badge.getProgressPercent()).isZero();
                    assertThat(badge.isUnlocked()).isFalse();
                });
    }

    private Match finalizedMatch(PlayerProfile creator, int daysAgo) {
        Match match = new Match(MatchMode.CINCO_VS_CINCO, LocalDateTime.now().minusDays(daysAgo), creator);
        match.setEstado(MatchStatus.FINALIZADO);
        return match;
    }

    private PlayerAchievementResponse achievement(List<PlayerAchievementResponse> achievements, String code) {
        return achievements.stream().filter(badge -> badge.getCode().equals(code)).findFirst().orElseThrow();
    }
    @Test
    void globalLeaderboardUsesFinalizedHistoryAndExcludesDeletedAccountsBeforeLimit() {
        testMatch1.setRotativeGoalkeeper(true);
        matchRepository.save(testMatch1);
        testPlayer2.getAthlete().setDeletedAt(LocalDateTime.now());
        athleteRepository.save(testPlayer2.getAthlete());
        var pendingAthlete = athleteRepository.save(new Athlete("pending@example.com", "hash", "Pending"));
        var pendingPlayer = playerProfileRepository.save(new PlayerProfile(pendingAthlete, "Pending"));
        var pendingMatch = matchRepository.save(new Match(MatchMode.CINCO_VS_CINCO, LocalDateTime.now(), pendingPlayer));
        playerHistoryRepository.save(new PlayerHistory(pendingMatch, pendingPlayer, testTeam1,
                testPosition, 0, 0, MatchResult.EMPATE, 5));

        var pendingRating = new PlayerRating(pendingPlayer, RoleType.ATAQUE, PriorityLevel.PRINCIPAL, BigDecimal.valueOf(99));
        pendingRating.setMatchesPlayed(7);
        var deletedRating = new PlayerRating(testPlayer2, RoleType.ATAQUE, PriorityLevel.PRINCIPAL, BigDecimal.valueOf(98));
        deletedRating.setMatchesPlayed(4);
        var attack = new PlayerRating(testPlayer1, RoleType.ATAQUE, PriorityLevel.PRINCIPAL, BigDecimal.valueOf(80));
        var keeper = new PlayerRating(testPlayer1, RoleType.ARQUERO, PriorityLevel.SECUNDARIA, BigDecimal.valueOf(70));
        playerRatingRepository.saveAll(List.of(pendingRating, deletedRating, attack, keeper));

        var limited = ratingService.getLeaderboard(null, 1);
        assertThat(limited).singleElement().satisfies(row -> {
            assertThat(row.getPlayerProfileId()).isEqualTo(testPlayer1.getAtletaUuid());
            assertThat(row.getScore()).isEqualByComparingTo(ratingService.calculateHybridOVRBatch(
                    List.of(testPlayer1.getAtletaUuid())).get(testPlayer1.getAtletaUuid()));
            assertThat(row.getMatchesPlayed()).isEqualTo(2);
        });
        assertThat(rankingStatsService.countFinalizedMatches(testPlayer1.getAtletaUuid())).isEqualTo(2);
        assertThat(rankingStatsService.countFinalizedMatches(pendingPlayer.getAtletaUuid())).isZero();
        assertThat(ratingService.getLeaderboard(null, 10)).hasSize(1);
        assertThat(ratingService.getLeaderboard(RoleType.ATAQUE, 10)).hasSize(1);
        assertThat(ratingService.getLeaderboard(RoleType.ARQUERO, 10)).isEmpty();
    }

    @Test
    void aggregatesGoalsForRequestedPlayersSeparatingTeamAndCareer() {
        testMatch1.setMvpUser(testPlayer1);
        matchRepository.saveAndFlush(testMatch1);
        Match other = matchRepository.save(new Match(MatchMode.CINCO_VS_CINCO, LocalDateTime.now(), testPlayer1));
        other.setEstado(MatchStatus.FINALIZADO);
        matchRepository.save(other);
        playerHistoryRepository.save(new PlayerHistory(other, testPlayer1, testTeam2, findOrCreatePosition("Defensa"), 3, 4, MatchResult.VICTORIA, 5));

        var result = playerHistoryRepository.summarizeGoals(List.of(testPlayer1.getAtletaUuid()), testTeam1.getId());
        assertThat(result).hasSize(1);
        assertThat(result.getFirst().getPlayerUuid()).isEqualTo(testPlayer1.getAtletaUuid());
        assertThat(result.getFirst().getTeamGoals()).isEqualTo(2L);
        assertThat(result.getFirst().getTotalGoals()).isEqualTo(5L);
        assertThat(result.getFirst().getTeamMatches()).isEqualTo(2L);
        assertThat(result.getFirst().getTeamAssists()).isEqualTo(3L);
        assertThat(result.getFirst().getTotalAssists()).isEqualTo(7L);
        var careerGoals = playerHistoryRepository.summarizeRankingGoals(List.of(testPlayer1.getAtletaUuid()), -1L);
        assertThat(careerGoals).hasSize(2);
        assertThat(rankingStatsService.calculate(List.of(testPlayer1.getAtletaUuid()), testTeam2.getId(), null)
                .get(testPlayer1.getAtletaUuid()).assists()).isEqualTo(4L);
        assertThat(playerHistoryRepository.summarizeRankingGoals(List.of(testPlayer1.getAtletaUuid()), testTeam1.getId()).getFirst().getGoals()).isEqualTo(2L);
        assertThat(playerHistoryRepository.summarizeRankingGoals(List.of(testPlayer1.getAtletaUuid()), testTeam2.getId()).getFirst().getMvps()).isZero();
        var careerStats = rankingStatsService.calculate(List.of(testPlayer1.getAtletaUuid()), null, RoleType.ATAQUE).get(testPlayer1.getAtletaUuid());
        assertThat(careerStats.total()).isEqualTo(5L);
        assertThat(careerStats.assists()).isEqualTo(7L);
        assertThat(careerStats.roleAssists()).isEqualTo(3L);
        assertThat(careerStats.matches()).isEqualTo(3L);
        assertThat(careerStats.wins()).isEqualTo(2L);
        assertThat(careerStats.losses()).isZero();
        assertThat(careerStats.draws()).isEqualTo(1L);
        assertThat(careerStats.role()).isEqualTo(2L);
        assertThat(careerStats.mvpRole()).isEqualTo(1L);
        assertThat(careerStats.roleResults()).containsExactly("EMPATE", "VICTORIA");
        assertThat(careerStats.mvpTotal()).isEqualTo(1L);
        assertThat(careerStats.recentResults()).containsExactly("EMPATE", "VICTORIA", "VICTORIA");
        var teamStats = rankingStatsService.calculate(List.of(testPlayer1.getAtletaUuid()), testTeam1.getId(), null).get(testPlayer1.getAtletaUuid());
        assertThat(teamStats.total()).isEqualTo(2L);
        assertThat(teamStats.matches()).isEqualTo(2L);
        assertThat(teamStats.wins()).isEqualTo(1L);
        assertThat(teamStats.draws()).isEqualTo(1L);
        assertThat(teamStats.mvpTotal()).isEqualTo(1L);
        assertThat(teamStats.recentResults()).containsExactly("EMPATE", "VICTORIA");
        testMatch1.setMvpUser(testPlayer2);
        matchRepository.saveAndFlush(testMatch1);
        assertThat(playerHistoryRepository.summarizeRankingGoals(List.of(testPlayer1.getAtletaUuid()), -1L))
                .allSatisfy(group -> assertThat(group.getMvps()).isZero());
        var recentCareer = playerHistoryRepository.findRecentRankingResults(List.of(testPlayer1.getAtletaUuid()));
        assertThat(recentCareer).hasSize(3);
        assertThat(recentCareer.stream().map(PlayerHistoryRepository.RankingResult::getMatchId)).contains(testMatch1.getId(), testMatch2.getId(), other.getId());
        assertThat(playerHistoryRepository.findRecentRankingTeamResults(List.of(testPlayer1.getAtletaUuid()), testTeam1.getId())).hasSize(2);

        var withoutTeamHistory = playerHistoryRepository.summarizeGoals(List.of(testPlayer2.getAtletaUuid()), testTeam1.getId()).getFirst();
        assertThat(withoutTeamHistory.getTeamMatches()).isZero();
        assertThat(withoutTeamHistory.getTotalGoals()).isEqualTo(1L);

        testMatch1.setEstado(MatchStatus.INVALIDO);
        matchRepository.saveAndFlush(testMatch1);
        var filtered = playerHistoryRepository.summarizeGoals(List.of(testPlayer1.getAtletaUuid()), testTeam1.getId()).getFirst();
        assertThat(filtered.getTeamGoals()).isZero();
        assertThat(filtered.getTotalGoals()).isEqualTo(3L);
        assertThat(filtered.getTeamMatches()).isEqualTo(1L);
        var filteredStats = rankingStatsService.calculate(List.of(testPlayer1.getAtletaUuid()), testTeam1.getId(), null).get(testPlayer1.getAtletaUuid());
        assertThat(filteredStats.matches()).isEqualTo(1L);
        assertThat(filteredStats.wins()).isZero();
        assertThat(filteredStats.draws()).isEqualTo(1L);
        assertThat(playerHistoryRepository.findRecentRankingResults(List.of(testPlayer1.getAtletaUuid()))).hasSize(2);

        assertThat(playerHistoryRepository.summarizeGoals(List.of(java.util.UUID.randomUUID()), testTeam1.getId())).isEmpty();
        var away = playerHistoryRepository.summarizeGoals(List.of(testPlayer2.getAtletaUuid()), testTeam1.getId());
        assertThat(away).isEmpty();
    }

    @Test
    void recentRankingResultsAreLimitedToFivePerPlayerAndPosition() {
        for (int day = 1; day <= 6; day++) {
            Match match = new Match(MatchMode.CINCO_VS_CINCO, LocalDateTime.of(2030, 1, day, 12, 0), testPlayer1);
            match.setEstado(MatchStatus.FINALIZADO);
            match = matchRepository.save(match);
            playerHistoryRepository.save(new PlayerHistory(match, testPlayer1, testTeam1, testPosition, 0, 0, MatchResult.EMPATE, 0));
        }
        var results = playerHistoryRepository.findRecentRankingResults(List.of(testPlayer1.getAtletaUuid()));
        assertThat(results).hasSize(5);
        assertThat(results.stream().map(PlayerHistoryRepository.RankingResult::getMatchDate))
                .doesNotContain(LocalDateTime.of(2030, 1, 1, 12, 0))
                .contains(LocalDateTime.of(2030, 1, 6, 12, 0));
    }

    @Test
    void testFindByPlayerOrderByCreatedAtDesc_ValidPlayer_ReturnsPlayerHistory() {
        // When
        List<PlayerHistory> results = playerHistoryRepository.findByPlayerOrderByCreatedAtDesc(testPlayer1);

        // Then
        assertThat(results).hasSize(2);
        assertThat(results.get(0).getCreatedAt()).isAfterOrEqualTo(results.get(1).getCreatedAt());
    }

    @Test
    void testFindByMatch_ValidMatch_ReturnsMatchHistory() {
        // When
        List<PlayerHistory> results = playerHistoryRepository.findByMatch(testMatch1);

        // Then
        assertThat(results).hasSize(2);
        assertThat(results).extracting(PlayerHistory::getPlayer)
                .containsExactlyInAnyOrder(testPlayer1, testPlayer2);
    }

    @Test
    void testFindByMatchAndPlayer_ValidMatchAndPlayer_ReturnsSpecificHistory() {
        // When
        Optional<PlayerHistory> result = playerHistoryRepository.findByMatchAndPlayer(testMatch1, testPlayer1);

        // Then
        assertThat(result).isPresent();
        assertThat(result.get().getGoles()).isEqualTo(2);
        assertThat(result.get().getAsistencias()).isEqualTo(1);
    }

    @Test
    void testFindByPlayerAndTeamOrderByCreatedAtDesc_ValidPlayerAndTeam_ReturnsHistory() {
        // When
        List<PlayerHistory> results = playerHistoryRepository.findByPlayerAndTeamOrderByCreatedAtDesc(testPlayer1, testTeam1);

        // Then
        assertThat(results).hasSize(2);
        assertThat(results).allMatch(h -> h.getPlayer().equals(testPlayer1));
        assertThat(results).allMatch(h -> h.getTeam().equals(testTeam1));
    }

    @Test
    void testFindByPlayerAndResultado_ValidPlayerAndResult_ReturnsMatchingHistory() {
        // When
        List<PlayerHistory> results = playerHistoryRepository.findByPlayerAndResultado(testPlayer1, MatchResult.VICTORIA);

        // Then
        assertThat(results).hasSize(1);
        assertThat(results.get(0).getResultado()).isEqualTo(MatchResult.VICTORIA);
        assertThat(results.get(0).getGoles()).isEqualTo(2);
    }

    @Test
    void testFindByPlayerAndPosition_ValidPlayerAndPosition_ReturnsHistory() {
        // When
        List<PlayerHistory> results = playerHistoryRepository.findByPlayerAndPosition(testPlayer1, testPosition);

        // Then
        assertThat(results).hasSize(2);
        assertThat(results).allMatch(h -> h.getPosition().equals(testPosition));
    }

    @Test
    void testCountVictoriesByPlayer_ValidPlayer_ReturnsCorrectCount() {
        // When
        long victories = playerHistoryRepository.countVictoriesByPlayer(testPlayer1);

        // Then
        assertThat(victories).isEqualTo(1);
    }

    @Test
    void testCountDefeatsByPlayer_ValidPlayer_ReturnsCorrectCount() {
        // When
        long defeats = playerHistoryRepository.countDefeatsByPlayer(testPlayer2);

        // Then
        assertThat(defeats).isEqualTo(1);
    }

    @Test
    void testCountDrawsByPlayer_ValidPlayer_ReturnsCorrectCount() {
        // When
        long draws = playerHistoryRepository.countDrawsByPlayer(testPlayer1);

        // Then
        assertThat(draws).isEqualTo(1);
    }

    @Test
    void testGetTotalGoalsByPlayer_ValidPlayer_ReturnsCorrectTotal() {
        // When
        Long totalGoals = playerHistoryRepository.getTotalGoalsByPlayer(testPlayer1);

        // Then
        assertThat(totalGoals).isEqualTo(2); // 2 + 0 = 2
    }

    @Test
    void testGetTotalAssistsByPlayer_ValidPlayer_ReturnsCorrectTotal() {
        // When
        Long totalAssists = playerHistoryRepository.getTotalAssistsByPlayer(testPlayer1);

        // Then
        assertThat(totalAssists).isEqualTo(3); // 1 + 2 = 3
    }

    @Test
    void testGetTotalXpByPlayer_ValidPlayer_ReturnsCorrectTotal() {
        // When
        Long totalXp = playerHistoryRepository.getTotalXpByPlayer(testPlayer1);

        // Then
        assertThat(totalXp).isEqualTo(80); // 50 + 30 = 80
    }

    @Test
    void testFindTopScorersByTotalGoals_ReturnsPlayersOrderedByGoals() {
        // When
        List<PlayerProfile> topScorers = playerHistoryRepository.findTopScorersByTotalGoals();

        // Then
        assertThat(topScorers).hasSize(2);
        // testPlayer1 should be first (2 goals total) vs testPlayer2 (1 goal total)
        assertThat(topScorers.get(0)).isEqualTo(testPlayer1);
    }

    @Test
    void testFindTopAssistersByTotalAssists_ReturnsPlayersOrderedByAssists() {
        // When
        List<PlayerProfile> topAssisters = playerHistoryRepository.findTopAssistersByTotalAssists();

        // Then
        assertThat(topAssisters).hasSize(2);
        // testPlayer1 should be first (3 assists total) vs testPlayer2 (0 assists total)
        assertThat(topAssisters.get(0)).isEqualTo(testPlayer1);
    }

    @Test
    void testFindMostActivePlayersByMatchCount_ReturnsPlayersOrderedByMatches() {
        // When
        List<PlayerProfile> mostActive = playerHistoryRepository.findMostActivePlayersByMatchCount();

        // Then
        assertThat(mostActive).hasSize(2);
        // testPlayer1 should be first (2 matches) vs testPlayer2 (1 match)
        assertThat(mostActive.get(0)).isEqualTo(testPlayer1);
    }

    @Test
    void testFindByCreatedAtBetween_ValidRange_ReturnsHistoryInRange() {
        // Given
        LocalDateTime start = LocalDateTime.now().minusDays(3);
        LocalDateTime end = LocalDateTime.now();

        // When
        List<PlayerHistory> results = playerHistoryRepository.findByCreatedAtBetween(start, end);

        // Then
        assertThat(results).hasSize(3);
    }

    @Test
    void testFindByPlayerAtletaUuidOrderByCreatedAtDesc_ValidUuid_ReturnsHistory() {
        // When
        List<PlayerHistory> results = playerHistoryRepository.findByPlayerAtletaUuidOrderByCreatedAtDesc(testPlayer1.getAtletaUuid());

        // Then
        assertThat(results).hasSize(2);
        assertThat(results).allMatch(h -> h.getPlayer().getAtletaUuid().equals(testPlayer1.getAtletaUuid()));
    }

    @Test
    void testGetCompleteStatsByPlayer_ValidPlayer_ReturnsCompleteStats() {
        // When
        Object[] stats = playerHistoryRepository.getCompleteStatsByPlayer(testPlayer1);
        Object[] values = stats.length == 1 && stats[0] instanceof Object[] nestedStats
                ? nestedStats
                : stats;

        // Then
        assertThat(values).hasSize(7);
        assertThat(values[0]).isEqualTo(2L); // partidos
        assertThat(values[1]).isEqualTo(1L); // victorias
        assertThat(values[2]).isEqualTo(0L); // derrotas
        assertThat(values[3]).isEqualTo(1L); // empates
        assertThat(values[4]).isEqualTo(2L); // goles
        assertThat(values[5]).isEqualTo(3L); // asistencias
        assertThat(values[6]).isEqualTo(80L); // xp total
    }

    @Test
    void testFindMatchesWithGoalsByPlayer_ValidPlayer_ReturnsMatchesWithGoals() {
        // When
        List<PlayerHistory> results = playerHistoryRepository.findMatchesWithGoalsByPlayer(testPlayer1);

        // Then
        assertThat(results).hasSize(1);
        assertThat(results.get(0).getGoles()).isGreaterThan(0);
    }

    @Test
    void testFindMatchesWithAssistsByPlayer_ValidPlayer_ReturnsMatchesWithAssists() {
        // When
        List<PlayerHistory> results = playerHistoryRepository.findMatchesWithAssistsByPlayer(testPlayer1);

        // Then
        assertThat(results).hasSize(2);
        assertThat(results).allMatch(h -> h.getAsistencias() > 0);
    }

    @Test
    void testFindBestMatchesByPlayer_ValidPlayer_ReturnsMatchesOrderedByPerformance() {
        // When
        List<PlayerHistory> results = playerHistoryRepository.findBestMatchesByPlayer(testPlayer1);

        // Then
        assertThat(results).hasSize(2);
        // First match should have higher goals + assists (2+1=3 vs 0+2=2)
        assertThat(results.get(0).getGoles() + results.get(0).getAsistencias())
                .isGreaterThanOrEqualTo(results.get(1).getGoles() + results.get(1).getAsistencias());
    }

    @Test
    void testGetWinPercentageByPlayer_ValidPlayer_ReturnsCorrectPercentage() {
        // When
        Double winPercentage = playerHistoryRepository.getWinPercentageByPlayer(testPlayer1);

        // Then
        assertThat(winPercentage).isEqualTo(0.5); // 1 victory out of 2 matches = 50%
    }

    @Test
    void testSaveAndFindById_ValidHistory_SavesAndRetrievesCorrectly() {
        // Given
        PlayerHistory newHistory = new PlayerHistory(testMatch2, testPlayer2, testTeam2, testPosition, 3, 1, MatchResult.VICTORIA, 60);

        // When
        PlayerHistory saved = playerHistoryRepository.save(newHistory);
        Optional<PlayerHistory> found = playerHistoryRepository.findById(saved.getId());

        // Then
        assertThat(saved.getId()).isNotNull();
        assertThat(found).isPresent();
        assertThat(found.get().getGoles()).isEqualTo(3);
        assertThat(found.get().getAsistencias()).isEqualTo(1);
        assertThat(found.get().getResultado()).isEqualTo(MatchResult.VICTORIA);
    }

    @Test
    void testFindAll_ReturnsAllHistory() {
        // When
        List<PlayerHistory> results = playerHistoryRepository.findAll();

        // Then
        assertThat(results).hasSize(3);
    }

    @Test
    void testDeleteById_ExistingHistory_DeletesSuccessfully() {
        // Given
        Long historyId = testHistory1.getId();

        // When
        playerHistoryRepository.deleteById(historyId);

        // Then
        Optional<PlayerHistory> found = playerHistoryRepository.findById(historyId);
        assertThat(found).isEmpty();
        assertThat(playerHistoryRepository.count()).isEqualTo(2);
    }

    private Position findOrCreatePosition(String name) {
        return positionRepository.findByNombre(name)
                .orElseGet(() -> {
                    Position position = new Position();
                    position.setNombre(name);
                    return positionRepository.save(position);
                });
    }

    private void cleanupData() {
        String[] statements = {
                "DELETE FROM player_history",
                "DELETE FROM match_players",
                "DELETE FROM match_events",
                "DELETE FROM trust_logs",
                "DELETE FROM match_teams",
                "DELETE FROM matches",
                "DELETE FROM team_members",
                "DELETE FROM team_stats",
                "DELETE FROM teams",
                "DELETE FROM player_positions",
                "DELETE FROM player_profiles",
                "DELETE FROM athletes"
        };

        for (String statement : statements) {
            jdbcTemplate.execute(statement);
        }
    }
}

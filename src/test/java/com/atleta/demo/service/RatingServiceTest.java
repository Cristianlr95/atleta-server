package com.atleta.demo.service;

import com.atleta.demo.dto.request.PlayerPerformanceDto;
import com.atleta.demo.dto.request.RotativeGoalkeeperRequest;
import com.atleta.demo.entity.Match;
import com.atleta.demo.entity.PlayerProfile;
import com.atleta.demo.entity.PlayerRating;
import com.atleta.demo.entity.RatingHistory;
import com.atleta.demo.enums.MatchResultType;
import com.atleta.demo.enums.PriorityLevel;
import com.atleta.demo.enums.RoleType;
import com.atleta.demo.exception.InvalidPlayerDataException;
import com.atleta.demo.repository.MatchRepository;
import com.atleta.demo.repository.PlayerPositionRepository;
import com.atleta.demo.repository.PlayerProfileRepository;
import com.atleta.demo.repository.PlayerRatingRepository;
import com.atleta.demo.repository.RatingHistoryRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.ArgumentCaptor;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Pruebas unitarias para RatingService.
 * Verifica la funcionalidad basica del servicio de calificaciones.
 */
@ExtendWith(MockitoExtension.class)
@TestInstance(TestInstance.Lifecycle.PER_METHOD)
class RatingServiceTest {

    @Mock
    private RatingCalculationEngine calculationEngine;

    @Mock
    private PlayerRatingRepository playerRatingRepository;

    @Mock
    private RatingHistoryRepository ratingHistoryRepository;

    @Mock
    private PlayerProfileRepository playerProfileRepository;

    @Mock
    private PlayerPositionRepository playerPositionRepository;

    @Mock
    private MatchRepository matchRepository;

    @Mock
    private RankingStatsService rankingGoalsService;

    private RatingService ratingService;

    @Test
    void rotativeRatingsUseOnlyProvidedPlayersAndTheirOwnResults() {
        Match match = new Match();
        PlayerProfile home = new PlayerProfile();
        home.setAtletaUuid(UUID.randomUUID());
        PlayerProfile away = new PlayerProfile();
        away.setAtletaUuid(UUID.randomUUID());
        PlayerRating homeRating = new PlayerRating(home, RoleType.ARQUERO, PriorityLevel.PRINCIPAL);
        homeRating.setMatchesPlayed(1);
        PlayerRating awayRating = new PlayerRating(away, RoleType.ARQUERO, PriorityLevel.TERCIARIA);
        when(playerRatingRepository.findByPlayerProfileIdAndRoleType(home.getAtletaUuid(), RoleType.ARQUERO))
                .thenReturn(List.of(homeRating));
        when(playerRatingRepository.findByPlayerProfileIdAndRoleType(away.getAtletaUuid(), RoleType.ARQUERO))
                .thenReturn(List.of(awayRating));
        when(calculationEngine.calculateRotativeGoalkeeperRating(any())).thenReturn(BigDecimal.valueOf(75));
        PlayerPerformanceDto homePerformance = new PlayerPerformanceDto();
        homePerformance.setPlayerProfileId(home.getAtletaUuid());
        homePerformance.setRoleType(RoleType.ARQUERO);
        homePerformance.setPriorityLevel(PriorityLevel.PRINCIPAL);
        homePerformance.setMatchResult(MatchResultType.GANADO);
        PlayerPerformanceDto awayPerformance = new PlayerPerformanceDto();
        awayPerformance.setPlayerProfileId(away.getAtletaUuid());
        awayPerformance.setMatchResult(MatchResultType.PERDIDO);

        ratingService.updateConfirmedRotativeGoalkeeperRatings(match, List.of(homePerformance, awayPerformance));

        ArgumentCaptor<RotativeGoalkeeperRequest> calculations = ArgumentCaptor.forClass(RotativeGoalkeeperRequest.class);
        verify(calculationEngine, org.mockito.Mockito.times(2)).calculateRotativeGoalkeeperRating(calculations.capture());
        assertEquals(MatchResultType.GANADO, calculations.getAllValues().get(0).getMatchResult());
        assertEquals(MatchResultType.PERDIDO, calculations.getAllValues().get(1).getMatchResult());
        ArgumentCaptor<RatingHistory> histories = ArgumentCaptor.forClass(RatingHistory.class);
        verify(ratingHistoryRepository, org.mockito.Mockito.times(2)).save(histories.capture());
        assertEquals(homeRating, histories.getAllValues().get(0).getPlayerRating());
        assertEquals(awayRating, histories.getAllValues().get(1).getPlayerRating());
        assertTrue(histories.getAllValues().stream().allMatch(RatingHistory::getRotativeGoalkeeperMode));
        assertEquals(1, homeRating.getMatchesPlayed());
        assertEquals(1, awayRating.getMatchesPlayed());
    }

    @Test
    void rotativeRatingCreatesTheGoalkeeperRoleWhenMissing() {
        PlayerProfile player = new PlayerProfile();
        player.setAtletaUuid(UUID.randomUUID());
        PlayerPerformanceDto performance = new PlayerPerformanceDto();
        performance.setPlayerProfileId(player.getAtletaUuid());
        performance.setMatchResult(MatchResultType.EMPATE);
        when(playerRatingRepository.findByPlayerProfileIdAndRoleType(player.getAtletaUuid(), RoleType.ARQUERO))
                .thenReturn(List.of());
        when(playerProfileRepository.findById(player.getAtletaUuid())).thenReturn(Optional.of(player));
        when(playerRatingRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(calculationEngine.calculateRotativeGoalkeeperRating(any())).thenReturn(BigDecimal.valueOf(50));

        ratingService.updateConfirmedRotativeGoalkeeperRatings(new Match(), List.of(performance));

        ArgumentCaptor<RatingHistory> history = ArgumentCaptor.forClass(RatingHistory.class);
        verify(ratingHistoryRepository).save(history.capture());
        assertEquals(RoleType.ARQUERO, history.getValue().getPlayerRating().getRoleType());
        assertEquals(PriorityLevel.TERCIARIA, history.getValue().getPlayerRating().getPriorityLevel());
    }

    @BeforeEach
    void setUp() {
        ratingService = new RatingService(
                calculationEngine,
                playerRatingRepository,
                ratingHistoryRepository,
                playerProfileRepository,
                playerPositionRepository,
                matchRepository,
                rankingGoalsService
        );
    }

    @Test
    void leaderboardReturnsCareerAndFilteredRoleGoals() {
        var id = UUID.randomUUID();
        var player = new PlayerProfile();
        player.setAtletaUuid(id);
        player.setAlias("Jugador");
        var rating = new PlayerRating(player, RoleType.ATAQUE, PriorityLevel.PRINCIPAL, BigDecimal.valueOf(70));
        when(playerRatingRepository.findByRoleType(RoleType.ATAQUE)).thenReturn(List.of(rating));
        when(rankingGoalsService.calculate(List.of(id), null, RoleType.ATAQUE))
                .thenReturn(Map.of(id, new RankingStatsService.Goals(5L, 3L, 0L, 0L,
                        List.of(), List.of(), 7L, 4L, 2L, 1L, 3L, 1L, 1L, 1L)));
        var rows = ratingService.getLeaderboard(RoleType.ATAQUE, 10);
        assertEquals(5L, rows.getFirst().getGoalsScored());
        assertEquals(3L, rows.getFirst().getGoalsForRole());
        assertEquals(3, rows.getFirst().getMatchesPlayed());
        assertEquals(1L, rows.getFirst().getWins());
        assertEquals(1L, rows.getFirst().getLosses());
        assertEquals(1L, rows.getFirst().getDraws());
        org.mockito.Mockito.verifyNoInteractions(ratingHistoryRepository);
    }

    @Test
    void roleLeaderboardExcludesBaseAndOtherRoleHistoryBeforeLimitAndBreaksTies() {
        var base = rankingPlayer("44444444-4444-4444-4444-444444444444", "Base");
        var otherRole = rankingPlayer("33333333-3333-3333-3333-333333333333", "Other");
        var beta = rankingPlayer("22222222-2222-2222-2222-222222222222", "alpha");
        var alpha = rankingPlayer("11111111-1111-1111-1111-111111111111", "Alpha");
        var baseRating = rankingRating(base, RoleType.ATAQUE, 95, 0);
        var otherRating = rankingRating(otherRole, RoleType.ATAQUE, 90, 7);
        var betaRating = rankingRating(beta, RoleType.ATAQUE, 80, 1);
        var alphaRating = rankingRating(alpha, RoleType.ATAQUE, 80, 1);
        var lowerAlphaRating = new PlayerRating(alpha, RoleType.ATAQUE, PriorityLevel.SECUNDARIA, BigDecimal.valueOf(70));
        when(playerRatingRepository.findByRoleType(RoleType.ATAQUE))
                .thenReturn(List.of(betaRating, lowerAlphaRating, otherRating, alphaRating, baseRating));
        var ids = List.of(base.getAtletaUuid(), otherRole.getAtletaUuid(), alpha.getAtletaUuid(), beta.getAtletaUuid());
        var played = new RankingStatsService.Goals(0L, 0L, 0L, 0L,
                List.of(), List.of(), 1L, 1L, 0L, 0L, 1L, 1L, 0L, 0L);
        var other = new RankingStatsService.Goals(0L, null, 0L, null,
                List.of(), null, 7L, 7L, 0L, 0L, 0L, 0L, 0L, 0L);
        when(rankingGoalsService.calculate(ids, null, RoleType.ATAQUE))
                .thenReturn(Map.of(alpha.getAtletaUuid(), played, beta.getAtletaUuid(), played,
                        otherRole.getAtletaUuid(), other));

        var limited = ratingService.getLeaderboard(RoleType.ATAQUE, 1);
        assertEquals(1, limited.size());
        assertEquals(alpha.getAtletaUuid(), limited.getFirst().getPlayerProfileId());
        assertEquals(0, BigDecimal.valueOf(80).compareTo(limited.getFirst().getScore()));
        var all = ratingService.getLeaderboard(RoleType.ATAQUE, 10);
        assertEquals(List.of(alpha.getAtletaUuid(), beta.getAtletaUuid()),
                all.stream().map(row -> row.getPlayerProfileId()).toList());
        verify(rankingGoalsService, org.mockito.Mockito.times(2)).calculate(ids, null, RoleType.ATAQUE);
    }

    @Test
    void globalLeaderboardCountsFinalizedHistoryInsteadOfRatingCounters() {
        var player = rankingPlayer("11111111-1111-1111-1111-111111111111", "Alpha");
        var missing = rankingPlayer("22222222-2222-2222-2222-222222222222", "Beta");
        var first = rankingRating(player, RoleType.ATAQUE, 80, 1);
        var second = rankingRating(missing, RoleType.ATAQUE, 70, 9);
        var ids = List.of(player.getAtletaUuid(), missing.getAtletaUuid());
        when(playerRatingRepository.findRatingsForGlobalLeaderboard()).thenReturn(List.of(first, second));
        when(rankingGoalsService.calculate(ids, null, null)).thenReturn(Map.of(player.getAtletaUuid(),
                new RankingStatsService.Goals(4L, null, 1L, null, List.of(), null, 3L, 1L, 1L, 1L)));
        var rows = ratingService.getLeaderboard(null, 10);
        assertEquals(3, rows.getFirst().getMatchesPlayed());
        assertEquals(1L, rows.getFirst().getWins());
        assertEquals(1L, rows.getFirst().getLosses());
        assertEquals(1L, rows.getFirst().getDraws());
        assertEquals(0, rows.get(1).getMatchesPlayed());
        org.mockito.Mockito.verifyNoInteractions(ratingHistoryRepository);
    }

    @Test
    void globalLeaderboardUsesHybridOvrBeforeLimit() {
        PlayerProfile alpha = rankingPlayer("11111111-1111-1111-1111-111111111111", "Alpha");
        PlayerProfile beta = rankingPlayer("22222222-2222-2222-2222-222222222222", "Beta");
        var aHigh = rankingRating(alpha, RoleType.ATAQUE, 90, 1);
        var aLow = rankingRating(alpha, RoleType.DEFENSA, 40, 0);
        var aOther = rankingRating(alpha, RoleType.ARQUERO, 40, 0);
        var bHigh = rankingRating(beta, RoleType.ATAQUE, 80, 1);
        var bOther = rankingRating(beta, RoleType.DEFENSA, 80, 0);
        var bThird = rankingRating(beta, RoleType.ARQUERO, 80, 0);
        var ids = List.of(alpha.getAtletaUuid(), beta.getAtletaUuid());
        when(playerRatingRepository.findRatingsForGlobalLeaderboard()).thenReturn(List.of(aHigh, aLow, aOther, bHigh, bOther, bThird));

        var limited = ratingService.getLeaderboard(null, 1);
        assertEquals(1, limited.size());
        assertEquals(beta.getAtletaUuid(), limited.getFirst().getPlayerProfileId());
        assertEquals(new BigDecimal("80.00"), limited.getFirst().getScore());
        assertEquals(limited.getFirst().getScore(), limited.getFirst().getRating());

        var all = ratingService.getLeaderboard(null, 10);
        assertEquals(List.of(beta.getAtletaUuid(), alpha.getAtletaUuid()),
                all.stream().map(row -> row.getPlayerProfileId()).toList());
        assertEquals(new BigDecimal("70.00"), all.get(1).getScore());
        verify(playerRatingRepository, org.mockito.Mockito.never()).findByPlayerProfileIds(any());
    }

    @Test
    void globalLeaderboardOrdersEqualOvrByAliasThenUuidAndDeduplicatesPlayers() {
        PlayerProfile z = rankingPlayer("33333333-3333-3333-3333-333333333333", "Zulu");
        PlayerProfile b = rankingPlayer("22222222-2222-2222-2222-222222222222", "alpha");
        PlayerProfile a = rankingPlayer("11111111-1111-1111-1111-111111111111", "Alpha");
        var zr = rankingRating(z, RoleType.ATAQUE, 80, 1);
        var br = rankingRating(b, RoleType.ATAQUE, 80, 1);
        var ar = rankingRating(a, RoleType.ATAQUE, 80, 1);
        var ar2 = rankingRating(a, RoleType.DEFENSA, 80, 1);
        var active = List.of(zr, br, ar2, ar);
        when(playerRatingRepository.findRatingsForGlobalLeaderboard()).thenReturn(active);
        var rows = ratingService.getLeaderboard(null, 10);
        assertEquals(List.of(a.getAtletaUuid(), b.getAtletaUuid(), z.getAtletaUuid()),
                rows.stream().map(row -> row.getPlayerProfileId()).toList());
    }

    @Test
    void roleSnapshotCountsEligibleViewerBeyondMaximumLimitAndExcludesNoRoleHistory() {
        var players = java.util.stream.IntStream.rangeClosed(1, 221)
                .mapToObj(i -> rankingPlayer(new UUID(0L, i).toString(), String.format("Player%03d", i)))
                .toList();
        var ratings = players.stream().map(p -> rankingRating(p, RoleType.ATAQUE, 80, 1)).toList();
        var ids = players.stream().map(PlayerProfile::getAtletaUuid).toList();
        var played = new RankingStatsService.Goals(0L, 0L, 0L, 0L,
                List.of(), List.of(), 1L, 1L, 0L, 0L, 1L, 1L, 0L, 0L);
        var eligible = ids.subList(0, 220).stream().collect(java.util.stream.Collectors.toMap(id -> id, id -> played));
        when(playerRatingRepository.findByRoleType(RoleType.ATAQUE)).thenReturn(ratings);
        when(rankingGoalsService.calculate(ids, null, RoleType.ATAQUE)).thenReturn(eligible);
        var snapshot = ratingService.getLeaderboardSnapshot(RoleType.ATAQUE, 500, ids.get(219));
        assertEquals(200, snapshot.entries().size());
        assertEquals(220, snapshot.position().rank());
        assertEquals(220, snapshot.position().totalEligible());
        assertEquals(0, BigDecimal.valueOf(80).compareTo(snapshot.position().score()));
        var unranked = ratingService.getLeaderboardSnapshot(RoleType.ATAQUE, null, ids.get(220));
        assertEquals(50, unranked.entries().size());
        assertEquals(null, unranked.position().rank());
        assertEquals(220, unranked.position().totalEligible());
        assertEquals("NO_ELIGIBLE_ROLE_HISTORY", unranked.position().unrankedReason());
    }

    @Test
    void globalSnapshotReportsViewerBeyondDefaultLimitUsingCanonicalTieOrder() {
        var players = java.util.stream.IntStream.rangeClosed(1, 55)
                .mapToObj(i -> rankingPlayer(new UUID(0L, i).toString(), String.format("Player%03d", i)))
                .toList();
        var ratings = players.stream().map(p -> rankingRating(p, RoleType.ATAQUE, 80, 1)).toList();
        var ids = players.stream().map(PlayerProfile::getAtletaUuid).toList();
        when(playerRatingRepository.findRatingsForGlobalLeaderboard()).thenReturn(ratings);
        var snapshot = ratingService.getLeaderboardSnapshot(null, null, ids.get(54));
        assertEquals(50, snapshot.entries().size());
        assertEquals(55, snapshot.position().rank());
        assertEquals(55, snapshot.position().totalEligible());
        assertEquals(new BigDecimal("80.00"), snapshot.position().score());
        var unranked = ratingService.getLeaderboardSnapshot(null, null, UUID.randomUUID());
        assertEquals(null, unranked.position().rank());
        assertEquals("NO_ELIGIBLE_GLOBAL_HISTORY", unranked.position().unrankedReason());
    }

    private PlayerProfile rankingPlayer(String uuid, String alias) {
        PlayerProfile player = new PlayerProfile();
        player.setAtletaUuid(UUID.fromString(uuid));
        player.setAlias(alias);
        return player;
    }

    private PlayerRating rankingRating(PlayerProfile player, RoleType role, int score, int matches) {
        PlayerRating rating = new PlayerRating(player, role, PriorityLevel.PRINCIPAL, BigDecimal.valueOf(score));
        rating.setMatchesPlayed(matches);
        return rating;
    }

    @Test
    void overallEndpointPreservesOriginalRoleBreakdownAndUsesOneRatingSnapshot() {
        var player = rankingPlayer("11111111-1111-1111-1111-111111111111", "Snapshot");
        UUID id = player.getAtletaUuid();
        // Repository order is by role then priority, not by current score.
        var rows = List.of(
                new PlayerRating(player, RoleType.ARQUERO, PriorityLevel.PRINCIPAL, new BigDecimal("81.11")),
                new PlayerRating(player, RoleType.ARQUERO, PriorityLevel.SECUNDARIA, new BigDecimal("72.22")),
                new PlayerRating(player, RoleType.ATAQUE, PriorityLevel.PRINCIPAL, new BigDecimal("90.55")),
                new PlayerRating(player, RoleType.ATAQUE, PriorityLevel.TERCIARIA, new BigDecimal("51.11")),
                new PlayerRating(player, RoleType.DEFENSA, PriorityLevel.PRINCIPAL, new BigDecimal("90.55")));
        when(playerRatingRepository.findByPlayerProfileId(id)).thenAnswer(invocation -> new java.util.ArrayList<>(rows));
        when(playerProfileRepository.findById(id)).thenReturn(Optional.of(player));
        when(rankingGoalsService.countFinalizedMatches(id)).thenReturn(3L);

        var controller = new com.atleta.demo.controller.RatingController(ratingService, playerProfileRepository);
        var result = controller.getOverallRating(id, null);
        assertEquals(200, result.getStatusCode().value());
        var response = result.getBody();
        assertEquals("Snapshot", response.getAlias());
        assertEquals(new BigDecimal("86.60"), response.getHybridOVR());
        assertEquals(new BigDecimal("81.27"), response.getWeightedOVR());
        assertEquals(new BigDecimal("77.11"), response.getSimpleOVR());
        assertEquals(RoleType.ATAQUE, response.getBestRole());
        assertEquals(new BigDecimal("90.55"), response.getBestRoleRating());
        assertEquals(5, response.getTotalRatings());
        assertEquals(3, response.getTotalMatchesPlayed());
        assertEquals(Map.of(RoleType.ARQUERO, new BigDecimal("72.22"), RoleType.ATAQUE, new BigDecimal("51.11"),
                RoleType.DEFENSA, new BigDecimal("90.55")), response.getRoleBreakdown());
        verify(playerRatingRepository).findByPlayerProfileId(id);
    }

    @Test
    void globalSnapshotUsesAllEligibleRatingRowsWithoutSecondBatchRead() {
        var alpha = rankingPlayer("11111111-1111-1111-1111-111111111111", "Alpha");
        var beta = rankingPlayer("22222222-2222-2222-2222-222222222222", "Beta");
        var rows = List.of(rankingRating(alpha, RoleType.ATAQUE, 90, 1),
                rankingRating(alpha, RoleType.ARQUERO, 40, 0), rankingRating(alpha, RoleType.DEFENSA, 40, 0),
                rankingRating(beta, RoleType.ATAQUE, 80, 1), rankingRating(beta, RoleType.ARQUERO, 80, 0));
        when(playerRatingRepository.findRatingsForGlobalLeaderboard()).thenReturn(rows);

        var snapshot = ratingService.getLeaderboardSnapshot(null, 1, alpha.getAtletaUuid());
        assertEquals(beta.getAtletaUuid(), snapshot.entries().getFirst().getPlayerProfileId());
        assertEquals(new BigDecimal("80.00"), snapshot.entries().getFirst().getScore());
        assertEquals(2, snapshot.position().rank());
        assertEquals(2, snapshot.position().totalEligible());
        assertEquals(new BigDecimal("70.00"), snapshot.position().score());
        verify(playerRatingRepository).findRatingsForGlobalLeaderboard();
        verify(playerRatingRepository, org.mockito.Mockito.never()).findByPlayerProfileIds(any());
        // The original repository's list order is a read contract, not a mutable score buffer.
        assertEquals(RoleType.ATAQUE, rows.getFirst().getRoleType());
        assertEquals(alpha.getAtletaUuid(), rows.getFirst().getPlayerProfile().getAtletaUuid());
    }

    @Test
    void individualOvrMethodsPreserveValidationAndIndependentReadContracts() {
        var player = rankingPlayer("33333333-3333-3333-3333-333333333333", "Individual");
        UUID id = player.getAtletaUuid();
        var rows = List.of(rankingRating(player, RoleType.ATAQUE, 80, 1),
                new PlayerRating(player, RoleType.ARQUERO, PriorityLevel.SECUNDARIA, new BigDecimal("70.00")));
        when(playerRatingRepository.findByPlayerProfileId(id)).thenAnswer(invocation -> new java.util.ArrayList<>(rows));
        assertEquals(new BigDecimal("77.00"), ratingService.calculateHybridOVR(id));
        assertEquals(new BigDecimal("75.88"), ratingService.calculateWeightedOVR(id));
        assertEquals(new BigDecimal("75.00"), ratingService.calculateSimpleOVR(id));
        verify(playerRatingRepository, org.mockito.Mockito.times(3)).findByPlayerProfileId(id);
        assertThrows(InvalidPlayerDataException.class, () -> ratingService.calculateSimpleOVR(null));
        assertThrows(InvalidPlayerDataException.class, () -> ratingService.calculateHybridOVR(null));
        assertThrows(InvalidPlayerDataException.class, () -> ratingService.calculateWeightedOVR(null));
        assertThrows(InvalidPlayerDataException.class, () -> ratingService.calculateCompleteOverall(null));
        UUID missing = UUID.randomUUID();
        assertThrows(com.atleta.demo.exception.PlayerNotFoundException.class, () -> ratingService.calculateSimpleOVR(missing));
        assertThrows(com.atleta.demo.exception.PlayerNotFoundException.class, () -> ratingService.calculateHybridOVR(missing));
        assertThrows(com.atleta.demo.exception.PlayerNotFoundException.class, () -> ratingService.calculateWeightedOVR(missing));
        assertThrows(com.atleta.demo.exception.PlayerNotFoundException.class, () -> ratingService.calculateCompleteOverall(missing));
    }

    @Test
    void calculateHybridOvrBatchUsesOneRepositoryQueryAndGroupsPlayers() {
        UUID firstId = UUID.randomUUID();
        UUID secondId = UUID.randomUUID();
        PlayerProfile first = new PlayerProfile();
        first.setAtletaUuid(firstId);
        PlayerProfile second = new PlayerProfile();
        second.setAtletaUuid(secondId);

        PlayerRating firstHigh = new PlayerRating(first, RoleType.ATAQUE, PriorityLevel.PRINCIPAL, BigDecimal.valueOf(80));
        PlayerRating firstLow = new PlayerRating(first, RoleType.DEFENSA, PriorityLevel.SECUNDARIA, BigDecimal.valueOf(70));
        PlayerRating secondOnly = new PlayerRating(second, RoleType.MEDIOCAMPO, PriorityLevel.PRINCIPAL, BigDecimal.valueOf(60));
        List<UUID> requested = List.of(firstId, secondId);
        when(playerRatingRepository.findByPlayerProfileIds(requested))
                .thenReturn(List.of(firstHigh, firstLow, secondOnly));

        Map<UUID, BigDecimal> result = ratingService.calculateHybridOVRBatch(requested);

        assertEquals(new BigDecimal("77.00"), result.get(firstId));
        assertEquals(new BigDecimal("60.00"), result.get(secondId));
        verify(playerRatingRepository).findByPlayerProfileIds(requested);
    }

    @Test
    void testUpdatePlayerRatings_ValidInput_Success() {
        Long matchId = 1L;
        UUID playerId = UUID.randomUUID();

        PlayerPerformanceDto performance = new PlayerPerformanceDto(
                playerId,
                RoleType.ATAQUE,
                PriorityLevel.PRINCIPAL,
                2,
                1,
                null,
                false,
                MatchResultType.GANADO
        );

        Match match = new Match();
        match.setId(matchId);

        PlayerProfile playerProfile = new PlayerProfile();
        playerProfile.setAtletaUuid(playerId);

        PlayerRating existingRating = new PlayerRating(playerProfile, RoleType.ATAQUE, PriorityLevel.PRINCIPAL);
        existingRating.setCurrentRating(BigDecimal.valueOf(75.0));

        when(matchRepository.findById(matchId)).thenReturn(Optional.of(match));
        when(playerRatingRepository.findByPlayerProfileIdAndRoleTypeAndPriorityLevel(playerId, RoleType.ATAQUE, PriorityLevel.PRINCIPAL))
                .thenReturn(Optional.of(existingRating));
        when(calculationEngine.calculateNewRating(any())).thenReturn(BigDecimal.valueOf(78.5));
        when(playerRatingRepository.save(any())).thenReturn(existingRating);
        when(ratingHistoryRepository.save(any())).thenReturn(new RatingHistory());

        assertDoesNotThrow(() -> ratingService.updatePlayerRatings(matchId, List.of(performance)));

        verify(matchRepository).findById(matchId);
        verify(calculationEngine).calculateNewRating(any());
        verify(playerRatingRepository).save(any());
        verify(ratingHistoryRepository).save(any());
    }

    @Test
    void historyAndEngineRetainSameDefensiveBonusForEveryRoleAndGoalCount() {
        var actualEngine = new RatingCalculationEngine();
        when(calculationEngine.calculateNewRating(any())).thenAnswer(invocation ->
                actualEngine.calculateNewRating(invocation.getArgument(0)));
        when(playerRatingRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(ratingHistoryRepository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        for (var role : RoleType.values()) {
            Integer[] counts = role == RoleType.DEFENSA || role == RoleType.ARQUERO
                    ? new Integer[]{0, 1, 2, 3, Integer.MAX_VALUE} : new Integer[]{null, -1, 0, 1, 2, 3};
            for (Integer conceded : counts) {
                long matchId = 10L;
                UUID playerId = UUID.randomUUID();
                Match match = new Match();
                match.setId(matchId);
                PlayerProfile profile = new PlayerProfile();
                profile.setAtletaUuid(playerId);
                PlayerRating rating = new PlayerRating(profile, role, PriorityLevel.PRINCIPAL);
                rating.setCurrentRating(new BigDecimal("80.00"));
                when(matchRepository.findById(matchId)).thenReturn(Optional.of(match));
                when(playerRatingRepository.findByPlayerProfileIdAndRoleTypeAndPriorityLevel(
                        playerId, role, PriorityLevel.PRINCIPAL)).thenReturn(Optional.of(rating));
                var performance = new PlayerPerformanceDto(playerId, role, PriorityLevel.PRINCIPAL,
                        0, 0, conceded, false, MatchResultType.EMPATE);
                ratingService.updatePlayerRatings(matchId, List.of(performance));
                var histories = ArgumentCaptor.forClass(RatingHistory.class);
                verify(ratingHistoryRepository).save(histories.capture());
                BigDecimal expected = expectedDefensiveBonus(role, conceded);
                assertEquals(expected, histories.getValue().getDefensiveBonus(), role + " / " + conceded);
                assertEquals(new BigDecimal("80.50").add(expected).setScale(2),
                        rating.getCurrentRating(), role + " / " + conceded);
                org.mockito.Mockito.clearInvocations(ratingHistoryRepository);
            }
        }
    }

    private BigDecimal expectedDefensiveBonus(RoleType role, Integer goals) {
        if (goals == null || goals < 0 || goals > 2) return BigDecimal.ZERO;
        if (role == RoleType.DEFENSA) return BigDecimal.valueOf(new double[]{2.0, 1.0, 0.5}[goals]);
        if (role == RoleType.ARQUERO) return BigDecimal.valueOf(new double[]{2.5, 1.2, 0.7}[goals]);
        return BigDecimal.ZERO;
    }

    @Test
    void testUpdatePlayerRatings_NullMatchId_ThrowsException() {
        PlayerPerformanceDto performance = new PlayerPerformanceDto();

        InvalidPlayerDataException exception = assertThrows(
                InvalidPlayerDataException.class,
                () -> ratingService.updatePlayerRatings(null, List.of(performance))
        );

        assertTrue(exception.getMessage().contains("El ID del partido es obligatorio"));
    }

    @Test
    void testUpdatePlayerRatings_EmptyPerformances_ThrowsException() {
        InvalidPlayerDataException exception = assertThrows(
                InvalidPlayerDataException.class,
                () -> ratingService.updatePlayerRatings(1L, List.of())
        );

        assertTrue(exception.getMessage().contains("La lista de rendimientos de jugadores no puede estar vac"));
    }

    @Test
    void testUpdatePlayerRatings_MultipleMVPs_ThrowsException() {
        Long matchId = 1L;
        UUID playerId1 = UUID.randomUUID();
        UUID playerId2 = UUID.randomUUID();

        PlayerPerformanceDto performance1 = new PlayerPerformanceDto(
                playerId1, RoleType.ATAQUE, PriorityLevel.PRINCIPAL,
                1, 0, null, true, MatchResultType.GANADO
        );

        PlayerPerformanceDto performance2 = new PlayerPerformanceDto(
                playerId2, RoleType.MEDIOCAMPO, PriorityLevel.PRINCIPAL,
                0, 1, null, true, MatchResultType.GANADO
        );

        Match match = new Match();
        when(matchRepository.findById(matchId)).thenReturn(Optional.of(match));

        InvalidPlayerDataException exception = assertThrows(
                InvalidPlayerDataException.class,
                () -> ratingService.updatePlayerRatings(matchId, List.of(performance1, performance2))
        );

        assertTrue(exception.getMessage().contains("Solo puede haber un MVP por partido"));
    }

    @Test
    void testGetPlayerRatings_ValidPlayerId_ReturnsRatings() {
        UUID playerId = UUID.randomUUID();
        PlayerRating rating1 = new PlayerRating();
        PlayerRating rating2 = new PlayerRating();
        List<PlayerRating> expectedRatings = List.of(rating1, rating2);

        when(playerRatingRepository.findByPlayerProfileId(playerId)).thenReturn(expectedRatings);

        List<PlayerRating> actualRatings = ratingService.getPlayerRatings(playerId);

        assertEquals(expectedRatings, actualRatings);
        verify(playerRatingRepository).findByPlayerProfileId(playerId);
    }

    @Test
    void testGetPlayerRatings_NullPlayerId_ThrowsException() {
        InvalidPlayerDataException exception = assertThrows(
                InvalidPlayerDataException.class,
                () -> ratingService.getPlayerRatings(null)
        );

        assertTrue(exception.getMessage().contains("El ID del perfil del jugador es obligatorio"));
    }

    @Test
    void testGetRatingHistory_ValidPlayerId_ReturnsHistory() {
        UUID playerId = UUID.randomUUID();
        RatingHistory history1 = new RatingHistory();
        RatingHistory history2 = new RatingHistory();
        List<RatingHistory> expectedHistory = List.of(history1, history2);

        when(ratingHistoryRepository.findByPlayerProfileId(playerId)).thenReturn(expectedHistory);

        List<RatingHistory> actualHistory = ratingService.getRatingHistory(playerId);

        assertEquals(expectedHistory, actualHistory);
        verify(ratingHistoryRepository).findByPlayerProfileId(playerId);
    }

    @Test
    void manualRotativeUpdateIsDeniedBeforeAnyRepositoryOrCalculationCall() {
        assertThrows(org.springframework.security.access.AccessDeniedException.class,
                () -> ratingService.updateRotativeGoalkeeperRatings(1L, MatchResultType.GANADO));

        org.mockito.Mockito.verifyNoInteractions(matchRepository, playerRatingRepository,
                ratingHistoryRepository, playerProfileRepository, playerPositionRepository,
                calculationEngine, rankingGoalsService);
    }
    @Test
    void testUpdateRotativeGoalkeeperRatings_NullMatchId_ThrowsException() {
        InvalidPlayerDataException exception = assertThrows(
                InvalidPlayerDataException.class,
                () -> ratingService.updateRotativeGoalkeeperRatings(null, MatchResultType.GANADO)
        );

        assertTrue(exception.getMessage().contains("El ID del partido es obligatorio"));
    }

    @Test
    void testUpdateRotativeGoalkeeperRatings_NullMatchResult_ThrowsException() {
        InvalidPlayerDataException exception = assertThrows(
                InvalidPlayerDataException.class,
                () -> ratingService.updateRotativeGoalkeeperRatings(1L, null)
        );

        assertTrue(exception.getMessage().contains("El resultado del partido es obligatorio"));
    }
}

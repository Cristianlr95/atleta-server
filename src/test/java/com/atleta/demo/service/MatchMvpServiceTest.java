package com.atleta.demo.service;

import com.atleta.demo.dto.response.MatchMvpResponse;
import com.atleta.demo.entity.Match;
import com.atleta.demo.entity.MatchMvpVote;
import com.atleta.demo.entity.MatchPlayer;
import com.atleta.demo.entity.PlayerHistory;
import com.atleta.demo.entity.PlayerPosition;
import com.atleta.demo.entity.PlayerProfile;
import com.atleta.demo.entity.Position;
import com.atleta.demo.entity.Team;
import com.atleta.demo.enums.MatchStatus;
import com.atleta.demo.enums.MatchValidationStatus;
import com.atleta.demo.enums.PlayerRole;
import com.atleta.demo.repository.MatchMvpVoteRepository;
import com.atleta.demo.repository.MatchPlayerRepository;
import com.atleta.demo.repository.MatchRepository;
import com.atleta.demo.repository.PlayerHistoryRepository;
import com.atleta.demo.repository.PlayerPositionRepository;
import com.atleta.demo.repository.PlayerProfileRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class MatchMvpServiceTest {

    @Mock
    private MatchRepository matchRepository;
    @Mock
    private MatchPlayerRepository matchPlayerRepository;
    @Mock
    private MatchMvpVoteRepository matchMvpVoteRepository;
    @Mock
    private PlayerProfileRepository playerProfileRepository;
    @Mock
    private PlayerHistoryRepository playerHistoryRepository;
    @Mock
    private PlayerPositionRepository playerPositionRepository;

    private MatchMvpService serviceWithoutBonus;
    private MatchMvpService serviceWithBonus;

    private Match match;
    private PlayerProfile voter;
    private PlayerProfile candidateA;
    private PlayerProfile candidateB;
    private Team team;
    private Position position;

    @BeforeEach
    void setUp() {
        serviceWithoutBonus = new MatchMvpService(
                matchRepository,
                matchPlayerRepository,
                matchMvpVoteRepository,
                playerProfileRepository,
                playerHistoryRepository,
                playerPositionRepository,
                false
        );
        serviceWithBonus = new MatchMvpService(
                matchRepository,
                matchPlayerRepository,
                matchMvpVoteRepository,
                playerProfileRepository,
                playerHistoryRepository,
                playerPositionRepository,
                true
        );

        voter = new PlayerProfile();
        voter.setAtletaUuid(UUID.randomUUID());
        voter.setAlias("voter");

        candidateA = new PlayerProfile();
        candidateA.setAtletaUuid(UUID.randomUUID());
        candidateA.setAlias("A");

        candidateB = new PlayerProfile();
        candidateB.setAtletaUuid(UUID.randomUUID());
        candidateB.setAlias("B");

        team = new Team();
        team.setId(1L);
        team.setNombre("Team");

        position = new Position();
        position.setId(7L);
        position.setNombre("Mediocampo");

        match = new Match();
        match.setId(100L);
        match.setEstado(MatchStatus.FINALIZADO);
        match.setValidationStatus(MatchValidationStatus.VALID);
        match.setFinalizedAt(LocalDateTime.now().minusMinutes(30));
    }

    @Test
    void vote_shouldRejectChangesAfterAutomaticClosure() {
        match.setMvpUser(candidateA);
        match.setMvpVotingClosedAt(LocalDateTime.now().plusHours(2));
        when(matchRepository.findByIdForUpdate(100L)).thenReturn(Optional.of(match));
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> serviceWithoutBonus.vote(100L, voter.getAtletaUuid(), candidateB.getAtletaUuid()));
        assertEquals("La votacion MVP ya esta cerrada y no se puede modificar", error.getMessage());
        verify(matchMvpVoteRepository, never()).save(any());
    }

    @Test
    void tenthVoteClosesImmediatelyAndReloadDoesNotApplyBonusAgain() {
        var participants = new java.util.ArrayList<PlayerProfile>(List.of(voter, candidateA, candidateB));
        for (int i = 3; i < 10; i++) {
            PlayerProfile profile = new PlayerProfile();
            profile.setAtletaUuid(UUID.randomUUID());
            participants.add(profile);
        }
        match.setCreador(voter);
        match.setMvpVotingClosedAt(LocalDateTime.now().plusHours(2));
        when(matchRepository.findByIdForUpdate(100L)).thenReturn(Optional.of(match));
        when(matchPlayerRepository.findConfirmedPlayersByMatch(match))
                .thenReturn(participants.stream().map(this::confirmed).toList());
        when(playerProfileRepository.findById(voter.getAtletaUuid())).thenReturn(Optional.of(voter));
        when(playerProfileRepository.findById(candidateA.getAtletaUuid())).thenReturn(Optional.of(candidateA));
        when(matchMvpVoteRepository.findByMatch(match)).thenReturn(participants.stream()
                .map(participant -> new MatchMvpVote(match, participant, candidateA)).toList());
        PlayerHistory history = new PlayerHistory(match, candidateA, team, position, 1, 0, null, 25);
        PlayerPosition xp = new PlayerPosition(candidateA, position, 1, 100);
        when(playerHistoryRepository.findByMatchAndPlayer(match, candidateA)).thenReturn(Optional.of(history));
        when(playerHistoryRepository.applyMvpBonusXpIfNotApplied(100L, candidateA.getAtletaUuid(), 5)).thenReturn(1);
        when(playerPositionRepository.findByPlayerAndPosition(candidateA, position)).thenReturn(Optional.of(xp));
        MatchMvpResponse closed = serviceWithBonus.vote(100L, voter.getAtletaUuid(), candidateA.getAtletaUuid());
        assertFalse(closed.isOpen());
        assertEquals(10, closed.getCandidates().size());
        assertEquals(10, closed.getTally().get(0).getVotes());
        assertEquals(10, closed.getTotalRecordedVotes());
        assertEquals(candidateA.getAtletaUuid(), closed.getWinnerUserId());
        serviceWithBonus.getMvpState(100L, voter.getAtletaUuid());
        serviceWithBonus.getMvpState(100L, candidateB.getAtletaUuid());
        assertEquals(105, xp.getXp());
        verify(playerHistoryRepository).applyMvpBonusXpIfNotApplied(100L, candidateA.getAtletaUuid(), 5);
        verify(playerPositionRepository).save(xp);
    }

    @Test
    void vote_shouldUpsertExistingVote() {
        MatchMvpVote existingVote = new MatchMvpVote(match, voter, candidateA);

        when(matchRepository.findByIdForUpdate(100L)).thenReturn(Optional.of(match));
        when(matchRepository.save(any(Match.class))).thenAnswer(inv -> inv.getArgument(0));
        when(playerProfileRepository.findById(voter.getAtletaUuid())).thenReturn(Optional.of(voter));
        when(playerProfileRepository.findById(candidateB.getAtletaUuid())).thenReturn(Optional.of(candidateB));
        when(matchMvpVoteRepository.findByMatchAndVoter(match, voter)).thenReturn(Optional.of(existingVote));
        when(matchMvpVoteRepository.findByMatch(match)).thenReturn(List.of(existingVote));
        when(matchPlayerRepository.findConfirmedPlayersByMatch(match)).thenReturn(List.of(
                confirmed(candidateA),
                confirmed(candidateB),
                confirmed(voter)
        ));

        MatchMvpResponse response = serviceWithoutBonus.vote(100L, voter.getAtletaUuid(), candidateB.getAtletaUuid());

        assertNotNull(response);
        assertEquals(candidateB.getAtletaUuid(), existingVote.getVotedUser().getAtletaUuid());
        assertEquals(1, response.getTotalRecordedVotes());
        assertEquals(candidateB.getAtletaUuid(), response.getMyVote());
        assertEquals(List.of(), response.getTally());
        verify(matchMvpVoteRepository).save(existingVote);
    }

    @Test
    void getMvpState_shouldExposeOnlyAggregateAndOwnVoteBeforeClosure() {
        when(matchRepository.findByIdForUpdate(100L)).thenReturn(Optional.of(match));
        when(matchRepository.save(any(Match.class))).thenAnswer(inv -> inv.getArgument(0));
        when(matchPlayerRepository.findConfirmedPlayersByMatch(match))
                .thenReturn(List.of(confirmed(voter), confirmed(candidateA), confirmed(candidateB)));
        when(matchMvpVoteRepository.findByMatch(match))
                .thenReturn(List.of(new MatchMvpVote(match, voter, candidateA),
                        new MatchMvpVote(match, candidateB, candidateA)));

        MatchMvpResponse state = serviceWithoutBonus.getMvpState(100L, voter.getAtletaUuid());
        assertEquals(true, state.isOpen());
        assertEquals(2, state.getTotalRecordedVotes());
        assertEquals(candidateA.getAtletaUuid(), state.getMyVote());
        assertEquals(List.of(), state.getTally());
        assertEquals(null, state.getWinnerUserId());
    }

    @Test
    void vote_shouldRejectWhenVotingWindowExpired() {
        match.setFinalizedAt(LocalDateTime.now().minusHours(4));

        when(matchRepository.findByIdForUpdate(100L)).thenReturn(Optional.of(match));
        when(matchRepository.save(any(Match.class))).thenAnswer(inv -> inv.getArgument(0));
        when(matchMvpVoteRepository.findByMatch(match)).thenReturn(List.of());

        IllegalArgumentException exception = assertThrows(
                IllegalArgumentException.class,
                () -> serviceWithoutBonus.vote(100L, voter.getAtletaUuid(), candidateA.getAtletaUuid())
        );

        assertEquals("La votacion MVP ya cerro (ventana de 3 horas vencida)", exception.getMessage());
    }

    @Test
    void getMvpState_shouldLazyCloseAndResolveTieByXp() {
        match.setFinalizedAt(LocalDateTime.now().minusHours(4));

        MatchMvpVote vote1 = new MatchMvpVote(match, voter, candidateA);
        MatchMvpVote vote2 = new MatchMvpVote(match, candidateB, candidateB);

        PlayerHistory historyA = new PlayerHistory(match, candidateA, team, position, 1, 0, null, 30);
        PlayerHistory historyB = new PlayerHistory(match, candidateB, team, position, 2, 0, null, 20);

        when(matchRepository.findByIdForUpdate(100L)).thenReturn(Optional.of(match));
        when(matchRepository.save(any(Match.class))).thenAnswer(inv -> inv.getArgument(0));
        when(matchMvpVoteRepository.findByMatch(match)).thenReturn(List.of(vote1, vote2));
        when(matchPlayerRepository.findConfirmedPlayersByMatch(match)).thenReturn(List.of(
                confirmed(candidateA),
                confirmed(candidateB),
                confirmed(voter)
        ));
        when(playerProfileRepository.findById(candidateA.getAtletaUuid())).thenReturn(Optional.of(candidateA));
        when(playerProfileRepository.findById(candidateB.getAtletaUuid())).thenReturn(Optional.of(candidateB));
        when(playerHistoryRepository.findByMatchAndPlayer(eq(match), eq(candidateA))).thenReturn(Optional.of(historyA));
        when(playerHistoryRepository.findByMatchAndPlayer(eq(match), eq(candidateB))).thenReturn(Optional.of(historyB));

        MatchMvpResponse response = serviceWithoutBonus.getMvpState(100L, voter.getAtletaUuid());

        assertNotNull(response);
        assertFalse(response.isOpen());
        assertEquals(candidateA.getAtletaUuid(), response.getWinnerUserId());
        verify(matchRepository, atLeastOnce()).save(match);
    }

    @Test
    void tieBreakRetainsGoalsThenLexicalUuidAndZeroForMissingStats() {
        match.setFinalizedAt(LocalDateTime.now().minusHours(4));
        // UUID lexical order differs from signed UUID.compareTo; preserve the published tie rule.
        candidateA.setAtletaUuid(UUID.fromString("00000000-0000-0000-0000-000000000001"));
        candidateB.setAtletaUuid(UUID.fromString("80000000-0000-0000-0000-000000000002"));
        voter.setAtletaUuid(UUID.fromString("00000000-0000-0000-0000-000000000003"));
        PlayerHistory statsA = new PlayerHistory(match, candidateA, team, position, 2, 0, null, 30);
        PlayerHistory statsB = new PlayerHistory(match, candidateB, team, position, 2, 0, null, 30);

        when(matchRepository.findByIdForUpdate(100L)).thenReturn(Optional.of(match));
        when(matchRepository.save(any(Match.class))).thenAnswer(inv -> inv.getArgument(0));
        when(matchPlayerRepository.findConfirmedPlayersByMatch(match)).thenReturn(
                List.of(confirmed(candidateA), confirmed(candidateB), confirmed(voter)));
        when(matchMvpVoteRepository.findByMatch(match)).thenReturn(List.of(
                new MatchMvpVote(match, candidateA, candidateB),
                new MatchMvpVote(match, candidateB, voter),
                new MatchMvpVote(match, voter, candidateA)));
        when(playerProfileRepository.findById(candidateA.getAtletaUuid())).thenReturn(Optional.of(candidateA));
        when(playerProfileRepository.findById(candidateB.getAtletaUuid())).thenReturn(Optional.of(candidateB));
        when(playerProfileRepository.findById(voter.getAtletaUuid())).thenReturn(Optional.of(voter));
        when(playerHistoryRepository.findByMatchAndPlayer(match, candidateA)).thenReturn(Optional.of(statsA));
        when(playerHistoryRepository.findByMatchAndPlayer(match, candidateB)).thenReturn(Optional.of(statsB));
        // Legacy row with null stats and a missing row are both zero for tie-breaking.
        when(playerHistoryRepository.findByMatchAndPlayer(match, voter)).thenReturn(Optional.of(new PlayerHistory()));

        MatchMvpResponse response = serviceWithoutBonus.getMvpState(100L, voter.getAtletaUuid());
        assertFalse(response.isOpen());
        assertEquals(candidateA.getAtletaUuid(), response.getWinnerUserId());
        long reads = org.mockito.Mockito.mockingDetails(playerHistoryRepository).getInvocations().stream()
                .filter(i -> i.getMethod().getName().equals("findByMatchAndPlayer")).count();
        assertEquals(3, reads, "At most one history read per tied candidate");
        verify(playerHistoryRepository).findByMatchAndPlayer(match, candidateA);
        verify(playerHistoryRepository).findByMatchAndPlayer(match, candidateB);
        verify(playerHistoryRepository).findByMatchAndPlayer(match, voter);
    }

    @Test
    void tieBreakPrefersMoreGoalsWhenXpIsEqualAndMissingPlayerDoesNotWin() {
        match.setFinalizedAt(LocalDateTime.now().minusHours(4));
        PlayerHistory statsA = new PlayerHistory(match, candidateA, team, position, 1, 0, null, 30);
        PlayerHistory statsB = new PlayerHistory(match, candidateB, team, position, 3, 0, null, 30);

        when(matchRepository.findByIdForUpdate(100L)).thenReturn(Optional.of(match));
        when(matchRepository.save(any(Match.class))).thenAnswer(inv -> inv.getArgument(0));
        when(matchPlayerRepository.findConfirmedPlayersByMatch(match)).thenReturn(
                List.of(confirmed(candidateA), confirmed(candidateB), confirmed(voter)));
        when(matchMvpVoteRepository.findByMatch(match)).thenReturn(List.of(
                new MatchMvpVote(match, candidateA, candidateB),
                new MatchMvpVote(match, candidateB, voter),
                new MatchMvpVote(match, voter, candidateA)));
        when(playerProfileRepository.findById(candidateA.getAtletaUuid())).thenReturn(Optional.of(candidateA));
        when(playerProfileRepository.findById(candidateB.getAtletaUuid())).thenReturn(Optional.of(candidateB));
        when(playerProfileRepository.findById(voter.getAtletaUuid())).thenReturn(Optional.empty());
        when(playerHistoryRepository.findByMatchAndPlayer(match, candidateA)).thenReturn(Optional.of(statsA));
        when(playerHistoryRepository.findByMatchAndPlayer(match, candidateB)).thenReturn(Optional.of(statsB));

        MatchMvpResponse response = serviceWithoutBonus.getMvpState(100L, voter.getAtletaUuid());
        assertEquals(candidateB.getAtletaUuid(), response.getWinnerUserId());
        verify(playerHistoryRepository, never()).findByMatchAndPlayer(match, voter);
    }

    @Test
    void unknownVoterAndLegacyTallyAliasArePreserved() {
        match.setFinalizedAt(LocalDateTime.now().minusHours(4));
        when(matchRepository.findByIdForUpdate(100L)).thenReturn(Optional.of(match));
        when(matchRepository.save(any(Match.class))).thenAnswer(inv -> inv.getArgument(0));
        when(matchPlayerRepository.findConfirmedPlayersByMatch(match)).thenReturn(List.of(confirmed(candidateA)));
        when(matchMvpVoteRepository.findByMatch(match)).thenReturn(List.of(
                new MatchMvpVote(match, candidateA, candidateB)));
        when(playerProfileRepository.findById(candidateB.getAtletaUuid())).thenReturn(Optional.of(candidateB));
        MatchMvpResponse response = serviceWithoutBonus.getMvpState(100L, null);
        assertEquals(candidateB.getAtletaUuid(), response.getWinnerUserId());
        assertEquals(candidateB.getAtletaUuid().toString(), response.getTally().getFirst().getAlias());
        assertEquals(null, response.getMyVote());
        verify(playerHistoryRepository, never()).findByMatchAndPlayer(any(), any());
    }

    @Test
    void getMvpState_shouldApplyBonusXpWhenFeatureEnabled() {
        match.setFinalizedAt(LocalDateTime.now().minusHours(4));

        MatchMvpVote vote1 = new MatchMvpVote(match, voter, candidateA);
        PlayerHistory winnerHistory = new PlayerHistory(match, candidateA, team, position, 0, 0, null, 25);
        PlayerPosition winnerPosition = new PlayerPosition();
        winnerPosition.setPlayer(candidateA);
        winnerPosition.setPosition(position);
        winnerPosition.setXp(100);

        when(matchRepository.findByIdForUpdate(100L)).thenReturn(Optional.of(match));
        when(matchRepository.save(any(Match.class))).thenAnswer(inv -> inv.getArgument(0));
        when(matchMvpVoteRepository.findByMatch(match)).thenReturn(List.of(vote1));
        when(matchPlayerRepository.findConfirmedPlayersByMatch(match)).thenReturn(List.of(
                confirmed(candidateA),
                confirmed(voter)
        ));
        when(playerProfileRepository.findById(candidateA.getAtletaUuid())).thenReturn(Optional.of(candidateA));
        when(playerHistoryRepository.findByMatchAndPlayer(match, candidateA)).thenReturn(Optional.of(winnerHistory));
        when(playerHistoryRepository.applyMvpBonusXpIfNotApplied(100L, candidateA.getAtletaUuid(), 5)).thenReturn(1);
        when(playerPositionRepository.findByPlayerAndPosition(candidateA, position)).thenReturn(Optional.of(winnerPosition));
        when(playerPositionRepository.save(any(PlayerPosition.class))).thenAnswer(inv -> inv.getArgument(0));

        MatchMvpResponse response = serviceWithBonus.getMvpState(100L, voter.getAtletaUuid());

        assertNotNull(response);
        verify(playerHistoryRepository).applyMvpBonusXpIfNotApplied(100L, candidateA.getAtletaUuid(), 5);
        verify(playerPositionRepository).save(any(PlayerPosition.class));
    }

    @Test
    void getMvpState_shouldNotApplyBonusWhenFeatureDisabled() {
        match.setFinalizedAt(LocalDateTime.now().minusHours(4));
        MatchMvpVote vote = new MatchMvpVote(match, voter, candidateA);

        when(matchRepository.findByIdForUpdate(100L)).thenReturn(Optional.of(match));
        when(matchRepository.save(any(Match.class))).thenAnswer(inv -> inv.getArgument(0));
        when(matchMvpVoteRepository.findByMatch(match)).thenReturn(List.of(vote));
        when(matchPlayerRepository.findConfirmedPlayersByMatch(match)).thenReturn(List.of(confirmed(candidateA)));
        serviceWithoutBonus.getMvpState(100L, voter.getAtletaUuid());

        verify(playerHistoryRepository, never()).applyMvpBonusXpIfNotApplied(any(), any(), any());
    }

    @Test
    void invalidMatchWithFinalizedTimestampCannotReadOrVoteMvp() {
        match.setEstado(MatchStatus.INVALIDO);
        match.setValidationStatus(MatchValidationStatus.INVALID_STATE);
        assertMvpRejectedWithoutWrites();
    }

    @Test
    void finalizedMatchWithPendingValidationCannotReadOrVoteMvp() {
        match.setValidationStatus(MatchValidationStatus.PENDING);
        assertMvpRejectedWithoutWrites();
    }

    @Test
    void finalizedMatchWithInvalidValidationCannotReadOrVoteMvp() {
        match.setValidationStatus(MatchValidationStatus.INVALID_CONFIRMATION_THRESHOLD);
        assertMvpRejectedWithoutWrites();
    }

    private void assertMvpRejectedWithoutWrites() {
        when(matchRepository.findByIdForUpdate(100L)).thenReturn(Optional.of(match));
        assertThrows(IllegalArgumentException.class,
                () -> serviceWithBonus.getMvpState(100L, voter.getAtletaUuid()));
        assertThrows(IllegalArgumentException.class,
                () -> serviceWithBonus.vote(100L, voter.getAtletaUuid(), candidateA.getAtletaUuid()));
        verify(matchRepository, never()).save(any());
        verify(matchMvpVoteRepository, never()).save(any());
        verify(playerHistoryRepository, never()).applyMvpBonusXpIfNotApplied(any(), any(), any());
        verify(playerPositionRepository, never()).save(any());
    }

    private MatchPlayer confirmed(PlayerProfile profile) {
        MatchPlayer mp = new MatchPlayer();
        mp.setMatch(match);
        mp.setPlayer(profile);
        mp.setConfirmado(true);
        mp.setRol(PlayerRole.JUGADOR);
        mp.setTeam(team);
        mp.setPosition(position);
        return mp;
    }
}

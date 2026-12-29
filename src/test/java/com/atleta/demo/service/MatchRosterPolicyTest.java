package com.atleta.demo.service;

import com.atleta.demo.entity.Athlete;
import com.atleta.demo.entity.Match;
import com.atleta.demo.entity.MatchPlayer;
import com.atleta.demo.entity.MatchTeam;
import com.atleta.demo.entity.Team;
import com.atleta.demo.entity.PlayerProfile;
import com.atleta.demo.enums.GenderType;
import com.atleta.demo.enums.MatchGenderCategory;
import com.atleta.demo.enums.MatchMode;
import com.atleta.demo.enums.MatchStatus;
import com.atleta.demo.enums.MatchType;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MatchRosterPolicyTest {

    private final MatchRosterPolicy policy = new MatchRosterPolicy();

    @Test
    void playersPerTeamByModality_ReturnsConfiguredLimits() {
        assertEquals(5, policy.playersPerTeamByModality(MatchMode.CINCO_VS_CINCO));
        assertEquals(6, policy.playersPerTeamByModality(MatchMode.SEIS_VS_SEIS));
        assertEquals(7, policy.playersPerTeamByModality(MatchMode.SIETE_VS_SIETE));
        assertEquals(5, policy.playersPerTeamByModality(null));
    }

    @Test
    void validateTeamAssignmentWindow_RejectsFinishedAndStartedMatches() {
        Match finished = new Match();
        finished.setEstado(MatchStatus.FINALIZADO);

        IllegalArgumentException finishedException = assertThrows(
                IllegalArgumentException.class,
                () -> policy.validateTeamAssignmentWindow(finished)
        );
        assertEquals("No se puede editar equipos en partido finalizado", finishedException.getMessage());

        Match started = new Match();
        started.setEstado(MatchStatus.INICIADO);
        started.setStartedAt(LocalDateTime.now());

        IllegalArgumentException startedException = assertThrows(
                IllegalArgumentException.class,
                () -> policy.validateTeamAssignmentWindow(started)
        );
        assertEquals("Los equipos se bloquean al comenzar el partido", startedException.getMessage());
    }

    @Test
    void externalClubsCannotSwapTheirMembersBetweenSides() {
        Match match = new Match();
        match.setMatchType(MatchType.FRIENDLY);
        Team home = new Team();
        home.setId(8L);
        Team away = new Team();
        away.setId(9L);
        match.setMatchTeams(List.of(new MatchTeam(match, home, true), new MatchTeam(match, away, false)));
        MatchPlayer local = matchPlayer(player(GenderType.MASCULINO));
        local.setTeam(home);
        MatchPlayer visitor = matchPlayer(player(GenderType.MASCULINO));
        visitor.setTeam(away);
        var localId = local.getPlayer().getAtletaUuid();
        var visitorId = visitor.getPlayer().getAtletaUuid();
        assertDoesNotThrow(() -> policy.validateExternalMembershipAssignments(
                match, List.of(local, visitor), Set.of(localId), Set.of(visitorId)));
        assertThrows(IllegalArgumentException.class, () -> policy.validateExternalMembershipAssignments(
                match, List.of(local, visitor), Set.of(visitorId), Set.of(localId)));
        match.setMatchType(MatchType.INTERNAL);
        assertDoesNotThrow(() -> policy.validateExternalMembershipAssignments(
                match, List.of(local, visitor), Set.of(visitorId), Set.of(localId)));
    }

    @Test
    void hasMinimumConfirmedPlayers_CountsCreatorWhenMissingFromRows() {
        Match match = new Match();
        match.setModalidad(MatchMode.CINCO_VS_CINCO);
        PlayerProfile creator = player(GenderType.MASCULINO);
        match.setCreador(creator);

        List<MatchPlayer> players = java.util.stream.IntStream.range(0, 9)
                .mapToObj(index -> {
                    MatchPlayer player = matchPlayer(player(index == 0 ? GenderType.FEMENINO : GenderType.MASCULINO));
                    player.setConfirmado(true);
                    return player;
                })
                .toList();

        assertTrue(policy.hasMinimumConfirmedPlayers(match, players));
    }

    @Test
    void hasMinimumConfirmedPlayers_CountsCreatorWhenLegacyRowIsUnconfirmed() {
        Match match = new Match();
        match.setModalidad(MatchMode.CINCO_VS_CINCO);
        PlayerProfile creator = player(GenderType.MASCULINO);
        match.setCreador(creator);

        MatchPlayer legacyCreatorRow = matchPlayer(creator);
        legacyCreatorRow.setConfirmado(false);
        List<MatchPlayer> players = new java.util.ArrayList<>();
        players.add(legacyCreatorRow);
        java.util.stream.IntStream.range(0, 9).forEach(index -> {
            MatchPlayer confirmed = matchPlayer(player(GenderType.MASCULINO));
            confirmed.setConfirmado(true);
            players.add(confirmed);
        });

        assertEquals(10, policy.confirmedPlayerCount(match, players));
        assertTrue(policy.hasMinimumConfirmedPlayers(match, players));
    }

    @Test
    void validateGenderAssignmentRules_AllowsBalancedMixedTeams() {
        Match match = matchWithCategory(MatchGenderCategory.MIXTO);
        PlayerProfile homeWoman = player(GenderType.FEMENINO);
        PlayerProfile homeMan = player(GenderType.MASCULINO);
        PlayerProfile awayWoman = player(GenderType.FEMENINO);
        PlayerProfile awayMan = player(GenderType.MASCULINO);

        assertDoesNotThrow(() -> policy.validateGenderAssignmentRules(
                match,
                List.of(matchPlayer(homeWoman), matchPlayer(homeMan), matchPlayer(awayWoman), matchPlayer(awayMan)),
                Set.of(homeWoman.getAtletaUuid(), homeMan.getAtletaUuid()),
                Set.of(awayWoman.getAtletaUuid(), awayMan.getAtletaUuid())
        ));
    }

    @Test
    void validateGenderAssignmentRules_RejectsUnbalancedMixedTeams() {
        Match match = matchWithCategory(MatchGenderCategory.MIXTO);
        PlayerProfile homeWoman = player(GenderType.FEMENINO);
        PlayerProfile homeManA = player(GenderType.MASCULINO);
        PlayerProfile homeManB = player(GenderType.MASCULINO);
        PlayerProfile homeManC = player(GenderType.MASCULINO);

        IllegalArgumentException exception = assertThrows(
                IllegalArgumentException.class,
                () -> policy.validateGenderAssignmentRules(
                        match,
                        List.of(
                                matchPlayer(homeWoman),
                                matchPlayer(homeManA),
                                matchPlayer(homeManB),
                                matchPlayer(homeManC)
                        ),
                        Set.of(
                                homeWoman.getAtletaUuid(),
                                homeManA.getAtletaUuid(),
                                homeManB.getAtletaUuid(),
                                homeManC.getAtletaUuid()
                        ),
                        Set.of()
                )
        );

        assertEquals(
                "En convocatoria mixta cada equipo debe quedar balanceado por genero (diferencia maxima de 1)",
                exception.getMessage()
        );
    }

    @Test
    void validateGenderAssignmentRules_RejectsGenderSpecificCategoryMismatch() {
        Match womenOnly = matchWithCategory(MatchGenderCategory.SOLO_MUJERES);
        PlayerProfile man = player(GenderType.MASCULINO);

        IllegalArgumentException exception = assertThrows(
                IllegalArgumentException.class,
                () -> policy.validateGenderAssignmentRules(
                        womenOnly,
                        List.of(matchPlayer(man)),
                        Set.of(man.getAtletaUuid()),
                        Set.of()
                )
        );

        assertEquals("En convocatoria solo mujeres no se permiten hombres en los equipos", exception.getMessage());
    }

    @Test
    void externalAssignmentsPreserveLegacyFallbacksAndHomePrecedence() {
        Match match = new Match();
        match.setMatchType(MatchType.FRIENDLY);
        Team home = new Team();
        home.setId(8L);
        Team away = new Team();
        away.setId(9L);
        MatchPlayer row = matchPlayer(player(GenderType.MASCULINO));
        row.setTeam(home);
        UUID id = row.getPlayer().getAtletaUuid();
        // Legacy/incomplete match team metadata has always been left to the caller.
        for (List<MatchTeam> teams : java.util.Arrays.<List<MatchTeam>>asList(
                null, List.of(), List.of(new MatchTeam(match, home, true)),
                List.of(new MatchTeam(match, null, true), new MatchTeam(match, away, false)),
                List.of(new MatchTeam(match, new Team(), true), new MatchTeam(match, away, false)),
                List.of(new MatchTeam(match, home, true), new MatchTeam(match, home, false)))) {
            match.setMatchTeams(teams);
            assertDoesNotThrow(() -> policy.validateExternalMembershipAssignments(
                    match, List.of(row), Set.of(), Set.of(id)));
        }
        // Unknown side metadata is ignored, the first true/false row is definitive,
        // and the original home-first behavior is retained for overlapping inputs.
        match.setMatchTeams(List.of(new MatchTeam(match, away, null),
                new MatchTeam(match, home, true), new MatchTeam(match, away, false)));
        assertDoesNotThrow(() -> policy.validateExternalMembershipAssignments(match, List.of(row), Set.of(id), Set.of(id)));
        assertDoesNotThrow(() -> policy.validateExternalMembershipAssignments(match, List.of(row), Set.of(), Set.of()));
        var wrongSide = assertThrows(IllegalArgumentException.class,
                () -> policy.validateExternalMembershipAssignments(match, List.of(row), Set.of(), Set.of(id)));
        assertEquals("Los planteles de los clubes definen local y visita", wrongSide.getMessage());
        row.setTeam(null);
        assertThrows(IllegalArgumentException.class,
                () -> policy.validateExternalMembershipAssignments(match, List.of(row), Set.of(id), Set.of()));
    }

    @Test
    void genderCategoriesPreserveBothSidesAndUnknownCategory() {
        MatchPlayer woman = matchPlayer(player(GenderType.FEMENINO));
        MatchPlayer man = matchPlayer(player(GenderType.MASCULINO));
        UUID womanId = woman.getPlayer().getAtletaUuid();
        UUID manId = man.getPlayer().getAtletaUuid();
        List<MatchPlayer> players = List.of(woman, man);
        assertDoesNotThrow(() -> policy.validateGenderAssignmentRules(null, players, Set.of(womanId), Set.of(manId)));
        Match unset = matchWithCategory(null);
        assertDoesNotThrow(() -> policy.validateGenderAssignmentRules(unset, players, Set.of(womanId), Set.of(manId)));
        Match women = matchWithCategory(MatchGenderCategory.SOLO_MUJERES);
        assertDoesNotThrow(() -> policy.validateGenderAssignmentRules(women, players, Set.of(womanId), Set.of()));
        assertThrows(IllegalArgumentException.class, () -> policy.validateGenderAssignmentRules(women, players, Set.of(womanId), Set.of(manId)));
        Match men = matchWithCategory(MatchGenderCategory.SOLO_HOMBRES);
        assertDoesNotThrow(() -> policy.validateGenderAssignmentRules(men, players, Set.of(), Set.of(manId)));
        var exception = assertThrows(IllegalArgumentException.class,
                () -> policy.validateGenderAssignmentRules(men, players, Set.of(), Set.of(womanId)));
        assertEquals("En convocatoria solo hombres no se permiten mujeres en los equipos", exception.getMessage());
        assertThrows(IllegalArgumentException.class,
                () -> policy.validateGenderAssignmentRules(men, players, Set.of(womanId), Set.of()));
        Match mixed = matchWithCategory(MatchGenderCategory.MIXTO);
        MatchPlayer anotherMan = matchPlayer(player(GenderType.MASCULINO));
        assertThrows(IllegalArgumentException.class,
                () -> policy.validateGenderAssignmentRules(mixed, List.of(woman, man, anotherMan), Set.of(womanId),
                        Set.of(manId, anotherMan.getPlayer().getAtletaUuid())));
    }

    private Match matchWithCategory(MatchGenderCategory category) {
        Match match = new Match();
        match.setCategoriaGenero(category);
        return match;
    }

    private MatchPlayer matchPlayer(PlayerProfile player) {
        MatchPlayer matchPlayer = new MatchPlayer();
        matchPlayer.setPlayer(player);
        return matchPlayer;
    }

    private PlayerProfile player(GenderType gender) {
        UUID uuid = UUID.randomUUID();

        Athlete athlete = new Athlete();
        athlete.setAtletaUuid(uuid);
        athlete.setGenero(gender);

        PlayerProfile profile = new PlayerProfile();
        profile.setAtletaUuid(uuid);
        profile.setAthlete(athlete);

        return profile;
    }
}

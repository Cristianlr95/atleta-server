package com.atleta.demo.service;

import com.atleta.demo.entity.MatchPlayer;
import com.atleta.demo.entity.Position;
import com.atleta.demo.enums.MatchTeamSide;
import com.atleta.demo.service.xp.MatchXpCalculator;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;

class MatchXpCalculatorTest {
    @Test void balancesParticipationAndLimitsExceptionalGames() {
        MatchPlayer player = new MatchPlayer();
        assertEquals(5, calculateWithoutUnexpectedException(player, 0, 1, 1, MatchTeamSide.LOCAL));
        assertEquals(10, calculateWithoutUnexpectedException(player, 0, 2, 1, MatchTeamSide.LOCAL));
        assertEquals(7, calculateWithoutUnexpectedException(player, 0, 1, 2, MatchTeamSide.LOCAL));
        assertEquals(25, calculateWithoutUnexpectedException(player, Integer.MAX_VALUE, 2, 1, MatchTeamSide.LOCAL));
    }

    @Test void existingFormulaAcrossSidesPositionsAndCaps() {
        MatchPlayer player = new MatchPlayer();
        for (MatchTeamSide side : new MatchTeamSide[]{null, MatchTeamSide.LOCAL, MatchTeamSide.VISITA}) {
            for (String label : new String[]{null, "Defensa", "def med", "MEDIO", "Ataque", ""}) {
                player.setPosition(label == null ? new Position() : new Position(label));
                int perGoal = label != null && label.toUpperCase(java.util.Locale.ROOT).contains("DEF") ? 6
                        : label != null && label.toUpperCase(java.util.Locale.ROOT).contains("MED") ? 5 : 4;
                for (int goals : new int[]{Integer.MIN_VALUE, -1, 0, 1, 2, 3, 25, Integer.MAX_VALUE}) {
                    int cappedGoals = Math.min(25, Math.max(0, goals));
                    assertEquals(Math.min(25, 5 + cappedGoals * perGoal),
                            calculateWithoutUnexpectedException(player, goals, 2, 2, side));
                    assertEquals(Math.min(25, (side == MatchTeamSide.LOCAL ? 10 : 7) + cappedGoals * perGoal),
                            calculateWithoutUnexpectedException(player, goals, 2, 1, side));
                    assertEquals(Math.min(25, (side == MatchTeamSide.VISITA ? 10 : 7) + cappedGoals * perGoal),
                            calculateWithoutUnexpectedException(player, goals, 1, 2, side));
                }
            }
        }
    }

    private int calculateWithoutUnexpectedException(MatchPlayer player, int goals, int local,
                                                     int away, MatchTeamSide side) {
        return assertDoesNotThrow(() -> MatchXpCalculator.calculate(player, goals, local, away, side));
    }
}

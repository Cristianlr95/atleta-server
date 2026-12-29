package com.atleta.demo.service;

import com.atleta.demo.dto.request.RatingCalculationRequest;
import com.atleta.demo.dto.request.RotativeGoalkeeperRequest;
import com.atleta.demo.enums.MatchResultType;
import com.atleta.demo.enums.PriorityLevel;
import com.atleta.demo.enums.RoleType;
import com.atleta.demo.exception.InvalidPlayerDataException;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;

class RatingCalculationEngineContractTest {
    private final RatingCalculationEngine engine = new RatingCalculationEngine();

    private RatingCalculationRequest request(RoleType role, Integer conceded) {
        return new RatingCalculationRequest(new BigDecimal("80.00"), role,
                PriorityLevel.PRINCIPAL, MatchResultType.EMPATE, 0, 0, conceded, false);
    }

    @Test
    void retainsEveryDefensiveBonusAndNonDefensiveBaseline() {
        String[] defense = {"82.50", "81.50", "81.00", "80.50", "80.50"};
        String[] goalkeeper = {"83.00", "81.70", "81.20", "80.50", "80.50"};
        for (int conceded = 0; conceded < defense.length; conceded++) {
            assertEquals(new BigDecimal(defense[conceded]), engine.calculateNewRating(request(RoleType.DEFENSA, conceded)));
            assertEquals(new BigDecimal(goalkeeper[conceded]), engine.calculateNewRating(request(RoleType.ARQUERO, conceded)));
        }
        assertEquals(new BigDecimal("80.50"), engine.calculateNewRating(request(RoleType.ATAQUE, null)));
        assertEquals(new BigDecimal("80.50"), engine.calculateNewRating(request(RoleType.ATAQUE, -1)));
    }

    private void expectInvalid(Consumer<RatingCalculationRequest> change, String field, Object value) {
        var req = request(RoleType.DEFENSA, 0);
        change.accept(req);
        var error = assertThrows(InvalidPlayerDataException.class, () -> engine.calculateNewRating(req));
        assertEquals(field, error.getFieldName());
        assertEquals(value, error.getInvalidValue());
    }

    @Test
    void preservesValidationOrderAndFields() {
        assertNull(assertThrows(InvalidPlayerDataException.class, () -> engine.calculateNewRating(null)).getFieldName());
        expectInvalid(r -> { r.setCurrentRating(null); r.setGoalsScored(-1); }, "currentRating", null);
        expectInvalid(r -> r.setCurrentRating(BigDecimal.valueOf(-1)), "currentRating", BigDecimal.valueOf(-1));
        expectInvalid(r -> r.setRoleType(null), "roleType", null);
        expectInvalid(r -> r.setPriorityLevel(null), "priorityLevel", null);
        expectInvalid(r -> r.setMatchResult(null), "matchResult", null);
        expectInvalid(r -> r.setGoalsScored(null), "goalsScored", null);
        expectInvalid(r -> r.setGoalsScored(-1), "goalsScored", -1);
        expectInvalid(r -> r.setAssistsMade(null), "assistsMade", null);
        expectInvalid(r -> r.setAssistsMade(-1), "assistsMade", -1);
        expectInvalid(r -> r.setWasMvp(null), "wasMvp", null);
        expectInvalid(r -> r.setGoalsConceded(null), "goalsConceded", null);
        expectInvalid(r -> r.setGoalsConceded(-1), "goalsConceded", -1);
    }

    @Test
    void retainsRotativeValidationAndRating() {
        assertNull(assertThrows(InvalidPlayerDataException.class, () -> engine.calculateRotativeGoalkeeperRating(null)).getFieldName());
        assertEquals("currentGoalkeeperRating", assertThrows(InvalidPlayerDataException.class,
                () -> engine.calculateRotativeGoalkeeperRating(new RotativeGoalkeeperRequest(null, null, null))).getFieldName());
        assertEquals("currentGoalkeeperRating", assertThrows(InvalidPlayerDataException.class,
                () -> engine.calculateRotativeGoalkeeperRating(new RotativeGoalkeeperRequest(BigDecimal.valueOf(-1), PriorityLevel.PRINCIPAL, MatchResultType.GANADO))).getFieldName());
        assertEquals("goalkeeperPriority", assertThrows(InvalidPlayerDataException.class,
                () -> engine.calculateRotativeGoalkeeperRating(new RotativeGoalkeeperRequest(BigDecimal.valueOf(80), null, MatchResultType.GANADO))).getFieldName());
        assertEquals("matchResult", assertThrows(InvalidPlayerDataException.class,
                () -> engine.calculateRotativeGoalkeeperRating(new RotativeGoalkeeperRequest(BigDecimal.valueOf(80), PriorityLevel.PRINCIPAL, null))).getFieldName());
        assertEquals(new BigDecimal("81.50"), engine.calculateRotativeGoalkeeperRating(
                new RotativeGoalkeeperRequest(BigDecimal.valueOf(80), PriorityLevel.PRINCIPAL, MatchResultType.GANADO)));
    }
}

package com.atleta.demo.service.xp;

import com.atleta.demo.entity.MatchPlayer;
import com.atleta.demo.entity.Position;
import com.atleta.demo.enums.MatchTeamSide;
import java.util.Locale;

public final class MatchXpCalculator {
    private MatchXpCalculator() {}

    public static int calculate(MatchPlayer player, int goals, int local, int away, MatchTeamSide side) {
        int xp = 5 + resultBonus(local, away, side);
        int goalXp = goalValue(player.getPosition());
        return Math.min(25, xp + Math.min(25, Math.max(0, goals)) * goalXp);
    }

    private static int resultBonus(int local, int away, MatchTeamSide side) {
        if (local == away) {
            return 0;
        }
        boolean won = (side == MatchTeamSide.LOCAL && local > away)
                || (side == MatchTeamSide.VISITA && away > local);
        return won ? 5 : 2;
    }

    private static int goalValue(Position playerPosition) {
        String position = playerPosition != null && playerPosition.getNombre() != null
                ? playerPosition.getNombre().toUpperCase(Locale.ROOT) : "";
        return position.contains("DEF") ? 6 : position.contains("MED") ? 5 : 4;
    }
}

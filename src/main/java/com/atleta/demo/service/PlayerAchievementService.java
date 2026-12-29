package com.atleta.demo.service;

import com.atleta.demo.dto.response.PlayerAchievementResponse;
import com.atleta.demo.entity.PlayerProfile;
import com.atleta.demo.enums.AchievementTier;
import com.atleta.demo.enums.MatchStatus;
import com.atleta.demo.repository.MatchRepository;
import com.atleta.demo.repository.PlayerHistoryRepository;
import com.atleta.demo.repository.PlayerProfileRepository;
import jakarta.persistence.EntityNotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

/** Calculates competitive badges from finalized, auditable career data. */
@Service
public class PlayerAchievementService {
    private static final int[] GOALS = {5, 15, 30};
    private static final int[] ASSISTS = {5, 12, 25};
    private static final int[] MATCHES = {10, 30, 75};
    private static final int[] CREATED_MATCHES = {3, 10, 25};
    private static final int[] WINS = {5, 15, 40};

    private final PlayerProfileRepository playerProfileRepository;
    private final PlayerHistoryRepository playerHistoryRepository;
    private final MatchRepository matchRepository;

    public PlayerAchievementService(PlayerProfileRepository playerProfileRepository,
                                    PlayerHistoryRepository playerHistoryRepository,
                                    MatchRepository matchRepository) {
        this.playerProfileRepository = playerProfileRepository;
        this.playerHistoryRepository = playerHistoryRepository;
        this.matchRepository = matchRepository;
    }

    @Transactional(readOnly = true)
    public List<PlayerAchievementResponse> getAchievements(UUID playerUuid) {
        PlayerProfile player = playerProfileRepository.findById(playerUuid)
                .orElseThrow(() -> new EntityNotFoundException("Perfil de jugador no encontrado"));

        // Finalization records confirmed goal assists and actual eligible appearances in history.
        // Reading raw events or an accepted invitation can disagree with the career statistics.
        var career = playerHistoryRepository.summarizeFinalizedCareer(playerUuid);
        long created = matchRepository.countByCreadorAndEstadoNot(player, MatchStatus.INVALIDO);

        return List.of(
                achievement("TOP_SCORER", "Goleador", "Marca goles en partidos finalizados.", "goles", career.getGoals(), GOALS),
                achievement("TOP_ASSIST", "Asistente máximo", "Registra asistencias en partidos finalizados.", "asistencias", career.getAssists(), ASSISTS),
                achievement("MATCH_VETERAN", "Partidos jugados", "Registra participaciones en partidos finalizados.", "partidos", career.getMatches(), MATCHES),
                achievement("MATCH_CREATOR", "Creador de partidos", "Organiza encuentros que no hayan sido invalidados.", "partidos creados", created, CREATED_MATCHES),
                achievement("MATCH_WINNER", "Partidos ganados", "Acumula victorias en partidos finalizados.", "victorias", career.getWins(), WINS)
        );
    }

    private PlayerAchievementResponse achievement(String code, String title, String description, String metric,
                                                   long value, int[] thresholds) {
        AchievementTier tier = null;
        for (int index = thresholds.length - 1; index >= 0; index--) {
            if (value >= thresholds[index]) {
                tier = AchievementTier.values()[index];
                break;
            }
        }
        int next = tier == AchievementTier.GOLD ? thresholds[2]
                : tier == AchievementTier.SILVER ? thresholds[2]
                : tier == AchievementTier.BRONZE ? thresholds[1]
                : thresholds[0];
        int progress = Math.min(100, (int) Math.round((value * 100d) / next));
        return new PlayerAchievementResponse(code, title, description, metric, value, next, progress, tier, tier != null);
    }
}

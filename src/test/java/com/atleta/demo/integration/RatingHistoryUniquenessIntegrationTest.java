package com.atleta.demo.integration;

import com.atleta.demo.entity.Athlete;
import com.atleta.demo.entity.Match;
import com.atleta.demo.entity.PlayerProfile;
import com.atleta.demo.entity.PlayerRating;
import com.atleta.demo.enums.MatchMode;
import com.atleta.demo.enums.PriorityLevel;
import com.atleta.demo.enums.RoleType;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

@SpringBootTest
@ActiveProfiles("test")
@Transactional
class RatingHistoryUniquenessIntegrationTest {
    @Autowired EntityManager entities;
    @Autowired JdbcTemplate jdbc;
    private Long matchId;
    private Long ratingId;
    private PlayerProfile player;

    @BeforeEach
    void createFixture() {
        String suffix = UUID.randomUUID().toString();
        Athlete athlete = new Athlete(suffix + "@rating.test", "test-hash", "Rating test");
        entities.persist(athlete);
        player = new PlayerProfile(athlete, "Rating " + suffix.substring(0, 8));
        entities.persist(player);
        Match match = new Match(MatchMode.CINCO_VS_CINCO, LocalDateTime.now().plusHours(2), player);
        entities.persist(match);
        PlayerRating rating = new PlayerRating(player, RoleType.ARQUERO, PriorityLevel.PRINCIPAL);
        entities.persist(rating);
        entities.flush();
        matchId = match.getId();
        ratingId = rating.getId();
    }

    @Test
    void normalAndRotativeHistoryMayCoexistAcrossMatches() {
        insert(matchId, false);
        insert(matchId, true);
        assertEquals(2, count(matchId));
        Match another = new Match(MatchMode.CINCO_VS_CINCO, LocalDateTime.now().plusDays(1), player);
        entities.persist(another);
        entities.flush();
        insert(another.getId(), false);
        insert(another.getId(), true);
        assertEquals(2, count(another.getId()));
        assertEquals(2, count(matchId));
    }

    @Test
    void duplicateNormalHistoryIsRejected() {
        insert(matchId, false);
        assertEquals(1, count(matchId));
        assertThrows(DuplicateKeyException.class, () -> insert(matchId, false));
    }

    @Test
    void duplicateRotativeHistoryIsRejected() {
        insert(matchId, true);
        assertEquals(1, count(matchId));
        assertThrows(DuplicateKeyException.class, () -> insert(matchId, true));
    }

    private void insert(Long targetMatchId, boolean rotative) {
        assertEquals(1, jdbc.update("""
                INSERT INTO rating_history
                  (player_rating_id, match_id, previous_rating, new_rating, rating_delta,
                   goals_scored, assists_made, was_mvp, match_result, rotative_goalkeeper_mode)
                VALUES (?, ?, 70.00, 70.00, 0.00, 0, 0, false, 'EMPATE', ?)
                """, ratingId, targetMatchId, rotative));
    }

    private int count(Long targetMatchId) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM rating_history WHERE match_id=? AND player_rating_id=?",
                Integer.class, targetMatchId, ratingId);
    }
}

package com.atleta.demo.controller;

import com.atleta.demo.config.TestConfig;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.util.Map;
import java.util.UUID;

import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestConfig.class)
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
class SocialControllerIntegrationTest {

    @Autowired
    private WebApplicationContext webApplicationContext;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private MockMvc mockMvc;
    private UUID playerUuid;

    @AfterEach
    void cleanSocialRows() {
        jdbcTemplate.update("DELETE FROM push_notification_tokens");
        jdbcTemplate.update("DELETE FROM notifications");
    }

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders
                .webAppContextSetup(webApplicationContext)
                .apply(springSecurity())
                .build();

        playerUuid = seedPlayer();
    }

    private UUID seedPlayer() {
        UUID uuid = UUID.randomUUID();
        jdbcTemplate.update(
                "INSERT INTO athletes (atleta_uuid, nombre, email, password_hash, created_at, updated_at, version) VALUES (?, ?, ?, ?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0)",
                uuid,
                "Jugador Social",
                "social-" + uuid + "@example.com",
                "hashedpassword"
        );
        jdbcTemplate.update(
                "INSERT INTO player_profiles (atleta_uuid, alias, trust_score, created_at, updated_at, version) VALUES (?, ?, ?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0)",
                uuid,
                "s-" + uuid.toString().substring(0, 16),
                100
        );
        return uuid;
    }

    @Test
    void registerPushToken_shouldCreateOrRefreshTokenForAuthenticatedUser() throws Exception {
        Map<String, Object> payload = Map.of(
                "token", "push-token-123",
                "platform", "android",
                "deviceId", "device-a"
        );

        mockMvc.perform(post("/api/v1/social/notifications/push-tokens")
                        .with(jwtFor(playerUuid))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(payload)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.playerUuid").value(playerUuid.toString()))
                .andExpect(jsonPath("$.platform").value("android"))
                .andExpect(jsonPath("$.deviceId").value("device-a"))
                .andExpect(jsonPath("$.active").value(true));

        Integer stored = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM push_notification_tokens WHERE recipient_user_id = ? AND token = ?",
                Integer.class,
                playerUuid,
                "push-token-123"
        );

        Assertions.assertEquals(1, stored);
    }

    @Test
    void revokePushToken_shouldDeactivateOnlyTheAuthenticatedDeviceToken() throws Exception {
        jdbcTemplate.update(
                "INSERT INTO push_notification_tokens (recipient_user_id, token, platform, device_id, is_active, last_seen_at, created_at, updated_at, version) VALUES (?, ?, ?, ?, TRUE, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0)",
                playerUuid, "push-token-revoke", "ios", "device-revoke"
        );

        mockMvc.perform(delete("/api/v1/social/notifications/push-tokens")
                        .with(jwtFor(playerUuid))
                        .param("deviceId", "device-revoke"))
                .andExpect(status().isNoContent());

        Boolean active = jdbcTemplate.queryForObject(
                "SELECT is_active FROM push_notification_tokens WHERE recipient_user_id = ? AND device_id = ?",
                Boolean.class,
                playerUuid,
                "device-revoke"
        );
        Assertions.assertEquals(Boolean.FALSE, active);
    }

    @Test
    void unreadCount_shouldReturnOnlyUnreadNotificationsForAuthenticatedUser() throws Exception {
        jdbcTemplate.update(
                """
                INSERT INTO notifications
                    (recipient_user_id, type, title, message, is_read, created_at, updated_at, version)
                VALUES
                    (?, 'INVITACION_PARTIDO', 'Nueva', 'Pendiente', FALSE, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0),
                    (?, 'INVITACION_EQUIPO', 'Leida', 'Ya vista', TRUE, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0),
                    (?, 'SOLICITUD_AMISTAD', 'Nueva 2', 'Pendiente 2', FALSE, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0)
                """,
                playerUuid,
                playerUuid,
                playerUuid
        );

        mockMvc.perform(get("/api/v1/social/notifications/unread-count")
                        .with(jwtFor(playerUuid)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.unreadCount").value(2));
    }

    @Test
    void friendshipConflictsPreserveOneRequestAndOneNotificationOfEachType() throws Exception {
        UUID target = seedPlayer();
        UUID other = seedPlayer();
        String path = "/api/v1/social/friendships/requests";

        createFriendRequest(path, playerUuid, target)
                .andExpect(status().isCreated());
        long id = jdbcTemplate.queryForObject(
                "SELECT id FROM friendships WHERE requester_user_id = ? AND target_user_id = ?",
                Long.class, playerUuid, target);

        createFriendRequest(path, playerUuid, target)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("FRIENDSHIP_REQUEST_PENDING"));
        createFriendRequest(path, target, playerUuid)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("FRIENDSHIP_REQUEST_PENDING"));

        String decision = path + "/" + id + "/decision";
        respondToFriendRequest(decision, other).andExpect(status().isForbidden());
        respondToFriendRequest(decision, target).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACEPTADA"));
        respondToFriendRequest(decision, target).andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("FRIENDSHIP_REQUEST_ALREADY_DECIDED"));
        createFriendRequest(path, target, playerUuid)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("FRIENDSHIP_ALREADY_ACCEPTED"));

        for (UUID user : new UUID[]{playerUuid, target}) {
            mockMvc.perform(get("/api/v1/social/friendships/" + user).with(jwtFor(user)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.length()").value(1))
                    .andExpect(jsonPath("$[0].status").value("ACEPTADA"));
        }
        Assertions.assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM notifications WHERE recipient_user_id = ? AND type = ?",
                Integer.class, target, "SOLICITUD_AMISTAD"));
        Assertions.assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM notifications WHERE recipient_user_id = ? AND type = ?",
                Integer.class, playerUuid, "RESPUESTA_AMISTAD"));
    }

    private org.springframework.test.web.servlet.ResultActions createFriendRequest(
            String path, UUID requester, UUID target) throws Exception {
        return mockMvc.perform(post(path).with(jwtFor(requester))
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of("requesterUuid", requester, "targetUuid", target))));
    }

    private org.springframework.test.web.servlet.ResultActions respondToFriendRequest(String path, UUID actor)
            throws Exception {
        return mockMvc.perform(put(path).with(jwtFor(actor)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"accept\":true}"));
    }

    private SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor jwtFor(UUID subject) {
        return SecurityMockMvcRequestPostProcessors.jwt().jwt(jwt -> jwt.subject(subject.toString()));
    }
}

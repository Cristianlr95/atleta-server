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
import com.atleta.demo.exception.FriendshipConflictException;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.util.ArrayList;
import java.util.List;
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
    private final List<UUID> fixturePlayers = new ArrayList<>();

    @AfterEach
    void cleanSocialRows() {
        // The test H2 database persists across Spring contexts; @DirtiesContext
        // does not delete committed rows. Remove only identities created by this
        // test, including the friendships committed by the concurrent workers.
        for (UUID player : fixturePlayers) {
            jdbcTemplate.update("DELETE FROM push_notification_tokens WHERE recipient_user_id = ?", player);
            jdbcTemplate.update("DELETE FROM notifications WHERE recipient_user_id = ?", player);
            jdbcTemplate.update("DELETE FROM friendships WHERE requester_user_id = ? OR target_user_id = ?", player, player);
        }
        for (UUID player : fixturePlayers) {
            jdbcTemplate.update("DELETE FROM player_profiles WHERE atleta_uuid = ?", player);
            jdbcTemplate.update("DELETE FROM athletes WHERE atleta_uuid = ?", player);
        }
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
        fixturePlayers.add(uuid);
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
    void foreignPushTokenCannotBeReassignedOrRotateAnExistingDevice() throws Exception {
        UUID other = insertFriendshipPlayer();
        String foreignToken = "qa-" + UUID.randomUUID();
        String ownToken = "qa-" + UUID.randomUUID();
        String foreignDevice = "qa-" + UUID.randomUUID();
        String ownDevice = "qa-" + UUID.randomUUID();
        String endpoint = "/api/v1/social/notifications/push-tokens";
        for (var entry : List.of(
                Map.entry(playerUuid, Map.of("token", foreignToken, "platform", "android", "deviceId", foreignDevice)),
                Map.entry(other, Map.of("token", ownToken, "platform", "android", "deviceId", ownDevice)))) {
            mockMvc.perform(post(endpoint).with(jwtFor(entry.getKey())).contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(entry.getValue())))
                    .andExpect(status().isCreated());
        }
        for (String device : List.of(foreignDevice, ownDevice)) {
            mockMvc.perform(post(endpoint).with(jwtFor(other)).contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of("token", foreignToken, "platform", "android", "deviceId", device))))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.errorCode").value("SOCIAL_REQUEST_INVALID"));
        }
        Assertions.assertEquals(playerUuid, jdbcTemplate.queryForObject(
                "SELECT recipient_user_id FROM push_notification_tokens WHERE token = ?", UUID.class, foreignToken));
        Assertions.assertEquals(1, jdbcTemplate.queryForObject(
                "SELECT count(*) FROM push_notification_tokens WHERE token = ? AND recipient_user_id = ?", Integer.class, ownToken, other));
    }

    @Test
    void foreignAndMissingNotificationAreIndistinguishableAndUnchanged() throws Exception {
        UUID other = insertFriendshipPlayer();
        String title = "qa-" + UUID.randomUUID();
        jdbcTemplate.update("""
                INSERT INTO notifications (recipient_user_id, type, title, message, is_read, created_at, updated_at, version)
                VALUES (?, 'INVITACION_PARTIDO', ?, 'qa', FALSE, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0)
                """, other, title);
        Long foreignId = jdbcTemplate.queryForObject("SELECT id FROM notifications WHERE title = ?", Long.class, title);
        for (long id : new long[]{foreignId, Long.MAX_VALUE}) {
            mockMvc.perform(put("/api/v1/social/notifications/{id}/read", id)
                            .with(jwtFor(playerUuid)).param("playerUuid", playerUuid.toString()))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.errorCode").value("SOCIAL_REQUEST_INVALID"));
        }
        Assertions.assertEquals(Boolean.FALSE, jdbcTemplate.queryForObject("SELECT is_read FROM notifications WHERE id = ?", Boolean.class, foreignId));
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
    void authenticatedSearchReturnsPublicIdentityWithoutEmail() throws Exception {
        String alias = "privacy-" + playerUuid.toString().substring(0, 12);
        jdbcTemplate.update("UPDATE player_profiles SET alias = ? WHERE atleta_uuid = ?", alias, playerUuid);
        mockMvc.perform(get("/api/v1/social/players/search")
                        .with(jwtFor(UUID.randomUUID()))
                        .param("q", alias))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].atletaUuid").value(playerUuid.toString()))
                .andExpect(jsonPath("$[0].alias").value(alias))
                .andExpect(jsonPath("$[0].athleteEmail").doesNotHaveJsonPath());
    }

    @Test
    void rejectsReadingAnotherPlayersPrivateSocialResources() throws Exception {
        UUID otherPlayer = UUID.randomUUID();
        for (String collection : new String[]{"friendships", "team-invites", "match-invites", "notifications"}) {
            mockMvc.perform(get("/api/v1/social/{collection}/{playerUuid}", collection, playerUuid)
                            .with(jwtFor(otherPlayer)))
                    .andExpect(status().isForbidden());
        }
    }

    @Autowired
    private com.atleta.demo.service.SocialService socialService;

    @Test
    void friendshipDecisionsAndRetriesUseClientErrorsAndKeepSingleAcceptedRelation() throws Exception {
        UUID other = insertFriendshipPlayer();
        String createBody = objectMapper.writeValueAsString(Map.of("targetUuid", other, "requesterUuid", other));
        long rejectedId = objectMapper.readTree(mockMvc.perform(post("/api/v1/social/friendships/requests")
                        .with(jwtFor(playerUuid)).contentType(MediaType.APPLICATION_JSON).content(createBody))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.requesterUuid").value(playerUuid.toString()))
                .andReturn().getResponse().getContentAsString()).get("id").asLong();

        mockMvc.perform(post("/api/v1/social/friendships/requests").with(jwtFor(other))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("targetUuid", playerUuid))))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.errorCode").value("FRIENDSHIP_REQUEST_PENDING"));
        var reject = objectMapper.writeValueAsString(Map.of("accept", false, "actorUuid", other));
        mockMvc.perform(put("/api/v1/social/friendships/requests/{id}/decision", rejectedId)
                        .with(jwtFor(playerUuid)).contentType(MediaType.APPLICATION_JSON).content(reject))
                .andExpect(status().isForbidden());
        mockMvc.perform(put("/api/v1/social/friendships/requests/{id}/decision", rejectedId)
                        .with(jwtFor(other)).contentType(MediaType.APPLICATION_JSON).content(reject))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("RECHAZADA"));
        mockMvc.perform(put("/api/v1/social/friendships/requests/{id}/decision", rejectedId)
                        .with(jwtFor(other)).contentType(MediaType.APPLICATION_JSON).content("{\"accept\":true}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.errorCode").value("FRIENDSHIP_REQUEST_ALREADY_DECIDED"));

        long acceptedId = objectMapper.readTree(mockMvc.perform(post("/api/v1/social/friendships/requests")
                        .with(jwtFor(playerUuid)).contentType(MediaType.APPLICATION_JSON).content(createBody))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString()).get("id").asLong();
        Assertions.assertNotEquals(rejectedId, acceptedId);
        mockMvc.perform(put("/api/v1/social/friendships/requests/{id}/decision", acceptedId)
                        .with(jwtFor(other)).contentType(MediaType.APPLICATION_JSON).content("{\"accept\":true}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("ACEPTADA"));
        mockMvc.perform(post("/api/v1/social/friendships/requests")
                        .with(jwtFor(playerUuid)).contentType(MediaType.APPLICATION_JSON).content(createBody))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.errorCode").value("FRIENDSHIP_ALREADY_ACCEPTED"));
        Assertions.assertEquals(2, friendshipCount(other));
        Assertions.assertEquals(2, notificationCount(other, "SOLICITUD_AMISTAD"));
        Assertions.assertEquals(2, notificationCount(other, "RESPUESTA_AMISTAD"));
    }

    @Test
    void crossedFriendRequestsCommitOnlyOneRelationAndNotification() throws Exception {
        UUID other = insertFriendshipPlayer();
        runCompeting(() -> sendFriendRequest(playerUuid, other),
                () -> sendFriendRequest(other, playerUuid));
        Assertions.assertEquals(1, friendshipCount(other));
        Assertions.assertEquals(1, notificationCount(other, "SOLICITUD_AMISTAD"));
    }

    @Test
    void concurrentFriendDecisionsCommitOnlyOneResponseAndNotification() throws Exception {
        UUID other = insertFriendshipPlayer();
        Long id = sendFriendRequest(playerUuid, other).getId();
        runCompeting(() -> decideFriendRequest(id, other, true),
                () -> decideFriendRequest(id, other, false));
        Assertions.assertEquals(1, friendshipCount(other));
        String state = jdbcTemplate.queryForObject("SELECT status FROM friendships WHERE id = ?", String.class, id);
        Assertions.assertTrue(java.util.Set.of("ACEPTADA", "RECHAZADA").contains(state));
        Assertions.assertEquals(1, notificationCount(other, "RESPUESTA_AMISTAD"));
    }

    @Test
    void rejectedFriendRequestCanBeResentWithFreshIdentity() {
        UUID other = insertFriendshipPlayer();
        Long oldId = sendFriendRequest(playerUuid, other).getId();
        decideFriendRequest(oldId, other, false);
        Long newId = sendFriendRequest(playerUuid, other).getId();
        Assertions.assertNotEquals(oldId, newId);
        Assertions.assertThrows(FriendshipConflictException.class, () -> decideFriendRequest(oldId, other, true));
        Assertions.assertEquals(2, friendshipCount(other));
        Assertions.assertEquals(2, notificationCount(other, "SOLICITUD_AMISTAD"));
        Assertions.assertEquals("RECHAZADA", jdbcTemplate.queryForObject("SELECT status FROM friendships WHERE id = ?", String.class, oldId));
        Assertions.assertEquals("PENDIENTE", jdbcTemplate.queryForObject("SELECT status FROM friendships WHERE id = ?", String.class, newId));
        decideFriendRequest(newId, other, true);
        Assertions.assertThrows(FriendshipConflictException.class, () -> sendFriendRequest(other, playerUuid));
    }

    @Test
    void rejectedFriendRequestCanBeResentInReverseDirection() {
        UUID other = insertFriendshipPlayer();
        Long oldId = sendFriendRequest(playerUuid, other).getId();
        decideFriendRequest(oldId, other, false);
        Long newId = sendFriendRequest(other, playerUuid).getId();
        Assertions.assertNotEquals(oldId, newId);
        Assertions.assertEquals(2, friendshipCount(other));
        Assertions.assertThrows(org.springframework.security.access.AccessDeniedException.class,
                () -> decideFriendRequest(newId, other, true));
        decideFriendRequest(newId, playerUuid, true);
    }

    @Test
    void databaseRejectsCrossedActiveFriendshipsEvenOutsideService() {
        UUID other = insertFriendshipPlayer();
        sendFriendRequest(playerUuid, other);
        Assertions.assertThrows(org.springframework.dao.DataIntegrityViolationException.class,
                () -> jdbcTemplate.update("INSERT INTO friendships (requester_user_id, target_user_id, status) VALUES (?, ?, 'PENDIENTE')", other, playerUuid));
        Assertions.assertEquals(1, friendshipCount(other));
    }

    private UUID insertFriendshipPlayer() {
        UUID other = UUID.randomUUID();
        fixturePlayers.add(other);
        jdbcTemplate.update("INSERT INTO athletes (atleta_uuid, nombre, email, password_hash, created_at, updated_at, version) VALUES (?, ?, ?, ?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0)",
                other, "Otro jugador", "friend-" + other + "@example.com", "hashedpassword");
        jdbcTemplate.update("INSERT INTO player_profiles (atleta_uuid, alias, trust_score, created_at, updated_at, version) VALUES (?, ?, ?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0)",
                other, "friend-" + other.toString().substring(0, 12), 100);
        return other;
    }

    private com.atleta.demo.dto.response.SocialRequestResponse sendFriendRequest(UUID from, UUID to) {
        var request = new com.atleta.demo.dto.request.CreateFriendRequest();
        request.setRequesterUuid(from);
        request.setTargetUuid(to);
        return socialService.createFriendRequest(request);
    }

    private com.atleta.demo.dto.response.SocialRequestResponse decideFriendRequest(Long id, UUID actor, boolean accept) {
        var decision = new com.atleta.demo.dto.request.RespondRequestDecision();
        decision.setActorUuid(actor);
        decision.setAccept(accept);
        return socialService.respondFriendRequest(id, decision);
    }

    private int friendshipCount(UUID other) {
        return jdbcTemplate.queryForObject("SELECT COUNT(*) FROM friendships WHERE (requester_user_id = ? AND target_user_id = ?) OR (requester_user_id = ? AND target_user_id = ?)",
                Integer.class, playerUuid, other, other, playerUuid);
    }

    private int notificationCount(UUID other, String type) {
        return jdbcTemplate.queryForObject("SELECT COUNT(*) FROM notifications WHERE type = ? AND recipient_user_id IN (?, ?)",
                Integer.class, type, playerUuid, other);
    }

    private void runCompeting(java.util.concurrent.Callable<?> first, java.util.concurrent.Callable<?> second) throws Exception {
        var executor = java.util.concurrent.Executors.newFixedThreadPool(2);
        var ready = new java.util.concurrent.CountDownLatch(2);
        var start = new java.util.concurrent.CountDownLatch(1);
        try {
            var a = executor.submit(() -> attemptFriendOperation(first, ready, start));
            var b = executor.submit(() -> attemptFriendOperation(second, ready, start));
            Assertions.assertTrue(ready.await(5, java.util.concurrent.TimeUnit.SECONDS));
            start.countDown();
            boolean aSuccess = a.get(30, java.util.concurrent.TimeUnit.SECONDS);
            boolean bSuccess = b.get(30, java.util.concurrent.TimeUnit.SECONDS);
            Assertions.assertNotEquals(aSuccess, bSuccess, "Exactly one operation must commit");
        } finally {
            start.countDown();
            executor.shutdownNow();
            Assertions.assertTrue(executor.awaitTermination(10, java.util.concurrent.TimeUnit.SECONDS));
        }
    }

    private boolean attemptFriendOperation(java.util.concurrent.Callable<?> operation,
            java.util.concurrent.CountDownLatch ready, java.util.concurrent.CountDownLatch start) throws Exception {
        ready.countDown();
        if (!start.await(5, java.util.concurrent.TimeUnit.SECONDS)) throw new IllegalStateException("Concurrent start timeout");
        try {
            operation.call();
            return true;
        } catch (FriendshipConflictException rejected) {
            return false;
        }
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

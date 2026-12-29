package com.atleta.demo.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc(print = MockMvcPrint.NONE, printOnlyOnFailure = false)
@ActiveProfiles("test")
class PasswordResetIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @MockBean JavaMailSender mailSender;
    private final String email = "reset-" + UUID.randomUUID() + "@atleta.test";

    @AfterEach
    void cleanUp() {
        jdbc.update("delete from password_reset_tokens where athlete_uuid in (select atleta_uuid from athletes where email = ?)", email);
        jdbc.update("delete from refresh_sessions where athlete_uuid in (select atleta_uuid from athletes where email = ?)", email);
        jdbc.update("delete from athletes where email = ?", email);
    }

    @Test
    void resetLinkChangesPasswordOnceAndRevokesExistingSession() throws Exception {
        postJson("/api/v1/athletes/register", Map.of("email", email, "password", "old-password-123",
                "nombre", "Reset Test", "genero", "MASCULINO"), 201);
        JsonNode login = json.readTree(postJson("/api/v1/athletes/login",
                Map.of("email", email, "password", "old-password-123"), 200));
        String access = login.path("accessToken").asText();
        String refresh = login.path("refreshToken").asText();
        assertThat(access).isNotBlank();
        assertThat(refresh).isNotBlank();

        postJson("/api/v1/athletes/password-reset/request", Map.of("email", "missing@atleta.test"), 202);
        verifyNoInteractions(mailSender);
        postJson("/api/v1/athletes/password-reset/request", Map.of("email", email), 202);

        ArgumentCaptor<SimpleMailMessage> message = ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(mailSender).send(message.capture());
        assertThat(message.getValue().getTo()).containsExactly(email);
        String token = tokenFrom(message.getValue());
        Map<String, String> confirmation = Map.of("token", token, "newPassword", "new-password-456");
        postJson("/api/v1/athletes/password-reset/confirm", confirmation, 204);
        postJson("/api/v1/athletes/password-reset/confirm", confirmation, 400);
        postJson("/api/v1/athletes/auth/refresh", Map.of("refreshToken", refresh), 401);
        mvc.perform(get("/api/v1/positions").header("Authorization", "Bearer " + access))
                .andExpect(status().isUnauthorized());
        postJson("/api/v1/athletes/login", Map.of("email", email, "password", "old-password-123"), 401);
        postJson("/api/v1/athletes/login", Map.of("email", email, "password", "new-password-456"), 200);
    }

    @Test
    void concurrentRequestsLeaveOnlyNewestLinkUsable() throws Exception {
        register();
        CountDownLatch firstDeliveryEntered = new CountDownLatch(1);
        CountDownLatch releaseFirstDelivery = new CountDownLatch(1);
        CountDownLatch secondRequestStarted = new CountDownLatch(1);
        CountDownLatch secondDeliveryEntered = new CountDownLatch(1);
        AtomicInteger deliveryCount = new AtomicInteger();

        doAnswer(invocation -> {
            if (deliveryCount.incrementAndGet() == 1) {
                firstDeliveryEntered.countDown();
                if (!releaseFirstDelivery.await(10, TimeUnit.SECONDS)) {
                    throw new AssertionError("Timed out waiting to release first delivery");
                }
            } else {
                secondDeliveryEntered.countDown();
            }
            return null;
        }).when(mailSender).send(any(SimpleMailMessage.class));

        var executor = Executors.newFixedThreadPool(2);
        try {
            var first = executor.submit(() -> postJson("/api/v1/athletes/password-reset/request", Map.of("email", email), 202));
            assertThat(firstDeliveryEntered.await(10, TimeUnit.SECONDS)).isTrue();
            var second = executor.submit(() -> {
                secondRequestStarted.countDown();
                return postJson("/api/v1/athletes/password-reset/request", Map.of("email", email), 202);
            });
            assertThat(secondRequestStarted.await(5, TimeUnit.SECONDS)).isTrue();
            // Keep the first transaction open briefly so a non-serialized issuance can race.
            // Neither correctness nor cleanup depends on the second request's scheduling.
            secondDeliveryEntered.await(1, TimeUnit.SECONDS);
            releaseFirstDelivery.countDown();
            first.get(15, TimeUnit.SECONDS);
            second.get(15, TimeUnit.SECONDS);
        } finally {
            releaseFirstDelivery.countDown();
            executor.shutdownNow();
            assertThat(executor.awaitTermination(15, TimeUnit.SECONDS)).isTrue();
        }

        ArgumentCaptor<SimpleMailMessage> messages = ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(mailSender, times(2)).send(messages.capture());
        assertThat(activeTokenCount()).isEqualTo(1);
        String superseded = tokenFrom(messages.getAllValues().get(0));
        String latest = tokenFrom(messages.getAllValues().get(1));
        postJson("/api/v1/athletes/password-reset/confirm", Map.of("token", superseded, "newPassword", "stale-password-123"), 400);
        postJson("/api/v1/athletes/password-reset/confirm", Map.of("token", latest, "newPassword", "new-password-456"), 204);
        assertThat(activeTokenCount()).isZero();
    }

    @Test
    void successfulConfirmationRetiresOtherPreviouslyIssuedLinks() throws Exception {
        register();
        postJson("/api/v1/athletes/password-reset/request", Map.of("email", email), 202);
        ArgumentCaptor<SimpleMailMessage> message = ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(mailSender).send(message.capture());

        // Represent a second outstanding legacy token created before serialization was enforced.
        UUID athleteId = jdbc.queryForObject("select atleta_uuid from athletes where email = ?", UUID.class, email);
        String otherToken = UUID.randomUUID().toString();
        String otherHash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(otherToken.getBytes(StandardCharsets.UTF_8)));
        Instant now = Instant.now();
        jdbc.update("insert into password_reset_tokens (id, athlete_uuid, token_hash, expires_at, created_at) values (?, ?, ?, ?, ?)",
                UUID.randomUUID(), athleteId, otherHash, Timestamp.from(now.plusSeconds(600)), Timestamp.from(now));
        assertThat(activeTokenCount()).isEqualTo(2);

        postJson("/api/v1/athletes/password-reset/confirm",
                Map.of("token", tokenFrom(message.getValue()), "newPassword", "new-password-456"), 204);
        postJson("/api/v1/athletes/password-reset/confirm", Map.of("token", otherToken, "newPassword", "stale-password-123"), 400);
        assertThat(activeTokenCount()).isZero();
        postJson("/api/v1/athletes/login", Map.of("email", email, "password", "new-password-456"), 200);
    }

    private void register() throws Exception {
        postJson("/api/v1/athletes/register", Map.of("email", email, "password", "old-password-123",
                "nombre", "Reset Test", "genero", "MASCULINO"), 201);
    }

    private int activeTokenCount() {
        Integer count = jdbc.queryForObject("""
                select count(*) from password_reset_tokens where athlete_uuid in
                (select atleta_uuid from athletes where email = ?) and used_at is null
                """, Integer.class, email);
        return count == null ? 0 : count;
    }

    private String tokenFrom(SimpleMailMessage message) {
        var link = Pattern.compile("/password-reset\\?token=([A-Za-z0-9_-]+)").matcher(message.getText());
        assertThat(link.find()).isTrue();
        return link.group(1);
    }

    private String postJson(String path, Object body, int expectedStatus) throws Exception {
        return mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body)))
                .andExpect(status().is(expectedStatus)).andReturn().getResponse().getContentAsString();
    }
}

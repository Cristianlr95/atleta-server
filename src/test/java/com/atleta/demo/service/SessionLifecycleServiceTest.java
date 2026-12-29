package com.atleta.demo.service;

import com.atleta.demo.config.JwtProperties;
import com.atleta.demo.dto.response.AuthResponse;
import com.atleta.demo.entity.Athlete;
import com.atleta.demo.entity.PasswordResetToken;
import com.atleta.demo.entity.RefreshSession;
import com.atleta.demo.repository.AthleteRepository;
import com.atleta.demo.repository.PasswordResetTokenRepository;
import com.atleta.demo.repository.RefreshSessionRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@TestInstance(TestInstance.Lifecycle.PER_METHOD)
class SessionLifecycleServiceTest {
    @Mock RefreshSessionRepository refreshSessions;
    @Mock PasswordResetTokenRepository resetTokens;
    @Mock AthleteRepository athletes;
    @Mock PasswordEncoder passwordEncoder;
    @Mock JwtService jwtService;
    @Mock PasswordResetDeliveryService delivery;

    private SessionLifecycleService service;
    private Athlete athlete;

    @BeforeEach
    void setUp() {
        JwtProperties properties = new JwtProperties();
        properties.setRefreshExpiration(Duration.ofDays(30));
        properties.setPasswordResetExpiration(Duration.ofMinutes(30));
        service = new SessionLifecycleService(
                refreshSessions, resetTokens, athletes, passwordEncoder, jwtService, properties, delivery);
        athlete = new Athlete("player@atleta.test", "hash", "Player");
        athlete.setAtletaUuid(UUID.randomUUID());
    }

    @Test
    void createSessionStoresOnlyHashAndReturnsOpaqueRefreshToken() {
        UUID sessionId = UUID.randomUUID();
        when(athletes.findByIdForUpdate(athlete.getAtletaUuid())).thenReturn(Optional.of(athlete));
        when(refreshSessions.save(any())).thenAnswer(invocation -> {
            RefreshSession session = invocation.getArgument(0);
            ReflectionTestUtils.setField(session, "id", sessionId);
            return session;
        });
        when(jwtService.generateToken(athlete, sessionId)).thenReturn("access-token");

        AuthResponse response = service.createSession(athlete);

        ArgumentCaptor<RefreshSession> captor = ArgumentCaptor.forClass(RefreshSession.class);
        verify(refreshSessions).save(captor.capture());
        assertThat(response.getRefreshToken()).isNotBlank();
        assertThat(captor.getValue().getTokenHash()).hasSize(64).doesNotContain(response.getRefreshToken());
        assertThat(response.getAccessToken()).isEqualTo("access-token");
    }

    @Test
    void rejectsMissingOrBlankPasswordProofAndAccountRemovedBeforeIssuing() {
        when(athletes.findByIdForUpdate(athlete.getAtletaUuid())).thenReturn(Optional.of(athlete));
        for (String invalid : new String[] {null, " ", "stale-hash"}) {
            assertThatThrownBy(() -> service.createPasswordSession(athlete.getAtletaUuid(), invalid))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("Credenciales invalidas");
        }
        athlete.setDeletedAt(LocalDateTime.now());
        assertThatThrownBy(() -> service.createPasswordSession(athlete.getAtletaUuid(), athlete.getPasswordHash()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Cuenta no disponible");
        verifyNoInteractions(refreshSessions, jwtService);
    }

    @Test
    void rotateRefreshTokenRevokesTheUsedToken() {
        RefreshSession current = new RefreshSession(athlete, "hash", Instant.now().plusSeconds(60), Instant.now());
        when(refreshSessions.findAthleteUuidByTokenHash(anyString())).thenReturn(Optional.of(athlete.getAtletaUuid()));
        when(athletes.findByIdForUpdate(athlete.getAtletaUuid())).thenReturn(Optional.of(athlete));
        when(refreshSessions.findByTokenHash(anyString())).thenReturn(Optional.of(current));
        when(refreshSessions.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(jwtService.generateToken(any(), any())).thenReturn("new-access");

        AuthResponse response = service.rotateRefreshToken("old-refresh");

        assertThat(current.getRevokedAt()).isNotNull();
        assertThat(response.getRefreshToken()).isNotBlank();
    }

    @Test
    void rejectsReuseOfRevokedRefreshToken() {
        RefreshSession current = new RefreshSession(athlete, "hash", Instant.now().plusSeconds(60), Instant.now());
        current.revoke(Instant.now());
        when(refreshSessions.findAthleteUuidByTokenHash(anyString())).thenReturn(Optional.of(athlete.getAtletaUuid()));
        when(athletes.findByIdForUpdate(athlete.getAtletaUuid())).thenReturn(Optional.of(athlete));
        when(refreshSessions.findByTokenHash(anyString())).thenReturn(Optional.of(current));

        assertThatThrownBy(() -> service.rotateRefreshToken("reused"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void passwordResetDoesNotRevealUnknownEmailToDeliveryLayer() {
        when(athletes.findByEmailIgnoreCaseForUpdate("missing@atleta.test")).thenReturn(Optional.empty());

        service.requestPasswordReset("MISSING@atleta.test");

        verify(delivery, never()).sendResetLink(anyString(), anyString(), any());
    }

    @Test
    void passwordResetInvalidatesPreviousTokenAndDeliversNewOpaqueToken() {
        when(athletes.findByEmailIgnoreCaseForUpdate("player@atleta.test")).thenReturn(Optional.of(athlete));

        service.requestPasswordReset("PLAYER@atleta.test");

        var order = inOrder(athletes, resetTokens, delivery);
        order.verify(athletes).findByEmailIgnoreCaseForUpdate("player@atleta.test");
        order.verify(resetTokens).invalidateAllByAthleteUuid(any(), any());
        order.verify(resetTokens).save(any(PasswordResetToken.class));
        order.verify(delivery).sendResetLink(anyString(), anyString(), any());
    }

    @Test
    void confirmingPasswordResetConsumesTokenAndRevokesAllSessions() {
        PasswordResetToken token = new PasswordResetToken(
                athlete, "hash", Instant.now().plusSeconds(60), Instant.now());
        when(resetTokens.findAthleteUuidByTokenHash(anyString())).thenReturn(Optional.of(athlete.getAtletaUuid()));
        when(athletes.findByIdForUpdate(athlete.getAtletaUuid())).thenReturn(Optional.of(athlete));
        when(resetTokens.findByTokenHash(anyString())).thenReturn(Optional.of(token));
        when(passwordEncoder.encode("new-password")).thenReturn("new-hash");

        service.confirmPasswordReset("raw-token", "new-password");

        assertThat(token.getUsedAt()).isNotNull();
        assertThat(athlete.getPasswordHash()).isEqualTo("new-hash");
        var order = inOrder(resetTokens, athletes, refreshSessions);
        order.verify(resetTokens).findAthleteUuidByTokenHash(anyString());
        order.verify(athletes).findByIdForUpdate(athlete.getAtletaUuid());
        order.verify(resetTokens).findByTokenHash(anyString());
        order.verify(resetTokens).invalidateAllByAthleteUuid(any(), any());
        order.verify(refreshSessions).revokeAllByAthleteUuid(any(), any());
        order.verify(athletes).save(athlete);
    }

    @Test
    void rejectsPasswordResetForDeletedAccountWithoutChangingCredentials() {
        var token = new PasswordResetToken(athlete, "hash", Instant.now().plusSeconds(60), Instant.now());
        athlete.setDeletedAt(LocalDateTime.now());
        when(resetTokens.findAthleteUuidByTokenHash(anyString())).thenReturn(Optional.of(athlete.getAtletaUuid()));
        when(athletes.findByIdForUpdate(athlete.getAtletaUuid())).thenReturn(Optional.of(athlete));

        assertThatThrownBy(() -> service.confirmPasswordReset("raw-token", "new-password"))
                .isInstanceOf(IllegalArgumentException.class);

        assertThat(token.getUsedAt()).isNull();
        assertThat(athlete.getPasswordHash()).isEqualTo("hash");
        verify(refreshSessions, never()).revokeAllByAthleteUuid(any(), any());
        verify(resetTokens, never()).findByTokenHash(anyString());
    }

    @Test
    void passwordResetSkipsOAuthOnlyAccount() {
        athlete.setPasswordHash(null);
        when(athletes.findByEmailIgnoreCaseForUpdate("player@atleta.test")).thenReturn(Optional.of(athlete));

        service.requestPasswordReset("player@atleta.test");

        verifyNoInteractions(resetTokens, delivery);
    }

    @Test
    void passwordResetSkipsDeletedAccount() {
        athlete.setDeletedAt(LocalDateTime.now());
        when(athletes.findByEmailIgnoreCaseForUpdate("player@atleta.test")).thenReturn(Optional.of(athlete));

        service.requestPasswordReset("player@atleta.test");

        verifyNoInteractions(resetTokens, delivery);
    }

    @Test
    void invalidatedTokenCannotResetPasswordAfterTakingAthleteLock() {
        PasswordResetToken token = new PasswordResetToken(athlete, "hash", Instant.now().plusSeconds(60), Instant.now());
        token.markUsed(Instant.now());
        when(resetTokens.findAthleteUuidByTokenHash(anyString())).thenReturn(Optional.of(athlete.getAtletaUuid()));
        when(athletes.findByIdForUpdate(athlete.getAtletaUuid())).thenReturn(Optional.of(athlete));
        when(resetTokens.findByTokenHash(anyString())).thenReturn(Optional.of(token));

        assertThatThrownBy(() -> service.confirmPasswordReset("raw-token", "new-password"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Token de recuperacion expirado o utilizado");

        verifyNoInteractions(passwordEncoder, refreshSessions);
        verify(athletes, never()).save(any());
    }

    @Test
    void expiredTokenCannotResetPasswordAfterTakingAthleteLock() {
        PasswordResetToken token = new PasswordResetToken(athlete, "hash", Instant.now().minusSeconds(1), Instant.now().minusSeconds(60));
        when(resetTokens.findAthleteUuidByTokenHash(anyString())).thenReturn(Optional.of(athlete.getAtletaUuid()));
        when(athletes.findByIdForUpdate(athlete.getAtletaUuid())).thenReturn(Optional.of(athlete));
        when(resetTokens.findByTokenHash(anyString())).thenReturn(Optional.of(token));

        assertThatThrownBy(() -> service.confirmPasswordReset("raw-token", "new-password"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Token de recuperacion expirado o utilizado");

        verifyNoInteractions(passwordEncoder, refreshSessions);
        verify(athletes, never()).save(any());
    }

    @Test
    void missingTokenDoesNotAcquireAthleteLock() {
        when(resetTokens.findAthleteUuidByTokenHash(anyString())).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.confirmPasswordReset("missing-token", "new-password"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Token de recuperacion invalido");

        verifyNoInteractions(athletes, passwordEncoder, refreshSessions);
        verify(resetTokens, never()).findByTokenHash(anyString());
    }
}

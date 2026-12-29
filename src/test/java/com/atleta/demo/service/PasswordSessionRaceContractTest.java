package com.atleta.demo.service;

import com.atleta.demo.config.JwtProperties;
import com.atleta.demo.controller.AthleteController;
import com.atleta.demo.dto.request.GoogleAuthRequest;
import com.atleta.demo.dto.request.LoginRequest;
import com.atleta.demo.dto.response.AuthResponse;
import com.atleta.demo.entity.Athlete;
import com.atleta.demo.entity.RefreshSession;
import com.atleta.demo.repository.AthleteRepository;
import com.atleta.demo.repository.PasswordResetTokenRepository;
import com.atleta.demo.repository.PlayerProfileRepository;
import com.atleta.demo.repository.RefreshSessionRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

@TestInstance(TestInstance.Lifecycle.PER_METHOD)
class PasswordSessionRaceContractTest {
    private static final String EMAIL = "fixture@atleta.test";
    private static final String OLD = "fixture-password-1";
    private static final String NEW = "fixture-password-2";
    private final UUID id = UUID.randomUUID();
    private final AthleteRepository athletes = mock(AthleteRepository.class);
    private final PlayerProfileRepository profiles = mock(PlayerProfileRepository.class);
    private final RefreshSessionRepository refreshSessions = mock(RefreshSessionRepository.class);
    private final PasswordResetTokenRepository resetTokens = mock(PasswordResetTokenRepository.class);
    private final JwtService jwt = mock(JwtService.class);
    private final GoogleAuthService google = mock(GoogleAuthService.class);
    private final BCryptPasswordEncoder encoder = spy(new BCryptPasswordEncoder(4));
    private final AthleteService athleteService = new AthleteService(athletes, profiles, encoder, null, refreshSessions);
    private final SessionLifecycleService sessions = new SessionLifecycleService(
            refreshSessions, resetTokens, athletes, encoder, jwt, jwtProperties(), mock(PasswordResetDeliveryService.class));
    private final AthleteController controller = new AthleteController(athleteService, google, sessions);

    private static JwtProperties jwtProperties() {
        JwtProperties properties = new JwtProperties();
        properties.setRefreshExpiration(Duration.ofDays(30));
        return properties;
    }

    private Athlete account(String hash) {
        Athlete account = new Athlete(EMAIL, hash, "Fixture");
        account.setAtletaUuid(id);
        return account;
    }

    private void permitSessionWrites() {
        when(refreshSessions.save(any(RefreshSession.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(jwt.generateToken(any(Athlete.class), any())).thenReturn("fixture-access");
    }

    @Test
    void verifiedOldPasswordCannotIssueSessionAfterConcurrentReset() {
        Athlete verified = account(encoder.encode(OLD));
        Athlete reset = account(encoder.encode(NEW));
        when(athletes.findByEmail(EMAIL)).thenReturn(Optional.of(verified));
        when(athletes.findByIdForUpdate(id)).thenReturn(Optional.of(reset));
        permitSessionWrites();

        ResponseEntity<AuthResponse> response = controller.login(new LoginRequest(EMAIL, OLD));

        assertThat(response.getStatusCode().value()).isEqualTo(401);
        assertThat(response.getBody()).isNull();
        verifyNoInteractions(refreshSessions, jwt);
        verify(encoder, times(1)).matches(OLD, verified.getPasswordHash());
    }

    @Test
    void validEmailAndAliasLoginStillIssueSessionWithOnePasswordVerificationEach() {
        Athlete verified = account(encoder.encode(OLD));
        Athlete locked = account(verified.getPasswordHash());
        when(athletes.findByEmail(EMAIL)).thenReturn(Optional.of(verified));
        when(profiles.findActiveAthletesForLoginAlias("Fixture Alias", PageRequest.of(0, 2)))
                .thenReturn(List.of(verified));
        when(athletes.findByIdForUpdate(id)).thenReturn(Optional.of(locked));
        permitSessionWrites();

        for (String identifier : List.of(EMAIL, "  Fixture Alias  ")) {
            ResponseEntity<AuthResponse> response = controller.login(new LoginRequest(identifier, OLD));
            assertThat(response.getStatusCode().value()).isEqualTo(200);
            assertThat(response.getBody()).isNotNull();
            assertThat(response.getBody().getAtletaUuid()).isEqualTo(id);
            assertThat(response.getBody().getAccessToken()).isEqualTo("fixture-access");
            assertThat(response.getBody().getRefreshToken()).isNotBlank();
        }

        verify(encoder, times(2)).matches(OLD, verified.getPasswordHash());
        verify(refreshSessions, times(2)).save(any(RefreshSession.class));
        verifyNoInteractions(google);
    }

    @Test
    void passwordlessGoogleLoginStillUsesTheExistingSessionPath() {
        Athlete account = account(null);
        account.setAuthProvider("GOOGLE");
        when(google.authenticateWithGoogle("fixture-google-token")).thenReturn(account);
        when(athletes.findByIdForUpdate(id)).thenReturn(Optional.of(account));
        permitSessionWrites();

        ResponseEntity<AuthResponse> response = controller.authenticateWithGoogle(new GoogleAuthRequest("fixture-google-token"));

        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().getAuthProvider()).isEqualTo("GOOGLE");
        verify(encoder, never()).matches(any(), any());
        verify(refreshSessions).save(any(RefreshSession.class));
    }

    @Test
    void concurrentResetCannotBeOverwrittenByOldCurrentPassword() {
        Athlete stale = account(encoder.encode(OLD));
        Athlete reset = account(encoder.encode(NEW));
        when(athletes.findById(id)).thenReturn(Optional.of(stale));
        when(athletes.findByIdForUpdate(id)).thenReturn(Optional.of(reset));

        assertThatThrownBy(() -> athleteService.changePassword(id, OLD, "another-fixture-password"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("La contraseña actual es incorrecta");
        verify(athletes, never()).save(any());
        verify(encoder).matches(OLD, reset.getPasswordHash());
        verifyNoInteractions(refreshSessions, resetTokens);
    }

    @Test
    void successfulPasswordChangeLocksBeforeVerificationWithoutRevokingExistingSessions() {
        Athlete current = account(encoder.encode(OLD));
        String oldHash = current.getPasswordHash();
        when(athletes.findById(id)).thenReturn(Optional.of(current));
        when(athletes.findByIdForUpdate(id)).thenReturn(Optional.of(current));

        athleteService.changePassword(id, OLD, NEW);

        var calls = inOrder(athletes, encoder);
        calls.verify(athletes).findByIdForUpdate(id);
        calls.verify(encoder).matches(OLD, oldHash);
        calls.verify(encoder).encode(NEW);
        calls.verify(athletes).save(current);
        assertThat(current.getPasswordHash()).isNotEqualTo(oldHash);
        assertThat(new BCryptPasswordEncoder(4).matches(NEW, current.getPasswordHash())).isTrue();
        verifyNoInteractions(refreshSessions, resetTokens);
    }

    @Test
    void deletedAccountCannotChangePasswordEvenWithPreviouslyValidCredential() {
        Athlete deleted = account(encoder.encode(OLD));
        deleted.setDeletedAt(LocalDateTime.now());
        when(athletes.findById(id)).thenReturn(Optional.of(deleted));
        when(athletes.findByIdForUpdate(id)).thenReturn(Optional.of(deleted));

        assertThatThrownBy(() -> athleteService.changePassword(id, OLD, NEW))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("No se encontró atleta con UUID:");
        verify(encoder, never()).matches(any(), any());
        verify(athletes, never()).save(any());
    }
}

package com.atleta.demo.service;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.ThrowableProxyUtil;
import ch.qos.logback.core.read.ListAppender;
import com.atleta.demo.controller.AthleteController;
import com.atleta.demo.dto.request.GoogleAuthRequest;
import com.atleta.demo.dto.request.PasswordResetRequest;
import com.atleta.demo.dto.response.AuthResponse;
import com.atleta.demo.entity.Athlete;
import com.atleta.demo.repository.AthleteRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.HttpMessageConverterExtractor;
import org.springframework.web.client.RestTemplate;

import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;

@TestInstance(TestInstance.Lifecycle.PER_METHOD)
class GoogleTokenTransportContractTest {
    private static final String TOKEN = "synthetic-id-token-never-log";
    private static final String EMAIL = "synthetic-auth-email@example.invalid";
    private static final String SUBJECT = "synthetic-google-subject";
    private static final String RESET_SECRET = "synthetic-reset-secret-never-log";
    private static final String URL = "https://oauth2.googleapis.com/tokeninfo";
    private final AthleteRepository repository = mock(AthleteRepository.class);
    private final SessionLifecycleService sessions = mock(SessionLifecycleService.class);
    private final GoogleAuthService google = new GoogleAuthService(repository);
    private final AthleteController controller = new AthleteController(mock(AthleteService.class), google, sessions);
    private final ListAppender<ILoggingEvent> logs = new ListAppender<>();
    private final List<LoggerState> capturedLoggers = List.of(
            LoggerState.capture(GoogleAuthService.class),
            LoggerState.capture(AthleteController.class),
            LoggerState.capture(RestTemplate.class),
            LoggerState.capture(HttpMessageConverterExtractor.class)
    );
    private MockRestServiceServer server;

    @BeforeEach
    void setup() {
        ReflectionTestUtils.setField(google, "googleClientId", "fixture-audience");
        RestTemplate restTemplate = (RestTemplate) ReflectionTestUtils.getField(google, "restTemplate");
        server = MockRestServiceServer.bindTo(restTemplate).build();
        // The Spring test profile sets package logger levels to WARN and can be
        // initialized by an earlier test. Setting only ROOT cannot override them.
        logs.start();
        capturedLoggers.forEach(state -> {
            state.logger().setLevel(Level.DEBUG);
            state.logger().setAdditive(false);
            state.logger().addAppender(logs);
        });
    }

    @AfterEach
    void teardown() {
        capturedLoggers.forEach(state -> {
            state.logger().detachAppender(logs);
            state.logger().setLevel(state.level());
            state.logger().setAdditive(state.additive());
        });
        logs.stop();
    }

    @Test
    void validGoogleLoginUsesPostWithoutTokenInUriOrDebugLog() {
        server.expect(requestTo(URL)).andExpect(method(HttpMethod.POST))
                .andExpect(content().contentType(MediaType.APPLICATION_FORM_URLENCODED))
                .andExpect(content().string("id_token=" + TOKEN))
                .andRespond(withSuccess(tokenInfo("fixture-audience"), MediaType.APPLICATION_JSON));
        Athlete existing = new Athlete();
        existing.setEmail(EMAIL);
        existing.setNombre("QA");
        when(repository.findByGoogleId(SUBJECT)).thenReturn(Optional.of(existing));
        when(repository.save(any(Athlete.class))).thenReturn(existing);
        AuthResponse issued = mock(AuthResponse.class);
        when(sessions.createSession(existing)).thenReturn(issued);

        var response = controller.authenticateWithGoogle(new GoogleAuthRequest(TOKEN));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isSameAs(issued);
        verify(sessions).createSession(existing);
        verify(repository).findByGoogleId(SUBJECT);
        assertLog("Autenticacion con Google exitosa");
        server.verify();
        assertNoCredentialsInLogs();
    }

    @Test
    void providerHttpErrorEchoingCredentialReturnsBadRequestWithoutDisclosingIt() {
        server.expect(request -> {}).andRespond(withStatus(HttpStatus.BAD_REQUEST)
                .body("provider echoed " + TOKEN).contentType(MediaType.TEXT_PLAIN));

        var response = controller.authenticateWithGoogle(new GoogleAuthRequest(TOKEN));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody()).isNull();
        verifyNoInteractions(repository, sessions);
        server.verify();
        assertNoCredentialsInLogs();
    }

    @Test
    void providerUnexpectedIoErrorEchoingCredentialDoesNotLogThrowable() {
        server.expect(request -> {}).andRespond(request -> {
            throw new IOException("fixture transport failure contained " + TOKEN);
        });

        var response = controller.authenticateWithGoogle(new GoogleAuthRequest(TOKEN));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        verifyNoInteractions(repository, sessions);
        server.verify();
        assertNoCredentialsInLogs();
    }

    @Test
    void unexpectedAudienceStillRejectsLoginWithoutLoggingProviderClaim() {
        server.expect(request -> {}).andRespond(withSuccess(tokenInfo(TOKEN), MediaType.APPLICATION_JSON));

        var response = controller.authenticateWithGoogle(new GoogleAuthRequest(TOKEN));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        verifyNoInteractions(repository, sessions);
        server.verify();
        assertNoCredentialsInLogs();
    }

    @Test
    void newGoogleAccountAndLocalLinkDoNotLogProviderIdentity() {
        server.expect(requestTo(URL)).andRespond(withSuccess(tokenInfo("fixture-audience"), MediaType.APPLICATION_JSON));
        server.expect(requestTo(URL)).andRespond(withSuccess(tokenInfo("fixture-audience"), MediaType.APPLICATION_JSON));
        when(repository.findByGoogleId(SUBJECT)).thenReturn(Optional.empty());
        Athlete existing = new Athlete();
        existing.setEmail(EMAIL);
        existing.setNombre("QA");
        existing.setAuthProvider("LOCAL");
        when(repository.findByEmail(EMAIL)).thenReturn(Optional.empty(), Optional.of(existing));
        when(repository.save(any(Athlete.class))).thenAnswer(inv -> inv.getArgument(0));
        when(sessions.createSession(any(Athlete.class))).thenReturn(mock(AuthResponse.class));

        assertThat(controller.authenticateWithGoogle(new GoogleAuthRequest(TOKEN)).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(controller.authenticateWithGoogle(new GoogleAuthRequest(TOKEN)).getStatusCode()).isEqualTo(HttpStatus.OK);

        verify(repository, times(2)).findByEmail(EMAIL);
        verify(sessions, times(2)).createSession(any(Athlete.class));
        assertThat(existing.getGoogleId()).isEqualTo(SUBJECT);
        assertThat(existing.getAuthProvider()).isEqualTo("GOOGLE");
        server.verify();
        assertLog("Creando nuevo usuario con Google");
        assertLog("Vinculando cuenta local con Google");
        assertNoCredentialsInLogs();
    }

    @Test
    void googleRepositoryValidationErrorRemainsBadRequestWithoutLeakingContext() {
        server.expect(requestTo(URL)).andRespond(withSuccess(tokenInfo("fixture-audience"), MediaType.APPLICATION_JSON));
        when(repository.findByGoogleId(SUBJECT)).thenThrow(new IllegalArgumentException(EMAIL + TOKEN + SUBJECT));
        var response = controller.authenticateWithGoogle(new GoogleAuthRequest(TOKEN));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody()).isNull();
        verifyNoInteractions(sessions);
        server.verify();
        assertLog("Error en autenticacion con Google");
        assertNoCredentialsInLogs();
    }

    @Test
    void googleUnexpectedRepositoryErrorRemainsServerErrorWithoutLeakingContext() {
        server.expect(requestTo(URL)).andRespond(withSuccess(tokenInfo("fixture-audience"), MediaType.APPLICATION_JSON));
        when(repository.findByGoogleId(SUBJECT)).thenThrow(new IllegalStateException(EMAIL + TOKEN + SUBJECT));
        var response = controller.authenticateWithGoogle(new GoogleAuthRequest(TOKEN));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
        assertThat(response.getBody()).isNull();
        verifyNoInteractions(sessions);
        server.verify();
        assertLog("Error inesperado en autenticacion con Google");
        assertNoCredentialsInLogs();
    }

    @Test
    void resetDeliveryExceptionRemainsGenericAcceptedAndDoesNotLogCredential() {
        PasswordResetRequest request = new PasswordResetRequest();
        request.setEmail(EMAIL);
        doThrow(new IllegalStateException("mail provider " + EMAIL + RESET_SECRET))
                .when(sessions).requestPasswordReset(EMAIL);

        var response = controller.requestPasswordReset(request);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
        assertThat(response.getBody()).isNull();
        verify(sessions).requestPasswordReset(EMAIL);
        verifyNoInteractions(repository);
        assertLog("No se pudo entregar la recuperacion de contrasena");
        assertNoSensitiveLogs();
    }

    private void assertLog(String prefix) {
        assertThat(logs.list).anySatisfy(event -> assertThat(event.getFormattedMessage()).startsWith(prefix));
    }

    private String tokenInfo(String audience) {
        return """
                {"aud":"%s","exp":"%s","sub":"%s","email":"%s",
                 "name":"QA","email_verified":true}
                """.formatted(audience, Instant.now().plusSeconds(600).getEpochSecond(), SUBJECT, EMAIL);
    }

    private void assertNoCredentialsInLogs() {
        // Prove actual DEBUG transport and controller logging were observed, so
        // a disabled/misconfigured logger cannot create a vacuous passing test.
        assertThat(logs.list).anySatisfy(event -> {
            assertThat(event.getLoggerName()).isEqualTo(RestTemplate.class.getName());
            assertThat(event.getLevel()).isEqualTo(Level.DEBUG);
            assertThat(event.getFormattedMessage()).isEqualTo("HTTP POST " + URL);
        });
        assertThat(logs.list).anySatisfy(event -> {
            assertThat(event.getLoggerName()).isEqualTo(AthleteController.class.getName());
            assertThat(event.getFormattedMessage()).isEqualTo("Intento de autenticacion con Google");
        });
        assertNoSensitiveLogs();
    }

    private void assertNoSensitiveLogs() {
        assertThat(logs.list).isNotEmpty();
        for (ILoggingEvent event : logs.list) {
            assertThat(event.getFormattedMessage()).doesNotContain(TOKEN, EMAIL, SUBJECT, RESET_SECRET);
            if (event.getThrowableProxy() != null) {
                assertThat(ThrowableProxyUtil.asString(event.getThrowableProxy())).doesNotContain(TOKEN, EMAIL, SUBJECT, RESET_SECRET);
            }
        }
    }

    private record LoggerState(Logger logger, Level level, boolean additive) {
        static LoggerState capture(Class<?> type) {
            Logger logger = (Logger) LoggerFactory.getLogger(type);
            return new LoggerState(logger, logger.getLevel(), logger.isAdditive());
        }
    }
}

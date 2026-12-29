package com.atleta.demo.service;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.ThrowableProxyUtil;
import ch.qos.logback.core.read.ListAppender;
import com.atleta.demo.controller.AthleteController;
import com.atleta.demo.dto.request.GoogleAuthRequest;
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
import org.springframework.web.client.RestTemplate;

import java.io.IOException;
import java.time.Instant;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;

@TestInstance(TestInstance.Lifecycle.PER_METHOD)
class GoogleTokenTransportContractTest {
    private static final String TOKEN = "synthetic-id-token-never-log";
    private static final String URL = "https://oauth2.googleapis.com/tokeninfo";
    private final AthleteRepository repository = mock(AthleteRepository.class);
    private final SessionLifecycleService sessions = mock(SessionLifecycleService.class);
    private final GoogleAuthService google = new GoogleAuthService(repository);
    private final AthleteController controller = new AthleteController(mock(AthleteService.class), google, sessions);
    private final Logger root = (Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME);
    private final ListAppender<ILoggingEvent> logs = new ListAppender<>();
    private MockRestServiceServer server;
    private Level previousLevel;

    @BeforeEach
    void setup() {
        ReflectionTestUtils.setField(google, "googleClientId", "fixture-audience");
        RestTemplate restTemplate = (RestTemplate) ReflectionTestUtils.getField(google, "restTemplate");
        server = MockRestServiceServer.bindTo(restTemplate).build();
        previousLevel = root.getLevel();
        root.setLevel(Level.DEBUG);
        logs.start();
        root.addAppender(logs);
    }

    @AfterEach
    void teardown() {
        root.detachAppender(logs);
        logs.stop();
        root.setLevel(previousLevel);
    }

    @Test
    void validGoogleLoginUsesPostWithoutTokenInUriOrDebugLog() {
        server.expect(requestTo(URL)).andExpect(method(HttpMethod.POST))
                .andExpect(content().contentType(MediaType.APPLICATION_FORM_URLENCODED))
                .andExpect(content().string("id_token=" + TOKEN))
                .andRespond(withSuccess(tokenInfo("fixture-audience"), MediaType.APPLICATION_JSON));
        Athlete existing = new Athlete();
        existing.setEmail("qa@example.invalid");
        existing.setNombre("QA");
        when(repository.findByGoogleId("fixture-sub")).thenReturn(Optional.of(existing));
        when(repository.save(any(Athlete.class))).thenReturn(existing);
        AuthResponse issued = mock(AuthResponse.class);
        when(sessions.createSession(existing)).thenReturn(issued);

        var response = controller.authenticateWithGoogle(new GoogleAuthRequest(TOKEN));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isSameAs(issued);
        verify(sessions).createSession(existing);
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

    private String tokenInfo(String audience) {
        return """
                {"aud":"%s","exp":"%s","sub":"fixture-sub","email":"qa@example.invalid",
                 "name":"QA","email_verified":true}
                """.formatted(audience, Instant.now().plusSeconds(600).getEpochSecond());
    }

    private void assertNoCredentialsInLogs() {
        assertThat(logs.list).isNotEmpty();
        for (ILoggingEvent event : logs.list) {
            assertThat(event.getFormattedMessage()).doesNotContain(TOKEN);
            if (event.getThrowableProxy() != null) {
                assertThat(ThrowableProxyUtil.asString(event.getThrowableProxy())).doesNotContain(TOKEN);
            }
        }
    }
}

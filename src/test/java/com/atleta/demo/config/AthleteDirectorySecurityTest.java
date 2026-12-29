package com.atleta.demo.config;

import com.atleta.demo.security.ActiveSessionTokenValidator;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.ResponseEntity;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.head;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

// Actual application security chain; the probe would respond 204 if authorization failed open.
@WebMvcTest(controllers = AthleteDirectorySecurityTest.Probe.class)
@ContextConfiguration(classes = {SecurityConfig.class, AthleteDirectorySecurityTest.Probe.class})
@ActiveProfiles("test")
class AthleteDirectorySecurityTest {

    @Autowired MockMvc mvc;
    @MockBean ActiveSessionTokenValidator activeSessionTokenValidator;
    @MockBean JwtDecoder jwtDecoder;

    @ParameterizedTest
    @ValueSource(strings = {
        "/api/v1/athletes/by-email/person@example.test",
        "/api/v1/athletes/email-exists/person@example.test",
        "/api/v1/athletes/search?nombre=Persona",
        "/api/v1/athletes/registered-after?fecha=2026-01-01T00:00:00"
    })
    void ordinaryAuthenticatedAthleteCannotAccessPrivateDirectory(String path) throws Exception {
        mvc.perform(get(path).with(jwt())).andExpect(status().isForbidden());
        mvc.perform(get(path)).andExpect(status().isUnauthorized());
        mvc.perform(head(path).with(jwt())).andExpect(status().isForbidden());
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "/api/v1/athletes/00000000-0000-0000-0000-000000000001",
        "/api/v1/athletes/stats",
        "/api/v1/player-profiles/search?nombre=Persona",
        "/api/v1/ratings/leaderboard"
    })
    void unrelatedAuthenticatedReadsPassSecurity(String path) throws Exception {
        mvc.perform(get(path).with(jwt())).andExpect(status().isNoContent());
    }

    @RestController
    static class Probe {
        @RequestMapping("/api/v1/**")
        ResponseEntity<Void> probe() { return ResponseEntity.noContent().build(); }
    }
}

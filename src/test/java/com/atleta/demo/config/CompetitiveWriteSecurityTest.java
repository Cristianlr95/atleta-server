package com.atleta.demo.config;

import com.atleta.demo.security.ActiveSessionTokenValidator;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

// Isolated MVC slice: actual application security chain, no repositories or database.
@WebMvcTest(controllers = CompetitiveWriteSecurityTest.Probe.class)
@ContextConfiguration(classes = {SecurityConfig.class, CompetitiveWriteSecurityTest.Probe.class})
@ActiveProfiles("test")
class CompetitiveWriteSecurityTest {
    @Autowired MockMvc mvc;
    @MockBean ActiveSessionTokenValidator activeSessionTokenValidator;
    @MockBean JwtDecoder jwtDecoder;

    @ParameterizedTest
    @CsvSource({
        "POST,/api/v1/ratings/update",
        "POST,/api/v1/ratings/update-rotative-goalkeeper",
        "PUT,/api/v1/player-profiles/trust-score",
        "PUT,/api/v1/player-profiles/123/positions/4/experience"
    })
    void authenticatedClientCannotWriteCompetitiveRewards(String method, String path) throws Exception {
        mvc.perform(request(HttpMethod.valueOf(method), path).with(jwt()))
                .andExpect(status().isForbidden());
    }

    @ParameterizedTest
    @CsvSource({
        "GET,/api/v1/ratings/player/123",
        "GET,/api/v1/player-profiles/123",
        "PUT,/api/v1/matches/1/status",
        "POST,/api/v1/matches/1/mvp/vote"
    })
    void unrelatedAuthenticatedRoutesPassSecurity(String method, String path) throws Exception {
        mvc.perform(request(HttpMethod.valueOf(method), path).with(jwt()))
                .andExpect(status().isNoContent());
    }

    @RestController
    static class Probe {
        @RequestMapping("/api/v1/**")
        ResponseEntity<Void> probe() { return ResponseEntity.noContent().build(); }
    }
}

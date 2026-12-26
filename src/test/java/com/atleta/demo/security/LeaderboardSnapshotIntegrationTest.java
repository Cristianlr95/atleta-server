package com.atleta.demo.security;

import com.atleta.demo.dto.request.CreateAthleteRequest;
import com.atleta.demo.dto.request.LoginRequest;
import com.atleta.demo.enums.GenderType;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class LeaderboardSnapshotIntegrationTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;

    @Test
    void snapshotRequiresAuthenticationAndPreservesTheLegacyList() throws Exception {
        String endpoint = "/api/v1/ratings/leaderboard";
        mockMvc.perform(get(endpoint).param("includePosition", "true"))
                .andExpect(status().isUnauthorized());

        CreateAthleteRequest account = new CreateAthleteRequest();
        account.setEmail("leaderboard-snapshot@example.com");
        account.setPassword("password123");
        account.setNombre("Ranking Snapshot Test");
        account.setGenero(GenderType.MASCULINO);
        mockMvc.perform(post("/api/v1/athletes/register").contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(account)))
                .andExpect(status().isCreated());

        String login = mockMvc.perform(post("/api/v1/athletes/login").contentType(APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new LoginRequest(account.getEmail(), account.getPassword()))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String auth = "Bearer " + objectMapper.readTree(login).get("accessToken").asText();

        mockMvc.perform(get(endpoint).header("Authorization", auth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").isArray());
        mockMvc.perform(get(endpoint).header("Authorization", auth).param("includePosition", "false"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").isArray());
        mockMvc.perform(get(endpoint).header("Authorization", auth).param("includePosition", "true"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.entries").isArray())
                .andExpect(jsonPath("$.position.rank").doesNotExist())
                .andExpect(jsonPath("$.position.totalEligible").isNumber())
                .andExpect(jsonPath("$.position.unrankedReason").value("NO_ELIGIBLE_GLOBAL_HISTORY"));
        mockMvc.perform(get(endpoint).header("Authorization", auth).param("includePosition", "true")
                        .param("roleType", "ATAQUE").param("limit", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.entries").isArray())
                .andExpect(jsonPath("$.position.rank").doesNotExist())
                .andExpect(jsonPath("$.position.unrankedReason").value("NO_ELIGIBLE_ROLE_HISTORY"));
    }
}

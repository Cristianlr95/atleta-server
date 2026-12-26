package com.atleta.demo.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.util.TestPropertyValues;
import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.web.servlet.MockMvc;

import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@ContextConfiguration(initializers = BetaCorsIntegrationTest.BetaCorsOnly.class)
class BetaCorsIntegrationTest {
    private static final String WEB = "https://atleta-beta.pages.dev";
    private static final String ANDROID = "https://localhost";

    private static final String API = "https://atleta-beta-api.onrender.com";

    @Autowired
    private MockMvc mvc;

    @ParameterizedTest
    @ValueSource(strings = {WEB, ANDROID})
    void acceptsExactWebAndAndroidOrigins(String origin) throws Exception {

        mvc.perform(options(API + "/api/v1/athletes/login")
                        .header(HttpHeaders.ORIGIN, origin)
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST")
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS, "content-type"))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, origin))
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_HEADERS, containsString("content-type")));

        mvc.perform(options(API + "/api/v1/athletes/register")
                        .header(HttpHeaders.ORIGIN, origin)
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST")
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS, "content-type,x-beta-invite"))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, origin))
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_HEADERS, containsString("x-beta-invite")));

        mvc.perform(options(API + "/api/v1/matches")
                        .header(HttpHeaders.ORIGIN, origin)
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST")
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS, "authorization,content-type,idempotency-key"))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, origin))
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_HEADERS, containsString("idempotency-key")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"https://invalid.example", "http://localhost", "https://localhost:8443"})
    void rejectsOtherOrigins(String origin) throws Exception {
        mvc.perform(options(API + "/api/v1/athletes/login")
                        .header(HttpHeaders.ORIGIN, origin)
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST")
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS, "content-type"))
                .andExpect(status().isForbidden())
                .andExpect(header().doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN));
    }

    @Test
    void nativeOriginStillNeedsAuthenticationAndAllowedHeaders() throws Exception {
        mvc.perform(get(API + "/api/v1/matches").header(HttpHeaders.ORIGIN, ANDROID))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, ANDROID));

        mvc.perform(options(API + "/api/v1/matches")
                        .header(HttpHeaders.ORIGIN, ANDROID)
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST")
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS, "x-unapproved-header"))
                .andExpect(status().isForbidden());
    }

    static class BetaCorsOnly implements ApplicationContextInitializer<ConfigurableApplicationContext> {
        @Override
        public void initialize(ConfigurableApplicationContext context) {
            var yaml = new YamlPropertiesFactoryBean();
            yaml.setResources(new ClassPathResource("application-beta.yaml"));
            var properties = yaml.getObject();
            // Load only CORS from beta, keeping database and credentials in the isolated test profile.
            TestPropertyValues.of(
                    "FRONTEND_URL=" + WEB,
                    "app.cors.allowed-origin-patterns=" + properties.getProperty("app.cors.allowed-origin-patterns"),
                    "app.cors.allowed-headers=" + properties.getProperty("app.cors.allowed-headers")
            ).applyTo(context);
        }
    }
}

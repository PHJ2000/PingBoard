package com.pingboard.security.config;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import org.springframework.http.MediaType;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
class SecurityIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Test
    void healthEndpointIsPublic() throws Exception {
        mockMvc.perform(get("/actuator/health"))
                .andExpect(status().isOk());
    }

    @Test
    void monitorApiRequiresAuthentication() throws Exception {
        mockMvc.perform(get("/api/monitors"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void monitorApiAcceptsConfiguredOperatorCredentials() throws Exception {
        mockMvc.perform(get("/api/monitors").with(httpBasic("operator", "operator-test-fixture")))
                .andExpect(status().isOk());
    }

    @Test
    void addressCatalogIsPrivateAndActionsRequireCsrf() throws Exception {
        mockMvc.perform(get("/api/desk")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/actuator/prometheus")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/desk").with(httpBasic("operator", "operator-test-fixture")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.targets").isArray());
        mockMvc.perform(post("/api/monitors").with(httpBasic("operator", "operator-test-fixture")))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/dev/sentry-test").with(csrf()).with(httpBasic("operator", "operator-test-fixture")))
                .andExpect(status().isNotFound());
    }

    @Test
    void maintenanceEnforcesCsrfWholeMinutesAndSchedulerAvailability() throws Exception {
        String path = "/api/monitors/1/maintenance";
        mockMvc.perform(post(path).with(httpBasic("operator", "operator-test-fixture")))
                .andExpect(status().isForbidden());
        for (String n : java.util.List.of("0", "1441", "1.4", "null")) {
            mockMvc.perform(post(path).with(csrf()).with(httpBasic("operator", "operator-test-fixture"))
                    .header("X-Configuration-Revision", "old").contentType(MediaType.APPLICATION_JSON)
                    .content("{\"minutes\":" + n + "}")).andExpect(status().isBadRequest());
        }
        mockMvc.perform(post(path).with(csrf()).with(httpBasic("operator", "operator-test-fixture"))
                .header("X-Configuration-Revision", "old").contentType(MediaType.APPLICATION_JSON)
                .content("{\"minutes\":15}")).andExpect(status().isConflict());
        mockMvc.perform(get("/api/desk").with(httpBasic("operator", "operator-test-fixture")))
                .andExpect(jsonPath("$.scheduledChecks").value(false));
    }

    @Test
    void incidentArchiveRequiresLoginCsrfAndAValidatedFilter() throws Exception {
        var path = "/api/desk/incidents/archive?export=true";
        var auth = httpBasic("operator", "operator-test-fixture");
        var body = """
                {"from":"2026-06-01","to":"2026-06-30","zone":"Asia/Seoul","outcome":"RECOVERED","query":""}
                """;
        mockMvc.perform(post(path).with(csrf())).andExpect(status().isUnauthorized());
        mockMvc.perform(post(path).with(auth)).andExpect(status().isForbidden());
        mockMvc.perform(post(path).with(auth).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk()).andExpect(jsonPath("$.incidents").isArray());
        for (var invalid : java.util.List.of("{}", body.replace("RECOVERED", "OPEN"),
                body.replace("Asia/Seoul", "unknown"), body.replace("2026-06-01", "2025-06-01"))) {
            mockMvc.perform(post(path).with(auth).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(invalid))
                    .andExpect(status().isBadRequest());
        }
    }

    @Test
    void missingIntervalAndUnlistedTargetFailValidation() throws Exception {
        for (String body : java.util.List.of(
                """
                {"name":"검증","url":"https://example.com","environment":"검증"}
                """,
                """
                {"name":"검증","url":"https://example.com/different","intervalSeconds":60,"environment":"검증"}
                """)) {
            mockMvc.perform(post("/api/monitors").with(csrf()).with(httpBasic("operator", "operator-test-fixture"))
                    .contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isBadRequest());
        }
    }
}

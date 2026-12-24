package com.samruddhi.scheduler.controller;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * Auth failures use the same error envelope as every other API error —
 * machine-readable everywhere, no HTML login pages, no bare bodies.
 */
@WebMvcTest(SecurityEnvelopeTest.ProbeController.class)
@Import(ControllerSecurityTestConfig.class)
class SecurityEnvelopeTest {

    @RestController
    static class ProbeController {
        @GetMapping("/jobs-probe")
        public String jobs() {
            return "ok";
        }

        @GetMapping("/worker/ping")
        public String workerPing() {
            return "ok";
        }
    }

    @Autowired MockMvc mockMvc;

    private static final String BASIC = "Basic "
            + java.util.Base64.getEncoder().encodeToString("admin:admin123".getBytes());

    @Test
    void apiUnauthorizedUsesEnvelope() throws Exception {
        mockMvc.perform(get("/jobs-probe"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.message").exists())
                .andExpect(jsonPath("$.timestamp").exists());
    }

    @Test
    void workerTokenFailureUsesEnvelope() throws Exception {
        mockMvc.perform(get("/worker/ping").header("X-Worker-Token", "wrong"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.timestamp").exists());
    }

    @Test
    void adminCredentialOnWorkerRealmIsStillUnauthorized() throws Exception {
        // The token filter runs before role evaluation: a valid admin
        // credential is meaningless on the worker realm → 401, never 403/HTML.
        // (The access-denied handler stays for defense in depth.)
        mockMvc.perform(get("/worker/ping").header("Authorization", BASIC))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.success").value(false));
    }
}

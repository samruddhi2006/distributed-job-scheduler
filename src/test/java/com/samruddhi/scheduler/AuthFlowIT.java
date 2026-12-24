package com.samruddhi.scheduler;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * End-to-end authentication/authorization workflow against real PostgreSQL +
 * the full security filter chain: env-admin seeding, signup, login, opaque
 * Bearer sessions, the role matrix (ADMIN vs OPERATOR), password change with
 * session revocation, logout, disable/promote administration, and auth audit
 * records. Requires Docker; run with {@code mvn verify -Dci.it=true}.
 */
@EnabledIfSystemProperty(named = "ci.it", matches = "true")
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Testcontainers
class AuthFlowIT {

    @Container
    static final PostgreSQLContainer<?> PG = new PostgreSQLContainer<>("postgres:16");

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("DB_URL", PG::getJdbcUrl);
        registry.add("DB_USER", PG::getUsername);
        registry.add("DB_PASS", PG::getPassword);
        registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
    }

    private static final String PASSWORD = "Passw0rdx!";

    @Autowired MockMvc mvc;

    private static String uniqueName() {
        return "op-" + UUID.randomUUID().toString().substring(0, 8);
    }

    private static String bearer(String token) {
        return "Bearer " + token;
    }

    private String token(MvcResult result) throws Exception {
        return JsonPath.read(result.getResponse().getContentAsString(StandardCharsets.UTF_8), "$.data.token");
    }

    private String login(String username, String password) throws Exception {
        MvcResult result = mvc.perform(post("/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}"))
                .andExpect(status().isOk())
                .andReturn();
        return token(result);
    }

    private MvcResult signup(String username, String password) throws Exception {
        return mvc.perform(post("/auth/signup").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}"))
                .andExpect(status().isCreated())
                .andReturn();
    }

    // ------------------------------------------------------------------ tests

    @Test
    void signupLoginAndRoleMatrix() throws Exception {
        // The env admin must be seeded and able to sign in.
        String adminToken = login("admin", "admin123");

        String op = uniqueName();
        MvcResult signupResult = signup(op, PASSWORD);
        String opToken = token(signupResult);
        String opBody = signupResult.getResponse().getContentAsString(StandardCharsets.UTF_8);
        org.junit.jupiter.api.Assertions.assertEquals("OPERATOR", JsonPath.read(opBody, "$.data.user.role"),
                "accounts after the seeded admin are OPERATORs");

        // Operator identity round-trip.
        mvc.perform(get("/auth/me").header("Authorization", bearer(opToken)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.username").value(op))
                .andExpect(jsonPath("$.data.role").value("OPERATOR"));

        // Reads allowed, schedule mutations denied.
        mvc.perform(get("/jobs").header("Authorization", bearer(opToken)))
                .andExpect(status().isOk());
        mvc.perform(get("/workers").header("Authorization", bearer(opToken)))
                .andExpect(status().isOk());
        mvc.perform(post("/jobs").header("Authorization", bearer(opToken))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"denied-job\",\"jobType\":\"SHELL\","
                                + "\"command\":\"echo hi\",\"cronExpression\":\"0 0 * * * *\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.success").value(false));
        mvc.perform(delete("/jobs/1").header("Authorization", bearer(opToken)))
                .andExpect(status().isForbidden());
        mvc.perform(patch("/jobs/1").header("Authorization", bearer(opToken))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"x\"}"))
                .andExpect(status().isForbidden());

        // Run operations pass authorization (unknown run → 404, never 403).
        mvc.perform(post("/runs/999999/retry").header("Authorization", bearer(opToken)))
                .andExpect(status().isNotFound());

        // Admin-only surfaces.
        mvc.perform(get("/audit").header("Authorization", bearer(opToken)))
                .andExpect(status().isForbidden());
        mvc.perform(get("/audit").header("Authorization", bearer(adminToken)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));
        mvc.perform(get("/users").header("Authorization", bearer(opToken)))
                .andExpect(status().isForbidden());
        mvc.perform(get("/users").param("search", op).header("Authorization", bearer(adminToken)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(1))
                .andExpect(jsonPath("$.data.items[0].username").value(op));

        // Worker deregistration is admin-only.
        mvc.perform(delete("/workers/1").header("Authorization", bearer(opToken)))
                .andExpect(status().isForbidden());
    }

    @Test
    void sessionLifecyclePasswordChangeAndRevocation() throws Exception {
        String user = uniqueName();
        String signupToken = token(signup(user, PASSWORD));
        String loginToken = login(user, PASSWORD);

        mvc.perform(get("/auth/me").header("Authorization", bearer(signupToken)))
                .andExpect(status().isOk());

        // Wrong current password: 400 (not 401 — no global signout).
        mvc.perform(post("/auth/change-password").header("Authorization", bearer(loginToken))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"currentPassword\":\"Wrong123x!\",\"newPassword\":\"R3setpass!x\"}"))
                .andExpect(status().isBadRequest());

        // Correct change keeps the session used, revokes the others.
        mvc.perform(post("/auth/change-password").header("Authorization", bearer(loginToken))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"currentPassword\":\"" + PASSWORD + "\",\"newPassword\":\"R3setpass!x\"}"))
                .andExpect(status().isOk());
        mvc.perform(get("/auth/me").header("Authorization", bearer(signupToken)))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/auth/me").header("Authorization", bearer(loginToken)))
                .andExpect(status().isOk());

        // Old password is dead; new one works and can be logged out.
        mvc.perform(post("/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + user + "\",\"password\":\"" + PASSWORD + "\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.success").value(false));
        String freshToken = login(user, "R3setpass!x");
        mvc.perform(post("/auth/logout").header("Authorization", bearer(freshToken)))
                .andExpect(status().isOk());
        mvc.perform(get("/auth/me").header("Authorization", bearer(freshToken)))
                .andExpect(status().isUnauthorized());

        // Unknown user / wrong password: same 401 envelope.
        mvc.perform(post("/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"ghost-user\",\"password\":\"Whatever1!\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.success").value(false));
    }

    @Test
    void adminPromotesAndDisablesWithSelfLockoutGuardsAndAudit() throws Exception {
        String adminToken = login("admin", "admin123");
        String adminId = JsonPath.read(mvc.perform(get("/auth/me").header("Authorization", bearer(adminToken)))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8), "$.data.id").toString();

        String user = uniqueName();
        MvcResult signupResult = signup(user, PASSWORD);
        String userToken = token(signupResult);
        String userId = JsonPath.read(signupResult.getResponse().getContentAsString(StandardCharsets.UTF_8),
                "$.data.user.id").toString();

        // Promotion takes effect on the very next request.
        mvc.perform(patch("/users/" + userId).header("Authorization", bearer(adminToken))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"role\":\"ADMIN\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.role").value("ADMIN"));
        mvc.perform(get("/auth/me").header("Authorization", bearer(userToken)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.role").value("ADMIN"));
        mvc.perform(get("/audit").header("Authorization", bearer(userToken)))
                .andExpect(status().isOk());

        // Disable: sessions die immediately, login is 403.
        mvc.perform(patch("/users/" + userId).header("Authorization", bearer(adminToken))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"enabled\":false}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.enabled").value(false));
        mvc.perform(get("/auth/me").header("Authorization", bearer(userToken)))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + user + "\",\"password\":\"" + PASSWORD + "\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("disabled")));

        // Self-lockout guards: 409 on self-demote / self-disable.
        mvc.perform(patch("/users/" + adminId).header("Authorization", bearer(adminToken))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"role\":\"OPERATOR\"}"))
                .andExpect(status().isConflict());
        mvc.perform(patch("/users/" + adminId).header("Authorization", bearer(adminToken))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"enabled\":false}"))
                .andExpect(status().isConflict());

        // Every step above is on the durable audit trail.
        mvc.perform(get("/audit").param("action", "user.signup")
                        .header("Authorization", bearer(adminToken)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(org.hamcrest.Matchers.greaterThanOrEqualTo(1)));
        mvc.perform(get("/audit").param("action", "user.role_change")
                        .header("Authorization", bearer(adminToken)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(org.hamcrest.Matchers.greaterThanOrEqualTo(1)));
        mvc.perform(get("/audit").param("action", "user.disable")
                        .header("Authorization", bearer(adminToken)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalElements").value(org.hamcrest.Matchers.greaterThanOrEqualTo(1)));
    }
}

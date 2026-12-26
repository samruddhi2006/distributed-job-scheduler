package com.samruddhi.scheduler;

import com.jayway.jsonpath.JsonPath;
import com.samruddhi.scheduler.dto.CancelJobResponse;
import com.samruddhi.scheduler.dto.CreateJobRequest;
import com.samruddhi.scheduler.dto.JobResponse;
import com.samruddhi.scheduler.entity.JobRun;
import com.samruddhi.scheduler.entity.JobStatus;
import com.samruddhi.scheduler.entity.JobType;
import com.samruddhi.scheduler.entity.PublicStatus;
import com.samruddhi.scheduler.entity.RunStatus;
import com.samruddhi.scheduler.entity.ScheduleType;
import com.samruddhi.scheduler.repository.JobRunRepository;
import com.samruddhi.scheduler.service.JobService;
import com.samruddhi.scheduler.service.StatusMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * End-to-end one-time / delayed scheduling + cancellation and the {@code /api}
 * route aliases, against real PostgreSQL 16 with the full Flyway chain
 * (including V13) and the production security filter chain.
 * Requires Docker; run with {@code mvn verify -Dci.it=true}.
 */
@EnabledIfSystemProperty(named = "ci.it", matches = "true")
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Testcontainers
class OneTimeSchedulingIT {

    @Container
    static final PostgreSQLContainer<?> PG = new PostgreSQLContainer<>("postgres:16");

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("DB_URL", PG::getJdbcUrl);
        registry.add("DB_USER", PG::getUsername);
        registry.add("DB_PASS", PG::getPassword);
        registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
    }

    @Autowired JobService jobService;
    @Autowired JobRunRepository runRepository;
    @Autowired JdbcTemplate jdbc;
    @Autowired MockMvc mvc;

    private CreateJobRequest onceJob(long delaySeconds) {
        CreateJobRequest r = new CreateJobRequest();
        r.setName("once-" + UUID.randomUUID().toString().substring(0, 8));
        r.setType(JobType.API);
        r.setStatus(JobStatus.ACTIVE);
        r.setScheduleType(ScheduleType.ONCE);
        r.setDelay(delaySeconds);
        return r;
    }

    private String adminToken() throws Exception {
        MvcResult result = mvc.perform(post("/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"admin\",\"password\":\"admin123\"}"))
                .andExpect(status().isOk())
                .andReturn();
        return JsonPath.read(result.getResponse().getContentAsString(StandardCharsets.UTF_8), "$.data.token");
    }

    @Test
    void flywayV13AddsOneTimeColumnsAndRelaxesExpression() {
        Map<String, String> columns = jdbc.query(
                "select column_name, is_nullable from information_schema.columns "
                        + "where table_name = 'jobs' and column_name in "
                        + "('schedule_type','run_at','schedule_expression')",
                rs -> {
                    Map<String, String> found = new java.util.HashMap<>();
                    while (rs.next()) {
                        found.put(rs.getString("column_name"), rs.getString("is_nullable"));
                    }
                    return found;
                });

        assertTrue(columns.containsKey("schedule_type"), "V13 adds jobs.schedule_type");
        assertTrue(columns.containsKey("run_at"), "V13 adds jobs.run_at");
        assertEquals("YES", columns.get("schedule_expression"),
                "V13 makes schedule_expression nullable for ONCE jobs");
    }

    @Test
    void delayedOnceJobDurablySchedulesExactlyOneRun() {
        JobResponse job = jobService.createJob(onceJob(3600));

        assertEquals(ScheduleType.ONCE, job.getScheduleType());
        assertNull(job.getScheduleExpression());
        assertNotNull(job.getRunAt());
        assertEquals(PublicStatus.PENDING, job.getPublicStatus());

        JobRun run = runRepository.findByJobIdAndOccurrenceKey(job.getId(), "once").orElseThrow();
        assertEquals(RunStatus.QUEUED, run.getStatus());
        // PostgreSQL TIMESTAMP rounds/truncates to microseconds; compare within 1 ms.
        assertTrue(Duration.between(job.getRunAt(), run.getNextAttemptAt()).abs().toMillis() <= 1,
                "persisted run_at matches the returned runAt");
        assertEquals("once", run.getOccurrenceKey());
        assertEquals(PublicStatus.PENDING,
                StatusMapper.toPublic(run.getStatus(), run.getAttemptCount()));

        LocalDateTime expected = LocalDateTime.ofInstant(
                Instant.now().plusSeconds(3600), ZoneOffset.UTC);
        assertTrue(Duration.between(expected, run.getNextAttemptAt()).abs().getSeconds() < 10,
                "delayed run is eligible ~3600s from submission");
    }

    @Test
    void cancellingAOnceJobDurablyCancelsItsQueuedRun() {
        JobResponse job = jobService.createJob(onceJob(3600));

        CancelJobResponse cancelled = jobService.cancelJob(job.getId());

        assertEquals(1, cancelled.getCancelledQueued());
        assertEquals(0, cancelled.getCancelRequestedRunning());
        JobRun run = runRepository.findByJobIdAndOccurrenceKey(job.getId(), "once").orElseThrow();
        assertEquals(RunStatus.CANCELLED, run.getStatus());
        assertTrue(run.getCancelRequested());
        assertNull(run.getNextAttemptAt());
        assertEquals(JobStatus.PAUSED, jobService.getJobById(job.getId()).getStatus());
    }

    @Test
    void apiPrefixedAliasCreatesAndCancelsAOnceJobOverHttp() throws Exception {
        // Unauthenticated /api routes are still protected (alias runs before auth).
        mvc.perform(get("/api/jobs")).andExpect(status().isUnauthorized());

        String token = "Bearer " + adminToken();

        String body = "{\"name\":\"api-" + UUID.randomUUID().toString().substring(0, 8) + "\","
                + "\"type\":\"API\",\"status\":\"ACTIVE\",\"scheduleType\":\"ONCE\",\"delay\":3600}";
        MvcResult created = mvc.perform(post("/api/jobs")
                        .header("Authorization", token)
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.scheduleType").value("ONCE"))
                .andExpect(jsonPath("$.data.publicStatus").value("PENDING"))
                .andReturn();
        int id = JsonPath.read(created.getResponse().getContentAsString(StandardCharsets.UTF_8), "$.data.id");

        mvc.perform(get("/api/jobs/" + id).header("Authorization", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(id))
                .andExpect(jsonPath("$.data.scheduleType").value("ONCE"));

        mvc.perform(post("/api/jobs/" + id + "/cancel").header("Authorization", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.cancelledQueued").value(1));
    }
}

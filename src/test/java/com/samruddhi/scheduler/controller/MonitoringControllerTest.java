package com.samruddhi.scheduler.controller;

import com.samruddhi.scheduler.dto.ExecutionTrendBucketResponse;
import com.samruddhi.scheduler.dto.JobHealthSummaryResponse;
import com.samruddhi.scheduler.dto.LongRunningRunResponse;
import com.samruddhi.scheduler.dto.MonitoringSummaryResponse;
import com.samruddhi.scheduler.service.MonitoringService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.Map;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(MonitoringController.class)
@Import(ControllerSecurityTestConfig.class)
class MonitoringControllerTest {

    @Autowired MockMvc mockMvc;

    @MockitoBean MonitoringService monitoringService;

    private static final String BASIC = "Basic "
            + java.util.Base64.getEncoder().encodeToString("admin:admin123".getBytes());

    @Test
    void unauthenticatedIsRejectedOnAllObservabilityEndpoints() throws Exception {
        for (String path : List.of("/monitoring/summary", "/monitoring/executions",
                "/monitoring/jobs", "/monitoring/long-running")) {
            mockMvc.perform(get(path)).andExpect(status().isUnauthorized());
        }
    }

    @Test
    void summaryReturnsAggregatesOnly() throws Exception {
        when(monitoringService.summary()).thenReturn(MonitoringSummaryResponse.builder()
                .jobsTotal(3).jobsByStatus(Map.of("ACTIVE", 2L, "PAUSED", 1L))
                .runsByStatus(Map.of("QUEUED", 3L)).queuedRuns(3).pendingRuns(1).retryingRuns(2).runningRuns(0)
                .oldestDueAgeSeconds(42).workersActive(2).workersInactive(0).workersDraining(1).workersOffline(0)
                .deadLetteredRuns(5).maxHeartbeatAgeSeconds(5).uptimeMillis(1234).dispatchMode("durable").build());
        mockMvc.perform(get("/monitoring/summary").header("Authorization", BASIC))
                .andExpect(status().isOk())
                .andExpect(header().exists("X-Correlation-Id"))
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.jobsTotal").value(3))
                .andExpect(jsonPath("$.data.queuedRuns").value(3))
                .andExpect(jsonPath("$.data.pendingRuns").value(1))
                .andExpect(jsonPath("$.data.retryingRuns").value(2))
                .andExpect(jsonPath("$.data.workersDraining").value(1))
                .andExpect(jsonPath("$.data.deadLetteredRuns").value(5))
                .andExpect(jsonPath("$.data.dispatchMode").value("durable"));
    }

    @Test
    void executionsForwardsWindowAndReturnsBuckets() throws Exception {
        when(monitoringService.executions("6h")).thenReturn(List.of(
                ExecutionTrendBucketResponse.builder().key("2026-12-22T10").ok(2).bad(1).warn(0).build()));
        mockMvc.perform(get("/monitoring/executions").param("window", "6h").header("Authorization", BASIC))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data[0].key").value("2026-12-22T10"))
                .andExpect(jsonPath("$.data[0].ok").value(2))
                .andExpect(jsonPath("$.data[0].bad").value(1));
    }

    @Test
    void jobsReturnsJobHealthSummaries() throws Exception {
        when(monitoringService.jobs()).thenReturn(List.of(JobHealthSummaryResponse.builder()
                .jobId(4).jobName("nightly").executionCount(10).successCount(8).failureCount(2)
                .successRate(80).failureRate(20).averageDurationMs(1500).longRunningCount(1).build()));
        mockMvc.perform(get("/monitoring/jobs").header("Authorization", BASIC))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].jobId").value(4))
                .andExpect(jsonPath("$.data[0].jobName").value("nightly"))
                .andExpect(jsonPath("$.data[0].averageDurationMs").value(1500));
    }

    @Test
    void longRunningForwardsThresholdAndReturnsRuns() throws Exception {
        when(monitoringService.longRunning(60000L)).thenReturn(List.of(LongRunningRunResponse.builder()
                .runId(9).jobName("nightly").status("RUNNING").workerId(3L)
                .startedAt("2026-12-22T09:00:00").elapsedDurationMs(90000L).thresholdMs(60000L).build()));
        mockMvc.perform(get("/monitoring/long-running").param("thresholdMs", "60000")
                        .header("Authorization", BASIC))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].runId").value(9))
                .andExpect(jsonPath("$.data[0].elapsedDurationMs").value(90000))
                .andExpect(jsonPath("$.data[0].thresholdMs").value(60000));
    }
}

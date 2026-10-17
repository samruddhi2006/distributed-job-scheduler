package com.samruddhi.scheduler.controller;

import com.samruddhi.scheduler.dto.MonitoringSummaryResponse;
import com.samruddhi.scheduler.service.MonitoringService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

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
    void unauthenticatedIsRejected() throws Exception {
        mockMvc.perform(get("/monitoring/summary")).andExpect(status().isUnauthorized());
    }

    @Test
    void summaryReturnsAggregatesOnly() throws Exception {
        when(monitoringService.summary()).thenReturn(MonitoringSummaryResponse.builder()
                .jobsTotal(3).jobsByStatus(Map.of("ACTIVE", 2L, "PAUSED", 1L))
                .runsByStatus(Map.of("QUEUED", 1L)).queuedRuns(1).runningRuns(0)
                .oldestDueAgeSeconds(42).workersActive(2).workersInactive(0).workersOffline(0)
                .maxHeartbeatAgeSeconds(5).uptimeMillis(1234).dispatchMode("durable").build());
        mockMvc.perform(get("/monitoring/summary").header("Authorization", BASIC))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.jobsTotal").value(3))
                .andExpect(jsonPath("$.data.queuedRuns").value(1))
                .andExpect(jsonPath("$.data.dispatchMode").value("durable"));
    }
}

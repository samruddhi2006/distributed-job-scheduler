package com.samruddhi.scheduler.controller;

import com.samruddhi.scheduler.dto.JobRunResponse;
import com.samruddhi.scheduler.dto.PaginatedResponse;
import com.samruddhi.scheduler.entity.RunStatus;
import com.samruddhi.scheduler.exception.ResourceNotFoundException;
import com.samruddhi.scheduler.service.RunOpsService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * Run-ops contract tests: auth, pagination bounds, state-conflict mapping and
 * idempotent-trigger status codes, through the real security filter chain.
 */
@WebMvcTest(RunController.class)
@Import(ControllerSecurityTestConfig.class)
class RunControllerTest {

    @Autowired MockMvc mockMvc;

    @MockitoBean RunOpsService runOpsService;

    private static final String BASIC = "Basic "
            + java.util.Base64.getEncoder().encodeToString("admin:admin123".getBytes());

    private JobRunResponse run() {
        return JobRunResponse.builder().id(1L).jobId(9L).occurrenceKey("manual:x")
                .status(RunStatus.QUEUED).attemptCount(0).maxAttempts(4).build();
    }

    @Test
    void unauthenticatedSearchIsRejected() throws Exception {
        mockMvc.perform(get("/runs"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void oversizedPageIs400() throws Exception {
        when(runOpsService.searchRuns(any(), any(), any(), any(), any(), any(),
                any(), any(), any(), any(), any(), anyInt(), anyInt()))
                .thenThrow(new IllegalArgumentException("size must be 1..100"));
        mockMvc.perform(get("/runs").header("Authorization", BASIC)
                        .param("page", "0").param("size", "500"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false));
    }

    @Test
    void negativePageIs400() throws Exception {
        when(runOpsService.searchRuns(any(), any(), any(), any(), any(), any(),
                any(), any(), any(), any(), any(), anyInt(), anyInt()))
                .thenThrow(new IllegalArgumentException("page must be >= 0"));
        mockMvc.perform(get("/runs").header("Authorization", BASIC)
                        .param("page", "-1"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void searchReturnsEnvelope() throws Exception {
        var page = PaginatedResponse.<JobRunResponse>builder()
                .items(List.of(run())).page(0).size(20).totalElements(1).totalPages(1).build();
        when(runOpsService.searchRuns(any(), any(), any(), any(), any(), any(),
                any(), any(), any(), any(), any(), eq(0), eq(20))).thenReturn(page);
        mockMvc.perform(get("/runs").header("Authorization", BASIC))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.totalElements").value(1));
    }

    @Test
    void unknownRunIs404() throws Exception {
        when(runOpsService.getRun(99L)).thenThrow(new ResourceNotFoundException("Run not found with id 99"));
        mockMvc.perform(get("/runs/99").header("Authorization", BASIC))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.success").value(false));
    }

    @Test
    void ineligibleRetryIs409() throws Exception {
        when(runOpsService.retryRun(eq(1L), anyString(), anyBoolean(), anyBoolean(), any()))
                .thenThrow(new IllegalStateException("Run 1 is RUNNING; only FAILED/CANCELLED runs can be retried"));
        mockMvc.perform(post("/runs/1/retry").header("Authorization", BASIC))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.success").value(false));
    }

    @Test
    void adminOverrideRetryForwardsFlagsAndReason() throws Exception {
        when(runOpsService.retryRun(eq(1L), anyString(), eq(true), eq(true), eq("fixed job config")))
                .thenReturn(com.samruddhi.scheduler.entity.JobRun.builder().id(1L).build());
        when(runOpsService.toResponse(any())).thenReturn(run());
        mockMvc.perform(post("/runs/1/retry").header("Authorization", BASIC)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"overrideExhausted\":true,\"reason\":\"fixed job config\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value(
                        org.hamcrest.Matchers.containsString("override")));
    }

    @Test
    void triggerReturns201ForNewRun() throws Exception {
        var run = run();
        when(runOpsService.triggerManual(eq(9L), isNull(), isNull(), anyString()))
                .thenReturn(new RunOpsService.Triggered(
                        com.samruddhi.scheduler.entity.JobRun.builder().id(1L).build(), true));
        when(runOpsService.toResponse(any())).thenReturn(run);
        mockMvc.perform(post("/runs/jobs/9/execute").header("Authorization", BASIC)
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.success").value(true));
    }

    @Test
    void triggerReplayReturns200() throws Exception {
        when(runOpsService.triggerManual(eq(9L), isNull(), eq("key-1"), anyString()))
                .thenReturn(new RunOpsService.Triggered(
                        com.samruddhi.scheduler.entity.JobRun.builder().id(1L).build(), false));
        when(runOpsService.toResponse(any())).thenReturn(run());
        mockMvc.perform(post("/runs/jobs/9/execute").header("Authorization", BASIC)
                        .header("Idempotency-Key", "key-1")
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("already exists")));
    }

    @Test
    void attemptSearchReturnsEnvelope() throws Exception {
        var page = PaginatedResponse.<com.samruddhi.scheduler.dto.JobAttemptSummary>builder()
                .items(List.of()).page(0).size(20).totalElements(0).totalPages(0).build();
        when(runOpsService.searchAttempts(any(), any(), any(), any(), any(), any(), any(), eq(0), eq(20)))
                .thenReturn(page);
        mockMvc.perform(get("/runs/attempts").header("Authorization", BASIC))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.totalElements").value(0));
    }

    @Test
    void deadLetterAndFailureSummaryEndpointsReturnEnvelopes() throws Exception {
        var page = PaginatedResponse.<JobRunResponse>builder()
                .items(List.of()).page(0).size(20).totalElements(0).totalPages(0).build();
        when(runOpsService.listDeadLetters(any(), any(), eq(0), eq(20))).thenReturn(page);
        mockMvc.perform(get("/runs/dead-letters").header("Authorization", BASIC)
                        .param("failureCategory", "TRANSIENT"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));

        var summary = com.samruddhi.scheduler.dto.FailureSummaryResponse.builder()
                .totalAttemptFailures(3).deadLetteredRuns(2).retryingRuns(1)
                .failuresByCategory(List.of()).deadLettersByCategory(List.of()).build();
        when(runOpsService.failureSummary()).thenReturn(summary);
        mockMvc.perform(get("/runs/failures/summary").header("Authorization", BASIC))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.deadLetteredRuns").value(2));
    }

    @Test
    void badFailureCategoryFilterIs400() throws Exception {
        mockMvc.perform(get("/runs").header("Authorization", BASIC)
                        .param("failureCategory", "NOT_A_CATEGORY"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false));
    }

    @Test
    void unsupportedSortIs400() throws Exception {
        when(runOpsService.searchRuns(any(), any(), any(), any(), any(), any(),
                any(), any(), any(), eq("drop"), any(), anyInt(), anyInt()))
                .thenThrow(new IllegalArgumentException("Unsupported sort field: drop"));
        mockMvc.perform(get("/runs").header("Authorization", BASIC)
                        .param("sort", "drop"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void badAttemptStatusIs400() throws Exception {
        mockMvc.perform(get("/runs/attempts").header("Authorization", BASIC)
                        .param("status", "BOGUS"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false));
    }

    @Test
    void cancelTerminalRunIs409() throws Exception {
        when(runOpsService.cancelRun(eq(1L), anyString()))
                .thenThrow(new IllegalStateException("Run 1 is already terminal (SUCCEEDED)"));
        mockMvc.perform(post("/runs/1/cancel").header("Authorization", BASIC))
                .andExpect(status().isConflict());
    }
}

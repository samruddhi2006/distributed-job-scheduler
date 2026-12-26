package com.samruddhi.scheduler.controller;

import com.samruddhi.scheduler.dto.CancelJobResponse;
import com.samruddhi.scheduler.dto.JobResponse;
import com.samruddhi.scheduler.entity.JobStatus;
import com.samruddhi.scheduler.entity.JobType;
import com.samruddhi.scheduler.exception.ResourceNotFoundException;
import com.samruddhi.scheduler.service.JobService;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Sort;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.LocalDateTime;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * API-contract tests through the real security filter chain (HTTP Basic).
 * Service layer is mocked; these tests pin status codes, auth behavior,
 * validation mapping and the shared error envelope.
 */
@WebMvcTest(JobController.class)
@Import(ControllerSecurityTestConfig.class)
class JobControllerTest {

    @Autowired MockMvc mockMvc;

    @MockitoBean JobService jobService;

    private static final String BASIC = "Basic "
            + java.util.Base64.getEncoder().encodeToString("admin:admin123".getBytes());

    private JobResponse job() {
        return JobResponse.builder().id(9L).name("j").type(JobType.API)
                .scheduleExpression("0 * * * * *").status(JobStatus.ACTIVE)
                .createdAt(LocalDateTime.now()).updatedAt(LocalDateTime.now()).build();
    }

    @Test
    void unauthenticatedRequestIsRejected() throws Exception {
        mockMvc.perform(get("/jobs"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void createJobReturns201() throws Exception {
        when(jobService.createJob(any())).thenReturn(job());
        mockMvc.perform(post("/jobs").header("Authorization", BASIC)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"j","type":"API","scheduleExpression":"0 * * * * *","status":"ACTIVE"}"""))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.name").value("j"));
    }

    @Test
    void createJobValidationFailureIs400WithEnvelope() throws Exception {
        mockMvc.perform(post("/jobs").header("Authorization", BASIC)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"type":"API","scheduleExpression":"not-a-cron","status":"ACTIVE"}"""))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.errors").isArray());
    }

    @Test
    void listJobsIsServerPaged() throws Exception {
        var page = com.samruddhi.scheduler.dto.PaginatedResponse.<JobResponse>builder()
                .items(java.util.List.of(job())).page(0).size(20).totalElements(1).totalPages(1).build();
        when(jobService.listJobs(
                null,
                null,
                null,
                null,
                null,
                0,
                20,
                "createdAt",
                Sort.Direction.DESC
        )).thenReturn(page);
        mockMvc.perform(get("/jobs").header("Authorization", BASIC))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.totalElements").value(1))
                .andExpect(jsonPath("$.data.items[0].name").value("j"));
    }

    @Test
    void apiPrefixedRouteReachesTheSameHandler() throws Exception {
        var page = com.samruddhi.scheduler.dto.PaginatedResponse.<JobResponse>builder()
                .items(java.util.List.of(job())).page(0).size(20).totalElements(1).totalPages(1).build();
        when(jobService.listJobs(
                null,
                null,
                null,
                null,
                null,
                0,
                20,
                "createdAt",
                Sort.Direction.DESC
        )).thenReturn(page);
        mockMvc.perform(get("/api/jobs").header("Authorization", BASIC))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].name").value("j"));
    }

    @Test
    void apiPrefixedRouteIsAlsoSecured() throws Exception {
        mockMvc.perform(get("/api/jobs"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void cancelJobReturnsSummary() throws Exception {
        when(jobService.cancelJob(9L)).thenReturn(CancelJobResponse.builder()
                .jobId(9L).cancelledQueued(2).cancelRequestedRunning(1).build());
        mockMvc.perform(post("/jobs/9/cancel").header("Authorization", BASIC))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.jobId").value(9))
                .andExpect(jsonPath("$.data.cancelledQueued").value(2))
                .andExpect(jsonPath("$.data.cancelRequestedRunning").value(1));
    }

    @Test
    void listJobsRejectsOversizedPage() throws Exception {
        when(jobService.listJobs(
                null, null, null, null, null,
                0, 500, "createdAt", Sort.Direction.DESC
        )).thenThrow(new IllegalArgumentException("size must be 1..100"));
        mockMvc.perform(get("/jobs").header("Authorization", BASIC).param("size", "500"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false));
    }

    @Test
    void concurrentWriteConflictIs409() throws Exception {
        when(jobService.updateJob(anyLong(), any())).thenThrow(
                new org.springframework.orm.ObjectOptimisticLockingFailureException("Job", 9L));
        mockMvc.perform(put("/jobs/9").header("Authorization", BASIC)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"j","type":"API","scheduleExpression":"0 * * * * *","status":"ACTIVE"}"""))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("another request")));
    }

    @Test
    void unknownJobIs404() throws Exception {
        when(jobService.getJobById(99L)).thenThrow(new ResourceNotFoundException("Job not found with id 99"));
        mockMvc.perform(get("/jobs/99").header("Authorization", BASIC))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.success").value(false));
    }

    @Test
    void deleteJobWithHistoryIs409() throws Exception {
        org.mockito.Mockito.doThrow(new IllegalStateException("Job 9 has execution history and cannot be deleted; pause it instead"))
                .when(jobService).deleteJob(9L);
        mockMvc.perform(delete("/jobs/9").header("Authorization", BASIC))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("pause")));
    }

    @Test
    void negativeMaxRetriesIs400() throws Exception {
        mockMvc.perform(post("/jobs").header("Authorization", BASIC)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"j","type":"API","scheduleExpression":"0 * * * * *","status":"ACTIVE","maxRetries":-1}"""))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false));
    }

    @Test
    void malformedIdIs400Not500() throws Exception {
        mockMvc.perform(get("/jobs/abc").header("Authorization", BASIC))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false));
    }

    @Test
    void unsupportedMethodIs405() throws Exception {
        mockMvc.perform(patch("/jobs").header("Authorization", BASIC)
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(jsonPath("$.success").value(false));
    }

    @Test
    void invalidTimezoneIs400() throws Exception {
        when(jobService.createJob(any())).thenThrow(new IllegalArgumentException("Invalid timezone: Mars"));
        mockMvc.perform(post("/jobs").header("Authorization", BASIC)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"j","type":"API","scheduleExpression":"0 * * * * *","status":"ACTIVE","timezone":"Mars"}"""))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false));
    }
}

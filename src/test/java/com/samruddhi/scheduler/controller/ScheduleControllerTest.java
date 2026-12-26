package com.samruddhi.scheduler.controller;

import com.samruddhi.scheduler.dto.JobScheduleResponse;
import com.samruddhi.scheduler.dto.SchedulePreviewResponse;
import com.samruddhi.scheduler.entity.ScheduleType;
import com.samruddhi.scheduler.service.ScheduleService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.LocalDateTime;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(ScheduleController.class)
@Import(ControllerSecurityTestConfig.class)
class ScheduleControllerTest {

    @Autowired MockMvc mockMvc;
    @MockitoBean ScheduleService scheduleService;

    private static final String BASIC = "Basic "
            + java.util.Base64.getEncoder().encodeToString("admin:admin123".getBytes());

    @Test
    void previewRequiresAuthentication() throws Exception {
        mockMvc.perform(post("/jobs/schedule/preview")
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void previewReturnsNextRuns() throws Exception {
        LocalDateTime next = LocalDateTime.now().plusMinutes(5);
        when(scheduleService.preview(any())).thenReturn(SchedulePreviewResponse.builder()
                .valid(true).message("Schedule is valid")
                .scheduleType(ScheduleType.CRON).timezone("UTC")
                .nextRuns(List.of(next)).build());

        mockMvc.perform(post("/jobs/schedule/preview").header("Authorization", BASIC)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"scheduleExpression\":\"0 */5 * * * *\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.valid").value(true))
                .andExpect(jsonPath("$.data.scheduleType").value("CRON"))
                .andExpect(jsonPath("$.data.nextRuns.length()").value(1));
    }

    @Test
    void validateReturnsInvalidEnvelopeForBadSchedule() throws Exception {
        when(scheduleService.preview(any())).thenReturn(SchedulePreviewResponse.builder()
                .valid(false).message("Invalid cron scheduleExpression: nope")
                .nextRuns(List.of()).build());

        mockMvc.perform(post("/jobs/schedule/validate").header("Authorization", BASIC)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"scheduleExpression\":\"nope\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.valid").value(false))
                .andExpect(jsonPath("$.data.message").value(
                        org.hamcrest.Matchers.containsString("Invalid cron")));
    }

    @Test
    void getScheduleReturnsPersistedState() throws Exception {
        when(scheduleService.getSchedule(anyLong())).thenReturn(JobScheduleResponse.builder()
                .jobId(9L).scheduleType(ScheduleType.INTERVAL)
                .intervalValue(15).intervalUnit(com.samruddhi.scheduler.entity.IntervalUnit.MINUTES)
                .effectiveMisfirePolicy("LATEST_ONLY").build());

        mockMvc.perform(get("/jobs/9/schedule").header("Authorization", BASIC))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.jobId").value(9))
                .andExpect(jsonPath("$.data.scheduleType").value("INTERVAL"))
                .andExpect(jsonPath("$.data.effectiveMisfirePolicy").value("LATEST_ONLY"));
    }

    @Test
    void apiPrefixedScheduleRouteIsSecuredAndWorks() throws Exception {
        when(scheduleService.getSchedule(anyLong())).thenReturn(JobScheduleResponse.builder()
                .jobId(9L).scheduleType(ScheduleType.CRON).build());

        mockMvc.perform(get("/api/jobs/9/schedule").header("Authorization", BASIC))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.scheduleType").value("CRON"));
    }
}

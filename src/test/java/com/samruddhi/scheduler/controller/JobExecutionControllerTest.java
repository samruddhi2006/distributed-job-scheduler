package com.samruddhi.scheduler.controller;

import com.samruddhi.scheduler.dto.JobExecutionResponse;
import com.samruddhi.scheduler.dto.PaginatedResponse;
import com.samruddhi.scheduler.service.JobExecutionService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Legacy execution history contract: auth, server paging, 404 mapping. */
@WebMvcTest(JobExecutionController.class)
@Import(ControllerSecurityTestConfig.class)
class JobExecutionControllerTest {

    @Autowired MockMvc mockMvc;

    @MockitoBean JobExecutionService jobExecutionService;

    private static final String BASIC = "Basic "
            + java.util.Base64.getEncoder().encodeToString("admin:admin123".getBytes());

    @Test
    void unauthenticatedIsRejected() throws Exception {
        mockMvc.perform(get("/executions/job/9")).andExpect(status().isUnauthorized());
    }

    @Test
    void historyIsServerPaged() throws Exception {
        var page = PaginatedResponse.<JobExecutionResponse>builder()
                .items(List.of()).page(0).size(20).totalElements(0).totalPages(0).build();
        when(jobExecutionService.getExecutionsByJobId(9L, 0, 20)).thenReturn(page);
        mockMvc.perform(get("/executions/job/9").header("Authorization", BASIC))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.totalElements").value(0));
    }

    @Test
    void oversizedPageIs400() throws Exception {
        when(jobExecutionService.getExecutionsByJobId(9L, 0, 500))
                .thenThrow(new IllegalArgumentException("size must be 1..100"));
        mockMvc.perform(get("/executions/job/9").header("Authorization", BASIC).param("size", "500"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false));
    }
}

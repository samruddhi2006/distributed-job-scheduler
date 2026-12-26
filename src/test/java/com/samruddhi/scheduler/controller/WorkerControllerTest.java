package com.samruddhi.scheduler.controller;

import com.samruddhi.scheduler.dto.WorkerResponse;
import com.samruddhi.scheduler.service.WorkerService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.LocalDateTime;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Worker registration contract: 201 vs 200 upsert, port validation, auth. */
@WebMvcTest(WorkerController.class)
@Import(ControllerSecurityTestConfig.class)
class WorkerControllerTest {

    @Autowired MockMvc mockMvc;

    @MockitoBean WorkerService workerService;

    private static final String BASIC = "Basic "
            + java.util.Base64.getEncoder().encodeToString("admin:admin123".getBytes());

    private WorkerResponse worker() {
        return WorkerResponse.builder().id(7L).workerName("w").host("localhost").port(8081)
                .status(com.samruddhi.scheduler.entity.WorkerStatus.ACTIVE)
                .lastHeartbeat(LocalDateTime.now()).build();
    }

    @Test
    void unauthenticatedIsRejected() throws Exception {
        mockMvc.perform(get("/workers")).andExpect(status().isUnauthorized());
    }

    @Test
    void firstRegistrationIs201() throws Exception {
        when(workerService.registerWorkerDetailed(any()))
                .thenReturn(new WorkerService.Registration(worker(), true));
        mockMvc.perform(post("/workers").header("Authorization", BASIC)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"workerName":"w","host":"localhost","port":8081}"""))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.workerName").value("w"));
    }

    @Test
    void replayRegistrationIs200() throws Exception {
        when(workerService.registerWorkerDetailed(any()))
                .thenReturn(new WorkerService.Registration(worker(), false));
        mockMvc.perform(post("/workers").header("Authorization", BASIC)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"workerName":"w","host":"localhost","port":8081}"""))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));
    }

    @Test
    void listWorkersIsServerPaged() throws Exception {
        var page = com.samruddhi.scheduler.dto.PaginatedResponse.<WorkerResponse>builder()
                .items(java.util.List.of(worker())).page(0).size(20).totalElements(1).totalPages(1).build();
        when(workerService.listWorkers(null, null, 0, 20)).thenReturn(page);
        mockMvc.perform(get("/workers").header("Authorization", BASIC))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.totalElements").value(1));
    }

    @Test
    void invalidPortIs400() throws Exception {
        for (String port : new String[]{"0", "99999"}) {
            mockMvc.perform(post("/workers").header("Authorization", BASIC)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"workerName\":\"w\",\"host\":\"localhost\",\"port\":" + port + "}"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.success").value(false));
        }
    }

    @Test
    void enableDisableAndDrainAreExposed() throws Exception {
        when(workerService.enableWorker(7L)).thenReturn(worker());
        when(workerService.disableWorker(7L)).thenReturn(worker());
        when(workerService.drainWorker(7L)).thenReturn(worker());

        mockMvc.perform(post("/workers/7/enable").header("Authorization", BASIC))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.enabled").value(true));
        mockMvc.perform(post("/workers/7/disable").header("Authorization", BASIC))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));
        mockMvc.perform(post("/workers/7/drain").header("Authorization", BASIC))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));
    }
}

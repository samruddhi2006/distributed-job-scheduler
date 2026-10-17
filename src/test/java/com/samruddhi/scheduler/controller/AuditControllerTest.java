package com.samruddhi.scheduler.controller;

import com.samruddhi.scheduler.dto.AuditEventResponse;
import com.samruddhi.scheduler.dto.PaginatedResponse;
import com.samruddhi.scheduler.service.AuditService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.LocalDateTime;
import java.util.List;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(AuditController.class)
@Import(ControllerSecurityTestConfig.class)
class AuditControllerTest {

    @Autowired MockMvc mockMvc;

    @MockitoBean AuditService auditService;

    private static final String BASIC = "Basic "
            + java.util.Base64.getEncoder().encodeToString("admin:admin123".getBytes());

    @Test
    void unauthenticatedRequestIsRejected() throws Exception {
        mockMvc.perform(get("/audit"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void returnsPagedEnvelope() throws Exception {
        when(auditService.search(isNull(), isNull(), isNull(), isNull(), isNull(), isNull(), eq(0), eq(20)))
                .thenReturn(PaginatedResponse.<AuditEventResponse>builder()
                        .items(List.of(AuditEventResponse.builder()
                                .id(1L).createdAt(LocalDateTime.now()).actor("admin")
                                .action("job.create").resourceType("job").resourceId("9")
                                .detail("name=demo").requestId("req-1").build()))
                        .page(0).size(20).totalElements(1).totalPages(1).build());

        mockMvc.perform(get("/audit").header("Authorization", BASIC))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.items[0].action").value("job.create"))
                .andExpect(jsonPath("$.data.items[0].resourceId").value("9"))
                .andExpect(jsonPath("$.data.totalElements").value(1));
    }

    @Test
    void passesFiltersThroughToService() throws Exception {
        when(auditService.search(eq("admin"), eq("run.cancel"), eq("run"), isNull(), isNull(), isNull(), eq(1), eq(50)))
                .thenReturn(PaginatedResponse.<AuditEventResponse>builder()
                        .items(List.of()).page(1).size(50).totalElements(0).totalPages(0).build());

        mockMvc.perform(get("/audit").header("Authorization", BASIC)
                        .param("actor", "admin").param("action", "run.cancel")
                        .param("resourceType", "run").param("page", "1").param("size", "50"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items").isEmpty());
    }

    @Test
    void invalidSizeIs400WithEnvelope() throws Exception {
        when(auditService.search(any(), any(), any(), any(), any(), any(), anyInt(), eq(1000)))
                .thenThrow(new IllegalArgumentException("size must be 1..100"));

        mockMvc.perform(get("/audit").header("Authorization", BASIC).param("size", "1000"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false));
    }
}

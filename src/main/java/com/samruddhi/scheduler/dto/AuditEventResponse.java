package com.samruddhi.scheduler.dto;

import lombok.Builder;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@Builder
public class AuditEventResponse {

    private Long id;
    private LocalDateTime createdAt;
    private String actor;
    private String action;
    private String resourceType;
    private String resourceId;
    private String detail;
    private String requestId;
}

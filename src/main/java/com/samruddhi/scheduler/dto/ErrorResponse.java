package com.samruddhi.scheduler.dto;

import lombok.Builder;
import lombok.Data;

import java.time.OffsetDateTime;
import java.util.List;

@Data
@Builder
public class ErrorResponse {

    private boolean success;

    private String message;

    private OffsetDateTime timestamp;

    @Builder.Default
    private List<String> errors = List.of();

    private String path;
}
package com.samruddhi.scheduler.dto;

import lombok.Builder;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@Builder
public class ApiResponse<T> {
    private boolean success;

    private String message;

    private T data;

    private LocalDateTime timestamp;
}

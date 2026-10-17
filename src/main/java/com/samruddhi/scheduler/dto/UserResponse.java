package com.samruddhi.scheduler.dto;

import com.samruddhi.scheduler.entity.AppRole;
import lombok.Builder;
import lombok.Data;

import java.time.LocalDateTime;

/** Public user view. Never contains the password hash or any token. */
@Data
@Builder
public class UserResponse {

    private Long id;
    private String username;
    private AppRole role;
    private Boolean enabled;
    private LocalDateTime createdAt;
    private LocalDateTime lastLoginAt;
}

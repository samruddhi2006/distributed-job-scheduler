package com.samruddhi.scheduler.dto;

import lombok.Builder;
import lombok.Data;

import java.time.LocalDateTime;

/** Login/signup result: the raw token plus the authenticated user. */
@Data
@Builder
public class AuthSessionResponse {

    private String token;
    private LocalDateTime expiresAt;
    private UserResponse user;
}

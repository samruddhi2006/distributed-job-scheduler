package com.samruddhi.scheduler.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class SignupRequest {

    @NotBlank
    @Size(min = 3, max = 32)
    @Pattern(regexp = "^[a-zA-Z0-9._-]+$",
            message = "letters, digits, dot, underscore and dash only")
    private String username;

    @NotBlank
    @Size(min = 8, max = 72, message = "must be 8-72 characters")
    private String password;
}

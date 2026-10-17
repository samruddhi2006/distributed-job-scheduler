package com.samruddhi.scheduler.dto;

import com.samruddhi.scheduler.entity.AppRole;
import lombok.Data;

/**
 * Admin user administration. At least one field must be present; null fields
 * are left unchanged.
 */
@Data
public class UpdateUserRequest {

    private AppRole role;
    private Boolean enabled;
}

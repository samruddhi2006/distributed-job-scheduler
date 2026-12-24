package com.samruddhi.scheduler.controller;

import com.samruddhi.scheduler.dto.ApiResponse;
import com.samruddhi.scheduler.dto.PaginatedResponse;
import com.samruddhi.scheduler.dto.UpdateUserRequest;
import com.samruddhi.scheduler.dto.UserResponse;
import com.samruddhi.scheduler.service.AuthService;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;

/** Admin user administration. The whole route is ADMIN-only (SecurityConfig). */
@RestController
@RequestMapping("/users")
public class UserController {

    private final AuthService authService;

    public UserController(AuthService authService) {
        this.authService = authService;
    }

    @GetMapping
    public ResponseEntity<ApiResponse<PaginatedResponse<UserResponse>>> search(
            @RequestParam(required = false) String search,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return ResponseEntity.ok(ApiResponse.<PaginatedResponse<UserResponse>>builder()
                .success(true).message("Users fetched successfully")
                .data(authService.search(search, page, size))
                .timestamp(LocalDateTime.now()).build());
    }

    /** Role/enabled changes; an admin cannot demote or disable themselves. */
    @PatchMapping("/{id}")
    public ResponseEntity<ApiResponse<UserResponse>> update(
            @PathVariable Long id,
            @RequestBody UpdateUserRequest request,
            Authentication authentication) {
        UserResponse updated = authService.updateUser(id, request, authentication.getName());
        return ResponseEntity.ok(ApiResponse.<UserResponse>builder()
                .success(true).message("User updated successfully")
                .data(updated).timestamp(LocalDateTime.now()).build());
    }
}

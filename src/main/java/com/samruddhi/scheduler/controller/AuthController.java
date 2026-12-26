package com.samruddhi.scheduler.controller;

import com.samruddhi.scheduler.dto.ApiResponse;
import com.samruddhi.scheduler.dto.AuthSessionResponse;
import com.samruddhi.scheduler.dto.ChangePasswordRequest;
import com.samruddhi.scheduler.dto.LoginRequest;
import com.samruddhi.scheduler.dto.SignupRequest;
import com.samruddhi.scheduler.dto.UserResponse;
import com.samruddhi.scheduler.service.AuthService;
import jakarta.validation.Valid;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;

/**
 * Authentication lifecycle for the dashboard. Login/signup are public; the
 * remaining endpoints require an authenticated session (Bearer token or the
 * Basic credentials used by scripts).
 */
@RestController
@RequestMapping("/auth")
@SecurityRequirements({})
public class AuthController {

    private final AuthService authService;

    public AuthController(AuthService authService) {
        this.authService = authService;
    }

    /** Creates an account and signs it in. First account (no users yet) is ADMIN. */
    @PostMapping("/signup")
    public ResponseEntity<ApiResponse<AuthSessionResponse>> signup(@Valid @RequestBody SignupRequest request) {
        AuthSessionResponse session = authService.signup(request);
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.<AuthSessionResponse>builder()
                        .success(true).message("Account created")
                        .data(session).timestamp(LocalDateTime.now()).build());
    }

    @PostMapping("/login")
    public ResponseEntity<ApiResponse<AuthSessionResponse>> login(@Valid @RequestBody LoginRequest request) {
        AuthSessionResponse session = authService.login(request);
        return ResponseEntity.ok(ApiResponse.<AuthSessionResponse>builder()
                .success(true).message("Signed in successfully")
                .data(session).timestamp(LocalDateTime.now()).build());
    }

    /**
     * Revokes the presented Bearer session. Basic callers have no server
     * session; the call is still 200 (nothing to revoke).
     */
    @PostMapping("/logout")
    public ResponseEntity<ApiResponse<Void>> logout(@RequestHeader(value = "Authorization", required = false) String authorization) {
        String token = bearerToken(authorization);
        if (token != null) {
            authService.logout(token);
        }
        return ResponseEntity.ok(ApiResponse.<Void>builder()
                .success(true).message("Signed out")
                .timestamp(LocalDateTime.now()).build());
    }

    @GetMapping("/me")
    public ResponseEntity<ApiResponse<UserResponse>> me(Authentication authentication) {
        return ResponseEntity.ok(ApiResponse.<UserResponse>builder()
                .success(true).message("Current user")
                .data(authService.me(authentication.getName()))
                .timestamp(LocalDateTime.now()).build());
    }

    /** Self-service password change; other sessions are revoked. */
    @PostMapping("/change-password")
    public ResponseEntity<ApiResponse<Void>> changePassword(
            @Valid @RequestBody ChangePasswordRequest request,
            @RequestHeader(value = "Authorization", required = false) String authorization,
            Authentication authentication) {
        authService.changePassword(authentication.getName(), bearerToken(authorization), request);
        return ResponseEntity.ok(ApiResponse.<Void>builder()
                .success(true).message("Password changed; other sessions were signed out")
                .timestamp(LocalDateTime.now()).build());
    }

    public static String bearerToken(String authorization) {
        if (authorization == null || !authorization.regionMatches(true, 0, "Bearer ", 0, 7)) {
            return null;
        }
        String token = authorization.substring(7).strip();
        return token.isEmpty() ? null : token;
    }
}

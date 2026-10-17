package com.samruddhi.scheduler.controller;

import com.samruddhi.scheduler.dto.AuthSessionResponse;
import com.samruddhi.scheduler.dto.UserResponse;
import com.samruddhi.scheduler.entity.AppRole;
import com.samruddhi.scheduler.service.AuthService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.LocalDateTime;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(AuthController.class)
@Import(ControllerSecurityTestConfig.class)
class AuthControllerTest {

    @Autowired MockMvc mockMvc;

    @MockitoBean AuthService authService;

    private static final String BASIC = "Basic "
            + java.util.Base64.getEncoder().encodeToString("admin:admin123".getBytes());

    private static AuthSessionResponse session(String token, AppRole role) {
        return AuthSessionResponse.builder()
                .token(token)
                .expiresAt(LocalDateTime.now().plusHours(12))
                .user(UserResponse.builder().id(1L).username("alice").role(role).enabled(true).build())
                .build();
    }

    @Test
    void signupIsPublicAndReturns201WithToken() throws Exception {
        when(authService.signup(any())).thenReturn(session("new-token", AppRole.OPERATOR));

        mockMvc.perform(post("/auth/signup").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"alice\",\"password\":\"Passw0rd!\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.token").value("new-token"))
                .andExpect(jsonPath("$.data.user.role").value("OPERATOR"));
    }

    @Test
    void signupValidationRejectsShortPassword() throws Exception {
        mockMvc.perform(post("/auth/signup").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"alice\",\"password\":\"short\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.errors[0]").exists());
    }

    @Test
    void loginIsPublic() throws Exception {
        when(authService.login(any())).thenReturn(session("login-token", AppRole.ADMIN));

        mockMvc.perform(post("/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"admin\",\"password\":\"admin123\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.token").value("login-token"));
    }

    @Test
    void meRequiresAuthentication() throws Exception {
        mockMvc.perform(get("/auth/me"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.success").value(false));
        verifyNoInteractions(authService);
    }

    @Test
    void meWithBasicReturnsCurrentUser() throws Exception {
        when(authService.me("admin")).thenReturn(UserResponse.builder()
                .id(1L).username("admin").role(AppRole.ADMIN).enabled(true).build());

        mockMvc.perform(get("/auth/me").header("Authorization", BASIC))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.username").value("admin"))
                .andExpect(jsonPath("$.data.role").value("ADMIN"));
    }

    @Test
    void logoutViaBasicHasNoSessionToRevokeButSucceeds() throws Exception {
        mockMvc.perform(post("/auth/logout").header("Authorization", BASIC))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true));
        verifyNoInteractions(authService);
    }

    @Test
    void logoutRequiresAuthentication() throws Exception {
        mockMvc.perform(post("/auth/logout"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void changePasswordWrongCurrentIs400Not401() throws Exception {
        org.mockito.Mockito.doThrow(new IllegalArgumentException("Current password is incorrect"))
                .when(authService).changePassword(any(), any(), any());

        mockMvc.perform(post("/auth/change-password").header("Authorization", BASIC)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"currentPassword\":\"Wrong123\",\"newPassword\":\"Newpass123\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Current password is incorrect"));
    }
}

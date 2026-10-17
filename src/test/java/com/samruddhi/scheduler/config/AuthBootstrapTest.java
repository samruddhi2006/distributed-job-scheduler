package com.samruddhi.scheduler.config;

import com.samruddhi.scheduler.entity.AppRole;
import com.samruddhi.scheduler.entity.AppUser;
import com.samruddhi.scheduler.repository.AppUserRepository;
import com.samruddhi.scheduler.service.AuditService;
import com.samruddhi.scheduler.service.TokenService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AuthBootstrapTest {

    @Mock AppUserRepository users;
    @Mock PasswordEncoder encoder;
    @Mock TokenService tokens;
    @Mock AuditService audit;

    private AuthBootstrap bootstrap(boolean resetOnBoot) {
        return new AuthBootstrap(users, encoder, tokens, audit, "admin", "admin123", resetOnBoot);
    }

    @Test
    void seedsEnvAdminWhenNoUsersExist() {
        when(users.count()).thenReturn(0L);
        when(encoder.encode("admin123")).thenReturn("hashed");
        when(users.save(any())).thenAnswer(i -> {
            AppUser u = i.getArgument(0);
            u.setId(1L);
            return u;
        });

        bootstrap(false).run(null);

        verify(users).save(argThat(u -> u.getUsername().equals("admin")
                && u.getRole() == AppRole.ADMIN
                && u.getEnabled()
                && u.getPasswordHash().equals("hashed")));
        verify(audit).audit(eq("system"), eq("user.seed"), eq("user"), eq(1L), anyString());
    }

    @Test
    void doesNothingWhenUsersExistAndResetIsOff() {
        when(users.count()).thenReturn(3L);

        bootstrap(false).run(null);

        verify(users, never()).save(any());
        verify(audit, never()).audit(any(), any(), any(), any(), any());
    }

    @Test
    void resetOnBootForcesEnvPasswordAndRevokesSessions() {
        AppUser admin = AppUser.builder().id(1L).username("admin").role(AppRole.ADMIN)
                .enabled(false).passwordHash("old-hash").build();
        when(users.count()).thenReturn(3L);
        when(users.findByUsernameIgnoreCase("admin")).thenReturn(Optional.of(admin));
        when(encoder.encode("admin123")).thenReturn("fresh-hash");
        when(users.save(admin)).thenReturn(admin);

        bootstrap(true).run(null);

        assertEquals("fresh-hash", admin.getPasswordHash());
        assertTrue(admin.getEnabled());
        verify(tokens).revokeAllForUser(1L);
        verify(audit).audit(eq("system"), eq("user.admin_reset"), eq("user"), eq(1L), anyString());
    }

    @Test
    void resetOnBootWithNoMatchingAdminIsANoOp() {
        when(users.count()).thenReturn(3L);
        when(users.findByUsernameIgnoreCase("admin")).thenReturn(Optional.empty());

        bootstrap(true).run(null);

        verify(users, never()).save(any());
    }
}

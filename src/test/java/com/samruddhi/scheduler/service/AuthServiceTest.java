package com.samruddhi.scheduler.service;

import com.samruddhi.scheduler.dto.ChangePasswordRequest;
import com.samruddhi.scheduler.dto.LoginRequest;
import com.samruddhi.scheduler.dto.SignupRequest;
import com.samruddhi.scheduler.dto.UpdateUserRequest;
import com.samruddhi.scheduler.entity.AppRole;
import com.samruddhi.scheduler.entity.AppUser;
import com.samruddhi.scheduler.entity.AuthToken;
import com.samruddhi.scheduler.exception.AccountDisabledException;
import com.samruddhi.scheduler.exception.ConflictException;
import com.samruddhi.scheduler.exception.InvalidCredentialsException;
import com.samruddhi.scheduler.repository.AppUserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AuthServiceTest {

    @Mock AppUserRepository users;
    @Mock TokenService tokens;
    @Mock AuditService audit;

    AuthService service;

    BCryptPasswordEncoder encoder = new BCryptPasswordEncoder(4);

    @BeforeEach
    void setUp() {
        service = new AuthService(users, tokens, encoder, audit, true);
        lenient().when(tokens.issue(any())).thenReturn(
                new TokenService.Issued("raw-token", LocalDateTime.now().plusHours(12)));
    }

    private static SignupRequest signup(String u, String p) {
        SignupRequest r = new SignupRequest();
        r.setUsername(u);
        r.setPassword(p);
        return r;
    }

    private AppUser user(String name, AppRole role, boolean enabled, String password) {
        return AppUser.builder().id(1L).username(name).role(role).enabled(enabled)
                .passwordHash(encoder.encode(password)).build();
    }

    @Test
    void firstSignupBecomesAdmin() {
        when(users.count()).thenReturn(0L);
        when(users.saveAndFlush(any())).thenAnswer(i -> {
            AppUser u = i.getArgument(0);
            u.setId(7L);
            return u;
        });

        var session = service.signup(signup("alice", "Passw0rd!"));

        assertEquals(AppRole.ADMIN, session.getUser().getRole());
        assertEquals("raw-token", session.getToken());
        verify(audit).audit(eq("alice"), eq("user.signup"), eq("user"), eq(7L), anyString());
    }

    @Test
    void subsequentSignupBecomesOperator() {
        when(users.count()).thenReturn(1L);
        when(users.saveAndFlush(any())).thenAnswer(i -> i.getArgument(0));

        var session = service.signup(signup("bob", "Passw0rd!"));

        assertEquals(AppRole.OPERATOR, session.getUser().getRole());
    }

    @Test
    void duplicateUsernameIs409() {
        when(users.existsByUsernameIgnoreCase("alice")).thenReturn(true);
        assertThrows(ConflictException.class, () -> service.signup(signup("alice", "Passw0rd!")));
    }

    @Test
    void signupRaceLosingUniqueIndexIsAlso409() {
        when(users.count()).thenReturn(1L);
        when(users.saveAndFlush(any()))
                .thenThrow(new org.springframework.dao.DataIntegrityViolationException("dup"));
        assertThrows(ConflictException.class, () -> service.signup(signup("alice", "Passw0rd!")));
    }

    @Test
    void signupDisabledIs403() {
        AuthService closed = new AuthService(users, tokens, encoder, audit, false);
        assertThrows(AccessDeniedException.class, () -> closed.signup(signup("alice", "Passw0rd!")));
    }

    @Test
    void passwordPolicyRejectsWeakPasswords() {
        assertThrows(IllegalArgumentException.class, () -> service.signup(signup("alice", "short1")));
        assertThrows(IllegalArgumentException.class, () -> service.signup(signup("alice", "onlyletters")));
        assertThrows(IllegalArgumentException.class, () -> service.signup(signup("alice", "12345678")));
        // Long enough and mixed, but identical to the username.
        assertThrows(IllegalArgumentException.class, () -> service.signup(signup("alice1234", "ALICE1234")));
    }

    @Test
    void loginUnknownUserIs401() {
        when(users.findByUsernameIgnoreCase("ghost")).thenReturn(Optional.empty());
        LoginRequest r = new LoginRequest();
        r.setUsername("ghost");
        r.setPassword("whatever1");
        assertThrows(InvalidCredentialsException.class, () -> service.login(r));
    }

    @Test
    void loginWrongPasswordIs401() {
        when(users.findByUsernameIgnoreCase("alice"))
                .thenReturn(Optional.of(user("alice", AppRole.ADMIN, true, "Passw0rd!")));
        LoginRequest r = new LoginRequest();
        r.setUsername("alice");
        r.setPassword("Wrong123");
        assertThrows(InvalidCredentialsException.class, () -> service.login(r));
    }

    @Test
    void loginDisabledAccountIs403() {
        when(users.findByUsernameIgnoreCase("alice"))
                .thenReturn(Optional.of(user("alice", AppRole.ADMIN, false, "Passw0rd!")));
        LoginRequest r = new LoginRequest();
        r.setUsername("alice");
        r.setPassword("Passw0rd!");
        assertThrows(AccountDisabledException.class, () -> service.login(r));
    }

    @Test
    void loginSuccessRecordsLastLoginAndAudits() {
        AppUser alice = user("alice", AppRole.ADMIN, true, "Passw0rd!");
        when(users.findByUsernameIgnoreCase("alice")).thenReturn(Optional.of(alice));
        LoginRequest r = new LoginRequest();
        r.setUsername("alice");
        r.setPassword("Passw0rd!");

        var session = service.login(r);

        assertNotNull(alice.getLastLoginAt());
        assertEquals("raw-token", session.getToken());
        assertEquals(AppRole.ADMIN, session.getUser().getRole());
        verify(users).save(alice);
        verify(audit).audit(eq("alice"), eq("user.login"), eq("user"), eq(1L), isNull());
    }

    @Test
    void changePasswordWrongCurrentIs400Not401() {
        AppUser alice = user("alice", AppRole.ADMIN, true, "Passw0rd!");
        when(users.findByUsernameIgnoreCase("alice")).thenReturn(Optional.of(alice));
        ChangePasswordRequest r = new ChangePasswordRequest();
        r.setCurrentPassword("Wrong123");
        r.setNewPassword("Newpass123");
        assertThrows(IllegalArgumentException.class,
                () -> service.changePassword("alice", "raw", r));
    }

    @Test
    void changePasswordRevokesOtherSessionsKeepsCurrent() {
        AppUser alice = user("alice", AppRole.ADMIN, true, "Passw0rd!");
        when(users.findByUsernameIgnoreCase("alice")).thenReturn(Optional.of(alice));
        when(tokens.findByRaw("raw")).thenReturn(Optional.of(
                AuthToken.builder().id(99L).user(alice).tokenHash("h").build()));
        ChangePasswordRequest r = new ChangePasswordRequest();
        r.setCurrentPassword("Passw0rd!");
        r.setNewPassword("Newpass123");

        service.changePassword("alice", "raw", r);

        verify(tokens).revokeAllForUserExcept(1L, 99L);
        verify(tokens, never()).revokeAllForUser(any());
        assertTrue(encoder.matches("Newpass123", alice.getPasswordHash()));
        verify(audit).audit(eq("user.password_change"), eq("user"), eq(1L), isNull());
    }

    @Test
    void changePasswordViaBasicRevokesAllSessions() {
        AppUser alice = user("alice", AppRole.ADMIN, true, "Passw0rd!");
        when(users.findByUsernameIgnoreCase("alice")).thenReturn(Optional.of(alice));
        when(tokens.findByRaw(any())).thenReturn(Optional.empty());
        ChangePasswordRequest r = new ChangePasswordRequest();
        r.setCurrentPassword("Passw0rd!");
        r.setNewPassword("Newpass123");

        service.changePassword("alice", null, r);

        verify(tokens).revokeAllForUser(1L);
    }

    @Test
    void selfDemotionAndSelfDisableAreRejected() {
        AppUser admin = user("admin", AppRole.ADMIN, true, "Passw0rd!");
        when(users.findById(1L)).thenReturn(Optional.of(admin));
        when(users.findByUsernameIgnoreCase("admin")).thenReturn(Optional.of(admin));

        UpdateUserRequest demote = new UpdateUserRequest();
        demote.setRole(AppRole.OPERATOR);
        assertThrows(IllegalStateException.class, () -> service.updateUser(1L, demote, "admin"));

        UpdateUserRequest disable = new UpdateUserRequest();
        disable.setEnabled(false);
        assertThrows(IllegalStateException.class, () -> service.updateUser(1L, disable, "admin"));
    }

    @Test
    void disablingAnotherUserRevokesTheirSessionsAndAudits() {
        AppUser target = AppUser.builder().id(2L).username("bob").role(AppRole.OPERATOR)
                .enabled(true).passwordHash("x").build();
        AppUser admin = user("admin", AppRole.ADMIN, true, "Passw0rd!");
        when(users.findById(2L)).thenReturn(Optional.of(target));
        when(users.findByUsernameIgnoreCase("admin")).thenReturn(Optional.of(admin));
        when(users.save(target)).thenReturn(target);

        UpdateUserRequest disable = new UpdateUserRequest();
        disable.setEnabled(false);
        service.updateUser(2L, disable, "admin");

        assertFalse(target.getEnabled());
        verify(tokens).revokeAllForUser(2L);
        verify(audit).audit(eq("user.disable"), eq("user"), eq(2L), anyString());
    }

    @Test
    void rolePromotionAuditsTheTransition() {
        AppUser target = AppUser.builder().id(2L).username("bob").role(AppRole.OPERATOR)
                .enabled(true).passwordHash("x").build();
        AppUser admin = user("admin", AppRole.ADMIN, true, "Passw0rd!");
        when(users.findById(2L)).thenReturn(Optional.of(target));
        when(users.findByUsernameIgnoreCase("admin")).thenReturn(Optional.of(admin));
        when(users.save(target)).thenReturn(target);

        UpdateUserRequest promote = new UpdateUserRequest();
        promote.setRole(AppRole.ADMIN);
        service.updateUser(2L, promote, "admin");

        assertEquals(AppRole.ADMIN, target.getRole());
        verify(audit).audit(eq("user.role_change"), eq("user"), eq(2L),
                eq("username=bob from=OPERATOR to=ADMIN"));
    }

    @Test
    void updateUserRequiresAtLeastOneField() {
        assertThrows(IllegalArgumentException.class,
                () -> service.updateUser(2L, new UpdateUserRequest(), "admin"));
    }

    @Test
    void searchValidatesBoundsAndMapsRows() {
        assertThrows(IllegalArgumentException.class, () -> service.search(null, -1, 20));
        assertThrows(IllegalArgumentException.class, () -> service.search(null, 0, 101));

        AppUser bob = AppUser.builder().id(2L).username("bob").role(AppRole.OPERATOR)
                .enabled(true).createdAt(LocalDateTime.now()).build();
        when(users.findAll(any(org.springframework.data.jpa.domain.Specification.class), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(bob)));

        var page = service.search("bob", 0, 20);
        assertEquals(1, page.getItems().size());
        assertEquals("bob", page.getItems().get(0).getUsername());
        assertEquals(AppRole.OPERATOR, page.getItems().get(0).getRole());
    }
}

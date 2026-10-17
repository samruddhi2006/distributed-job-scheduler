package com.samruddhi.scheduler.service;

import com.samruddhi.scheduler.dto.AuthSessionResponse;
import com.samruddhi.scheduler.dto.ChangePasswordRequest;
import com.samruddhi.scheduler.dto.LoginRequest;
import com.samruddhi.scheduler.dto.PaginatedResponse;
import com.samruddhi.scheduler.dto.SignupRequest;
import com.samruddhi.scheduler.dto.UpdateUserRequest;
import com.samruddhi.scheduler.dto.UserResponse;
import com.samruddhi.scheduler.entity.AppRole;
import com.samruddhi.scheduler.entity.AppUser;
import com.samruddhi.scheduler.exception.AccountDisabledException;
import com.samruddhi.scheduler.exception.ConflictException;
import com.samruddhi.scheduler.exception.InvalidCredentialsException;
import com.samruddhi.scheduler.repository.AppUserRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * Account lifecycle: signup, login, logout, password change and admin user
 * administration. Passwords are BCrypt; sessions are opaque tokens (see
 * {@link TokenService}); every security-relevant change is written to the
 * durable audit trail in the same transaction.
 *
 * <p>Bootstrap: the env-provisioned admin is seeded at startup (AuthBootstrap)
 * and signup is open unless disabled. If signups arrive before any account
 * exists (seeding disabled), the FIRST account becomes ADMIN so the console is
 * never locked out; everyone after that gets OPERATOR.
 */
@Service
public class AuthService {

    static final int MAX_PAGE_SIZE = 100;
    static final int MIN_PASSWORD = 8;

    private final AppUserRepository users;
    private final TokenService tokens;
    private final PasswordEncoder encoder;
    private final AuditService audit;
    private final boolean allowSignup;

    /**
     * Compared against when the username does not exist so the response time
     * does not reveal whether an account exists.
     */
    private final String dummyHash;

    public AuthService(AppUserRepository users, TokenService tokens, PasswordEncoder encoder,
                       AuditService audit,
                       @Value("${app.auth.allow-signup:true}") boolean allowSignup) {
        this.users = users;
        this.tokens = tokens;
        this.encoder = encoder;
        this.audit = audit;
        this.allowSignup = allowSignup;
        this.dummyHash = encoder.encode("timing-equalizer-not-a-real-password");
    }

    // ------------------------------------------------------------------ signup

    @Transactional
    public AuthSessionResponse signup(SignupRequest request) {
        if (!allowSignup) {
            throw new AccessDeniedException("Signup is disabled on this deployment; ask an admin to create an account");
        }
        String username = request.getUsername().strip();
        validatePassword(username, request.getPassword());
        if (users.existsByUsernameIgnoreCase(username)) {
            throw new ConflictException("Username '" + username + "' is already taken");
        }
        // Pre-check above covers the common case; the unique lower(username)
        // index is the real guard against signup races.
        boolean firstAccount = users.count() == 0;
        AppUser user = AppUser.builder()
                .username(username)
                .passwordHash(encoder.encode(request.getPassword()))
                .role(firstAccount ? AppRole.ADMIN : AppRole.OPERATOR)
                .enabled(true)
                .lastLoginAt(LocalDateTime.now())
                .build();
        try {
            user = users.saveAndFlush(user);
        } catch (DataIntegrityViolationException e) {
            throw new ConflictException("Username '" + username + "' is already taken");
        }
        audit.audit(username, "user.signup", "user", user.getId(),
                "role=" + user.getRole() + (firstAccount ? " first-account" : ""));
        return session(user);
    }

    // ------------------------------------------------------------------- login

    @Transactional
    public AuthSessionResponse login(LoginRequest request) {
        AppUser user = users.findByUsernameIgnoreCase(request.getUsername().strip()).orElse(null);
        if (user == null) {
            encoder.matches(request.getPassword(), dummyHash);
            throw new InvalidCredentialsException("Invalid username or password");
        }
        if (!encoder.matches(request.getPassword(), user.getPasswordHash())) {
            throw new InvalidCredentialsException("Invalid username or password");
        }
        if (!Boolean.TRUE.equals(user.getEnabled())) {
            throw new AccountDisabledException(
                    "Account '" + user.getUsername() + "' is disabled; contact an administrator");
        }
        user.setLastLoginAt(LocalDateTime.now());
        users.save(user);
        audit.audit(user.getUsername(), "user.login", "user", user.getId(), null);
        return session(user);
    }

    // ------------------------------------------------------------------ logout

    /** Revokes the presented session token; idempotent. */
    @Transactional
    public void logout(String rawToken) {
        tokens.revoke(rawToken);
    }

    // -------------------------------------------------------- change password

    /**
     * Self-service password change. A wrong current password is a 400 (not
     * 401) so clients with a session do not get globally signed out by the
     * generic unauthorized handler. All other sessions are revoked; the
     * session used for the change survives.
     */
    @Transactional
    public void changePassword(String username, String rawToken, ChangePasswordRequest request) {
        AppUser user = requireUser(username);
        if (!encoder.matches(request.getCurrentPassword(), user.getPasswordHash())) {
            throw new IllegalArgumentException("Current password is incorrect");
        }
        validatePassword(user.getUsername(), request.getNewPassword());
        if (encoder.matches(request.getNewPassword(), user.getPasswordHash())) {
            throw new IllegalArgumentException("New password must differ from the current password");
        }
        user.setPasswordHash(encoder.encode(request.getNewPassword()));
        users.save(user);
        Long keepTokenId = tokens.findByRaw(rawToken).map(t -> t.getId()).orElse(null);
        if (keepTokenId != null) {
            tokens.revokeAllForUserExcept(user.getId(), keepTokenId);
        } else {
            // Basic-auth caller: no session to keep — every token dies.
            tokens.revokeAllForUser(user.getId());
        }
        audit.audit("user.password_change", "user", user.getId(), null);
    }

    // ------------------------------------------------------------ user admin

    @Transactional(readOnly = true)
    public UserResponse me(String username) {
        return toResponse(requireUser(username));
    }

    @Transactional(readOnly = true)
    public PaginatedResponse<UserResponse> search(String search, int page, int size) {
        if (page < 0) throw new IllegalArgumentException("page must be >= 0");
        if (size < 1 || size > MAX_PAGE_SIZE) {
            throw new IllegalArgumentException("size must be 1.." + MAX_PAGE_SIZE);
        }
        String needle = search == null || search.isBlank() ? null : search.strip().toLowerCase();
        org.springframework.data.jpa.domain.Specification<AppUser> spec = (root, query, cb) -> {
            var predicates = new ArrayList<jakarta.persistence.criteria.Predicate>();
            if (needle != null) {
                predicates.add(cb.like(cb.lower(root.get("username")),
                        "%" + needle.replace("%", "\\%") + "%"));
            }
            return cb.and(predicates.toArray(new jakarta.persistence.criteria.Predicate[0]));
        };
        Page<AppUser> result = users.findAll(spec, PageRequest.of(page, size,
                Sort.by(Sort.Direction.ASC, "id")));
        List<UserResponse> items = result.getContent().stream().map(this::toResponse).toList();
        return PaginatedResponse.<UserResponse>builder()
                .items(items).page(page).size(size)
                .totalElements(result.getTotalElements()).totalPages(result.getTotalPages())
                .build();
    }

    /**
     * Admin role/enable changes. Guards against self-lockout: an admin cannot
     * demote or disable their own account through this endpoint.
     */
    @Transactional
    public UserResponse updateUser(Long id, UpdateUserRequest request, String actingUsername) {
        if (request.getRole() == null && request.getEnabled() == null) {
            throw new IllegalArgumentException("Provide at least one of 'role' or 'enabled'");
        }
        AppUser user = users.findById(id)
                .orElseThrow(() -> new com.samruddhi.scheduler.exception.ResourceNotFoundException(
                        "User not found with id " + id));
        AppUser actor = users.findByUsernameIgnoreCase(actingUsername).orElse(null);
        boolean self = actor != null && actor.getId().equals(user.getId());

        if (request.getRole() != null && request.getRole() != user.getRole()) {
            if (self && request.getRole() != AppRole.ADMIN) {
                throw new IllegalStateException("You cannot demote your own account");
            }
            AppRole from = user.getRole();
            user.setRole(request.getRole());
            audit.audit("user.role_change", "user", user.getId(),
                    "username=" + user.getUsername() + " from=" + from + " to=" + request.getRole());
        }
        if (request.getEnabled() != null && !request.getEnabled().equals(user.getEnabled())) {
            if (self && !request.getEnabled()) {
                throw new IllegalStateException("You cannot disable your own account");
            }
            user.setEnabled(request.getEnabled());
            if (!request.getEnabled()) {
                // A disabled account's sessions die immediately.
                tokens.revokeAllForUser(user.getId());
            }
            audit.audit(request.getEnabled() ? "user.enable" : "user.disable", "user", user.getId(),
                    "username=" + user.getUsername());
        }
        return toResponse(users.save(user));
    }

    // ---------------------------------------------------------------- shared

    private AuthSessionResponse session(AppUser user) {
        TokenService.Issued issued = tokens.issue(user);
        return AuthSessionResponse.builder()
                .token(issued.rawToken())
                .expiresAt(issued.expiresAt())
                .user(toResponse(user))
                .build();
    }

    private AppUser requireUser(String username) {
        return users.findByUsernameIgnoreCase(username)
                .orElseThrow(() -> new InvalidCredentialsException("Unknown user: " + username));
    }

    public UserResponse toResponse(AppUser user) {
        return UserResponse.builder()
                .id(user.getId())
                .username(user.getUsername())
                .role(user.getRole())
                .enabled(user.getEnabled())
                .createdAt(user.getCreatedAt())
                .lastLoginAt(user.getLastLoginAt())
                .build();
    }

    /** Password policy: length plus mixed letters/digits, never the username. */
    static void validatePassword(String username, String password) {
        if (password == null || password.length() < MIN_PASSWORD || password.length() > 72) {
            throw new IllegalArgumentException("Password must be 8-72 characters");
        }
        boolean hasLetter = password.chars().anyMatch(Character::isLetter);
        boolean hasDigit = password.chars().anyMatch(Character::isDigit);
        if (!hasLetter || !hasDigit) {
            throw new IllegalArgumentException("Password must contain at least one letter and one digit");
        }
        if (password.equalsIgnoreCase(username)) {
            throw new IllegalArgumentException("Password must differ from the username");
        }
    }
}

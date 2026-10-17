package com.samruddhi.scheduler.service;

import com.samruddhi.scheduler.entity.AppUser;
import com.samruddhi.scheduler.entity.AuthToken;
import com.samruddhi.scheduler.repository.AuthTokenRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Optional;

/**
 * Session tokens: 256-bit random, only the SHA-256 hash persisted, TTL-bound,
 * revocable. Raw values never touch the database or logs.
 */
@Service
public class TokenService {

    /** Skip DB writes for lastUsedAt when a token was touched recently. */
    private static final Duration TOUCH_INTERVAL = Duration.ofSeconds(60);

    private final AuthTokenRepository tokens;
    private final SecureRandom random = new SecureRandom();
    private final Duration ttl;

    public TokenService(AuthTokenRepository tokens,
                        @Value("${app.auth.token-ttl-hours:12}") long ttlHours) {
        this.tokens = tokens;
        this.ttl = Duration.ofHours(ttlHours);
    }

    public record Issued(String rawToken, LocalDateTime expiresAt) {}

    @Transactional
    public Issued issue(AppUser user) {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        String raw = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        LocalDateTime expiresAt = LocalDateTime.now().plus(ttl);
        tokens.save(AuthToken.builder()
                .user(user)
                .tokenHash(sha256Hex(raw))
                .expiresAt(expiresAt)
                .build());
        return new Issued(raw, expiresAt);
    }

    /**
     * Resolves a raw token to its (enabled) user, or empty for missing,
     * expired, revoked tokens and disabled accounts. Revoked/expired tokens
     * are not deleted here; they stay as history.
     */
    @Transactional
    public Optional<AppUser> authenticate(String rawToken) {
        if (rawToken == null || rawToken.isBlank()) {
            return Optional.empty();
        }
        Optional<AuthToken> found = tokens.findByTokenHash(sha256Hex(rawToken));
        if (found.isEmpty()) {
            return Optional.empty();
        }
        AuthToken token = found.get();
        LocalDateTime now = LocalDateTime.now();
        if (!token.isActive(now)) {
            return Optional.empty();
        }
        AppUser user = token.getUser();
        if (user == null || !Boolean.TRUE.equals(user.getEnabled())) {
            return Optional.empty();
        }
        tokens.touchLastUsed(token.getId(), now, now.minus(TOUCH_INTERVAL));
        return Optional.of(user);
    }

    /** Revokes the token if it exists; idempotent. */
    @Transactional
    public void revoke(String rawToken) {
        if (rawToken == null || rawToken.isBlank()) {
            return;
        }
        tokens.findByTokenHash(sha256Hex(rawToken)).ifPresent(token -> {
            if (token.getRevokedAt() == null) {
                token.setRevokedAt(LocalDateTime.now());
                tokens.save(token);
            }
        });
    }

    /** Returns the token row for a raw value (used to keep the current session). */
    @Transactional(readOnly = true)
    public Optional<AuthToken> findByRaw(String rawToken) {
        if (rawToken == null || rawToken.isBlank()) {
            return Optional.empty();
        }
        return tokens.findByTokenHash(sha256Hex(rawToken));
    }

    /** Revokes every active token of the user (all devices). */
    @Transactional
    public void revokeAllForUser(Long userId) {
        tokens.revokeAllForUser(userId, LocalDateTime.now());
    }

    /** Revokes every active token of the user except the current one. */
    @Transactional
    public void revokeAllForUserExcept(Long userId, Long keepTokenId) {
        tokens.revokeAllForUserExcept(userId, keepTokenId, LocalDateTime.now());
    }

    static String sha256Hex(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            // SHA-256 is mandated by the JLS; unreachable on any real JVM.
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }
}

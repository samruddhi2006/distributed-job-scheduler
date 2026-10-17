package com.samruddhi.scheduler.repository;

import com.samruddhi.scheduler.entity.AuthToken;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.Optional;

public interface AuthTokenRepository extends JpaRepository<AuthToken, Long> {

    Optional<AuthToken> findByTokenHash(String tokenHash);

    /**
     * Write-throttled last-use tracking: a token's lastUsedAt is only touched
     * when it is older than the cutoff, so read-heavy sessions do not write on
     * every request.
     */
    @Modifying
    @Query("update AuthToken t set t.lastUsedAt = :now where t.id = :id "
            + "and (t.lastUsedAt is null or t.lastUsedAt < :cutoff)")
    int touchLastUsed(@Param("id") Long id, @Param("now") LocalDateTime now,
                      @Param("cutoff") LocalDateTime cutoff);

    // Two queries, not one with a null-bind `keepId`: PostgreSQL cannot infer
    // the type of a null parameter in this position (42P18) — the same class
    // of bug the run-search Specifications fixed.

    /** Revokes every active token of a user. */
    @Modifying
    @Query("update AuthToken t set t.revokedAt = :now where t.user.id = :userId "
            + "and t.revokedAt is null")
    int revokeAllForUser(@Param("userId") Long userId, @Param("now") LocalDateTime now);

    /** Revokes every active token of a user except one (surviving session). */
    @Modifying
    @Query("update AuthToken t set t.revokedAt = :now where t.user.id = :userId "
            + "and t.revokedAt is null and t.id <> :keepId")
    int revokeAllForUserExcept(@Param("userId") Long userId, @Param("keepId") Long keepId,
                               @Param("now") LocalDateTime now);
}

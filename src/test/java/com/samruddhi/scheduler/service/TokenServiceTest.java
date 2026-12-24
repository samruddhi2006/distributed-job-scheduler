package com.samruddhi.scheduler.service;

import com.samruddhi.scheduler.entity.AppRole;
import com.samruddhi.scheduler.entity.AppUser;
import com.samruddhi.scheduler.entity.AuthToken;
import com.samruddhi.scheduler.repository.AuthTokenRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class TokenServiceTest {

    @Mock AuthTokenRepository tokens;

    TokenService service;

    @org.junit.jupiter.api.BeforeEach
    void setUp() {
        service = new TokenService(tokens, 12);
    }

    private AppUser user(boolean enabled) {
        return AppUser.builder().id(1L).username("alice").role(AppRole.OPERATOR)
                .enabled(enabled).passwordHash("x").build();
    }

    @Test
    void sha256MatchesKnownVector() {
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
                TokenService.sha256Hex("abc"));
    }

    @Test
    void issueStoresOnlyTheHashWithConfiguredTtl() {
        var issued = service.issue(user(true));

        ArgumentCaptor<AuthToken> captor = ArgumentCaptor.forClass(AuthToken.class);
        verify(tokens).save(captor.capture());
        AuthToken saved = captor.getValue();
        assertNotEquals(issued.rawToken(), saved.getTokenHash(),
                "raw token must never be persisted");
        assertEquals(TokenService.sha256Hex(issued.rawToken()), saved.getTokenHash());
        assertTrue(saved.getExpiresAt().isAfter(LocalDateTime.now().plusHours(11)));
        assertTrue(saved.getExpiresAt().isBefore(LocalDateTime.now().plusHours(13)));
    }

    @Test
    void authenticateResolvesLiveTokenAndTouchesItThrottled() {
        AppUser alice = user(true);
        AuthToken row = AuthToken.builder().id(5L).user(alice).tokenHash(TokenService.sha256Hex("raw"))
                .expiresAt(LocalDateTime.now().plusHours(1)).build();
        when(tokens.findByTokenHash(TokenService.sha256Hex("raw"))).thenReturn(Optional.of(row));

        var resolved = service.authenticate("raw");

        assertTrue(resolved.isPresent());
        assertEquals("alice", resolved.get().getUsername());
        verify(tokens).touchLastUsed(eq(5L), any(), any());
    }

    @Test
    void authenticateRejectsExpiredRevokedUnknownAndDisabled() {
        AppUser alice = user(true);
        when(tokens.findByTokenHash(any())).thenReturn(Optional.empty());
        assertTrue(service.authenticate("whatever").isEmpty());
        assertTrue(service.authenticate(null).isEmpty());
        assertTrue(service.authenticate("  ").isEmpty());

        AuthToken expired = AuthToken.builder().id(1L).user(alice).tokenHash("h")
                .expiresAt(LocalDateTime.now().minusMinutes(1)).build();
        when(tokens.findByTokenHash(TokenService.sha256Hex("expired"))).thenReturn(Optional.of(expired));
        assertTrue(service.authenticate("expired").isEmpty());

        AuthToken revoked = AuthToken.builder().id(2L).user(alice).tokenHash("h")
                .expiresAt(LocalDateTime.now().plusHours(1)).revokedAt(LocalDateTime.now()).build();
        when(tokens.findByTokenHash(TokenService.sha256Hex("revoked"))).thenReturn(Optional.of(revoked));
        assertTrue(service.authenticate("revoked").isEmpty());

        AuthToken disabled = AuthToken.builder().id(3L).user(user(false)).tokenHash("h")
                .expiresAt(LocalDateTime.now().plusHours(1)).build();
        when(tokens.findByTokenHash(TokenService.sha256Hex("disabled"))).thenReturn(Optional.of(disabled));
        assertTrue(service.authenticate("disabled").isEmpty());
    }

    @Test
    void revokeIsIdempotent() {
        AppUser alice = user(true);
        AuthToken live = AuthToken.builder().id(1L).user(alice).tokenHash("h").build();
        when(tokens.findByTokenHash(TokenService.sha256Hex("raw"))).thenReturn(Optional.of(live));

        service.revoke("raw");
        assertNotNull(live.getRevokedAt());
        verify(tokens).save(live);

        AuthToken already = AuthToken.builder().id(2L).user(alice).tokenHash("h")
                .revokedAt(LocalDateTime.now().minusMinutes(5)).build();
        when(tokens.findByTokenHash(TokenService.sha256Hex("done"))).thenReturn(Optional.of(already));
        service.revoke("done");
        verify(tokens, never()).save(already);
    }
}

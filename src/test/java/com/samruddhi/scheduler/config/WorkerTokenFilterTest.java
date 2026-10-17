package com.samruddhi.scheduler.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * Worker-token authentication: valid tokens pass, everything else gets an
 * identical 401 with no detail leakage. Covers rotation (dual accept) and the
 * removal of a rotated-out token.
 */
@ExtendWith(MockitoExtension.class)
class WorkerTokenFilterTest {

    @Mock HttpServletRequest request;
    @Mock HttpServletResponse response;
    @Mock FilterChain chain;

    private SecurityConfig.WorkerTokenFilter filter(String... tokens) {
        return new SecurityConfig.WorkerTokenFilter(Set.of(tokens));
    }

    @Test
    void validTokenPassesThroughChain() throws Exception {
        when(request.getHeader("X-Worker-Token")).thenReturn("secret-1");

        filter("secret-1").doFilter(request, response, chain);

        verify(chain).doFilter(request, response);
        verify(response, never()).setStatus(anyInt());
        org.springframework.security.core.context.SecurityContextHolder.clearContext();
    }

    @Test
    void wrongTokenGetsIdentical401() throws Exception {
        when(request.getHeader("X-Worker-Token")).thenReturn("nope");
        java.io.PrintWriter writer = mock(java.io.PrintWriter.class);
        when(response.getWriter()).thenReturn(writer);

        filter("secret-1").doFilter(request, response, chain);

        verify(chain, never()).doFilter(any(), any());
        verify(response).setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        verify(writer).write(argThat((String body) -> body.contains("\"success\":false")
                && body.contains("Invalid worker token")
                && body.contains("\"timestamp\"")));
        org.springframework.security.core.context.SecurityContextHolder.clearContext();
    }

    @Test
    void missingTokenGetsIdentical401() throws Exception {
        when(request.getHeader("X-Worker-Token")).thenReturn(null);
        java.io.PrintWriter writer = mock(java.io.PrintWriter.class);
        when(response.getWriter()).thenReturn(writer);

        filter("secret-1").doFilter(request, response, chain);

        verify(chain, never()).doFilter(any(), any());
        verify(response).setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        verify(writer).write(argThat((String body) -> body.contains("\"success\":false")
                && body.contains("Invalid worker token")
                && body.contains("\"timestamp\"")));
        org.springframework.security.core.context.SecurityContextHolder.clearContext();
    }

    @Test
    void rotationWindowAcceptsBothTokens() {
        var filter = new SecurityConfig.WorkerTokenFilter(Set.of("old-token", "new-token"));
        assertTrue(filter.matches("old-token"));
        assertTrue(filter.matches("new-token"));
        assertFalse(filter.matches("other"));
    }

    @Test
    void rotatedOutTokenIsRejected() {
        var filter = new SecurityConfig.WorkerTokenFilter(Set.of("new-token"));
        assertFalse(filter.matches("old-token"));
        assertTrue(filter.matches("new-token"));
    }

    @Test
    void emptyConfigurationRejectsEverything() {
        var filter = new SecurityConfig.WorkerTokenFilter(Set.of());
        assertFalse(filter.matches("anything"));
        assertFalse(filter.matches(null));
        assertFalse(filter.matches("  "));
    }

    @Test
    void parseTokensHandlesRotationFormat() {
        assertEquals(Set.of("a", "b"), SecurityConfig.parseTokens("a,b"));
        assertEquals(Set.of("a", "b"), SecurityConfig.parseTokens(" a ,b "));
        assertTrue(SecurityConfig.parseTokens(null).isEmpty());
        assertTrue(SecurityConfig.parseTokens("  ").isEmpty());
    }
}

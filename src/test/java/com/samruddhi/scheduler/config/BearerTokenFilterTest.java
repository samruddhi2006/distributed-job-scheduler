package com.samruddhi.scheduler.config;

import com.samruddhi.scheduler.entity.AppRole;
import com.samruddhi.scheduler.entity.AppUser;
import com.samruddhi.scheduler.service.TokenService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class BearerTokenFilterTest {

    private final TokenService tokens = mock(TokenService.class);
    private final SecurityConfig.BearerTokenFilter filter = new SecurityConfig.BearerTokenFilter(tokens);

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void nonBearerRequestsPassThrough() throws Exception {
        var request = new MockHttpServletRequest("GET", "/jobs");
        var response = new MockHttpServletResponse();
        AtomicBoolean chained = new AtomicBoolean(false);
        filter.doFilter(request, response, (req, res) -> chained.set(true));
        assertTrue(chained.get());
        assertNull(SecurityContextHolder.getContext().getAuthentication());
    }

    @Test
    void invalidBearerIs401EnvelopeWithoutChaining() throws Exception {
        when(tokens.authenticate("bad-token-here")).thenReturn(Optional.empty());
        var request = new MockHttpServletRequest("GET", "/jobs");
        request.addHeader("Authorization", "Bearer bad-token-here");
        var response = new MockHttpServletResponse();
        AtomicBoolean chained = new AtomicBoolean(false);

        filter.doFilter(request, response, (req, res) -> chained.set(true));

        assertFalse(chained.get());
        assertEquals(401, response.getStatus());
        assertTrue(response.getContentAsString().contains("\"success\":false"));
        assertTrue(response.getContentAsString().contains("Invalid or expired session token"));
    }

    @Test
    void validBearerAuthenticatesWithTheUsersRole() throws Exception {
        AppUser bob = AppUser.builder().id(2L).username("bob").role(AppRole.OPERATOR).enabled(true).build();
        when(tokens.authenticate("good-token")).thenReturn(Optional.of(bob));
        var request = new MockHttpServletRequest("GET", "/runs");
        request.addHeader("Authorization", "Bearer good-token");
        var response = new MockHttpServletResponse();
        AtomicBoolean chained = new AtomicBoolean(false);

        filter.doFilter(request, response, (req, res) -> chained.set(true));

        assertTrue(chained.get());
        var auth = SecurityContextHolder.getContext().getAuthentication();
        assertNotNull(auth);
        assertEquals("bob", auth.getName());
        assertTrue(auth.getAuthorities().stream()
                .anyMatch(a -> a.getAuthority().equals("ROLE_OPERATOR")));
    }
}

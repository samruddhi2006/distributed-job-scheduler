package com.samruddhi.scheduler.config;

import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class ApiPathAliasFilterTest {

    private final ApiPathAliasFilter filter = new ApiPathAliasFilter();

    @Test
    void stripsApiPrefixBeforeReachingDownstream() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/jobs/9");
        // Simulate DispatcherServlet ("/") mapping, where servletPath mirrors the URI.
        request.setServletPath("/api/jobs/9");
        request.setQueryString("x=1");

        AtomicReference<String> seenUri = new AtomicReference<>();
        AtomicReference<String> seenServletPath = new AtomicReference<>();
        AtomicReference<String> seenUrl = new AtomicReference<>();
        FilterChain chain = (req, res) -> {
            var http = (jakarta.servlet.http.HttpServletRequest) req;
            seenUri.set(http.getRequestURI());
            seenServletPath.set(http.getServletPath());
            seenUrl.set(http.getRequestURL().toString());
        };

        filter.doFilter(request, new MockHttpServletResponse(), chain);

        assertEquals("/jobs/9", seenUri.get());
        assertEquals("/jobs/9", seenServletPath.get());
        assertTrue(seenUrl.get().endsWith("/jobs/9?x=1"), seenUrl.get());
    }

    @Test
    void leavesNonApiPathsUntouched() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/jobs");

        AtomicReference<String> seenUri = new AtomicReference<>();
        FilterChain chain = (req, res) ->
                seenUri.set(((jakarta.servlet.http.HttpServletRequest) req).getRequestURI());

        filter.doFilter(request, new MockHttpServletResponse(), chain);

        assertEquals("/jobs", seenUri.get());
    }

    @Test
    void bareApiRootBecomesSlash() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api");

        AtomicReference<String> seenUri = new AtomicReference<>();
        FilterChain chain = (req, res) ->
                seenUri.set(((jakarta.servlet.http.HttpServletRequest) req).getRequestURI());

        filter.doFilter(request, new MockHttpServletResponse(), chain);

        assertEquals("/", seenUri.get());
    }
}

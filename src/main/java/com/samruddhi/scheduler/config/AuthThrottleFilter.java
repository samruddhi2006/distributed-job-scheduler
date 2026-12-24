package com.samruddhi.scheduler.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.time.Instant;
import java.util.Set;

/**
 * Brute-force throttle for all authenticated surfaces (admin Basic + worker
 * token). Runs before the security chains: attackers are slowed or rejected
 * before credentials are even checked; the outcome observed afterwards feeds
 * the tracker, so only real failures count.
 *
 * <p>Client identity is the first {@code X-Forwarded-For} entry (the nginx
 * frontend sets it; direct container traffic would otherwise share one
 * gateway IP), falling back to the remote address. Health probes are never
 * throttled. Loopback is never rejected (see {@link LoginAttemptTracker}).
 * Error shape matches the API envelope so clients see one contract.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class AuthThrottleFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(AuthThrottleFilter.class);
    private static final Set<String> OPEN_PATHS = Set.of("/actuator/health", "/actuator/info", "/error");

    private final LoginAttemptTracker tracker = new LoginAttemptTracker();

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String path = request.getRequestURI();
        if (OPEN_PATHS.contains(path)) {
            chain.doFilter(request, response);
            return;
        }
        String key = clientKey(request);
        LoginAttemptTracker.Decision decision = tracker.evaluate(key, Instant.now());
        if (!decision.allowed()) {
            log.warn("Auth throttle rejecting {} (sustained failures)", key);
            response.setStatus(429);
            response.setHeader("Retry-After", "60");
            response.setContentType("application/json");
            response.getWriter().write(
                    "{\"success\":false,\"message\":\"Too many failed attempts, try again later\",\"errors\":[],\"path\":\""
                            + path + "\"}");
            return;
        }
        if (decision.delayMs() > 0) {
            try {
                Thread.sleep(decision.delayMs());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        chain.doFilter(request, response);
        int status = response.getStatus();
        if (status == 401) {
            tracker.recordFailure(key, Instant.now());
        } else if (status < 400 && request.getHeader("Authorization") != null
                && !request.getRequestURI().startsWith("/actuator")) {
            tracker.recordSuccess(key);
        }
    }

    static String clientKey(HttpServletRequest request) {
        String forwarded = request.getHeader("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank()) {
            String first = forwarded.split(",")[0].strip();
            if (!first.isEmpty()) return first.toLowerCase();
        }
        return request.getRemoteAddr() == null ? "unknown" : request.getRemoteAddr();
    }
}

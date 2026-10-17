package com.samruddhi.scheduler.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * Security baseline. Human authentication is DB-backed (V9): HTTP Basic for
 * scripts/back-compat and opaque Bearer session tokens for the dashboard,
 * both resolved against {@code app_users}. Authorization is role-based —
 * ADMIN manages everything; OPERATOR reads operational data and acts on runs.
 * <ul>
 *   <li>{@code /auth/login}, {@code /auth/signup}, health/info: open.</li>
 *   <li>Job/worker/user/audit administration: ADMIN only.</li>
 *   <li>Run operations (trigger/retry/rerun/cancel): ADMIN or OPERATOR.</li>
 *   <li>Worker ingress ({@code /worker/**}): X-Worker-Token shared secret.</li>
 * </ul>
 */
@Configuration
public class SecurityConfig {

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    /**
     * Single UserDetailsService bean for HTTP Basic. When the DB provider is
     * present (the real application) credentials are resolved from app_users;
     * in controller-slice tests (no DB) it falls back to the property-based
     * admin so the filter chain stays testable.
     */
    @Bean
    public UserDetailsService userDetailsService(
            @Value("${spring.security.user.name:admin}") String username,
            @Value("${spring.security.user.password:admin123}") String password,
            PasswordEncoder encoder,
            org.springframework.beans.factory.ObjectProvider<com.samruddhi.scheduler.service.DbUserDetailsProvider> dbProvider) {
        var db = dbProvider.getIfAvailable();
        if (db != null) {
            return db::loadByUsername;
        }
        UserDetails admin = User.builder()
                .username(username)
                .password(encoder.encode(password))
                .roles("ADMIN")
                .build();
        return new InMemoryUserDetailsManager(admin);
    }

    @Bean
    @Order(1)
    public SecurityFilterChain workerChain(HttpSecurity http,
                                            @Value("${worker.auth-token:change-me-worker-token}") String workerToken) throws Exception {
        http
                .securityMatcher("/worker/**")
                .csrf(AbstractHttpConfigurer::disable)
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(a -> a.anyRequest().hasRole("WORKER"))
                .addFilterBefore(new WorkerTokenFilter(parseTokens(workerToken)), UsernamePasswordAuthenticationFilter.class);
        return http.build();
    }

    /**
     * Rotation support: comma-separated tokens are all accepted, so a new token
     * can be deployed to every service before the old one is removed. See
     * {@code docs/security.md} for the procedure.
     */
    static java.util.Set<String> parseTokens(String configured) {
        java.util.Set<String> tokens = new java.util.LinkedHashSet<>();
        if (configured != null) {
            for (String part : configured.split(",")) {
                if (!part.isBlank()) {
                    tokens.add(part.strip());
                }
            }
        }
        return java.util.Collections.unmodifiableSet(tokens);
    }

    @Bean
    @Order(2)
    public SecurityFilterChain apiChain(HttpSecurity http,
                                        org.springframework.beans.factory.ObjectProvider<com.samruddhi.scheduler.service.TokenService> tokenService)
            throws Exception {
        var tokens = tokenService.getIfAvailable();
        if (tokens != null) {
            // Bearer sessions for the dashboard; absent in slice tests (no DB).
            http.addFilterBefore(new BearerTokenFilter(tokens),
                    UsernamePasswordAuthenticationFilter.class);
        }
        http
                .csrf(AbstractHttpConfigurer::disable)
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(a -> a
                        .requestMatchers("/actuator/health", "/actuator/info", "/error").permitAll()
                        // Metrics/prometheus expose operational internals: admin only.
                        .requestMatchers("/actuator/**").hasRole("ADMIN")
                        .requestMatchers(org.springframework.http.HttpMethod.POST,
                                "/auth/signup", "/auth/login").permitAll()
                        .requestMatchers("/auth/me", "/auth/logout", "/auth/change-password").authenticated()
                        // Administration: users, audit, worker registry.
                        .requestMatchers("/users", "/users/**", "/audit").hasRole("ADMIN")
                        .requestMatchers(org.springframework.http.HttpMethod.GET, "/workers", "/workers/**")
                                .hasAnyRole("ADMIN", "OPERATOR")
                        .requestMatchers("/workers", "/workers/**").hasRole("ADMIN")
                        // Schedule changes are admin-only; run operations are both.
                        .requestMatchers(org.springframework.http.HttpMethod.POST, "/runs/**")
                                .hasAnyRole("ADMIN", "OPERATOR")
                        .requestMatchers(org.springframework.http.HttpMethod.GET, "/jobs", "/jobs/**")
                                .hasAnyRole("ADMIN", "OPERATOR")
                        .requestMatchers("/jobs", "/jobs/**").hasRole("ADMIN")
                        .anyRequest().hasAnyRole("ADMIN", "OPERATOR"))
                .exceptionHandling(e -> e
                        .authenticationEntryPoint((request, response, ex) ->
                                writeEnvelope(response, HttpServletResponse.SC_UNAUTHORIZED,
                                        "Authentication required", request.getRequestURI()))
                        .accessDeniedHandler((request, response, ex) ->
                                writeEnvelope(response, HttpServletResponse.SC_FORBIDDEN,
                                        "Insufficient permission for this resource", request.getRequestURI())))
                .httpBasic(Customizer.withDefaults());
        return http.build();
    }

    /**
     * Bearer session filter. A present-but-invalid Bearer token is rejected
     * immediately (401 envelope) instead of silently falling through to the
     * Basic entry point; no Authorization header means the chain continues.
     */
    static class BearerTokenFilter extends OncePerRequestFilter {
        private final com.samruddhi.scheduler.service.TokenService tokens;

        BearerTokenFilter(com.samruddhi.scheduler.service.TokenService tokens) {
            this.tokens = tokens;
        }

        @Override
        protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
                throws ServletException, IOException {
            String header = request.getHeader("Authorization");
            String raw = com.samruddhi.scheduler.controller.AuthController.bearerToken(header);
            if (raw == null) {
                chain.doFilter(request, response);
                return;
            }
            var user = tokens.authenticate(raw).orElse(null);
            if (user == null) {
                writeEnvelope(response, HttpServletResponse.SC_UNAUTHORIZED,
                        "Invalid or expired session token", request.getRequestURI());
                return;
            }
            var auth = new org.springframework.security.authentication.UsernamePasswordAuthenticationToken(
                    user.getUsername(), null,
                    java.util.List.of(new org.springframework.security.core.authority.SimpleGrantedAuthority(
                            "ROLE_" + user.getRole().name())));
            org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(auth);
            chain.doFilter(request, response);
        }
    }

    /** One error contract everywhere, including auth failures. */
    static void writeEnvelope(HttpServletResponse response, int status, String message, String path)
            throws IOException {
        response.setStatus(status);
        response.setContentType("application/json");
        String safePath = path == null ? "" : path.replace("\"", "");
        response.getWriter().write("{\"success\":false,\"message\":\"" + message
                + "\",\"errors\":[],\"path\":\"" + safePath
                + "\",\"timestamp\":\"" + java.time.OffsetDateTime.now() + "\"}");
    }

    static class WorkerTokenFilter extends OncePerRequestFilter {
        private final java.util.Set<String> expectedTokens;

        WorkerTokenFilter(String expectedToken) {
            this(parseTokens(expectedToken));
        }

        WorkerTokenFilter(java.util.Set<String> expectedTokens) {
            this.expectedTokens = expectedTokens;
        }

        @Override
        protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
                throws ServletException, IOException {
            if (matches(request.getHeader("X-Worker-Token"))) {
                var auth = new org.springframework.security.authentication.UsernamePasswordAuthenticationToken(
                        "worker", null, java.util.List.of(new org.springframework.security.core.authority.SimpleGrantedAuthority("ROLE_WORKER")));
                org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(auth);
                chain.doFilter(request, response);
                return;
            }
            writeEnvelope(response, HttpServletResponse.SC_UNAUTHORIZED,
                    "Invalid worker token", request.getRequestURI());
        }

        /**
         * Constant-time comparison against every accepted token so response
         * timing does not reveal how much of a guess was correct. The reply is
         * identical for missing, wrong, and rotated-out tokens.
         */
        boolean matches(String provided) {
            if (provided == null || provided.isBlank() || expectedTokens.isEmpty()) {
                return false;
            }
            byte[] guess = provided.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            boolean accepted = false;
            for (String expected : expectedTokens) {
                accepted |= java.security.MessageDigest.isEqual(
                        expected.getBytes(java.nio.charset.StandardCharsets.UTF_8), guess);
            }
            return accepted;
        }
    }
}

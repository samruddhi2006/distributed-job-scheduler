package com.samruddhi.scheduler.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * Backend-level {@code /api} prefix support: rewrites {@code /api/...} to
 * {@code /...} before Spring Security and Spring MVC see the request. Both the
 * bare routes ({@code /jobs}) and prefixed routes ({@code /api/jobs}) therefore
 * reach the exact same controller method — no duplicated handlers, no reliance
 * on the Vite/Nginx dev proxy stripping the prefix.
 *
 * <p>Runs at {@link Ordered#HIGHEST_PRECEDENCE} so it precedes the security
 * filter chain; authorization rules defined for the bare paths apply unchanged.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class ApiPathAliasFilter extends OncePerRequestFilter {

    static final String PREFIX = "/api";

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        String uri = request.getRequestURI();
        if (uri != null && (uri.equals(PREFIX) || uri.startsWith(PREFIX + "/"))) {
            filterChain.doFilter(new AliasRequest(request), response);
        } else {
            filterChain.doFilter(request, response);
        }
    }

    /** Removes the leading {@code /api} from every path accessor. */
    static final class AliasRequest extends HttpServletRequestWrapper {

        AliasRequest(HttpServletRequest request) {
            super(request);
        }

        private static String strip(String value) {
            if (value == null) {
                return null;
            }
            if (value.equals(PREFIX) || value.startsWith(PREFIX + "/")) {
                String stripped = value.substring(PREFIX.length());
                return stripped.isEmpty() ? "/" : stripped;
            }
            return value;
        }

        @Override
        public String getRequestURI() {
            return strip(super.getRequestURI());
        }

        @Override
        public String getServletPath() {
            return strip(super.getServletPath());
        }

        @Override
        public String getPathInfo() {
            return strip(super.getPathInfo());
        }

        @Override
        public StringBuffer getRequestURL() {
            StringBuffer url = new StringBuffer();
            url.append(getScheme()).append("://").append(getServerName());
            int port = getServerPort();
            boolean defaultPort = ("http".equals(getScheme()) && port == 80)
                    || ("https".equals(getScheme()) && port == 443);
            if (port > 0 && !defaultPort) {
                url.append(':').append(port);
            }
            url.append(getContextPath()).append(getRequestURI());
            if (getQueryString() != null) {
                url.append('?').append(getQueryString());
            }
            return url;
        }
    }
}

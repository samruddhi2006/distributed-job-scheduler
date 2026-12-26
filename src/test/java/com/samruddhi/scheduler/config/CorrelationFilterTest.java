package com.samruddhi.scheduler.config;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class CorrelationFilterTest {

    private final CorrelationFilter filter = new CorrelationFilter();

    @AfterEach
    void cleanup() {
        MDC.clear();
    }

    @Test
    void generatesIdWhenAbsentMatchesMdcAndCleansUpAfterward() throws Exception {
        var request = new MockHttpServletRequest("GET", "/jobs");
        var response = new MockHttpServletResponse();
        AtomicReference<String> insideMdc = new AtomicReference<>();
        filter.doFilter(request, response, (req, res) -> insideMdc.set(MDC.get(CorrelationFilter.MDC_KEY)));

        String header = response.getHeader(CorrelationFilter.CORRELATION_HEADER);
        assertNotNull(header);
        assertTrue(header.matches("[A-Za-z0-9._-]{8,64}"));
        assertEquals(header, insideMdc.get(), "MDC must match the response header during the request");
        assertNull(MDC.get(CorrelationFilter.MDC_KEY), "MDC must be cleaned up for pooled threads");
    }

    @Test
    void reusesSafeIncomingId() throws Exception {
        var request = new MockHttpServletRequest("GET", "/jobs");
        request.addHeader(CorrelationFilter.CORRELATION_HEADER, "corr-abc-12345678");
        var response = new MockHttpServletResponse();
        filter.doFilter(request, response, new MockFilterChain());

        assertEquals("corr-abc-12345678", response.getHeader(CorrelationFilter.CORRELATION_HEADER));
        assertNull(MDC.get(CorrelationFilter.MDC_KEY));
    }

    @Test
    void acceptsBoundaryLengthSafeIds() throws Exception {
        for (String safe : List.of("12345678", "a".repeat(64), "trace_1.2-ABC")) {
            var request = new MockHttpServletRequest("GET", "/jobs");
            request.addHeader(CorrelationFilter.CORRELATION_HEADER, safe);
            var response = new MockHttpServletResponse();
            filter.doFilter(request, response, new MockFilterChain());

            assertEquals(safe, response.getHeader(CorrelationFilter.CORRELATION_HEADER));
        }
    }

    @Test
    void rejectsUnsafeIncomingIdsAndGeneratesFreshSafeIds() throws Exception {
        List<String> unsafe = List.of(
                "bad id!\nlog-injection",
                "short77",
                "a".repeat(65),
                "abc/defgh",
                "abc:defgh",
                "abc defgh");
        for (String incoming : unsafe) {
            var request = new MockHttpServletRequest("GET", "/jobs");
            request.addHeader(CorrelationFilter.CORRELATION_HEADER, incoming);
            var response = new MockHttpServletResponse();
            filter.doFilter(request, response, new MockFilterChain());

            String header = response.getHeader(CorrelationFilter.CORRELATION_HEADER);
            assertNotNull(header);
            assertNotEquals(incoming, header, "Unsafe id must not be echoed: " + incoming);
            assertTrue(header.matches("[A-Za-z0-9._-]{8,64}"));
        }
    }

    @Test
    void clearsMdcEvenWhenChainThrows() {
        var request = new MockHttpServletRequest("GET", "/jobs");
        var response = new MockHttpServletResponse();

        assertThrows(IllegalStateException.class, () -> filter.doFilter(request, response, (req, res) -> {
            assertNotNull(MDC.get(CorrelationFilter.MDC_KEY), "MDC must be populated before the chain");
            throw new IllegalStateException("boom");
        }));

        assertNull(MDC.get(CorrelationFilter.MDC_KEY), "MDC must be cleared on exceptional exit too");
        String header = response.getHeader(CorrelationFilter.CORRELATION_HEADER);
        assertNotNull(header);
        assertTrue(header.matches("[A-Za-z0-9._-]{8,64}"));
    }

    @Test
    void generatesDistinctIdsAcrossRequests() throws Exception {
        var first = new MockHttpServletResponse();
        filter.doFilter(new MockHttpServletRequest("GET", "/jobs"), first, new MockFilterChain());
        var second = new MockHttpServletResponse();
        filter.doFilter(new MockHttpServletRequest("GET", "/jobs"), second, new MockFilterChain());

        String firstId = first.getHeader(CorrelationFilter.CORRELATION_HEADER);
        String secondId = second.getHeader(CorrelationFilter.CORRELATION_HEADER);
        assertNotNull(firstId);
        assertNotNull(secondId);
        assertNotEquals(firstId, secondId);
    }
}

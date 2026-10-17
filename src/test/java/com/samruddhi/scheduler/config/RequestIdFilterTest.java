package com.samruddhi.scheduler.config;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class RequestIdFilterTest {

    private final RequestIdFilter filter = new RequestIdFilter();

    @AfterEach
    void cleanup() {
        MDC.clear();
    }

    @Test
    void generatesIdWhenAbsentAndCleansUpAfterward() throws Exception {
        var request = new MockHttpServletRequest("GET", "/jobs");
        var response = new MockHttpServletResponse();
        AtomicReference<String> insideMdc = new AtomicReference<>();
        filter.doFilter(request, response, (req, res) -> insideMdc.set(MDC.get(RequestIdFilter.MDC_KEY)));

        String header = response.getHeader(RequestIdFilter.HEADER);
        assertNotNull(header);
        assertEquals(header, insideMdc.get(), "MDC must match the response header during the request");
        assertNull(MDC.get(RequestIdFilter.MDC_KEY), "MDC must be cleaned up for pooled threads");
    }

    @Test
    void reusesSafeIncomingId() throws Exception {
        var request = new MockHttpServletRequest("GET", "/jobs");
        request.addHeader(RequestIdFilter.HEADER, "trace-abc-12345678");
        var response = new MockHttpServletResponse();
        filter.doFilter(request, response, new MockFilterChain());

        assertEquals("trace-abc-12345678", response.getHeader(RequestIdFilter.HEADER));
    }

    @Test
    void rejectsUnsafeIncomingIdAndGeneratesFreshOne() throws Exception {
        var request = new MockHttpServletRequest("GET", "/jobs");
        request.addHeader(RequestIdFilter.HEADER, "bad id!\nlog-injection");
        var response = new MockHttpServletResponse();
        filter.doFilter(request, response, new MockFilterChain());

        String header = response.getHeader(RequestIdFilter.HEADER);
        assertNotEquals("bad id!\nlog-injection", header);
        assertTrue(header.matches("[A-Za-z0-9._-]{8,64}"));
    }
}

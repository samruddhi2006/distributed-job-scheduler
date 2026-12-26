package com.samruddhi.scheduler.metrics;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

@Component
public class TracerService {

    private static final Logger log = LoggerFactory.getLogger(TracerService.class);

    /** No‑op tracer that participates in the component graph so other beans
     *  can depend on it without NPE, but does absolutely nothing. This keeps the
     *  OpenTelemetry contract available for a future production deployment
     *  without requiring runtime deps or a Jaeger collector here. */
    public void startSpan(String name) {
        // no‑op
    }

    public void endSpan() {
        // no‑op
    }

    public void setAttribute(String key, Object value) {
        // no‑op
    }

    public void setStatus(int code) {
        // no‑op
    }

    /** Propagate the dashboard request‑Id into the MDC so downstream logs
     *  and audit rows always carry the same correlation key. */
    public void propagateRequestId() {
        String reqId = System.getProperty("X-Request-Id");
        if (reqId != null) {
            org.slf4j.MDC.put("requestId", reqId);
        }
    }

    public void clearRequestId() {
        org.slf4j.MDC.clear();
    }
}
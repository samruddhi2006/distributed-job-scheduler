package com.samruddhi.scheduler.service;

import com.samruddhi.scheduler.util.RedactionUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;

/**
 * Administrative audit trail (INFO log, redacted). Covers job lifecycle and
 * run operations: who-did-what is attributed by the security principal name
 * where available; workers use their worker name.
 */
@Service
public class AuditService {

    private static final Logger auditLog = LoggerFactory.getLogger("AUDIT");

    public void audit(String actor, String action, String detail) {
        auditLog.info("actor={} action={} detail={}", actor, action, RedactionUtil.mask(detail));
    }

    /** Attributes to the current security principal, or "system" outside requests. */
    public void audit(String action, String detail) {
        Authentication auth = null;
        try {
            auth = SecurityContextHolder.getContext().getAuthentication();
        } catch (Exception ignored) {
            // No security context (scheduler threads, tests).
        }
        String actor = auth == null ? "system" : auth.getName();
        audit(actor, action, detail);
    }
}

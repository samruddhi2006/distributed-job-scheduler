package com.samruddhi.scheduler.service;

import com.samruddhi.scheduler.dto.AuditEventResponse;
import com.samruddhi.scheduler.dto.PaginatedResponse;
import com.samruddhi.scheduler.entity.AuditEvent;
import com.samruddhi.scheduler.repository.AuditEventRepository;
import com.samruddhi.scheduler.util.RedactionUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * Administrative audit trail: every security-relevant mutation is written to
 * the durable {@code audit_events} table (V8, served by GET /audit) and to the
 * redacted {@code AUDIT} log stream.
 *
 * <p>Durability contract: the row is persisted in the SAME transaction as the
 * mutation it describes (callers are @Transactional). If the mutation rolls
 * back, no audit row survives; if the audit row cannot be persisted, the
 * mutation fails too — an action that cannot be recorded does not happen.
 *
 * <p>Attribution: explicit actor where the caller already resolved it
 * (request principal), otherwise the security principal name, or "system"
 * outside requests. {@code requestId} is taken from the MDC populated by
 * {@link com.samruddhi.scheduler.config.RequestIdFilter} and correlates with
 * the X-Request-Id response header.
 */
@Service
public class AuditService {

    private static final Logger auditLog = LoggerFactory.getLogger("AUDIT");

    /** VARCHAR column widths (V8); must stay in sync with the migration. */
    static final int MAX_ACTOR = 100;
    static final int MAX_ACTION = 80;
    static final int MAX_RESOURCE_TYPE = 40;
    static final int MAX_RESOURCE_ID = 64;
    static final int MAX_REQUEST_ID = 64;
    static final int MAX_DETAIL = 1000;
    /**
     * RedactionUtil.mask appends "...[truncated]" (14 chars) when it cuts, so
     * mask to detail budget minus suffix to guarantee the column limit holds.
     */
    private static final int MASK_LIMIT = MAX_DETAIL - "...[truncated]".length();
    private static final int MAX_PAGE_SIZE = 100;

    private final AuditEventRepository repository;

    public AuditService(AuditEventRepository repository) {
        this.repository = repository;
    }

    /** Explicit-actor variant for callers that already hold the principal. */
    public void audit(String actor, String action, String resourceType, Object resourceId, String detail) {
        String safeActor = truncate(actor == null ? "system" : actor, MAX_ACTOR);
        String safeAction = truncate(action, MAX_ACTION);
        String safeType = truncate(resourceType, MAX_RESOURCE_TYPE);
        String safeResourceId = resourceId == null ? null : truncate(String.valueOf(resourceId), MAX_RESOURCE_ID);
        String safeDetail = RedactionUtil.mask(detail, MASK_LIMIT);
        auditLog.info("actor={} action={} resource={}:{} detail={}",
                safeActor, safeAction, safeType, safeResourceId, safeDetail);
        repository.save(AuditEvent.builder()
                .actor(safeActor)
                .action(safeAction)
                .resourceType(safeType)
                .resourceId(safeResourceId)
                .detail(safeDetail)
                .requestId(truncate(MDC.get("requestId"), MAX_REQUEST_ID))
                .build());
    }

    /** Attributes to the current security principal, or "system" outside requests. */
    public void audit(String action, String resourceType, Object resourceId, String detail) {
        audit(currentActor(), action, resourceType, resourceId, detail);
    }

    @Transactional(readOnly = true)
    public PaginatedResponse<AuditEventResponse> search(String actor, String action, String resourceType,
                                                        String resourceId, LocalDateTime from, LocalDateTime to,
                                                        int page, int size) {
        if (page < 0) throw new IllegalArgumentException("page must be >= 0");
        if (size < 1 || size > MAX_PAGE_SIZE) {
            throw new IllegalArgumentException("size must be 1.." + MAX_PAGE_SIZE);
        }
        // Specifications, not null binds (see RunOpsService.searchRuns).
        org.springframework.data.jpa.domain.Specification<AuditEvent> spec = (root, query, cb) -> {
            var predicates = new ArrayList<jakarta.persistence.criteria.Predicate>();
            if (hasText(actor)) predicates.add(cb.equal(root.get("actor"), actor));
            if (hasText(action)) predicates.add(cb.equal(root.get("action"), action));
            if (hasText(resourceType)) predicates.add(cb.equal(root.get("resourceType"), resourceType));
            if (hasText(resourceId)) predicates.add(cb.equal(root.get("resourceId"), resourceId));
            if (from != null) predicates.add(
                    cb.greaterThanOrEqualTo(root.get("createdAt").as(LocalDateTime.class), from));
            if (to != null) predicates.add(
                    cb.lessThanOrEqualTo(root.get("createdAt").as(LocalDateTime.class), to));
            return cb.and(predicates.toArray(new jakarta.persistence.criteria.Predicate[0]));
        };
        Page<AuditEvent> result = repository.findAll(spec, PageRequest.of(page, size,
                Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("id"))));
        List<AuditEventResponse> items = result.getContent().stream().map(this::toResponse).toList();
        return PaginatedResponse.<AuditEventResponse>builder()
                .items(items).page(page).size(size)
                .totalElements(result.getTotalElements()).totalPages(result.getTotalPages())
                .build();
    }

    public AuditEventResponse toResponse(AuditEvent event) {
        return AuditEventResponse.builder()
                .id(event.getId())
                .createdAt(event.getCreatedAt())
                .actor(event.getActor())
                .action(event.getAction())
                .resourceType(event.getResourceType())
                .resourceId(event.getResourceId())
                .detail(event.getDetail())
                .requestId(event.getRequestId())
                .build();
    }

    private static String currentActor() {
        Authentication auth = null;
        try {
            auth = SecurityContextHolder.getContext().getAuthentication();
        } catch (Exception ignored) {
            // No security context (scheduler threads, tests).
        }
        return auth == null ? "system" : auth.getName();
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    private static String truncate(String value, int max) {
        if (value == null) return null;
        return value.length() <= max ? value : value.substring(0, max);
    }
}

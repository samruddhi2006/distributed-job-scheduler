package com.samruddhi.scheduler.service;

import com.samruddhi.scheduler.entity.AuditEvent;
import com.samruddhi.scheduler.repository.AuditEventRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.MDC;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AuditServiceTest {

    @Mock AuditEventRepository repository;
    @InjectMocks AuditService service;

    @AfterEach
    void cleanup() {
        SecurityContextHolder.clearContext();
        MDC.clear();
    }

    private AuditEvent captureSaved() {
        ArgumentCaptor<AuditEvent> captor = ArgumentCaptor.forClass(AuditEvent.class);
        verify(repository).save(captor.capture());
        return captor.getValue();
    }

    @Test
    void persistsRowWithSystemActorAndRedactsDetail() {
        service.audit("run.trigger", "run", 7L, "password=hunter2 url=http://x");

        AuditEvent saved = captureSaved();
        assertEquals("system", saved.getActor()); // no security context in this test
        assertEquals("run.trigger", saved.getAction());
        assertEquals("run", saved.getResourceType());
        assertEquals("7", saved.getResourceId());
        assertTrue(saved.getDetail().contains("password=***"), saved.getDetail());
        assertFalse(saved.getDetail().contains("hunter2"));
    }

    @Test
    void explicitActorOverridesSecurityContext() {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken("ctx-user", null, List.of()));
        service.audit("ops-user", "run.cancel", "run", 5L, null);
        assertEquals("ops-user", captureSaved().getActor());
    }

    @Test
    void attributesToSecurityPrincipalWhenActorNotGiven() {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken("tester", null, List.of()));
        service.audit("job.pause", "job", 2L, null);
        assertEquals("tester", captureSaved().getActor());
    }

    @Test
    void capturesRequestIdFromMdcAndLeavesItForOthers() {
        MDC.put("requestId", "req-12345678");
        service.audit("job.resume", "job", 3L, null);
        assertEquals("req-12345678", captureSaved().getRequestId());
        // Service must not clean up an MDC entry the filter owns.
        assertEquals("req-12345678", MDC.get("requestId"));
    }

    @Test
    void bindsNullRequestIdOutsideHttpRequests() {
        service.audit("job.resume", "job", 3L, null);
        assertNull(captureSaved().getRequestId());
    }

    @Test
    void oversizedDetailIsTruncatedWithinColumnBudget() {
        String giant = "x".repeat(5000) + " password=leak-me";
        service.audit("job.update", "job", 4L, giant);

        AuditEvent saved = captureSaved();
        assertTrue(saved.getDetail().length() <= 1000, "detail must fit VARCHAR(1000)");
        // Truncation must happen after masking, not instead of it — but the
        // secret sits beyond the cut either way; what must never leak is the
        // raw secret when it falls inside the window.
        service.audit("job.update", "job", 4L, "password=leak-me " + "x".repeat(10));
        ArgumentCaptor<AuditEvent> captor = ArgumentCaptor.forClass(AuditEvent.class);
        verify(repository, times(2)).save(captor.capture());
        assertFalse(captor.getAllValues().get(1).getDetail().contains("leak-me"));
    }

    @Test
    void oversizedStructuralFieldsAreTruncatedToColumnWidths() {
        service.audit("a".repeat(200), "b".repeat(100), "c".repeat(80), 1L, null);
        AuditEvent saved = captureSaved();
        assertEquals(100, saved.getActor().length());
        assertEquals(80, saved.getAction().length());
        assertEquals(40, saved.getResourceType().length());
    }

    @Test
    void persistenceFailurePropagatesSoMutationRollsBack() {
        when(repository.save(any(AuditEvent.class))).thenThrow(new RuntimeException("disk full"));
        assertThrows(RuntimeException.class,
                () -> service.audit("job.create", "job", 1L, null));
    }

    @Test
    void searchValidatesPageBounds() {
        assertThrows(IllegalArgumentException.class, () -> service.search(null, null, null, null, null, null, -1, 20));
        assertThrows(IllegalArgumentException.class, () -> service.search(null, null, null, null, null, null, 0, 101));
        assertThrows(IllegalArgumentException.class, () -> service.search(null, null, null, null, null, null, 0, 0));
    }

    @Test
    void searchReturnsPagedMappedRows() {
        AuditEvent row = AuditEvent.builder()
                .id(11L).createdAt(LocalDateTime.now()).actor("admin")
                .action("job.create").resourceType("job").resourceId("3").detail("name=x")
                .requestId("req-1").build();
        when(repository.findAll(any(org.springframework.data.jpa.domain.Specification.class), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(row), PageRequest.of(0, 20), 1));

        var result = service.search("admin", "job.create", "job", "3", null, null, 0, 20);

        assertEquals(1, result.getItems().size());
        assertEquals(1, result.getTotalElements());
        var item = result.getItems().get(0);
        assertEquals(11L, item.getId());
        assertEquals("job.create", item.getAction());
        assertEquals("3", item.getResourceId());
    }
}

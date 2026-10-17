package com.samruddhi.scheduler.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.Mockito;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.*;

/**
 * Lease renewal keeps the owner valid across long executions without ever
 * extending a lease it does not own.
 */
@ExtendWith(MockitoExtension.class)
class LeaseRenewerTest {

    @Mock LeaseClaimService claimService;

    private static void awaitCondition(String what, java.util.concurrent.Callable<Boolean> condition,
                                       long timeoutMs) throws Exception {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            if (Boolean.TRUE.equals(condition.call())) {
                return;
            }
            Thread.sleep(100);
        }
        fail("Timed out waiting for: " + what);
    }

    @Test
    void renewsPeriodicallyWhileSessionOpen() throws Exception {
        when(claimService.renewLease(anyLong(), any())).thenReturn(true);
        LeaseRenewer renewer = new LeaseRenewer(claimService, 1);
        UUID token = UUID.randomUUID();

        try (LeaseRenewer.RenewalSession session = renewer.start(9L, token)) {
            assertFalse(session.isSuperseded());
            awaitCondition("at least 2 renewals",
                    () -> Mockito.mockingDetails(claimService).getInvocations().size() >= 2, 8000);
            verify(claimService, atLeast(2)).renewLease(eq(9L), eq(token));
            assertTrue(session.renewalCount() >= 2);
        }
    }

    @Test
    void supersededLeaseStopsRenewalsAndFlagsSession() throws Exception {
        when(claimService.renewLease(anyLong(), any())).thenReturn(false);
        LeaseRenewer renewer = new LeaseRenewer(claimService, 1);
        UUID token = UUID.randomUUID();

        LeaseRenewer.RenewalSession session = renewer.start(7L, token);
        awaitCondition("superseded flag",
                () -> session.isSuperseded(), 8000);
        int callsAfterFlag = Mockito.mockingDetails(claimService).getInvocations().size();
        Thread.sleep(1500);
        session.close();

        assertTrue(session.isSuperseded());
        // No further renewals once superseded (at most the in-flight tick).
        assertTrue(Mockito.mockingDetails(claimService).getInvocations().size() <= callsAfterFlag + 1);
    }

    @Test
    void renewalErrorsAreLoggedAndRetried() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        when(claimService.renewLease(anyLong(), any())).thenAnswer(i -> {
            if (calls.incrementAndGet() == 1) {
                throw new RuntimeException("db blip");
            }
            return true;
        });
        LeaseRenewer renewer = new LeaseRenewer(claimService, 1);

        try (LeaseRenewer.RenewalSession session = renewer.start(5L, UUID.randomUUID())) {
            awaitCondition("recovery after error",
                    () -> calls.get() >= 2, 8000);
            assertFalse(session.isSuperseded());
        }
    }

    @Test
    void closeStopsTheLoop() throws Exception {
        when(claimService.renewLease(anyLong(), any())).thenReturn(true);
        LeaseRenewer renewer = new LeaseRenewer(claimService, 1);

        LeaseRenewer.RenewalSession session = renewer.start(3L, UUID.randomUUID());
        awaitCondition("first renewal",
                () -> Mockito.mockingDetails(claimService).getInvocations().size() >= 1, 8000);
        session.close();
        int atClose = Mockito.mockingDetails(claimService).getInvocations().size();
        Thread.sleep(1500);

        assertEquals(atClose, Mockito.mockingDetails(claimService).getInvocations().size());
    }
}

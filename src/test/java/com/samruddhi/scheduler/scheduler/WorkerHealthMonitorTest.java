package com.samruddhi.scheduler.scheduler;

import com.samruddhi.scheduler.entity.Worker;
import com.samruddhi.scheduler.entity.WorkerLiveness;
import com.samruddhi.scheduler.entity.WorkerStatus;
import com.samruddhi.scheduler.repository.WorkerRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class WorkerHealthMonitorTest {

    @Mock WorkerRepository workerRepository;

    private Worker worker(String name, WorkerStatus status, WorkerLiveness liveness,
                          boolean enabled, boolean draining, LocalDateTime heartbeat) {
        return Worker.builder().id(1L).workerName(name).host("h").port(8081)
                .status(status).enabled(enabled).draining(draining).liveness(liveness)
                .lastHeartbeat(heartbeat).build();
    }

    @Test
    void staleHeartbeatBecomesStaleAndInactive() {
        Worker w = worker("w", WorkerStatus.ACTIVE, WorkerLiveness.ONLINE, true, false,
                LocalDateTime.now().minusSeconds(120));
        when(workerRepository.findByLastHeartbeatBefore(any())).thenReturn(List.of(w));
        new WorkerHealthMonitor(workerRepository, 90, 300).checkHealth();

        assertEquals(WorkerLiveness.STALE, w.getLiveness());
        assertEquals(WorkerStatus.INACTIVE, w.getStatus());
        verify(workerRepository).save(w);
    }

    @Test
    void veryOldHeartbeatBecomesOfflineLivenessButInactiveStatus() {
        Worker w = worker("w", WorkerStatus.ACTIVE, WorkerLiveness.ONLINE, true, false,
                LocalDateTime.now().minusSeconds(400));
        when(workerRepository.findByLastHeartbeatBefore(any())).thenReturn(List.of(w));
        new WorkerHealthMonitor(workerRepository, 90, 300).checkHealth();

        assertEquals(WorkerLiveness.OFFLINE, w.getLiveness());
        // OFFLINE status is reserved for administrative disable; liveness offline
        // keeps status INACTIVE so a fresh heartbeat may safely revive it.
        assertEquals(WorkerStatus.INACTIVE, w.getStatus());
    }

    @Test
    void alreadyStaleWorkerEscalatesToOffline() {
        Worker w = worker("w", WorkerStatus.INACTIVE, WorkerLiveness.STALE, true, false,
                LocalDateTime.now().minusSeconds(400));
        when(workerRepository.findByLastHeartbeatBefore(any())).thenReturn(List.of(w));
        new WorkerHealthMonitor(workerRepository, 90, 300).checkHealth();

        assertEquals(WorkerLiveness.OFFLINE, w.getLiveness());
        assertEquals(WorkerStatus.INACTIVE, w.getStatus());
    }

    @Test
    void drainingWorkerKeepsDrainingStatusWhenStale() {
        Worker w = worker("w", WorkerStatus.DRAINING, WorkerLiveness.ONLINE, true, true,
                LocalDateTime.now().minusSeconds(120));
        when(workerRepository.findByLastHeartbeatBefore(any())).thenReturn(List.of(w));
        new WorkerHealthMonitor(workerRepository, 90, 300).checkHealth();

        assertEquals(WorkerLiveness.STALE, w.getLiveness());
        assertEquals(WorkerStatus.DRAINING, w.getStatus());
    }

    @Test
    void disabledWorkerIsNeverMutatedByHealthMonitor() {
        Worker w = worker("w", WorkerStatus.OFFLINE, WorkerLiveness.OFFLINE, false, false,
                LocalDateTime.now().minusHours(2));
        when(workerRepository.findByLastHeartbeatBefore(any())).thenReturn(List.of(w));
        new WorkerHealthMonitor(workerRepository, 90, 300).checkHealth();

        assertEquals(WorkerLiveness.OFFLINE, w.getLiveness());
        assertEquals(WorkerStatus.OFFLINE, w.getStatus());
        verify(workerRepository, never()).save(any());
    }

    @Test
    void freshWorkersAreNotTouched() {
        when(workerRepository.findByLastHeartbeatBefore(any())).thenReturn(List.of());
        new WorkerHealthMonitor(workerRepository, 90, 300).checkHealth();
        verify(workerRepository, never()).save(any());
    }

    @Test
    void invalidTimeoutConfigurationFailsFast() {
        assertThrows(IllegalArgumentException.class,
                () -> new WorkerHealthMonitor(workerRepository, 0, 300));
        assertThrows(IllegalArgumentException.class,
                () -> new WorkerHealthMonitor(workerRepository, 90, 30));
    }
}

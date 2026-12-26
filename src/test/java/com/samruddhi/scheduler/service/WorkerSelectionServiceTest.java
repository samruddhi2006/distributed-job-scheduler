package com.samruddhi.scheduler.service;

import com.samruddhi.scheduler.dto.WorkerResponse;
import com.samruddhi.scheduler.entity.JobType;
import com.samruddhi.scheduler.entity.RunStatus;
import com.samruddhi.scheduler.entity.WorkerLiveness;
import com.samruddhi.scheduler.entity.WorkerStatus;
import com.samruddhi.scheduler.repository.JobRunRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class WorkerSelectionServiceTest {

    @Mock WorkerService workerService;
    @Mock JobRunRepository runRepository;

    WorkerSelectionService selectionService;

    @BeforeEach
    void setUp() {
        selectionService = new WorkerSelectionService(workerService, runRepository, 90);
    }

    private WorkerResponse worker(String name) {
        return WorkerResponse.builder().id(1L).workerName(name).status(WorkerStatus.ACTIVE)
                .enabled(true).liveness(WorkerLiveness.ONLINE)
                .lastHeartbeat(LocalDateTime.now()).build();
    }

    @Test
    void throwsWhenNoActiveWorkers() {
        when(workerService.getActiveWorkers()).thenReturn(List.of());
        assertThrows(IllegalStateException.class, () -> selectionService.selectWorker());
    }

    @Test
    void roundRobinsAcrossWorkers() {
        when(workerService.getActiveWorkers())
                .thenReturn(List.of(worker("w1"), worker("w2"), worker("w3")));
        assertEquals("w1", selectionService.selectWorker().getWorkerName());
        assertEquals("w2", selectionService.selectWorker().getWorkerName());
        assertEquals("w3", selectionService.selectWorker().getWorkerName());
        assertEquals("w1", selectionService.selectWorker().getWorkerName());
    }

    @Test
    void singleWorkerAlwaysSelected() {
        when(workerService.getActiveWorkers()).thenReturn(List.of(worker("solo")));
        assertEquals("solo", selectionService.selectWorker().getWorkerName());
        assertEquals("solo", selectionService.selectWorker().getWorkerName());
    }

    @Test
    void excludesFailedWorkerForFailover() {
        WorkerResponse w1 = WorkerResponse.builder().id(1L).workerName("w1")
                .status(WorkerStatus.ACTIVE).liveness(WorkerLiveness.ONLINE)
                .lastHeartbeat(LocalDateTime.now()).build();
        WorkerResponse w2 = WorkerResponse.builder().id(2L).workerName("w2")
                .status(WorkerStatus.ACTIVE).liveness(WorkerLiveness.ONLINE)
                .lastHeartbeat(LocalDateTime.now()).build();
        when(workerService.getActiveWorkers()).thenReturn(List.of(w1, w2));
        assertEquals("w2", selectionService.selectWorker(1L).getWorkerName());
        assertEquals("w2", selectionService.selectWorker(1L).getWorkerName());
    }

    @Test
    void staleHeartbeatIsNeverSelected() {
        WorkerResponse stale = WorkerResponse.builder().id(1L).workerName("stale")
                .status(WorkerStatus.ACTIVE).liveness(WorkerLiveness.ONLINE)
                .lastHeartbeat(LocalDateTime.now().minusHours(2)).build();
        when(workerService.getActiveWorkers()).thenReturn(List.of(stale));
        assertThrows(IllegalStateException.class, () -> selectionService.selectWorker());
    }

    @Test
    void missingHeartbeatIsNeverSelected() {
        WorkerResponse unknown = WorkerResponse.builder().id(1L).workerName("unknown")
                .status(WorkerStatus.ACTIVE).liveness(WorkerLiveness.ONLINE)
                .lastHeartbeat(null).build();
        when(workerService.getActiveWorkers()).thenReturn(List.of(unknown));
        assertThrows(IllegalStateException.class, () -> selectionService.selectWorker());
    }

    @Test
    void capabilityFilterSelectsOnlyCompatibleWorker() {
        WorkerResponse apiOnly = WorkerResponse.builder().id(1L).workerName("api")
                .status(WorkerStatus.ACTIVE).liveness(WorkerLiveness.ONLINE)
                .lastHeartbeat(LocalDateTime.now())
                .capabilities("API").build();
        WorkerResponse scriptOnly = WorkerResponse.builder().id(2L).workerName("script")
                .status(WorkerStatus.ACTIVE).liveness(WorkerLiveness.ONLINE)
                .lastHeartbeat(LocalDateTime.now())
                .capabilities("SCRIPT,DATABASE").build();
        when(workerService.getActiveWorkers()).thenReturn(List.of(apiOnly, scriptOnly));

        assertEquals("script", selectionService.selectWorker(JobType.SCRIPT, null).getWorkerName());
        assertEquals("api", selectionService.selectWorker(JobType.API, null).getWorkerName());
    }

    @Test
    void incompatibleCapabilitiesThrowInsteadOfWrongAssignment() {
        WorkerResponse apiOnly = WorkerResponse.builder().id(1L).workerName("api")
                .status(WorkerStatus.ACTIVE).liveness(WorkerLiveness.ONLINE)
                .lastHeartbeat(LocalDateTime.now())
                .capabilities("API").build();
        when(workerService.getActiveWorkers()).thenReturn(List.of(apiOnly));
        assertThrows(IllegalStateException.class,
                () -> selectionService.selectWorker(JobType.DATABASE, null));
    }

    @Test
    void unsetCapabilitiesMeansAllTypes() {
        WorkerResponse any = WorkerResponse.builder().id(1L).workerName("any")
                .status(WorkerStatus.ACTIVE).liveness(WorkerLiveness.ONLINE)
                .lastHeartbeat(LocalDateTime.now()).build();
        when(workerService.getActiveWorkers()).thenReturn(List.of(any));
        assertEquals("any", selectionService.selectWorker(JobType.DATABASE, null).getWorkerName());
    }

    @Test
    void capacityFilterSkipsSaturatedWorker() {
        WorkerResponse saturated = WorkerResponse.builder().id(1L).workerName("busy")
                .status(WorkerStatus.ACTIVE).liveness(WorkerLiveness.ONLINE)
                .lastHeartbeat(LocalDateTime.now())
                .maxConcurrency(2).build();
        WorkerResponse free = WorkerResponse.builder().id(2L).workerName("free")
                .status(WorkerStatus.ACTIVE).liveness(WorkerLiveness.ONLINE)
                .lastHeartbeat(LocalDateTime.now())
                .maxConcurrency(2).build();
        when(workerService.getActiveWorkers()).thenReturn(List.of(saturated, free));
        when(runRepository.countByOwnerWorkerIdAndStatus(eq(1L), eq(RunStatus.RUNNING))).thenReturn(2L);
        when(runRepository.countByOwnerWorkerIdAndStatus(eq(2L), any())).thenReturn(0L);

        assertEquals("free", selectionService.selectWorker().getWorkerName());
    }

    @Test
    void allSaturatedThrowsInsteadOfOverbooking() {
        WorkerResponse saturated = WorkerResponse.builder().id(1L).workerName("busy")
                .status(WorkerStatus.ACTIVE).liveness(WorkerLiveness.ONLINE)
                .lastHeartbeat(LocalDateTime.now())
                .maxConcurrency(1).build();
        when(workerService.getActiveWorkers()).thenReturn(List.of(saturated));
        when(runRepository.countByOwnerWorkerIdAndStatus(1L, RunStatus.RUNNING)).thenReturn(1L);
        assertThrows(IllegalStateException.class, () -> selectionService.selectWorker());
    }
}

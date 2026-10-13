package com.samruddhi.scheduler.service;

import com.samruddhi.scheduler.dto.WorkerResponse;
import com.samruddhi.scheduler.entity.WorkerStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class WorkerSelectionServiceTest {

    @Mock
    WorkerService workerService;

    WorkerSelectionService selectionService;

    @BeforeEach
    void setUp() {
        selectionService = new WorkerSelectionService(workerService, 90);
    }

    private WorkerResponse worker(String name) {
        return WorkerResponse.builder().workerName(name).status(WorkerStatus.ACTIVE)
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
                .status(WorkerStatus.ACTIVE).lastHeartbeat(LocalDateTime.now()).build();
        WorkerResponse w2 = WorkerResponse.builder().id(2L).workerName("w2")
                .status(WorkerStatus.ACTIVE).lastHeartbeat(LocalDateTime.now()).build();
        when(workerService.getActiveWorkers()).thenReturn(List.of(w1, w2));
        // Excluding w1 repeatedly must always yield w2.
        assertEquals("w2", selectionService.selectWorker(1L).getWorkerName());
        assertEquals("w2", selectionService.selectWorker(1L).getWorkerName());
    }

    @Test
    void staleHeartbeatFallsBackRatherThanStalling() {
        WorkerResponse stale = WorkerResponse.builder().id(1L).workerName("stale")
                .status(WorkerStatus.ACTIVE).lastHeartbeat(LocalDateTime.now().minusHours(2)).build();
        when(workerService.getActiveWorkers()).thenReturn(List.of(stale));
        assertEquals("stale", selectionService.selectWorker().getWorkerName());
    }
}

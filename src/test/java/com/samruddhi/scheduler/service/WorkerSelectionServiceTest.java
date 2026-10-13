package com.samruddhi.scheduler.service;

import com.samruddhi.scheduler.dto.WorkerResponse;
import com.samruddhi.scheduler.entity.WorkerStatus;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class WorkerSelectionServiceTest {

    @Mock
    WorkerService workerService;

    @InjectMocks
    WorkerSelectionService selectionService;

    private WorkerResponse worker(String name) {
        return WorkerResponse.builder().workerName(name).status(WorkerStatus.ACTIVE).build();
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
}

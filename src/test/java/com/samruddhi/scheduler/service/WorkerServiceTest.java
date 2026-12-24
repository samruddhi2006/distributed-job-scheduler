package com.samruddhi.scheduler.service;

import com.samruddhi.scheduler.entity.Worker;
import com.samruddhi.scheduler.entity.WorkerStatus;
import com.samruddhi.scheduler.repository.WorkerRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class WorkerServiceTest {

    @Mock WorkerRepository workerRepository;
    @Mock AuditService audit;

    @InjectMocks WorkerService service;

    @Test
    void heartbeatRefreshesStaleActiveWorker() {
        Worker worker = Worker.builder().id(7L).workerName("w").host("h").port(8081)
                .status(WorkerStatus.ACTIVE)
                .lastHeartbeat(LocalDateTime.now().minusMinutes(10)).build();
        when(workerRepository.findById(7L)).thenReturn(Optional.of(worker));
        when(workerRepository.save(any(Worker.class))).thenAnswer(i -> i.getArgument(0));

        var response = service.updateHeartbeat(7L);

        assertEquals(WorkerStatus.ACTIVE, response.getStatus());
        assertTrue(response.getLastHeartbeat().isAfter(LocalDateTime.now().minusMinutes(1)));
    }

    @Test
    void heartbeatRevivesInactiveWorker() {
        Worker worker = Worker.builder().id(7L).workerName("w").host("h").port(8081)
                .status(WorkerStatus.INACTIVE)
                .lastHeartbeat(LocalDateTime.now().minusMinutes(10)).build();
        when(workerRepository.findById(7L)).thenReturn(Optional.of(worker));
        when(workerRepository.save(any(Worker.class))).thenAnswer(i -> i.getArgument(0));

        var response = service.updateHeartbeat(7L);

        assertEquals(WorkerStatus.ACTIVE, response.getStatus());
    }

    @Test
    void heartbeatNeverResurrectsDeregisteredWorker() {
        LocalDateTime oldHeartbeat = LocalDateTime.now().minusHours(2);
        Worker worker = Worker.builder().id(7L).workerName("w").host("h").port(8081)
                .status(WorkerStatus.OFFLINE).lastHeartbeat(oldHeartbeat).build();
        when(workerRepository.findById(7L)).thenReturn(Optional.of(worker));

        var response = service.updateHeartbeat(7L);

        assertEquals(WorkerStatus.OFFLINE, response.getStatus());
        assertEquals(oldHeartbeat, response.getLastHeartbeat());
        verify(workerRepository, never()).save(any());
    }
}

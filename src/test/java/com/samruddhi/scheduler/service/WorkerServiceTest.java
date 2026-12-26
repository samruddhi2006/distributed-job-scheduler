package com.samruddhi.scheduler.service;

import com.samruddhi.scheduler.dto.CreateWorkerRequest;
import com.samruddhi.scheduler.entity.JobType;
import com.samruddhi.scheduler.entity.Worker;
import com.samruddhi.scheduler.entity.WorkerLiveness;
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

    private Worker worker(WorkerStatus status, WorkerLiveness liveness) {
        Worker w = Worker.builder().id(7L).workerName("w").host("h").port(8081)
                .status(status)
                .lastHeartbeat(LocalDateTime.now().minusMinutes(10)).build();
        w.setEnabled(status != WorkerStatus.OFFLINE);
        w.setDraining(status == WorkerStatus.DRAINING);
        w.setLiveness(liveness);
        return w;
    }

    private CreateWorkerRequest request() {
        CreateWorkerRequest request = new CreateWorkerRequest();
        request.setWorkerName("w");
        request.setHost("localhost");
        request.setPort(8081);
        return request;
    }

    @Test
    void heartbeatRefreshesStaleActiveWorker() {
        Worker w = worker(WorkerStatus.ACTIVE, WorkerLiveness.STALE);
        when(workerRepository.findById(7L)).thenReturn(Optional.of(w));
        when(workerRepository.save(any(Worker.class))).thenAnswer(i -> i.getArgument(0));

        var response = service.updateHeartbeat(7L);

        assertEquals(WorkerStatus.ACTIVE, response.getStatus());
        assertEquals(WorkerLiveness.ONLINE, response.getLiveness());
        assertTrue(response.getLastHeartbeat().isAfter(LocalDateTime.now().minusMinutes(1)));
    }

    @Test
    void heartbeatRevivesInactiveWorker() {
        Worker w = worker(WorkerStatus.INACTIVE, WorkerLiveness.STALE);
        when(workerRepository.findById(7L)).thenReturn(Optional.of(w));
        when(workerRepository.save(any(Worker.class))).thenAnswer(i -> i.getArgument(0));

        var response = service.updateHeartbeat(7L);

        assertEquals(WorkerStatus.ACTIVE, response.getStatus());
        assertEquals(WorkerLiveness.ONLINE, response.getLiveness());
    }

    @Test
    void heartbeatKeepsDrainingWorkerDraining() {
        Worker w = worker(WorkerStatus.DRAINING, WorkerLiveness.STALE);
        when(workerRepository.findById(7L)).thenReturn(Optional.of(w));
        when(workerRepository.save(any(Worker.class))).thenAnswer(i -> i.getArgument(0));

        var response = service.updateHeartbeat(7L);

        assertEquals(WorkerStatus.DRAINING, response.getStatus());
        assertEquals(WorkerLiveness.ONLINE, response.getLiveness());
    }

    @Test
    void heartbeatNeverResurrectsDeregisteredWorker() {
        LocalDateTime oldHeartbeat = LocalDateTime.now().minusHours(2);
        Worker w = worker(WorkerStatus.OFFLINE, WorkerLiveness.OFFLINE);
        w.setLastHeartbeat(oldHeartbeat);
        when(workerRepository.findById(7L)).thenReturn(Optional.of(w));

        var response = service.updateHeartbeat(7L);

        assertEquals(WorkerStatus.OFFLINE, response.getStatus());
        assertEquals(oldHeartbeat, response.getLastHeartbeat());
        verify(workerRepository, never()).save(any());
    }

    @Test
    void heartbeatNeverRevivesOfflineLivenessWorker() {
        LocalDateTime oldHeartbeat = LocalDateTime.now().minusHours(2);
        Worker w = worker(WorkerStatus.INACTIVE, WorkerLiveness.OFFLINE);
        w.setEnabled(true);
        w.setLastHeartbeat(oldHeartbeat);
        when(workerRepository.findById(7L)).thenReturn(Optional.of(w));

        var response = service.updateHeartbeat(7L);

        assertEquals(WorkerStatus.INACTIVE, response.getStatus());
        assertEquals(WorkerLiveness.OFFLINE, response.getLiveness());
        assertEquals(oldHeartbeat, response.getLastHeartbeat());
        verify(workerRepository, never()).save(any());
    }

    @Test
    void registrationCreatesOnlineEnabledWorker() {
        when(workerRepository.findByWorkerName("w")).thenReturn(Optional.empty());
        when(workerRepository.save(any(Worker.class))).thenAnswer(i -> {
            Worker saved = i.getArgument(0);
            saved.setId(11L);
            return saved;
        });
        CreateWorkerRequest req = request();
        req.setCapabilities(" script, api, script ");
        req.setMaxConcurrency(4);
        req.setSoftwareVersion("1.2.3");

        var registration = service.registerWorkerDetailed(req);

        assertTrue(registration.created());
        assertEquals(WorkerStatus.ACTIVE, registration.response().getStatus());
        assertEquals(WorkerLiveness.ONLINE, registration.response().getLiveness());
        assertTrue(registration.response().isEnabled());
        assertFalse(registration.response().isDraining());
        assertEquals("SCRIPT,API", registration.response().getCapabilities());
        assertEquals(4, registration.response().getMaxConcurrency());
    }

    @Test
    void reRegistrationPreservesOmittedMetadataAndReEnables() {
        Worker existing = worker(WorkerStatus.OFFLINE, WorkerLiveness.OFFLINE);
        existing.setCapabilities("API");
        existing.setMaxConcurrency(2);
        when(workerRepository.findByWorkerName("w")).thenReturn(Optional.of(existing));
        when(workerRepository.save(any(Worker.class))).thenAnswer(i -> i.getArgument(0));

        var registration = service.registerWorkerDetailed(request());

        assertFalse(registration.created());
        assertEquals(WorkerStatus.ACTIVE, registration.response().getStatus());
        assertEquals("API", registration.response().getCapabilities());
        assertEquals(2, registration.response().getMaxConcurrency());
        assertTrue(registration.response().isEnabled());
    }

    @Test
    void registrationRejectsUnknownCapability() {
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> WorkerService.normalizeCapabilities("API,SHELL"));
        assertTrue(ex.getMessage().contains("SHELL"));
    }

    @Test
    void blankCapabilitiesMeansAllTypes() {
        assertNull(WorkerService.normalizeCapabilities("  "));
        assertEquals("API,SCRIPT,DATABASE",
                WorkerService.normalizeCapabilities("api, script, database, API"));
        assertTrue(WorkerSelectionService.supportsType(null, JobType.DATABASE));
    }

    @Test
    void drainDisableEnableLifecycle() {
        Worker w = worker(WorkerStatus.ACTIVE, WorkerLiveness.ONLINE);
        when(workerRepository.findById(7L)).thenReturn(Optional.of(w));
        when(workerRepository.save(any(Worker.class))).thenAnswer(i -> i.getArgument(0));

        assertEquals(WorkerStatus.DRAINING, service.drainWorker(7L).getStatus());
        assertTrue(w.isDraining());

        var disabled = service.disableWorker(7L);
        assertEquals(WorkerStatus.OFFLINE, disabled.getStatus());
        assertFalse(disabled.isEnabled());
        assertEquals(WorkerLiveness.OFFLINE, disabled.getLiveness());

        var enabled = service.enableWorker(7L);
        assertEquals(WorkerStatus.INACTIVE, enabled.getStatus());
        assertTrue(enabled.isEnabled());
        assertFalse(enabled.isDraining());
        assertEquals(WorkerLiveness.UNKNOWN, enabled.getLiveness());

        var heartbeat = service.updateHeartbeat(7L);
        assertEquals(WorkerStatus.ACTIVE, heartbeat.getStatus());
        assertEquals(WorkerLiveness.ONLINE, heartbeat.getLiveness());
    }

    @Test
    void enableClearsDrainingForOnlineWorker() {
        Worker w = worker(WorkerStatus.DRAINING, WorkerLiveness.ONLINE);
        when(workerRepository.findById(7L)).thenReturn(Optional.of(w));
        when(workerRepository.save(any(Worker.class))).thenAnswer(i -> i.getArgument(0));

        var enabled = service.enableWorker(7L);

        assertEquals(WorkerStatus.ACTIVE, enabled.getStatus());
        assertFalse(enabled.isDraining());
    }
}

package com.samruddhi.scheduler.service;

import com.samruddhi.scheduler.dto.CreateWorkerRequest;
import com.samruddhi.scheduler.dto.WorkerResponse;
import com.samruddhi.scheduler.entity.Worker;
import com.samruddhi.scheduler.entity.WorkerStatus;
import com.samruddhi.scheduler.exception.ResourceNotFoundException;
import com.samruddhi.scheduler.repository.WorkerRepository;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
public class WorkerService {

    private final WorkerRepository workerRepository;


    public WorkerService(WorkerRepository workerRepository) {
        this.workerRepository = workerRepository;
    }


    public WorkerResponse registerWorker(CreateWorkerRequest request) {


        Worker worker = Worker.builder()
                .workerName(request.getWorkerName())
                .host(request.getHost())
                .port(request.getPort())
                .status(WorkerStatus.ACTIVE)
                .build();


        Worker savedWorker = workerRepository.save(worker);


        return mapToResponse(savedWorker);
    }


    public List<WorkerResponse> getAllWorkers() {

        return workerRepository.findAll()
                .stream()
                .map(this::mapToResponse)
                .toList();
    }


    public WorkerResponse getWorkerById(Long id) {

        Worker worker = workerRepository.findById(id)
                .orElseThrow(() ->
                        new ResourceNotFoundException(
                                "Worker not found with id " + id
                        )
                );

        return mapToResponse(worker);
    }


    private WorkerResponse mapToResponse(Worker worker) {

        return WorkerResponse.builder()
                .id(worker.getId())
                .workerName(worker.getWorkerName())
                .host(worker.getHost())
                .port(worker.getPort())
                .status(worker.getStatus())
                .lastHeartbeat(worker.getLastHeartbeat())
                .createdAt(worker.getCreatedAt())
                .updatedAt(worker.getUpdatedAt())
                .build();
    }
}
# Distributed Job Scheduler

> **Current status (2026-12-25, Feature 12 complete):** durable run/attempt model,
> claim/lease protocol, persistent retries, run ops APIs, metrics, and
> Docker-based deployment pipeline are fully implemented. Feature 12 is the
> final roadmap feature — no Feature 13 will be created.

> **Deployment readiness**: The project is production-ready with documented
> caveats. See `documentation/DEPLOYMENT_READINESS_REPORT.md` for the complete
> readiness assessment, or `documentation/PRODUCTION_DEPLOYMENT.md` for startup
> instructions and `documentation/DOCKER_ARCHITECTURE.md` for the component
> diagram.

> **Verification (this environment)**: Frontend `npm test -- --run` passes 16 files /
> 71 tests, `npm run build` passes, and `npm run lint` reports warnings only (0
> errors). Backend compile and focused tests pass. Docker image builds verified
> (frontend 721KB gzipped, backend with non-root user). Flyway V1-V17 applied.
> Docker Compose 5-service stack all UP and healthy (postgres, scheduler, 2
> workers, nginx). Worker allowlist updated (`scheduler` default, `httpbin.org`
> only for development API job execution). `REQUIRE_STRONG_SECRETS` enforcement
> via `StartupSecretsCheck`. Frontend-to-backend connectivity (`/api` proxy to
> `:8080`) confirmed working.

> A React + TypeScript operations console — **FlowOps**, a dark-first live
> observability UI (`frontend/`, 19 pages including signup, users, audit log and
> Failures) with KPI tiles, dependency-free SVG charts, run/attempt timelines,
> grouped navigation, a Ctrl+K command palette, and a light theme. It talks to
> the scheduler via `GET /monitoring/summary`, `GET /runs/attempts`,
> `GET /runs/failures/summary`, `GET /audit`, and the run/worker APIs. Default
> runtime is `dispatch.mode=durable` (set `DISPATCH_MODE=legacy` to fall back;
> see `documentation/production-readiness.md`). Start with
> `documentation/PRODUCTION_DEPLOYMENT.md` (production startup) →
> `documentation/DOCKER_ARCHITECTURE.md` (component diagram) →
> `documentation/ENVIRONMENT_CONFIGURATION.md` (environment variables) →
> `documentation/CI_CD.md` (CI/CD pipeline) → `documentation/FEATURE_12_IMPLEMENTATION_REPORT.md`
> (feature reference).

> **Run it**: `cp .env.example .env` (set real secrets, never commit .env) →
> `docker compose up -d --build` → dashboard at `http://127.0.0.1:8080`,
> scheduler API at `http://127.0.0.1:8080/api/...`. Local dev: `./mvnw test`
> (backend), `cd frontend && npm install && npm run dev` (UI at :5173, proxied
> to :8080).

> **Start here**: `documentation/PRODUCTION_DEPLOYMENT.md` (deployment guide) →
> `documentation/DOCKER_ARCHITECTURE.md` (architecture diagram) →
> `documentation/ENVIRONMENT_CONFIGURATION.md` (env vars) →
> `documentation/CI_CD.md` (CI/CD pipeline) →
> `documentation/DEPLOYMENT_READINESS_REPORT.md` (readiness assessment).

A backend system for scheduling, executing, monitoring, and retrying jobs across distributed worker nodes.

The project is built using **Java + Spring Boot + Spring Data JPA + REST APIs** and follows a scheduler-worker architecture.

The main objective is to understand and implement the core concepts behind a distributed job scheduling system:

* Job scheduling
* Worker registration
* Worker health/heartbeat
* Job execution
* Scheduler-to-worker communication
* Execution tracking
* Retry handling
* Failure handling
* Execution history
* Job lifecycle management

---

# 1. Project Overview

A job scheduler is responsible for determining **when a job should run** and **where it should run**.

Instead of executing the job directly inside the scheduler application, this project separates the responsibilities between:

* **Scheduler**
* **Worker**
* **Job Executor**

The scheduler determines when a job should execute and selects a worker.

The worker receives the execution request and actually executes the job.

This separation makes the architecture suitable for extending into a distributed system with multiple workers.

### High-Level Architecture

                         ┌──────────────────────┐
                         │       Client         │
                         │   REST API / User    │
                         └──────────┬───────────┘
                                    │
                                    ▼
                         ┌──────────────────────┐
                         │      Scheduler       │
                         │    Spring Boot App   │
                         │                      │
                         │  Job Management      │
                         │  Scheduling           │
                         │  Worker Management    │
                         │  Execution Tracking   │
                         │  Retry Handling       │
                         └──────────┬───────────┘
                                    │
                         HTTP request│
                                    ▼
                         ┌──────────────────────┐
                         │       Worker         │
                         │    Spring Boot App   │
                         │                      │
                         │ Worker Controller    │
                         │ Worker Service       │
                         │ Executor Factory     │
                         └──────────┬───────────┘
                                    │
                                    ▼
                         ┌──────────────────────┐
                         │    Job Executor      │
                         │                      │
                         │ API Executor         │
                         │ Script Executor      │
                         │ Database Executor    │
                         │ etc.                 │
                         └──────────────────────┘


The scheduler and worker communicate through HTTP.

---

# 2. Main Components

The project can be divided into the following logical components.

Job Management
      │
      ▼
Scheduling
      │
      ▼
Execution Orchestration
      │
      ▼
Worker Communication
      │
      ▼
Worker Execution
      │
      ▼
Execution Result
      │
      ├──────────────► COMPLETED
      │
      └──────────────► RETRY
                            │
                            ├── Retry available
                            │
                            └── Max retries reached
                                      │
                                      ▼
                                    FAILED


---

# 3. Technology Stack

## Backend

* Java
* Spring Boot
* Spring MVC
* Spring Data JPA
* Hibernate
* REST APIs
* Maven

## Database

The project uses a relational database through JPA/Hibernate.

Main entities include:

* `Job`
* `JobExecution`
* `Worker`

## Logging

SLF4J is used for application logging.

## Scheduling

Spring's scheduling infrastructure is enabled using:

java
@EnableScheduling


---

# 4. Application Entry Point

The main application class is:

java
@SpringBootApplication
@EnableScheduling
public class DistributedJobSchedulerApplication {

    public static void main(String[] args) {
        SpringApplication.run(
                DistributedJobSchedulerApplication.class,
                args
        );
    }
}


`@SpringBootApplication` enables Spring Boot auto-configuration and component scanning.

`@EnableScheduling` enables scheduled task execution.

---

# 5. Job

A `Job` represents a task that needs to be executed according to a schedule.

Important fields include:

id
name
description
type
scheduleType   (CRON | INTERVAL | ONCE)
scheduleExpression   (cron; NULL for INTERVAL/ONCE)
intervalValue / intervalUnit   (INTERVAL only: value > 0, SECONDS|MINUTES|HOURS|DAYS)
runAt   (UTC instant; ONCE only)
lastSlotAt / nextRunAt   (UTC cursor + next fire time for recurring jobs)
status
maxRetries
retryDelaySeconds
createdAt
updatedAt
lastExecutedAt


### Important fields

### `scheduleType` / `scheduleExpression` / `runAt`

`scheduleType=CRON` (the default for existing rows) uses a 6-field Spring cron
expression, e.g. `0 */5 * * * *` (every five minutes).

`scheduleType=INTERVAL` is a fixed-rate recurring job: supply a positive integer
`intervalValue` and `intervalUnit` (`SECONDS`, `MINUTES`, `HOURS`, `DAYS`;
total at most 10 years). Slots advance by elapsed UTC duration from the previous
scheduled slot, not from execution completion; occurrence keys are
`interval:<zone>:<utc timestamp>`.

`scheduleType=ONCE` is a one-time/delayed job: supply exactly one of `runAt`
(absolute ISO-8601 UTC instant) or `delay` (seconds). The single run is
persisted in the same transaction as the job with `occurrenceKey=once`, so it
survives restarts. Supplying both, a past `runAt`, or cross-type fields is
rejected with 400. A ONCE job cannot be rescheduled; create a new job instead.

Example:
```json
{"name":"poll","type":"API","status":"ACTIVE","scheduleType":"INTERVAL","intervalValue":15,"intervalUnit":"MINUTES","timezone":"America/New_York"}
```

### `type`

Defines what kind of job needs to be executed.

Examples include:

API
SCRIPT
DATABASE


### `status`

Controls whether a job is active or paused.

Typical values:

ACTIVE
PAUSED


### `maxRetries`

Defines how many retries are allowed after an initial failure.

Example:

maxRetries = 3


means:

Initial attempt
    +
3 retries
    =
up to 4 execution attempts


### `retryDelaySeconds`

Stores the configured retry delay.

The field is already part of the job model and is intended for delayed retry behavior.

---

# 6. Worker

A `Worker` represents a machine/process capable of executing jobs.

Important worker information includes:

id
workerName
host
port
status
lastHeartbeat
createdAt
updatedAt


Example:

worker-1
localhost
8081
ACTIVE


The scheduler uses the worker's host and port to communicate with it.

---

# 7. Worker Registration

Workers can register themselves with the scheduler.

Example:

POST /workers


The worker registration contains information such as:

json
{
  "workerName": "worker-1",
  "host": "localhost",
  "port": 8081
}


The scheduler stores or updates the worker information.

If the same worker is registered again, the existing worker can be updated rather than creating unnecessary duplicates.

---

# 8. Worker Heartbeat

Workers periodically send heartbeat information to the scheduler.

The scheduler stores:

lastHeartbeat


This provides the foundation for worker health monitoring.

The worker status can be used by the scheduler to determine whether a worker is currently available.

---

# 9. Job Execution

A `JobExecution` represents one execution lifecycle of a scheduled job.

Important fields include:

id
job
worker
status
startTime
endTime
attemptNumber
retryCount
errorMessage
createdAt


The execution status represents the current state.

Typical states are:

RUNNING
COMPLETED
FAILED


---

# 10. Execution Lifecycle

The normal successful lifecycle is:

Job scheduled
      │
      ▼
Execution created
      │
      ▼
RUNNING
      │
      ▼
Worker receives request
      │
      ▼
Executor executes job
      │
      ▼
Success
      │
      ▼
COMPLETED


Failure lifecycle:

Job scheduled
      │
      ▼
Execution created
      │
      ▼
RUNNING
      │
      ▼
Worker executes job
      │
      ▼
Failure
      │
      ▼
RetryService
      │
      ├── Retry allowed
      │       │
      │       ▼
      │   Next attempt
      │       │
      │       └──────────────┐
      │                      │
      │                      ▼
      │                   RUNNING
      │
      └── Retry not allowed
              │
              ▼
            FAILED


---

# 11. Execution Attempt vs Retry Count

This is an important interview concept.

The project distinguishes between:

### Attempt Number

Represents the current execution attempt.

Initial execution = attempt 1
First retry       = attempt 2
Second retry      = attempt 3
Third retry       = attempt 4


### Retry Count

Represents the number of retries already performed.

Initial execution = retry 0
First retry       = retry 1
Second retry      = retry 2
Third retry       = retry 3


Therefore:

attemptNumber = retryCount + 1


Example:

Attempt 1 → retry 0
Attempt 2 → retry 1
Attempt 3 → retry 2
Attempt 4 → retry 3


This distinction is useful when explaining execution history and retry behavior.

---

# 12. Retry Mechanism

The retry mechanism is implemented using:

RetryService
JobExecutionService
JobExecutionOrchestrator
JobExecution


The main decision is made by:

java
retryService.canRetry(job, execution)


The logic is conceptually:

currentRetry < maxRetries


For example:

maxRetries = 3
then:

retryCount = 0 → retry allowed
retryCount = 1 → retry allowed
retryCount = 2 → retry allowed
retryCount = 3 → retry NOT allowed


---

# 13. Retry Flow

The `JobExecutionOrchestrator` is responsible for coordinating execution and failure handling.

Simplified flow:

execute()
   │
   ▼
createExecution()
   │
   ▼
executeWithRetry()
   │
   ▼
workerClient.executeJob()
   │
   ├── success
   │      │
   │      ▼
   │   COMPLETED
   │
   └── failure
          │
          ▼
     handleFailure()
          │
          ▼
     canRetry()?
       /       \
     yes        no
      │          │
      ▼          ▼
next attempt   FAILED
      │
      ▼
RUNNING
      │
      ▼
executeWithRetry()


---

# 14. `JobExecutionOrchestrator`

This is one of the most important services in the project.

Its responsibility is to coordinate the entire execution lifecycle.

It:

1. Receives the job and worker.
2. Creates an execution record.
3. Builds the worker execution request.
4. Sends the request to the worker.
5. Checks the worker response.
6. Marks successful executions as `COMPLETED`.
7. Handles failures.
8. Checks retry availability.
9. Moves execution to the next attempt.
10. Marks the execution as `FAILED` when retries are exhausted.

---

# 15. Worker Communication

The scheduler communicates with workers through HTTP.

The scheduler sends:

WorkerJobExecutionRequest


which contains information such as:

jobId
executionId


The worker responds with:

WorkerJobExecutionResponse


containing:

success
message


---

# 16. Worker Controller

The worker exposes:

POST /worker/executions


The controller receives:

java
WorkerJobExecutionRequest


and delegates execution to:

WorkerExecutionService


Conceptually:

Scheduler
    │
    │ HTTP POST
    ▼
WorkerExecutionController
    │
    ▼
WorkerExecutionService
    │
    ▼
JobExecutorFactory
    │
    ▼
JobExecutor


---

# 17. Worker Execution Service

`WorkerExecutionService` performs the actual worker-side execution flow.

It:

1. Receives the execution request.
2. Loads the job.
3. Determines the job type.
4. Gets the appropriate executor.
5. Executes the job.
6. Returns success/failure to the scheduler.

Successful execution:

executor.execute(job)
        │
        ▼
success = true


Failure:

executor.execute(job)
        │
        ▼
Exception
        │
        ▼
success = false
message = error


The worker catches execution exceptions and returns a failure response rather than allowing the scheduler to interpret the HTTP request itself as successful.

---

# 18. Job Executor Architecture

The project uses a `JobExecutor` abstraction.

Conceptually:

java
public interface JobExecutor {

    void execute(Job job);
}


Different job types can have different executor implementations.

For example:

JobExecutor
    │
    ├── ApiJobExecutor
    │
    ├── ScriptJobExecutor
    │
    └── DatabaseJobExecutor


The `JobExecutorFactory` selects the correct executor based on the job type.

This follows the strategy/factory style of design.

---

# 19. Why Use Job Executors?

Without an executor abstraction, the worker service could become:

java
if (jobType == API) {
    ...
} else if (jobType == SCRIPT) {
    ...
} else if (jobType == DATABASE) {
    ...
}


That becomes difficult to maintain.

Instead:

Job Type
   │
   ▼
JobExecutorFactory
   │
   ├── API     → ApiJobExecutor
   ├── SCRIPT  → ScriptJobExecutor
   └── DATABASE→ DatabaseJobExecutor


This makes adding a new job type easier.

---

# 20. Execution Database Design

The main execution table is:

job_execution


It stores the history of executions.

Conceptually:

Job
 │
 │ 1
 │
 └───────────*
             │
             ▼
       JobExecution
             │
             │ *
             │
             ▼
          Worker


A job can have many execution records.

A worker can execute many jobs.

Each execution can reference the worker that handled it.

---

# 21. Why Store Execution History?

Execution history provides visibility into:

* Whether a job executed
* When it started
* When it ended
* Whether it succeeded
* Whether it failed
* Which worker executed it
* How many retries occurred
* What error occurred

Example:

Execution ID: 678
Job ID: 6
Worker ID: 1
Status: FAILED
Retry Count: 3
Error: Intentional test failure


This makes the scheduler observable and debuggable.

---

# 22. Execution APIs

The project provides execution history APIs.

### Get execution by ID

GET /executions/{id}


Example:

GET /executions/678


Returns the execution details.

### Get execution history for a job

GET /executions/job/{jobId}


Example:

GET /executions/job/6


Returns all executions associated with the job.

---

# 23. Job APIs

The project supports job management through REST APIs.

### Get all jobs

GET /jobs


### Get job

GET /jobs/{id}


### Create job

POST /jobs


### Update job

PUT /jobs/{id}


### Delete job

DELETE /jobs/{id}


### Pause job

PATCH /jobs/{id}/pause


### Resume job

PATCH /jobs/{id}/resume


---

# 24. Worker APIs

Worker management includes:

### Get all workers

GET /workers


### Get worker

GET /workers/{id}


### Register worker

POST /workers


The worker information includes:

workerName
host
port


---

# 25. API Response Format

The application uses a common API response structure.

Conceptually:

json
{
  "success": true,
  "message": "Job fetched successfully",
  "data": {},
  "timestamp": "2026-08-10T12:16:27"
}


This provides a consistent response format across APIs.

---

# 26. Job Status

A job can be controlled using its status.

ACTIVE
PAUSED


### ACTIVE

The scheduler is allowed to execute the job according to its schedule.

### PAUSED

The scheduler should not execute the job.

This allows users to temporarily stop a scheduled job without deleting it.

---

# 27. Worker Status

Workers maintain a status representing availability.

Example:

ACTIVE


The worker also maintains:

lastHeartbeat


This provides the basis for determining worker health.

---

# 28. Scheduling

Scheduling is enabled through:

java
@EnableScheduling


Jobs are recurring (`scheduleType=CRON`, with a cron expression such as
`0 */5 * * * *`), fixed-rate recurring (`scheduleType=INTERVAL`), or
single-shot (`scheduleType=ONCE`, with `runAt`/`delay`). The scheduler selects
due `ACTIVE` recurring candidates (`next_run_at` due or unset), materializes
each due occurrence through the cursor + `UNIQUE(job_id, occurrence_key)`
guard, and applies bounded misfire policies (`SKIP`, `LATEST_ONLY`/`RUN_ONCE`,
`CATCH_UP`). ONCE jobs already have their durable run queued and are dispatched
when `next_attempt_at` is due.

See `documentation/scheduling.md` for cron/DST handling, interval semantics, misfire
policies, cursor mechanics, and one-time scheduling details.

---

# 29. Complete Execution Flow

A complete successful execution can be described as:

1. Scheduler detects that a job is due
                │
                ▼
2. Scheduler selects a worker
                │
                ▼
3. JobExecution record is created
                │
                ▼
4. Status = RUNNING
                │
                ▼
5. Scheduler creates WorkerJobExecutionRequest
                │
                ▼
6. HTTP request sent to worker
                │
                ▼
7. WorkerExecutionController receives request
                │
                ▼
8. WorkerExecutionService loads the job
                │
                ▼
9. JobExecutorFactory selects executor
                │
                ▼
10. Executor executes the job
                │
                ▼
11. Worker returns success=true
                │
                ▼
12. Scheduler marks execution COMPLETED
                │
                ▼
13. Job.lastExecutedAt is updated


---

# 30. Complete Failure Flow

1. Scheduler starts execution
                │
                ▼
2. Worker receives request
                │
                ▼
3. Executor fails
                │
                ▼
4. Worker returns success=false
                │
                ▼
5. Scheduler detects failure
                │
                ▼
6. handleFailure()
                │
                ▼
7. RetryService.canRetry()
                │
          ┌─────┴─────┐
          │           │
        YES           NO
          │           │
          ▼           ▼
   moveToNextAttempt  FAILED
          │
          ▼
       RUNNING
          │
          ▼
   Execute again


---

# 31. Retry Example

Suppose:

maxRetries = 3


The lifecycle is:

Attempt 1
Retry Count = 0
       │
       ▼
   FAILURE
       │
       ▼
Attempt 2
Retry Count = 1
       │
       ▼
   FAILURE
       │
       ▼
Attempt 3
Retry Count = 2
       │
       ▼
   FAILURE
       │
       ▼
Attempt 4
Retry Count = 3
       │
       ▼
   FAILURE
       │
       ▼
FAILED


If any attempt succeeds:

Attempt N
   │
   ▼
SUCCESS
   │
   ▼
COMPLETED


---

# 32. Important Design Decision: Same Execution Row

The current implementation intentionally keeps retry attempts within the same `JobExecution` record.

Instead of:

Execution 100 → Attempt 1
Execution 101 → Attempt 2
Execution 102 → Attempt 3


the system maintains:

Execution 100
    attemptNumber
    retryCount
    status


and updates the same execution record.

For example:

Execution ID = 100

Attempt 1 / Retry 0
        ↓
Attempt 2 / Retry 1
        ↓
Attempt 3 / Retry 2
        ↓
Attempt 4 / Retry 3
        ↓
FAILED


This keeps the initial implementation simple.

A future design could introduce a separate execution-attempt table if detailed per-attempt history is required.

---

# 33. Transaction Management

`JobExecutionService` uses Spring transactions for state-changing operations.

Examples:

java
@Transactional
public void markExecutionCompleted(...)


java
@Transactional
public void markExecutionFailed(...)


java
@Transactional
public JobExecutionResponse moveToNextAttempt(...)


This ensures execution state changes are handled as database transactions.

---

# 34. Error Handling

Worker execution failures are caught inside:

WorkerExecutionService


The worker converts exceptions into:

success = false
message = exception message


The scheduler receives this response and converts it into the retry/failure flow.

This creates a clear boundary:

Worker
   │
   │ success=false
   ▼
Scheduler
   │
   ▼
RetryService


---

# 35. Separation of Responsibilities

One of the most important architectural aspects of the project is separation of concerns.

### Job

Stores job configuration.

### Scheduler

Determines when jobs should run.

### JobExecutionOrchestrator

Coordinates execution.

### WorkerClient

Handles scheduler-to-worker communication.

### WorkerExecutionController

Receives execution requests.

### WorkerExecutionService

Coordinates worker-side execution.

### JobExecutorFactory

Selects the correct executor.

### JobExecutor

Performs the actual work.

### RetryService

Determines whether another attempt is allowed.

### JobExecutionService

Manages execution persistence and state changes.

---

# 36. Why This Architecture?

The main reason for separating scheduler and worker is scalability.

Instead of:

Scheduler
   │
   └── Execute everything itself


we have:

                    Scheduler
                        │
             ┌──────────┼──────────┐
             ▼          ▼          ▼
          Worker 1   Worker 2   Worker 3
             │          │          │
             ▼          ▼          ▼
          Execute    Execute    Execute


This allows additional workers to be introduced later.

---

# 37. Current Project Status

The project can be considered a **functional MVP of a distributed job scheduler**.

Implemented functionality includes:

* Job CRUD
* Job pause/resume
* Cron-based scheduling
* Worker registration
* Worker heartbeat
* Worker status
* Scheduler-to-worker HTTP communication
* Job execution
* Executor abstraction
* Execution persistence
* Execution history
* Execution status tracking
* Retry handling
* Retry count tracking
* Attempt tracking
* Maximum retry handling
* Successful completion
* Permanent failure handling
* REST APIs
* Error propagation from worker to scheduler

---

# 38. Testing Performed

The system has been manually tested through REST calls and actual scheduled executions.

Examples of verified functionality include:

GET /jobs
GET /jobs/{id}

POST /jobs
PUT /jobs/{id}

PATCH /jobs/{id}/pause
PATCH /jobs/{id}/resume

DELETE /jobs/{id}

GET /executions/job/{jobId}
GET /executions/{id}

GET /workers
GET /workers/{id}

POST /workers


Execution records were also verified in the database.

Successful execution example:

status = COMPLETED
retryCount = 0


Failure example:

status = FAILED
retryCount = 3
errorMessage = Intentional test failure


This confirms that the worker failure response reaches the scheduler and enters the retry/final-failure flow.

---

# 39. Example Test Scenario

A useful end-to-end test is:

### Configuration

Job:
    name = Fetch Orders
    type = API
    status = ACTIVE
    maxRetries = 3


### Force worker execution to fail

The executor intentionally throws an exception.

### Expected behavior

Attempt 1
   ↓
FAIL
   ↓
Retry 1
   ↓
FAIL
   ↓
Retry 2
   ↓
FAIL
   ↓
Retry 3
   ↓
FAIL
   ↓
FAILED


Expected database state:

status = FAILED
retryCount = 3
errorMessage = Intentional test failure


---

# 40. Current Limitations

The current implementation is a functional MVP rather than a production-grade distributed scheduler.

The following features are intentionally left for future enhancement:

### Retry delay

The `retryDelaySeconds` configuration exists, but retry execution is currently performed directly rather than through persistent delayed retry scheduling.

### Worker failover

The scheduler currently has the foundation for workers but does not yet implement sophisticated automatic failover across multiple workers.

### Strong distributed coordination

The system does not yet implement distributed locking/job claiming for multiple scheduler instances.

### Idempotency

Duplicate execution protection is not yet fully implemented.

### Advanced concurrency control

There is no complete distributed concurrency-control mechanism yet.

### Advanced execution history

Pagination and advanced filtering can be added later.

---

# 41. Future Architecture

A production-grade version could evolve into:

                         ┌───────────────┐
                         │ API / Client  │
                         └───────┬───────┘
                                 │
                                 ▼
                 ┌──────────────────────────┐
                 │      Scheduler Cluster    │
                 │                          │
                 │ Scheduler 1              │
                 │ Scheduler 2              │
                 │ Scheduler 3              │
                 └────────────┬─────────────┘
                              │
                       Distributed Lock
                              │
                              ▼
                    ┌───────────────────┐
                    │ Execution Queue   │
                    │ / Retry Queue     │
                    └─────────┬─────────┘
                              │
             ┌────────────────┼────────────────┐
             ▼                ▼                ▼
         Worker 1         Worker 2         Worker 3
             │                │                │
             ▼                ▼                ▼
          Executor         Executor         Executor


---

# 42. Future Enhancements

The next major improvements can be implemented in this order:

## 1. Persistent Retry Delay

Use:

retryDelaySeconds


to schedule the next retry instead of retrying immediately.

A future model could store:

nextRetryAt


so retries survive application restarts.

---

## 2. Worker Health Detection

Use heartbeat information to detect dead workers.

Example:

Worker heartbeat timeout
        │
        ▼
Worker = INACTIVE


The scheduler should then avoid assigning new jobs to that worker.

---

## 3. Worker Failover

If:

Worker 1 = unavailable
Worker 2 = ACTIVE


the scheduler should select Worker 2.

---

## 4. Concurrency Control

Prevent multiple instances of the same job from running simultaneously when the job configuration does not allow overlapping executions.

---

## 5. Distributed Scheduler Coordination

When multiple scheduler instances run:

Scheduler 1
Scheduler 2
Scheduler 3


only one should claim a particular scheduled execution.

This can be implemented using distributed locking or database-based job claiming.

---

## 6. Idempotency

Protect against duplicate requests.

For example:

Scheduler sends request
        │
        ▼
Worker executes
        │
        ▼
Network failure
        │
        ▼
Scheduler does not know result
        │
        ▼
Scheduler retries request


Without idempotency, the job might execute twice.

A future system can use an execution ID/idempotency key to prevent this.

---

## 7. Better Execution History

Add:

pagination
filtering
sorting
date range
status filtering
worker filtering


---

## 8. Manual Execution

A future API could support:


POST /jobs/{id}/execute


to manually trigger a job outside its normal schedule.

---

## 9. Metrics and Observability

Useful metrics include:

total jobs
successful executions
failed executions
retry count
average execution duration
worker availability
worker failures


---

## 10. Automated Tests

Add:


Unit tests
Integration tests
Controller tests
Retry tests
Worker communication tests
Failure tests
Concurrency tests
Failover tests

<!--
---

# 43. Important Interview Questions

## What problem does this project solve?

It provides a system for scheduling jobs and distributing their execution to worker nodes while tracking execution status and handling failures through retries.

---

## Why separate scheduler and worker?

The scheduler is responsible for orchestration, while workers are responsible for actual execution.

This allows execution capacity to scale horizontally by adding more workers.

---

## What happens when a job fails?

The worker returns:


success = false


The scheduler catches the failure and calls the failure handler.

The retry service determines whether another retry is allowed.

If yes, the execution is moved to the next attempt.

If no, the execution is marked `FAILED`.

---

## What is the difference between retry count and attempt number?

`retryCount` tells how many retries have already occurred.

`attemptNumber` tells which execution attempt is currently running.

Therefore:

attemptNumber = retryCount + 1

---

## Why is the initial retry count zero?

Because the first execution is not a retry.

Attempt 1 = retry 0


Only after the first failure does:


retryCount = 1


---

## What happens if maxRetries is 3?

There can be four total attempts:

Attempt 1
Attempt 2
Attempt 3
Attempt 4


because three retries are allowed after the initial attempt.

---

## Why does the worker return success=false instead of throwing the exception to the scheduler?

Because the scheduler communicates with the worker over HTTP.

The worker needs to convert local execution failures into a structured response that the scheduler can understand.

---

## What is the role of JobExecutorFactory?

It selects the appropriate executor based on the job type.

For example:

API    → ApiJobExecutor
SCRIPT → ScriptJobExecutor


This keeps the worker service independent of individual execution implementations.

---

## Why store JobExecution separately from Job?

A job represents configuration.

An execution represents one actual run.

One job can execute many times:

Job 6
  │
  ├── Execution 100
  ├── Execution 101
  ├── Execution 102
  └── Execution 103


Therefore execution history should be stored separately.

---

## Why do we need workers?

Workers provide execution capacity.

The scheduler decides:

when


and the worker performs:

what


---

## What happens if a worker crashes?

The current implementation has worker heartbeat information and worker status, providing the foundation for detecting worker health.

A more advanced implementation would automatically mark the worker inactive and fail over to another worker.

---

## Is this fully production-ready?

No.

It is a functional distributed scheduler MVP.

Production hardening would require stronger:

distributed locking
idempotency
concurrency control
persistent retry scheduling
worker failover
observability
automated testing
security


---

# 44. Design Principles Demonstrated

This project demonstrates several backend engineering concepts:

### Separation of concerns

Each service has a focused responsibility.

### Dependency injection

Spring injects required services and repositories.

### Layered architecture

Controller
   ↓
Service
   ↓
Repository
   ↓
Database


### Strategy/Factory pattern

Job execution is delegated to type-specific executors.

### State management

Execution status changes throughout the lifecycle.

### Failure handling

Worker failures propagate to the scheduler.

### Retry mechanism

Failures can result in controlled retry attempts.

### REST API design

Resources are exposed through HTTP endpoints.

### Distributed architecture

Scheduling and execution are separated into scheduler and worker responsibilities.

---

# 45. Project Completion Status

## Core MVP

**COMPLETE**

Job Management             
Scheduling                 
Worker Management          
Heartbeat                 
Worker Communication       
Job Execution              
Execution Tracking         
Execution History         
Retry Mechanism            
Failure Handling           
REST APIs                  


## Advanced Distributed Features

**Future Enhancements**

Persistent Retry Delay     
Worker Failover            
Distributed Locking        
Advanced Idempotency       
Advanced Concurrency       
Execution Pagination       
Metrics/Observability      
Automated Test Suite       
Production Hardening       


---

# 46. Final Project Summary

This project implements a functional distributed job scheduling system using Spring Boot.

The scheduler manages job definitions and determines when jobs should execute.

Workers register with the scheduler and expose an HTTP endpoint for receiving execution requests.

When a scheduled job becomes due, the scheduler creates a `JobExecution`, selects a worker, and sends the execution request.

The worker selects the appropriate `JobExecutor`, executes the job, and returns a structured success or failure response.

Successful executions are marked:

COMPLETED


Failed executions enter the retry mechanism.

The retry mechanism tracks:

attemptNumber
retryCount
maxRetries


and retries failed executions until the configured retry limit is reached.

Once retries are exhausted, the execution is marked:

FAILED


Execution history is persisted and exposed through REST APIs, allowing users to inspect previous job executions.

The resulting architecture provides a solid foundation for extending the application into a fully production-grade distributed scheduler with persistent retries, worker failover, distributed locking, idempotency, concurrency control, metrics, and automated testing.

---

# 47. One-Minute Interview Explanation

> "I built a distributed job scheduler using Spring Boot where scheduling and execution are separated between a scheduler and worker process. Jobs contain their schedule, type, status, and retry configuration. The scheduler detects when a job is due, creates an execution record, selects a worker, and communicates with it over HTTP. The worker receives the execution request, selects the appropriate executor using a factory, and executes the job. The result is returned to the scheduler, which marks the execution as completed or enters the retry flow if execution fails. I track both attempt number and retry count and persist execution history in the database. I also implemented worker registration and heartbeat tracking. The current version is a functional MVP, while distributed locking, persistent delayed retries, worker failover, idempotency, and advanced concurrency are identified as future production-hardening features."

---


# 48. Repository Structure

A simplified structure is:

src/
└── main/
    └── java/
        └── com.samruddhi.scheduler/
            │
            ├── controller/
            │   ├── JobController
            │   ├── JobExecutionController
            │   ├── WorkerController
            │   └── WorkerExecutionController
            │
            ├── service/
            │   ├── JobService
            │   ├── JobExecutionService
            │   ├── JobExecutionOrchestrator
            │   ├── RetryService
            │   ├── WorkerService
            │   ├── WorkerExecutionService
            │   └── JobExecutorFactory
            │
            ├── client/
            │   └── WorkerClient
            │
            ├── entity/
            │   ├── Job
            │   ├── JobExecution
            │   ├── Worker
            │   ├── JobStatus
            │   ├── ExecutionStatus
            │   └── JobType
            │
            ├── repository/
            │   ├── JobRepository
            │   ├── JobExecutionRepository
            │   └── WorkerRepository
            │
            ├── dto/
            │   ├── JobExecutionResponse
            │   ├── WorkerJobExecutionRequest
            │   ├── WorkerJobExecutionResponse
            │   └── ApiResponse
            │
            ├── worker/
            │   ├── JobExecutor
            │   ├── ApiJobExecutor
            │   └── ScriptJobExecutor
            │
            └── exception/
                └── ResourceNotFoundException


The exact package contents may evolve as additional features are added.










improve ments




Yes — now that I can see the actual design, I can give you a much more honest assessment.

My overall verdict

Your project is a good scheduler MVP, but I would not yet call the current architecture a truly distributed job scheduler.

The important thing is: you haven't built it "wrong." You've built a solid first version, and you've already identified most of the missing distributed-system pieces yourself.

I'd classify it like this:

Area	Assessment
Spring Boot architecture	🟢 Good
Separation of concerns	🟢 Good
Job/Execution/Worker model	🟢 Good
Retry abstraction	🟢 Good
Executor Factory	🟢 Good
REST API design	🟢 Good
Execution history	🟢 Good
Worker heartbeat	🟡 Foundation only
Multiple workers	🟡 Supported conceptually
Multiple schedulers	🔴 Not safe yet
Duplicate job prevention	🔴 Missing
Worker crash recovery	🔴 Missing
Persistent retry	🔴 Missing
Distributed coordination	🔴 Missing
Exactly/at-least-once semantics	🔴 Not defined

So if you told me:

"I built a Spring Boot based distributed job scheduler MVP."

I'd agree.

If you told me:

"I built a production-grade distributed job scheduler."

I'd challenge that.

And that's actually a good position for an interview, because you can explain exactly where the MVP ends and how you would evolve it.

The biggest issue in your current design

This is the part I'd fix first.

You currently have something conceptually like:

                Scheduler
                    │
                    │ detects due job
                    ▼
              select Worker
                    │
                    ▼
            create JobExecution
                    │
                    ▼
            HTTP → Worker


The problem is:

What happens if two scheduler instances detect the same job at the same time?

Imagine:

             PostgreSQL
                 │
              Job #10
            next run = NOW
                 │
          ┌──────┴──────┐
          │             │
          ▼             ▼
     Scheduler A    Scheduler B
          │             │
          │ SELECT      │ SELECT
          │             │
          └──────┬──────┘
                 │
          both see Job #10
                 │
          ┌──────┴──────┐
          ▼             ▼
       Execute        Execute
          │             │
          └──────┬──────┘
                 ▼
             TWO RUNS


That is the fundamental distributed-scheduler problem.

Your architecture currently has multiple workers, but it doesn't yet have the mechanism that makes multiple schedulers safe.

PostgreSQL is actually a great solution here

Since you're already using PostgreSQL, I would not immediately introduce Redis/Kafka just to make the project look distributed.

You can use PostgreSQL for job claiming.

For example, conceptually:

SELECT id
FROM jobs
WHERE status = 'ACTIVE'
  AND next_run_at <= NOW()
ORDER BY next_run_at
FOR UPDATE SKIP LOCKED
LIMIT 100;


Then:

Scheduler A                    Scheduler B
     │                              │
     │ claim Job 1                 │
     │                              │
     ▼                              ▼
  Job 1 locked                  Job 1 skipped
     │                          Job 2 available
     ▼                              │
 Job 1 → CLAIMED                    ▼
                                Job 2 → CLAIMED


Now you can have:

Scheduler 1 ─┐
Scheduler 2 ─┼── PostgreSQL
Scheduler 3 ─┘


and they can safely compete for jobs.

That would be a major upgrade to your architecture.

I'd change your Job model

Right now you have:

Job
-----
id
name
description
type
scheduleExpression
status
maxRetries
retryDelaySeconds
createdAt
updatedAt
lastExecutedAt


I'd add something like:

nextRunAt


and potentially:

lastRunAt


So instead of every scheduler essentially asking:

"Does this cron expression say the job should run now?"

you maintain:

Job
--------------------------
id
schedule_expression
next_run_at
status


Then your scheduler's job becomes much simpler:

Find jobs where:

status = ACTIVE
AND
next_run_at <= NOW()


Claim them.

Execute them.

Calculate the next next_run_at.

Your biggest conceptual improvement: separate "job" from "execution"

You've already done this part correctly.

This is good:

Job
 │
 ├── Execution 1
 ├── Execution 2
 ├── Execution 3
 └── Execution 4


But I would change one thing.

You currently do:

Execution 100

attempt 1
attempt 2
attempt 3
attempt 4


inside the same execution row.

For an MVP, that's completely reasonable.

But for a serious scheduler, I'd eventually model:

Job
 │
 └── JobExecution
       │
       ├── Attempt 1
       ├── Attempt 2
       ├── Attempt 3
       └── Attempt 4


For example:

job
---
id
name
schedule
...

job_execution
-------------
id
job_id
status
created_at
started_at
completed_at

job_execution_attempt
---------------------
id
execution_id
attempt_number
worker_id
status
started_at
finished_at
error_message


Now you have genuine history.

You can answer:

Which worker ran attempt 2?

How long did attempt 3 take?

Did attempt 1 fail because Worker A died?

How many milliseconds passed between attempts?

Your current design can't represent that cleanly.

But again: don't necessarily change it right now. It's a natural V2.

Your retry architecture needs one important change

This is probably the second biggest issue.

You have:

failure
   ↓
canRetry()
   ↓
execute again


And you've acknowledged:

retryDelaySeconds exists but isn't actually persistent delayed retry scheduling.

That's important.

Suppose:

Job fails
retryDelaySeconds = 300


You don't want:

failure
  ↓
sleep(300 seconds)
  ↓
retry


Definitely don't do this in a scheduler thread.

Instead:

Execution fails
      │
      ▼
retryCount++
      │
      ▼
next_retry_at = NOW() + 300 sec
      │
      ▼
status = RETRY_WAITING
      │
      ▼
transaction committed


Then the scheduler finds:

status = RETRY_WAITING
AND
next_retry_at <= NOW()


and puts it back into execution.

This gives you:

FAIL
 │
 ▼
RETRY_WAITING
 │
 │ 5 minutes
 ▼
READY
 │
 ▼
CLAIMED
 │
 ▼
RUNNING


And importantly:

the retry survives a scheduler restart.

That's a huge distributed-systems improvement.

Worker heartbeat is currently only half implemented

You have:

Worker
------
lastHeartbeat
status


Good.

But heartbeat data by itself doesn't provide fault tolerance.

You need a process like:

Every 10 seconds:

UPDATE worker
SET last_heartbeat = NOW()


and scheduler periodically checks:

NOW() - last_heartbeat > timeout


Then:

ACTIVE
  ↓
heartbeat timeout
  ↓
DEAD


But the interesting question comes next:

What happens to jobs that Worker A was executing?

That's where your current architecture needs more work.

You need leases

Imagine:

Worker A
   │
   └── Job 123 RUNNING


Worker A crashes.

Your database still says:

Job 123
status = RUNNING
worker = A


Now what?

You need something like:

execution
----------
id
job_id
worker_id
status
lease_until


For example:

execution 123
worker = A
status = RUNNING
lease_until = 22:30:00


Worker periodically renews the lease:

22:25 → lease until 22:30
22:26 → lease until 22:31
22:27 → lease until 22:32


If Worker A disappears:

lease expires
       ↓
execution considered abandoned
       ↓
scheduler can recover it
       ↓
retry / reassign


Now you have a real distributed failure-recovery mechanism.

But here's an even more important problem

Suppose:

Worker A receives Job 123
       ↓
executes successfully
       ↓
database update fails


Scheduler sees:

HTTP timeout


So it thinks:

Job failed


and sends Job 123 to Worker B.

But in reality:

Worker A actually completed it.


Now:

Job 123
   ├── Worker A → SUCCESS
   └── Worker B → SUCCESS


You executed the job twice.

This is why you need to explicitly define your delivery semantics.

For your project, I'd say:

At-least-once execution semantics with idempotent job execution.

That's a perfectly respectable design.

Don't claim exactly-once.

Execution ID should become your idempotency key

You already have:

executionId


Excellent.

Use it.

When scheduler sends:

{
  "executionId": 123,
  "jobId": 456
}


the worker should understand:

"Execution 123 has already been processed."

So if the scheduler retries the HTTP request:

POST execution 123
POST execution 123
POST execution 123


the worker doesn't blindly execute three times.

Conceptually:

Worker execution table

execution_id | status
-------------|----------
123          | COMPLETED


Then:

request execution 123
        ↓
already completed?
        ↓
YES
        ↓
return previous result


That's a very nice interview point.

HTTP is fine for your current project

Don't let anyone tell you:

"A distributed scheduler must use Kafka."

No.

Your:

Scheduler → HTTP → Worker


is perfectly valid for an MVP.

The issue isn't HTTP.

The question is:

What happens when HTTP fails?

That's what you need to design.

Later, if you need high throughput:

Scheduler
    ↓
Kafka/RabbitMQ
    ↓
Workers


becomes attractive.

But I'd actually keep HTTP in your current project and improve the reliability semantics first.

One architectural issue I'd reconsider

You currently have:

@EnableScheduling


and cron expressions in Job.

Be careful here.

Spring's @Scheduled is excellent for things like:

@Scheduled(fixedDelay = 5000)
public void pollJobs() {
    ...
}


But I wouldn't create dynamic @Scheduled methods for every user-created job.

Instead I'd have one scheduler polling loop:

@Scheduled(fixedDelay = 1000)
pollDueJobs()


which does:

SELECT jobs
WHERE next_run_at <= NOW()


then claims them.

That is much easier to make distributed.

So:

Spring Scheduler
       │
       ▼
pollDueJobs()
       │
       ▼
PostgreSQL
       │
       ▼
claim jobs


rather than:

Job A → @Scheduled
Job B → @Scheduled
Job C → @Scheduled
...

Your architecture after these improvements

I'd evolve yours toward:

                         Client
                           │
                           ▼
                    ┌─────────────┐
                    │ API Servers │
                    └──────┬──────┘
                           │
                           ▼
                  ┌──────────────────┐
                  │   PostgreSQL     │
                  │                  │
                  │ jobs             │
                  │ executions       │
                  │ workers          │
                  │ attempts         │
                  └────────┬─────────┘
                           │
                    claim due jobs
                           │
             ┌─────────────┼─────────────┐
             ▼             ▼             ▼
       Scheduler 1   Scheduler 2   Scheduler 3
             │             │             │
             └─────────────┼─────────────┘
                           │
                     dispatch
                           │
                           ▼
                 ┌──────────────────┐
                 │ Queue / HTTP     │
                 └────────┬─────────┘
                          │
              ┌───────────┼───────────┐
              ▼           ▼           ▼
          Worker A     Worker B    Worker C
              │           │           │
              ▼           ▼           ▼
          Executor     Executor    Executor
              │           │           │
              └───────────┼───────────┘
                          │
                          ▼
                   execution result
                          │
                          ▼
                     PostgreSQL


With:

Postgres row locking
       +
leases
       +
heartbeats
       +
persistent retry
       +
idempotency
       +
execution attempts


you've got a much more serious distributed scheduler.

What I'd implement next — in order

Don't try to implement everything at once.

Phase 1 — Most important

Distributed job claiming

FOR UPDATE SKIP LOCKED


This solves:

Two schedulers executing the same job.

Phase 2

nextRunAt + persistent retry

Your database becomes the source of truth for what should happen next.

Phase 3

Worker leases

lease_until


Now crashed workers can be detected safely.

Phase 4

Execution attempt table

Move from:

Execution
  attemptNumber


toward:

Execution
   │
   ├── Attempt
   ├── Attempt
   └── Attempt

Phase 5

Idempotency

Use:

executionId


as the idempotency key.

This handles network failures and duplicate dispatches.

Phase 6

Concurrency policies

Add something like:

ALLOW_CONCURRENT
FORBID_CONCURRENT


or:

maxConcurrentExecutions


For example:

Job: generate-monthly-report
maxConcurrent = 1


If the previous run is still executing, don't start another one.

And there's one thing I would NOT add yet

Don't rush into:

Kafka
Redis
ZooKeeper
Kubernetes
Leader election
microservices everywhere


just because the project is called "distributed."

You can make the system considerably more distributed using PostgreSQL correctly.

In fact, for an interview, this is a stronger story:

"I initially built the MVP using Spring Boot, PostgreSQL and HTTP. Then I identified that multiple scheduler instances could claim the same job. Rather than introducing another distributed dependency immediately, I used PostgreSQL row-level locking with SKIP LOCKED to atomically claim due jobs. I then introduced leases for worker failure recovery and persistent retry scheduling."

That's a very good system-design answer.

One correction to your documentation

I'd change this statement:

"The scheduler determines when a job should execute and selects a worker."

to something more precise:

"The scheduler determines when a job becomes eligible for execution, atomically claims the job, and dispatches the execution to an available worker."

The word atomically is important.

And instead of:

"This allows additional workers to be introduced later."

say:

"The architecture separates scheduling from execution, allowing worker capacity to scale horizontally. Distributed job claiming and worker failure recovery are required to safely operate multiple scheduler and worker instances."

That's technically much stronger.

The interview-level story I would use

Your project has a nice progression:

                    V1
                     │
                     ▼
       Spring Scheduler + PostgreSQL
                     │
                     ▼
             Scheduler + Worker
                     │
                     ▼
                HTTP RPC
                     │
                     ▼
             Retry + History
                     │
                     ▼
                    V2
                     │
                     ▼
          Multiple Scheduler Nodes
                     │
                     ▼
          PostgreSQL Job Claiming
             FOR UPDATE SKIP LOCKED
                     │
                     ▼
              Worker Leases
                     │
                     ▼
           Persistent Retry Queue
                     │
                     ▼
               Idempotency
                     │
                     ▼
                    V3
                     │
                     ▼
              Kafka / Queue
                     │
                     ▼
          Large-scale Worker Fleet


That is a much more compelling system-design project than pretending your current MVP already has all of those guarantees.

Bottom line

Your code organization and domain model are good. Your distributed-systems guarantees are the weak point.

And honestly, your own "Current Limitations" section shows that you already understand the gap. The next step isn't to rewrite the entire project. It's to take the existing implementation and add job claiming → persistent retry → leases → idempotency → concurrency control in that order.

If you show me your Job, JobExecution, Worker entities + scheduler service + the code that currently detects/schedules jobs, I can go one level deeper and tell you exactly how I'd modify your existing code rather than designing a new system from scratch.






















---
-->

# 49. Conclusion

The project successfully demonstrates the core architecture and implementation of a distributed job scheduler.

The most important concepts demonstrated are:


Scheduling
    +
Distributed Workers
    +
HTTP Communication
    +
Execution Tracking
    +
Retry Handling
    +
Failure Management
    +
Persistent Execution History


The system is therefore considered **complete as a functional MVP**, with advanced distributed-system capabilities documented as future enhancements.

// Typed contracts mirroring the backend DTOs (see docs/openapi.yaml).
// The backend ApiResponse<T> envelope is unwrapped by the HTTP client.

export interface ApiEnvelope<T> {
  success: boolean
  message: string
  data: T
  timestamp: string
}

export interface ApiErrorBody {
  success: false
  message: string
  errors: string[]
  path: string | null
  timestamp: string
}

export class ApiError extends Error {
  status: number
  body?: ApiErrorBody
  constructor(status: number, message: string, body?: ApiErrorBody) {
    super(message)
    this.status = status
    this.body = body
  }
}

export type JobStatus = 'ACTIVE' | 'PAUSED' | 'COMPLETED' | 'FAILED'
export type JobType = 'API' | 'SCRIPT' | 'DATABASE'
export type ScheduleType = 'CRON' | 'INTERVAL' | 'ONCE'
export type IntervalUnit = 'SECONDS' | 'MINUTES' | 'HOURS' | 'DAYS'
export type WorkerLiveness = 'ONLINE' | 'STALE' | 'OFFLINE' | 'UNKNOWN'
export type RunStatus = 'QUEUED' | 'RUNNING' | 'SUCCEEDED' | 'FAILED' | 'EXHAUSTED' | 'CANCELLED'
export type AttemptStatus = 'CLAIMED' | 'RUNNING' | 'SUCCEEDED' | 'FAILED' | 'TIMED_OUT'
export type WorkerStatus = 'ACTIVE' | 'INACTIVE' | 'OFFLINE' | 'DRAINING'
export type FailureCategory =
  | 'TRANSIENT' | 'PERMANENT' | 'TIMEOUT' | 'WORKER_UNAVAILABLE' | 'LEASE_EXPIRED'
  | 'EXECUTION_ERROR' | 'CONFIGURATION_ERROR' | 'VALIDATION_ERROR' | 'CANCELLED' | 'UNKNOWN'

export interface Job {
  id: number
  name: string
  description?: string | null
  type: JobType
  scheduleType?: ScheduleType | null
  scheduleExpression?: string | null
  intervalValue?: number | null
  intervalUnit?: IntervalUnit | null
  runAt?: string | null
  status: JobStatus
  maxRetries?: number
  retryDelaySeconds?: number
  payloadVersion?: number
  timeoutSeconds?: number
  timezone?: string | null
  allowOverlap?: boolean
  payload?: string | null
  /** Optimistic-locking version: echoed back on update to catch concurrent edits. */
  version?: number | null
  lastExecutedAt?: string | null
  createdAt?: string
  updatedAt?: string
}

export interface CreateJobPayload {
  name: string
  description?: string
  type: JobType
  scheduleExpression: string
  status: JobStatus
  maxRetries?: number
  retryDelaySeconds?: number
  payload?: string
  timezone?: string
  allowOverlap?: boolean
  timeoutSeconds?: number
  /** Send the version from the GET you edited; stale versions get a 409. */
  version?: number | null
}

export interface JobRun {
  id: number
  jobId: number
  jobName?: string | null
  jobStatus?: JobStatus | null
  jobPriority?: number | null
  occurrenceKey: string
  status: RunStatus
  publicStatus?: string | null
  attemptCount: number
  maxAttempts: number
  nextAttemptAt?: string | null
  ownerWorkerId?: number | null
  ownerWorkerName?: string | null
  leaseExpiresAt?: string | null
  leaseExpired?: boolean | null
  fencing?: number
  cancelRequested?: boolean
  queuePosition?: number | null
  eligible?: boolean | null
  blockReason?: string | null
  failureReason?: string | null
  failureCategory?: FailureCategory | null
  deadLettered?: boolean | null
  deadLetteredAt?: string | null
  deadLetterReason?: string | null
  durationMs?: number | null
  startedAt?: string | null
  endedAt?: string | null
  createdAt?: string
  updatedAt?: string
}

export interface JobAttempt {
  id: number
  runId: number
  attemptNumber: number
  workerId?: number | null
  status: AttemptStatus
  output?: string | null
  error?: string | null
  failureCategory?: FailureCategory | null
  retryDecision?: string | null
  retryDelaySeconds?: number | null
  nextRetryAt?: string | null
  leaseExpired?: boolean | null
  errorCode?: string | null
  startedAt?: string | null
  endedAt?: string | null
}

export interface AttemptSummary {
  id: number
  runId: number
  jobId?: number | null
  attemptNumber: number
  workerId?: number | null
  status: AttemptStatus
  failureCategory?: FailureCategory | null
  retryDecision?: string | null
  leaseExpired?: boolean | null
  errorCode?: string | null
  startedAt?: string | null
  endedAt?: string | null
  durationMs?: number | null
}

export interface Worker {
  id: number
  workerName: string
  host: string
  port: number
  status: WorkerStatus
  enabled?: boolean
  draining?: boolean
  liveness?: WorkerLiveness
  heartbeatAgeSeconds?: number | null
  lastHeartbeat?: string | null
  capabilities?: string | null
  softwareVersion?: string | null
  maxConcurrency?: number | null
  createdAt?: string | null
  updatedAt?: string | null
}

export interface LegacyExecution {
  id: number
  jobId: number
  workerId?: number | null
  status: string
  attemptNumber?: number
  retryCount?: number
  startTime?: string | null
  endTime?: string | null
  errorMessage?: string | null
}

export interface Page<T> {
  items: T[]
  page: number
  size: number
  totalElements: number
  totalPages: number
}

export interface AuditEvent {
  id: number
  createdAt: string
  actor: string
  action: string
  resourceType?: string | null
  resourceId?: string | null
  detail?: string | null
  requestId?: string | null
}

export interface CancelRunResult {
  run: JobRun
  sideEffectMayContinue: boolean
}

export type Role = 'ADMIN' | 'OPERATOR'

export interface User {
  id: number
  username: string
  role: Role
  enabled: boolean
  createdAt?: string
  lastLoginAt?: string | null
}

export interface AuthSession {
  token: string
  expiresAt: string
  user: User
}

export interface MonitoringSummary {
  jobsTotal: number
  jobsByStatus: Record<string, number>
  runsByStatus: Record<string, number>
  queuedRuns: number
  pendingRuns: number
  retryingRuns: number
  runningRuns: number
  oldestDueAgeSeconds: number
  workersActive: number
  workersInactive: number
  workersDraining: number
  workersOffline: number
  deadLetteredRuns: number
  maxHeartbeatAgeSeconds: number
  serverTime: string
  uptimeMillis: number
  dispatchMode: string
}

export interface QueueJobSummary {
  jobId: number
  jobName: string
  jobStatus: JobStatus
  priority?: number | null
  queuedRuns: number
  pendingRuns: number
  retryingRuns: number
  oldestDueAt?: string | null
  oldestDueAgeSeconds: number
  eligible: boolean
}

export interface QueueSummary {
  generatedAt: string
  queuedRuns: number
  pendingRuns: number
  retryingRuns: number
  dueRuns: number
  delayedRuns: number
  blockedRuns: number
  runningRuns: number
  oldestDueAgeSeconds: number
  workersActive: number
  workersInactive: number
  workersDraining: number
  workersOffline: number
  dispatchInFlight: number
  dispatchQueued: number
  jobs: QueueJobSummary[]
}

export interface FailureCategoryCount {
  category: FailureCategory
  count: number
}

export interface FailureSummary {
  totalAttemptFailures: number
  retriesScheduled: number
  noRetryFailures: number
  exhaustedFailures: number
  leaseExpiredAttempts: number
  deadLetteredRuns: number
  failedRuns: number
  exhaustedRuns: number
  retryingRuns: number
  failuresByCategory: FailureCategoryCount[]
  deadLettersByCategory: FailureCategoryCount[]
  generatedAt: string
}

export interface ExecutionTrendBucket {
  key: string
  ok: number
  bad: number
  warn: number
}

export interface JobHealthSummary {
  jobId: number
  jobName: string
  executionCount: number
  successCount: number
  failureCount: number
  successRate: number
  failureRate: number
  averageDurationMs: number | null
  longRunningCount: number
}

export interface LongRunningRun {
  runId: number
  jobName: string
  status: string
  workerId?: number | null
  startedAt?: string
  elapsedDurationMs?: number
  thresholdMs: number
}

export interface SchedulePreviewPayload {
  scheduleType?: ScheduleType
  scheduleExpression?: string
  intervalValue?: number | null
  intervalUnit?: IntervalUnit | null
  runAt?: string | null
  delay?: number | null
  timezone?: string
  count?: number
}

export interface SchedulePreviewResult {
  valid: boolean
  message: string
  scheduleType?: ScheduleType | null
  timezone?: string | null
  nextRuns: string[]
}

export interface JobSchedule {
  jobId: number
  scheduleType: ScheduleType
  scheduleExpression?: string | null
  intervalValue?: number | null
  intervalUnit?: IntervalUnit | null
  timezone?: string | null
  runAt?: string | null
  status: JobStatus
  lastSlotAt?: string | null
  nextRunAt?: string | null
  scheduleGeneration?: number | null
  misfirePolicy?: string | null
  effectiveMisfirePolicy?: string | null
  createdAt?: string | null
}

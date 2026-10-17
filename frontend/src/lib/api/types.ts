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
export type RunStatus = 'QUEUED' | 'RUNNING' | 'SUCCEEDED' | 'FAILED' | 'CANCELLED'
export type AttemptStatus = 'CLAIMED' | 'RUNNING' | 'SUCCEEDED' | 'FAILED' | 'TIMED_OUT'
export type WorkerStatus = 'ACTIVE' | 'INACTIVE' | 'OFFLINE'

export interface Job {
  id: number
  name: string
  description?: string | null
  type: JobType
  scheduleExpression: string
  status: JobStatus
  maxRetries?: number
  retryDelaySeconds?: number
  payloadVersion?: number
  timeoutSeconds?: number
  timezone?: string | null
  allowOverlap?: boolean
  priority?: number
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
  occurrenceKey: string
  status: RunStatus
  attemptCount: number
  maxAttempts: number
  nextAttemptAt?: string | null
  ownerWorkerId?: number | null
  fencing?: number
  cancelRequested?: boolean
  failureReason?: string | null
  durationMs?: number | null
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
  lastHeartbeat?: string | null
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
  runningRuns: number
  oldestDueAgeSeconds: number
  workersActive: number
  workersInactive: number
  workersOffline: number
  maxHeartbeatAgeSeconds: number
  serverTime: string
  uptimeMillis: number
  dispatchMode: string
}

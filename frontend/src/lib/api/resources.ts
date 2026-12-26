import { api, unwrap } from './client'
import type {
  AttemptSummary, AuditEvent, AuthSession, CancelRunResult, CreateJobPayload, ExecutionTrendBucket,
  FailureSummary, Job, JobAttempt, JobHealthSummary, JobRun, JobSchedule, LegacyExecution, LongRunningRun,
  MonitoringSummary, Page, QueueSummary, Role, SchedulePreviewPayload, SchedulePreviewResult, User, Worker,
} from './types'

export interface RunFilters {
  status?: string
  jobId?: number
  workerId?: number
  from?: string
  to?: string
  failureCategory?: string
  deadLettered?: boolean
  leaseExpired?: boolean
  search?: string
  sort?: string
  direction?: string
  page?: number
  size?: number
}

function params(f: RunFilters): Record<string, string | number | boolean> {
  const p: Record<string, string | number | boolean> = {
    page: f.page ?? 0,
    size: f.size ?? 20,
  }
  if (f.status) p.status = f.status
  if (f.jobId) p.jobId = f.jobId
  if (f.workerId) p.workerId = f.workerId
  if (f.from) p.from = f.from
  if (f.to) p.to = f.to
  if (f.failureCategory) p.failureCategory = f.failureCategory
  if (f.deadLettered !== undefined) p.deadLettered = f.deadLettered
  if (f.leaseExpired !== undefined) p.leaseExpired = f.leaseExpired
  if (f.search) p.search = f.search
  if (f.sort) p.sort = f.sort
  if (f.direction) p.direction = f.direction
  return p
}

export interface JobFilters {
  status?: string
  type?: string
  scheduleType?: string
  search?: string
  sort?: string
  direction?: string
  page?: number
  size?: number
}

function jobParams(f: JobFilters): Record<string, string | number> {
  const p: Record<string, string | number> = {
    page: f.page ?? 0,
    size: f.size ?? 20,
  }
  if (f.status) p.status = f.status
  if (f.type) p.type = f.type
  if (f.scheduleType) p.scheduleType = f.scheduleType
  if (f.search) p.search = f.search
  if (f.sort) p.sort = f.sort
  if (f.direction) p.direction = f.direction
  return p
}

export const jobsApi = {
  list: (f: JobFilters = {}) => unwrap<Page<Job>>(api.get('/jobs', { params: jobParams(f) })),
  get: (id: number) => unwrap<Job>(api.get(`/jobs/${id}`)),
  create: (payload: CreateJobPayload) => unwrap<Job>(api.post('/jobs', payload)),
  update: (id: number, payload: CreateJobPayload) => unwrap<Job>(api.put(`/jobs/${id}`, payload)),
  remove: (id: number) => unwrap<void>(api.delete(`/jobs/${id}`)),
  pause: (id: number) => unwrap<Job>(api.patch(`/jobs/${id}/pause`)),
  resume: (id: number) => unwrap<Job>(api.patch(`/jobs/${id}/resume`)),
  getSchedule: (id: number) => unwrap<JobSchedule>(api.get(`/jobs/${id}/schedule`)),
  previewSchedule: (payload: SchedulePreviewPayload) =>
    unwrap<SchedulePreviewResult>(api.post('/jobs/schedule/preview', payload)),
  validateSchedule: (payload: SchedulePreviewPayload) =>
    unwrap<SchedulePreviewResult>(api.post('/jobs/schedule/validate', payload)),
}

export const runsApi = {
  search: (f: RunFilters) => unwrap<Page<JobRun>>(api.get('/runs', { params: params(f) })),
  get: (id: number) => unwrap<JobRun>(api.get(`/runs/${id}`)),
  attempts: (id: number) => unwrap<JobAttempt[]>(api.get(`/runs/${id}/attempts`)),
  trigger: (jobId: number, payloadOverride?: string, idempotencyKey?: string) =>
    unwrap<JobRun>(
      api.post(`/runs/jobs/${jobId}/execute`,
        payloadOverride !== undefined ? { payloadOverride } : {},
        idempotencyKey ? { headers: { 'Idempotency-Key': idempotencyKey } } : undefined),
    ),
  retry: (id: number, opts?: { overrideExhausted?: boolean; reason?: string }) =>
    unwrap<JobRun>(api.post(`/runs/${id}/retry`, opts ?? {})),
  rerun: (id: number, idempotencyKey?: string) =>
    unwrap<JobRun>(api.post(`/runs/${id}/rerun`, {},
      idempotencyKey ? { headers: { 'Idempotency-Key': idempotencyKey } } : undefined)),
  cancel: (id: number) => unwrap<CancelRunResult>(api.post(`/runs/${id}/cancel`)),
  failureSummary: () => unwrap<FailureSummary>(api.get('/runs/failures/summary')),
  deadLetters: (f: { failureCategory?: string; jobId?: number; page?: number; size?: number }) => {
    const p: Record<string, string | number> = {
      page: f.page ?? 0,
      size: f.size ?? 20,
    }
    if (f.failureCategory) p.failureCategory = f.failureCategory
    if (f.jobId !== undefined) p.jobId = f.jobId
    return unwrap<Page<JobRun>>(api.get('/runs/dead-letters', { params: p }))
  },
}

export const attemptsApi = {
  search: (f: RunFilters) => unwrap<Page<AttemptSummary>>(api.get('/runs/attempts', { params: params(f) })),
}

export interface WorkerFilters {
  status?: string
  search?: string
  page?: number
  size?: number
}

export const workersApi = {
  list: (f: WorkerFilters = {}) => unwrap<Page<Worker>>(api.get('/workers', { params: { page: 0, size: 20, ...f } })),
  active: () => unwrap<Worker[]>(api.get('/workers/active')),
  get: (id: number) => unwrap<Worker>(api.get(`/workers/${id}`)),
  register: (payload: { workerName: string; host: string; port: number }) =>
    unwrap<Worker>(api.post('/workers', payload)),
  heartbeat: (id: number) => unwrap<Worker>(api.post(`/workers/${id}/heartbeat`)),
  deregister: (id: number) => unwrap<Worker>(api.delete(`/workers/${id}`)),
  enable: (id: number) => unwrap<Worker>(api.post(`/workers/${id}/enable`)),
  disable: (id: number) => unwrap<Worker>(api.post(`/workers/${id}/disable`)),
  drain: (id: number) => unwrap<Worker>(api.post(`/workers/${id}/drain`)),
}

export const executionsApi = {
  get: (id: number) => unwrap<LegacyExecution>(api.get(`/executions/${id}`)),
  byJob: (jobId: number, page = 0, size = 20) =>
    unwrap<Page<LegacyExecution>>(api.get(`/executions/job/${jobId}`, { params: { page, size } })),
}

export const monitoringApi = {
  summary: () => unwrap<MonitoringSummary>(api.get('/monitoring/summary')),
  executions: (window = '24h') =>
    unwrap<ExecutionTrendBucket[]>(api.get('/monitoring/executions', { params: { window } })),
  jobs: () => unwrap<JobHealthSummary[]>(api.get('/monitoring/jobs')),
  longRunning: (thresholdMs = 300_000) =>
    unwrap<LongRunningRun[]>(api.get('/monitoring/long-running', { params: { thresholdMs } })),
}

export const queueApi = {
  summary: () => unwrap<QueueSummary>(api.get('/queue')),
  runs: (f: { status?: string; page?: number; size?: number } = {}) => {
    const p: Record<string, string | number> = {
      page: f.page ?? 0,
      size: f.size ?? 20,
    }
    if (f.status) p.status = f.status
    return unwrap<Page<JobRun>>(api.get('/queue/runs', { params: p }))
  },
}

export interface AuditFilters {
  actor?: string
  action?: string
  resourceType?: string
  resourceId?: string
  page?: number
  size?: number
}

export const auditApi = {
  search: (f: AuditFilters = {}) => {
    const p: Record<string, string | number> = { page: f.page ?? 0, size: f.size ?? 20 }
    if (f.actor) p.actor = f.actor
    if (f.action) p.action = f.action
    if (f.resourceType) p.resourceType = f.resourceType
    if (f.resourceId) p.resourceId = f.resourceId
    return unwrap<Page<AuditEvent>>(api.get('/audit', { params: p }))
  },
}

export const authApi = {
  login: (username: string, password: string) =>
    unwrap<AuthSession>(api.post('/auth/login', { username, password })),
  signup: (username: string, password: string) =>
    unwrap<AuthSession>(api.post('/auth/signup', { username, password })),
  logout: () => api.post('/auth/logout'),
  me: () => unwrap<User>(api.get('/auth/me')),
  changePassword: (currentPassword: string, newPassword: string) =>
    api.post('/auth/change-password', { currentPassword, newPassword }),
}

export interface UserFilters {
  search?: string
  page?: number
  size?: number
}

export const usersApi = {
  list: (f: UserFilters = {}) => {
    const p: Record<string, string | number> = { page: f.page ?? 0, size: f.size ?? 20 }
    if (f.search) p.search = f.search
    return unwrap<Page<User>>(api.get('/users', { params: p }))
  },
  update: (id: number, changes: { role?: Role; enabled?: boolean }) =>
    unwrap<User>(api.patch(`/users/${id}`, changes)),
}

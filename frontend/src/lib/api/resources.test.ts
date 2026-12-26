import { beforeEach, describe, expect, it, vi } from 'vitest'

const get = vi.fn()
const post = vi.fn()
const del = vi.fn()

vi.mock('./client', () => ({
  api: {
    get: (...args: unknown[]) => get(...args),
    post: (...args: unknown[]) => post(...args),
    put: vi.fn(), patch: vi.fn(), delete: (...args: unknown[]) => del(...args),
  },
  unwrap: (p: Promise<unknown>) => p,
}))

import { attemptsApi, jobsApi, runsApi, workersApi } from './resources'

describe('jobsApi.list filter params', () => {
  beforeEach(() => {
    get.mockReset().mockResolvedValue({ items: [], page: 0, size: 20, totalElements: 0, totalPages: 0 })
  })

  it('forwards job type, schedule type, sort and direction as distinct params', async () => {
    await jobsApi.list({ type: 'API', scheduleType: 'CRON', sort: 'name', direction: 'DESC', page: 1, size: 50 })
    expect(get).toHaveBeenCalledWith('/jobs', {
      params: { page: 1, size: 50, type: 'API', scheduleType: 'CRON', sort: 'name', direction: 'DESC' },
    })
  })

  it('sends CRON/ONCE as scheduleType, never as the job type param', async () => {
    await jobsApi.list({ scheduleType: 'ONCE' })
    const params = (get.mock.calls[0][1] as { params: Record<string, unknown> }).params
    expect(params.type).toBeUndefined()
    expect(params.scheduleType).toBe('ONCE')
  })
})

describe('jobsApi schedule endpoints', () => {
  beforeEach(() => {
    get.mockReset().mockResolvedValue({})
    post.mockReset().mockResolvedValue({ valid: true, message: 'ok', nextRuns: [] })
  })

  it('fetches a job schedule view', async () => {
    await jobsApi.getSchedule(42)
    expect(get).toHaveBeenCalledWith('/jobs/42/schedule')
  })

  it('previews and validates schedules through the backend', async () => {
    const payload = { scheduleType: 'INTERVAL' as const, intervalValue: 15, intervalUnit: 'MINUTES' as const, timezone: 'UTC', count: 5 }
    await jobsApi.previewSchedule(payload)
    expect(post).toHaveBeenCalledWith('/jobs/schedule/preview', payload)
    await jobsApi.validateSchedule(payload)
    expect(post).toHaveBeenCalledWith('/jobs/schedule/validate', payload)
  })
})

describe('workersApi lifecycle endpoints', () => {
  beforeEach(() => {
    post.mockReset().mockResolvedValue({})
    del.mockReset().mockResolvedValue({})
  })

  it('enables, disables, drains and deregisters a worker through dedicated endpoints', async () => {
    await workersApi.enable(7)
    expect(post).toHaveBeenCalledWith('/workers/7/enable')
    await workersApi.disable(7)
    expect(post).toHaveBeenCalledWith('/workers/7/disable')
    await workersApi.drain(7)
    expect(post).toHaveBeenCalledWith('/workers/7/drain')
    await workersApi.deregister(7)
    expect(del).toHaveBeenCalledWith('/workers/7')
  })
})

describe('runsApi failure and recovery endpoints', () => {
  beforeEach(() => {
    get.mockReset().mockResolvedValue({ items: [], page: 0, size: 20, totalElements: 0, totalPages: 0 })
    post.mockReset().mockResolvedValue({})
  })

  it('forwards failure, dead-letter, search and sort params', async () => {
    await runsApi.search({
      failureCategory: 'TIMEOUT', deadLettered: true, search: 'nightly',
      sort: 'deadLetteredAt', direction: 'asc', page: 2, size: 50,
    })
    expect(get).toHaveBeenCalledWith('/runs', {
      params: {
        page: 2, size: 50, failureCategory: 'TIMEOUT', deadLettered: true,
        search: 'nightly', sort: 'deadLetteredAt', direction: 'asc',
      },
    })
  })

  it('keeps deadLettered=false as an explicit filter', async () => {
    await runsApi.search({ deadLettered: false })
    const params = (get.mock.calls[0][1] as { params: Record<string, unknown> }).params
    expect(params.deadLettered).toBe(false)
  })

  it('sends retry override and reason only when provided', async () => {
    await runsApi.retry(9, { overrideExhausted: true, reason: 'fixed config' })
    expect(post).toHaveBeenCalledWith('/runs/9/retry', { overrideExhausted: true, reason: 'fixed config' })
    await runsApi.retry(10)
    expect(post).toHaveBeenCalledWith('/runs/10/retry', {})
  })

  it('fetches dead letters and the failure summary', async () => {
    await runsApi.deadLetters({ failureCategory: 'UNKNOWN', jobId: 4, page: 1, size: 10 })
    expect(get).toHaveBeenCalledWith('/runs/dead-letters', {
      params: { page: 1, size: 10, failureCategory: 'UNKNOWN', jobId: 4 },
    })
    get.mockResolvedValue({ totalAttemptFailures: 0 })
    await runsApi.failureSummary()
    expect(get).toHaveBeenCalledWith('/runs/failures/summary')
  })

  it('forwards attempt failure category and lease expiry filters', async () => {
    await attemptsApi.search({
      failureCategory: 'LEASE_EXPIRED', leaseExpired: false, status: 'TIMED_OUT', page: 0, size: 20,
    })
    expect(get).toHaveBeenCalledWith('/runs/attempts', {
      params: {
        page: 0, size: 20, status: 'TIMED_OUT',
        failureCategory: 'LEASE_EXPIRED', leaseExpired: false,
      },
    })
  })
})

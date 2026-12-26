import { beforeEach, describe, expect, it, vi } from 'vitest'
import { render, screen, waitFor, fireEvent, within } from '@testing-library/react'
import { MemoryRouter } from 'react-router-dom'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { PrefsProvider } from '../lib/prefs'
import { ToastProvider } from '../components/ui'
import Monitoring from './Monitoring'

const monitoring = vi.hoisted(() => ({
  summary: vi.fn(),
  executions: vi.fn(),
  jobs: vi.fn(),
  longRunning: vi.fn(),
}))
const runs = vi.hoisted(() => ({ failureSummary: vi.fn() }))
const queue = vi.hoisted(() => ({ summary: vi.fn() }))

vi.mock('../lib/api/resources', () => ({ monitoringApi: monitoring, runsApi: runs, queueApi: queue }))
vi.mock('../lib/auth', () => ({ useAuth: () => ({ isAdmin: true }) }))

function renderPage() {
  const qc = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  return render(
    <QueryClientProvider client={qc}>
      <PrefsProvider>
        <ToastProvider>
          <MemoryRouter initialEntries={['/monitoring']}>
            <Monitoring />
          </MemoryRouter>
        </ToastProvider>
      </PrefsProvider>
    </QueryClientProvider>,
  )
}

const baseSummary = {
  jobsTotal: 6,
  jobsByStatus: { ACTIVE: 4, PAUSED: 2 },
  runsByStatus: { SUCCEEDED: 9, FAILED: 2, EXHAUSTED: 0, QUEUED: 1, RUNNING: 1, CANCELLED: 0 },
  queuedRuns: 1,
  pendingRuns: 0,
  retryingRuns: 1,
  runningRuns: 1,
  oldestDueAgeSeconds: 120,
  workersActive: 1,
  workersInactive: 0,
  workersDraining: 1,
  workersOffline: 0,
  deadLetteredRuns: 2,
  maxHeartbeatAgeSeconds: 45,
  serverTime: '2026-12-22T10:00:00Z',
  uptimeMillis: 1000,
  dispatchMode: 'durable',
}

const failureSummary = {
  totalAttemptFailures: 6,
  retriesScheduled: 2,
  noRetryFailures: 1,
  exhaustedFailures: 1,
  leaseExpiredAttempts: 0,
  deadLetteredRuns: 2,
  failedRuns: 3,
  exhaustedRuns: 1,
  retryingRuns: 1,
  failuresByCategory: [
    { category: 'TRANSIENT', count: 3 },
    { category: 'TIMEOUT', count: 2 },
  ],
  deadLettersByCategory: [{ category: 'PERMANENT', count: 2 }],
  generatedAt: '2026-12-22T09:00:00Z',
}

const queueSummary = {
  generatedAt: '2026-12-22T09:30:00Z',
  queuedRuns: 3,
  pendingRuns: 1,
  retryingRuns: 2,
  dueRuns: 1,
  delayedRuns: 1,
  blockedRuns: 0,
  runningRuns: 1,
  oldestDueAgeSeconds: 120,
  workersActive: 1,
  workersInactive: 0,
  workersDraining: 1,
  workersOffline: 0,
  dispatchInFlight: 0,
  dispatchQueued: 0,
  jobs: [
    { jobId: 10, jobName: 'nightly', jobStatus: 'ACTIVE', priority: 5, queuedRuns: 2, pendingRuns: 1, retryingRuns: 1, oldestDueAt: '2026-12-22T09:50:00Z', oldestDueAgeSeconds: 120, eligible: true },
  ],
}

describe('Monitoring page observability', () => {
  beforeEach(() => {
    vi.resetAllMocks()
    monitoring.summary.mockResolvedValue(baseSummary)
    monitoring.executions.mockResolvedValue([
      { key: '2026-12-22T10', ok: 3, bad: 1, warn: 0 },
    ])
    monitoring.jobs.mockResolvedValue([
      {
        jobId: 1, jobName: 'nightly', executionCount: 4, successCount: 3, failureCount: 1,
        successRate: 75, failureRate: 25, averageDurationMs: 1200, longRunningCount: 1,
      },
    ])
    monitoring.longRunning.mockResolvedValue([
      { runId: 7, jobName: 'nightly', status: 'RUNNING', workerId: 2, startedAt: '2026-12-22T09:00:00', elapsedDurationMs: 400000, thresholdMs: 300000 },
    ])
    runs.failureSummary.mockResolvedValue(failureSummary)
    queue.summary.mockResolvedValue(queueSummary)
  })

  it('shows queue, worker and heartbeat KPIs from the summary source', async () => {
    renderPage()
    const queueLabel = await screen.findByText('Queue depth')
    expect(within(queueLabel.parentElement!).getByText('1')).toBeInTheDocument()
    const workers = await screen.findByText('Workers active')
    expect(within(workers.parentElement!).getByText('1')).toBeInTheDocument()
    await screen.findByText(/Max heartbeat age/)
    expect((await screen.findAllByText('45s')).length).toBeGreaterThan(0)
  })

  it('reports draining workers', async () => {
    renderPage()
    await screen.findByText(/1 worker\(s\) are draining/)
  })

  it('renders server-derived execution trends and refetches on window change', async () => {
    renderPage()
    expect(monitoring.executions).toHaveBeenCalledWith('24h')
    fireEvent.change(await screen.findByLabelText('Execution window'), { target: { value: '7d' } })
    await waitFor(() => expect(monitoring.executions).toHaveBeenLastCalledWith('7d'))
  })

  it('renders run outcome distribution from server data', async () => {
    renderPage()
    expect((await screen.findAllByText(/Succeeded/)).length).toBeGreaterThan(0)
    expect((await screen.findAllByText(/Failed/)).length).toBeGreaterThan(0)
    expect((await screen.findAllByText(/Exhausted/)).length).toBeGreaterThan(0)
  })

  it('renders job health rows', async () => {
    renderPage()
    expect((await screen.findAllByText('nightly')).length).toBeGreaterThan(0)
    expect(await screen.findByText('75.00%')).toBeInTheDocument()
    expect(await screen.findByText('25.00%')).toBeInTheDocument()
    expect(await screen.findByText('1.2 s')).toBeInTheDocument()
    expect((await screen.findAllByText('1')).length).toBeGreaterThan(0)
  })

  it('renders long-running executions and refetches on threshold change', async () => {
    renderPage()
    await screen.findByText('#7')
    fireEvent.change(screen.getByLabelText('Long-running threshold'), { target: { value: '900000' } })
    await waitFor(() => expect(monitoring.longRunning).toHaveBeenLastCalledWith(900000))
  })

  it('shows retry and failure summary from server data', async () => {
    renderPage()
    const retrying = await screen.findByText('Retrying runs (queued, awaiting next attempt)')
    expect(within(retrying.parentElement!).getByText('1')).toBeInTheDocument()
    const dead = (await screen.findAllByText('Dead-lettered runs'))[0]
    expect(within(dead.parentElement!).getByText('2')).toBeInTheDocument()
    await screen.findByText('TRANSIENT')
    await screen.findByText('3')
    await screen.findByText('PERMANENT')
    expect((await screen.findAllByText('2')).length).toBeGreaterThan(0)
  })

  it('shows empty states when there is no data', async () => {
    monitoring.jobs.mockResolvedValue([])
    monitoring.longRunning.mockResolvedValue([])
    runs.failureSummary.mockResolvedValue({ ...failureSummary, failuresByCategory: [], deadLettersByCategory: [] })
    renderPage()
    expect(await screen.findByText(/No job executions recorded yet/)).toBeInTheDocument()
    expect(await screen.findByText(/No running executions exceed 5 minutes/)).toBeInTheDocument()
    expect(await screen.findByText(/No categorized failures recorded/)).toBeInTheDocument()
  })

  it('shows a loading state while the summary loads', async () => {
    monitoring.summary.mockReturnValue(new Promise(() => {}))
    renderPage()
    expect(screen.getByRole('status')).toBeInTheDocument()
  })

  it('shows an error state when the summary fails', async () => {
    monitoring.summary.mockRejectedValue(new Error('downstream failure'))
    renderPage()
    await waitFor(() => screen.getByText('Something went wrong'))
  })
})

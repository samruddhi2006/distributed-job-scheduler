import { beforeEach, describe, expect, it, vi } from 'vitest'
import { render, screen, waitFor, fireEvent, within } from '@testing-library/react'
import { MemoryRouter } from 'react-router-dom'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { PrefsProvider } from '../lib/prefs'
import { ToastProvider } from '../components/ui'
import Overview from './Overview'

const monitoring = vi.hoisted(() => ({
  summary: vi.fn(),
  executions: vi.fn(),
}))
const runs = vi.hoisted(() => ({ search: vi.fn() }))

vi.mock('../lib/api/resources', () => ({ monitoringApi: monitoring, runsApi: runs }))
vi.mock('../lib/auth', () => ({ useAuth: () => ({ isAdmin: true }) }))

function renderPage() {
  const qc = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  return render(
    <QueryClientProvider client={qc}>
      <PrefsProvider>
        <ToastProvider>
          <MemoryRouter initialEntries={['/']}>
            <Overview />
          </MemoryRouter>
        </ToastProvider>
      </PrefsProvider>
    </QueryClientProvider>,
  )
}

const baseSummary = {
  jobsTotal: 5,
  jobsByStatus: { ACTIVE: 3, PAUSED: 2 },
  runsByStatus: { SUCCEEDED: 8, FAILED: 2, EXHAUSTED: 0, QUEUED: 1, RUNNING: 1, CANCELLED: 0 },
  queuedRuns: 1,
  pendingRuns: 0,
  retryingRuns: 1,
  runningRuns: 1,
  oldestDueAgeSeconds: 10,
  workersActive: 1,
  workersInactive: 0,
  workersDraining: 0,
  workersOffline: 0,
  deadLetteredRuns: 2,
  maxHeartbeatAgeSeconds: 5,
  serverTime: '2026-12-22T10:00:00Z',
  uptimeMillis: 1000,
  dispatchMode: 'durable',
}

describe('Overview observability KPIs', () => {
  beforeEach(() => {
    vi.resetAllMocks()
    monitoring.summary.mockResolvedValue(baseSummary)
    monitoring.executions.mockResolvedValue([
      { key: '2026-12-22T10', ok: 3, bad: 1, warn: 0 },
    ])
    runs.search.mockResolvedValue({ items: [], page: 0, size: 8, totalElements: 0, totalPages: 0 })
  })

  it('shows retrying runs from the authoritative summary source, not a sample estimate', async () => {
    renderPage()
    const label = await screen.findByText('Retrying runs (queued, awaiting next attempt)')
    expect(within(label.parentElement!).getByText('1')).toBeInTheDocument()
    expect(monitoring.summary).toHaveBeenCalled()
  })

  it('shows dead-lettered runs from the summary source', async () => {
    renderPage()
    const label = await screen.findByText('Dead-lettered runs')
    expect(within(label.parentElement!).getByText('2')).toBeInTheDocument()
  })

  it('computes success rate from server-derived finished runs', async () => {
    renderPage()
    const label = await screen.findByText('Success rate')
    expect(within(label.parentElement!).getByText('80%')).toBeInTheDocument()
  })

  it('shows N/A success rate when nothing has finished', async () => {
    monitoring.summary.mockResolvedValue({
      ...baseSummary,
      runsByStatus: { SUCCEEDED: 0, FAILED: 0, EXHAUSTED: 0, QUEUED: 0, RUNNING: 0, CANCELLED: 0 },
    })
    renderPage()
    const label = await screen.findByText('Success rate')
    expect(within(label.parentElement!).getByText('N/A')).toBeInTheDocument()
  })

  it('renders server-derived execution trends and refetches when the window changes', async () => {
    renderPage()
    expect(monitoring.executions).toHaveBeenCalledWith('24h')
    await waitFor(() => screen.getByText(/Last 24 hours/))
    fireEvent.change(screen.getByLabelText('Execution window'), { target: { value: '7d' } })
    await waitFor(() => expect(monitoring.executions).toHaveBeenLastCalledWith('7d'))
  })

  it('shows an empty state when there are no completed runs in the window', async () => {
    monitoring.executions.mockResolvedValue([])
    renderPage()
    expect(await screen.findByText(/No completed runs/)).toBeInTheDocument()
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

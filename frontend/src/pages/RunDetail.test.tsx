import { beforeEach, describe, expect, it, vi } from 'vitest'
import { fireEvent, render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter, Route, Routes } from 'react-router-dom'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { PrefsProvider } from '../lib/prefs'
import { ToastProvider } from '../components/ui'
import RunDetail from './RunDetail'

const api = vi.hoisted(() => ({
  get: vi.fn(),
  attempts: vi.fn(),
  retry: vi.fn(),
  rerun: vi.fn(),
  cancel: vi.fn(),
}))
vi.mock('../lib/api/resources', () => ({ runsApi: api }))

const auth = vi.hoisted(() => ({ current: { isAdmin: false, username: 'operator' } }))
vi.mock('../lib/auth', () => ({ useAuth: () => auth.current }))

const exhaustedRun = {
  id: 7, jobId: 3, occurrenceKey: 'manual:abc', status: 'EXHAUSTED', publicStatus: 'FAILED',
  attemptCount: 4, maxAttempts: 4, fencing: 4, cancelRequested: false,
  failureReason: 'HTTP 504 gateway timeout', failureCategory: 'TIMEOUT',
  deadLettered: true, deadLetteredAt: '2026-12-20T10:05:00',
  deadLetterReason: 'attempt budget exhausted', durationMs: 5000,
  createdAt: '2026-12-20T09:50:00', updatedAt: '2026-12-20T10:05:00',
}

const attempts = [{
  id: 1, runId: 7, attemptNumber: 4, workerId: 2, status: 'TIMED_OUT',
  error: 'HTTP 504 gateway timeout', failureCategory: 'TIMEOUT', retryDecision: 'EXHAUSTED',
  retryDelaySeconds: 120, nextRetryAt: '2026-12-20T10:07:00', leaseExpired: true,
  errorCode: 'ERROR_TIMEOUT_503', startedAt: '2026-12-20T10:04:00', endedAt: '2026-12-20T10:05:00',
}]

function renderPage() {
  const qc = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  return render(
    <QueryClientProvider client={qc}>
      <PrefsProvider>
        <ToastProvider>
          <MemoryRouter initialEntries={['/runs/7']}>
            <Routes>
              <Route path="/runs/:runId" element={<RunDetail />} />
            </Routes>
          </MemoryRouter>
        </ToastProvider>
      </PrefsProvider>
    </QueryClientProvider>,
  )
}

describe('RunDetail failure diagnostics and manual recovery', () => {
  beforeEach(() => {
    localStorage.clear()
    vi.clearAllMocks()
    auth.current = { isAdmin: false, username: 'operator' }
    api.get.mockResolvedValue(exhaustedRun)
    api.attempts.mockResolvedValue(attempts)
    api.retry.mockResolvedValue({ ...exhaustedRun, status: 'QUEUED', publicStatus: 'PENDING', deadLettered: false })
  })

  it('shows dead-letter diagnostics and disables exhausted retry for operators', async () => {
    renderPage()

    expect(await screen.findByRole('heading', { name: 'Run #7' })).toBeInTheDocument()
    expect(screen.getByText('Dead-lettered run')).toBeInTheDocument()
    expect(screen.getAllByText('HTTP 504 gateway timeout').length).toBeGreaterThan(0)
    expect(screen.getByText('ERROR_TIMEOUT_503')).toBeInTheDocument()
    expect(screen.getByText('lease expired')).toBeInTheDocument()
    expect(screen.getByText(/backoff 2\.0 min/)).toBeInTheDocument()

    const retry = screen.getByRole('button', { name: /Override & retry/i })
    expect(retry).toBeDisabled()
    expect(retry).toHaveAttribute('title', 'Exhausted runs require an administrator to override the retry budget')
    expect(api.retry).not.toHaveBeenCalled()
  })

  it('lets an administrator explicitly extend the exhausted budget with an audited reason', async () => {
    auth.current = { isAdmin: true, username: 'admin' }
    const user = userEvent.setup()
    renderPage()

    const retryButton = await screen.findByRole('button', { name: /Override & retry/i })
    expect(retryButton).toBeEnabled()
    await user.click(retryButton)

    const dialog = await screen.findByRole('dialog')
    expect(within(dialog).getByText(/extends the budget to/i)).toBeInTheDocument()
    fireEvent.change(within(dialog).getByLabelText('Override reason'), { target: { value: 'fixed downstream config' } })
    const confirm = within(dialog).getByRole('button', { name: 'Override budget & retry' })
    expect(confirm).toBeEnabled()
    await user.click(confirm)

    await waitFor(() => expect(api.retry).toHaveBeenCalledWith(7, {
      overrideExhausted: true,
      reason: 'fixed downstream config',
    }))
  })

  it('only offers rerun for terminal runs', async () => {
    api.get.mockResolvedValue({
      ...exhaustedRun, status: 'RUNNING', publicStatus: 'RUNNING', deadLettered: false,
      deadLetteredAt: null, deadLetterReason: null, failureCategory: null, failureReason: null,
    })
    renderPage()

    const rerun = await screen.findByRole('button', { name: /Rerun as new/i })
    expect(rerun).toBeDisabled()
    expect(rerun).toHaveAttribute('title', 'Only terminal runs can be rerun')
    expect(screen.getByRole('button', { name: 'Cancel' })).toBeEnabled()
  })
})

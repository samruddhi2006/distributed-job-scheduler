import { beforeEach, describe, expect, it, vi } from 'vitest'
import { render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter } from 'react-router-dom'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { PrefsProvider } from '../lib/prefs'
import { ToastProvider } from '../components/ui'
import Failures from './Failures'

const api = vi.hoisted(() => ({
  failureSummary: vi.fn(),
  deadLetters: vi.fn(),
}))
vi.mock('../lib/api/resources', () => ({ runsApi: api }))

const summary = {
  totalAttemptFailures: 7,
  retriesScheduled: 4,
  noRetryFailures: 2,
  exhaustedFailures: 3,
  leaseExpiredAttempts: 1,
  deadLetteredRuns: 5,
  failedRuns: 1,
  exhaustedRuns: 4,
  retryingRuns: 6,
  failuresByCategory: [
    { category: 'TIMEOUT', count: 3 },
    { category: 'UNKNOWN', count: 4 },
  ],
  deadLettersByCategory: [{ category: 'PERMANENT', count: 5 }],
  generatedAt: '2026-12-20T10:15:00',
}

const deadLetterPage = {
  items: [{
    id: 12, jobId: 3, jobName: 'Nightly invoices', occurrenceKey: 'cron:2026-12-20T10:00Z',
    status: 'EXHAUSTED', publicStatus: 'FAILED', attemptCount: 4, maxAttempts: 4,
    failureCategory: 'PERMANENT', deadLettered: true, deadLetteredAt: '2026-12-20T10:05:00',
    deadLetterReason: 'attempt budget exhausted', failureReason: 'attempt budget exhausted',
  }],
  page: 0, size: 20, totalElements: 1, totalPages: 1,
}

function renderPage(initial = '/failures') {
  const qc = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  return render(
    <QueryClientProvider client={qc}>
      <PrefsProvider>
        <ToastProvider>
          <MemoryRouter initialEntries={[initial]}>
            <Failures />
          </MemoryRouter>
        </ToastProvider>
      </PrefsProvider>
    </QueryClientProvider>,
  )
}

describe('Failures page', () => {
  beforeEach(() => {
    localStorage.clear()
    vi.clearAllMocks()
    api.failureSummary.mockResolvedValue(summary)
    api.deadLetters.mockResolvedValue(deadLetterPage)
  })

  it('shows failure KPIs, category breakdowns and dead-letter reasons', async () => {
    renderPage()

    expect(await screen.findByText('Attempt failures')).toBeInTheDocument()
    const attemptsCard = screen.getByText('Attempt failures').closest<HTMLElement>('.stat')!
    expect(within(attemptsCard).getByText('7')).toBeInTheDocument()
    const deadCard = screen.getByText('Dead-lettered runs').closest<HTMLElement>('.stat')!
    expect(within(deadCard).getByText('5')).toBeInTheDocument()
    expect(within(deadCard).getByText('1 failed · 4 exhausted')).toBeInTheDocument()

    const failuresCard = screen.getByText('Failures by category').closest<HTMLElement>('.card')!
    expect(within(failuresCard).getByText('TIMEOUT')).toBeInTheDocument()
    expect(within(failuresCard).getByText('3')).toBeInTheDocument()

    const row = (await screen.findByText('Nightly invoices')).closest<HTMLElement>('tr')!
    expect(within(row).getByText('#12')).toBeInTheDocument()
    expect(within(row).getByText('PERMANENT')).toBeInTheDocument()
    expect(within(row).getByText('attempt budget exhausted')).toBeInTheDocument()
    expect(within(row).getByRole('link', { name: 'Open run' })).toHaveAttribute('href', '/runs/12')
    expect(api.deadLetters).toHaveBeenCalledWith({ failureCategory: undefined, jobId: undefined, page: 0, size: 20 })
  })

  it('refetches dead letters with category and job filters', async () => {
    const user = userEvent.setup()
    renderPage('/failures?jobId=3')

    await screen.findByText('Nightly invoices')
    expect(api.deadLetters).toHaveBeenLastCalledWith(expect.objectContaining({ jobId: 3 }))

    await user.selectOptions(screen.getByLabelText('Failure category filter'), 'PERMANENT')
    await waitFor(() => expect(api.deadLetters).toHaveBeenLastCalledWith({
      failureCategory: 'PERMANENT', jobId: 3, page: 0, size: 20,
    }))

    await user.click(screen.getByRole('button', { name: 'Clear all' }))
    await waitFor(() => expect(api.deadLetters).toHaveBeenLastCalledWith({
      failureCategory: undefined, jobId: undefined, page: 0, size: 20,
    }))
  })
})

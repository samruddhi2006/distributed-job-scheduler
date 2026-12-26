import { beforeEach, describe, expect, it, vi } from 'vitest'
import { render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter } from 'react-router-dom'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { PrefsProvider } from '../lib/prefs'
import { ToastProvider } from '../components/ui'
import Attempts from './Attempts'

const api = vi.hoisted(() => ({ search: vi.fn() }))
vi.mock('../lib/api/resources', () => ({ attemptsApi: api }))

const page = {
  items: [{
    id: 22, runId: 12, jobId: 3, attemptNumber: 2, workerId: 5, status: 'TIMED_OUT',
    failureCategory: 'LEASE_EXPIRED', retryDecision: 'EXHAUSTED', leaseExpired: true,
    errorCode: 'LEASE_LOST', startedAt: '2026-12-20T10:00:00', endedAt: '2026-12-20T10:02:00',
    durationMs: 120000,
  }],
  page: 0, size: 20, totalElements: 1, totalPages: 1,
}

function renderPage() {
  const qc = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  return render(
    <QueryClientProvider client={qc}>
      <PrefsProvider>
        <ToastProvider>
          <MemoryRouter initialEntries={['/attempts']}>
            <Attempts />
          </MemoryRouter>
        </ToastProvider>
      </PrefsProvider>
    </QueryClientProvider>,
  )
}

describe('Attempts page failure filters', () => {
  beforeEach(() => {
    localStorage.clear()
    vi.clearAllMocks()
    api.search.mockResolvedValue(page)
  })

  it('shows classification diagnostics and forwards category/lease filters', async () => {
    const user = userEvent.setup()
    renderPage()

    const errorCode = await screen.findByText('LEASE_LOST')
    const row = errorCode.closest('tr')!
    expect(within(row).getByText('LEASE_EXPIRED')).toBeInTheDocument()
    expect(within(row).getByText('EXHAUSTED')).toBeInTheDocument()
    expect(within(row).getByText('lease expired')).toBeInTheDocument()

    await user.selectOptions(screen.getByLabelText('Attempt failure category filter'), 'LEASE_EXPIRED')
    await user.selectOptions(screen.getByLabelText('Lease expiry filter'), 'true')

    await waitFor(() => expect(api.search).toHaveBeenLastCalledWith(expect.objectContaining({
      failureCategory: 'LEASE_EXPIRED', leaseExpired: true, page: 0, size: 20,
    })))
  }, 10_000)
})

import { beforeEach, describe, expect, it, vi } from 'vitest'
import { render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter } from 'react-router-dom'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { PrefsProvider } from '../lib/prefs'
import { ToastProvider } from '../components/ui'
import Runs from './Runs'

const api = vi.hoisted(() => ({ search: vi.fn() }))
vi.mock('../lib/api/resources', () => ({ runsApi: api }))

const page = {
  items: [{
    id: 12, jobId: 3, jobName: 'Nightly invoices', occurrenceKey: 'cron:2026-12-20T10:00Z',
    status: 'EXHAUSTED', publicStatus: 'FAILED', attemptCount: 4, maxAttempts: 4,
    failureCategory: 'TIMEOUT', failureReason: 'HTTP 504 gateway timeout',
    deadLettered: true, deadLetteredAt: '2026-12-20T10:05:00',
    createdAt: '2026-12-20T10:00:00', updatedAt: '2026-12-20T10:05:00',
  }],
  page: 0, size: 20, totalElements: 1, totalPages: 1,
}

function renderPage(initial = '/runs') {
  const qc = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  return render(
    <QueryClientProvider client={qc}>
      <PrefsProvider>
        <ToastProvider>
          <MemoryRouter initialEntries={[initial]}>
            <Runs />
          </MemoryRouter>
        </ToastProvider>
      </PrefsProvider>
    </QueryClientProvider>,
  )
}

describe('Runs page recovery filters', () => {
  beforeEach(() => {
    localStorage.clear()
    vi.clearAllMocks()
    api.search.mockResolvedValue(page)
  })

  it('renders dead-letter classification and forwards failure/search/sort filters', async () => {
    const user = userEvent.setup()
    renderPage()

    const job = await screen.findByText('Nightly invoices')
    const row = job.closest('tr')!
    expect(within(row).getByText('dead-lettered')).toBeInTheDocument()
    expect(within(row).getByText('TIMEOUT')).toBeInTheDocument()
    expect(within(row).getByText('HTTP 504 gateway timeout')).toBeInTheDocument()

    await user.selectOptions(screen.getByLabelText('Failure category filter'), 'PERMANENT')
    await user.selectOptions(screen.getByLabelText('Dead-letter filter'), 'true')
    await user.type(screen.getByLabelText('Search runs'), 'nightly')
    await user.selectOptions(screen.getByLabelText('Sort runs by'), 'deadLetteredAt')
    await user.selectOptions(screen.getByLabelText('Sort direction'), 'asc')

    await waitFor(() => expect(api.search).toHaveBeenLastCalledWith(expect.objectContaining({
      failureCategory: 'PERMANENT',
      deadLettered: true,
      search: 'nightly',
      sort: 'deadLetteredAt',
      direction: 'asc',
      page: 0,
      size: 20,
    })))
  }, 10_000)

  it('clears all filters and refetches unfiltered runs', async () => {
    const user = userEvent.setup()
    renderPage('/runs?failureCategory=TIMEOUT&deadLettered=true')
    await screen.findByText('Nightly invoices')
    expect(api.search).toHaveBeenLastCalledWith(expect.objectContaining({
      failureCategory: 'TIMEOUT', deadLettered: true,
    }))

    await user.click(screen.getByRole('button', { name: 'Clear all' }))
    await waitFor(() => expect(api.search).toHaveBeenLastCalledWith(expect.objectContaining({
      failureCategory: undefined, deadLettered: undefined, page: 0, size: 20,
    })))
  })
})

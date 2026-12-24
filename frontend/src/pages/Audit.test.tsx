import { beforeEach, describe, expect, it, vi } from 'vitest'
import { render, screen } from '@testing-library/react'
import { MemoryRouter } from 'react-router-dom'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { PrefsProvider } from '../lib/prefs'
import Audit from './Audit'

const searchMock = vi.fn()
vi.mock('../lib/api/resources', () => ({
  auditApi: { search: (...args: unknown[]) => searchMock(...args) },
}))

function renderPage() {
  const qc = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  return render(
    <QueryClientProvider client={qc}>
      <PrefsProvider>
        <MemoryRouter initialEntries={['/audit']}>
          <Audit />
        </MemoryRouter>
      </PrefsProvider>
    </QueryClientProvider>,
  )
}

describe('Audit page', () => {
  beforeEach(() => searchMock.mockReset())

  it('renders audit rows with linked resources and detail', async () => {
    searchMock.mockResolvedValue({
      items: [{
        id: 1, createdAt: '2026-10-17T10:00:00', actor: 'admin', action: 'job.create',
        resourceType: 'job', resourceId: '9', detail: 'name=demo', requestId: 'req-12345678',
      }],
      page: 0, size: 20, totalElements: 1, totalPages: 1,
    })
    renderPage()

    expect(await screen.findByText('job.create')).toBeInTheDocument()
    expect(screen.getByText('job #9')).toHaveAttribute('href', '/jobs/9')
    expect(screen.getByText('name=demo')).toBeInTheDocument()
  })

  it('shows the empty state when no events match', async () => {
    searchMock.mockResolvedValue({ items: [], page: 0, size: 20, totalElements: 0, totalPages: 0 })
    renderPage()

    expect(await screen.findByText('No audit events match')).toBeInTheDocument()
  })
})

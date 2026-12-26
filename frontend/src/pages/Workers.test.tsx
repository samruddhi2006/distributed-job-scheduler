import { describe, expect, it, vi } from 'vitest'
import { render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter } from 'react-router-dom'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { PrefsProvider } from '../lib/prefs'
import { ToastProvider } from '../components/ui'
import Workers from './Workers'

const api = vi.hoisted(() => ({
  list: vi.fn(),
  enable: vi.fn(),
  disable: vi.fn(),
  drain: vi.fn(),
  deregister: vi.fn(),
}))
vi.mock('../lib/api/resources', () => ({ workersApi: api }))
vi.mock('../lib/auth', () => ({ useAuth: () => ({ isAdmin: true }) }))

function renderPage() {
  const qc = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  return render(
    <QueryClientProvider client={qc}>
      <PrefsProvider>
        <ToastProvider>
          <MemoryRouter initialEntries={['/workers']}>
            <Workers />
          </MemoryRouter>
        </ToastProvider>
      </PrefsProvider>
    </QueryClientProvider>,
  )
}

const rows = {
  items: [
    {
      id: 1, workerName: 'alpha', host: '10.0.0.1', port: 8081, status: 'ACTIVE',
      enabled: true, draining: false, liveness: 'ONLINE', heartbeatAgeSeconds: 4,
      lastHeartbeat: '2026-12-19T13:00:00', maxConcurrency: 2,
    },
    {
      id: 2, workerName: 'beta', host: '10.0.0.2', port: 8082, status: 'OFFLINE',
      enabled: false, draining: false, liveness: 'OFFLINE', heartbeatAgeSeconds: 900,
      lastHeartbeat: '2026-12-19T12:45:00', maxConcurrency: null,
    },
  ],
  page: 0, size: 20, totalElements: 2, totalPages: 1,
}

describe('Workers page lifecycle controls', () => {
  it('shows separated liveness, heartbeat age and capacity with role-appropriate actions', async () => {
    api.list.mockResolvedValue(rows)
    renderPage()

    const alpha = (await screen.findByText('alpha')).closest('tr')!
    expect(within(alpha).getByText('● ONLINE')).toBeInTheDocument()
    expect(within(alpha).getByText('4s ago')).toBeInTheDocument()
    expect(within(alpha).getByText('2')).toBeInTheDocument()
    expect(within(alpha).getByRole('button', { name: 'Drain' })).toBeInTheDocument()
    expect(within(alpha).getByRole('button', { name: 'Disable' })).toBeInTheDocument()
    expect(within(alpha).queryByRole('button', { name: 'Enable' })).toBeNull()

    const beta = screen.getByText('beta').closest('tr')!
    expect(within(beta).getByText('✕ OFFLINE')).toBeInTheDocument()
    expect(within(beta).getByText('∞')).toBeInTheDocument()
    expect(within(beta).getByRole('button', { name: 'Enable' })).toBeInTheDocument()
    expect(within(beta).queryByRole('button', { name: 'Drain' })).toBeNull()
  })

  it('calls the enable endpoint for a disabled worker', async () => {
    api.list.mockResolvedValue(rows)
    api.enable.mockResolvedValue({ ...rows.items[1], enabled: true })
    const user = userEvent.setup()
    renderPage()

    const beta = (await screen.findByText('beta')).closest('tr')!
    await user.click(within(beta).getByRole('button', { name: 'Enable' }))

    expect(api.enable).toHaveBeenCalledWith(2)
  })
})

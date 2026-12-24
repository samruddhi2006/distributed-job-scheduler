import { describe, expect, it, vi } from 'vitest'
import { render, screen } from '@testing-library/react'
import { MemoryRouter } from 'react-router-dom'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { PrefsProvider } from '../lib/prefs'
import { ToastProvider } from '../components/ui'
import Users from './Users'

const { listMock } = vi.hoisted(() => ({ listMock: vi.fn() }))
vi.mock('../lib/api/resources', () => ({
  usersApi: { list: (...args: unknown[]) => listMock(...args), update: vi.fn() },
}))

const { useAuthMock } = vi.hoisted(() => ({
  useAuthMock: vi.fn(() => ({ username: 'admin', role: 'ADMIN', isAdmin: true })),
}))
vi.mock('../lib/auth', () => ({ useAuth: () => useAuthMock() }))

function renderPage() {
  const qc = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  return render(
    <QueryClientProvider client={qc}>
      <PrefsProvider>
        <ToastProvider>
          <MemoryRouter initialEntries={['/users']}>
            <Users />
          </MemoryRouter>
        </ToastProvider>
      </PrefsProvider>
    </QueryClientProvider>,
  )
}

const rows = {
  items: [
    { id: 1, username: 'admin', role: 'ADMIN', enabled: true, createdAt: '2026-10-01T10:00:00', lastLoginAt: '2026-10-17T09:00:00' },
    { id: 2, username: 'bob', role: 'OPERATOR', enabled: false, createdAt: '2026-10-02T10:00:00', lastLoginAt: null },
  ],
  page: 0, size: 20, totalElements: 2, totalPages: 1,
}

describe('Users page', () => {
  it('renders accounts with roles and status', async () => {
    listMock.mockResolvedValue(rows)
    renderPage()

    expect(await screen.findByText('admin')).toBeInTheDocument()
    expect(screen.getByText('bob')).toBeInTheDocument()
    expect(screen.getByLabelText('Role for bob')).toHaveValue('OPERATOR')
    expect(screen.getByRole('button', { name: 'Enable' })).toBeInTheDocument()
  })

  it('protects your own account from demote/disable in the UI', async () => {
    listMock.mockResolvedValue(rows)
    renderPage()

    expect(await screen.findByText('admin')).toBeInTheDocument()
    expect(screen.getByLabelText('Role for admin')).toBeDisabled()
    expect(screen.getByText('you')).toBeInTheDocument()
  })
})

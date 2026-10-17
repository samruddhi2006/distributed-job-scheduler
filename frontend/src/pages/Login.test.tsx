import { describe, expect, it, vi } from 'vitest'
import { fireEvent, render, screen } from '@testing-library/react'
import { MemoryRouter } from 'react-router-dom'
import { ApiError } from '../lib/api/types'
import Login from './Login'

const { loginMock } = vi.hoisted(() => ({ loginMock: vi.fn() }))
vi.mock('../lib/auth', () => ({
  useAuth: () => ({ login: loginMock, sessionExpired: false }),
}))

function renderPage() {
  return render(
    <MemoryRouter initialEntries={['/login']}>
      <Login />
    </MemoryRouter>,
  )
}

// Note: no beforeEach(mockClear/mockReset) here — Vitest 5.0.4 reports the
// mock's rejected value as a test failure when the mock is cleared between
// tests; each test sets its own implementation instead.
describe('Login page', () => {
  it('shows the invalid-credentials message on a 401', async () => {
    loginMock.mockRejectedValue(new ApiError(401, 'Invalid username or password'))
    renderPage()
    fireEvent.change(screen.getByLabelText('Username'), { target: { value: 'admin' } })
    fireEvent.change(screen.getByLabelText('Password'), { target: { value: 'nope' } })
    fireEvent.click(screen.getByRole('button', { name: /sign in/i }))

    expect(await screen.findByRole('alert')).toHaveTextContent('Invalid username or password.')
  })

  it('shows the disabled-account message on a 403', async () => {
    loginMock.mockRejectedValue(new ApiError(403, "Account 'bob' is disabled; contact an administrator"))
    renderPage()
    fireEvent.change(screen.getByLabelText('Username'), { target: { value: 'bob' } })
    fireEvent.change(screen.getByLabelText('Password'), { target: { value: 'Passw0rd!' } })
    fireEvent.click(screen.getByRole('button', { name: /sign in/i }))

    expect(await screen.findByRole('alert')).toHaveTextContent('is disabled')
  })
})

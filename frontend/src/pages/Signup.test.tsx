import { describe, expect, it, vi } from 'vitest'
import { fireEvent, render, screen, waitFor } from '@testing-library/react'
import { MemoryRouter, Route, Routes } from 'react-router-dom'
import { ApiError } from '../lib/api/types'
import Signup from './Signup'

const { signupMock } = vi.hoisted(() => ({ signupMock: vi.fn() }))
vi.mock('../lib/auth', () => ({
  useAuth: () => ({ signup: signupMock }),
}))

function renderPage() {
  return render(
    <MemoryRouter initialEntries={['/signup']}>
      <Routes>
        <Route path="/signup" element={<Signup />} />
        <Route path="/" element={<div>HOME</div>} />
      </Routes>
    </MemoryRouter>,
  )
}

function fill(username: string, password: string, confirm: string) {
  // The password field's label includes the policy hint, so match by prefix.
  fireEvent.change(screen.getByLabelText('Username'), { target: { value: username } })
  fireEvent.change(screen.getByLabelText(/^Password/), { target: { value: password } })
  fireEvent.change(screen.getByLabelText(/^Confirm password/), { target: { value: confirm } })
}

// No beforeEach(mockClear) — see Login.test.tsx for the Vitest 5.0.4 note.
describe('Signup page', () => {
  it('rejects mismatched passwords without calling the API', async () => {
    renderPage()
    fill('alice', 'Passw0rd!', 'Passw0rd?')
    fireEvent.click(screen.getByRole('button', { name: /create account/i }))

    expect(await screen.findByText('Passwords do not match.')).toBeInTheDocument()
    expect(signupMock).not.toHaveBeenCalled()
  })

  it('signs up and lands on the app', async () => {
    signupMock.mockResolvedValue(undefined)
    renderPage()
    fill('alice', 'Passw0rd!', 'Passw0rd!')
    fireEvent.click(screen.getByRole('button', { name: /create account/i }))

    await waitFor(() => expect(signupMock).toHaveBeenCalledWith({ username: 'alice', password: 'Passw0rd!' }))
    expect(await screen.findByText('HOME')).toBeInTheDocument()
  })

  it('surfaces a disabled-signup error from the server', async () => {
    signupMock.mockRejectedValue(new ApiError(403, 'Signup is disabled on this deployment; ask an admin to create an account'))
    renderPage()
    fill('alice', 'Passw0rd!', 'Passw0rd!')
    fireEvent.click(screen.getByRole('button', { name: /create account/i }))

    expect(await screen.findByRole('alert')).toHaveTextContent('Signup is disabled')
    expect(screen.queryByText('HOME')).not.toBeInTheDocument()
  })
})

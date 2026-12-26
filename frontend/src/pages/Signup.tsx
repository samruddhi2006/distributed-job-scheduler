import { useState } from 'react'
import type { FormEvent } from 'react'
import { Link, useNavigate } from 'react-router-dom'
import { useAuth } from '../lib/auth'
import { ApiError } from '../lib/api/types'

export default function Signup() {
  const { signup } = useAuth()
  const navigate = useNavigate()
  const [username, setUsername] = useState('')
  const [password, setPassword] = useState('')
  const [confirm, setConfirm] = useState('')
  const [show, setShow] = useState(false)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState<string | null>(null)

  async function submit(e: FormEvent) {
    e.preventDefault()
    if (busy) return
    if (password !== confirm) {
      setError('Passwords do not match.')
      return
    }
    setBusy(true)
    setError(null)
    // Successful signup signs you straight in (the response carries a token).
    try {
      await signup({ username, password })
      navigate('/', { replace: true })
    } catch (err) {
      setError(err instanceof ApiError ? err.message : 'Signup failed.')
    } finally {
      setBusy(false)
    }
  }

  return (
    <div className="login-wrap">
      <div className="card">
        <h1>◈ Create account</h1>
        <p className="muted">
          New accounts are operators: they can watch runs and trigger/retry/cancel them.
          On a fresh deployment the very first account becomes the admin.
        </p>
        <form onSubmit={submit}>
          <label className="field">
            <span className="field-label">Username</span>
            <input value={username} onChange={(e) => setUsername(e.target.value)}
              autoComplete="username" minLength={3} maxLength={32}
              pattern="[A-Za-z0-9._\-]+" title="Letters, digits, dot, underscore, dash" required />
          </label>
          <label className="field">
            <span className="field-label">Password</span>
            <input
              type={show ? 'text' : 'password'}
              value={password} onChange={(e) => setPassword(e.target.value)}
              autoComplete="new-password" minLength={8} maxLength={72} required
            />
            <span className="field-hint">8–72 characters with at least one letter and one digit, and must differ from your username.</span>
          </label>
          <label className="field">
            <span className="field-label">Confirm password</span>
            <input
              type={show ? 'text' : 'password'}
              value={confirm} onChange={(e) => setConfirm(e.target.value)}
              autoComplete="new-password" required
            />
          </label>
          <label>
            <input type="checkbox" checked={show} onChange={(e) => setShow(e.target.checked)} /> Show passwords
          </label>
          {error && <p role="alert" className="field-error">{error}</p>}
          <p><button className="btn primary" type="submit" disabled={busy}>{busy ? 'Creating account…' : 'Create account'}</button></p>
        </form>
        <p className="muted">Already have an account? <Link to="/login">Sign in</Link></p>
      </div>
    </div>
  )
}

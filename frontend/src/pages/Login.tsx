import { useState } from 'react'
import type { FormEvent } from 'react'
import { Link, useNavigate, useLocation } from 'react-router-dom'
import { useAuth } from '../lib/auth'
import { ApiError } from '../lib/api/types'

export default function Login() {
  const { login, sessionExpired } = useAuth()
  const navigate = useNavigate()
  const location = useLocation() as { state?: { from?: string } }
  const [username, setUsername] = useState('')
  const [password, setPassword] = useState('')
  const [show, setShow] = useState(false)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState<string | null>(null)

  async function submit(e: FormEvent) {
    e.preventDefault()
    if (busy) return
    setBusy(true)
    setError(null)
    // The API call issues the session token; nothing is stored until it works.
    try {
      await login({ username, password })
      navigate(location.state?.from ?? '/', { replace: true })
    } catch (err) {
      setError(err instanceof ApiError && err.status === 401
        ? 'Invalid username or password.'
        : err instanceof ApiError && err.status === 403 ? err.message
          : err instanceof ApiError ? err.message : 'Login failed.')
    } finally {
      setBusy(false)
    }
  }

  return (
    <div className="login-wrap">
      <div className="card">
        <h1>◈ FlowOps</h1>
        <p className="muted">Sign in to FlowOps, the distributed job scheduler console.</p>
        {sessionExpired && <p role="alert" className="field-error">Session expired — please sign in again.</p>}
        <form onSubmit={submit}>
          <label className="field">
            <span className="field-label">Username</span>
            <input value={username} onChange={(e) => setUsername(e.target.value)} autoComplete="username" required />
          </label>
          <label className="field">
            <span className="field-label">Password</span>
            <input
              type={show ? 'text' : 'password'}
              value={password} onChange={(e) => setPassword(e.target.value)}
              autoComplete="current-password" required
            />
          </label>
          <label>
            <input type="checkbox" checked={show} onChange={(e) => setShow(e.target.checked)} /> Show password
          </label>
          {error && <p role="alert" className="field-error">{error}</p>}
          <p><button className="btn primary" type="submit" disabled={busy}>{busy ? 'Signing in…' : 'Sign in'}</button></p>
        </form>
        <p className="muted">No account? <Link to="/signup">Create one</Link> — new accounts start as operators; the first-ever account becomes an admin.</p>
      </div>
    </div>
  )
}

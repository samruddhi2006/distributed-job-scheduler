import { useState } from 'react'
import type { FormEvent } from 'react'
import { useQuery } from '@tanstack/react-query'
import { authApi, monitoringApi } from '../lib/api/resources'
import { useAuth } from '../lib/auth'
import { usePrefs } from '../lib/prefs'
import { Field } from '../components/ui'
import { PageHeader } from '../components/layout'
import { errorMessage } from '../lib/api/client'
import { fmtTime } from '../lib/format'

export default function Settings() {
  const { username, role } = useAuth()
  const { theme, toggleTheme, pageSize, setPageSize, refreshMs, setRefreshMs } = usePrefs()
  const info = useQuery({ queryKey: ['monitoring', 'summary'], queryFn: monitoringApi.summary })

  const [current, setCurrent] = useState('')
  const [next, setNext] = useState('')
  const [confirm, setConfirm] = useState('')
  const [pwBusy, setPwBusy] = useState(false)
  const [pwError, setPwError] = useState<string | null>(null)
  const [pwDone, setPwDone] = useState(false)

  async function changePassword(e: FormEvent) {
    e.preventDefault()
    if (pwBusy) return
    if (next !== confirm) {
      setPwError('New passwords do not match.')
      return
    }
    setPwBusy(true)
    setPwError(null)
    setPwDone(false)
    try {
      await authApi.changePassword(current, next)
      setCurrent(''); setNext(''); setConfirm('')
      setPwDone(true)
    } catch (err) {
      setPwError(errorMessage(err))
    } finally {
      setPwBusy(false)
    }
  }

  return (
    <>
      <PageHeader title="Settings" sub="Your session and local display preferences — nothing here changes scheduler behavior." />
      <div className="card">
        <h3>Session</h3>
        <p>Signed in as <b>{username}</b>{role && <> with role <b>{role}</b></>}. The session token is held in memory only — a page refresh requires re-login, and signing out revokes it server-side.</p>
      </div>
      <div className="card">
        <h3>Change password</h3>
        <p className="muted">Changes take effect immediately. All your other sessions are signed out; this one stays active.</p>
        <form onSubmit={changePassword}>
          <Field label="Current password">
            <input type="password" value={current} onChange={(e) => setCurrent(e.target.value)}
              autoComplete="current-password" required />
          </Field>
          <Field label="New password" hint="8–72 characters with at least one letter and one digit, and must differ from your username.">
            <input type="password" value={next} onChange={(e) => setNext(e.target.value)}
              autoComplete="new-password" minLength={8} maxLength={72} required />
          </Field>
          <Field label="Confirm new password">
            <input type="password" value={confirm} onChange={(e) => setConfirm(e.target.value)}
              autoComplete="new-password" required />
          </Field>
          {pwError && <p role="alert" className="field-error">{pwError}</p>}
          {pwDone && <p role="status">Password changed — your other sessions were signed out.</p>}
          <p><button className="btn primary" type="submit" disabled={pwBusy}>{pwBusy ? 'Changing…' : 'Change password'}</button></p>
        </form>
      </div>
      <div className="card">
        <h3>Display</h3>
        <Field label="Theme">
          <select value={theme} onChange={toggleTheme} aria-label="Theme">
            <option value="light">Light</option><option value="dark">Dark</option>
          </select>
        </Field>
        <Field label="Default table page size">
          <select value={pageSize} onChange={(e) => setPageSize(Number(e.target.value))} aria-label="Page size">
            {[10, 20, 50].map((n) => <option key={n} value={n}>{n}</option>)}
          </select>
        </Field>
        <Field label="Live refresh interval" hint="Polling for run detail, workers and monitoring.">
          <select value={refreshMs} onChange={(e) => setRefreshMs(Number(e.target.value))} aria-label="Refresh interval">
            <option value={5000}>5 s</option><option value={15000}>15 s</option>
            <option value={30000}>30 s</option><option value={60000}>60 s</option>
          </select>
        </Field>
        <p className="muted">Job times are always shown in UTC with an explicit label; this preference never changes a job's configured timezone.</p>
      </div>
      <div className="card">
        <h3>Backend</h3>
        {info.isPending ? <p className="muted">Checking connectivity…</p> :
          info.isError ? <p role="alert">Backend unreachable: {info.error.message}</p> : (
            <dl className="kv">
              <dt>Connectivity</dt><dd>● reachable (same-origin /api)</dd>
              <dt>Dispatch mode</dt><dd>{info.data.dispatchMode}</dd>
              <dt>Server time</dt><dd>{fmtTime(info.data.serverTime)}</dd>
            </dl>
          )}
        <p className="muted">Docs: API contracts (<span className="mono">docs/api.md</span>), runbook (<span className="mono">docs/operations.md</span>), security baseline (<span className="mono">docs/security.md</span>).</p>
      </div>
    </>
  )
}

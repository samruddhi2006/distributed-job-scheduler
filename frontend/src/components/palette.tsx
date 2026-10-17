import { useEffect, useMemo, useState } from 'react'
import { useNavigate } from 'react-router-dom'
import { Dialog } from './ui'
import { useAuth } from '../lib/auth'

// Linear-style command palette: Ctrl+K jumps anywhere, `r 123` / `j 9` deep-links.
const pages = [
  { label: 'Go: Overview', to: '/' },
  { label: 'Go: Jobs', to: '/jobs' },
  { label: 'Go: New job', to: '/jobs/new' },
  { label: 'Go: Runs', to: '/runs' },
  { label: 'Go: Failed runs', to: '/runs?status=FAILED' },
  { label: 'Go: Queued runs', to: '/runs?status=QUEUED' },
  { label: 'Go: Attempts', to: '/attempts' },
  { label: 'Go: Workers', to: '/workers' },
  { label: 'Go: Legacy executions', to: '/executions' },
  { label: 'Go: Monitoring', to: '/monitoring' },
  { label: 'Go: Audit log', to: '/audit' },
  { label: 'Go: Users', to: '/users' },
  { label: 'Go: Settings', to: '/settings' },
]

// Journey destinations the backend restricts to ADMIN; hidden from operators.
const adminOnlyPaths = new Set(['/jobs/new', '/audit', '/users'])

// Pure + unit-tested: `r 123` / `j 9` deep-links, otherwise substring match.
export function resolveCommands(q: string): Array<{ label: string; to: string }> {
  const needle = q.trim().toLowerCase()
  const idMatch = needle.match(/^[rj]\s*(\d+)$/)
  if (idMatch) {
    const id = idMatch[1]
    return [{
      label: needle.startsWith('r') ? `Open run #${id}` : `Open job #${id}`,
      to: needle.startsWith('r') ? `/runs/${id}` : `/jobs/${id}`,
    }]
  }
  if (!needle) return [...pages]
  return pages.filter((p) => p.label.toLowerCase().includes(needle))
}

export function CommandPalette() {
  const { isAdmin } = useAuth()
  const [open, setOpen] = useState(false)
  const [q, setQ] = useState('')
  const [hi, setHi] = useState(0)
  const navigate = useNavigate()

  useEffect(() => {
    const onKey = (e: KeyboardEvent) => {
      if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === 'k') {
        e.preventDefault()
        setOpen((o) => !o)
        setQ('')
        setHi(0)
      }
    }
    window.addEventListener('keydown', onKey)
    return () => window.removeEventListener('keydown', onKey)
  }, [])

  const results = useMemo(
    () => resolveCommands(q).filter((r) => isAdmin || !adminOnlyPaths.has(r.to)),
    [q, isAdmin],
  )
  const shown = hi >= results.length ? 0 : hi

  if (!open) return null
  function go(to: string) {
    setOpen(false)
    navigate(to)
  }

  return (
    <Dialog title="Jump to… (Ctrl+K)" onClose={() => setOpen(false)}>
      <div className="dialog-body">
        <input
          autoFocus
          placeholder="Type a page, or “r 123” / “j 9”…"
          value={q}
          onChange={(e) => { setQ(e.target.value); setHi(0) }}
          onKeyDown={(e) => {
            if (e.key === 'ArrowDown') { e.preventDefault(); setHi((h) => Math.min(h + 1, results.length - 1)) }
            if (e.key === 'ArrowUp') { e.preventDefault(); setHi((h) => Math.max(h - 1, 0)) }
            if (e.key === 'Enter' && results[shown]) go(results[shown].to)
          }}
          style={{ width: '100%' }}
          aria-label="Command input"
        />
        <div className="palette-list" role="listbox" style={{ marginTop: 8 }}>
          {results.length === 0 && <p className="muted">No matches.</p>}
          {results.map((r, i) => (
            <button key={r.label} role="option" aria-selected={i === shown}
              className={`palette-item${i === shown ? ' active' : ''}`}
              onMouseEnter={() => setHi(i)} onClick={() => go(r.to)}>
              {r.label}
            </button>
          ))}
        </div>
      </div>
    </Dialog>
  )
}

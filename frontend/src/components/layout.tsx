import { NavLink, Outlet, useLocation, useNavigate } from 'react-router-dom'
import type { ReactNode } from 'react'
import { useQuery } from '@tanstack/react-query'
import { monitoringApi } from '../lib/api/resources'
import { Ticker } from './ui'
import { useAuth } from '../lib/auth'
import { usePrefs } from '../lib/prefs'
import { useState } from 'react'

import { CancelIcon, CheckIcon, ClockIcon, JobsIcon, PlayIcon, WorkersIcon, MoonIcon, SunIcon } from './icons'
import { CommandPalette } from './palette'

interface NavItem {
  to: string
  label: string
  icon: ReactNode
  end?: boolean
  adminOnly?: boolean
  description?: string
}

// ── Sidebar navigation hierarchy ────────────────────────────────────

// Entries that correspond to real, rendered routes only.
const navMain: NavItem[] = [
  { to: '/', label: 'Overview', icon: JobsIcon as unknown as ReactNode },
  { to: '/jobs', label: 'Jobs', icon: JobsIcon as unknown as ReactNode },
  { to: '/runs', label: 'Runs', icon: ClockIcon as unknown as ReactNode },
  { to: '/attempts', label: 'Attempts', icon: CancelIcon as unknown as ReactNode },
  { to: '/workers', label: 'Workers', icon: WorkersIcon as unknown as ReactNode },
  { to: '/executions', label: 'Executions', icon: CheckIcon as unknown as ReactNode },
]

// Administration entries (admin-only).
const navAdmin: NavItem[] = [
  { to: '/audit', label: 'Audit log', icon: CheckIcon as unknown as ReactNode, adminOnly: true },
  { to: '/users', label: 'Users', icon: CheckIcon as unknown as ReactNode, adminOnly: true },
  { to: '/jobs/new', label: 'New job', icon: PlayIcon as unknown as ReactNode, adminOnly: true },
]

// System entries.
const navSystem: NavItem[] = [
  { to: '/settings', label: 'Settings', icon: PlayIcon as unknown as ReactNode },
  { to: '/monitoring', label: 'Monitoring', icon: ClockIcon as unknown as ReactNode },
]

// ── Breadcrumb labels ────────────────────────────────────────────

// Human labels for breadcrumb segments; ids render as "#id".
const CRUMBS: Record<string, string> = {
  jobs: 'Jobs',
  runs: 'Runs',
  attempts: 'Attempts',
  workers: 'Workers',
  executions: 'Executions',
  monitoring: 'Monitoring',
  audit: 'Audit log',
  users: 'Users',
  settings: 'Settings',
  new: 'New',
  edit: 'Edit',
}

// ── UI helpers ────────────────────────────────────────────────────

function labelFor(seg: string): string {
  if (/^\d+$/.test(seg)) return `#${seg}`
  return CRUMBS[seg] ?? seg
}

function Breadcrumbs() {
  const { pathname } = useLocation()
  const parts = pathname.split('/').filter(Boolean)
  if (parts.length === 0) return null
  return (
    <nav className="breadcrumb" aria-label="Breadcrumb">
      <NavLink to="/">Overview</NavLink>
      {parts.map((seg, i) => {
        const to = '/' + parts.slice(0, i + 1).join('/')
        const last = i === parts.length - 1
        return (
          <span key={to} style={{ display: 'inline-flex', gap: 6, alignItems: 'center' }}>
            {last ? <span aria-current="page">{labelFor(seg)}</span> : <NavLink to={to}>{labelFor(seg)}</NavLink>}
          </span>
        )
      })}
    </nav>
  )
}

// ── Application shell ─────────────────────────────────────────────

export function AppShell() {
  const { username, role, isAdmin, logout } = useAuth()
  const { theme, toggleTheme } = usePrefs()
  const [open, setOpen] = useState(false)
  const navigate = useNavigate()
  const alertsQuery = useQuery({
    queryKey: ['monitoring', 'ticker'],
    queryFn: monitoringApi.summary,
    refetchInterval: 30000,
    retry: 0,
  })
  const s = alertsQuery.data
  const ticker: string[] = []
  if (s) {
    if (s.oldestDueAgeSeconds > 900) ticker.push(`queue stall — oldest due run waits ${s.oldestDueAgeSeconds}s`)
    if (s.maxHeartbeatAgeSeconds > 90) ticker.push(`worker silent — stalest heartbeat ${s.maxHeartbeatAgeSeconds}s`)
    if (s.dispatchMode === 'legacy') ticker.push('dispatch mode LEGACY — run rows are consumed as legacy history')
    if (s.dispatchMode === 'shadow') ticker.push('dispatch mode SHADOW — new path materializes runs but never executes')
  }

  const location = useLocation()
const renderNav = (items: NavItem[]) =>
    items.filter((n) => !n.adminOnly || isAdmin).map((n) => {
      const isMatch = location.pathname === n.to
      return (
        <NavLink
          key={n.to}
          to={n.to}
          end={n.end}
          className={`navlink ${isMatch ? 'navlink-active' : ''}`}
          onClick={() => setOpen(false)}
          style={{ cursor: 'pointer' }}
        >
          <span className="navicon" aria-hidden>
            {n.icon as ReactNode}
          </span>{n.label}
        </NavLink>
      )
    })

  return (
    <div className="shell">
      <a href="#main-content" className="sr-only">Skip to main content</a>
      <aside className={`sidebar${open ? ' open' : ''}`} aria-label="Main navigation container">
        <div className="brand">
          <span className="brand-mark" aria-hidden>◈</span>
          <span>
            <span className="brand-name">FlowOps</span>
            <span className="brand-sub" style={{ display: 'block' }}>Operations console</span>
          </span>
        </div>
        <nav aria-label="Main" style={{ overflowY: 'auto', flex: 1 }}>
          <div className="navsection">Navigation</div>
          {renderNav(navMain)}
          {isAdmin && <div className="navsection">Administration</div>}
          {renderNav(navAdmin)}
          <div className="navsection">System</div>
          {renderNav(navSystem)}
        </nav>
        <div className="side-foot">
          <button className="btn sm ghost" onClick={toggleTheme} aria-label="Toggle theme" title="Toggle light / dark theme">
            {theme === 'light' ? <MoonIcon /> : <SunIcon />}
            {theme === 'light' ? 'Dark' : 'Light'}
          </button>
        </div>
      </aside>
      <div className="main">
        <header className="topbar">
          <button className="btn sm ghost menu" onClick={() => setOpen((o) => !o)} aria-label="Toggle navigation">
            <svg width={16} height={16} viewBox="0 0 24 24" stroke="currentColor" fill="none" strokeWidth={1.8} strokeLinecap="round" strokeLinejoin="round" aria-hidden>
              <path d="M3 6h18M3 12h18M3 18h18" />
            </svg>
          </button>
          <span className={`conn${alertsQuery.isSuccess ? '' : ' off'}`}
            title={alertsQuery.isSuccess ? 'Backend reachable via same-origin /api' : 'Backend unreachable — retrying'}>
            <span className="dot" aria-hidden />{alertsQuery.isSuccess ? 'connected' : 'offline'}
          </span>
          <span className="spacer" />
          <span className="kbd" title="Open the command palette (Ctrl+K)">Ctrl K</span>
          <span className="avatar-chip">
            <span className="avatar" aria-hidden>{username?.slice(0, 1) ?? '?'}</span>
            <span>{username}</span>
            {role && <span className="role-tag">{role}</span>}
          </span>
          <button
            className="btn sm ghost"
            onClick={() => { logout(false); navigate('/login') }}
          >
            Sign out
          </button>
        </header>
        {ticker.length > 0 && <Ticker items={ticker} />}
        <main className="content" id="main-content" tabIndex={-1}>
          <Breadcrumbs />
          <Outlet />
        </main>
        <CommandPalette />
      </div>
    </div>
  )
}

// ── Page header (reused across pages) ───────────────────────────

export function PageHeader({ title, sub, actions }: { title: string; sub?: string; actions?: ReactNode }) {
  return (
    <div className="pagehead">
      <div>
        <h1>{title}</h1>
        {sub && <p className="muted">{sub}</p>}
      </div>
      <div className="actions">{actions}</div>
    </div>
  )
}
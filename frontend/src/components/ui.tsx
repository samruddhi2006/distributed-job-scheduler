import { createContext, useCallback, useContext, useEffect, useMemo, useRef, useState } from 'react'
import type { ReactNode } from 'react'
import { errorMessage } from '../lib/api/client'
import { fmtRelative } from '../lib/format'

// Status badges: semantic color + text label, never color alone.
const tone: Record<string, string> = {
  ACTIVE: 'ok', SUCCEEDED: 'ok',
  PAUSED: 'warn', QUEUED: 'warn', CLAIMED: 'warn',
  RUNNING: 'info',
  FAILED: 'bad', OFFLINE: 'bad', TIMED_OUT: 'bad',
  INACTIVE: 'mute', CANCELLED: 'mute',
}

export function Badge({ value }: { value?: string | null }) {
  if (!value) return <span className="badge mute">—</span>
  return <span className={`badge ${tone[value] ?? 'mute'}`}>{value}</span>
}

export function Loading({ label = 'Loading…' }: { label?: string }) {
  return (
    <div className="state" role="status" aria-live="polite">
      <div className="skeleton-row" /><div className="skeleton-row" /><div className="skeleton-row short" />
      <span className="sr-only">{label}</span>
    </div>
  )
}

export function Empty({ title, hint, action }: { title: string; hint?: string; action?: ReactNode }) {
  return (
    <div className="state">
      <h3>{title}</h3>
      {hint && <p className="muted">{hint}</p>}
      {action}
    </div>
  )
}

export function ErrorState({ error, onRetry }: { error: unknown; onRetry?: () => void }) {
  return (
    <div className="state error" role="alert">
      <h3>Something went wrong</h3>
      <p className="muted">{errorMessage(error)}</p>
      {onRetry && <button className="btn" onClick={onRetry}>Retry</button>}
    </div>
  )
}

export function Pagination({ page, totalPages, totalElements, onPage }: {
  page: number; totalPages: number; totalElements: number; onPage: (p: number) => void
}) {
  return (
    <div className="pager">
      <span className="muted">{totalElements} item{totalElements === 1 ? '' : 's'} · page {page + 1} of {Math.max(1, totalPages)}</span>
      <div>
        <button className="btn sm" disabled={page <= 0} onClick={() => onPage(page - 1)}>← Prev</button>{' '}
        <button className="btn sm" disabled={page + 1 >= totalPages} onClick={() => onPage(page + 1)}>Next →</button>
      </div>
    </div>
  )
}

export function Field({ label, error, children, hint }: {
  label: string; error?: string; hint?: string; children: ReactNode
}) {
  return (
    <label className="field">
      <span className="field-label">{label}</span>
      {children}
      {hint && <span className="field-hint">{hint}</span>}
      {error && <span className="field-error" role="alert">{error}</span>}
    </label>
  )
}

// Accessible modal dialog: focus trap entry, Escape to close, labelled.
export function Dialog({ title, onClose, children, wide }: {
  title: string; onClose: () => void; children: ReactNode; wide?: boolean
}) {
  const ref = useRef<HTMLDivElement>(null)
  useEffect(() => {
    ref.current?.querySelector<HTMLElement>('button, input, select, textarea')?.focus()
    const onKey = (e: KeyboardEvent) => { if (e.key === 'Escape') onClose() }
    window.addEventListener('keydown', onKey)
    return () => window.removeEventListener('keydown', onKey)
  }, [onClose])
  return (
    <div className="overlay" onClick={onClose} role="presentation">
      <div
        ref={ref}
        className={`dialog${wide ? ' wide' : ''}`}
        role="dialog"
        aria-modal="true"
        aria-label={title}
        onClick={(e) => e.stopPropagation()}
      >
        <div className="dialog-head">
          <h2>{title}</h2>
          <button className="btn sm ghost" onClick={onClose} aria-label="Close dialog">✕</button>
        </div>
        {children}
      </div>
    </div>
  )
}

export function ConfirmDialog({ title, body, confirmLabel, danger, busy, onConfirm, onClose }: {
  title: string; body: ReactNode; confirmLabel: string; danger?: boolean;
  busy?: boolean; onConfirm: () => void; onClose: () => void
}) {
  return (
    <Dialog title={title} onClose={onClose}>
      <div className="dialog-body">{body}</div>
      <div className="dialog-foot">
        <button className="btn ghost" onClick={onClose} disabled={busy}>Cancel</button>
        <button className={`btn${danger ? ' danger' : ' primary'}`} onClick={onConfirm} disabled={busy}>
          {busy ? 'Working…' : confirmLabel}
        </button>
      </div>
    </Dialog>
  )
}

export function CopyButton({ value, label = 'Copy' }: { value: string; label?: string }) {
  return (
    <button
      className="btn sm ghost"
      title={value}
      onClick={(e) => {
        e.stopPropagation()
        void navigator.clipboard?.writeText(value).catch(() => undefined)
      }}
    >
      {label}
    </button>
  )
}

export function CodeBlock({ code, lang = 'text' }: { code?: string | null; lang?: string }) {
  if (!code) return <span className="muted">—</span>
  // textContent only: never render execution output as HTML.
  return <pre className="code" data-lang={lang}>{code}</pre>
}

// ── live relative clock (ticks every 30s, pauses offscreen via visibility) ──
export function LiveRelative({ iso }: { iso?: string | null }) {
  const [, setTick] = useState(0)
  useEffect(() => {
    if (!iso) return
    const id = window.setInterval(() => {
      if (!document.hidden) setTick((t) => t + 1)
    }, 30000)
    return () => window.clearInterval(id)
  }, [iso])
  return <span title={iso ?? ''}>{fmtRelative(iso)}</span>
}

// ── alert ticker (marquee strip for queue/worker warnings) ──
export function Ticker({ items }: { items: string[] }) {
  if (items.length === 0) return null
  return (
    <div className="ticker" role="status" aria-live="polite">
      <span>{items.map((t) => `⚠ ${t}`).join('  ///  ')}  ///  </span>
    </div>
  )
}

// ── sparkline: status mix as CSS bars (bad-heavy mixes read instantly) ──
export function Sparkline({ ok, bad, warn }: { ok: number; bad: number; warn: number }) {
  const total = Math.max(1, ok + bad + warn)
  const cells: Array<'ok' | 'bad' | 'warn'> = [
    ...Array(Math.round((ok / total) * 24)).fill('ok' as const),
    ...Array(Math.round((warn / total) * 24)).fill('warn' as const),
    ...Array(Math.round((bad / total) * 24)).fill('bad' as const),
  ]
  return (
    <div className="spark" role="img" aria-label={`${ok} ok, ${warn} pending, ${bad} failed`}>
      {cells.map((c, i) => <span key={i} className={c} style={{ height: `${30 + ((i * 37) % 70)}%` }} />)}
    </div>
  )
}

// ── toasts: explicit success/error after server confirmation only ──
interface Toast { id: number; kind: 'ok' | 'bad'; text: string }
const ToastContext = createContext<{ push: (kind: 'ok' | 'bad', text: string) => void } | null>(null)

export function ToastProvider({ children }: { children: ReactNode }) {
  const [toasts, setToasts] = useState<Toast[]>([])
  const push = useCallback((kind: 'ok' | 'bad', text: string) => {
    const id = Date.now() + Math.random()
    setToasts((t) => [...t.slice(-3), { id, kind, text }])
    window.setTimeout(() => setToasts((t) => t.filter((x) => x.id !== id)), 6000)
  }, [])
  const value = useMemo(() => ({ push }), [push])
  return (
    <ToastContext.Provider value={value}>
      {children}
      <div className="toasts" aria-live="polite">
        {toasts.map((t) => (
          <div key={t.id} className={`toast ${t.kind}`} role={t.kind === 'bad' ? 'alert' : 'status'}>{t.text}</div>
        ))}
      </div>
    </ToastContext.Provider>
  )
}

export function useToast() {
  const ctx = useContext(ToastContext)
  if (!ctx) throw new Error('useToast must be used inside ToastProvider')
  return ctx
}

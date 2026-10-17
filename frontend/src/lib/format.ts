// UTC-first timestamp + duration formatting. Technical timestamps always show
// the explicit offset; scheduled times show the job timezone alongside.
//
// The backend persists LocalDateTime values and serializes them as naive ISO
// strings WITHOUT an offset (e.g. "2026-10-17T12:32:45.366072"). Those wall
// times are always UTC (server runs UTC). `new Date(naive)` would parse them as
// the browser's LOCAL time, shifting every value by the viewer's UTC offset —
// in a +05:30 zone a 2-second-old heartbeat looks 5.5 hours stale. Normalize:
// if a timestamp carries no zone, treat it as UTC.

const ZONE_RE = /(?:Z|[+-]\d{2}:?\d{2})$/

export function parseServerTime(iso?: string | null): number {
  if (!iso) return NaN
  const s = iso.trim()
  return new Date(ZONE_RE.test(s) ? s : `${s}Z`).getTime()
}

export function fmtTime(iso?: string | null): string {
  if (!iso) return '—'
  const t = parseServerTime(iso)
  if (Number.isNaN(t)) return iso
  return new Date(t).toISOString().replace('T', ' ').replace('Z', ' UTC')
}

export function fmtRelative(iso?: string | null, nowMs = Date.now()): string {
  if (!iso) return '—'
  const t = parseServerTime(iso)
  if (Number.isNaN(t)) return iso
  const s = Math.max(0, Math.floor((nowMs - t) / 1000))
  if (s < 60) return `${s}s ago`
  if (s < 3600) return `${Math.floor(s / 60)}m ago`
  if (s < 86400) return `${Math.floor(s / 3600)}h ago`
  return `${Math.floor(s / 86400)}d ago`
}

export function fmtDuration(ms?: number | null): string {
  if (ms == null) return '—'
  if (ms < 1000) return `${ms} ms`
  if (ms < 60000) return `${(ms / 1000).toFixed(1)} s`
  return `${(ms / 60000).toFixed(1)} min`
}

export function heartbeatHealth(lastHeartbeat?: string | null, timeoutS = 90, nowMs = Date.now()): 'fresh' | 'stale' | 'unknown' {
  if (!lastHeartbeat) return 'unknown'
  const t = parseServerTime(lastHeartbeat)
  if (Number.isNaN(t)) return 'unknown'
  return nowMs - t <= timeoutS * 1000 ? 'fresh' : 'stale'
}

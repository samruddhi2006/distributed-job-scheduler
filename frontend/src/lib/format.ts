// UTC-first timestamp + duration formatting. Technical timestamps always show
// the explicit offset; scheduled times show the job timezone alongside.

export function fmtTime(iso?: string | null): string {
  if (!iso) return '—'
  const d = new Date(iso)
  if (Number.isNaN(d.getTime())) return iso
  return d.toISOString().replace('T', ' ').replace('Z', ' UTC')
}

export function fmtRelative(iso?: string | null, nowMs = Date.now()): string {
  if (!iso) return '—'
  const t = new Date(iso).getTime()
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
  const t = new Date(lastHeartbeat).getTime()
  if (Number.isNaN(t)) return 'unknown'
  return nowMs - t <= timeoutS * 1000 ? 'fresh' : 'stale'
}

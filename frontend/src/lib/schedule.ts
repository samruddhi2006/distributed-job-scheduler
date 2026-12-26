// Timezone-aware schedule helpers shared by the job form, list and detail
// views. The backend evaluator remains authoritative; these only convert
// browser-entered wall times to UTC instants and format UTC instants back
// into the job timezone. DST rules mirror java.time.ZonedDateTime:
//   - gap (spring-forward): shift the wall time forward by the gap length
//   - overlap (fall-back): choose the earlier instant (first occurrence)
import type { IntervalUnit, Job, ScheduleType } from './api/types'
import { parseServerTime } from './format'

/** Upper bound accepted by ScheduleValidator (10 years). */
export const MAX_INTERVAL_SECONDS = 10 * 365 * 86400

export const INTERVAL_UNITS: { value: IntervalUnit; label: string; seconds: number }[] = [
  { value: 'SECONDS', label: 'seconds', seconds: 1 },
  { value: 'MINUTES', label: 'minutes', seconds: 60 },
  { value: 'HOURS', label: 'hours', seconds: 3600 },
  { value: 'DAYS', label: 'days', seconds: 86400 },
]

export const TIMEZONES = [
  'UTC',
  'America/New_York', 'America/Chicago', 'America/Denver', 'America/Phoenix', 'America/Los_Angeles',
  'America/Anchorage', 'Pacific/Honolulu', 'America/Toronto', 'America/Mexico_City', 'America/Sao_Paulo',
  'Europe/London', 'Europe/Paris', 'Europe/Berlin', 'Europe/Madrid', 'Europe/Moscow',
  'Africa/Cairo', 'Africa/Johannesburg',
  'Asia/Dubai', 'Asia/Karachi', 'Asia/Kolkata', 'Asia/Dhaka', 'Asia/Bangkok', 'Asia/Singapore',
  'Asia/Shanghai', 'Asia/Hong_Kong', 'Asia/Tokyo', 'Asia/Seoul',
  'Australia/Perth', 'Australia/Sydney', 'Pacific/Auckland',
]

export function isValidTimezone(timezone: string): boolean {
  if (!timezone) return false
  try {
    new Intl.DateTimeFormat('en-US', { timeZone: timezone }).format(0)
    return true
  } catch {
    return false
  }
}

export function intervalSeconds(value: number, unit: IntervalUnit): number {
  const mul = INTERVAL_UNITS.find((u) => u.value === unit)?.seconds ?? 0
  return value * mul
}

/** Mirrors backend ScheduleValidator.validateInterval; null means valid. */
export function validateInterval(value: number | undefined, unit: IntervalUnit | undefined): string | null {
  if (!unit || !INTERVAL_UNITS.some((u) => u.value === unit)) return 'Interval unit is required (SECONDS, MINUTES, HOURS or DAYS)'
  if (value === undefined || !Number.isInteger(value) || value <= 0) {
    return 'Interval value must be a positive whole number'
  }
  if (intervalSeconds(value, unit) > MAX_INTERVAL_SECONDS) {
    return 'Interval must not exceed 10 years'
  }
  return null
}

export function formatInterval(value?: number | null, unit?: IntervalUnit | null): string {
  if (value == null || !unit) return '—'
  const label = INTERVAL_UNITS.find((u) => u.value === unit)?.label ?? unit.toLowerCase()
  return `Every ${value} ${value === 1 ? label.replace(/s$/, '') : label}`
}

export function scheduleSummary(job: Pick<Job, 'scheduleType' | 'scheduleExpression' | 'intervalValue' | 'intervalUnit' | 'runAt'>): string {
  if (job.scheduleType === 'ONCE') return job.runAt ? `One-time at ${job.runAt}` : 'One-time'
  if (job.scheduleType === 'INTERVAL') return formatInterval(job.intervalValue, job.intervalUnit)
  return job.scheduleExpression ?? '—'
}

interface WallParts { year: number; month: number; day: number; hour: number; minute: number; second: number }

const LOCAL_RE = /^(\d{4})-(\d{2})-(\d{2})[T ](\d{2}):(\d{2})(?::(\d{2}))?/

function zoneWallParts(ms: number, timezone: string): WallParts {
  const fmt = new Intl.DateTimeFormat('en-US', {
    timeZone: timezone, year: 'numeric', month: '2-digit', day: '2-digit',
    hour: '2-digit', minute: '2-digit', second: '2-digit', hourCycle: 'h23',
  })
  const out: Record<string, number> = {}
  for (const p of fmt.formatToParts(new Date(ms))) {
    if (p.type !== 'literal') out[p.type] = Number(p.value)
  }
  return {
    year: out.year, month: out.month, day: out.day,
    hour: out.hour === 24 ? 0 : out.hour, minute: out.minute, second: out.second,
  }
}

function offsetAt(ms: number, timezone: string): number {
  const wholeSecond = Math.floor(ms / 1000) * 1000
  const w = zoneWallParts(wholeSecond, timezone)
  return Date.UTC(w.year, w.month - 1, w.day, w.hour, w.minute, w.second) - wholeSecond
}

function sameWall(a: WallParts, b: WallParts): boolean {
  return a.year === b.year && a.month === b.month && a.day === b.day
    && a.hour === b.hour && a.minute === b.minute && a.second === b.second
}

/**
 * Convert a browser datetime-local wall time (YYYY-MM-DDTHH:mm[:ss]) in the
 * given IANA timezone to an ISO-8601 UTC instant. Returns null for malformed
 * input or unknown timezones.
 */
export function zonedLocalToInstant(local: string, timezone: string): string | null {
  if (!local || !isValidTimezone(timezone)) return null
  const m = LOCAL_RE.exec(local.trim())
  if (!m) return null
  const target: WallParts = {
    year: Number(m[1]), month: Number(m[2]), day: Number(m[3]),
    hour: Number(m[4]), minute: Number(m[5]), second: Number(m[6] ?? 0),
  }
  if (target.hour > 23 || target.minute > 59 || target.second > 59 || target.month < 1 || target.month > 12 || target.day < 1 || target.day > 31) {
    return null
  }
  const wallMs = Date.UTC(target.year, target.month - 1, target.day, target.hour, target.minute, target.second)
  const probe = new Date(wallMs)
  if (probe.getUTCFullYear() !== target.year || probe.getUTCMonth() + 1 !== target.month || probe.getUTCDate() !== target.day) {
    return null
  }

  const offsets = new Set<number>()
  for (const delta of [-2 * 86400000, -86400000, 0, 86400000, 2 * 86400000]) {
    offsets.add(offsetAt(wallMs + delta, timezone))
  }
  const matches: number[] = []
  for (const offset of offsets) {
    const instant = wallMs - offset
    if (sameWall(zoneWallParts(instant, timezone), target) && !matches.includes(instant)) {
      matches.push(instant)
    }
  }
  if (matches.length > 0) {
    return new Date(Math.min(...matches)).toISOString()
  }
  // Nonexistent wall time inside a DST gap: shift forward using the offset in
  // effect before the transition (java.time.ZonedDateTime.ofLocal semantics).
  const offsetBefore = offsetAt(wallMs - 86400000, timezone)
  return new Date(wallMs - offsetBefore).toISOString()
}

/** Format a backend UTC timestamp in the job timezone, including the zone. */
export function fmtTimeInZone(iso: string | null | undefined, timezone?: string | null): string {
  if (!iso) return '—'
  const ms = parseServerTime(iso)
  if (Number.isNaN(ms)) return iso
  const tz = timezone || 'UTC'
  if (!isValidTimezone(tz)) return `${iso} (${tz})`
  const fmt = new Intl.DateTimeFormat('en-GB', {
    timeZone: tz, year: 'numeric', month: '2-digit', day: '2-digit',
    hour: '2-digit', minute: '2-digit', second: '2-digit', hourCycle: 'h23', timeZoneName: 'short',
  })
  const parts: Record<string, string> = {}
  for (const p of fmt.formatToParts(new Date(ms))) {
    if (p.type !== 'literal') parts[p.type] = p.value
  }
  const hour = parts.hour === '24' ? '00' : parts.hour
  return `${parts.year}-${parts.month}-${parts.day} ${hour}:${parts.minute}:${parts.second} ${parts.timeZoneName ?? tz}`
}

export function scheduleTypeLabel(type: ScheduleType): string {
  if (type === 'INTERVAL') return 'Interval'
  if (type === 'ONCE') return 'One-time'
  return 'Cron'
}

import { describe, expect, it } from 'vitest'
import { fmtDuration, fmtRelative, fmtTime, heartbeatHealth, parseServerTime } from './format'

describe('parseServerTime (naive backend timestamps are UTC)', () => {
  it('treats an offset-less timestamp as UTC, not local time', () => {
    // Same instant whether or not the zone suffix is present.
    expect(parseServerTime('2026-10-15T12:00:00')).toBe(parseServerTime('2026-10-15T12:00:00Z'))
    expect(parseServerTime('2026-10-15T12:00:00.123456')).toBe(Date.parse('2026-10-15T12:00:00.123Z'))
  })
  it('respects explicit offsets when present', () => {
    expect(parseServerTime('2026-10-15T17:30:00+05:30')).toBe(Date.parse('2026-10-15T12:00:00Z'))
  })
})

describe('fmtTime', () => {
  it('shows UTC explicitly', () => {
    expect(fmtTime('2026-10-15T12:00:00Z')).toContain('UTC')
  })
  it('passes dashes through for missing values', () => {
    expect(fmtTime(null)).toBe('—')
    expect(fmtTime(undefined)).toBe('—')
  })
})

describe('fmtRelative', () => {
  it('reports seconds/minutes/hours', () => {
    const now = new Date('2026-10-15T12:00:00Z').getTime()
    expect(fmtRelative('2026-10-15T11:59:30Z', now)).toBe('30s ago')
    expect(fmtRelative('2026-10-15T11:30:00Z', now)).toBe('30m ago')
    expect(fmtRelative('2026-10-15T10:00:00Z', now)).toBe('2h ago')
  })
})

describe('fmtDuration', () => {
  it('scales units', () => {
    expect(fmtDuration(500)).toBe('500 ms')
    expect(fmtDuration(1500)).toBe('1.5 s')
    expect(fmtDuration(null)).toBe('—')
  })
})

describe('heartbeatHealth', () => {
  it('marks stale heartbeats beyond the timeout', () => {
    const now = Date.now()
    expect(heartbeatHealth(new Date(now - 1000).toISOString(), 90, now)).toBe('fresh')
    expect(heartbeatHealth(new Date(now - 120000).toISOString(), 90, now)).toBe('stale')
    expect(heartbeatHealth(null)).toBe('unknown')
  })
  it('treats a fresh naive (UTC) heartbeat as fresh regardless of browser zone', () => {
    // 5 seconds ago, serialized the way the backend does (no zone suffix).
    const now = Date.parse('2026-10-15T12:00:00Z')
    const naive = new Date(now - 5000).toISOString().slice(0, -1)
    expect(heartbeatHealth(naive, 90, now)).toBe('fresh')
  })
})

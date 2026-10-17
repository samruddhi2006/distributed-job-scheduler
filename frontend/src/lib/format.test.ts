import { describe, expect, it } from 'vitest'
import { fmtDuration, fmtRelative, fmtTime, heartbeatHealth } from './format'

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
})

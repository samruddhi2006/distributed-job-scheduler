import { describe, expect, it } from 'vitest'
import { formatInterval, fmtTimeInZone, MAX_INTERVAL_SECONDS, scheduleSummary, validateInterval, zonedLocalToInstant } from './schedule'

describe('zonedLocalToInstant', () => {
  it('interprets UTC wall time as UTC', () => {
    expect(zonedLocalToInstant('2026-06-15T12:30', 'UTC')).toBe('2026-06-15T12:30:00.000Z')
  })

  it('converts half-hour offset zones', () => {
    expect(zonedLocalToInstant('2026-06-15T12:30', 'Asia/Kolkata')).toBe('2026-06-15T07:00:00.000Z')
  })

  it('handles standard and daylight offsets in New York', () => {
    expect(zonedLocalToInstant('2026-01-15T09:00', 'America/New_York')).toBe('2026-01-15T14:00:00.000Z')
    expect(zonedLocalToInstant('2026-07-01T09:00', 'America/New_York')).toBe('2026-07-01T13:00:00.000Z')
  })

  it('shifts nonexistent DST-gap wall times forward', () => {
    // 2026-03-08 02:30 does not exist in New York; it resolves to 03:30 EDT.
    expect(zonedLocalToInstant('2026-03-08T02:30', 'America/New_York')).toBe('2026-03-08T07:30:00.000Z')
  })

  it('chooses the earlier instant for ambiguous DST-overlap wall times', () => {
    // 2026-11-01 01:30 occurs twice in New York; first is EDT (UTC-4).
    expect(zonedLocalToInstant('2026-11-01T01:30', 'America/New_York')).toBe('2026-11-01T05:30:00.000Z')
  })

  it('rejects malformed input, impossible dates and unknown timezones', () => {
    expect(zonedLocalToInstant('not-a-date', 'UTC')).toBeNull()
    expect(zonedLocalToInstant('2026-02-30T10:00', 'UTC')).toBeNull()
    expect(zonedLocalToInstant('2026-06-15T12:30', 'Mars/Olympus')).toBeNull()
  })
})

describe('fmtTimeInZone', () => {
  it('formats naive backend UTC timestamps in the job timezone', () => {
    expect(fmtTimeInZone('2026-07-01T13:00:00', 'America/New_York')).toMatch(/^2026-07-01 09:00:00 /)
    expect(fmtTimeInZone('2026-07-01T13:00:00', 'UTC')).toMatch(/^2026-07-01 13:00:00 /)
  })

  it('returns a placeholder for missing values and falls back on bad zones', () => {
    expect(fmtTimeInZone(null, 'UTC')).toBe('—')
    expect(fmtTimeInZone('2026-07-01T13:00:00', 'Bad/Zone')).toContain('2026-07-01T13:00:00')
  })
})

describe('interval helpers', () => {
  it('validates positive whole intervals up to 10 years', () => {
    expect(validateInterval(15, 'MINUTES')).toBeNull()
    expect(validateInterval(0, 'SECONDS')).toMatch(/positive/)
    expect(validateInterval(1.5, 'HOURS')).toMatch(/positive/)
    expect(validateInterval(5, undefined)).toMatch(/unit/)
    expect(validateInterval(MAX_INTERVAL_SECONDS / 86400, 'DAYS')).toBeNull()
    expect(validateInterval(MAX_INTERVAL_SECONDS / 86400 + 1, 'DAYS')).toMatch(/10 years/)
  })

  it('formats singular and plural interval labels', () => {
    expect(formatInterval(1, 'HOURS')).toBe('Every 1 hour')
    expect(formatInterval(15, 'MINUTES')).toBe('Every 15 minutes')
    expect(formatInterval(null, 'MINUTES')).toBe('—')
  })

  it('summarizes cron, interval and one-time jobs', () => {
    expect(scheduleSummary({ scheduleType: 'INTERVAL', scheduleExpression: null, intervalValue: 5, intervalUnit: 'MINUTES' })).toBe('Every 5 minutes')
    expect(scheduleSummary({ scheduleType: 'CRON', scheduleExpression: '0 */5 * * * *', intervalValue: null, intervalUnit: null })).toBe('0 */5 * * * *')
    expect(scheduleSummary({ scheduleType: 'ONCE', scheduleExpression: null, runAt: '2026-07-01T13:00:00' })).toBe('One-time at 2026-07-01T13:00:00')
  })
})

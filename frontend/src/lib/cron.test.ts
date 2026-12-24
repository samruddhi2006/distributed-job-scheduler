import { describe, expect, it } from 'vitest'
import { nextOccurrences, validateCron } from './cron'

describe('validateCron', () => {
  it('accepts six-field spring cron', () => {
    expect(validateCron('0 */5 * * * *')).toBeNull()
  })
  it('rejects garbage with a message', () => {
    expect(validateCron('not-a-cron')).toMatch(/./)
  })
})

describe('nextOccurrences', () => {
  it('returns ascending UTC instants', () => {
    const times = nextOccurrences('0 0 12 * * *', 'UTC', 3)
    expect(times).toHaveLength(3)
    expect(times[0] < times[1]).toBe(true)
    expect(times[1] < times[2]).toBe(true)
    expect(times[0]).toContain('T12:00:00')
  })
})

import { describe, expect, it } from 'vitest'
import { resolveCommands } from './palette'

describe('resolveCommands', () => {
  it('deep-links runs and jobs by id', () => {
    expect(resolveCommands('r 123')[0]).toEqual({ label: 'Open run #123', to: '/runs/123' })
    expect(resolveCommands('j 9')[0]).toEqual({ label: 'Open job #9', to: '/jobs/9' })
  })
  it('matches pages by substring', () => {
    const labels = resolveCommands('monitor').map((c) => c.label)
    expect(labels).toContain('Go: Monitoring')
  })
  it('returns everything on empty input', () => {
    expect(resolveCommands('').length).toBeGreaterThan(5)
  })
})

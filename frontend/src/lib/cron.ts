import { CronExpressionParser } from 'cron-parser'

// Human-readable schedule preview: next fire times in the job's timezone.
// Pure function, fully unit-tested; the backend remains the scheduling authority.
export function nextOccurrences(cron: string, timezone: string, count = 5): string[] {
  const it = CronExpressionParser.parse(cron, { tz: (timezone || 'UTC') as string })
  const out: string[] = []
  for (let i = 0; i < count; i++) out.push(it.next().toISOString() ?? '')
  return out
}

export function validateCron(cron: string): string | null {
  try {
    CronExpressionParser.parse(cron)
    return null
  } catch (e) {
    return e instanceof Error ? e.message : 'Invalid cron expression'
  }
}

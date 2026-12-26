// Supported windows for GET /monitoring/executions?window=...
// Backend accepts a positive integer followed by h (hours) or d (days), capped
// at 30 days; these values are all within that contract.
export const EXECUTION_WINDOWS = [
  { value: '1h', label: 'Last 1 hour' },
  { value: '6h', label: 'Last 6 hours' },
  { value: '24h', label: 'Last 24 hours' },
  { value: '7d', label: 'Last 7 days' },
] as const

export type ExecutionWindow = (typeof EXECUTION_WINDOWS)[number]['value']

export const DEFAULT_EXECUTION_WINDOW: ExecutionWindow = '24h'

export function windowLabel(value: string): string {
  return EXECUTION_WINDOWS.find((w) => w.value === value)?.label ?? value
}

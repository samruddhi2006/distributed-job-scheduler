import { useState, type ReactNode } from 'react'
import { useQuery } from '@tanstack/react-query'
import { Link } from 'react-router-dom'
import { monitoringApi, queueApi, runsApi } from '../lib/api/resources'
import { usePrefs } from '../lib/prefs'
import { Empty, ErrorState, Loading } from '../components/ui'
import { PageHeader } from '../components/layout'
import { Donut, TrendChart } from '../components/charts'
import { fmtDuration, fmtRelative, fmtTime } from '../lib/format'
import {
  DEFAULT_EXECUTION_WINDOW, EXECUTION_WINDOWS, windowLabel, type ExecutionWindow,
} from '../lib/timeWindows'

const LONG_RUNNING_THRESHOLDS = [
  { value: 300_000, label: '5 minutes' },
  { value: 900_000, label: '15 minutes' },
  { value: 3_600_000, label: '1 hour' },
]

function Rows({ data }: { data: Record<string, number> }) {
  const entries = Object.entries(data).filter(([, v]) => v > 0)
  if (entries.length === 0) return <p className="muted">No data.</p>
  return (
    <div className="tablewrap"><table className="grid">
      <thead><tr><th>Status</th><th className="num">Count</th></tr></thead>
      <tbody>{entries.map(([k, v]) => <tr key={k}><td>{k}</td><td className="num">{v}</td></tr>)}</tbody>
    </table></div>
  )
}

function Metric({ label, value }: { label: string; value: ReactNode }) {
  return (
    <div className="metric-row">
      <span>{label}</span>
      <span className="v">{value}</span>
    </div>
  )
}

export default function Monitoring() {
  const { refreshMs } = usePrefs()
  const [window, setWindow] = useState<ExecutionWindow>(DEFAULT_EXECUTION_WINDOW)
  const [thresholdMs, setThresholdMs] = useState(300_000)

  const q = useQuery({ queryKey: ['monitoring', 'summary'], queryFn: monitoringApi.summary, refetchInterval: refreshMs })
  const executions = useQuery({
    queryKey: ['monitoring', 'executions', window],
    queryFn: () => monitoringApi.executions(window),
    refetchInterval: refreshMs,
  })
  const jobHealth = useQuery({
    queryKey: ['monitoring', 'jobs'],
    queryFn: monitoringApi.jobs,
    refetchInterval: refreshMs,
  })
  const longRunning = useQuery({
    queryKey: ['monitoring', 'long-running', thresholdMs],
    queryFn: () => monitoringApi.longRunning(thresholdMs),
    refetchInterval: refreshMs,
  })
  const failures = useQuery({
    queryKey: ['runs', 'failures', 'summary'],
    queryFn: runsApi.failureSummary,
    refetchInterval: refreshMs,
  })
  const queue = useQuery({
    queryKey: ['queue', 'summary'],
    queryFn: queueApi.summary,
    refetchInterval: refreshMs,
  })

  if (q.isPending) return <Loading label="Loading monitoring" />
  if (q.isError) return <ErrorState error={q.error} onRetry={() => q.refetch()} />
  const s = q.data
  const alerts: string[] = []
  if (s.oldestDueAgeSeconds > 900) alerts.push(`Queue is stalling: oldest due run waits ${s.oldestDueAgeSeconds}s.`)
  if (s.maxHeartbeatAgeSeconds > 90) alerts.push(`A worker heartbeat is ${s.maxHeartbeatAgeSeconds}s old — likely down.`)
  if (s.workersActive === 0) alerts.push('No workers are active — queued runs cannot dispatch.')
  if (s.workersDraining > 0) alerts.push(`${s.workersDraining} worker(s) are draining — no new leases will be claimed.`)
  if (s.deadLetteredRuns > 0) alerts.push(`${s.deadLetteredRuns} run(s) are dead-lettered and need review.`)
  if (s.dispatchMode !== 'durable') alerts.push(`Execution engine is "${s.dispatchMode}" (durable is the designed default).`)

  const runSegments = [
    { label: 'Succeeded', value: s.runsByStatus.SUCCEEDED ?? 0, color: 'var(--ok)' },
    { label: 'Running', value: s.runsByStatus.RUNNING ?? 0, color: 'var(--info)' },
    { label: 'Queued', value: s.runsByStatus.QUEUED ?? 0, color: 'var(--neutral)' },
    { label: 'Failed', value: s.runsByStatus.FAILED ?? 0, color: 'var(--bad)' },
    { label: 'Exhausted', value: s.runsByStatus.EXHAUSTED ?? 0, color: 'var(--bad)' },
    { label: 'Cancelled', value: s.runsByStatus.CANCELLED ?? 0, color: 'var(--warn)' },
  ]
  const jobSegments = [
    { label: 'Active', value: s.jobsByStatus.ACTIVE ?? 0, color: 'var(--ok)' },
    { label: 'Paused', value: s.jobsByStatus.PAUSED ?? 0, color: 'var(--warn)' },
  ]

  const trendPoints = (executions.data ?? []).map((b) => ({
    label: b.key.length >= 13 ? `${b.key.slice(11, 13)}:00` : b.key,
    ok: b.ok,
    bad: b.bad,
    warn: b.warn,
  }))

  const finished = (s.runsByStatus.SUCCEEDED ?? 0) + (s.runsByStatus.FAILED ?? 0) + (s.runsByStatus.EXHAUSTED ?? 0)
  const successRate = finished > 0 ? Math.round(((s.runsByStatus.SUCCEEDED ?? 0) / finished) * 100) : null
  const f = failures.data
  const categories = f
    ? Array.from(new Set([
        ...f.failuresByCategory.map((c) => c.category),
        ...f.deadLettersByCategory.map((c) => c.category),
      ]))
    : []

  return (
    <>
      <PageHeader title="Monitoring"
        sub={`Engine ${s.dispatchMode} · server ${fmtTime(s.serverTime)} · uptime ${fmtDuration(s.uptimeMillis)}`} />
      {alerts.map((a) => (
        <div key={a} className="card" role="alert" style={{ borderColor: 'rgba(245,158,11,.5)' }}>⚠ {a}</div>
      ))}
      <div className="kpi-grid">
        <div className={`stat ${s.oldestDueAgeSeconds > 900 ? 'warn' : ''}`}><div className="v">{s.queuedRuns}</div><div className="k">Queue depth</div><div className="sub">oldest wait {s.oldestDueAgeSeconds}s</div></div>
        <div className="stat"><div className="v">{s.runningRuns}</div><div className="k">Running (leases held)</div><div className="sub">fenced by owner worker</div></div>
        <div className={`stat ${s.workersActive > 0 ? 'ok' : 'bad'}`}><div className="v">{s.workersActive}</div><div className="k">Workers active</div><div className="sub">{s.workersInactive} inactive · {s.workersDraining} draining · {s.workersOffline} offline</div></div>
        <div className={`stat ${s.maxHeartbeatAgeSeconds > 90 ? 'bad' : 'ok'}`}><div className="v">{s.maxHeartbeatAgeSeconds}s</div><div className="k">Max heartbeat age</div><div className="sub">stalest signal</div></div>
        <div className={`stat ${s.deadLetteredRuns > 0 ? 'bad' : ''}`}><div className="v">{s.deadLetteredRuns}</div><div className="k">Dead-lettered runs</div><div className="sub">{s.retryingRuns} retrying · {s.pendingRuns} pending</div></div>
      </div>

      <div className="split">
        <div className="card">
          <div className="flex-between">
            <h3>Execution throughput <span className="muted" style={{ fontWeight: 400, fontSize: 12 }}>{windowLabel(window)}</span></h3>
            <select
              aria-label="Execution window"
              value={window}
              onChange={(e) => setWindow(e.target.value as ExecutionWindow)}
            >
              {EXECUTION_WINDOWS.map((w) => <option key={w.value} value={w.value}>{w.label}</option>)}
            </select>
          </div>
          {executions.isPending ? <Loading label="Loading execution trends" /> :
            executions.isError ? <ErrorState error={executions.error} onRetry={() => executions.refetch()} /> :
              trendPoints.length === 0
                ? <Empty title="No completed runs" hint={windowLabel(window).toLowerCase()} />
                : <TrendChart points={trendPoints} />}
          <div className="legend">
            <span><i style={{ background: 'var(--ok)' }} />Succeeded</span>
            <span><i style={{ background: 'var(--warn)' }} />Cancelled</span>
            <span><i style={{ background: 'var(--bad)' }} />Failed / exhausted</span>
          </div>
          <p className="muted" style={{ marginBottom: 0, fontSize: 12 }}>
            Source: <span className="mono">GET /monitoring/executions?window={window}</span>
          </p>
        </div>
        <div className="card"><h3>Runs by status</h3>
          <Donut segments={runSegments} centerLabel="runs" />
        </div>
      </div>

      <div className="split even">
        <div className="card"><h3>Runs by status (exact)</h3><Rows data={s.runsByStatus} /></div>
        <div className="card"><h3>Jobs by status</h3>
          <Donut segments={jobSegments} centerLabel="jobs" />
          <Rows data={s.jobsByStatus} />
        </div>
      </div>

      <div className="split">
        <div className="card">
          <h3>Queue &amp; dispatch</h3>
          {queue.isPending ? <Loading label="Loading queue" /> :
            queue.isError ? <ErrorState error={queue.error} onRetry={() => queue.refetch()} /> : (() => {
              const qs = queue.data
              return (
                <>
                  <Metric label="Queued runs (pending / retrying)" value={`${qs.queuedRuns} (${qs.pendingRuns} / ${qs.retryingRuns})`} />
                  <Metric label="Due now" value={qs.dueRuns} />
                  <Metric label="Delayed (not yet due)" value={qs.delayedRuns} />
                  <Metric label="Blocked (job not active)" value={qs.blockedRuns} />
                  <Metric label="Running" value={qs.runningRuns} />
                  <Metric label="Dispatch in-flight / queued" value={`${qs.dispatchInFlight} / ${qs.dispatchQueued}`} />
                  <Metric label="Oldest due wait" value={`${qs.oldestDueAgeSeconds}s`} />
                  {qs.jobs.length === 0 ? <Empty title="Queue is empty" /> : (
                    <div className="tablewrap" style={{ marginTop: 10 }}><table className="grid">
                      <thead><tr><th>Job</th><th className="num">Queued</th><th className="num">Pending</th><th className="num">Retrying</th><th className="num">Oldest wait</th><th>Eligible</th></tr></thead>
                      <tbody>{qs.jobs.slice(0, 10).map((j) => (
                        <tr key={j.jobId}>
                          <td><Link to={`/jobs/${j.jobId}`}>{j.jobName}</Link></td>
                          <td className="num">{j.queuedRuns}</td>
                          <td className="num">{j.pendingRuns}</td>
                          <td className="num">{j.retryingRuns}</td>
                          <td className="num">{j.oldestDueAgeSeconds}s</td>
                          <td>{j.eligible ? 'yes' : 'no'}</td>
                        </tr>
                      ))}</tbody>
                    </table></div>
                  )}
                  {qs.jobs.length > 10 && <p className="muted">Showing top 10 of {qs.jobs.length} jobs · <Link to="/queue">Open queue →</Link></p>}
                  <p className="muted" style={{ marginBottom: 0, fontSize: 12 }}>
                    Source: <span className="mono">GET /queue</span> · generated {fmtRelative(qs.generatedAt)}
                  </p>
                </>
              )
            })()}
        </div>
        <div className="card">
          <h3>Workers</h3>
          <Metric label="Active" value={s.workersActive} />
          <Metric label="Inactive" value={s.workersInactive} />
          <Metric label="Draining" value={s.workersDraining} />
          <Metric label="Offline" value={s.workersOffline} />
          <Metric label="Stalest heartbeat" value={<span className={`health-tag ${s.maxHeartbeatAgeSeconds > 90 ? 'stale' : 'fresh'}`}>{s.maxHeartbeatAgeSeconds}s</span>} />
          <Metric label="Heartbeat threshold" value="90s" />
          <p className="muted">
            A DRAINING worker keeps its administrative intent but claims no new leases; in-flight
            leases continue until completion or expiry.
          </p>
          <Link to="/workers">Open workers →</Link>
        </div>
      </div>

      <div className="split">
        <div className="card">
          <h3>Job health</h3>
          {jobHealth.isPending ? <Loading label="Loading job health" /> :
            jobHealth.isError ? <ErrorState error={jobHealth.error} onRetry={() => jobHealth.refetch()} /> :
              jobHealth.data.length === 0 ? <Empty title="No job executions recorded yet" /> : (
                <div className="tablewrap"><table className="grid">
                  <thead><tr><th>Job</th><th className="num">Runs</th><th className="num">Success</th><th className="num">Failure</th><th className="num">Avg duration</th><th className="num">Long-running</th></tr></thead>
                  <tbody>{jobHealth.data.map((j) => (
                    <tr key={j.jobId}>
                      <td><Link to={`/jobs/${j.jobId}`}>{j.jobName}</Link></td>
                      <td className="num">{j.executionCount}</td>
                      <td className="num">{j.successRate.toFixed(2)}%</td>
                      <td className="num">{j.failureRate.toFixed(2)}%</td>
                      <td className="num">{fmtDuration(j.averageDurationMs)}</td>
                      <td className="num">{j.longRunningCount}</td>
                    </tr>
                  ))}</tbody>
                </table></div>
              )}
          <p className="muted" style={{ marginBottom: 0, fontSize: 12 }}>
            Source: <span className="mono">GET /monitoring/jobs</span>
          </p>
        </div>
        <div className="card">
          <div className="flex-between">
            <h3>Long-running runs</h3>
            <select
              aria-label="Long-running threshold"
              value={thresholdMs}
              onChange={(e) => setThresholdMs(Number(e.target.value))}
            >
              {LONG_RUNNING_THRESHOLDS.map((t) => <option key={t.value} value={t.value}>over {t.label}</option>)}
            </select>
          </div>
          {longRunning.isPending ? <Loading label="Loading long-running runs" /> :
            longRunning.isError ? <ErrorState error={longRunning.error} onRetry={() => longRunning.refetch()} /> :
              longRunning.data.length === 0
                ? <p className="muted">No running executions exceed {thresholdMs === 300_000 ? '5 minutes' : thresholdMs === 900_000 ? '15 minutes' : '1 hour'}.</p>
                : (
                  <div className="tablewrap"><table className="grid">
                    <thead><tr><th>Run</th><th>Job</th><th>Status</th><th>Worker</th><th>Started</th><th className="num">Elapsed</th></tr></thead>
                    <tbody>{longRunning.data.map((r) => (
                      <tr key={r.runId}>
                        <td><Link to={`/runs/${r.runId}`} className="mono">#{r.runId}</Link></td>
                        <td>{r.jobName ?? '—'}</td>
                        <td>{r.status}</td>
                        <td>{r.workerId != null ? <Link to={`/workers/${r.workerId}`}>worker {r.workerId}</Link> : '—'}</td>
                        <td className="muted">{fmtRelative(r.startedAt)}</td>
                        <td className="num">{fmtDuration(r.elapsedDurationMs)}</td>
                      </tr>
                    ))}</tbody>
                  </table></div>
                )}
          <p className="muted" style={{ marginBottom: 0, fontSize: 12 }}>
            Source: <span className="mono">GET /monitoring/long-running?thresholdMs={thresholdMs}</span>
          </p>
        </div>
      </div>

      <div className="card">
        <h3>Retries &amp; failures</h3>
        {failures.isPending ? <Loading label="Loading failure summary" /> :
          failures.isError ? <ErrorState error={failures.error} onRetry={() => failures.refetch()} /> : f && (
            <>
              <div className="split even">
                <div>
                  <Metric label="Retrying runs (queued, awaiting next attempt)" value={s.retryingRuns} />
                  <Metric label="Pending runs (queued, never attempted)" value={s.pendingRuns} />
                  <Metric label="Dead-lettered runs" value={s.deadLetteredRuns} />
                  <Metric label="Success rate (finished runs)" value={successRate == null ? 'N/A' : `${successRate}%`} />
                </div>
                <div>
                  <Metric label="Total attempt failures" value={f.totalAttemptFailures} />
                  <Metric label="Retries scheduled" value={f.retriesScheduled} />
                  <Metric label="No-retry failures" value={f.noRetryFailures} />
                  <Metric label="Exhausted failures" value={f.exhaustedFailures} />
                  <Metric label="Lease-expired attempts" value={f.leaseExpiredAttempts} />
                </div>
              </div>
              {categories.length === 0 ? <p className="muted">No categorized failures recorded.</p> : (
                <div className="tablewrap" style={{ marginTop: 10 }}><table className="grid">
                  <thead><tr><th>Failure category</th><th className="num">Attempt failures</th><th className="num">Dead letters</th></tr></thead>
                  <tbody>{categories.map((c) => (
                    <tr key={c}>
                      <td>{c}</td>
                      <td className="num">{f.failuresByCategory.find((x) => x.category === c)?.count ?? 0}</td>
                      <td className="num">{f.deadLettersByCategory.find((x) => x.category === c)?.count ?? 0}</td>
                    </tr>
                  ))}</tbody>
                </table></div>
              )}
              <p className="muted" style={{ marginBottom: 0, fontSize: 12 }}>
                Source: <span className="mono">GET /monitoring/summary</span> · <span className="mono">GET /runs/failures/summary</span> ·
                {' '}generated {fmtRelative(f.generatedAt)} · <Link to="/failures">Open failures →</Link>
              </p>
            </>
          )}
      </div>

      <p className="muted">Source: authenticated <span className="mono">GET /monitoring/summary</span> (sanitized aggregates).
        Raw Prometheus/Actuator endpoints are admin-only and never called by the browser.</p>
    </>
  )
}

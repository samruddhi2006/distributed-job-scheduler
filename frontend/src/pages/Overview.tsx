import { useState } from 'react'
import { useQuery } from '@tanstack/react-query'
import { Link } from 'react-router-dom'
import { monitoringApi, runsApi } from '../lib/api/resources'
import { usePrefs } from '../lib/prefs'
import { Badge, ErrorState, Loading } from '../components/ui'
import { PageHeader } from '../components/layout'
import { Donut, TrendChart } from '../components/charts'
import { CancelIcon, CheckIcon, ClockIcon, JobsIcon, PlayIcon, WorkersIcon } from '../components/icons'
import { useAuth } from '../lib/auth'
import { fmtDuration, fmtRelative, fmtTime } from '../lib/format'
import {
  DEFAULT_EXECUTION_WINDOW, EXECUTION_WINDOWS, windowLabel, type ExecutionWindow,
} from '../lib/timeWindows'
import type { RunStatus } from '../lib/api/types'

const RUN_COLOR: Record<RunStatus, string> = {
  SUCCEEDED: 'var(--ok)', RUNNING: 'var(--info)', QUEUED: 'var(--neutral)',
  FAILED: 'var(--bad)', EXHAUSTED: 'var(--bad)', CANCELLED: 'var(--warn)',
}

export default function Overview() {
  const { isAdmin } = useAuth()
  const { refreshMs } = usePrefs()
  const [window, setWindow] = useState<ExecutionWindow>(DEFAULT_EXECUTION_WINDOW)
  const summary = useQuery({
    queryKey: ['monitoring', 'summary'],
    queryFn: monitoringApi.summary,
    refetchInterval: refreshMs,
  })
  const executions = useQuery({
    queryKey: ['monitoring', 'executions', window],
    queryFn: () => monitoringApi.executions(window),
    refetchInterval: refreshMs,
  })
  const recent = useQuery({
    queryKey: ['runs', 'recent', 8],
    queryFn: () => runsApi.search({ page: 0, size: 8 }),
    refetchInterval: refreshMs,
  })

  if (summary.isPending) return <Loading label="Loading overview" />
  if (summary.isError) return <ErrorState error={summary.error} onRetry={() => summary.refetch()} />
  const s = summary.data
  const r = (k: string) => s.runsByStatus[k] ?? 0
  const finished = r('SUCCEEDED') + r('FAILED') + r('EXHAUSTED')
  const successRate = finished > 0 ? Math.round((r('SUCCEEDED') / finished) * 100) : null
  const totalRuns = Object.values(s.runsByStatus).reduce((a, b) => a + b, 0)
  const workers = s.workersActive + s.workersInactive + s.workersDraining + s.workersOffline

  const trendPoints = (executions.data ?? []).map((b) => ({
    label: b.key.length >= 13 ? `${b.key.slice(11, 13)}:00` : b.key,
    ok: b.ok,
    bad: b.bad,
    warn: b.warn,
  }))

  const outcomes = [
    { label: 'Succeeded', value: r('SUCCEEDED'), color: RUN_COLOR.SUCCEEDED },
    { label: 'Running', value: r('RUNNING'), color: RUN_COLOR.RUNNING },
    { label: 'Queued', value: r('QUEUED'), color: RUN_COLOR.QUEUED },
    { label: 'Failed', value: r('FAILED'), color: RUN_COLOR.FAILED },
    { label: 'Exhausted', value: r('EXHAUSTED'), color: RUN_COLOR.EXHAUSTED },
    { label: 'Cancelled', value: r('CANCELLED'), color: RUN_COLOR.CANCELLED },
  ]
  const queueHealthy = s.oldestDueAgeSeconds <= 900
  const heartbeatsHealthy = s.maxHeartbeatAgeSeconds <= 90 && s.workersActive > 0

  return (
    <>
      <PageHeader
        title="Overview"
        sub={`Dispatch engine: ${s.dispatchMode} · server time ${fmtTime(s.serverTime)}`}
        actions={<>{
          isAdmin && <><Link className="btn primary" to="/jobs/new">Create job</Link>{' '}</>
        }<Link className="btn" to="/runs?status=QUEUED">Queued runs</Link>{' '}
          <Link className="btn" to="/runs?status=FAILED">Failed runs</Link></>}
      />

      <div className="kpi-grid">
        <div className="stat info">
          <span className="ico" aria-hidden><JobsIcon /></span>
          <div className="v">{s.jobsByStatus.ACTIVE ?? 0}</div>
          <div className="k">Active jobs</div>
          <div className="sub">{s.jobsTotal} total · {s.jobsByStatus.PAUSED ?? 0} paused</div>
        </div>
        <div className="stat">
          <span className="ico" aria-hidden><PlayIcon /></span>
          <div className="v">{s.runningRuns}</div><div className="k">Running now</div>
          <div className="sub">leases held by workers</div></div>
        <div className={`stat ${queueHealthy ? '' : 'warn'}`}>
          <span className="ico" aria-hidden><ClockIcon /></span>
          <div className="v">{s.queuedRuns}</div><div className="k">Queued</div>
          <div className="sub">oldest wait {s.oldestDueAgeSeconds}s</div></div>
        <div className="stat ok">
          <span className="ico" aria-hidden><CheckIcon /></span>
          <div className="v">{r('SUCCEEDED')}</div><div className="k">Succeeded</div>
          <div className="sub">{successRate == null ? 'no finished runs' : `${successRate}% success rate`}</div></div>
        <div className={`stat ${r('FAILED') + r('EXHAUSTED') > 0 ? 'bad' : ''}`}>
          <span className="ico" aria-hidden><CancelIcon /></span>
          <div className="v">{r('FAILED') + r('EXHAUSTED')}</div><div className="k">Failed</div>
          <div className="sub">{r('FAILED') + r('EXHAUSTED') > 0 ? `${r('EXHAUSTED')} exhausted` : 'none'}</div></div>
        <div className={`stat ${heartbeatsHealthy ? 'ok' : 'bad'}`}>
          <span className="ico" aria-hidden><WorkersIcon /></span>
          <div className="v">{s.workersActive}<span style={{ fontSize: 15, color: 'var(--ink-soft)' }}>/{workers}</span></div>
          <div className="k">Healthy workers</div>
          <div className="sub">stalest heartbeat {s.maxHeartbeatAgeSeconds}s</div></div>
      </div>

      <div className="split">
        <div className="card">
          <div className="flex-between">
            <h3>Execution throughput <span className="muted" style={{ fontWeight: 400, fontSize: 12 }}>{totalRuns} runs all-time</span></h3>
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
              trendPoints.length === 0 ? (
                <p className="muted">No completed runs in {windowLabel(window).toLowerCase()}.</p>
              ) : <TrendChart points={trendPoints} />}
          <div className="legend">
            <span><i style={{ background: 'var(--ok)' }} />Succeeded</span>
            <span><i style={{ background: 'var(--warn)' }} />Cancelled</span>
            <span><i style={{ background: 'var(--bad)' }} />Failed</span>
          </div>
          <p className="muted" style={{ marginBottom: 0, fontSize: 12 }}>
            Source: <span className="mono">GET /monitoring/executions?window={window}</span>
          </p>
        </div>
        <div className="card">
          <h3>Run outcomes</h3>
          <Donut segments={outcomes} centerLabel="runs" />
        </div>
      </div>

      <div className="split">
        <div className="card">
          <h3>Recent runs</h3>
          {recent.isPending ? <Loading /> : recent.isError ? <ErrorState error={recent.error} /> :
            recent.data.items.length === 0 ? <p className="muted">No runs recorded yet.</p> : (
              <div className="tablewrap"><table className="grid">
                <thead><tr><th>Run</th><th>Job</th><th>Status</th><th>Worker</th><th className="num">Duration</th><th>When</th></tr></thead>
                <tbody>{recent.data.items.map((run) => (
                  <tr key={run.id}>
                    <td><Link to={`/runs/${run.id}`} className="mono">#{run.id}</Link></td>
                    <td><Link to={`/jobs/${run.jobId}`}>job {run.jobId}</Link></td>
                    <td><Badge value={run.status} /></td>
                    <td>{run.ownerWorkerId ? <Link to={`/workers/${run.ownerWorkerId}`}>worker {run.ownerWorkerId}</Link> : <span className="muted">—</span>}</td>
                    <td className="num">{fmtDuration(run.durationMs)}</td>
                    <td className="muted">{fmtRelative(run.createdAt)}</td>
                  </tr>
                ))}</tbody>
              </table></div>
            )}
          <Link to="/runs">View all runs →</Link>
        </div>
        <div className="card">
          <h3>Queue &amp; worker health</h3>
          <div className="metric-row"><span>Queue stall (oldest due run)</span>
            <span className="v">
              <span className={`health-tag ${queueHealthy ? 'fresh' : 'stale'}`}>{s.oldestDueAgeSeconds}s</span>
              <span className="muted"> / 900s</span>
            </span></div>
          <div className="meter" aria-hidden>
            <span className={queueHealthy ? 'ok' : 'warn'} style={{ width: `${Math.min(100, (s.oldestDueAgeSeconds / 900) * 100)}%` }} />
          </div>
          <div className="metric-row" style={{ marginTop: 10 }}><span>Stalest heartbeat</span>
            <span className="v">
              <span className={`health-tag ${heartbeatsHealthy ? 'fresh' : 'stale'}`}>{s.maxHeartbeatAgeSeconds}s</span>
              <span className="muted"> / 90s</span>
            </span></div>
          <div className="meter" aria-hidden>
            <span className={heartbeatsHealthy ? 'ok' : 'bad'} style={{ width: `${Math.min(100, (s.maxHeartbeatAgeSeconds / 90) * 100)}%` }} />
          </div>
          <div className="metric-row" style={{ marginTop: 10 }}><span>Workers active / inactive / draining / offline</span>
            <span className="v">{s.workersActive} / {s.workersInactive} / {s.workersDraining} / {s.workersOffline}</span></div>
          <div className="metric-row"><span>Uptime</span>
            <span className="v">{fmtDuration(s.uptimeMillis)}</span></div>
          <p className="muted" style={{ marginBottom: 0 }}>
            Source: authenticated <span className="mono">GET /monitoring/summary</span> — sanitized aggregates, refreshed {fmtRelative(s.serverTime)}.
          </p>
        </div>
      </div>

      {/* Retry and failure summary — all values server-derived from durable run rows. */}
      <div className="card" style={{ marginTop: 20 }}>
        <h3>Retry &amp; failure summary</h3>
        <div className="metric-row"><span>Retrying runs (queued, awaiting next attempt)</span>
          <span className="v">{s.retryingRuns}</span></div>
        <div className="metric-row"><span>Pending runs (queued, never attempted)</span>
          <span className="v">{s.pendingRuns}</span></div>
        <div className="metric-row"><span>Dead-lettered runs</span>
          <span className="v">{s.deadLetteredRuns}</span></div>
        <div className="metric-row"><span>Success rate</span>
          <span className={successRate !== null ? (successRate >= 90 ? 'ok' : successRate >= 70 ? 'warn' : 'bad') : ''}>
            {successRate == null ? 'N/A' : `${successRate}%`}
          </span></div>
        <p className="muted" style={{ marginBottom: 0 }}>
          Source: <span className="mono">GET /monitoring/summary</span> · <Link to="/failures">Open failures →</Link>
        </p>
      </div>
    </>
  )
}

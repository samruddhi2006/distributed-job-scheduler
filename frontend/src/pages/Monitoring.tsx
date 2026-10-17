import { useQuery } from '@tanstack/react-query'
import { monitoringApi } from '../lib/api/resources'
import { usePrefs } from '../lib/prefs'
import { ErrorState, Loading } from '../components/ui'
import { PageHeader } from '../components/layout'
import { Donut } from '../components/charts'
import { fmtDuration, fmtTime } from '../lib/format'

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

export default function Monitoring() {
  const { refreshMs } = usePrefs()
  const q = useQuery({ queryKey: ['monitoring', 'summary'], queryFn: monitoringApi.summary, refetchInterval: refreshMs })

  if (q.isPending) return <Loading />
  if (q.isError) return <ErrorState error={q.error} onRetry={() => q.refetch()} />
  const s = q.data
  const alerts: string[] = []
  if (s.oldestDueAgeSeconds > 900) alerts.push(`Queue is stalling: oldest due run waits ${s.oldestDueAgeSeconds}s.`)
  if (s.maxHeartbeatAgeSeconds > 270) alerts.push(`A worker heartbeat is ${s.maxHeartbeatAgeSeconds}s old — likely down.`)
  if (s.workersActive === 0) alerts.push('No workers are active — queued runs cannot dispatch.')
  if (s.dispatchMode !== 'durable') alerts.push(`Execution engine is "${s.dispatchMode}" (durable is the designed default).`)

  const runSegments = [
    { label: 'Succeeded', value: s.runsByStatus.SUCCEEDED ?? 0, color: 'var(--ok)' },
    { label: 'Running', value: s.runsByStatus.RUNNING ?? 0, color: 'var(--info)' },
    { label: 'Queued', value: s.runsByStatus.QUEUED ?? 0, color: 'var(--neutral)' },
    { label: 'Failed', value: s.runsByStatus.FAILED ?? 0, color: 'var(--bad)' },
    { label: 'Cancelled', value: s.runsByStatus.CANCELLED ?? 0, color: 'var(--warn)' },
  ]
  const jobSegments = [
    { label: 'Active', value: s.jobsByStatus.ACTIVE ?? 0, color: 'var(--ok)' },
    { label: 'Paused', value: s.jobsByStatus.PAUSED ?? 0, color: 'var(--warn)' },
  ]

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
        <div className={`stat ${s.workersActive > 0 ? 'ok' : 'bad'}`}><div className="v">{s.workersActive}</div><div className="k">Workers active</div><div className="sub">{s.workersInactive} inactive · {s.workersOffline} offline</div></div>
        <div className={`stat ${s.maxHeartbeatAgeSeconds > 270 ? 'bad' : 'ok'}`}><div className="v">{s.maxHeartbeatAgeSeconds}s</div><div className="k">Max heartbeat age</div><div className="sub">stalest signal</div></div>
        <div className="stat"><div className="v">{s.jobsTotal}</div><div className="k">Jobs tracked</div><div className="sub">{s.jobsByStatus.ACTIVE ?? 0} active</div></div>
      </div>
      <div className="split even">
        <div className="card"><h3>Runs by status</h3>
          <Donut segments={runSegments} centerLabel="runs" />
        </div>
        <div className="card"><h3>Jobs by status</h3>
          <Donut segments={jobSegments} centerLabel="jobs" />
        </div>
      </div>
      <div className="split even">
        <div className="card"><h3>Runs by status (exact)</h3><Rows data={s.runsByStatus} /></div>
        <div className="card"><h3>Jobs by status (exact)</h3><Rows data={s.jobsByStatus} /></div>
      </div>
      <p className="muted">Source: authenticated <span className="mono">GET /monitoring/summary</span> (sanitized aggregates).
        Raw Prometheus/Actuator endpoints are admin-only and never called by the browser.</p>
    </>
  )
}

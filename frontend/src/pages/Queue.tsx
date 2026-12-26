import { useState } from 'react'
import { useQuery } from '@tanstack/react-query'
import { queueApi } from '../lib/api/resources'
import { usePrefs } from '../lib/prefs'
import { Empty, ErrorState, Loading } from '../components/ui'
import { PageHeader } from '../components/layout'
import { fmtTime } from '../lib/format'
import type { QueueJobSummary, JobRun, RunStatus } from '../lib/api/types'

function JobBacklogTable({ jobs }: { jobs: QueueJobSummary[] }) {
  if (jobs.length === 0) return <Empty title="No queued jobs" hint="Clear the filters." />
  return (
    <div className="tablewrap"><table className="grid">
      <thead>
        <tr>
          <th>Job</th>
          <th>Status</th>
          <th>Priority</th>
          <th className="num">Queued</th>
          <th className="num">Pending</th>
          <th className="num">Retrying</th>
          <th>Oldest due</th>
          <th className="num">Age (s)</th>
          <th>Eligible</th>
        </tr>
      </thead>
      <tbody>
        {jobs.map((j) => (
          <tr key={j.jobId}>
            <td className="mono">{j.jobName}</td>
            <td><span className={`badge ${j.jobStatus.toLowerCase()}`}>{j.jobStatus}</span></td>
            <td className="num">{j.priority ?? '—'}</td>
            <td className="num">{j.queuedRuns}</td>
            <td className="num">{j.pendingRuns}</td>
            <td className="num">{j.retryingRuns}</td>
            <td className="mono">{j.oldestDueAt ? new Date(j.oldestDueAt).toLocaleString() : '—'}</td>
            <td className="num">{j.oldestDueAgeSeconds}</td>
            <td><span className={`badge ${j.eligible ? 'ok' : 'bad'}`}>{j.eligible ? 'Yes' : 'No'}</span></td>
          </tr>
        ))}
      </tbody>
    </table></div>
  )
}

function RunsTable({ runs }: { runs: JobRun[] }) {
  if (runs.length === 0) return <p className="muted">No runs.</p>
  return (
    <div className="tablewrap"><table className="grid">
      <thead>
        <tr>
          <th>Run</th>
          <th>Job</th>
          <th>Status</th>
          <th>Public</th>
          <th className="num">Attempt</th>
          <th>Next attempt</th>
          <th>Worker</th>
          <th>Fencing</th>
          <th>Cancel?</th>
          <th>Created</th>
        </tr>
      </thead>
      <tbody>
        {runs.map((r) => (
          <tr key={r.id}>
            <td className="mono">#{r.id}</td>
            <td className="mono">{r.jobId}</td>
            <td><span className={`badge ${r.status.toLowerCase()}`}>{r.status}</span></td>
            <td><span className="badge muted">{r.publicStatus ?? '—'}</span></td>
            <td className="num">{r.attemptCount}/{r.maxAttempts}</td>
            <td className="mono">{r.nextAttemptAt ? new Date(r.nextAttemptAt).toLocaleString() : '—'}</td>
            <td>{r.ownerWorkerId ? <span className="mono">#{r.ownerWorkerId}</span> : '—'}</td>
            <td className="num">{r.fencing ?? '—'}</td>
            <td>{r.cancelRequested ? <span className="badge warn">Yes</span> : 'No'}</td>
            <td className="mono">{r.createdAt ? new Date(r.createdAt).toLocaleString() : '—'}</td>
          </tr>
        ))}
      </tbody>
    </table></div>
  )
}

export default function Queue() {
  const { refreshMs } = usePrefs()
  const [statusFilter, setStatusFilter] = useState<RunStatus | 'ALL'>('ALL')
  const [page, setPage] = useState(0)
  const size = 20

  const summaryQuery = useQuery({
    queryKey: ['queue', 'summary'],
    queryFn: queueApi.summary,
    refetchInterval: refreshMs,
  })

  const runsQuery = useQuery({
    queryKey: ['queue', 'runs', statusFilter, page, size],
    queryFn: () => queueApi.runs({ status: statusFilter === 'ALL' ? undefined : statusFilter, page, size }),
    refetchInterval: refreshMs,
  })

  if (summaryQuery.isPending || runsQuery.isPending) return <Loading />
  if (summaryQuery.isError) return <ErrorState error={summaryQuery.error} onRetry={() => summaryQuery.refetch()} />
  if (runsQuery.isError) return <ErrorState error={runsQuery.error} onRetry={() => runsQuery.refetch()} />

  const s = summaryQuery.data
  const runsPage = runsQuery.data

  const alerts: string[] = []
  if (s.oldestDueAgeSeconds > 900) alerts.push(`Queue is stalling: oldest due run waits ${s.oldestDueAgeSeconds}s.`)
  if (s.workersActive === 0) alerts.push('No workers are active — queued runs cannot dispatch.')
  if (s.dispatchQueued > 50) alerts.push(`Dispatch pool backlog: ${s.dispatchQueued} runs waiting for a dispatch thread.`)

  return (
    <>
      <PageHeader
        title="Queue"
        sub={`Generated ${fmtTime(s.generatedAt)} · dispatch in-flight ${s.dispatchInFlight} queued ${s.dispatchQueued}`}
      />
      {alerts.map((a) => (
        <div key={a} className="card" role="alert" style={{ borderColor: 'rgba(245,158,11,.5)' }}>⚠ {a}</div>
      ))}

      <div className="kpi-grid">
        <div className={`stat ${s.oldestDueAgeSeconds > 900 ? 'warn' : ''}`}>
          <div className="v">{s.queuedRuns}</div>
          <div className="k">Queued runs</div>
          <div className="sub">{s.pendingRuns} pending · {s.retryingRuns} retrying</div>
        </div>
        <div className={`stat ${s.dueRuns > 0 ? 'ok' : ''}`}>
          <div className="v">{s.dueRuns}</div>
          <div className="k">Due now (active jobs)</div>
          <div className="sub">{s.delayedRuns} delayed · {s.blockedRuns} blocked</div>
        </div>
        <div className="stat">
          <div className="v">{s.runningRuns}</div>
          <div className="k">Running (leases held)</div>
          <div className="sub">oldest wait {s.oldestDueAgeSeconds}s</div>
        </div>
        <div className={`stat ${s.workersActive > 0 ? 'ok' : 'bad'}`}>
          <div className="v">{s.workersActive}</div>
          <div className="k">Workers active</div>
          <div className="sub">{s.workersInactive} inactive · {s.workersDraining} draining · {s.workersOffline} offline</div>
        </div>
        <div className="stat">
          <div className="v">{s.dispatchInFlight}</div>
          <div className="k">Dispatch in-flight</div>
          <div className="sub">pool size {s.dispatchQueued} queued</div>
        </div>
      </div>

      <div className="split even">
        <div className="card">
          <div className="flex-between">
            <h3>Per-job backlog</h3>
          </div>
          <JobBacklogTable jobs={s.jobs} />
        </div>
      </div>

      <div className="card">
        <div className="flex-between">
          <h3>Runs ({runsPage.totalElements})</h3>
          <div className="filter-group">
            <select
              value={statusFilter}
              onChange={(e) => { setStatusFilter(e.target.value as RunStatus | 'ALL'); setPage(0); }}
              aria-label="Filter by run status"
            >
              <option value="ALL">All</option>
              <option value="QUEUED">QUEUED</option>
              <option value="RUNNING">RUNNING</option>
            </select>
          </div>
        </div>
        <RunsTable runs={runsPage.items} />
        <div className="pagination">
          <button onClick={() => setPage((p) => Math.max(0, p - 1))} disabled={page === 0}>← Prev</button>
          <span>Page {page + 1} / {runsPage.totalPages || 1}</span>
          <button onClick={() => setPage((p) => p + 1)} disabled={page >= runsPage.totalPages - 1}>Next →</button>
        </div>
      </div>

      <p className="muted">Source: authenticated <span className="mono">GET /queue</span> and <span className="mono">GET /queue/runs</span>.</p>
    </>
  )
}
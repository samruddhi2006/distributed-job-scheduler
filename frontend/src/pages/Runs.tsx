import { useState } from 'react'
import { useQuery } from '@tanstack/react-query'
import { Link, useSearchParams } from 'react-router-dom'
import { runsApi } from '../lib/api/resources'
import { usePrefs } from '../lib/prefs'
import { Badge, Empty, ErrorState, Loading, Pagination } from '../components/ui'
import { PageHeader } from '../components/layout'
import { fmtRelative, fmtTime } from '../lib/format'

const statuses = ['', 'QUEUED', 'RUNNING', 'SUCCEEDED', 'FAILED', 'CANCELLED']

export default function Runs() {
  const { pageSize } = usePrefs()
  const [sp, setSp] = useSearchParams()
  const status = sp.get('status') ?? ''
  const jobId = sp.get('jobId') ?? ''
  const workerId = sp.get('workerId') ?? ''
  const [page, setPage] = useState(0)

  function setFilter(key: string, value: string) {
    setPage(0)
    const next = new URLSearchParams(sp)
    if (value) next.set(key, value); else next.delete(key)
    setSp(next)
  }

  const query = useQuery({
    queryKey: ['runs', status, jobId, workerId, page, pageSize],
    queryFn: () => runsApi.search({
      status: status || undefined,
      jobId: jobId ? Number(jobId) : undefined,
      workerId: workerId ? Number(workerId) : undefined,
      page, size: pageSize,
    }),
  })

  const activeChips = [status && `status=${status}`, jobId && `job=${jobId}`, workerId && `worker=${workerId}`].filter(Boolean)

  return (
    <>
      <PageHeader title="Runs" sub="Durable logical runs — one row per scheduled occurrence" />
      <div className="toolbar" role="search">
        <select value={status} onChange={(e) => setFilter('status', e.target.value)} aria-label="Run status filter">
          {statuses.map((s) => <option key={s} value={s}>{s || 'All statuses'}</option>)}
        </select>
        <input placeholder="Job ID" inputMode="numeric" value={jobId} onChange={(e) => setFilter('jobId', e.target.value)} aria-label="Job filter" />
        <input placeholder="Worker ID" inputMode="numeric" value={workerId} onChange={(e) => setFilter('workerId', e.target.value)} aria-label="Worker filter" />
        {activeChips.length > 0 && (
          <span className="chips">{activeChips.map((c) => <span key={c} className="chip">{c}</span>)}
            <button className="btn sm ghost" onClick={() => { setSp(new URLSearchParams()); setPage(0) }}>Clear</button>
          </span>
        )}
      </div>
      {query.isPending ? <Loading /> : query.isError ? <ErrorState error={query.error} onRetry={() => query.refetch()} /> :
        query.data.items.length === 0 ? <Empty title="No runs match" hint="Adjust the filters." /> : (
          <>
            <div className="tablewrap"><table className="grid">
              <thead><tr><th>Run</th><th>Job</th><th>Occurrence</th><th>Status</th><th>Attempts</th><th>Next attempt</th><th>Updated</th></tr></thead>
              <tbody>{query.data.items.map((r) => (
                <tr key={r.id}>
                  <td><Link to={`/runs/${r.id}`} className="mono">#{r.id}</Link></td>
                  <td><Link to={`/jobs/${r.jobId}`}>{r.jobId}</Link></td>
                  <td className="mono">{r.occurrenceKey}</td>
                  <td><Badge value={r.status} />{r.cancelRequested && <span title="Cancellation requested"> ⚑</span>}</td>
                  <td>{r.attemptCount}/{r.maxAttempts}</td>
                  <td>{r.nextAttemptAt ? fmtRelative(r.nextAttemptAt) : '—'}</td>
                  <td>{fmtTime(r.updatedAt)}</td>
                </tr>
              ))}</tbody>
            </table></div>
            <Pagination page={page} totalPages={query.data.totalPages} totalElements={query.data.totalElements} onPage={setPage} />
          </>
        )}
    </>
  )
}

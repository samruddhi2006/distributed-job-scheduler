import { useState } from 'react'
import { useQuery } from '@tanstack/react-query'
import { Link, useSearchParams } from 'react-router-dom'
import { attemptsApi } from '../lib/api/resources'
import { usePrefs } from '../lib/prefs'
import { Badge, Empty, ErrorState, Loading, Pagination } from '../components/ui'
import { PageHeader } from '../components/layout'
import { fmtDuration, fmtTime } from '../lib/format'

const statuses = ['', 'CLAIMED', 'RUNNING', 'SUCCEEDED', 'FAILED', 'TIMED_OUT']
const categories = ['', 'TRANSIENT', 'PERMANENT', 'TIMEOUT', 'WORKER_UNAVAILABLE', 'LEASE_EXPIRED', 'EXECUTION_ERROR', 'CONFIGURATION_ERROR', 'VALIDATION_ERROR', 'CANCELLED', 'UNKNOWN']

export default function Attempts() {
  const { pageSize } = usePrefs()
  const [sp, setSp] = useSearchParams()
  const status = sp.get('status') ?? ''
  const jobId = sp.get('jobId') ?? ''
  const workerId = sp.get('workerId') ?? ''
  const failureCategory = sp.get('failureCategory') ?? ''
  const leaseExpired = sp.get('leaseExpired') ?? ''
  const [page, setPage] = useState(0)

  function setFilter(key: string, value: string) {
    setPage(0)
    const next = new URLSearchParams(sp)
    if (value) next.set(key, value); else next.delete(key)
    setSp(next)
  }

  const query = useQuery({
    queryKey: ['attempts', status, jobId, workerId, failureCategory, leaseExpired, page, pageSize],
    queryFn: () => attemptsApi.search({
      status: status || undefined,
      jobId: jobId ? Number(jobId) : undefined,
      workerId: workerId ? Number(workerId) : undefined,
      failureCategory: failureCategory || undefined,
      leaseExpired: leaseExpired === '' ? undefined : leaseExpired === 'true',
      page, size: pageSize,
    }),
  })

  return (
    <>
      <PageHeader title="Attempts" sub="Every physical execution try, across all runs. Full output lives on the run page." />
      <div className="toolbar" role="search">
        <select value={status} onChange={(e) => setFilter('status', e.target.value)} aria-label="Attempt status filter">
          {statuses.map((s) => <option key={s} value={s}>{s || 'All statuses'}</option>)}
        </select>
        <input placeholder="Job ID" inputMode="numeric" value={jobId} onChange={(e) => setFilter('jobId', e.target.value)} aria-label="Job filter" />
        <input placeholder="Worker ID" inputMode="numeric" value={workerId} onChange={(e) => setFilter('workerId', e.target.value)} aria-label="Worker filter" />
        <select value={failureCategory} onChange={(e) => setFilter('failureCategory', e.target.value)} aria-label="Attempt failure category filter">
          {categories.map((c) => <option key={c} value={c}>{c || 'All failure categories'}</option>)}
        </select>
        <select value={leaseExpired} onChange={(e) => setFilter('leaseExpired', e.target.value)} aria-label="Lease expiry filter">
          <option value="">Lease: any</option>
          <option value="true">true</option>
          <option value="false">false</option>
        </select>
      </div>
      {query.isPending ? <Loading /> : query.isError ? <ErrorState error={query.error} onRetry={() => query.refetch()} /> :
        query.data.items.length === 0 ? <Empty title="No attempts match" /> : (
          <>
            <div className="tablewrap"><table className="grid">
              <thead><tr><th>Attempt</th><th>Run</th><th>Job</th><th>#</th><th>Worker</th><th>Status</th><th>Category</th><th>Decision</th><th>Code</th><th>Duration</th><th>Ended</th></tr></thead>
              <tbody>{query.data.items.map((a) => (
                <tr key={a.id}>
                  <td className="mono">{a.id}</td>
                  <td><Link to={`/runs/${a.runId}`} className="mono">#{a.runId}</Link></td>
                  <td>{a.jobId ? <Link to={`/jobs/${a.jobId}`}>{a.jobId}</Link> : '—'}</td>
                  <td>{a.attemptNumber}</td>
                  <td>{a.workerId ? <Link to={`/workers/${a.workerId}`}>{a.workerId}</Link> : '—'}</td>
                  <td><Badge value={a.status} /></td>
                  <td>{a.failureCategory ?? '—'}</td>
                  <td>{a.retryDecision ?? '—'}</td>
                  <td>{a.errorCode ?? '—'}{a.leaseExpired ? <span> lease expired</span> : null}</td>
                  <td>{fmtDuration(a.durationMs)}</td>
                  <td>{fmtTime(a.endedAt)}</td>
                </tr>
              ))}</tbody>
            </table></div>
            <Pagination page={page} totalPages={query.data.totalPages} totalElements={query.data.totalElements} onPage={setPage} />
          </>
        )}
    </>
  )
}

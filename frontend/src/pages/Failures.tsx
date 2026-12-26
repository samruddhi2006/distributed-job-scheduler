import { useState } from 'react'
import { useQuery } from '@tanstack/react-query'
import { Link, useSearchParams } from 'react-router-dom'
import { runsApi } from '../lib/api/resources'
import type { FailureCategory } from '../lib/api/types'
import { usePrefs } from '../lib/prefs'
import { Badge, Empty, ErrorState, Loading, Pagination } from '../components/ui'
import { PageHeader } from '../components/layout'
import { fmtTime } from '../lib/format'

const categories: FailureCategory[] = [
  'TRANSIENT', 'PERMANENT', 'TIMEOUT', 'WORKER_UNAVAILABLE', 'LEASE_EXPIRED',
  'EXECUTION_ERROR', 'CONFIGURATION_ERROR', 'VALIDATION_ERROR', 'CANCELLED', 'UNKNOWN',
]

function CategoryList({ items, empty }: {
  items: Array<{ category: FailureCategory; count: number }>; empty: string
}) {
  if (items.length === 0) return <p className="muted">{empty}</p>
  return (
    <div>
      {items.map((c) => (
        <div className="metric-row" key={c.category}>
          <span><Badge value={c.category} /></span>
          <span className="v">{c.count}</span>
        </div>
      ))}
    </div>
  )
}

export default function Failures() {
  const { pageSize, refreshMs } = usePrefs()
  const [sp, setSp] = useSearchParams()
  const failureCategory = sp.get('failureCategory') ?? ''
  const jobId = sp.get('jobId') ?? ''
  const [page, setPage] = useState(0)

  function setFilter(key: string, value: string) {
    setPage(0)
    const next = new URLSearchParams(sp)
    if (value) next.set(key, value); else next.delete(key)
    setSp(next)
  }

  function clearFilters() {
    setSp(new URLSearchParams())
    setPage(0)
  }

  const summary = useQuery({
    queryKey: ['failures', 'summary'],
    queryFn: runsApi.failureSummary,
    refetchInterval: refreshMs,
  })
  const deadLetters = useQuery({
    queryKey: ['failures', 'dead-letters', failureCategory, jobId, page, pageSize],
    queryFn: () => runsApi.deadLetters({
      failureCategory: failureCategory || undefined,
      jobId: jobId ? Number(jobId) : undefined,
      page, size: pageSize,
    }),
    refetchInterval: refreshMs,
  })

  const activeFilters = [
    failureCategory && `category=${failureCategory}`,
    jobId && `job=${jobId}`,
  ].filter(Boolean)

  return (
    <>
      <PageHeader
        title="Failures"
        sub="Dead-letter runs, classified attempt failures and safe manual recovery"
        actions={<Link className="btn" to="/runs">All runs</Link>}
      />

      <div className="card">
        <h3>Recovery guidance</h3>
        <p className="muted" style={{ marginBottom: 0 }}>
          Dead-lettered runs are terminal. <b>Retry</b> requeues the same run; an exhausted
          budget requires an administrator and explicitly extends the attempt budget by one.
          <b> Rerun as new</b> creates a separate run without changing this one. Failure details
          are sanitized before display and never include credentials.
        </p>
      </div>

      {summary.isPending ? <Loading /> : summary.isError ? (
        <ErrorState error={summary.error} onRetry={() => summary.refetch()} />
      ) : (
        <>
          <div className="kpi-grid">
            <div className="stat bad"><div className="v">{summary.data.totalAttemptFailures}</div><div className="k">Attempt failures</div><div className="sub">classified attempts</div></div>
            <div className="stat warn"><div className="v">{summary.data.retriesScheduled}</div><div className="k">Retries scheduled</div><div className="sub">automatic backoff</div></div>
            <div className="stat warn"><div className="v">{summary.data.noRetryFailures}</div><div className="k">No-retry failures</div><div className="sub">classification blocked retry</div></div>
            <div className="stat bad"><div className="v">{summary.data.exhaustedFailures}</div><div className="k">Exhausted attempts</div><div className="sub">budget consumed</div></div>
            <div className="stat bad"><div className="v">{summary.data.deadLetteredRuns}</div><div className="k">Dead-lettered runs</div><div className="sub">{summary.data.failedRuns} failed · {summary.data.exhaustedRuns} exhausted</div></div>
            <div className="stat info"><div className="v">{summary.data.retryingRuns}</div><div className="k">Retrying runs</div><div className="sub">{summary.data.leaseExpiredAttempts} lease-expired attempts</div></div>
          </div>

          <div className="split even">
            <div className="card">
              <h3>Failures by category</h3>
              <CategoryList items={summary.data.failuresByCategory} empty="No classified failures recorded." />
            </div>
            <div className="card">
              <h3>Dead letters by category</h3>
              <CategoryList items={summary.data.deadLettersByCategory} empty="No dead-lettered runs recorded." />
            </div>
          </div>
          <p className="muted">Snapshot generated {fmtTime(summary.data.generatedAt)} · auto-refresh every {Math.round(refreshMs / 1000)}s</p>
        </>
      )}

      <div className="card">
        <h3>Dead-letter runs</h3>
        <div className="toolbar" role="search">
          <select
            value={failureCategory}
            onChange={(e) => setFilter('failureCategory', e.target.value)}
            aria-label="Failure category filter"
          >
            <option value="">All categories</option>
            {categories.map((c) => <option key={c} value={c}>{c}</option>)}
          </select>
          <input
            placeholder="Job ID"
            inputMode="numeric"
            value={jobId}
            onChange={(e) => setFilter('jobId', e.target.value)}
            aria-label="Dead-letter job filter"
          />
          {activeFilters.length > 0 && (
            <span className="chips">
              {activeFilters.map((c) => <span key={c} className="chip">{c}</span>)}
              <button className="btn sm ghost" onClick={clearFilters}>Clear all</button>
            </span>
          )}
        </div>
      </div>

      {deadLetters.isPending ? <Loading /> : deadLetters.isError ? (
        <ErrorState error={deadLetters.error} onRetry={() => deadLetters.refetch()} />
      ) : deadLetters.data.items.length === 0 ? (
        <Empty title="No dead letters match" hint="Adjust the filters or inspect all runs." />
      ) : (
        <>
          <div className="tablewrap">
            <table className="grid">
              <thead>
                <tr>
                  <th>Run</th>
                  <th>Job</th>
                  <th>Status</th>
                  <th>Failure category</th>
                  <th>Attempts</th>
                  <th>Dead-letter reason</th>
                  <th>Dead-lettered</th>
                  <th>Action</th>
                </tr>
              </thead>
              <tbody>
                {deadLetters.data.items.map((r) => (
                  <tr key={r.id}>
                    <td><Link to={`/runs/${r.id}`} className="mono">#{r.id}</Link></td>
                    <td><Link to={`/jobs/${r.jobId}`}>{r.jobName ?? r.jobId}</Link></td>
                    <td><Badge value={r.status} /></td>
                    <td><Badge value={r.failureCategory ?? 'UNKNOWN'} /></td>
                    <td>{r.attemptCount}/{r.maxAttempts}</td>
                    <td className="muted" style={{ whiteSpace: 'normal', maxWidth: 360 }}>
                      {r.deadLetterReason ?? r.failureReason ?? '—'}
                    </td>
                    <td>{fmtTime(r.deadLetteredAt)}</td>
                    <td><Link className="btn sm" to={`/runs/${r.id}`}>Open run</Link></td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
          <Pagination
            page={page}
            totalPages={deadLetters.data.totalPages}
            totalElements={deadLetters.data.totalElements}
            onPage={setPage}
          />
        </>
      )}
    </>
  )
}

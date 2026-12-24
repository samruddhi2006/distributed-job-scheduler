import { useState } from 'react'
import { useQuery } from '@tanstack/react-query'
import { Link } from 'react-router-dom'
import { executionsApi } from '../lib/api/resources'
import { usePrefs } from '../lib/prefs'
import { Badge, Empty, ErrorState, Loading, Pagination } from '../components/ui'
import { PageHeader } from '../components/layout'
import { fmtTime } from '../lib/format'

// Legacy execution history: read-only, pre-durable-model, server-paginated
// newest-first. No new rows are written in durable mode; use Runs for current work.
export default function Executions() {
  const { pageSize } = usePrefs()
  const [jobId, setJobId] = useState('')
  const [activeJob, setActiveJob] = useState<number | null>(null)
  const [page, setPage] = useState(0)

  const query = useQuery({
    queryKey: ['executions', 'job', activeJob, page, pageSize],
    queryFn: () => executionsApi.byJob(activeJob!, page, pageSize),
    enabled: activeJob !== null,
  })

  function load() {
    const id = Number(jobId)
    if (!jobId.trim() || Number.isNaN(id)) return
    setPage(0)
    setActiveJob(id)
  }

  return (
    <>
      <PageHeader title="Legacy executions" sub="Historical job_execution rows (read-only). No verified one-to-one mapping to durable runs is implied." />
      <div className="toolbar" role="search">
        <input placeholder="Job ID" inputMode="numeric" value={jobId} onChange={(e) => setJobId(e.target.value)} aria-label="Job ID" />
        <button className="btn primary" disabled={!jobId.trim()} onClick={load}>Load history</button>
      </div>
      {activeJob === null && <Empty title="Enter a job ID" hint="Legacy history is looked up per job, newest first." />}
      {query.isFetching && <Loading />}
      {query.isError && <ErrorState error={query.error} />}
      {query.data && query.data.items.length === 0 && <Empty title="No legacy executions for this job" />}
      {query.data && query.data.items.length > 0 && (
        <>
          <div className="tablewrap"><table className="grid">
            <thead><tr><th>Execution</th><th>Status</th><th>Attempt</th><th>Worker</th><th>Start</th><th>End</th></tr></thead>
            <tbody>{query.data.items.map((e) => (
              <tr key={e.id}>
                <td><Link to={`/executions/${e.id}`} className="mono">#{e.id}</Link></td>
                <td><Badge value={e.status} /></td>
                <td>{e.attemptNumber ?? '—'}</td>
                <td>{e.workerId ?? '—'}</td>
                <td>{fmtTime(e.startTime)}</td>
                <td>{fmtTime(e.endTime)}</td>
              </tr>
            ))}</tbody>
          </table></div>
          <Pagination page={page} totalPages={query.data.totalPages} totalElements={query.data.totalElements} onPage={setPage} />
        </>
      )}
    </>
  )
}

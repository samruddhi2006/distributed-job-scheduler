import { useEffect, useState } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { Link } from 'react-router-dom'
import { jobsApi } from '../lib/api/resources'
import { Badge, ConfirmDialog, Empty, ErrorState, Loading, Pagination, useToast } from '../components/ui'
import { PageHeader } from '../components/layout'
import { usePrefs } from '../lib/prefs'
import { useAuth } from '../lib/auth'
import { fmtRelative } from '../lib/format'

export default function Jobs() {
  const { isAdmin } = useAuth()
  const { pageSize } = usePrefs()
  const qc = useQueryClient()
  const toast = useToast()
  const [q, setQ] = useState('')
  const [debounced, setDebounced] = useState('')
  const [status, setStatus] = useState('')
  const [type, setType] = useState('')
  const [page, setPage] = useState(0)
  const [pendingDelete, setPendingDelete] = useState<number | null>(null)

  useEffect(() => {
    const id = window.setTimeout(() => { setDebounced(q.trim()); setPage(0) }, 350)
    return () => window.clearTimeout(id)
  }, [q])

  const jobs = useQuery({
    queryKey: ['jobs', debounced, status, type, page, pageSize],
    queryFn: () => jobsApi.list({
      search: debounced || undefined,
      status: status || undefined,
      type: type || undefined,
      page, size: pageSize,
    }),
  })
  const del = useMutation({
    mutationFn: (id: number) => jobsApi.remove(id),
    onSuccess: () => {
      setPendingDelete(null)
      toast.push('ok', 'Job deleted.')
      void qc.invalidateQueries({ queryKey: ['jobs'] })
    },
    onError: (e: unknown) => {
      setPendingDelete(null)
      toast.push('bad', e instanceof Error ? e.message : 'Delete failed.')
    },
  })
  const pauseToggle = useMutation({
    mutationFn: ({ id, active }: { id: number; active: boolean }) =>
      active ? jobsApi.pause(id) : jobsApi.resume(id),
    onSuccess: (j) => {
      toast.push('ok', `Job ${j.status === 'ACTIVE' ? 'resumed' : 'paused'}.`)
      void qc.invalidateQueries({ queryKey: ['jobs'] })
    },
    onError: (e: unknown) => toast.push('bad', e instanceof Error ? e.message : 'Update failed.'),
  })

  function resetPage() { setPage(0) }

  return (
    <>
      <PageHeader title="Jobs" sub="Scheduled job definitions — server-paginated, filter chips included" actions={isAdmin ? <Link className="btn primary" to="/jobs/new">+ New job</Link> : undefined} />
      <div className="toolbar" role="search">
        <input placeholder="Search by name…" value={q} onChange={(e) => setQ(e.target.value)} aria-label="Search jobs" />
        <select value={status} onChange={(e) => { setStatus(e.target.value); resetPage() }} aria-label="Status filter">
          <option value="">All statuses</option><option>ACTIVE</option><option>PAUSED</option>
        </select>
        <select value={type} onChange={(e) => { setType(e.target.value); resetPage() }} aria-label="Type filter">
          <option value="">All types</option><option>API</option><option>SCRIPT</option><option>DATABASE</option>
        </select>
        {(debounced || status || type) && (
          <span className="chips">
            {debounced && <span className="chip">“{debounced}”</span>}
            {status && <span className="chip">{status}</span>}
            {type && <span className="chip">{type}</span>}
            <button className="btn sm ghost" onClick={() => { setQ(''); setDebounced(''); setStatus(''); setType(''); resetPage() }}>Clear</button>
          </span>
        )}
      </div>
      {jobs.isPending ? <Loading /> : jobs.isError ? <ErrorState error={jobs.error} onRetry={() => jobs.refetch()} /> :
        jobs.data.items.length === 0 ? <Empty title="No jobs found" hint={isAdmin ? 'Create a job or clear the filters.' : 'Clear the filters.'} action={isAdmin ? <Link className="btn primary" to="/jobs/new">+ New job</Link> : undefined} /> : (
          <>
            <div className="tablewrap"><table className="grid">
              <thead><tr><th>Name</th><th>Type</th><th>Status</th><th>Schedule</th><th>TZ</th><th>Last run</th><th>Actions</th></tr></thead>
              <tbody>{jobs.data.items.map((j) => (
                <tr key={j.id}>
                  <td><Link to={`/jobs/${j.id}`}>{j.name}</Link></td>
                  <td><Badge value={j.type} /></td>
                  <td><Badge value={j.status} /></td>
                  <td className="mono">{j.scheduleExpression}</td>
                  <td>{j.timezone ?? 'UTC'}</td>
                  <td>{fmtRelative(j.lastExecutedAt)}</td>
                  <td>
                    <Link className="btn sm" to={`/jobs/${j.id}`}>View</Link>{' '}
                    <Link className="btn sm" to={`/runs?jobId=${j.id}`}>Runs</Link>
                    {isAdmin && <>{' '}
                      <button
                        className="btn sm"
                        disabled={pauseToggle.isPending}
                        onClick={() => pauseToggle.mutate({ id: j.id, active: j.status === 'ACTIVE' })}
                      >
                        {j.status === 'ACTIVE' ? 'Pause' : 'Resume'}
                      </button>{' '}
                      <button className="btn sm danger" onClick={() => setPendingDelete(j.id)}>Delete</button>
                    </>}
                  </td>
                </tr>
              ))}</tbody>
            </table></div>
            <Pagination page={page} totalPages={jobs.data.totalPages} totalElements={jobs.data.totalElements} onPage={setPage} />
          </>
        )}
      {pendingDelete !== null && (
        <ConfirmDialog
          title="Delete job?"
          body={<p>Delete job <b>#{pendingDelete}</b>? Jobs with execution history cannot be deleted — pause them instead. This cannot be undone.</p>}
          confirmLabel="Delete job" danger busy={del.isPending}
          onConfirm={() => del.mutate(pendingDelete)}
          onClose={() => setPendingDelete(null)}
        />
      )}
    </>
  )
}

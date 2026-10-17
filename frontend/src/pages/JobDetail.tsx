import { useState } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { Link, useNavigate, useParams } from 'react-router-dom'
import { executionsApi, jobsApi, runsApi } from '../lib/api/resources'
import { errorMessage } from '../lib/api/client'
import { Badge, CodeBlock, ConfirmDialog, Empty, ErrorState, Loading, Pagination, useToast } from '../components/ui'
import { PageHeader } from '../components/layout'
import { useAuth } from '../lib/auth'
import { fmtTime } from '../lib/format'

export default function JobDetail() {
  const { isAdmin } = useAuth()
  const { jobId } = useParams()
  const id = Number(jobId)
  const navigate = useNavigate()
  const qc = useQueryClient()
  const toast = useToast()
  const [tab, setTab] = useState<'overview' | 'config' | 'runs' | 'history'>('overview')
  const [confirmDelete, setConfirmDelete] = useState(false)
  const [histPage, setHistPage] = useState(0)

  const job = useQuery({ queryKey: ['jobs', id], queryFn: () => jobsApi.get(id) })
  const runs = useQuery({
    queryKey: ['runs', 'job', id], queryFn: () => runsApi.search({ jobId: id, page: 0, size: 10 }),
    enabled: tab === 'runs',
  })
  const history = useQuery({
    queryKey: ['executions', 'job', id, histPage],
    queryFn: () => executionsApi.byJob(id, histPage, 10),
    enabled: tab === 'history',
  })

  const pauseToggle = useMutation({
    mutationFn: (active: boolean) => active ? jobsApi.pause(id) : jobsApi.resume(id),
    onSuccess: (j) => {
      toast.push('ok', `Job ${j.status === 'ACTIVE' ? 'resumed' : 'paused'}.`)
      void qc.invalidateQueries({ queryKey: ['jobs', id] })
    },
    onError: (e) => toast.push('bad', errorMessage(e)),
  })
  const del = useMutation({
    mutationFn: () => jobsApi.remove(id),
    onSuccess: () => { toast.push('ok', 'Job deleted.'); navigate('/jobs') },
    onError: (e) => { setConfirmDelete(false); toast.push('bad', errorMessage(e)) },
  })
  const trigger = useMutation({
    mutationFn: () => runsApi.trigger(id, undefined, `ui-${Date.now()}`),
    onSuccess: (run) => navigate(`/runs/${run.id}`),
    onError: (e) => toast.push('bad', errorMessage(e)),
  })

  if (job.isPending) return <Loading />
  if (job.isError) return <ErrorState error={job.error} />
  const j = job.data

  return (
    <>
      <PageHeader
        title={j.name}
        sub={`Job #${j.id} · ${j.type} · timezone ${j.timezone ?? 'UTC'}`}
        actions={<>
          {isAdmin && <>
            <button className="btn" disabled={pauseToggle.isPending}
              onClick={() => pauseToggle.mutate(j.status === 'ACTIVE')}>{j.status === 'ACTIVE' ? 'Pause' : 'Resume'}</button>{' '}
            <Link className="btn" to={`/jobs/${id}/edit`}>Edit</Link>{' '}
          </>}
          <button className="btn" disabled={trigger.isPending} onClick={() => trigger.mutate()}>
            {trigger.isPending ? 'Triggering…' : 'Trigger now'}</button>
          {isAdmin && <>{' '}
            <button className="btn danger" onClick={() => setConfirmDelete(true)}>Delete</button>
          </>}
        </>}
      />

      <p><Badge value={j.status} /> <Badge value={j.type} /></p>
      <div className="tabs" role="tablist">
        {(['overview', 'config', 'runs', 'history'] as const).map((t) => (
          <button key={t} role="tab" aria-selected={tab === t} className={tab === t ? 'active' : ''} onClick={() => setTab(t)}>
            {t === 'overview' ? 'Overview' : t === 'config' ? 'Configuration' : t === 'runs' ? 'Runs' : 'Execution history'}
          </button>
        ))}
      </div>
      {tab === 'overview' && (
        <div className="card"><dl className="kv">
          <dt>Schedule</dt><dd className="mono">{j.scheduleExpression}</dd>
          <dt>Timezone</dt><dd>{j.timezone ?? 'UTC'}</dd>
          <dt>Retries</dt><dd>max {j.maxRetries ?? 0}, base delay {j.retryDelaySeconds ?? 60}s</dd>
          <dt>Overlap</dt><dd>{j.allowOverlap ? 'allowed' : 'forbidden'}</dd>
          <dt>Timeout</dt><dd>{j.timeoutSeconds ?? 30}s · priority {j.priority ?? 5}</dd>
          <dt>Payload version</dt><dd>{j.payloadVersion ?? 1}</dd>
          <dt>Last executed</dt><dd>{fmtTime(j.lastExecutedAt)}</dd>
          <dt>Created / updated</dt><dd>{fmtTime(j.createdAt)} / {fmtTime(j.updatedAt)}</dd>
        </dl></div>
      )}
      {tab === 'config' && (
        <div className="card">
          <p className="muted">Current configuration. Historical runs keep the payload they executed with — editing here never rewrites history.</p>
          <dl className="kv">
            <dt>Description</dt><dd>{j.description ?? '—'}</dd>
            <dt>Payload</dt><dd><CodeBlock code={j.payload ?? null} lang="json" /></dd>
          </dl>
          <p className="muted">Payloads are admin-visible and may carry target details — never paste secrets here.</p>
          {isAdmin && <p><Link className="btn" to={`/jobs/${id}/edit`}>Edit configuration</Link></p>}
        </div>
      )}
      {tab === 'runs' && (
        runs.isPending ? <Loading /> : runs.isError ? <ErrorState error={runs.error} /> :
          runs.data.items.length === 0 ? <Empty title="No runs yet" hint="Trigger the job to create the first run." /> : (
            <div className="tablewrap"><table className="grid">
              <thead><tr><th>Run</th><th>Occurrence</th><th>Status</th><th>Attempts</th><th>Updated</th></tr></thead>
              <tbody>{runs.data.items.map((r) => (
                <tr key={r.id}>
                  <td><Link to={`/runs/${r.id}`} className="mono">#{r.id}</Link></td>
                  <td className="mono">{r.occurrenceKey}</td>
                  <td><Badge value={r.status} /></td>
                  <td>{r.attemptCount}/{r.maxAttempts}</td>
                  <td>{fmtTime(r.updatedAt)}</td>
                </tr>
              ))}</tbody>
            </table></div>
          )
      )}
      {tab === 'history' && (
        history.isPending ? <Loading /> : history.isError ? <ErrorState error={history.error} /> :
          history.data.items.length === 0 ? <Empty title="No legacy executions" /> : (
            <>
              <div className="tablewrap"><table className="grid">
                <thead><tr><th>Execution</th><th>Status</th><th>Attempt</th><th>Start</th><th>End</th></tr></thead>
                <tbody>{history.data.items.map((e) => (
                  <tr key={e.id}>
                    <td><Link to={`/executions/${e.id}`} className="mono">#{e.id}</Link></td>
                    <td><Badge value={e.status} /></td>
                    <td>{e.attemptNumber ?? '—'}</td>
                    <td>{fmtTime(e.startTime)}</td>
                    <td>{fmtTime(e.endTime)}</td>
                  </tr>
                ))}</tbody>
              </table></div>
              <Pagination page={histPage} totalPages={history.data.totalPages} totalElements={history.data.totalElements} onPage={setHistPage} />
            </>
          )
      )}
      {confirmDelete && (
        <ConfirmDialog
          title="Delete job?" confirmLabel="Delete job" danger busy={del.isPending}
          body={<p>Delete <b>{j.name}</b>? Blocked with a conflict when history exists — pause instead.</p>}
          onConfirm={() => del.mutate()} onClose={() => setConfirmDelete(false)}
        />
      )}
    </>
  )
}

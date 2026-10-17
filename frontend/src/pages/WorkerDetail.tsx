import { useState } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { Link, useParams } from 'react-router-dom'
import { runsApi, workersApi } from '../lib/api/resources'
import { errorMessage } from '../lib/api/client'
import { Badge, ConfirmDialog, ErrorState, Loading, useToast } from '../components/ui'
import { PageHeader } from '../components/layout'
import { useAuth } from '../lib/auth'
import { fmtRelative, fmtTime, heartbeatHealth } from '../lib/format'

export default function WorkerDetail() {
  const { isAdmin } = useAuth()
  const { workerId } = useParams()
  const id = Number(workerId)
  const qc = useQueryClient()
  const toast = useToast()
  const [confirmOff, setConfirmOff] = useState(false)

  const worker = useQuery({ queryKey: ['workers', id], queryFn: () => workersApi.get(id) })
  const recent = useQuery({ queryKey: ['runs', 'worker', id], queryFn: () => runsApi.search({ workerId: id, page: 0, size: 10 }) })
  const off = useMutation({
    mutationFn: () => workersApi.deregister(id),
    onSuccess: () => {
      setConfirmOff(false)
      toast.push('ok', 'Worker deregistered (OFFLINE, sticky).')
      void qc.invalidateQueries({ queryKey: ['workers', id] })
    },
    onError: (e) => { setConfirmOff(false); toast.push('bad', errorMessage(e)) },
  })

  if (worker.isPending) return <Loading />
  if (worker.isError) return <ErrorState error={worker.error} />
  const w = worker.data
  const health = heartbeatHealth(w.lastHeartbeat)

  return (
    <>
      <PageHeader
        title={w.workerName}
        sub={`Worker #${w.id} · ${w.host}:${w.port}`}
        actions={isAdmin && w.status !== 'OFFLINE'
          ? <button className="btn danger" onClick={() => setConfirmOff(true)}>Deregister</button>
          : undefined}
      />
      <p><Badge value={w.status} /> <span className={`health-tag ${health}`}>● heartbeat {health}</span></p>
      <div className="card"><dl className="kv">
        <dt>Endpoint</dt><dd className="mono">{w.host}:{w.port} (scheduler→worker only; credentials never shown)</dd>
        <dt>Last heartbeat</dt><dd>{fmtTime(w.lastHeartbeat)} ({fmtRelative(w.lastHeartbeat)})</dd>
        <dt>Health note</dt><dd className="muted">Heartbeat expiry marks suspicion (INACTIVE), not proof of stop. Lease expiry + fencing is the recovery trigger — see the run's lease state, not just this page.</dd>
      </dl></div>
      <div className="card">
        <h3>Recent runs owned by this worker</h3>
        {recent.isPending ? <Loading /> : recent.isError ? <ErrorState error={recent.error} /> :
          recent.data.items.length === 0 ? <p className="muted">No runs found for this worker.</p> : (
            <div className="tablewrap"><table className="grid">
              <thead><tr><th>Run</th><th>Job</th><th>Status</th><th>Attempts</th><th>Updated</th></tr></thead>
              <tbody>{recent.data.items.map((r) => (
                <tr key={r.id}>
                  <td><Link to={`/runs/${r.id}`} className="mono">#{r.id}</Link></td>
                  <td><Link to={`/jobs/${r.jobId}`}>{r.jobId}</Link></td>
                  <td><Badge value={r.status} /></td>
                  <td>{r.attemptCount}/{r.maxAttempts}</td>
                  <td>{fmtTime(r.updatedAt)}</td>
                </tr>
              ))}</tbody>
            </table></div>
          )}
      </div>
      {confirmOff && (
        <ConfirmDialog title="Deregister worker?" confirmLabel="Deregister" danger busy={off.isPending}
          body={<p>Deregister <b>{w.workerName}</b>? The status is sticky OFFLINE and heartbeats will not revive it.</p>}
          onConfirm={() => off.mutate()} onClose={() => setConfirmOff(false)} />
      )}
    </>
  )
}

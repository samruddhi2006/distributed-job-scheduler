import { useEffect, useState } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { Link } from 'react-router-dom'
import { workersApi } from '../lib/api/resources'
import { usePrefs } from '../lib/prefs'
import { Badge, ConfirmDialog, Empty, ErrorState, Loading, Pagination, useToast } from '../components/ui'
import { PageHeader } from '../components/layout'
import { useAuth } from '../lib/auth'
import { fmtRelative, heartbeatHealth } from '../lib/format'

export default function Workers() {
  const { isAdmin } = useAuth()
  const { refreshMs, pageSize } = usePrefs()
  const qc = useQueryClient()
  const toast = useToast()
  const [q, setQ] = useState('')
  const [debounced, setDebounced] = useState('')
  const [status, setStatus] = useState('')
  const [page, setPage] = useState(0)
  const [deregister, setDeregister] = useState<number | null>(null)

  useEffect(() => {
    const id = window.setTimeout(() => { setDebounced(q.trim()); setPage(0) }, 350)
    return () => window.clearTimeout(id)
  }, [q])

  const workers = useQuery({
    queryKey: ['workers', debounced, status, page, pageSize],
    queryFn: () => workersApi.list({ search: debounced || undefined, status: status || undefined, page, size: pageSize }),
    refetchInterval: refreshMs,
  })
  function refresh(msg: string) {
    toast.push('ok', msg)
    void qc.invalidateQueries({ queryKey: ['workers'] })
  }
  const enable = useMutation({
    mutationFn: (id: number) => workersApi.enable(id),
    onSuccess: () => refresh('Worker enabled.'),
    onError: (e: unknown) => toast.push('bad', e instanceof Error ? e.message : 'Enable failed.'),
  })
  const disable = useMutation({
    mutationFn: (id: number) => workersApi.disable(id),
    onSuccess: () => refresh('Worker disabled.'),
    onError: (e: unknown) => toast.push('bad', e instanceof Error ? e.message : 'Disable failed.'),
  })
  const drain = useMutation({
    mutationFn: (id: number) => workersApi.drain(id),
    onSuccess: () => refresh('Worker draining.'),
    onError: (e: unknown) => toast.push('bad', e instanceof Error ? e.message : 'Drain failed.'),
  })
  const off = useMutation({
    mutationFn: (id: number) => workersApi.deregister(id),
    onSuccess: () => {
      setDeregister(null)
      toast.push('ok', 'Worker deregistered (OFFLINE, sticky).')
      void qc.invalidateQueries({ queryKey: ['workers'] })
    },
    onError: (e: unknown) => {
      setDeregister(null)
      toast.push('bad', e instanceof Error ? e.message : 'Deregister failed.')
    },
  })

  return (
    <>
      <PageHeader title="Workers" sub="Execution fleet. Health = persisted status × live heartbeat age — a stale ACTIVE worker is not healthy." />
      <div className="toolbar" role="search">
        <input placeholder="Search by name…" value={q} onChange={(e) => setQ(e.target.value)} aria-label="Search workers" />
        <select value={status} onChange={(e) => { setStatus(e.target.value); setPage(0) }} aria-label="Worker status filter">
          <option value="">All statuses</option><option>ACTIVE</option><option>INACTIVE</option><option>OFFLINE</option>
        </select>
      </div>
      {workers.isPending ? <Loading /> : workers.isError ? <ErrorState error={workers.error} onRetry={() => workers.refetch()} /> :
        workers.data.items.length === 0 ? <Empty title="No workers found" /> : (
          <>
            <div className="tablewrap"><table className="grid">
              <thead><tr><th>Name</th><th>Endpoint</th><th>Status</th><th>Liveness</th><th>Heartbeat</th><th>Capacity</th><th>Actions</th></tr></thead>
              <tbody>{workers.data.items.map((w) => {
                const health = heartbeatHealth(w.lastHeartbeat)
                const liveness = w.liveness ?? (health === 'stale' ? 'STALE' : w.status === 'ACTIVE' ? 'ONLINE' : 'OFFLINE')
                const livenessText = liveness === 'ONLINE' ? '● ONLINE' : liveness === 'OFFLINE' ? '✕ OFFLINE' : `⚠ ${liveness}`
                const age = w.heartbeatAgeSeconds == null ? fmtRelative(w.lastHeartbeat) : `${w.heartbeatAgeSeconds}s ago`
                return (
                  <tr key={w.id}>
                    <td><Link to={`/workers/${w.id}`}>{w.workerName}</Link></td>
                    <td className="mono">{w.host}:{w.port}</td>
                    <td><Badge value={w.status} /></td>
                    <td>{livenessText}</td>
                    <td>{age}</td>
                    <td>{w.maxConcurrency == null ? '∞' : w.maxConcurrency}</td>
                    <td>
                      <Link className="btn sm" to={`/workers/${w.id}`}>View</Link>{' '}
                      <Link className="btn sm" to={`/runs?workerId=${w.id}`}>Runs</Link>{' '}
                      {isAdmin && w.enabled !== false && !w.draining && (
                        <button className="btn sm" onClick={() => drain.mutate(w.id)}>Drain</button>
                      )}{' '}
                      {isAdmin && w.enabled !== false && (
                        <button className="btn sm" onClick={() => disable.mutate(w.id)}>Disable</button>
                      )}{' '}
                      {isAdmin && w.enabled === false && (
                        <button className="btn sm" onClick={() => enable.mutate(w.id)}>Enable</button>
                      )}{' '}
                      {isAdmin && w.status !== 'OFFLINE' && (
                        <button className="btn sm danger" onClick={() => setDeregister(w.id)}>Deregister</button>
                      )}
                    </td>
                  </tr>
                )
              })}</tbody>
            </table></div>
            <Pagination page={page} totalPages={workers.data.totalPages} totalElements={workers.data.totalElements} onPage={setPage} />
          </>
        )}
      {deregister !== null && (
        <ConfirmDialog
          title="Deregister worker?" confirmLabel="Deregister" danger busy={off.isPending}
          body={<p>Mark worker <b>#{deregister}</b> OFFLINE? In-flight leases expire via the reconciler; side effects are not stopped.</p>}
          onConfirm={() => off.mutate(deregister)} onClose={() => setDeregister(null)}
        />
      )}
    </>
  )
}

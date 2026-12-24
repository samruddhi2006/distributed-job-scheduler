import { useState } from 'react'
import { useQuery } from '@tanstack/react-query'
import { Link, useSearchParams } from 'react-router-dom'
import { auditApi } from '../lib/api/resources'
import type { AuditEvent } from '../lib/api/types'
import { usePrefs } from '../lib/prefs'
import { Empty, ErrorState, Loading, Pagination } from '../components/ui'
import { PageHeader } from '../components/layout'
import { fmtTime } from '../lib/format'

const resourceTypes = ['', 'job', 'run', 'worker', 'user']

// Common actions offered as datalist suggestions; the filter is an exact
// match against audit_events.action, and the server is the source of truth.
const knownActions = [
  'job.create', 'job.update', 'job.delete', 'job.pause', 'job.resume',
  'run.trigger', 'run.retry', 'run.cancel',
  'worker.register', 'worker.deregister',
  'user.signup', 'user.login', 'user.password_change', 'user.role_change',
  'user.enable', 'user.disable', 'user.seed', 'user.admin_reset',
]

function ResourceCell({ event }: { event: AuditEvent }) {
  if (!event.resourceType || !event.resourceId) return <td className="mono">—</td>
  const id = Number(event.resourceId)
  const numeric = Number.isFinite(id)
  const label = `${event.resourceType} #${event.resourceId}`
  if (!numeric) return <td className="mono">{label}</td>
  const to = event.resourceType === 'job' ? `/jobs/${id}`
    : event.resourceType === 'run' ? `/runs/${id}`
      : event.resourceType === 'worker' ? `/workers/${id}`
        : null
  return <td>{to ? <Link to={to} className="mono">{label}</Link> : <span className="mono">{label}</span>}</td>
}

export default function Audit() {
  const { pageSize } = usePrefs()
  const [sp, setSp] = useSearchParams()
  const actor = sp.get('actor') ?? ''
  const action = sp.get('action') ?? ''
  const resourceType = sp.get('resourceType') ?? ''
  const resourceId = sp.get('resourceId') ?? ''
  const [page, setPage] = useState(0)

  function setFilter(key: string, value: string) {
    setPage(0)
    const next = new URLSearchParams(sp)
    if (value) next.set(key, value); else next.delete(key)
    setSp(next)
  }

  const query = useQuery({
    queryKey: ['audit', actor, action, resourceType, resourceId, page, pageSize],
    queryFn: () => auditApi.search({
      actor: actor || undefined,
      action: action || undefined,
      resourceType: resourceType || undefined,
      resourceId: resourceId || undefined,
      page, size: pageSize,
    }),
  })

  return (
    <>
      <PageHeader title="Audit log" sub="Durable trail of administrative mutations: jobs, manual runs, worker and user administration. Written in the same transaction as the change it records." />
      <div className="toolbar" role="search">
        <input placeholder="Actor (exact)" value={actor} onChange={(e) => setFilter('actor', e.target.value)} aria-label="Actor filter" />
        <input placeholder="Action (exact)" list="audit-actions" value={action} onChange={(e) => setFilter('action', e.target.value)} aria-label="Action filter" />
        <datalist id="audit-actions">
          {knownActions.map((a) => <option key={a} value={a} />)}
        </datalist>
        <select value={resourceType} onChange={(e) => setFilter('resourceType', e.target.value)} aria-label="Resource type filter">
          {resourceTypes.map((t) => <option key={t} value={t}>{t || 'All resources'}</option>)}
        </select>
        <input placeholder="Resource ID" inputMode="numeric" value={resourceId} onChange={(e) => setFilter('resourceId', e.target.value)} aria-label="Resource ID filter" />
      </div>
      {query.isPending ? <Loading /> : query.isError ? <ErrorState error={query.error} onRetry={() => query.refetch()} /> :
        query.data.items.length === 0 ? <Empty title="No audit events match" /> : (
          <>
            <div className="tablewrap"><table className="grid">
              <thead><tr><th>When</th><th>Actor</th><th>Action</th><th>Resource</th><th>Detail</th><th>Request</th></tr></thead>
              <tbody>{query.data.items.map((e) => (
                <tr key={e.id}>
                  <td>{fmtTime(e.createdAt)}</td>
                  <td className="mono">{e.actor}</td>
                  <td className="mono">{e.action}</td>
                  <ResourceCell event={e} />
                  <td><span className="ellipsis" title={e.detail ?? ''}>{e.detail ?? '—'}</span></td>
                  <td className="mono muted">{e.requestId ? e.requestId.slice(0, 8) : '—'}</td>
                </tr>
              ))}</tbody>
            </table></div>
            <Pagination page={page} totalPages={query.data.totalPages} totalElements={query.data.totalElements} onPage={setPage} />
          </>
        )}
    </>
  )
}

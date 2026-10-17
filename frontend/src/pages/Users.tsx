import { useEffect, useState } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { usersApi } from '../lib/api/resources'
import type { Role } from '../lib/api/types'
import { Badge, ConfirmDialog, Empty, ErrorState, Loading, Pagination, useToast } from '../components/ui'
import { PageHeader } from '../components/layout'
import { useAuth } from '../lib/auth'
import { usePrefs } from '../lib/prefs'
import { fmtRelative, fmtTime } from '../lib/format'
import { errorMessage } from '../lib/api/client'

// Admin user administration. The backend is the source of truth (ADMIN-only
// route, self-lockout guards); this page mirrors that contract for the admins
// who use it — operators never reach it.
export default function Users() {
  const { username: me } = useAuth()
  const { pageSize } = usePrefs()
  const qc = useQueryClient()
  const toast = useToast()
  const [q, setQ] = useState('')
  const [debounced, setDebounced] = useState('')
  const [page, setPage] = useState(0)
  const [pendingDisable, setPendingDisable] = useState<number | null>(null)

  useEffect(() => {
    const id = window.setTimeout(() => { setDebounced(q.trim()); setPage(0) }, 350)
    return () => window.clearTimeout(id)
  }, [q])

  const users = useQuery({
    queryKey: ['users', debounced, page, pageSize],
    queryFn: () => usersApi.list({ search: debounced || undefined, page, size: pageSize }),
  })

  const update = useMutation({
    mutationFn: ({ id, changes }: { id: number; changes: { role?: Role; enabled?: boolean } }) =>
      usersApi.update(id, changes),
    onSuccess: (u, vars) => {
      setPendingDisable(null)
      if (vars.changes.enabled === false) toast.push('ok', `User '${u.username}' disabled; their sessions were revoked.`)
      else if (vars.changes.enabled === true) toast.push('ok', `User '${u.username}' enabled.`)
      else toast.push('ok', `Role for '${u.username}' changed to ${u.role}.`)
      void qc.invalidateQueries({ queryKey: ['users'] })
    },
    onError: (e: unknown) => {
      setPendingDisable(null)
      toast.push('bad', errorMessage(e))
    },
  })

  return (
    <>
      <PageHeader title="Users" sub="Accounts and roles. New signups are operators; admins manage everything. Disabling a user revokes their sessions immediately." />
      <div className="toolbar" role="search">
        <input placeholder="Search by username…" value={q} onChange={(e) => setQ(e.target.value)} aria-label="Search users" />
      </div>
      {users.isPending ? <Loading /> : users.isError ? <ErrorState error={users.error} onRetry={() => users.refetch()} /> :
        users.data.items.length === 0 ? <Empty title="No users found" /> : (
          <>
            <div className="tablewrap"><table className="grid">
              <thead><tr><th>ID</th><th>Username</th><th>Role</th><th>Status</th><th>Created</th><th>Last login</th><th>Actions</th></tr></thead>
              <tbody>{users.data.items.map((u) => {
                const isSelf = u.username === me
                const busy = update.isPending && update.variables?.id === u.id
                return (
                  <tr key={u.id}>
                    <td className="mono">#{u.id}</td>
                    <td className="mono">{u.username}{isSelf && <> <span className="chip">you</span></>}</td>
                    <td><Badge value={u.role} /></td>
                    <td>{u.enabled ? <span className="chip">● enabled</span> : <span className="chip">⛔ disabled</span>}</td>
                    <td>{fmtTime(u.createdAt)}</td>
                    <td>{fmtRelative(u.lastLoginAt)}</td>
                    <td>
                      <select
                        value={u.role}
                        disabled={isSelf || busy}
                        aria-label={`Role for ${u.username}`}
                        onChange={(e) => update.mutate({ id: u.id, changes: { role: e.target.value as Role } })}
                      >
                        <option value="OPERATOR">OPERATOR</option>
                        <option value="ADMIN">ADMIN</option>
                      </select>{' '}
                      {u.enabled
                        ? <button className="btn sm danger" disabled={isSelf || busy} onClick={() => setPendingDisable(u.id)}>Disable</button>
                        : <button className="btn sm" disabled={busy} onClick={() => update.mutate({ id: u.id, changes: { enabled: true } })}>Enable</button>}
                    </td>
                  </tr>
                )
              })}</tbody>
            </table></div>
            <Pagination page={page} totalPages={users.data.totalPages} totalElements={users.data.totalElements} onPage={setPage} />
          </>
        )}
      {pendingDisable !== null && (
        <ConfirmDialog
          title="Disable user?" confirmLabel="Disable user" danger busy={update.isPending}
          body={<p>Disable user <b>#{pendingDisable}</b>? They are signed out everywhere immediately and cannot sign in until re-enabled. They can be re-enabled at any time.</p>}
          onConfirm={() => update.mutate({ id: pendingDisable, changes: { enabled: false } })}
          onClose={() => setPendingDisable(null)}
        />
      )}
    </>
  )
}

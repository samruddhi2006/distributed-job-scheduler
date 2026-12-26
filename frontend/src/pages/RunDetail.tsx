import { useState } from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { Link, useParams } from 'react-router-dom'
import { runsApi } from '../lib/api/resources'
import { errorMessage } from '../lib/api/client'
import { ApiError } from '../lib/api/types'
import type { RunStatus } from '../lib/api/types'
import { useAuth } from '../lib/auth'
import { usePrefs } from '../lib/prefs'
import { Badge, CodeBlock, ConfirmDialog, ErrorState, Loading, useToast } from '../components/ui'
import { PageHeader } from '../components/layout'
import { CancelIcon, PlayIcon, RetryIcon } from '../components/icons'
import { fmtDuration, fmtTime, parseServerTime } from '../lib/format'

type StepState = 'done' | 'current' | 'failed' | 'pending'

// Run lifecycle as a state machine: QUEUED -> RUNNING -> terminal. Cancel can
// be requested from QUEUED or RUNNING and converges to CANCELLED.
function steps(status: RunStatus): Array<{ label: string; state: StepState }> {
  const terminal = status === 'SUCCEEDED' || status === 'FAILED' || status === 'CANCELLED'
  const running = status === 'RUNNING' || terminal
  const queuedState: StepState = 'done'
  const runningState: StepState = running ? (terminal ? 'done' : 'current') : 'pending'
  const finalState: StepState =
    status === 'SUCCEEDED' ? 'done'
      : status === 'FAILED' ? 'failed'
        : status === 'CANCELLED' ? 'current'
          : 'pending'
  const finalLabel = status === 'CANCELLED' ? 'Cancelled' : status === 'FAILED' ? 'Failed' : 'Succeeded'
  return [
    { label: 'Queued', state: queuedState },
    { label: 'Running', state: runningState },
    { label: finalLabel, state: finalState },
  ]
}

function attemptDuration(started?: string | null, ended?: string | null): number | null {
  if (!started || !ended) return null
  const ms = parseServerTime(ended) - parseServerTime(started)
  return Number.isNaN(ms) ? null : ms
}

export default function RunDetail() {
  const { runId } = useParams()
  const id = Number(runId)
  const qc = useQueryClient()
  const { refreshMs } = usePrefs()
  const { isAdmin } = useAuth()
  const toast = useToast()
  const [dialog, setDialog] = useState<'retry' | 'rerun' | 'cancel' | null>(null)
  const [overrideReason, setOverrideReason] = useState('')

  const run = useQuery({
    queryKey: ['runs', id],
    queryFn: () => runsApi.get(id),
    // Poll while the run is live; stop once terminal.
    refetchInterval: (q) => {
      const s = q.state.data?.status
      return s === 'QUEUED' || s === 'RUNNING' ? refreshMs : false
    },
  })
  const attempts = useQuery({
    queryKey: ['runs', id, 'attempts'],
    queryFn: () => runsApi.attempts(id),
    refetchInterval: () => {
      const s = run.data?.status
      return s === 'QUEUED' || s === 'RUNNING' ? refreshMs : false
    },
  })

  function done(msg: string) {
    setDialog(null)
    toast.push('ok', msg)
    void qc.invalidateQueries({ queryKey: ['runs', id] })
    void qc.invalidateQueries({ queryKey: ['runs'] })
  }
  function failed(e: unknown) {
    setDialog(null)
    toast.push('bad', e instanceof ApiError && e.status === 409
      ? `Conflict: ${e.message} — another operator or the scheduler changed the run first.`
      : errorMessage(e))
  }
  const retry = useMutation({
    mutationFn: (opts?: { overrideExhausted?: boolean; reason?: string }) => runsApi.retry(id, opts),
    onSuccess: () => done('Run requeued.'),
    onError: failed,
  })
  const rerun = useMutation({ mutationFn: () => runsApi.rerun(id, `ui-${Date.now()}`), onSuccess: (r) => done(`Rerun created as run #${r.id}.`), onError: failed })
  const cancel = useMutation({ mutationFn: () => runsApi.cancel(id), onSuccess: (r) => done(r.sideEffectMayContinue ? 'Cancel requested — in-flight side effects may still complete.' : 'Run cancelled.'), onError: failed })

  if (run.isPending) return <Loading />
  if (run.isError) return <ErrorState error={run.error} />
  const r = run.data
  const terminal = r.status === 'SUCCEEDED' || r.status === 'FAILED' || r.status === 'CANCELLED' || r.status === 'EXHAUSTED'
  const exhausted = r.status === 'EXHAUSTED'
  const canRetry = r.status === 'FAILED' || r.status === 'CANCELLED' || (exhausted && isAdmin)
  const origin = r.occurrenceKey.startsWith('manual:') ? 'manual' : 'scheduled'

  return (
    <>
      <PageHeader
        title={`Run #${r.id}`}
        sub={`Job ${r.jobId} · ${origin} · attempt ${r.attemptCount}/${r.maxAttempts}`}
        actions={<>
          <button className="btn" disabled={!canRetry || retry.isPending}
            title={exhausted && !isAdmin
              ? 'Exhausted runs require an administrator to override the retry budget'
              : canRetry ? 'Requeue the same logical run' : 'Only FAILED/CANCELLED runs can be retried'}
            onClick={() => setDialog('retry')}><RetryIcon />{exhausted ? 'Override & retry' : 'Retry'}</button>{' '}
          <button className="btn" disabled={!terminal || rerun.isPending}
            title={terminal ? 'Create a new manual run' : 'Only terminal runs can be rerun'}
            onClick={() => setDialog('rerun')}><PlayIcon />Rerun as new</button>{' '}
          <button className="btn danger" disabled={terminal || cancel.isPending}
            title={terminal ? 'Run is already terminal' : 'Request cancellation'}
            onClick={() => setDialog('cancel')}><CancelIcon />Cancel</button>
        </>}
      />

      {r.deadLettered && (
        <div className="card" role="status">
          <h3>Dead-lettered run</h3>
          <p>{r.deadLetterReason ?? r.failureReason ?? 'This run will not be retried automatically.'}</p>
          {r.failureCategory && <p className="muted">Category {r.failureCategory}</p>}
        </div>
      )}

      <div className="card">
        <h3>Lifecycle</h3>
        <div className="stepper" role="group" aria-label="Run state machine">
          {steps(r.status).map((st, i) => (
            <span key={st.label} style={{ display: 'inline-flex', alignItems: 'center' }}>
              {i > 0 && <span className="step-link" aria-hidden />}
              <span className={`step ${st.state}`}>
                <span className="node" aria-hidden>{st.state === 'done' ? '✓' : st.state === 'failed' ? '✕' : i + 1}</span>
                {st.label}
              </span>
            </span>
          ))}
        </div>
        <div className="chips" style={{ marginTop: 14 }}>
          <Badge value={r.status} />
          <span className="chip">{origin} run</span>
          {r.cancelRequested && <span className="chip warn">cancel requested</span>}
          {!terminal && <span className="chip">polls every {Math.round(refreshMs / 1000)}s until terminal</span>}
        </div>
        <p className="muted" style={{ marginBottom: 0 }}>
          {terminal
            ? 'Terminal state reached — this run will not change again unless you explicitly retry it.'
            : 'A live run. If an attempt fails, the scheduler retries automatically up to the attempt budget with backoff; you can also cancel cooperatively.'}
        </p>
      </div>

      <div className="split">
        <div className="card"><h3>Execution details</h3>
          <dl className="kv">
            <dt>Run id</dt><dd className="mono">#{r.id}</dd>
            <dt>Job</dt><dd><Link to={`/jobs/${r.jobId}`}>View job {r.jobId}</Link></dd>
            <dt>Occurrence key</dt><dd className="mono ellipsis">{r.occurrenceKey}</dd>
            <dt>Owner worker</dt><dd>{r.ownerWorkerId ? <Link to={`/workers/${r.ownerWorkerId}`}>worker {r.ownerWorkerId}</Link> : <span className="muted">unclaimed</span>}</dd>
            <dt>Fencing token</dt><dd className="mono">{r.fencing ?? '—'}<span className="muted"> · increments on each claim</span></dd>
            <dt>Attempts</dt><dd>{r.attemptCount} of {r.maxAttempts}</dd>
            <dt>Next attempt</dt><dd>{r.nextAttemptAt ? fmtTime(r.nextAttemptAt) : <span className="muted">not scheduled</span>}</dd>
            <dt>Duration</dt><dd>{fmtDuration(r.durationMs)}</dd>
            <dt>Failure reason</dt><dd>{r.failureReason ?? <span className="muted">—</span>}</dd>
            <dt>Created / updated</dt><dd>{fmtTime(r.createdAt)} / {fmtTime(r.updatedAt)}</dd>
          </dl>
        </div>
        <div className="card"><h3>Attempt timeline</h3>
          {attempts.isPending ? <Loading /> : attempts.isError ? <ErrorState error={attempts.error} /> :
            attempts.data.length === 0 ? <p className="muted">No attempts recorded yet — the run is queued and waiting for a worker.</p> : (
              <ol className="timeline">
                {attempts.data.map((a) => {
                  const cls = a.status === 'SUCCEEDED' ? 'ok' : (a.status === 'FAILED' || a.status === 'TIMED_OUT') ? 'bad' : 'warn'
                  return (
                    <li key={a.id} className={cls}>
                      <div style={{ display: 'flex', gap: 8, alignItems: 'center', flexWrap: 'wrap' }}>
                        <b>Attempt {a.attemptNumber}</b> <Badge value={a.status} />
                        {a.workerId && <Link to={`/workers/${a.workerId}`} className="muted">worker {a.workerId}</Link>}
                        <span className="muted">{fmtDuration(attemptDuration(a.startedAt, a.endedAt))}</span>
                      </div>
                      <div className="muted mono" style={{ fontSize: 12 }}>{fmtTime(a.startedAt)} → {fmtTime(a.endedAt)}</div>
                      {a.errorCode && <div>{a.errorCode}</div>}
                      {a.leaseExpired && <div>lease expired</div>}
                      {a.retryDelaySeconds != null && (
                        <div className="muted">backoff {(a.retryDelaySeconds / 60).toFixed(1)} min</div>
                      )}
                      {a.error && <CodeBlock code={a.error} lang="error" />}
                      {a.output && <details><summary className="muted">Output</summary><CodeBlock code={a.output} lang="output" /></details>}
                    </li>
                  )
                })}
              </ol>
            )}
        </div>
      </div>

      {dialog === 'retry' && (
        <ConfirmDialog
          title={exhausted ? 'Override exhausted budget?' : 'Retry run?'}
          confirmLabel={exhausted ? 'Override budget & retry' : 'Retry run'}
          busy={retry.isPending}
          body={exhausted ? (
            <>
              <p>This extends the budget to {r.maxAttempts + 1} attempts and records the reason in the audit log.</p>
              <label htmlFor="override-reason">Override reason</label>
              <input id="override-reason" aria-label="Override reason" value={overrideReason}
                onChange={(e) => setOverrideReason(e.target.value)} />
            </>
          ) : (
            <p>Requeue run <b>#{id}</b> as a new attempt of the <b>same logical run</b>? This continues the run's identity; the attempt counter grows.</p>
          )}
          onConfirm={() => retry.mutate(exhausted
            ? { overrideExhausted: true, reason: overrideReason }
            : undefined)}
          onClose={() => setDialog(null)} />
      )}
      {dialog === 'rerun' && (
        <ConfirmDialog title="Rerun as new run?" confirmLabel="Create rerun" busy={rerun.isPending}
          body={<p>Create a <b>brand-new</b> manual run copying this run's payload? The source run is never modified — this is an explicit rerun, not an automatic retry.</p>}
          onConfirm={() => rerun.mutate()} onClose={() => setDialog(null)} />
      )}
      {dialog === 'cancel' && (
        <ConfirmDialog title="Cancel run?" confirmLabel="Request cancel" danger busy={cancel.isPending}
          body={<p>Cancel run <b>#{id}</b>? Queued runs stop durably; running runs are flagged and converge — in-flight side effects <b>may still complete</b>. The system never claims it stopped something it didn't.</p>}
          onConfirm={() => cancel.mutate()} onClose={() => setDialog(null)} />
      )}
    </>
  )
}

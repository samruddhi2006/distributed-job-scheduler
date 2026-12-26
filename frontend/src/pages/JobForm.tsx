import { useEffect } from 'react'
import { useForm } from 'react-hook-form'
import { z } from 'zod'
import { zodResolver } from '@hookform/resolvers/zod'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { useNavigate, useParams, Link } from 'react-router-dom'
import { jobsApi } from '../lib/api/resources'
import { errorMessage } from '../lib/api/client'
import type { CreateJobPayload } from '../lib/api/types'
import { ErrorState, Field, Loading } from '../components/ui'
import { PageHeader } from '../components/layout'
import { nextOccurrences, validateCron } from '../lib/cron'

const schema = z.object({
  name: z.string().min(1, 'Name is required'),
  description: z.string().optional(),
  type: z.enum(['API', 'SCRIPT', 'DATABASE']),
  scheduleExpression: z.string().min(1, 'Cron expression is required'),
  status: z.enum(['ACTIVE', 'PAUSED']),
  timezone: z.string().optional(),
  maxRetries: z.number().int().min(0).optional(),
  retryDelaySeconds: z.number().int().min(0).optional(),
  timeoutSeconds: z.number().int().min(1).optional(),
  allowOverlap: z.boolean().optional(),
  payload: z.string().max(262144, 'Payload must be ≤ 256 KB').optional(),
})

type Form = z.infer<typeof schema>

const timezones = ['UTC', 'America/New_York', 'America/Chicago', 'America/Denver', 'America/Los_Angeles',
  'Europe/London', 'Europe/Berlin', 'Asia/Kolkata', 'Asia/Singapore', 'Australia/Sydney']

export default function JobForm({ mode }: { mode: 'new' | 'edit' }) {
  const { jobId } = useParams()
  const navigate = useNavigate()
  const qc = useQueryClient()
  const id = mode === 'edit' ? Number(jobId) : null

  const existing = useQuery({
    queryKey: ['jobs', id],
    queryFn: () => jobsApi.get(id!),
    enabled: id !== null && !Number.isNaN(id),
  })

  const { register, handleSubmit, watch, reset, formState: { errors, isDirty } } = useForm<Form>({
    resolver: zodResolver(schema),
    defaultValues: { type: 'API', status: 'ACTIVE', allowOverlap: false },
  })
  const jobType = watch('type')
  const cronValue = watch('scheduleExpression')
  const tzValue = watch('timezone')

  useEffect(() => {
    if (existing.data) {
      reset({
        name: existing.data.name,
        description: existing.data.description ?? '',
        type: existing.data.type,
        scheduleExpression: existing.data.scheduleExpression ?? '',
        status: existing.data.status === 'COMPLETED' || existing.data.status === 'FAILED' ? 'PAUSED' : existing.data.status,
        timezone: existing.data.timezone ?? 'UTC',
        maxRetries: existing.data.maxRetries,
        retryDelaySeconds: existing.data.retryDelaySeconds,
        timeoutSeconds: existing.data.timeoutSeconds,
        allowOverlap: existing.data.allowOverlap ?? false,
      })
    }
  }, [existing.data, reset])

  const save = useMutation({
    mutationFn: (payload: CreateJobPayload) =>
      id !== null
        ? jobsApi.update(id, { ...payload, version: existing.data?.version ?? null })
        : jobsApi.create(payload),
    onSuccess: (job) => {
      void qc.invalidateQueries({ queryKey: ['jobs'] })
      navigate(`/jobs/${job.id}`)
    },
  })

  if (mode === 'edit' && existing.isPending) return <Loading />
  if (mode === 'edit' && existing.isError) return <ErrorState error={existing.error} />

  function onSubmit(f: Form) {
    const payload: CreateJobPayload = {
      name: f.name.trim(),
      type: f.type,
      scheduleExpression: f.scheduleExpression.trim(),
      status: f.status,
      ...(f.description ? { description: f.description } : {}),
      ...(f.timezone ? { timezone: f.timezone } : {}),
      ...(f.maxRetries !== undefined ? { maxRetries: f.maxRetries } : {}),
      ...(f.retryDelaySeconds !== undefined ? { retryDelaySeconds: f.retryDelaySeconds } : {}),
      ...(f.timeoutSeconds !== undefined ? { timeoutSeconds: f.timeoutSeconds } : {}),
      ...(f.allowOverlap !== undefined ? { allowOverlap: f.allowOverlap } : {}),
      ...(f.payload ? { payload: f.payload } : {}),
    }
    save.mutate(payload)
  }

  return (
    <>
      <PageHeader title={mode === 'new' ? 'Create job' : `Edit job #${id}`} sub={mode === 'edit' ? 'Edits affect future runs only — already-queued runs keep their occurrence keys.' : undefined} />
      <form onSubmit={handleSubmit(onSubmit)} noValidate>
        <div className="card">
          <h3>Basic information</h3>
          <div className="form-grid">
            <Field label="Name" error={errors.name?.message}>
              <input {...register('name')} />
            </Field>
            <Field label="Initial status" error={errors.status?.message}>
              <select {...register('status')}><option>ACTIVE</option><option>PAUSED</option></select>
            </Field>
          </div>
          <Field label="Description" error={errors.description?.message}>
            <input {...register('description')} />
          </Field>
          <Field label="Job type" error={errors.type?.message} hint="API calls an HTTP endpoint · SCRIPT runs a command · DATABASE runs a read-only query.">
            <select {...register('type')}><option>API</option><option>SCRIPT</option><option>DATABASE</option></select>
          </Field>
        </div>
        <div className="card">
          <h3>Schedule</h3>
          <div className="form-grid">
            <Field label="Cron expression" error={errors.scheduleExpression?.message} hint="Spring 6-field cron, e.g. 0 */5 * * * * (every 5 minutes).">
              <input {...register('scheduleExpression')} className="mono" />
            </Field>
            <Field label="Timezone" error={errors.timezone?.message} hint="Occurrences are computed in this IANA zone. DST gaps shift forward; overlaps run once.">
              <select {...register('timezone')}>{timezones.map((t) => <option key={t}>{t}</option>)}</select>
            </Field>
          </div>
          <CronPreview cron={cronValue ?? ''} timezone={tzValue ?? 'UTC'} />
        </div>
        <div className="card">
          <h3>Execution configuration ({jobType})</h3>
          {jobType === 'API' && <p className="muted">Target URL, method, headers and body go in the payload as JSON (<span className="mono">url, method, headers, body</span>). Identity headers are injected by the worker; secrets in query strings are discouraged.</p>}
          {jobType === 'SCRIPT' && <p className="muted">⚠ Scripts run via the worker shell policy and are <b>disabled by default</b> — the sandbox is limited to working-directory + timeout + output caps. Keep scripts in isolated containers with CPU/memory limits.</p>}
          {jobType === 'DATABASE' && <p className="muted">Read-only <span className="mono">SELECT / WITH / EXPLAIN</span> only, 1000-row cap, per-statement timeout. Never put secrets in query text; jobs should use a read-only DB role.</p>}
          <div className="form-grid">
            <Field label="Timeout (seconds)" error={errors.timeoutSeconds?.message}>
              <input type="number" {...register('timeoutSeconds', { setValueAs: (v) => v === '' ? undefined : Number(v) })} />
            </Field>
            <Field label="Payload (≤ 256 KB)" error={errors.payload?.message} hint="Type-specific JSON / command / SQL. Never store secrets here.">
              <textarea rows={4} {...register('payload')} className="mono" />
            </Field>
          </div>
        </div>
        <div className="card">
          <h3>Reliability</h3>
          <div className="form-grid">
            <Field label="Max retries" error={errors.maxRetries?.message} hint="Retries after the initial attempt; full-jitter exponential backoff.">
              <input type="number" {...register('maxRetries', { setValueAs: (v) => v === '' ? undefined : Number(v) })} />
            </Field>
            <Field label="Retry delay base (seconds)" error={errors.retryDelaySeconds?.message}>
              <input type="number" {...register('retryDelaySeconds', { setValueAs: (v) => v === '' ? undefined : Number(v) })} />
            </Field>
            <label><input type="checkbox" {...register('allowOverlap')} /> Allow overlapping runs</label>
          </div>
        </div>
        {save.isError && <p role="alert" className="field-error">{errorMessage(save.error)}</p>}
        <p>
          <button className="btn primary" type="submit" disabled={save.isPending}>
            {save.isPending ? 'Saving…' : mode === 'new' ? 'Save job' : 'Save changes'}
          </button>{' '}
          <Link className="btn ghost" to={id !== null ? `/jobs/${id}` : '/jobs'}>Cancel</Link>
          {mode === 'edit' && isDirty && <span className="muted"> · unsaved changes</span>}
        </p>
      </form>
    </>
  )
}

// Live preview of the next fire times in the selected timezone. Advisory only:
// the scheduler's own evaluator is authoritative (DST rules live there too).
function CronPreview({ cron, timezone }: { cron: string; timezone: string }) {
  if (!cron.trim()) return null
  const problem = validateCron(cron)
  if (problem) return <p role="alert" className="field-error">⛔ {problem}</p>
  let times: string[]
  try {
    times = nextOccurrences(cron, timezone || 'UTC', 5)
  } catch (e) {
    return <p role="alert" className="field-error">⛔ {e instanceof Error ? e.message : 'Cannot preview schedule'}</p>
  }
  return (
    <div>
      <p className="muted">Next 5 fires ({timezone || 'UTC'}):</p>
      <div className="chips">{times.map((t) => <span key={t} className="chip mono">{fmtInZone(t, timezone)}</span>)}</div>
    </div>
  )
}

// Occurrences are absolute instants; render them in the job's zone so the
// preview matches how operators read the schedule (not raw UTC).
function fmtInZone(iso: string, timezone: string): string {
  try {
    return new Intl.DateTimeFormat('en-GB', {
      timeZone: timezone || 'UTC', dateStyle: 'medium', timeStyle: 'short',
    }).format(new Date(iso))
  } catch {
    return iso
  }
}

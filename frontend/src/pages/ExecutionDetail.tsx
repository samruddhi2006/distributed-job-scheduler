import { useQuery } from '@tanstack/react-query'
import { Link, useParams } from 'react-router-dom'
import { executionsApi } from '../lib/api/resources'
import { Badge, CodeBlock, ErrorState, Loading } from '../components/ui'
import { PageHeader } from '../components/layout'
import { fmtTime } from '../lib/format'

export default function ExecutionDetail() {
  const { executionId } = useParams()
  const id = Number(executionId)
  const exec = useQuery({ queryKey: ['executions', id], queryFn: () => executionsApi.get(id) })

  if (exec.isPending) return <Loading />
  if (exec.isError) return <ErrorState error={exec.error} />
  const e = exec.data

  return (
    <>
      <PageHeader title={`Legacy execution #${e.id}`} sub="Historical record — immutable" />
      <p><Badge value={e.status} /></p>
      <div className="card"><dl className="kv">
        <dt>Job</dt><dd><Link to={`/jobs/${e.jobId}`}>job {e.jobId}</Link></dd>
        <dt>Worker</dt><dd>{e.workerId ? <Link to={`/workers/${e.workerId}`}>worker {e.workerId}</Link> : '—'}</dd>
        <dt>Attempt / retries</dt><dd>{e.attemptNumber ?? '—'} / {e.retryCount ?? '—'}</dd>
        <dt>Start / end</dt><dd>{fmtTime(e.startTime)} → {fmtTime(e.endTime)}</dd>
        <dt>Error</dt><dd><CodeBlock code={e.errorMessage} lang="error" /></dd>
        <dt>Durable runs</dt><dd className="muted">No verified mapping exists between legacy executions and durable runs; inspect the job's Runs tab instead.</dd>
      </dl></div>
    </>
  )
}

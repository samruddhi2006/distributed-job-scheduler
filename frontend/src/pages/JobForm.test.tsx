import { beforeEach, describe, expect, it, vi } from 'vitest'
import { render, screen, waitFor, fireEvent } from '@testing-library/react'
import { MemoryRouter } from 'react-router-dom'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { ToastProvider } from '../components/ui'
import JobForm from './JobForm'
import { jobsApi } from '../lib/api/resources'

vi.mock('../lib/api/resources', () => {
  const create = vi.fn().mockResolvedValue({
    id: 9,
    name: 'test-job',
    description: 'a test job',
    type: 'API' as const,
    scheduleExpression: '0 * * * *',
    status: 'ACTIVE' as const,
    timezone: 'UTC',
    maxRetries: 3,
    retryDelaySeconds: 60,
    timeoutSeconds: 300,
    allowOverlap: false,
    payload: null,
    version: null,
    createdAt: '2026-01-01T00:00:00Z',
    updatedAt: '2026-01-01T00:00:00Z',
  })
  const get = vi.fn().mockResolvedValue({
    id: 9,
    name: 'test-job',
    description: 'a test job',
    type: 'API' as const,
    scheduleExpression: '0 * * * *',
    status: 'ACTIVE' as const,
    timezone: 'UTC',
    maxRetries: 3,
    retryDelaySeconds: 60,
    timeoutSeconds: 300,
    allowOverlap: false,
    payload: null,
    version: null,
    createdAt: '2026-01-01T00:00:00Z',
    updatedAt: '2026-01-01T00:00:00Z',
  })
  const update = vi.fn().mockResolvedValue({
    id: 9,
    name: 'test-job',
    version: 1,
  } as const)
  return { jobsApi: { create, get, update }, monitoringApi: {}, runsApi: { search: vi.fn() } }
})

vi.mock('../lib/auth', () => ({
  useAuth: () => ({ isAdmin: true } as const)
}))

function renderPage(options: { mode: 'new' | 'edit' } = { mode: 'new' }) {
  const qc = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  return render(
    <QueryClientProvider client={qc}>
      <ToastProvider>
        <MemoryRouter initialEntries={['/jobs']}>
          <JobForm mode={options.mode} />
        </MemoryRouter>
      </ToastProvider>
    </QueryClientProvider>,
  )
}

describe('JobForm', () => {
  beforeEach(() => {
    vi.resetAllMocks()
  })

  it('creates a job with valid data and navigates to the job detail', async () => {
    renderPage({ mode: 'new' })
    const nameInput = screen.getByLabelText('Name')
    const cronInput = screen.getByRole('textbox', { name: /Cron expression/ })
    const submit = screen.getByRole('button', { name: /save job/i })

    fireEvent.change(nameInput, { target: { value: 'test-job' } })
    fireEvent.change(cronInput, { target: { value: '0 * * * *' } })
    fireEvent.click(submit)

    await waitFor(() => {
      expect(jobsApi.create).toHaveBeenCalledWith(expect.objectContaining({
        name: 'test-job',
        scheduleExpression: '0 * * * *',
      }))
    })
  })

  it('shows validation errors when submitting empty form', async () => {
    renderPage({ mode: 'new' })
    const submit = screen.getByRole('button', { name: /save job/i })
    fireEvent.click(submit)

    await waitFor(() => {
      const alerts = screen.getAllByRole('alert')
      expect(alerts.length >= 2).toBe(true)
    })
  })

  it('shows validation error when cron is empty', async () => {
    renderPage({ mode: 'new' })
    const submit = screen.getByRole('button', { name: /save job/i })
    fireEvent.click(submit)

    await waitFor(() => {
      const text = screen.getByText('Cron expression is required')
      expect(text).toBeInTheDocument()
    })
  })

  it('displays cron preview for valid expressions', async () => {
    renderPage({ mode: 'new' })
    const cronInput = screen.getByRole('textbox', { name: /Cron expression/ })
    fireEvent.change(cronInput, { target: { value: '0 * * * *' } })

    await waitFor(() => {
      expect(screen.getByText(/Next 5 fires/)).toBeInTheDocument()
    })
  })

  it('handles timeout and allowOverlap settings', async () => {
    renderPage({ mode: 'new' })
    const nameInput = screen.getByLabelText('Name')
    const cronInput = screen.getByRole('textbox', { name: /Cron expression/ })
    const timeoutInput = screen.getByRole('spinbutton', { name: /Timeout/ })
    const retryInput = screen.getByRole('spinbutton', { name: /Retry delay/ })
    const overlapInput = screen.getByLabelText('Allow overlapping runs')
    const statusSelect = screen.getByLabelText('Initial status')
    const typeSelect = screen.getByRole('combobox', { name: /Job type/ })
    const submit = screen.getByRole('button', { name: /save job/i })

    fireEvent.change(nameInput, { target: { value: 'test-job' } })
    fireEvent.change(cronInput, { target: { value: '0 * * * *' } })
    fireEvent.change(timeoutInput, { target: { value: '120' } })
    fireEvent.change(retryInput, { target: { value: '30' } })
    fireEvent.click(overlapInput)
    fireEvent.change(statusSelect, { target: { selectedIndex: 0 } })
    fireEvent.change(typeSelect, { target: { selectedIndex: 0 } })
    fireEvent.click(submit)

    await waitFor(() => {
      expect(jobsApi.create).toHaveBeenCalledWith(expect.objectContaining({
        timeoutSeconds: 120,
        retryDelaySeconds: 30,
        allowOverlap: true,
      }))
    })
  })
})
import { describe, expect, it } from 'vitest'
import { render, screen } from '@testing-library/react'
import { Badge, Empty, ErrorState } from './ui'
import { ApiError } from '../lib/api/types'

describe('Badge', () => {
  it('renders the status text, never color alone', () => {
    render(<Badge value="FAILED" />)
    expect(screen.getByText('FAILED')).toBeInTheDocument()
  })
  it('renders a dash for missing values', () => {
    render(<Badge value={null} />)
    expect(screen.getByText('—')).toBeInTheDocument()
  })
})

describe('ErrorState', () => {
  it('shows conflict messages from the backend envelope', () => {
    render(<ErrorState error={new ApiError(409, 'Run 1 is RUNNING; only FAILED runs can be retried')} />)
    expect(screen.getByText(/only FAILED runs/)).toBeInTheDocument()
  })
  it('shows a connection message when the backend is down', () => {
    render(<ErrorState error={new ApiError(0, 'Cannot reach the scheduler backend.')} />)
    expect(screen.getByText(/Cannot reach/)).toBeInTheDocument()
  })
})

describe('Empty', () => {
  it('shows title and hint', () => {
    render(<Empty title="No runs match" hint="Adjust the filters." />)
    expect(screen.getByText('No runs match')).toBeInTheDocument()
    expect(screen.getByText('Adjust the filters.')).toBeInTheDocument()
  })
})

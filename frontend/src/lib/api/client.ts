import axios from 'axios'
import type { AxiosError, AxiosInstance } from 'axios'
import { ApiError } from './types'
import type { ApiEnvelope, ApiErrorBody } from './types'

// Shared HTTP client. Same-origin `/api` (dev: Vite proxy, prod: nginx) so no
// CORS dependency. Auth is an opaque Bearer session token (in memory only —
// never localStorage); only idempotent GETs are retried (once, on network
// error), POST/PUT/PATCH/DELETE are never auto-retried.
let token: string | null = null
let onUnauthorized: (() => void) | null = null

export function setToken(t: string | null) {
  token = t
}

export function hasToken(): boolean {
  return token !== null
}

export function setOnUnauthorized(fn: (() => void) | null) {
  onUnauthorized = fn
}

function authHeader(): Record<string, string> {
  return token ? { Authorization: `Bearer ${token}` } : {}
}

export function createClient(): AxiosInstance {
  const instance = axios.create({ baseURL: '/api', timeout: 30000 })
  instance.interceptors.request.use((config) => {
    Object.assign(config.headers, authHeader())
    return config
  })
  instance.interceptors.response.use(
    (res) => res,
    (err: AxiosError) => {
      if (err.response?.status === 401 && onUnauthorized) onUnauthorized()
      return Promise.reject(toApiError(err))
    },
  )
  return instance
}

export const api = createClient()

export function toApiError(err: AxiosError): ApiError {
  const status = err.response?.status ?? 0
  const body = err.response?.data as ApiErrorBody | undefined
  if (body && typeof body.message === 'string') {
    const detail = body.errors?.length ? `: ${body.errors.join('; ')}` : ''
    return new ApiError(status, `${body.message}${detail}`, body)
  }
  if (status === 0) return new ApiError(0, 'Cannot reach the scheduler backend. Check that it is running.')
  return new ApiError(status, err.message || `Request failed (HTTP ${status})`)
}

export async function unwrap<T>(promise: Promise<{ data: ApiEnvelope<T> }>): Promise<T> {
  const res = await promise
  return res.data.data
}

export function errorMessage(err: unknown): string {
  if (err instanceof ApiError) return err.message
  if (err instanceof Error) return err.message
  return 'An unexpected error occurred'
}

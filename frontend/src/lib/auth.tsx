import { createContext, useCallback, useContext, useEffect, useMemo, useState } from 'react'
import type { ReactNode } from 'react'
import { hasToken, setToken, setOnUnauthorized } from './api/client'
import { authApi } from './api/resources'
import type { Role } from './api/types'

interface AuthState {
  username: string | null
  role: Role | null
  /** Convenience flag for UI gating; the backend enforces the real matrix. */
  isAdmin: boolean
  isLoading: boolean
  login: (credentials: { username: string; password: string }) => Promise<void>
  signup: (data: { username: string; password: string }) => Promise<void>
  logout: (expired?: boolean) => void
  sessionExpired: boolean
  refreshCurrentUser: () => Promise<void>
}

const AuthContext = createContext<AuthState | null>(null)

// Session tokens live in memory only — never localStorage, never URLs, never
// logs. A page refresh requires re-login; the server-side token is revoked on
// sign-out and expires after its TTL regardless. Only the username persists
// (for display), matching the pre-token Basic behavior.
export function AuthProvider({ children }: { children: ReactNode }) {
  const [username, setUsername] = useState<string | null>(() => sessionStorage.getItem('djs.user'))
  const [role, setRole] = useState<Role | null>(null)
  const [isLoading, setIsLoading] = useState(true)
  const [sessionExpired, setSessionExpired] = useState(false)

  const apply = useCallback((name: string, r: Role) => {
    setUsername(name)
    setRole(r)
    sessionStorage.setItem('djs.user', name)
    setSessionExpired(false)
  }, [])

  const logout = useCallback((expired = false) => {
    if (!expired && hasToken()) {
      // Best-effort server-side revocation; the local session clears either way.
      void authApi.logout().catch(() => {})
    }
    setToken(null)
    setUsername(null)
    setRole(null)
    sessionStorage.removeItem('djs.user')
    setSessionExpired(expired)
    setIsLoading(false)
  }, [])

  useEffect(() => {
    // A 401 with a token present means expiry/revocation → warn.
    // A 401 with no token (fresh reload after a full document load) just
    // needs a quiet re-login prompt, not a scary expiry banner.
    setOnUnauthorized(() => logout(hasToken()))
    return () => setOnUnauthorized(null)
  }, [logout])

  const login = useCallback(async (credentials: { username: string; password: string }) => {
    const session = await authApi.login(credentials.username, credentials.password)
    setToken(session.token)
    apply(session.user.username, session.user.role)
  }, [apply])

  const signup = useCallback(async (data: { username: string; password: string }) => {
    const session = await authApi.signup(data.username, data.password)
    setToken(session.token)
    apply(session.user.username, session.user.role)
  }, [apply])

  const refreshCurrentUser = useCallback(async () => {
    if (!hasToken()) {
      setIsLoading(false)
      return
    }
    setIsLoading(true)
    try {
      const user = await authApi.me()
      apply(user.username, user.role)
    } catch (err) {
      // Token expired, revoked, or invalid → clear authentication state.
      logout(true)
    } finally {
      setIsLoading(false)
    }
  }, [apply, hasToken])

  useEffect(() => {
    // Initialize authentication on mount: validate any stored token.
    ;(async () => {
      setIsLoading(true)
      try {
        if (hasToken()) {
          await refreshCurrentUser()
        } else {
          setIsLoading(false)
        }
      } catch (err) {
        // If token validation fails, clear state and prompt login.
        logout(true)
      }
    })()
  }, [hasToken, refreshCurrentUser, logout])

  const value = useMemo(() => ({
    username, role, isAdmin: role === 'ADMIN', isLoading, login, signup, logout,
    sessionExpired, refreshCurrentUser,
  }), [username, role, isLoading, login, signup, logout, sessionExpired, refreshCurrentUser])
  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>
}

export function useAuth(): AuthState {
  const ctx = useContext(AuthContext)
  if (!ctx) throw new Error('useAuth must be used inside AuthProvider')
  return ctx
}
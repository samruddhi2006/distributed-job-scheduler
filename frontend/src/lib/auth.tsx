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
  login: (username: string, password: string) => Promise<void>
  signup: (username: string, password: string) => Promise<void>
  logout: (expired?: boolean) => void
  sessionExpired: boolean
}

const AuthContext = createContext<AuthState | null>(null)

// Session tokens live in memory only — never localStorage, never URLs, never
// logs. A page refresh requires re-login; the server-side token is revoked on
// sign-out and expires after its TTL regardless. Only the username persists
// (for display), matching the pre-token Basic behavior.
export function AuthProvider({ children }: { children: ReactNode }) {
  const [username, setUsername] = useState<string | null>(() => sessionStorage.getItem('djs.user'))
  const [role, setRole] = useState<Role | null>(null)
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
  }, [])

  useEffect(() => {
    // A 401 with a token present means expiry/revocation → warn.
    // A 401 with no token (fresh reload after a full document load) just
    // needs a quiet re-login prompt, not a scary expiry banner.
    setOnUnauthorized(() => logout(hasToken()))
    return () => setOnUnauthorized(null)
  }, [logout])

  const login = useCallback(async (u: string, p: string) => {
    const session = await authApi.login(u, p)
    setToken(session.token)
    apply(session.user.username, session.user.role)
  }, [apply])

  const signup = useCallback(async (u: string, p: string) => {
    const session = await authApi.signup(u, p)
    setToken(session.token)
    apply(session.user.username, session.user.role)
  }, [apply])

  const value = useMemo(() => ({
    username, role, isAdmin: role === 'ADMIN', login, signup, logout, sessionExpired,
  }), [username, role, login, signup, logout, sessionExpired])
  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>
}

export function useAuth(): AuthState {
  const ctx = useContext(AuthContext)
  if (!ctx) throw new Error('useAuth must be used inside AuthProvider')
  return ctx
}

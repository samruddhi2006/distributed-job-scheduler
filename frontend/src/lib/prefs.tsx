import { createContext, useContext, useEffect, useMemo, useState } from 'react'
import type { ReactNode } from 'react'

interface Prefs {
  theme: 'light' | 'dark'
  toggleTheme: () => void
  pageSize: number
  setPageSize: (n: number) => void
  refreshMs: number
  setRefreshMs: (n: number) => void
}

const PrefsContext = createContext<Prefs | null>(null)

function read<T extends string | number>(key: string, fallback: T): T {
  try {
    const raw = localStorage.getItem(key)
    if (raw == null) return fallback
    return (typeof fallback === 'number' ? Number(raw) : raw) as T
  } catch {
    return fallback
  }
}

export function PrefsProvider({ children }: { children: ReactNode }) {
  // Dark-first: the observability console ships dark by default; light is an
  // explicit opt-in remembered per browser.
  const [theme, setTheme] = useState<'light' | 'dark'>(() => {
    const t = read('djs.theme', 'dark' as 'light' | 'dark')
    return t === 'light' ? 'light' : 'dark'
  })
  const [pageSize, setPageSizeState] = useState<number>(() => read<number>('djs.pageSize', 20))
  const [refreshMs, setRefreshMsState] = useState<number>(() => read<number>('djs.refreshMs', 15000))

  useEffect(() => {
    document.documentElement.dataset.theme = theme
    try { localStorage.setItem('djs.theme', theme) } catch { /* ignore */ }
  }, [theme])

  const value = useMemo<Prefs>(() => ({
    theme,
    toggleTheme: () => setTheme((t) => (t === 'light' ? 'dark' : 'light')),
    pageSize,
    setPageSize: (n) => {
      setPageSizeState(n)
      try { localStorage.setItem('djs.pageSize', String(n)) } catch { /* ignore */ }
    },
    refreshMs,
    setRefreshMs: (n) => {
      setRefreshMsState(n)
      try { localStorage.setItem('djs.refreshMs', String(n)) } catch { /* ignore */ }
    },
  }), [theme, pageSize, refreshMs])

  return <PrefsContext.Provider value={value}>{children}</PrefsContext.Provider>
}

export function usePrefs(): Prefs {
  const ctx = useContext(PrefsContext)
  if (!ctx) throw new Error('usePrefs must be used inside PrefsProvider')
  return ctx
}

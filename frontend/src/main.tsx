import { StrictMode } from 'react'
import { createRoot } from 'react-dom/client'
import { RouterProvider } from 'react-router-dom'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import './styles.css'
import { AuthProvider } from './lib/auth'
import { PrefsProvider } from './lib/prefs'
import { ToastProvider } from './components/ui'
import { router } from './app-router'

const queryClient = new QueryClient({
  defaultOptions: {
    queries: { retry: 1, refetchOnWindowFocus: false },
    // No auto-retry on mutations: POSTs carry side effects and several are
    // guarded by Idempotency-Key semantics that must stay explicit.
    mutations: { retry: 0 },
  },
})

createRoot(document.getElementById('root')!).render(
  <StrictMode>
    <PrefsProvider>
      <AuthProvider>
        <QueryClientProvider client={queryClient}>
          <ToastProvider>
            <RouterProvider router={router} />
          </ToastProvider>
        </QueryClientProvider>
      </AuthProvider>
    </PrefsProvider>
  </StrictMode>,
)

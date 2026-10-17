import { Navigate, createBrowserRouter } from 'react-router-dom'
import type { ReactNode } from 'react'
import { AppShell } from './components/layout'
import { useAuth } from './lib/auth'
import Login from './pages/Login'
import Signup from './pages/Signup'
import Overview from './pages/Overview'
import Jobs from './pages/Jobs'
import JobForm from './pages/JobForm'
import JobDetail from './pages/JobDetail'
import Runs from './pages/Runs'
import RunDetail from './pages/RunDetail'
import Attempts from './pages/Attempts'
import Workers from './pages/Workers'
import WorkerDetail from './pages/WorkerDetail'
import Executions from './pages/Executions'
import ExecutionDetail from './pages/ExecutionDetail'
import Monitoring from './pages/Monitoring'
import Audit from './pages/Audit'
import Users from './pages/Users'
import Settings from './pages/Settings'
import { NotFound } from './pages/NotFound'

function Guard({ children }: { children: ReactNode }) {
  const { username } = useAuth()
  if (!username) return <Navigate to="/login" replace />
  return <>{children}</>
}

// UI-level gate for admin surfaces. Purely cosmetic: the backend enforces the
// real role matrix on every request, this just avoids dead-end screens.
function AdminOnly({ children }: { children: ReactNode }) {
  const { isAdmin } = useAuth()
  if (!isAdmin) {
    return (
      <div className="card">
        <h2>Administrators only</h2>
        <p className="muted">
          Your account does not have permission to manage this. Ask an administrator
          to promote you from the Users page, then sign out and back in.
        </p>
      </div>
    )
  }
  return <>{children}</>
}

export const router = createBrowserRouter([
  { path: '/login', element: <Login /> },
  { path: '/signup', element: <Signup /> },
  {
    element: <Guard><AppShell /></Guard>,
    children: [
      { index: true, element: <Overview /> },
      { path: 'jobs', element: <Jobs /> },
      { path: 'jobs/new', element: <AdminOnly><JobForm mode="new" /></AdminOnly> },
      { path: 'jobs/:jobId', element: <JobDetail /> },
      { path: 'jobs/:jobId/edit', element: <AdminOnly><JobForm mode="edit" /></AdminOnly> },
      { path: 'runs', element: <Runs /> },
      { path: 'runs/:runId', element: <RunDetail /> },
      { path: 'attempts', element: <Attempts /> },
      { path: 'workers', element: <Workers /> },
      { path: 'workers/:workerId', element: <WorkerDetail /> },
      { path: 'executions', element: <Executions /> },
      { path: 'executions/:executionId', element: <ExecutionDetail /> },
      { path: 'monitoring', element: <Monitoring /> },
      { path: 'audit', element: <AdminOnly><Audit /></AdminOnly> },
      { path: 'users', element: <AdminOnly><Users /></AdminOnly> },
      { path: 'settings', element: <Settings /> },
    ],
  },
  { path: '*', element: <NotFound /> },
])

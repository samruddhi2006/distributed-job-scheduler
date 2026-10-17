import { Link } from 'react-router-dom'

// Unknown routes land here. Authorization failures never need a dedicated
// page in this single-admin product: unauthenticated users go to /login and
// API 403s/409s surface as toasts with the server's message.
export function NotFound() {
  return (
    <div className="state">
      <h2>404 — Page not found</h2>
      <p className="muted">The page you asked for does not exist.</p>
      <p><Link className="btn primary" to="/">Back to overview</Link></p>
    </div>
  )
}

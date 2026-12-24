import react from '@vitejs/plugin-react'
import { defineConfig } from 'vitest/config'

// Dev: `/api/*` proxies to the scheduler (avoids CORS; Basic auth same-origin).
// Prod: nginx serves the bundle and proxies `/api/*` to scheduler:8080.
export default defineConfig({
  plugins: [react()],
  server: {
    port: 5173,
    proxy: {
      '/api': {
        target: 'http://localhost:8080',
        changeOrigin: true,
        rewrite: (path) => path.replace(/^\/api/, ''),
      },
    },
  },
  test: {
    environment: 'jsdom',
    setupFiles: ['./src/test/setup.ts'],
    include: ['src/**/*.test.{ts,tsx}'],
  },
})

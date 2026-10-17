import { defineConfig } from '@playwright/test'

// Browser E2E against the real deployment topology: nginx (:3000) serves the
// bundle and proxies /api to the scheduler. Requires the compose stack up:
//   docker compose up -d --build
//   npx playwright test
// CI runs this after the compose smoke step (see .github/workflows/ci.yml).
export default defineConfig({
  testDir: './e2e',
  baseURL: process.env.E2E_BASE_URL ?? 'http://localhost:3000',
  timeout: 90000,
  retries: process.env.CI ? 1 : 0,
  use: {
    screenshot: 'only-on-failure',
    trace: 'retain-on-failure',
  },
})

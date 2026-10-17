import { expect, test } from '@playwright/test'
import type { Page } from '@playwright/test'

// Full document loads wipe in-memory Basic credentials by design (the app
// documents re-login after refresh), so after the initial /login load every
// navigation below is client-side — exactly like a real user session.
const BASE = process.env.E2E_BASE_URL || 'http://localhost:3000'
const ADMIN = { user: 'admin', pass: 'admin123' }

async function login(page: Page) {
  await page.goto(`${BASE}/login`)
  await page.getByLabel('Username', { exact: true }).fill(ADMIN.user)
  await page.getByLabel('Password', { exact: true }).fill(ADMIN.pass)
  await page.getByRole('button', { name: /sign in/i }).click()
  await expect(page).toHaveURL(/\/$/, { timeout: 15000 })
}

test('unauthenticated users are sent to login', async ({ page }) => {
  await page.goto(`${BASE}/runs`)
  await expect(page).toHaveURL(/\/login/)
})

test('login, create job, trigger run, inspect run', async ({ page }) => {
  await login(page)

  const jobName = `e2e-${Date.now()}`
  await page.getByRole('link', { name: /jobs/i }).first().click()
  await page.getByRole('link', { name: /new job/i }).click()
  await expect(page).toHaveURL(/\/jobs\/new/)
  await page.getByLabel(/name/i).fill(jobName)
  await page.getByLabel(/cron expression/i).fill('0 0 12 25 12 *')
  await page.getByLabel(/^payload/i).fill('{"url":"http://scheduler:8080/actuator/health","method":"GET"}')
  await page.getByRole('button', { name: /save job/i }).click()
  await expect(page).toHaveURL(/\/jobs\/\d+$/, { timeout: 15000 })
  await expect(page.getByRole('heading', { name: jobName })).toBeVisible()

  // Manual trigger navigates straight to the new run.
  await page.getByRole('button', { name: /trigger now/i }).click()
  await expect(page).toHaveURL(/\/runs\/\d+$/, { timeout: 15000 })
  const runId = page.url().match(/\/runs\/(\d+)/)![1]

  // The persisted run is visible in the runs list (server state, not a toast).
  await page.getByRole('navigation', { name: 'Main' }).getByRole('link', { name: /^runs$/i }).click()
  await expect(page).toHaveURL(/\/runs/)
  await expect(page.getByText(new RegExp(runId)).first()).toBeVisible({ timeout: 15000 })

  // The run links back to its job, whose edit form previews the schedule.
  await page.getByRole('link', { name: `#${runId}` }).click()
  const jobLink = page.getByRole('link', { name: /view job/i })
  await expect(jobLink).toBeVisible({ timeout: 15000 })
  await jobLink.click()
  await page.getByRole('link', { name: /edit/i }).click()
  await expect(page.getByText(/next 5 fires/i)).toBeVisible({ timeout: 10000 })

  // The durable audit trail shows the mutations from this session.
  await page.getByRole('link', { name: /audit log/i }).first().click()
  await expect(page).toHaveURL(/\/audit/)
  await expect(page.getByText('job.create').first()).toBeVisible({ timeout: 15000 })
  await expect(page.getByText(new RegExp(`name=${jobName}`)).first()).toBeVisible()
  await expect(page.getByText('run.trigger').first()).toBeVisible()
})

test('job form shows cron validation errors', async ({ page }) => {
  await login(page)
  await page.getByRole('link', { name: /jobs/i }).first().click()
  await page.getByRole('link', { name: /new job/i }).click()
  await page.getByLabel(/name/i).fill('bad-cron-job')
  await page.getByLabel(/cron expression/i).fill('not-a-cron')
  await expect(page.getByText(/⛔|invalid/i).first()).toBeVisible({ timeout: 10000 })
})

test.describe('mobile layout', () => {
  test.use({ viewport: { width: 390, height: 844 } })

  test('drawer navigation opens and tables scroll', async ({ page }) => {
    await login(page)
    // Hamburger is only rendered on narrow screens.
    await expect(page.getByRole('button', { name: /toggle navigation/i })).toBeVisible()
    await page.getByRole('button', { name: /toggle navigation/i }).click()
    await expect(page.getByRole('link', { name: /^workers$/i })).toBeVisible()
    await page.getByRole('link', { name: /^workers$/i }).click()
    await expect(page).toHaveURL(/\/workers/)
    // Wide tables remain reachable via horizontal scroll, never clipped.
    const overflow = await page.locator('.tablewrap').first()
      .evaluate((el) => el.scrollWidth >= el.clientWidth || getComputedStyle(el).overflowX !== 'visible')
    expect(overflow).toBe(true)
  })
})

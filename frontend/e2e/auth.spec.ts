import { expect, test } from '@playwright/test'
import type { Page } from '@playwright/test'

// End-to-end authentication/authorization workflow against the real stack:
// signup creates an operator with a restricted UI, an admin promotes them
// through the Users page, and disabling an account locks it out immediately.
// State is shared with the seeded admin; every test signs up a unique user.
const BASE = process.env.E2E_BASE_URL || 'http://localhost:3000'
const ADMIN = { user: 'admin', pass: 'admin123' }

async function login(page: Page, user: string, pass: string) {
  await page.goto(`${BASE}/login`)
  await page.getByLabel('Username', { exact: true }).fill(user)
  await page.getByLabel('Password', { exact: true }).fill(pass)
  await page.getByRole('button', { name: /sign in/i }).click()
  await expect(page).toHaveURL(/localhost:3000\/$/, { timeout: 15000 })
}

async function signup(page: Page, user: string, pass: string) {
  await page.goto(`${BASE}/signup`)
  await page.getByLabel('Username', { exact: true }).fill(user)
  await page.getByLabel(/^Password/).fill(pass)
  await page.getByLabel(/^Confirm password/).fill(pass)
  await page.getByRole('button', { name: /create account/i }).click()
  await expect(page).toHaveURL(/localhost:3000\/$/, { timeout: 15000 })
}

async function signOut(page: Page) {
  await page.getByRole('button', { name: /sign out/i }).click()
  await expect(page).toHaveURL(/\/login/)
}

async function promoteToAdmin(page: Page, user: string) {
  await login(page, ADMIN.user, ADMIN.pass)
  await page.getByRole('link', { name: /^users$/i }).click()
  await expect(page).toHaveURL(/\/users/)
  await page.getByLabel('Search users').fill(user)
  const select = page.getByLabel(`Role for ${user}`)
  await expect(select).toHaveValue('OPERATOR', { timeout: 15000 })
  await select.selectOption('ADMIN')
  await expect(page.getByText(new RegExp(`Role for '${user}' changed to ADMIN`))).toBeVisible({ timeout: 15000 })
}

test('signup creates an operator with a restricted console', async ({ page }) => {
  const user = `e2e-op-${Date.now()}`
  await signup(page, user, 'Passw0rdx!')

  // Signed straight in, with the identity + role visible in the topbar.
  await expect(page.getByText(user, { exact: true })).toBeVisible()
  await expect(page.locator('.topbar .role-tag')).toHaveText(/operator/i)

  // Admin-only surfaces are absent from navigation and quick actions.
  await expect(page.getByRole('link', { name: /audit log/i })).toHaveCount(0)
  await expect(page.getByRole('link', { name: /^users$/i })).toHaveCount(0)
  await expect(page.getByRole('link', { name: /create job/i })).toHaveCount(0)

  // Job mutations are hidden on the Jobs page (reads stay available).
  await page.getByRole('link', { name: /^jobs$/i }).first().click()
  await expect(page).toHaveURL(/\/jobs$/)
  await expect(page.getByRole('link', { name: /new job/i })).toHaveCount(0)

  // Direct client-side navigation to an admin route is fenced in the UI.
  // (A hard reload would drop the in-memory session token and bounce to
  // /login by design, so we change route via the History API instead.)
  await page.evaluate(() => {
    window.history.pushState({}, '', '/users')
    window.dispatchEvent(new PopStateEvent('popstate'))
  })
  await expect(page.getByRole('heading', { name: /administrators only/i })).toBeVisible()
})

test('admin promotes an operator and the promotion takes effect immediately', async ({ page }) => {
  const user = `e2e-promo-${Date.now()}` 
  await signup(page, user, 'Passw0rdx!')
  await signOut(page)

  await promoteToAdmin(page, user)
  await signOut(page)

  await login(page, user, 'Passw0rdx!')
  await expect(page.getByText(user, { exact: true })).toBeVisible()
  await expect(page.locator('.topbar .role-tag')).toHaveText(/admin/i)
  await expect(page.getByRole('link', { name: /^users$/i })).toBeVisible()
  await expect(page.getByRole('link', { name: /audit log/i })).toBeVisible()
})

test('admin disables an account and the user can no longer sign in', async ({ page }) => {
  const user = `e2e-lock-${Date.now()}`
  await signup(page, user, 'Passw0rdx!')
  await signOut(page)

  await login(page, ADMIN.user, ADMIN.pass)
  await page.getByRole('link', { name: /^users$/i }).click()
  await page.getByLabel('Search users').fill(user)
  const row = page.getByRole('row', { name: new RegExp(user) })
  await row.getByRole('button', { name: 'Disable' }).click()
  await page.getByRole('button', { name: 'Disable user' }).click()
  await expect(page.getByText(new RegExp(`User '${user}' disabled`))).toBeVisible({ timeout: 15000 })
  await signOut(page)

  // The disabled account is rejected with an explanatory message.
  await page.goto(`${BASE}/login`)
  await page.getByLabel('Username', { exact: true }).fill(user)
  await page.getByLabel('Password', { exact: true }).fill('Passw0rdx!')
  await page.getByRole('button', { name: /sign in/i }).click()
  await expect(page.getByRole('alert')).toContainText(/disabled/i, { timeout: 15000 })
})

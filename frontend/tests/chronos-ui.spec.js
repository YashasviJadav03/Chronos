import { test, expect } from '@playwright/test';

test.describe('Chronos UI & Signature Order Demo', () => {
  test('create run, approve, inspect attempts, refresh persisted state, and show failure compensation', async ({ page }) => {
    await page.goto('/');

    // Accessibility: primary navigation & health indicator visible
    await expect(page.getByRole('navigation', { name: 'Primary navigation' })).toBeVisible();
    await expect(page.getByText(/API: UP/)).toBeVisible({ timeout: 15_000 });

    // Keyboard navigation smoke check
    await page.getByRole('button', { name: 'Chaos Lab' }).focus();
    await page.keyboard.press('Enter');
    await expect(page.getByRole('heading', { name: 'Local Demo & Chaos Lab' })).toBeVisible();

    // Seed Order v1 & Start Demo Worker
    await page.getByRole('button', { name: /Seed Order v1 & Start Demo Worker/i }).click();
    await expect(page.getByText('Worker Running: true')).toBeVisible({ timeout: 10_000 });

    // 1. Happy path: create run from Runs tab
    await page.getByRole('button', { name: 'Runs' }).click();
    await page.getByRole('button', { name: 'Start Run' }).click();

    await expect(page.getByRole('heading', { name: 'Run Detail' })).toBeVisible();
    await expect(page.getByRole('region', { name: 'Workflow DAG visualization' })).toBeVisible();

    // Wait for approval step to reach WAITING_SIGNAL, then approve
    await expect(page.getByText('WAITING_SIGNAL').first()).toBeVisible({ timeout: 15_000 });
    await page.getByRole('button', { name: /Send Signal \/ Approve/i }).click();

    // Observe SUCCEEDED and inspect task attempts
    await expect(page.locator('.badge-SUCCEEDED').first()).toBeVisible({ timeout: 15_000 });
    await expect(page.getByText('FORWARD').first()).toBeVisible();

    // Refresh browser and verify persisted state
    await page.reload();
    await expect(page.getByRole('heading', { name: 'Run Detail' })).toBeVisible();
    await expect(page.locator('.badge-SUCCEEDED').first()).toBeVisible({ timeout: 10_000 });

    // 2. Shipping failure & Saga compensation
    await page.getByRole('button', { name: 'Runs' }).click();
    await page.getByLabel('Inject Shipping Failure').check();
    await page.getByRole('button', { name: 'Start Run' }).click();

    await expect(page.getByText('WAITING_SIGNAL').first()).toBeVisible({ timeout: 15_000 });
    await page.getByRole('button', { name: /Send Signal \/ Approve/i }).click();

    await expect(page.locator('.badge-COMPENSATED').first()).toBeVisible({ timeout: 20_000 });
    await expect(page.getByText('COMPENSATION').first()).toBeVisible();
  });
});

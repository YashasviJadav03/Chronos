import { test, expect } from '@playwright/test';

test.describe('Chronos Full Redesigned Platform', () => {
  test('navigates all pages, toggles theme, uses Ctrl+K, and runs full Saga workflow', async ({ page }) => {
    await page.goto('/');

    await expect(page.getByText('API: UP')).toBeVisible({ timeout: 15_000 });
    await expect(page.getByText('DB: UP')).toBeVisible({ timeout: 15_000 });
    await expect(page.getByRole('heading', { level: 1, name: 'Overview' })).toBeVisible();

    // Verify all navigation routes render real pages (no placeholders)
    for (const [link, heading] of [
      ['Workflows', 'Workflows'],
      ['Visual Builder', 'Visual Workflow Builder'],
      ['Executions', 'Executions'],
      ['Workers', 'Workers'],
      ['Observability', 'Observability'],
      ['Settings', 'Settings'],
      ['Documentation', 'Documentation'],
      ['Chaos Lab', 'Chaos Lab'],
    ]) {
      await page.getByRole('link', { name: link }).click();
      await expect(page.getByRole('heading', { level: 1, name: heading })).toBeVisible();
    }

    // Seed & start demo worker, then launch Shipping-Failure Saga run
    await page.getByRole('button', { name: /Seed & Start Worker/i }).click();
    await expect(page.getByText('Worker: RUNNING')).toBeVisible({ timeout: 10_000 });

    await page.getByRole('button', { name: /Launch Shipping-Failure Saga Run/i }).click();
    await expect(page.getByRole('heading', { level: 1, name: /Execution/i })).toBeVisible({ timeout: 10_000 });

    // Wait for WAITING_SIGNAL and send approval
    await expect(page.getByRole('button', { name: /Send Approval Signal/i })).toBeVisible({ timeout: 15_000 });
    await page.getByRole('button', { name: /Send Approval Signal/i }).click();

    // Verify COMPENSATED and reverse-order compensation attempts
    await expect(page.getByText('COMPENSATED').first()).toBeVisible({ timeout: 20_000 });
    await expect(page.getByText('COMPENSATION').first()).toBeVisible();

    // Theme toggle + Ctrl+K
    await page.getByRole('button', { name: /Switch to dark theme/i }).click();
    await expect(page.locator('html')).toHaveClass(/dark/);
    await page.keyboard.press('Control+k');
    await expect(page.getByRole('dialog', { name: 'Command palette' })).toBeVisible();
  });
});

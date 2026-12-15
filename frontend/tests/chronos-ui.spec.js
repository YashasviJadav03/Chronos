import { test, expect } from '@playwright/test';

test.describe('Phase 1 — Design System, AppShell, Navigation & Theme', () => {
  test('renders grouped sidebar, live API/DB health, overview metrics, theme toggle, and Ctrl+K palette', async ({ page }) => {
    await page.goto('/');

    // Live backend health & overview integration
    await expect(page.getByText('API: UP')).toBeVisible({ timeout: 15_000 });
    await expect(page.getByText('DB: UP')).toBeVisible({ timeout: 15_000 });
    await expect(page.getByRole('heading', { name: 'Overview' })).toBeVisible();
    await expect(page.getByText('Active Executions')).toBeVisible();

    // Grouped navigation links work
    await page.getByRole('link', { name: 'Workflows' }).click();
    await expect(page.getByRole('heading', { level: 1, name: 'Workflow Library' })).toBeVisible();

    await page.getByRole('link', { name: 'Overview' }).click();
    await expect(page.getByRole('heading', { level: 1, name: 'Overview' })).toBeVisible();

    // Capture Light theme screenshot for visual inspection
    await page.screenshot({
      path: 'C:/Users/YASHASVI JADAV/.gemini/antigravity/brain/0be35e8d-c169-4616-b4ab-0f063c2a2318/phase1_light.png',
      fullPage: true,
    });

    // Toggle Dark theme & verify persistence across reload
    await page.getByRole('button', { name: /Switch to dark theme/i }).click();
    await expect(page.locator('html')).toHaveClass(/dark/);
    await page.reload();
    await expect(page.locator('html')).toHaveClass(/dark/);

    // Capture Dark theme screenshot for visual inspection
    await page.screenshot({
      path: 'C:/Users/YASHASVI JADAV/.gemini/antigravity/brain/0be35e8d-c169-4616-b4ab-0f063c2a2318/phase1_dark.png',
      fullPage: true,
    });

    // Toggle back to Light theme
    await page.getByRole('button', { name: /Switch to light theme/i }).click();
    await expect(page.locator('html')).not.toHaveClass(/dark/);

    // Sidebar collapse toggle
    await page.getByRole('button', { name: /Collapse sidebar/i }).click();
    await expect(page.getByRole('button', { name: /Expand sidebar/i })).toBeVisible();

    // Command palette via Ctrl+K
    await page.keyboard.press('Control+k');
    await expect(page.getByRole('dialog', { name: 'Command palette' })).toBeVisible();
    await page.getByLabel('Search command palette').fill('Chaos');
    await page.keyboard.press('Enter');
    await expect(page.getByRole('heading', { level: 1, name: 'Chaos Lab' })).toBeVisible();
  });

  test('responsive mobile drawer opens and navigates cleanly', async ({ page }) => {
    await page.setViewportSize({ width: 390, height: 844 });
    await page.goto('/');

    await page.getByRole('button', { name: 'Open navigation menu' }).click();
    await expect(page.getByRole('button', { name: 'Close navigation menu' })).toBeVisible();
    await page.getByRole('link', { name: 'Workers' }).click();
    await expect(page.getByRole('heading', { level: 1, name: 'Workers' })).toBeVisible();
  });
});

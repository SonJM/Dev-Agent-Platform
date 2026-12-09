import { test, expect } from '@playwright/test';
import { shot } from '../support/shot.ts';
import { collectConsoleErrors } from '../support/console.ts';

const TAG = { tag: ['@task:T-051'] };
const EXPECTED_VERSION = '3.0.0-alpha.4';
const SCREENS = ['/home.html', '/agent.html', '/research.html', '/messenger.html', '/platform.html'];

test('TC-044 (1) status, doctor, platform answer 200 with the expected version and a healthy database', TAG, async ({ page }, testInfo) => {
  const status = await page.request.get('/api/system/status');
  expect(status.status()).toBe(200);
  expect(((await status.json()) as { version: string }).version).toBe(EXPECTED_VERSION);

  const doctor = await page.request.get('/api/system/doctor?refresh=true');
  expect(doctor.status()).toBe(200);
  const checks = ((await doctor.json()) as { checks: Record<string, unknown>[] }).checks;
  const db = checks.find((c) => JSON.stringify(c).includes('sqlite'));
  expect(db, 'doctor has a SQLite database item').toBeTruthy();
  expect(JSON.stringify(db)).not.toMatch(/fail|warn/);

  const platform = await page.request.get('/api/platform');
  expect(platform.status()).toBe(200);

  await page.goto('/platform.html');
  await expect(page.getByText('스킬').first()).toBeVisible();
  await shot(page, testInfo, 'platform-after-api-checks');
});

test('TC-044 (4) five screens open without console errors', TAG, async ({ page }, testInfo) => {
  const errors = collectConsoleErrors(page);
  for (const path of SCREENS) {
    await page.goto(path);
    await expect(page.locator('nav.nav')).toBeVisible();
    await page.waitForLoadState('networkidle');
    await shot(page, testInfo, `screen-${path.replace(/\W/g, '')}`);
  }
  await expect(page.locator('#notifyCount, #verTag').first()).toBeVisible();
  expect(errors).toEqual([]);
});

test('TC-044 WebConfig legacy paths redirect to the messenger screen', TAG, async ({ page }, testInfo) => {
  const errors = collectConsoleErrors(page);
  for (const legacy of ['/index.html', '/admin.html']) {
    const raw = await page.request.get(legacy, { maxRedirects: 0 });
    expect(raw.status(), `${legacy} status`).toBe(302);
    expect(raw.headers()['location'], `${legacy} location`).toMatch(/messenger\.html$/);

    await page.goto(legacy);
    await expect(page).toHaveURL(/\/messenger\.html$/);
    await expect(page.getByText('메신저 알림').first()).toBeVisible();
    await shot(page, testInfo, `arrived-${legacy.replace(/\W/g, '')}`);
  }
  expect(errors).toEqual([]);
});

// TC-044 (3): the run's .env has ISSUE_ENABLED=true (written before start, never exported by start-app.sh),
// so the only way the app can report enabled is that dotenv read the file.
test('TC-044 (3) a value in .env is read by dotenv', { tag: ['@task:T-051-env'] }, async ({ page }, testInfo) => {
  const res = await page.request.get('/api/issues-projects');
  expect(res.status()).toBe(200);
  expect(((await res.json()) as { enabled: boolean }).enabled).toBe(true);
  await page.goto('/agent.html');
  await expect(page.locator('nav.nav')).toBeVisible();
  await shot(page, testInfo, 'agent-with-env-enabled');
});

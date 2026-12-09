import { test, expect } from '@playwright/test';
import net from 'node:net';
import { shot } from '../support/shot.ts';
import { collectConsoleErrors } from '../support/console.ts';

const DEFAULT_TAG = { tag: ['@task:T-056'] };
const ENV_TAG = { tag: ['@bind-T056'] };
const EXPECTED_VERSION = '3.0.0-alpha.5';
const ENV_ADDRESS = '127.0.0.2';

interface DoctorCheck {
  key: string;
  name: string;
  status: string;
  detail?: string;
  message?: string;
  hint?: string;
}

async function loadChecks(request: import('@playwright/test').APIRequestContext): Promise<DoctorCheck[]> {
  const res = await request.get('/api/system/doctor?refresh=true');
  expect(res.status()).toBe(200);
  return ((await res.json()) as { checks: DoctorCheck[] }).checks;
}

function canConnect(host: string, port: number): Promise<boolean> {
  return new Promise((resolve) => {
    const socket = net.connect({ host, port, timeout: 2000 });
    socket.once('connect', () => { socket.destroy(); resolve(true); });
    socket.once('error', () => resolve(false));
    socket.once('timeout', () => { socket.destroy(); resolve(false); });
  });
}

test('TC-050 (3) default start: doctor has exactly one bind item with status ok', DEFAULT_TAG, async ({ page }, testInfo) => {
  const status = await page.request.get('/api/system/status');
  expect(((await status.json()) as { version: string }).version).toBe(EXPECTED_VERSION);

  const checks = await loadChecks(page.request);
  const bind = checks.filter((c) => c.key === 'bind');
  expect(bind).toHaveLength(1);
  expect(bind[0].status).toBe('ok');
  expect(JSON.stringify(bind[0])).toContain('127.0.0.1');
  // other items are still present (no item replaced by the new one)
  expect(checks.length).toBeGreaterThan(3);
  expect(checks.some((c) => c.status === 'fail' && c.key === 'bind')).toBe(false);
  await shot(page, testInfo, 'doctor-api-checked');
});

test('TC-050 (4) platform tab install-check card shows the bind item without console errors', DEFAULT_TAG, async ({ page }, testInfo) => {
  const errors = collectConsoleErrors(page);
  await page.goto('/platform.html');
  const card = page.locator('#doctorList');
  await expect(card.getByText('바인드 주소')).toBeVisible();
  await expect(card.getByText(/루프백 127\.0\.0\.1/)).toBeVisible();
  await page.waitForLoadState('networkidle');
  await card.scrollIntoViewIfNeeded();
  await shot(page, testInfo, 'platform-doctor-card');
  expect(errors).toEqual([]);
});

// Run with SERVER_ADDRESS=127.0.0.2 in the isolated home's .env (written before start).
test('TC-050 (2) .env SERVER_ADDRESS reaches the real bind and the doctor bind item', ENV_TAG, async ({ page, baseURL }, testInfo) => {
  expect(baseURL).toContain(ENV_ADDRESS);
  const port = Number(new URL(baseURL as string).port);

  // the app really listens on the .env address and not on the default one
  expect(await canConnect(ENV_ADDRESS, port)).toBe(true);
  expect(await canConnect('127.0.0.1', port)).toBe(false);

  const checks = await loadChecks(page.request);
  const bind = checks.filter((c) => c.key === 'bind');
  expect(bind).toHaveLength(1);
  expect(bind[0].status).toBe('ok');
  expect(JSON.stringify(bind[0])).toContain(ENV_ADDRESS);

  const errors = collectConsoleErrors(page);
  await page.goto('/platform.html');
  const card = page.locator('#doctorList');
  await expect(card.getByText('바인드 주소')).toBeVisible();
  await expect(card.getByText(new RegExp(`루프백 ${ENV_ADDRESS.replace(/\./g, '\\.')}`))).toBeVisible();
  await card.scrollIntoViewIfNeeded();
  await shot(page, testInfo, 'platform-doctor-card-env-address');
  expect(errors).toEqual([]);
});

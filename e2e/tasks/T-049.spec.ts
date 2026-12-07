import { test, expect, type Page } from '@playwright/test';
import { readFile } from 'node:fs/promises';
import { shot } from '../support/shot.ts';
import { collectConsoleErrors } from '../support/console.ts';

// T-049 (SQLite storage): data written through the screens survives an app restart.
// Phase A (@task:T-049-a) writes and ends without cleanup; the app is then stopped and started
// again WITHOUT wiping the DB file; phase B (@task:T-049-b) reads the same data back and cleans up.
const BUNDLE_FORMAT = 'dev-agent-bundle';
const BUNDLE_SKILL = 'qa-t049-bundle';
const UI_SKILL = 'qa-t049-ui';
const KIND = 'research';
const EXPECTED_VERSION = '3.0.0-alpha.1';

// Local paths in /api/system/** responses are replaced before screenshots (repo is public, 04 section 8).
const PATH_RE = /[A-Za-z]:(?:\\|[\/])[^"]*?Dev_Agent-Platform/g;
async function maskPaths(page: Page): Promise<void> {
  await page.route('**/api/system/**', async (route) => {
    const res = await route.fetch();
    await route.fulfill({ response: res, body: (await res.text()).replace(PATH_RE, '<repo>') });
  });
}

function skillItem(page: Page, name: string) {
  return page.locator('#skillList .it', { has: page.locator('b', { hasText: new RegExp(`^${name}$`) }) });
}

async function notifyState(page: Page): Promise<Record<string, boolean>> {
  const res = await page.request.get('/api/messenger-notify');
  const body = (await res.json()) as { kinds: { key: string; on: boolean }[] };
  return Object.fromEntries(body.kinds.map((k) => [k.key, k.on]));
}

async function importBundle(page: Page, raw: string): Promise<void> {
  await page.locator('#bundleFile').setInputFiles({
    name: 'qa-bundle.json',
    mimeType: 'application/json',
    buffer: Buffer.from(raw, 'utf-8'),
  });
  const dlg = page.locator('#bundleDlg');
  await expect(dlg).toBeVisible();
  if (await dlg.locator('#bcAck').isVisible()) await dlg.locator('#bcAck').check();
  await dlg.locator('.bc-btns').getByRole('button', { name: '가져오기' }).click();
  await expect(dlg).toBeHidden();
}

async function exportBundle(page: Page): Promise<{ skills?: { name: string }[]; settings?: { messengerNotifyOff?: string[] } }> {
  const downloadPromise = page.waitForEvent('download');
  await page.getByRole('link', { name: '내보내기' }).click();
  const download = await downloadPromise;
  return JSON.parse(await readFile(await download.path(), 'utf-8'));
}

test('TC-049-A 묶음 가져오기·스킬 등록·알림 끄기 → 내보내기 반영 → 지우고 다시 가져오기', { tag: ['@task:T-049-a'] }, async ({ page }, testInfo) => {
  const errors = collectConsoleErrors(page);
  await maskPaths(page);
  await page.goto('/platform.html');
  await expect(page.locator('#skillList')).not.toContainText('불러오는 중');

  const seed = JSON.stringify({
    format: BUNDLE_FORMAT,
    skills: [{ name: BUNDLE_SKILL, description: 'T-049 묶음 스킬', body: '- T-049 확인용 지침', enabled: true }],
    settings: { messengerNotifyOff: [KIND] },
  });
  await importBundle(page, seed);
  await expect(skillItem(page, BUNDLE_SKILL)).toBeVisible();
  await shot(page, testInfo, 'bundle-imported');

  await page.getByRole('button', { name: '+ 스킬 추가' }).click();
  await page.locator('#sfName').fill(UI_SKILL);
  await page.locator('#sfDesc').fill('T-049 화면 스킬');
  await page.locator('#sfBody').fill('- T-049 화면 등록 지침');
  await page.locator('#skillForm').getByRole('button', { name: '저장' }).click();
  await expect(skillItem(page, UI_SKILL)).toBeVisible();
  await shot(page, testInfo, 'ui-skill-saved');

  const exported = await exportBundle(page);
  expect(exported.skills?.map((s) => s.name)).toEqual(expect.arrayContaining([BUNDLE_SKILL, UI_SKILL]));
  expect(exported.settings?.messengerNotifyOff).toEqual([KIND]);
  const raw = JSON.stringify(exported);

  // Round trip: remove the bundle skill and turn the notice on, then import the exported bundle.
  page.on('dialog', (d) => d.accept());
  await skillItem(page, BUNDLE_SKILL).getByRole('button', { name: '삭제' }).click();
  await expect(skillItem(page, BUNDLE_SKILL)).toHaveCount(0);
  await page.request.post(`/api/messenger-notify?key=${KIND}&on=true`);
  expect((await notifyState(page))[KIND]).toBe(true);
  await importBundle(page, raw);
  await expect(skillItem(page, BUNDLE_SKILL)).toBeVisible();
  await shot(page, testInfo, 'reimported');

  await page.goto('/messenger.html');
  await expect(page.locator(`input[data-notify="${KIND}"]`)).not.toBeChecked();
  await expect(page.locator('#notifyCount')).toContainText('2/3 켜짐');
  expect((await notifyState(page))[KIND]).toBe(false);
  await shot(page, testInfo, 'final-card-off');
  expect(errors).toEqual([]);
});

test('TC-049-B 재기동 뒤에도 스킬 둘과 알림 끄기가 그대로, 설치 점검이 SQLite', { tag: ['@task:T-049-b'] }, async ({ page }, testInfo) => {
  const errors = collectConsoleErrors(page);
  await maskPaths(page);

  const status = await page.request.get('/api/system/status');
  expect(status.status()).toBe(200);
  expect(((await status.json()) as { version: string }).version).toBe(EXPECTED_VERSION);

  const doctor = await page.request.get('/api/system/doctor?refresh=true');
  const checks = ((await doctor.json()) as { checks: { id?: string; key?: string; status?: string; level?: string; detail?: string; msg?: string }[] }).checks;
  const dbCheck = checks.find((c) => JSON.stringify(c).includes('sqlite'));
  expect(dbCheck, 'doctor has a SQLite database item').toBeTruthy();
  expect(JSON.stringify(dbCheck)).not.toMatch(/fail|warn/);

  await page.goto('/messenger.html');
  await expect(page.locator(`input[data-notify="${KIND}"]`)).not.toBeChecked();
  await expect(page.locator('#notifyCount')).toContainText('2/3 켜짐');
  await shot(page, testInfo, 'card-off-after-restart');

  await page.goto('/platform.html');
  await expect(page.locator('#skillList')).not.toContainText('불러오는 중');
  await expect(skillItem(page, BUNDLE_SKILL)).toBeVisible();
  await expect(skillItem(page, UI_SKILL)).toBeVisible();
  await expect(skillItem(page, BUNDLE_SKILL)).toContainText('T-049 묶음 스킬');
  await expect(skillItem(page, UI_SKILL)).toContainText('T-049 화면 스킬');
  await shot(page, testInfo, 'skills-after-restart');

  const exported = await exportBundle(page);
  expect(exported.skills?.map((s) => s.name)).toEqual(expect.arrayContaining([BUNDLE_SKILL, UI_SKILL]));
  expect(exported.settings?.messengerNotifyOff).toEqual([KIND]);

  // Cleanup, then confirm the server state (not only the client) shows it gone.
  page.on('dialog', (d) => d.accept());
  await skillItem(page, BUNDLE_SKILL).getByRole('button', { name: '삭제' }).click();
  await expect(skillItem(page, BUNDLE_SKILL)).toHaveCount(0);
  await skillItem(page, UI_SKILL).getByRole('button', { name: '삭제' }).click();
  await expect(skillItem(page, UI_SKILL)).toHaveCount(0);
  await page.request.post(`/api/messenger-notify?key=${KIND}&on=true`);
  await page.reload();
  await expect(page.locator('#skillList')).not.toContainText('불러오는 중');
  await expect(skillItem(page, BUNDLE_SKILL)).toHaveCount(0);
  await expect(skillItem(page, UI_SKILL)).toHaveCount(0);
  expect((await notifyState(page))[KIND]).toBe(true);
  await shot(page, testInfo, 'cleaned');
  expect(errors).toEqual([]);
});

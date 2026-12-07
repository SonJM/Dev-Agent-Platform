import { test, expect, type Page } from '@playwright/test';
import { readFile } from 'node:fs/promises';
import { shot } from '../support/shot.ts';
import { collectConsoleErrors } from '../support/console.ts';

// TC-041 (7): turn one messenger notice off, export the bundle, turn it on again, import the
// bundle, and see the messenger card off again (T-048, FR-707).
const TAG = { tag: ['@task:T-048'] };
const KIND = 'research';
const SECRET_WORDS = /token|secret|password/i;

async function notifyState(page: Page): Promise<Record<string, boolean>> {
  const res = await page.request.get('/api/messenger-notify');
  const body = (await res.json()) as { kinds: { key: string; on: boolean }[] };
  return Object.fromEntries(body.kinds.map((k) => [k.key, k.on]));
}

async function setKind(page: Page, on: boolean): Promise<void> {
  const box = page.locator(`input[data-notify="${KIND}"]`);
  await expect(box).toBeAttached();
  if ((await box.isChecked()) !== on) await box.locator('xpath=..').click();
  if (on) await expect(box).toBeChecked();
  else await expect(box).not.toBeChecked();
}

test('TC-041 알림 끄기 → 내보내기 → 켜기 → 가져오기 → 다시 꺼짐', TAG, async ({ page }, testInfo) => {
  const errors = collectConsoleErrors(page);
  try {
    await page.goto('/messenger.html');
    await setKind(page, false);
    await expect(page.locator('#notifyCount')).toContainText('2/3 켜짐');
    expect((await notifyState(page))[KIND]).toBe(false);
    await shot(page, testInfo, 'kind-off');

    await page.goto('/platform.html');
    const downloadPromise = page.waitForEvent('download');
    await page.getByRole('link', { name: '내보내기' }).click();
    const download = await downloadPromise;
    const path = await download.path();
    const raw = await readFile(path, 'utf-8');
    const bundle = JSON.parse(raw) as { settings?: { messengerNotifyOff?: string[] } };
    expect(bundle.settings?.messengerNotifyOff).toEqual([KIND]);
    expect(raw).not.toMatch(SECRET_WORDS);
    await shot(page, testInfo, 'exported');

    await page.goto('/messenger.html');
    await setKind(page, true);
    await expect(page.locator('#notifyCount')).toContainText('모두 켜짐');
    expect((await notifyState(page))[KIND]).toBe(true);
    await shot(page, testInfo, 'kind-on-again');

    await page.goto('/platform.html');
    await page.locator('#bundleFile').setInputFiles({
      name: 'qa-bundle.json',
      mimeType: 'application/json',
      buffer: Buffer.from(raw, 'utf-8'),
    });
    const dlg = page.locator('#bundleDlg');
    await expect(dlg).toBeVisible();
    if (await dlg.locator('#bcAck').isVisible()) await dlg.locator('#bcAck').check();
    await shot(page, testInfo, 'import-dialog');
    await dlg.locator('.bc-btns').getByRole('button', { name: '가져오기' }).click();
    await expect(dlg).toBeHidden();
    await expect(page.getByText('알림 끄기 목록').first()).toBeVisible();
    await shot(page, testInfo, 'imported');

    await page.goto('/messenger.html');
    await expect(page.locator(`input[data-notify="${KIND}"]`)).not.toBeChecked();
    await expect(page.locator('#notifyCount')).toContainText('2/3 켜짐');
    const state = await notifyState(page);
    expect(state[KIND]).toBe(false);
    expect(Object.values(state).filter((on) => on).length).toBe(2);
    await shot(page, testInfo, 'final-card-off');
  } finally {
    await page.request.post(`/api/messenger-notify?key=${KIND}&on=true`);
  }
  expect((await notifyState(page))[KIND]).toBe(true);
  expect(errors).toEqual([]);
});

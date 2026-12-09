import { test, expect, type Page } from '@playwright/test';
import { shot } from '../support/shot.ts';
import { collectConsoleErrors } from '../support/console.ts';

// TC-052: agent chip `title` = <visible status text> · 에이전트 대시보드로 이동 (06 section 3.7, T-057).
// Mode comes from QA_T057_MODE: "empty" (no sessions, issue agent off) or "seed" (session seed, issue agent on).
const TAG = { tag: ['@task:T-057'] };
const SUFFIX = ' · 에이전트 대시보드로 이동';
const MODE = process.env.QA_T057_MODE ?? 'empty';
const CHIP = '#agentChip';
const TEXT = '#agentChip > span:not(.dot)';

async function settledText(page: Page): Promise<string> {
  const text = page.locator(TEXT).first();
  await expect(text).not.toContainText('확인 중');
  return ((await text.textContent()) ?? '').trim();
}

async function isEllipsized(page: Page): Promise<boolean> {
  return page.locator(TEXT).first().evaluate((el) => el.scrollWidth > el.clientWidth);
}

async function noHorizontalOverflow(page: Page, width: number): Promise<void> {
  const sw = await page.evaluate(() => document.documentElement.scrollWidth);
  expect(sw).toBeLessThanOrEqual(width);
}

for (const screen of ['home', 'agent']) {
  for (const width of [1440, 768]) {
    test(`TC-052 ${MODE} ${screen} ${width}px: title carries the full visible text`, TAG, async ({ page }, testInfo) => {
      const errors = collectConsoleErrors(page);
      await page.setViewportSize({ width, height: 900 });
      await page.goto(`/${screen}.html`);
      const text = await settledText(page);
      const title = (await page.locator(CHIP).first().getAttribute('title')) ?? '';
      testInfo.annotations.push({ type: 'chip', description: `text="${text}" title="${title}" ellipsized=${await isEllipsized(page)}` });
      expect(title).toBe(text + SUFFIX);
      if (MODE === 'empty') expect(text).toBe('에이전트 비활성');
      else expect(text).toMatch(/·/);
      // 768px page overflow is the known OI-40 defect (TC-052 only requires overflow 0 at 390); record it, judge 1440.
      const sw = await page.evaluate(() => document.documentElement.scrollWidth);
      testInfo.annotations.push({ type: 'scrollWidth', description: String(sw) });
      if (width === 1440) expect(sw).toBeLessThanOrEqual(width);
      await shot(page, testInfo, `${screen}-${width}`);
      expect(errors).toEqual([]);
    });
  }
}

test(`TC-052 ${MODE} ellipsized chip at 768 keeps the full text in title`, TAG, async ({ page }, testInfo) => {
  await page.setViewportSize({ width: 768, height: 900 });
  await page.goto('/home.html');
  const text = await settledText(page);
  const ellipsized = await isEllipsized(page);
  testInfo.annotations.push({ type: 'ellipsized', description: String(ellipsized) });
  if (MODE === 'seed') expect(ellipsized, 'seed text should be cut at 768').toBe(true);
  await expect(page.locator(CHIP).first()).toHaveAttribute('title', text + SUFFIX);
  await shot(page, testInfo, 'ellipsis-768');
});

test(`TC-052 ${MODE} title right after sessionStorage restore`, TAG, async ({ page }, testInfo) => {
  await page.setViewportSize({ width: 1440, height: 900 });
  await page.goto('/home.html');
  const text = await settledText(page);
  const stored = await page.evaluate(() => sessionStorage.getItem('da-chip'));
  expect(stored).not.toBeNull();
  // Hold the periodic refresh so only the restored value can be on screen.
  await page.route('**/api/agent/overview*', async (route) => {
    await new Promise((r) => setTimeout(r, 6000));
    await route.continue().catch(() => undefined);
  });
  await page.goto('/agent.html', { waitUntil: 'domcontentloaded' });
  const title = (await page.locator(CHIP).first().getAttribute('title')) ?? '';
  const visible = ((await page.locator(TEXT).first().textContent()) ?? '').trim();
  testInfo.annotations.push({ type: 'restored', description: `text="${visible}" title="${title}"` });
  expect(visible).toBe(text);
  expect(title).toBe(text + SUFFIX);
  await shot(page, testInfo, 'restored');
  await page.unrouteAll({ behavior: 'ignoreErrors' });
});

test(`TC-052 ${MODE} 390px: chip text hidden, no horizontal overflow`, TAG, async ({ page }, testInfo) => {
  const errors = collectConsoleErrors(page);
  await page.setViewportSize({ width: 390, height: 800 });
  for (const screen of ['home', 'agent']) {
    await page.goto(`/${screen}.html`);
    await expect(page.locator('.top').first()).toBeVisible();
    await expect(page.locator(TEXT).first()).toBeHidden();
    await noHorizontalOverflow(page, 390);
  }
  await shot(page, testInfo, 'agent-390');
  expect(errors).toEqual([]);
});

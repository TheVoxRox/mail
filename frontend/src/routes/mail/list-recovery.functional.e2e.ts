import { expect, test, type Page } from '@playwright/test';
import {
	countFetches,
	failFetches,
	holdNextFetch,
	openApp,
	pushSyncCompleted,
	setPrefs,
	waitForFocus
} from '../e2e-helpers';

/*
 * Focus when a list cannot be loaded, and when the palette was opened from a row
 * that is gone by the time it closes. In both focus used to end on <body>.
 */
const LISTS = [
	{ name: 'plochý seznam', messageGrouping: 'flat', part: 'folderRef=', col: 2 },
	{ name: 'seskupený seznam', messageGrouping: 'grouped', part: '/conversations', col: 3 }
] as const;

for (const { name, messageGrouping, part, col } of LISTS) {
	const subject = (page: Page, id: string) =>
		page.locator(`[role="row"][data-stable-id="${id}"] [data-cell-target][data-col="${col}"]`);
	const retry = (page: Page) =>
		page.getByRole('main').getByRole('button', { name: 'Zkusit znovu', exact: true });

	test.describe(name, () => {
		test.beforeEach(async ({ page }) => {
			await setPrefs(page, { locale: 'cs', messageGrouping });
			await openApp(page, '/mail/1/INBOX');
		});

		test('složka, která se nenačetla, jde načíst znovu a fokus skončí na prvním řádku', async ({
			page
		}) => {
			const heal = await failFetches(page, part);
			await page.locator('#workspace-pane a[href$="/ARCHIVE"]').click();
			await waitForFocus(page.getByRole('heading', { level: 1, name: 'Archiv' }));
			await retry(page).focus();
			await waitForFocus(retry(page));

			// It fails again: the button is still there, with focus.
			await page.keyboard.press('Enter');
			await expect(page.getByRole('main').getByText(/^Chyba: /)).toBeVisible();
			await expect(retry(page)).toBeFocused();

			// While it loads, another press asks for nothing more.
			await heal();
			const requests = await countFetches(page, part);
			const answer = await holdNextFetch(page, part);
			await page.keyboard.press('Enter');
			await answer.started();
			await page.keyboard.press('Enter');
			await expect(retry(page)).toBeFocused();
			await expect(retry(page)).toHaveAttribute('aria-disabled', 'true');
			expect(await requests()).toBe(0);
			await answer.release();
			await expect(page.locator('[role="row"][data-stable-id]').first()).toBeVisible();
			await expect(
				page.locator(`[role="row"][data-row-index="0"] [data-col="${col}"]`)
			).toBeFocused();
		});

		test('když se nepodaří obnovení seznamu, fokus z řádku přejde na Zkusit znovu', async ({
			page
		}) => {
			await subject(page, 'msg-02').focus();
			await waitForFocus(subject(page, 'msg-02'));
			await failFetches(page, part);
			await pushSyncCompleted(page, 'INBOX');
			await expect(retry(page)).toBeFocused();
		});

		test('paleta otevřená ze smazaného řádku vrátí fokus do seznamu', async ({ page }) => {
			await subject(page, 'msg-02').focus();
			await waitForFocus(subject(page, 'msg-02'));
			// The flat list drops the row at the answer, the grouped one at its reload.
			const answer = await holdNextFetch(page, messageGrouping === 'flat' ? '/msg-02' : part);
			await page.keyboard.press('Delete');
			await answer.started();
			await page.keyboard.press('Control+k');
			await expect(page.getByRole('dialog').getByRole('combobox')).toBeFocused();
			await answer.release();
			await expect(subject(page, 'msg-02')).toHaveCount(0);

			await page.keyboard.press('Escape');
			await expect(page.getByRole('dialog')).toHaveCount(0);
			await expect(
				page.locator('[role="row"][data-stable-id] [data-cell-target]:focus')
			).toHaveCount(1);
		});
	});
}

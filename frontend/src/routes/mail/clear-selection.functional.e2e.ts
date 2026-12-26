import { expect, test, type Locator, type Page } from '@playwright/test';
import {
	conversationGrid,
	framesFocusWasOutside,
	messageGrid,
	openApp,
	rowsOf,
	sampleFocusEveryFrame,
	setPrefs,
	waitForFocus,
	watchFocusWithin
} from '../e2e-helpers';

/**
 * "Zrušit výběr" goes with the selection it clears, and focus went with it to
 * <body>: a screen reader lost its place and the list's keys did nothing.
 * Focus goes back to the row the user left the list from.
 */
const VIEWS = [
	{ name: 'plochý seznam', messageGrouping: 'flat', grid: messageGrid, subjectCol: 2 },
	{ name: 'seskupený seznam', messageGrouping: 'grouped', grid: conversationGrid, subjectCol: 3 }
] as const;

const clearButton = (page: Page) =>
	page
		.getByRole('toolbar', { name: 'Hromadné akce' })
		.getByRole('button', { name: 'Zrušit výběr' });

const cellOf = (row: Locator, col: number) => row.locator(`[data-cell-target][data-col="${col}"]`);

for (const view of VIEWS) {
	test.describe(`Fokus po zrušení výběru: ${view.name}`, () => {
		for (const readingPane of ['off', 'right'] as const) {
			test(`vrátí se na předmět řádku, ze kterého se odešlo (podokno ${readingPane})`, async ({
				page
			}) => {
				await sampleFocusEveryFrame(page);
				await setPrefs(page, {
					locale: 'cs',
					readingPane,
					messageGrouping: view.messageGrouping
				});
				await openApp(page, '/mail/1/INBOX');
				const rows = rowsOf(view.grid(page));
				await rows.nth(1).getByRole('checkbox').press('Space');
				await rows.nth(4).getByRole('checkbox').press('Space');
				await expect(rows.nth(4).getByRole('checkbox')).toBeChecked();

				await clearButton(page).focus();
				await waitForFocus(clearButton(page));
				await watchFocusWithin(page, 'main');
				await page.keyboard.press('Enter');

				await expect(cellOf(rows.nth(4), view.subjectCol)).toBeFocused();
				await expect(view.grid(page).getByRole('checkbox', { checked: true })).toHaveCount(0);
				await expect(clearButton(page)).toHaveCount(0);
				expect(await framesFocusWasOutside(page)).toEqual([]);
				await expect(page).toHaveURL(/\/mail\/1\/INBOX$/);

				// And the list's keys go on from there.
				await page.keyboard.press('ArrowDown');
				await expect(cellOf(rows.nth(5), view.subjectCol)).toBeFocused();
			});
		}

		test('po výběru celé stránky dá fokus do seznamu', async ({ page }) => {
			await setPrefs(page, {
				locale: 'cs',
				readingPane: 'off',
				messageGrouping: view.messageGrouping
			});
			await openApp(page, '/mail/1/INBOX');
			await page.getByRole('checkbox', { name: 'Vybrat vše' }).check();
			await clearButton(page).click();

			await expect(cellOf(rowsOf(view.grid(page)).first(), view.subjectCol)).toBeFocused();
		});
	});
}

test('zpráva rozbaleného vlákna dostane fokus na odesílatele, předmět má prázdný', async ({
	page
}) => {
	await setPrefs(page, { locale: 'cs', readingPane: 'off', messageGrouping: 'grouped' });
	await openApp(page, '/mail/1/ARCHIVE');
	const grid = conversationGrid(page);
	await grid
		.locator('[data-row-kind="conversation"][data-stable-id="arch-03"] [data-expand-toggle]')
		.click();
	const member = grid.locator('[data-row-kind="member"][data-stable-id="arch-02"]');
	await member.getByRole('checkbox').press('Space');
	await expect(member.getByRole('checkbox')).toBeChecked();

	await clearButton(page).press('Enter');

	await expect(cellOf(member, 4)).toBeFocused();
});

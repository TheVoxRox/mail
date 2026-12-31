import { expect, test, type Page } from '@playwright/test';
import {
	conversationGrid,
	holdNextFetch,
	messageGrid,
	openApp,
	rowsOf,
	setMockFlags,
	setPrefs
} from '../e2e-helpers';

/**
 * A delete or a move can take the last rows of the page on screen while the
 * folder holds more mail. The list then said "Tato složka je prázdná." and
 * drew no pager to leave by. The mock folder has 25 messages, so pages of 12
 * leave one on the last.
 */
const EMPTY = 'Tato složka je prázdná.';

/** Records whether the empty state is ever in the page, however briefly. */
async function watchForEmptyState(page: Page): Promise<() => Promise<boolean>> {
	await page.evaluate((text) => {
		const seen = { empty: false };
		(window as unknown as { __emptyState: typeof seen }).__emptyState = seen;
		new MutationObserver(() => {
			if (document.body.textContent?.includes(text)) seen.empty = true;
		}).observe(document.body, { childList: true, subtree: true, characterData: true });
	}, EMPTY);
	return () =>
		page.evaluate(
			() => (window as unknown as { __emptyState: { empty: boolean } }).__emptyState.empty
		);
}

const VIEWS = [
	{ name: 'plochý seznam', messageGrouping: 'flat', grid: messageGrid },
	{ name: 'seskupený seznam', messageGrouping: 'grouped', grid: conversationGrid }
] as const;

for (const view of VIEWS) {
	test.describe(`Vyprázdněná stránka: ${view.name}`, () => {
		const pager = (page: Page) => page.getByRole('navigation', { name: 'Stránkování zpráv' });

		async function openLastPage(page: Page): Promise<void> {
			await openApp(page, '/mail/1/INBOX');
			await expect(rowsOf(view.grid(page))).toHaveCount(12);
			await pager(page).getByRole('button', { name: 'Poslední »' }).click();
			await expect(rowsOf(view.grid(page))).toHaveCount(1);
		}

		test.beforeEach(async ({ page }) => {
			await setPrefs(page, {
				locale: 'cs',
				readingPane: 'off',
				messageGrouping: view.messageGrouping
			});
			await setMockFlags(page, { mailPageSize: 12 });
		});

		test('smazání jediného řádku poslední stránky vrátí na poslední řádek stránky před ní', async ({
			page
		}) => {
			await openLastPage(page);
			const wasEmpty = await watchForEmptyState(page);

			await rowsOf(view.grid(page))
				.first()
				.locator('[data-cell-target][data-col="3"]')
				.press('Delete');

			await expect(pager(page)).toContainText('Strana 2 z 2');
			await expect(rowsOf(view.grid(page))).toHaveCount(12);
			await expect(rowsOf(view.grid(page)).last().locator('[data-cell-target]:focus')).toHaveCount(
				1
			);
			expect(await wasEmpty()).toBe(false);
		});

		test('smazání otevřené zprávy z poslední stránky udělá totéž', async ({ page }) => {
			await openLastPage(page);
			await rowsOf(view.grid(page))
				.first()
				.locator('[data-cell-target][data-col="3"]')
				.press('Enter');
			await page.waitForURL('**/mail/1/INBOX/*');
			const toolbar = page.getByRole('toolbar', { name: 'Akce se zprávami' });

			await toolbar.getByRole('button', { name: 'Smazat', exact: true }).click();

			await expect(pager(page)).toContainText('Strana 2 z 2');
			await expect(rowsOf(view.grid(page)).last().locator('[data-cell-target]:focus')).toHaveCount(
				1
			);
		});

		test('smazání celé první stránky ukáže další poštu', async ({ page }) => {
			await openApp(page, '/mail/1/INBOX');
			await expect(rowsOf(view.grid(page))).toHaveCount(12);
			const wasEmpty = await watchForEmptyState(page);

			await page.getByRole('checkbox', { name: 'Vybrat vše' }).check();
			await page.getByRole('button', { name: 'Smazat vybrané' }).click();

			await expect(pager(page)).toContainText('Strana 1 z 2');
			await expect(rowsOf(view.grid(page))).toHaveCount(12);
			expect(await wasEmpty()).toBe(false);
		});

		/*
		 * The next page takes a round trip, and the user does not wait for it.
		 * Focus went to the list when it came all the same, and the rest of what
		 * was being typed went with it.
		 */
		test.describe('než dorazí další stránka', () => {
			const lastRowCell = (page: Page) =>
				rowsOf(view.grid(page)).first().locator('[data-cell-target][data-col="3"]');

			/** Deletes the row and holds the request for the page that replaces it. */
			async function deleteAndHoldTheReload(page: Page) {
				await openLastPage(page);
				await lastRowCell(page).focus();
				await expect(lastRowCell(page)).toBeFocused();
				const reload = await holdNextFetch(page, '/messages/account/');
				await page.keyboard.press('Delete');
				await reload.started();
				return reload;
			}

			test('psaní do hledání zůstane v hledání', async ({ page }) => {
				const reload = await deleteAndHoldTheReload(page);
				const search = page.locator('#search-input');
				await search.click();
				await search.pressSequentially('fakt');

				await reload.release();
				await expect(rowsOf(view.grid(page))).toHaveCount(12);
				// Past the frame a restore would land in.
				await page.waitForTimeout(100);
				await page.keyboard.type('ura');

				await expect(search).toBeFocused();
				await expect(search).toHaveValue('faktura');
			});

			test('v jiné složce fokus do seznamu neskočí', async ({ page }) => {
				const reload = await deleteAndHoldTheReload(page);
				await page
					.getByRole('region', { name: 'Podokno pošty' })
					.getByRole('link', { name: /^Archiv/ })
					.click();
				await page.waitForURL('**/mail/1/ARCHIVE');

				await reload.release();
				await expect(rowsOf(view.grid(page)).first()).toBeVisible();
				await page.waitForTimeout(100);

				await expect(view.grid(page).locator(':focus')).toHaveCount(0);
			});

			test('smazaný řádek už nejde otevřít ani smazat znovu', async ({ page }) => {
				const acted: string[] = [];
				page.on('request', (request) => {
					if (request.method() === 'DELETE') acted.push(request.url());
				});
				const reload = await deleteAndHoldTheReload(page);

				await page.keyboard.press('Delete');
				await page.keyboard.press('Enter');
				// Forced: Playwright waits for a row that is not aria-disabled.
				await lastRowCell(page).click({ force: true });
				await reload.release();

				await expect(pager(page)).toContainText('Strana 2 z 2');
				await expect(
					rowsOf(view.grid(page)).last().locator('[data-cell-target]:focus')
				).toHaveCount(1);
				await expect(page).toHaveURL(/\/mail\/1\/INBOX$/);
				await expect(page.getByText('Zpráva nenalezena.')).toHaveCount(0);
				expect(acted).toHaveLength(1);
			});

			test('smazaný řádek je nedostupný a nejde vybrat', async ({ page }) => {
				const reload = await deleteAndHoldTheReload(page);
				const row = rowsOf(view.grid(page)).first();
				const all = page.getByRole('checkbox', { name: 'Vybrat vše' });
				await expect(row).toHaveAttribute('aria-disabled', 'true');

				await row.getByRole('checkbox').press('Space');
				await expect(row.getByRole('checkbox')).not.toBeChecked();
				await all.press('Space');
				await expect(all).not.toBeChecked();
				await expect(page.getByRole('button', { name: 'Smazat vybrané' })).toHaveCount(0);

				await reload.release();
				await expect(rowsOf(view.grid(page))).toHaveCount(12);
				await expect(view.grid(page).locator('[aria-disabled]')).toHaveCount(0);
			});

			test('otevřená nabídka zůstane otevřená i s fokusem', async ({ page }) => {
				const reload = await deleteAndHoldTheReload(page);
				await page
					.getByRole('region', { name: 'Podokno pošty' })
					.getByRole('button', { name: 'Akce se složkou' })
					.press('Enter');
				const menu = page.getByRole('menu');
				await expect(menu.locator(':focus')).toHaveCount(1);

				await reload.release();
				await expect(rowsOf(view.grid(page))).toHaveCount(12);
				await page.waitForTimeout(100);

				await expect(menu.locator(':focus')).toHaveCount(1);
			});
		});
	});
}

/*
 * The conversation list keeps its rows during the reload after a delete, so the
 * arrows go on from the deleted one. The restore then took focus back to its
 * neighbour.
 */
/*
 * A message can be open beside a list whose page does not hold it. Closing it
 * asked for focus on its row, nobody answered, and the request waited: it was
 * answered on whichever later page the row was, and took focus there.
 */
test('plochý seznam: zavření zprávy z jiné stránky dá fokus do seznamu a na její stránku už neskočí', async ({
	page
}) => {
	await setPrefs(page, { locale: 'cs', readingPane: 'right', messageGrouping: 'flat' });
	await setMockFlags(page, { mailPageSize: 12 });
	await openApp(page, '/mail/1/INBOX/msg-25');
	const rows = rowsOf(messageGrid(page));
	await expect(rows).toHaveCount(12);
	await expect(page.locator('[role="row"][data-stable-id="msg-25"]')).toHaveCount(0);
	const toolbar = page.getByRole('toolbar', { name: 'Akce se zprávami' });
	await expect(toolbar).toBeVisible();

	await toolbar.getByRole('button').first().press('Escape');
	await page.waitForURL((url) => url.pathname === '/mail/1/INBOX');
	await expect(rows.first().locator('[data-cell-target]:focus')).toHaveCount(1);

	const pager = page.getByRole('navigation', { name: 'Stránkování zpráv' });
	await pager.getByRole('button', { name: 'Poslední »' }).click();
	await expect(rows).toHaveCount(1);
	// Past the frame a restore would land in.
	await page.waitForTimeout(100);
	await expect(rows.first().locator(':focus')).toHaveCount(0);
});

/*
 * A delete or a move of such a message found no row to hand focus to and asked
 * for none, so focus ended on the folder heading (heard 2026-12-31).
 */
for (const view of VIEWS) {
	for (const key of ['Escape', 'Delete'] as const) {
		test(`${view.name}: ${key} ve zprávě z jiné stránky dá fokus do seznamu`, async ({ page }) => {
			await setPrefs(page, {
				locale: 'cs',
				readingPane: 'right',
				messageGrouping: view.messageGrouping
			});
			await setMockFlags(page, { mailPageSize: 12 });
			await openApp(page, '/mail/1/INBOX');
			const rows = rowsOf(view.grid(page));
			await expect(rows).toHaveCount(12);
			await rows.first().locator('[data-cell-target][data-col="3"]').press('Enter');
			await page.waitForURL('**/mail/1/INBOX/*');
			const pager = page.getByRole('navigation', { name: 'Stránkování zpráv' });
			await pager.getByRole('button', { name: 'Další →' }).click();
			await expect(pager).toContainText('Strana 2 z');

			const toolbar = page.getByRole('toolbar', { name: 'Akce se zprávami' });
			await toolbar.getByRole('button').first().press(key);

			await page.waitForURL((url) => url.pathname === '/mail/1/INBOX');
			await expect(view.grid(page).locator('[data-cell-target]:focus')).toHaveCount(1);
			await expect(pager).toContainText('Strana 2 z');
			// Past the navigation and the reload, either of which can take it again.
			await page.waitForTimeout(300);
			await expect(view.grid(page).locator('[data-cell-target]:focus')).toHaveCount(1);
		});
	}
}

test('seskupený seznam: řádek, na který se mezitím přejde šipkami, si fokus nechá', async ({
	page
}) => {
	await setPrefs(page, { locale: 'cs', readingPane: 'off', messageGrouping: 'grouped' });
	await setMockFlags(page, { mailPageSize: 12 });
	await openApp(page, '/mail/1/INBOX');
	const rows = rowsOf(conversationGrid(page));
	await expect(rows).toHaveCount(12);
	const target = await rows.nth(7).getAttribute('data-stable-id');
	const cell = rows.nth(4).locator('[data-cell-target][data-col="3"]');
	await cell.focus();
	await expect(cell).toBeFocused();

	const reload = await holdNextFetch(page, '/messages/account/');
	await page.keyboard.press('Delete');
	await reload.started();
	const reached = conversationGrid(page).locator(`[data-stable-id="${target}"] :focus`);
	for (const row of [5, 6, 7]) {
		await page.keyboard.press('ArrowDown');
		await expect(rows.nth(row).locator(':focus')).toHaveCount(1);
	}

	await reload.release();
	await expect(conversationGrid(page).locator('[aria-disabled]')).toHaveCount(0);
	await page.waitForTimeout(100);
	await expect(reached).toHaveCount(1);
});

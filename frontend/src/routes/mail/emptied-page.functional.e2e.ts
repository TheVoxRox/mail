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
				await lastRowCell(page).click();
				await reload.release();

				await expect(pager(page)).toContainText('Strana 2 z 2');
				await expect(
					rowsOf(view.grid(page)).last().locator('[data-cell-target]:focus')
				).toHaveCount(1);
				await expect(page).toHaveURL(/\/mail\/1\/INBOX$/);
				await expect(page.getByText('Zpráva nenalezena.')).toHaveCount(0);
				expect(acted).toHaveLength(1);
			});
		});
	});
}

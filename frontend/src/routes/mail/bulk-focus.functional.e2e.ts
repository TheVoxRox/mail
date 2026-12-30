import { expect, test, type Locator, type Page } from '@playwright/test';
import {
	conversationGrid,
	framesFocusWasOutside,
	holdNextFetch,
	messageGrid,
	openApp,
	rowsFocusEntered,
	rowsOf,
	sampleFocusEveryFrame,
	setMockFlags,
	setPrefs,
	waitForFocus,
	watchFocusWithin
} from '../e2e-helpers';

/**
 * A bulk action clears the selection, and the buttons it was started from go
 * with it. Focus then fell to `<body>`: a screen reader lost its place and the
 * list's keys did nothing. After a delete or a move it belongs on the row next
 * to the ones that went, after a change of read state on the row the user left
 * the list from.
 */
const bulkBar = (page: Page) => page.getByRole('toolbar', { name: 'Hromadné akce', exact: true });

/** The `data-row-key`, or in the flat list the message id, of every row, top to bottom. */
const rowIds = (grid: Locator): Promise<string[]> =>
	rowsOf(grid).evaluateAll((rows) =>
		rows.map((row) => row.getAttribute('data-row-key') ?? row.getAttribute('data-stable-id') ?? '')
	);

/** Waits until focus is in a grid cell of the row `id`. */
async function expectFocusOnRow(page: Page, id: string): Promise<void> {
	await expect
		.poll(() =>
			page.evaluate(() => {
				const active = document.activeElement;
				const row = active?.closest('[role="row"]');
				if (!active?.closest('[data-cell-target]') || !row) return active?.tagName;
				return row.getAttribute('data-row-key') ?? row.getAttribute('data-stable-id');
			})
		)
		.toBe(id);
}

async function tick(grid: Locator, indexes: number[]): Promise<void> {
	for (const index of indexes) await rowsOf(grid).nth(index).getByRole('checkbox').check();
}

/** Waits for the toast, so an assertion after it sees what the action left behind. */
async function expectDone(page: Page, text: RegExp): Promise<void> {
	await expect(page.getByRole('region', { name: 'Oznámení' }).getByText(text)).toBeVisible();
}

const deleteTicked = (page: Page) =>
	bulkBar(page).getByRole('button', { name: 'Smazat vybrané' }).press('Enter');

/** Every delete of this message fails from now on. */
const failDelete = (page: Page, stableId: string) =>
	page.evaluate((id) => {
		const real = window.fetch;
		window.fetch = (input, init) => {
			const url = input instanceof Request ? input.url : String(input);
			const method = input instanceof Request ? input.method : init?.method;
			return method === 'DELETE' && url.includes(`/messages/${id}`)
				? Promise.reject(new TypeError('refused by the test'))
				: real(input, init);
		};
	}, stableId);

async function chooseFromMenu(page: Page, button: string, item: string): Promise<void> {
	await bulkBar(page).getByRole('button', { name: button, exact: true }).press('Enter');
	await page.getByRole('menuitem', { name: item, exact: true }).press('Enter');
}

const VIEWS = [
	{ name: 'plochý seznam', messageGrouping: 'flat', grid: messageGrid },
	{ name: 'seskupený seznam', messageGrouping: 'grouped', grid: conversationGrid }
] as const;

for (const view of VIEWS) {
	test.describe(`Fokus po hromadné akci: ${view.name}`, () => {
		test.beforeEach(async ({ page }) => {
			await setPrefs(page, {
				locale: 'cs',
				readingPane: 'off',
				messageGrouping: view.messageGrouping
			});
		});

		async function openInbox(page: Page): Promise<string[]> {
			await openApp(page, '/mail/1/INBOX');
			await expect(rowsOf(view.grid(page)).first()).toBeVisible();
			return rowIds(view.grid(page));
		}

		test('smazání více řádků předá fokus řádku pod nimi', async ({ page }) => {
			const ids = await openInbox(page);
			await tick(view.grid(page), [1, 2]);

			await deleteTicked(page);

			await expectDone(page, /^Smazán/);
			await expectFocusOnRow(page, ids[3]);
			// The keys of the list work from there.
			await page.keyboard.press('ArrowDown');
			await expectFocusOnRow(page, ids[4]);
		});

		test('smazání řádků, které spolu nesousedí, předá fokus řádku pod prvním z nich', async ({
			page
		}) => {
			const ids = await openInbox(page);
			await tick(view.grid(page), [1, 2, 5]);

			await deleteTicked(page);

			await expectDone(page, /^Smazán/);
			await expectFocusOnRow(page, ids[3]);
		});

		test('smazání posledních řádků předá fokus řádku nad nimi', async ({ page }) => {
			const ids = await openInbox(page);
			await tick(view.grid(page), [ids.length - 2, ids.length - 1]);

			await deleteTicked(page);

			await expectDone(page, /^Smazán/);
			await expectFocusOnRow(page, ids[ids.length - 3]);
		});

		test('fokus jde z tlačítka rovnou na řádek, i když odpovědi trvají', async ({ page }) => {
			// The buttons go before the list has loaded again. Focus waited for it on
			// <body>, and a screen reader reads the page again for that.
			await sampleFocusEveryFrame(page);
			await openInbox(page);
			await tick(view.grid(page), [1, 3]);
			const id = await rowsOf(view.grid(page)).nth(2).getAttribute('data-stable-id');
			await page.evaluate(() => {
				const real = window.fetch;
				window.fetch = async (...args) => {
					await new Promise((resolve) => setTimeout(resolve, 200));
					return real(...args);
				};
			});
			const button = bulkBar(page).getByRole('button', { name: 'Smazat vybrané' });
			await button.focus();
			await waitForFocus(button);
			await watchFocusWithin(page, 'main');

			await page.keyboard.press('Enter');

			await expectDone(page, /^Smazán/);
			await expect(rowsOf(view.grid(page)).nth(1)).toHaveAttribute('data-stable-id', id ?? '');
			await expect(rowsOf(view.grid(page)).nth(1).locator('[data-cell-target]:focus')).toHaveCount(
				1
			);
			expect(await framesFocusWasOutside(page)).toEqual([]);
			expect(await rowsFocusEntered(page)).toHaveLength(1);
		});

		test('návrat v historii ze zprávy nechá fokus na nadpisu složky', async ({ page }) => {
			// The list mounts with nothing selected while the message's page, and focus
			// with it, goes. That is no bulk bar leaving, so the list takes no focus.
			await sampleFocusEveryFrame(page);
			await openInbox(page);
			await rowsOf(view.grid(page))
				.nth(2)
				.locator('[data-cell-target][data-col="3"]')
				.press('Enter');
			// Opening a message puts focus in its body, a frame after it is shown.
			await expect(page.locator('iframe')).toBeFocused();
			const reply = page
				.getByRole('toolbar', { name: 'Akce se zprávami' })
				.getByRole('button', { name: 'Odpovědět', exact: true });
			await reply.focus();
			await waitForFocus(reply);
			await watchFocusWithin(page, 'main');

			await page.evaluate(() => history.back());

			await expect(rowsOf(view.grid(page)).first()).toBeVisible();
			await expect(page.getByRole('heading', { level: 1 })).toBeFocused();
			expect(await rowsFocusEntered(page)).toEqual([]);
		});

		test('přesun více řádků předá fokus řádku pod nimi', async ({ page }) => {
			const ids = await openInbox(page);
			await tick(view.grid(page), [1, 2]);

			await chooseFromMenu(page, 'Přesunout vybrané', 'Archiv');

			await expectDone(page, /^Přesunut/);
			await expectFocusOnRow(page, ids[3]);
		});

		test('smazání celé první stránky předá fokus prvnímu řádku té, která ji nahradí', async ({
			page
		}) => {
			await setMockFlags(page, { mailPageSize: 12 });
			const ids = await openInbox(page);
			await page.getByRole('checkbox', { name: 'Vybrat vše' }).check();

			await deleteTicked(page);

			await expectDone(page, /^Smazán/);
			// The flat list keeps the last row of the old page until the new one arrives.
			await expect(rowsOf(view.grid(page))).toHaveCount(12);
			const next = await rowIds(view.grid(page));
			expect(next[0]).not.toBe(ids[0]);
			await expectFocusOnRow(page, next[0]);
		});

		test('smazání celé poslední stránky předá fokus poslednímu řádku stránky před ní', async ({
			page
		}) => {
			await setMockFlags(page, { mailPageSize: 23 });
			await openInbox(page);
			await page
				.getByRole('navigation', { name: 'Stránkování zpráv' })
				.getByRole('button', { name: 'Poslední »' })
				.click();
			await expect(rowsOf(view.grid(page))).toHaveCount(2);
			await page.getByRole('checkbox', { name: 'Vybrat vše' }).check();

			await deleteTicked(page);

			await expectDone(page, /^Smazán/);
			await expect(rowsOf(view.grid(page))).toHaveCount(23);
			await expectFocusOnRow(page, (await rowIds(view.grid(page)))[22]);
		});

		test('vysypání koše předá fokus hlášce prázdné složky', async ({ page }) => {
			await openApp(page, '/mail/1/TRASH');
			await expect(rowsOf(view.grid(page))).toHaveCount(2);
			await page.getByRole('checkbox', { name: 'Vybrat vše' }).check();

			await deleteTicked(page);
			await page.getByRole('button', { name: 'Smazat trvale' }).press('Enter');

			await expectDone(page, /^Smazán/);
			await expect(page.getByText('Tato složka je prázdná.')).toBeFocused();
		});

		test('smazání i s otevřenou zprávou v podokně předá fokus řádku pod nimi', async ({ page }) => {
			await setPrefs(page, { readingPane: 'right' });
			const ids = await openInbox(page);
			await rowsOf(view.grid(page))
				.nth(1)
				.locator('[data-cell-target][data-col="3"]')
				.press('Enter');
			await page.waitForURL('**/mail/1/INBOX/*');
			await tick(view.grid(page), [1, 2]);

			await deleteTicked(page);

			await expectDone(page, /^Smazán/);
			await page.waitForURL('**/mail/1/INBOX');
			await expectFocusOnRow(page, ids[3]);
		});

		test('zaškrtnutí přidané během mazání po jeho konci zůstane', async ({ page }) => {
			// The end of the action cleared the whole selection, and the tick went
			// without a word.
			await openInbox(page);
			await tick(view.grid(page), [1, 2]);
			const added = await rowsOf(view.grid(page)).nth(5).getAttribute('data-stable-id');
			const box = view.grid(page).locator(`[role="row"][data-stable-id="${added}"]`);
			const answer = await holdNextFetch(page, '/messages/');
			await deleteTicked(page);
			await answer.started();

			await box.getByRole('checkbox').check();
			await answer.release();

			await expectDone(page, /^Smazán/);
			await expect(box.getByRole('checkbox')).toBeChecked();
			await expect(view.grid(page).getByRole('checkbox', { checked: true })).toHaveCount(1);
			await expect(bulkBar(page)).toContainText(/(^|\s)1 vybran/);
		});

		test('zrušené smazání v koši nechá fokus na tlačítku', async ({ page }) => {
			await openApp(page, '/mail/1/TRASH');
			await expect(rowsOf(view.grid(page))).toHaveCount(2);
			await page.getByRole('checkbox', { name: 'Vybrat vše' }).check();

			await deleteTicked(page);
			await page.getByRole('dialog').getByRole('button', { name: 'Zrušit' }).press('Enter');

			await expect(page.getByRole('dialog')).toHaveCount(0);
			await expect(bulkBar(page).getByRole('button', { name: 'Smazat vybrané' })).toBeFocused();
		});

		for (const state of ['Přečtené', 'Nepřečtené']) {
			test(`hromadné označení (${state}) vrátí fokus na řádek, ze kterého se odešlo`, async ({
				page
			}) => {
				const ids = await openInbox(page);
				await tick(view.grid(page), [1, 3]);

				await chooseFromMenu(page, 'Označit jako…', state);

				await expectDone(page, /^Označen/);
				await expectFocusOnRow(page, ids[3]);
			});
		}
	});
}

test.describe('Fokus po hromadné akci ve vlákně', () => {
	const member = (page: Page, id: string) =>
		conversationGrid(page).locator(`[role="row"][aria-level="2"][data-stable-id="${id}"]`);

	test.beforeEach(async ({ page }) => {
		await setPrefs(page, { locale: 'cs', readingPane: 'off', messageGrouping: 'grouped' });
		await openApp(page, '/mail/1/ARCHIVE');
		await conversationGrid(page).locator('[data-expand-toggle]').first().click();
		await expect(member(page, 'arch-02')).toBeVisible();
	});

	test('smazání zaškrtnuté zprávy předá fokus další zprávě vlákna', async ({ page }) => {
		const ids = await rowIds(conversationGrid(page));
		const index = ids.findIndex((id) => id.startsWith('member:') && id.endsWith(':arch-02'));
		await member(page, 'arch-02').getByRole('checkbox').check();

		await deleteTicked(page);

		await expectDone(page, /smazán/i);
		await expectFocusOnRow(page, ids[index + 1]);
	});

	test('smazání dvou zpráv předá fokus té, která z vlákna zbyla', async ({ page }) => {
		await member(page, 'arch-02').getByRole('checkbox').check();
		await member(page, 'arch-03').getByRole('checkbox').check();

		await deleteTicked(page);

		await expectDone(page, /smazán/i);
		await expectFocusOnRow(page, 'conversation:arch-01');
	});

	test('smazání nejnovější zprávy sbaleného vlákna nechá fokus na jeho řádku', async ({ page }) => {
		await member(page, 'arch-03').getByRole('checkbox').check();
		await conversationGrid(page).locator('[data-expand-toggle]').first().click();
		await expect(member(page, 'arch-03')).toHaveCount(0);

		await deleteTicked(page);

		await expectDone(page, /smazán/i);
		await expectFocusOnRow(page, 'conversation:arch-02');
	});
});

test('částečně neúspěšné smazání nechá fokus na tlačítku u toho, co zbylo vybrané', async ({
	page
}) => {
	await setPrefs(page, { locale: 'cs', readingPane: 'off', messageGrouping: 'flat' });
	await openApp(page, '/mail/1/INBOX');
	await expect(rowsOf(messageGrid(page)).first()).toBeVisible();
	const [, second] = await rowIds(messageGrid(page));
	await failDelete(page, second);
	await tick(messageGrid(page), [1, 2]);

	await deleteTicked(page);

	await expectDone(page, /^Smazán/);
	await expect(bulkBar(page).getByText('1 vybraná zpráva')).toBeVisible();
	await expect(bulkBar(page).getByRole('button', { name: 'Smazat vybrané' })).toBeFocused();
});

test('zaškrtnutí v jiné složce konec mazání nezruší', async ({ page }) => {
	// The grouped list has this test beside the others of its selection.
	await setPrefs(page, { locale: 'cs', readingPane: 'off', messageGrouping: 'flat' });
	await openApp(page, '/mail/1/ARCHIVE');
	await expect(rowsOf(messageGrid(page)).first()).toBeVisible();
	await tick(messageGrid(page), [0, 1]);
	const answer = await holdNextFetch(page, '/messages/');
	await deleteTicked(page);
	await answer.started();

	await page.locator('#workspace-pane a[href$="/INBOX"]').click();
	await page.waitForURL('**/mail/1/INBOX');
	const box = page.getByRole('checkbox', { name: 'Vybrat zprávu Projektové podklady' });
	await box.check();
	await answer.release();

	await expectDone(page, /^Smazán/);
	await expect(box).toBeChecked();
});

test('sbalená konverzace, ze které server smaže jen část, fokus nepustí', async ({ page }) => {
	// Closed all along, so the list knows of no message that could represent it
	// next. Focus went on to another conversation.
	await setPrefs(page, { locale: 'cs', readingPane: 'off', messageGrouping: 'grouped' });
	await setMockFlags(page, { trashThreadMember: true });
	await openApp(page, '/mail/1/TRASH');
	const grid = conversationGrid(page);
	await expect(rowsOf(grid)).toHaveCount(3);
	await failDelete(page, 'trash-plan-01');
	await grid.locator('[role="row"][data-stable-id="trash-plan-02"]').getByRole('checkbox').check();

	await deleteTicked(page);
	await page.getByRole('dialog').getByRole('button', { name: 'Smazat trvale' }).press('Enter');

	await expectDone(page, /smazán/i);
	await expect(rowsOf(grid)).toHaveCount(3);
	await expectFocusOnRow(page, 'conversation:trash-plan-01');
});

import { expect, test } from '@playwright/test';
import {
	bodyFrame,
	framesFocusWasOutside,
	holdNextFetch,
	nameOfFocus,
	rowsFocusEntered,
	openApp,
	recordSeenWrites,
	rowsOf,
	sampleFocusEveryFrame,
	searchResultsGrid,
	setMockFlags,
	setPrefs,
	waitForFocus,
	watchFocusWithin
} from './e2e-helpers';

test.beforeEach(async ({ page }) => {
	await setPrefs(page, { locale: 'cs', readingPane: 'right' });
});

test.describe('Search', () => {
	/*
	 * Longer than the backend searches for (searchQueryMaxLength, 256 in the
	 * mock). The box used to stop typing there and cut a pasted query short
	 * without a word, and the cut text was searched for. Now the whole query
	 * goes in and the page says why it was not searched.
	 */
	test('příliš dlouhý dotaz řekne délku a nehledá', async ({ page }) => {
		const searches: string[] = [];
		page.on('request', (request) => {
			if (/\/messages\/account\/\d+\/search/.test(request.url())) searches.push(request.url());
		});
		await openApp(page, '/search/1?q=foo');
		const searchInput = page.locator('#search-input');
		await expect(searchInput).not.toHaveAttribute('maxlength');

		const query = 'a'.repeat(257);
		await searchInput.fill(query);
		await expect(searchInput).toHaveValue(query);
		searches.length = 0;
		await searchInput.press('Enter');

		await page.waitForURL(`**/search/1?q=${query}`);
		await expect(page.getByRole('alert')).toHaveText(
			'Hledaný text má 257 znaků, může mít nejvýš 256. Zkraťte ho.'
		);
		expect(searches).toHaveLength(0);
	});

	test('synchronizuje SearchBar s parametrem q v URL', async ({ page }) => {
		await openApp(page, '/search/1?q=foo');

		const searchInput = page.locator('#search-input');
		await expect(searchInput).toHaveValue('foo');

		await searchInput.fill('projekt');
		await searchInput.press('Enter');
		await page.waitForURL('**/search/1?q=projekt');
		await expect(searchInput).toHaveValue('projekt');

		await page.goBack();
		await page.waitForURL('**/search/1?q=foo');
		await expect(searchInput).toHaveValue('foo');
	});

	test('najde zprávu v mockovaných datech a otevře detail z výsledků', async ({ page }) => {
		await openApp(page, '/search/1?q=projekt');

		await expect(
			page.getByRole('heading', { name: 'Výsledky vyhledávání „projekt“' })
		).toBeVisible();

		const results = searchResultsGrid(page);
		await expect(results).toBeVisible();

		const result = results.getByRole('row').filter({ hasText: 'Projektové podklady' });
		await expect(result).toBeVisible();
		await result.click();

		await expect(page.getByRole('heading', { name: 'Projektové podklady' })).toBeVisible();
		await expect(page.getByText('Jana Novak <jana@example.com>')).toBeVisible();
	});

	test('výsledek jde otevřít i v prohlížecím režimu odečítače', async ({ page }) => {
		/*
		 * The results grid used to hold no interactive element at all — every cell
		 * was a plain div. Enter with focus inside the grid worked, but that is the
		 * focus mode; in browse mode a screen reader keeps the unmodified keys for
		 * its own navigation and activates whatever it recognises as interactive
		 * under its cursor, reaching the page as a bare click. With nothing
		 * interactive in the row there was nothing to activate, so opening a result
		 * meant leaving browse mode first.
		 *
		 * A link, the same as the two mail lists: the open result has an address
		 * (`?message=`), so the same action reads the same way in both places.
		 */
		await openApp(page, '/search/1?q=projekt');

		const results = searchResultsGrid(page);
		/*
		 * The anchor inside the subject cell, not the cell itself and not an
		 * accessible-name match: the row's actions trigger is a button that also
		 * names the subject, so a name match resolves to both. This used to be
		 * `[data-col="1"]`, which was the anchor back when the anchor carried the
		 * roving tabindex; the tabindex moved to the cell (a screen reader read
		 * the subject twice otherwise, see MailSubjectCell), and `data-col` moved
		 * with it. What this test is about did not move — the row still has to
		 * contain something a reader will offer to activate.
		 */
		const subject = results
			.getByRole('row')
			.filter({ hasText: 'Projektové podklady' })
			.locator('[data-col="1"] a');
		await expect(subject).toBeVisible();

		/*
		 * The load-bearing assertion, and the one this test is really for. A click
		 * on a plain div bubbles to the row and opens the result too, so activating
		 * it proves nothing on its own — the first version of this test passed
		 * against the unfixed grid for exactly that reason. What browse mode needs
		 * is an element the reader offers to activate at all, which a div is not.
		 */
		await expect(subject).toHaveRole('link');

		// The activation a reader sends in place of the Enter it never delivers —
		// Playwright's own click cannot reproduce it (it may carry no click count).
		await subject.evaluate((el: HTMLElement) => el.click());

		await expect(page.getByRole('heading', { name: 'Projektové podklady' })).toBeVisible();
	});

	test('Enter na předmětu výsledku dál otevírá detail', async ({ page }) => {
		/*
		 * The focus-mode path, which the button must not have taken away: with the
		 * cursor in the grid the row's keydown handler owns Enter and calls
		 * `preventDefault`, so no click is synthesised on the button on top of it.
		 *
		 * This one passes on the unfixed grid as well, and that is the point — it
		 * is a regression guard for the path that already worked, not a
		 * reproduction of the gap. The browse-mode case above is the reproduction.
		 */
		await openApp(page, '/search/1?q=projekt');

		const results = searchResultsGrid(page);
		// By cell, not by accessible name: the row's actions trigger is a button
		// too and also names the subject, so a name match resolves to both.
		const subject = results
			.getByRole('row')
			.filter({ hasText: 'Projektové podklady' })
			.locator('[data-col="1"]');
		await subject.focus();
		await expect(subject).toBeFocused();

		await subject.press('Enter');

		await expect(page.getByRole('heading', { name: 'Projektové podklady' })).toBeVisible();
		await expect(results).toHaveCount(0);
	});

	test('otevření výsledku zapíše zprávu do URL a Zpět ji zase odebere', async ({ page }) => {
		/*
		 * The open result is URL state. Before it was, the subject had to be a
		 * button (nothing to put in an href), Back left the search screen
		 * entirely, and a reload dropped the open message — this is the test for
		 * all three at once.
		 */
		await openApp(page, '/search/1?q=projekt');

		const subject = page.locator('[role="row"][data-stable-id="msg-01"] [data-col="1"]');
		await expect(subject).toBeVisible();
		await subject.click();

		await expect(page.getByRole('heading', { name: 'Projektové podklady' })).toBeVisible();
		await page.waitForURL(/\/search\/1\?q=projekt&message=msg-01$/);

		// Back closes the detail and stays in the results, query intact.
		await page.goBack();
		await page.waitForURL(/\/search\/1\?q=projekt$/);
		await expect(searchResultsGrid(page)).toBeVisible();
		await expect(page.getByRole('heading', { name: 'Projektové podklady' })).toHaveCount(0);
	});

	test('odkaz na otevřený výsledek jde otevřít přímo a přežije reload', async ({ page }) => {
		// The deep link: what a bookmark, a reload and a restored window all do.
		await openApp(page, '/search/1?q=projekt&message=msg-01');

		await expect(page.getByRole('heading', { name: 'Projektové podklady' })).toBeVisible();
		await expect(searchResultsGrid(page)).toHaveCount(0);

		// Closing from a deep link still returns to the results the query names,
		// even though this tab never rendered them.
		await page.locator('main').press('Escape');
		await page.waitForURL(/\/search\/1\?q=projekt$/);
		await expect(searchResultsGrid(page)).toBeVisible();
	});

	test('příchod výsledků hledání ohlásí počet do live regionu', async ({ page }) => {
		await openApp(page, '/search/1?q=projekt');

		// Focus stays in the search box while the results render below it,
		// so the arrival of results must be announced explicitly.
		await expect(searchResultsGrid(page)).toBeVisible();
		await expect(page.locator('#live-region')).toContainText(
			'Nalezeno 1 zpráva v poště stažené do tohoto počítače.'
		);
	});

	test('výsledek i prázdný stav říkají, co se prohledalo', async ({ page }) => {
		/*
		 * The search reads the local mirror only. An answer that does not say so
		 * reads as "the message does not exist" when it is merely not downloaded,
		 * or its body not yet opened (#972). Both states name the scope, and the
		 * empty one inside the focus target, so it is read with the "nothing".
		 */
		const scope =
			'Hledá se jen v poště stažené do tohoto počítače, kde nemusí být starší zprávy ani složky, které jste ještě neotevřeli. U neotevřených zpráv se prohledává jen předmět, odesílatel, příjemci a názvy příloh.';

		await openApp(page, '/search/1?q=projekt');
		await expect(searchResultsGrid(page)).toBeVisible();
		await expect(page.getByText(scope)).toBeVisible();

		await openApp(page, '/search/1?q=neexistujici-dotaz');
		const empty = page.getByRole('status').filter({ hasText: 'Žádné zprávy neodpovídají dotazu' });
		await expect(empty).toBeVisible();
		await expect(empty).toContainText(scope);
		await expect(page.locator('#live-region')).toContainText(
			'Nalezeno 0 zpráv v poště stažené do tohoto počítače.'
		);
	});

	test('stránkování výsledků ohlásí novou stranu do live regionu', async ({ page }) => {
		// 25 fixture matches for "zpráva" paginate by 10 → 3 pages; the
		// default page size (25) would leave a single page and no pager.
		await setMockFlags(page, { mailPageSize: 10 });
		await openApp(page, '/search/1?q=zpráva');

		await expect(searchResultsGrid(page)).toBeVisible();
		await expect(page.locator('#live-region')).toContainText('Nalezeno 25 zpráv');

		const pagination = page.getByRole('navigation', { name: 'Stránkování výsledků' });
		await pagination.getByRole('button', { name: 'Další →' }).click();
		await page.waitForURL(/page=1/);
		await expect(page.locator('#live-region')).toContainText('Strana 2 z 3, 25 zpráv');
	});

	/*
	 * The jump field carries min/max so a screen reader can announce the spin
	 * button's range. Leaving the browser to *enforce* them meant an
	 * out-of-range page was refused before the submit handler ever ran: no
	 * navigation, no announcement, and the rejected number left sitting in a
	 * field that now disagreed with the page on screen. The form is
	 * `novalidate` and the handler clamps instead.
	 */
	test('skok na stranu mimo rozsah se ořízne, místo aby se tiše odmítl', async ({ page }) => {
		await setMockFlags(page, { mailPageSize: 10 });
		await openApp(page, '/search/1?q=zpráva');

		const pagination = page.getByRole('navigation', { name: 'Stránkování výsledků' });
		const jumpField = pagination.getByRole('spinbutton', { name: 'Přejít na stranu' });
		const jumpButton = pagination.getByRole('button', { name: 'Přejít', exact: true });
		// Named through `<label for>` and the field's id, the association WCAG
		// technique H44 describes, rather than by the label wrapping it alone.
		const jumpId = await jumpField.getAttribute('id');
		expect(jumpId).toBeTruthy();
		await expect(pagination.locator(`label[for="${jumpId}"]`)).toHaveText('Přejít na stranu');

		await jumpField.fill('99');
		await jumpButton.click();
		await expect(pagination).toContainText('Strana 3 z 3');
		await expect(jumpField).toHaveValue('3');

		// Below the range clamps the same way, through the other branch.
		await jumpField.fill('0');
		await jumpButton.click();
		await expect(pagination).toContainText('Strana 1 z 3');
		await expect(jumpField).toHaveValue('1');
	});

	test('detail z výsledků hledání nabízí akce v inline toolbaru', async ({ page }) => {
		await openApp(page, '/search/1?q=projekt');

		const results = searchResultsGrid(page);
		const result = results.getByRole('row').filter({ hasText: 'Projektové podklady' });
		await expect(result).toBeVisible();
		await result.click();

		await expect(page.getByRole('heading', { name: 'Projektové podklady' })).toBeVisible();

		// The search route has no top-bar toolbar, so the inline one is the only
		// way to act on the open message.
		const toolbar = page.getByRole('toolbar', { name: 'Akce se zprávami' });
		await expect(toolbar).toBeVisible();

		await toolbar.getByRole('button', { name: 'Odpovědět', exact: true }).click();
		await page.waitForURL(/\/compose\?reply=msg-01/);
	});

	test('Esc na detailu výsledku vrátí zpět do výsledků a na jeho řádek', async ({ page }) => {
		// The detail renders in place of the results here, so the mail route's
		// closing path (back to the last browsed folder) would throw the user
		// into the inbox and lose the results entirely.
		await openApp(page, '/search/1?q=projekt');

		const subject = page.locator('[role="row"][data-stable-id="msg-01"] [data-col="1"]');
		await expect(subject).toBeVisible();
		await subject.press('Enter');

		await expect(page.getByRole('heading', { name: 'Projektové podklady' })).toBeVisible();
		const frame = bodyFrame(page);
		await waitForFocus(frame);

		const main = page.locator('main');
		await main.focus();
		// Confirm the app really gave focus up before the key goes out, so a
		// future theft fails here rather than passing as the wrong test.
		await waitForFocus(main);
		await page.keyboard.press('Escape');

		await expect(searchResultsGrid(page)).toBeVisible();
		await expect(page).toHaveURL(/\/search\/1\?q=projekt$/);
		await expect(subject).toBeFocused();
	});

	test('smazání výsledku z řádkového menu vrátí fokus na sousední řádek', async ({ page }) => {
		await openApp(page, '/search/1?q=zpráva');

		const grid = searchResultsGrid(page);
		await expect(grid).toBeVisible();
		const rows = rowsOf(grid);
		const firstId = await rows.nth(0).getAttribute('data-stable-id');
		const secondId = await rows.nth(1).getAttribute('data-stable-id');
		if (!firstId || !secondId) throw new Error('Výsledky hledání neobsahují data-stable-id.');

		// The row menu trigger unmounts with its row — without a restore of its
		// own (messagesState knows nothing about search results) focus would
		// drop to <body>.
		await page.locator(`[role="row"][data-stable-id="${firstId}"] [data-col="5"]`).click();
		await page.getByRole('menuitem', { name: 'Smazat' }).click();

		await expect(page.locator(`[role="row"][data-stable-id="${firstId}"]`)).toHaveCount(0);
		await expect(
			page.locator(`[role="row"][data-stable-id="${secondId}"] [data-col="1"]`)
		).toBeFocused();
	});

	test('výsledek otevřený a zavřený už není nepřečtený', async ({ page }) => {
		// Closing shows the results that were there, without a new search.
		await openApp(page, '/search/1?q=Projektové');

		const row = searchResultsGrid(page).locator('[role="row"][data-stable-id="msg-01"]');
		await expect(row.getByText('Nepřečtená.', { exact: true })).toHaveCount(1);
		await row.locator('[data-col="1"]').press('Enter');
		await expect(
			page.getByRole('button', { name: 'Označit jako nepřečtené', exact: true })
		).toBeVisible();
		await page.keyboard.press('Escape');

		await expect(row).toBeVisible();
		await expect(row.getByText('Nepřečtená.', { exact: true })).toHaveCount(0);
	});

	test('Ctrl+U na výsledku ho označí jako nepřečtený a fokus zůstane v buňce', async ({ page }) => {
		/*
		 * The result takes its new state in place. Searching again to show it,
		 * as the row menu does, passes through the "searching" screen, which
		 * unmounts the grid under the cell the key was pressed in.
		 */
		const writes = recordSeenWrites(page);
		let searchesAfterKey = 0;
		let keyPressed = false;
		page.on('request', (r) => {
			if (keyPressed && /\/messages\/account\/\d+\/search/.test(r.url())) searchesAfterKey++;
		});
		await openApp(page, '/search/1?q=zpráva');

		const row = searchResultsGrid(page).locator('[role="row"][data-stable-id="msg-04"]');
		await expect(row).toBeVisible();
		const subject = row.locator('[data-col="1"]');
		keyPressed = true;
		await subject.press('Control+u');

		await expect(page.locator('#live-region')).toContainText('Označeno jako nepřečtené.');
		await expect(row.getByText('Nepřečtená.', { exact: true })).toHaveCount(1);
		await expect(subject).toBeFocused();
		expect(writes).toEqual(['msg-04=false']);
		expect(searchesAfterKey).toBe(0);
	});

	/*
	 * Delete and Backspace on a result, as in the message list (#1093). The
	 * shortcuts page listed both for search results long before the grid took
	 * either, and a key that does nothing there says nothing either.
	 */
	/*
	 * Both keys search again, and focus has to stay in the grid and on its row
	 * all the while (#1104): a screen reader told that it left reads the page,
	 * the main region and the grid again before the row, and one told of a
	 * detour reads the row it passed.
	 */
	test('Delete na výsledku ho smaže a fokus přejde na sousední řádek', async ({ page }) => {
		const deleted: string[] = [];
		page.on('request', (r) => {
			const match = /\/api\/v1\/messages\/([^/?]+)$/.exec(r.url());
			if (r.method() === 'DELETE' && match) deleted.push(match[1]);
		});
		await sampleFocusEveryFrame(page);
		await openApp(page, '/search/1?q=zpráva');

		const rows = rowsOf(searchResultsGrid(page));
		const firstId = await rows.nth(0).getAttribute('data-stable-id');
		const secondId = await rows.nth(1).getAttribute('data-stable-id');
		if (!firstId || !secondId) throw new Error('Výsledky hledání neobsahují data-stable-id.');

		const subject = rows.nth(0).locator('[data-col="1"]');
		await subject.focus();
		await waitForFocus(subject);
		await watchFocusWithin(page, '[role="grid"]');
		await page.keyboard.press('Delete');

		await expect(page.locator(`[role="row"][data-stable-id="${firstId}"]`)).toHaveCount(0);
		await expect(
			page.locator(`[role="row"][data-stable-id="${secondId}"] [data-col="1"]`)
		).toBeFocused();
		expect(deleted).toEqual([firstId]);
		expect(await framesFocusWasOutside(page)).toEqual([]);
		expect(await rowsFocusEntered(page)).toEqual([firstId, secondId]);
	});

	test('druhé Delete, než hledání znovu doběhne, nesmaže výsledek znovu', async ({ page }) => {
		// The results from before the first Delete stay up until the search run
		// again answers, the deleted one included and focused (#1104).
		const deleted: string[] = [];
		page.on('request', (r) => {
			const match = /\/api\/v1\/messages\/([^/?]+)$/.exec(r.url());
			if (r.method() === 'DELETE' && match) deleted.push(match[1]);
		});
		await openApp(page, '/search/1?q=zpráva');

		const rows = rowsOf(searchResultsGrid(page));
		const firstId = await rows.nth(0).getAttribute('data-stable-id');
		const secondId = await rows.nth(1).getAttribute('data-stable-id');
		if (!firstId || !secondId) throw new Error('Výsledky hledání neobsahují data-stable-id.');
		const subject = rows.nth(0).locator('[data-col="1"]');
		await subject.focus();
		await waitForFocus(subject);
		const search = await holdNextFetch(page, '/search?');
		await page.keyboard.press('Delete');
		await search.started();
		await expect(subject).toBeFocused();
		await page.keyboard.press('Delete');
		await search.release();

		await expect(page.locator(`[role="row"][data-stable-id="${firstId}"]`)).toHaveCount(0);
		await expect(
			page.locator(`[role="row"][data-stable-id="${secondId}"] [data-col="1"]`)
		).toBeFocused();
		expect(deleted).toEqual([firstId]);
	});

	test('Backspace na výsledku ho přesune do archivu a fokus přejde na sousední řádek', async ({
		page
	}) => {
		/*
		 * The moved message does not keep its row. The backend's stableId is per
		 * folder (MessageStableId): a move drops the local row, and the Archive
		 * lists the message again under a new id once it has synced. So focus goes
		 * on as after Delete, as NVDA read it in the listen of #1104. The mock used
		 * to keep the id, and this test had focus stay on a row the app never
		 * keeps.
		 */
		const moves: { stableId: string; body: unknown }[] = [];
		page.on('request', (r) => {
			const match = /\/api\/v1\/messages\/([^/]+)\/move$/.exec(r.url());
			if (r.method() === 'POST' && match) {
				moves.push({ stableId: match[1], body: r.postDataJSON() });
			}
		});
		await sampleFocusEveryFrame(page);
		await openApp(page, '/search/1?q=zpráva');

		const row = searchResultsGrid(page).locator('[role="row"][data-stable-id="msg-04"]');
		await expect(row).toBeVisible();
		const ids = await rowsOf(searchResultsGrid(page)).evaluateAll((rows) =>
			rows.map((r) => r.getAttribute('data-stable-id'))
		);
		const nextId = ids[ids.indexOf('msg-04') + 1];
		if (!nextId) throw new Error('Za msg-04 není ve výsledcích další řádek.');
		const subject = row.locator('[data-col="1"]');
		await subject.focus();
		await waitForFocus(subject);
		await watchFocusWithin(page, '[role="grid"]');
		await page.keyboard.press('Backspace');

		await expect(row).toHaveCount(0);
		await expect(
			page.locator(`[role="row"][data-stable-id="${nextId}"] [data-col="1"]`)
		).toBeFocused();
		expect(moves).toEqual([{ stableId: 'msg-04', body: { folderRef: 'ARCHIVE' } }]);
		expect(await framesFocusWasOutside(page)).toEqual([]);
		expect(await rowsFocusEntered(page)).toEqual(['msg-04', nextId]);
	});

	test('hvězdička z řádkového menu výsledku vrátí fokus na jeho řádek', async ({ page }) => {
		// The menu searches again after the star as after a delete, and that
		// unmounts the grid with the trigger focus was on. The row is still a
		// match, so focus goes back to it rather than to <body>.
		await openApp(page, '/search/1?q=zpráva');

		const row = searchResultsGrid(page).locator('[role="row"][data-stable-id="msg-04"]');
		await row.locator('[data-col="5"]').click();
		await page.getByRole('menuitem', { name: 'Označit hvězdičkou' }).click();

		await expect(row.locator('[data-col="1"]')).toBeFocused();
	});

	test('smazání otevřeného výsledku zůstane v hledání a vrátí fokus do gridu', async ({ page }) => {
		// The optimistic pipeline closes the detail itself when the open message
		// is removed. On the mail route that means navigating to the folder; from
		// search it must close in place, or the results and the query are gone.
		await openApp(page, '/search/1?q=zpráva');

		const rows = searchResultsGrid(page).locator('[role="row"][data-stable-id]');
		const firstId = await rows.nth(0).getAttribute('data-stable-id');
		const secondId = await rows.nth(1).getAttribute('data-stable-id');
		if (!firstId || !secondId) throw new Error('Výsledky hledání neobsahují data-stable-id.');

		await rows.nth(0).locator('[data-col="1"]').click();
		await expect(page.getByRole('toolbar', { name: 'Akce se zprávami' })).toBeVisible();

		await page
			.getByRole('toolbar', { name: 'Akce se zprávami' })
			.getByRole('button', { name: 'Smazat' })
			.click();

		await expect(page).toHaveURL(/\/search\/1\?q=zpr/);
		await expect(searchResultsGrid(page)).toBeVisible();
		await expect(page.locator(`[role="row"][data-stable-id="${firstId}"]`)).toHaveCount(0);
		await expect(
			page.locator(`[role="row"][data-stable-id="${secondId}"] [data-col="1"]`)
		).toBeFocused();
	});

	test('smazání posledního výsledku přesune fokus na hlášku bez výsledků', async ({ page }) => {
		// A single match, so the grid disappears with it — focus has to land on
		// the message that replaces it instead of falling to <body>.
		await openApp(page, '/search/1?q=projekt');

		const rows = searchResultsGrid(page).locator('[role="row"][data-stable-id]');
		await expect(rows).toHaveCount(1);
		await rows.locator('[data-col="5"]').click();
		await page.getByRole('menuitem', { name: 'Smazat' }).click();

		const empty = page.getByRole('status').locator(':focus');
		await expect(empty).toContainText('Žádné zprávy neodpovídají dotazu.');
		expect(await nameOfFocus(page)).toContain('Žádné zprávy neodpovídají dotazu.');
	});
});

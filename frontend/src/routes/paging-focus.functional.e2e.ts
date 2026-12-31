import { expect, test, type Page } from '@playwright/test';
import {
	bodyFrame,
	bulkCreateContacts,
	conversationGrid,
	countFetches,
	framesFocusWasOutside,
	holdNextFetch,
	messageGrid,
	openApp,
	pushSyncCompleted,
	rowsFocusEntered,
	rowsOf,
	sampleFocusEveryFrame,
	searchResultsGrid,
	setMockFlags,
	setPrefs,
	waitForFocus,
	watchFocusWithin
} from './e2e-helpers';

/**
 * A pager's button keeps focus while the page turns. The lists drew nothing but
 * "loading" meanwhile, so the button went and focus fell to `<body>`: a screen
 * reader lost its place at every page, and the next one was a walk through the
 * whole window away. In the search it went to the heading.
 */
/**
 * From now on the server's list has `pages` pages: a page past them comes empty,
 * and the one that is now last says so. As after a deletion in another program.
 */
async function shortenTo(page: Page, pathPart: string, pages: number): Promise<void> {
	await page.evaluate(
		([part, total]) => {
			const original = window.fetch;
			window.fetch = async (...args) => {
				const response = await original(...args);
				const url = String(args[0] instanceof Request ? args[0].url : args[0]);
				if (!url.includes(part)) return response;
				const body = await response.clone().json();
				if (!Array.isArray(body.content)) return response;
				const isPast = body.page >= total;
				return Response.json({
					...body,
					content: isPast ? [] : body.content,
					totalPages: total,
					last: body.page >= total - 1
				});
			};
		},
		[pathPart, pages] as const
	);
}

/** Answers the next `times` requests for the list with an error of the server. */
async function refuseNext(page: Page, pathPart: string, times: number): Promise<void> {
	await page.evaluate(
		([part, count]) => {
			const real = window.fetch;
			let left = count;
			window.fetch = (...args) => {
				const url = String(args[0] instanceof Request ? args[0].url : args[0]);
				if (left === 0 || !url.includes(part)) return real(...args);
				left -= 1;
				return Promise.resolve(new Response(null, { status: 500 }));
			};
		},
		[pathPart, times] as const
	);
}

/** What the polite live region has said since, in order. */
async function recordAnnouncements(page: Page): Promise<() => Promise<string[]>> {
	await page.evaluate(() => {
		const said: string[] = [];
		(window as { __said?: string[] }).__said = said;
		const region = document.querySelector('#live-region');
		if (!region) throw new Error('no live region');
		new MutationObserver((records) => {
			for (const record of records) {
				for (const node of record.addedNodes) if (node.textContent) said.push(node.textContent);
			}
		}).observe(region, { childList: true, subtree: true });
	});
	return () => page.evaluate(() => (window as { __said?: string[] }).__said ?? []);
}

const contactRows = (page: Page) => page.locator('tbody tr[data-contact-id]');

/** Opens Contacts at two pages or more of a search for them. */
async function openContacts(page: Page, count: number): Promise<void> {
	await openApp(page, '/contacts');
	// Its own list first: created before that loads, the contacts would be in it,
	// with a pager that the search then replaces.
	await expect(contactRows(page)).toHaveCount(1);
	await bulkCreateContacts(
		page,
		Array.from({ length: count }, (_, index) => ({
			name: 'Osoba',
			surname: String(index + 1).padStart(2, '0'),
			emails: [{ email: `osoba${index + 1}@example.com` }]
		}))
	);
	await page.locator('#contacts-sidebar-search').fill('example.com');
	await page.keyboard.press('Enter');
	await page.waitForURL('**/contacts?q=example.com');
}

const LISTS = [
	{
		name: 'plochý seznam',
		path: '/mail/1/INBOX',
		grouping: 'flat',
		pager: 'Stránkování zpráv',
		request: '/messages/account/',
		rows: (page: Page) => rowsOf(messageGrid(page))
	},
	{
		name: 'seskupený seznam',
		path: '/mail/1/INBOX',
		grouping: 'grouped',
		pager: 'Stránkování zpráv',
		request: '/conversations',
		rows: (page: Page) => rowsOf(conversationGrid(page))
	},
	{
		name: 'výsledky hledání',
		path: '/search/1?q=zpráva',
		grouping: 'flat',
		pager: 'Stránkování výsledků',
		request: '/search',
		rows: (page: Page) => rowsOf(searchResultsGrid(page))
	},
	{
		name: 'kontakty',
		path: '/contacts?q=example.com',
		grouping: 'flat',
		pager: 'Stránkování kontaktů',
		request: '/contacts?',
		rows: contactRows
	}
] as const;

for (const list of LISTS) {
	test.describe(`Fokus při stránkování: ${list.name}`, () => {
		const pager = (page: Page) => page.getByRole('navigation', { name: list.pager });
		const button = (page: Page, name: string) =>
			pager(page).getByRole('button', { name, exact: true });

		/** Opens the list with three pages of it. */
		async function openList(page: Page): Promise<void> {
			await setPrefs(page, { locale: 'cs', readingPane: 'off', messageGrouping: list.grouping });
			await setMockFlags(page, { mailPageSize: 10 });
			if (list.name === 'kontakty') {
				await openContacts(page, 60);
			} else {
				await openApp(page, list.path);
			}
			await expect(pager(page)).toContainText('Strana 1 z 3');
			await expect(list.rows(page).first()).toBeVisible();
		}

		test('zůstane na tlačítku, celou dobu, i na další straně', async ({ page }) => {
			await sampleFocusEveryFrame(page);
			await openList(page);
			await button(page, 'Další →').focus();
			await expect(button(page, 'Další →')).toBeFocused();
			await watchFocusWithin(page, `nav[aria-label="${list.pager}"]`);

			await button(page, 'Další →').press('Enter');
			await expect(pager(page)).toContainText('Strana 2 z 3');
			await expect(page.locator('#live-region')).toContainText('Strana 2 z 3');
			await expect(button(page, 'Další →')).toBeFocused();

			// The last page disables the button, and the one before it takes focus.
			await button(page, 'Další →').press('Enter');
			await expect(pager(page)).toContainText('Strana 3 z 3');
			await expect(button(page, '← Předchozí')).toBeFocused();
			expect(await framesFocusWasOutside(page)).toEqual([]);
		});

		test('do seznamu se z tlačítka vstoupí na první řádek nové strany', async ({ page }) => {
			await openList(page);
			const target = list.rows(page).nth(6).locator('[data-cell-target][data-col="1"]');
			await target.focus();
			await expect(target).toBeFocused();

			await button(page, 'Další →').press('Enter');
			await expect(pager(page)).toContainText('Strana 2 z 3');

			await expect(list.rows(page).first().locator('[data-cell-target][tabindex="0"]')).toHaveCount(
				1
			);
			// The contacts scroll with the whole screen, where the pager with the
			// focus is what has to stay in view.
			await expect(
				list.name === 'kontakty' ? button(page, 'Další →') : list.rows(page).first()
			).toBeInViewport();
		});

		test('kdo mezitím přejde do starých řádků, skončí na prvním nových', async ({ page }) => {
			await openList(page);
			const answer = await holdNextFetch(page, list.request);
			await button(page, 'Poslední »').press('Enter');
			await answer.started();
			const target = list.rows(page).nth(2).locator('[data-cell-target][data-col="1"]');
			await target.focus();
			await expect(target).toBeFocused();

			await answer.release();

			await expect(pager(page)).toContainText('Strana 3 z 3');
			await expect(list.rows(page).first().locator('[data-cell-target]:focus')).toHaveCount(1);
		});

		test('netrpělivé stisky ji otočí jednou a ohlásí jednou', async ({ page }) => {
			await openList(page);
			const requests = await countFetches(page, list.request);
			const said = await recordAnnouncements(page);
			const entries = await page.evaluate(() => window.history.length);
			const answer = await holdNextFetch(page, list.request);
			const jump = pager(page).getByRole('spinbutton', { name: 'Přejít na stranu' });

			for (let press = 0; press < 3; press += 1) await button(page, 'Další →').press('Enter');
			await answer.started();
			await button(page, 'Další →').press('Enter');
			await jump.fill('2');
			await jump.press('Enter');
			await jump.press('Enter');
			await answer.release();

			await expect(pager(page)).toContainText('Strana 2 z 3');
			await expect.poll(async () => (await said()).join()).toContain('Strana 2 z 3');
			// Long enough for a second page or a second announcement to come.
			await page.waitForTimeout(300);
			expect((await said()).filter((text) => text.includes('Strana 2 z 3'))).toHaveLength(1);
			expect(await requests()).toBe(1);
			const added = (await page.evaluate(() => window.history.length)) - entries;
			expect(added).toBe(list.name === 'výsledky hledání' ? 1 : 0);
		});

		test('zůstane ve stránkování, když se seznam mezitím zkrátil', async ({ page }) => {
			await openList(page);
			await button(page, 'Další →').press('Enter');
			await expect(pager(page)).toContainText('Strana 2 z 3');
			await shortenTo(page, list.request, 2);

			// The third page is gone, so the second stays and is the last one now.
			await button(page, 'Další →').press('Enter');

			await expect(pager(page)).toContainText('Strana 2 z 2');
			await expect(button(page, '← Předchozí')).toBeFocused();
			await expect(list.rows(page).first()).toBeVisible();
		});

		test('po skoku číslem zůstane ve stránkování i z tlačítka, které zešedne', async ({ page }) => {
			await openList(page);
			const answer = await holdNextFetch(page, list.request);
			const jump = pager(page).getByRole('spinbutton', { name: 'Přejít na stranu' });
			await jump.fill('3');
			await jump.press('Enter');
			await answer.started();
			await button(page, 'Další →').focus();
			await expect(button(page, 'Další →')).toBeFocused();

			await answer.release();

			await expect(pager(page)).toContainText('Strana 3 z 3');
			await expect(button(page, '← Předchozí')).toBeFocused();
		});

		test('po skoku na stranu, která mezitím zmizela, sedí číslo i hlášení', async ({ page }) => {
			await openList(page);
			await button(page, 'Další →').press('Enter');
			await expect(pager(page)).toContainText('Strana 2 z 3');
			await shortenTo(page, list.request, 2);
			const said = await recordAnnouncements(page);
			const jump = pager(page).getByRole('spinbutton', { name: 'Přejít na stranu' });

			await jump.fill('3');
			await jump.press('Enter');

			await expect(pager(page)).toContainText('Strana 2 z 2');
			await expect(jump).toHaveValue('2');
			await expect(jump).toBeFocused();
			await expect.poll(async () => (await said()).join()).toContain('Strana 2 z 2');
			await page.waitForTimeout(200);
			expect((await said()).filter((text) => text.includes('Strana 2 z 2'))).toHaveLength(1);
		});

		test('strana, na kterou se vrátí ze stejného místa, se načte znovu', async ({ page }) => {
			await openList(page);
			await button(page, 'Poslední »').press('Enter');
			await expect(pager(page)).toContainText('Strana 3 z 3');
			await waitForFocus(button(page, '← Předchozí'));
			await button(page, '« První').press('Enter');
			await expect(pager(page)).toContainText('Strana 1 z 3');
			await waitForFocus(button(page, 'Další →'));
			await button(page, 'Poslední »').press('Enter');
			await expect(pager(page)).toContainText('Strana 3 z 3');
			await expect(button(page, '← Předchozí')).toBeFocused();
		});

		test('přejde na počet, když zbude jediná strana', async ({ page }) => {
			await openList(page);
			await shortenTo(page, list.request, 1);
			await button(page, 'Další →').press('Enter');
			await expect(pager(page)).toHaveCount(0);
			await expect(page.locator('p:focus')).toContainText(/\d+ (zpráv|kontakt)/);
		});
	});
}

for (const list of LISTS.filter(({ path }) => path.startsWith('/mail'))) {
	test.describe(`Stránkování složky: ${list.name}`, () => {
		const pager = (page: Page) => page.getByRole('navigation', { name: list.pager });
		const button = (page: Page, name: string) =>
			pager(page).getByRole('button', { name, exact: true });
		const subject = (page: Page, row: number) =>
			list.rows(page).nth(row).locator('a[href]').first();

		async function openFolder(page: Page, readingPane: 'off' | 'right'): Promise<void> {
			await setPrefs(page, { locale: 'cs', readingPane, messageGrouping: list.grouping });
			await setMockFlags(page, { mailPageSize: 10 });
			await openApp(page, list.path);
			await expect(pager(page)).toContainText('Strana 1 z');
			await expect(list.rows(page).first()).toBeVisible();
		}

		test('klik do textu zprávy během načítání drží fokus ve zprávě', async ({ page }) => {
			await openFolder(page, 'right');
			await subject(page, 1).click();
			await expect(bodyFrame(page)).toBeVisible();
			await waitForFocus(bodyFrame(page));
			const answer = await holdNextFetch(page, list.request);
			await button(page, 'Poslední »').press('Enter');
			await answer.started();
			await bodyFrame(page).click();
			await waitForFocus(bodyFrame(page));

			await answer.release();

			await expect(button(page, 'Poslední »')).toBeDisabled();
			await expect(bodyFrame(page)).toBeFocused();
		});

		test('po návratu na stranu s otevřenou zprávou vede Tab na její řádek', async ({ page }) => {
			// Low enough for the list to scroll.
			await page.setViewportSize({ width: 1280, height: 500 });
			await openFolder(page, 'right');
			await button(page, 'Další →').press('Enter');
			await expect(pager(page)).toContainText('Strana 2 z');
			await subject(page, 8).click();
			await waitForFocus(bodyFrame(page));
			const openId = await list.rows(page).nth(8).getAttribute('data-stable-id');

			await button(page, '← Předchozí').press('Enter');
			await expect(pager(page)).toContainText('Strana 1 z');
			const first = list.rows(page).first();
			await expect(first.locator('[data-cell-target][tabindex="0"]')).toHaveCount(1);
			// The list starts at its top, where the ninth row had scrolled it down.
			await expect(first).toBeInViewport();

			await button(page, 'Další →').press('Enter');
			await expect(pager(page)).toContainText('Strana 2 z');
			const open = list.rows(page).and(page.locator(`[data-stable-id="${openId}"]`));
			await expect(open.locator('[data-cell-target][tabindex="0"]')).toHaveCount(1);
			await expect(open).toBeInViewport();
		});

		test('synchronizace, po které je strana poslední, nechá fokus ve stránkování', async ({
			page
		}) => {
			await openFolder(page, 'off');
			await button(page, 'Další →').press('Enter');
			await expect(pager(page)).toContainText('Strana 2 z');
			await waitForFocus(button(page, 'Další →'));
			await shortenTo(page, list.request, 2);

			await pushSyncCompleted(page, 'INBOX');

			await expect(button(page, 'Další →')).toBeDisabled();
			await expect(button(page, '← Předchozí')).toBeFocused();
		});

		test('synchronizace nechá rozepsané číslo strany', async ({ page }) => {
			await openFolder(page, 'off');
			const jump = pager(page).getByRole('spinbutton', { name: 'Přejít na stranu' });
			await jump.fill('2');
			const requests = await countFetches(page, list.request);
			await pushSyncCompleted(page, 'INBOX');
			await expect.poll(requests).toBeGreaterThan(0);
			await page.waitForTimeout(200);
			await expect(jump).toHaveValue('2');
			await jump.press('Enter');
			await expect(pager(page)).toContainText('Strana 2 z');
		});

		test('fokus na počtu se vrátí na tlačítko, když přibude strana', async ({ page }) => {
			await openFolder(page, 'off');
			await shortenTo(page, list.request, 1);
			await button(page, 'Další →').press('Enter');
			await expect(page.locator('p:focus')).toContainText('zpráv');
			await shortenTo(page, list.request, 3);
			await pushSyncCompleted(page, 'INBOX');
			await expect(pager(page)).toContainText('Strana 1 z 3');
			await expect(button(page, 'Další →')).toBeFocused();
		});

		test('synchronizace, která složku vyprázdní, dá fokus hlášce', async ({ page }) => {
			await openFolder(page, 'off');
			await button(page, 'Další →').focus();
			await waitForFocus(button(page, 'Další →'));
			await shortenTo(page, list.request, 0);
			await pushSyncCompleted(page, 'INBOX');
			await expect(list.rows(page)).toHaveCount(0);
			await expect(page.locator('[data-list-state]')).toBeFocused();
		});

		test('strana, kterou přinese synchronizace, se ohlásí i bez první odpovědi', async ({
			page
		}) => {
			await openFolder(page, 'off');
			const answer = await holdNextFetch(page, list.request);
			await button(page, 'Další →').press('Enter');
			await answer.started();
			await pushSyncCompleted(page, 'INBOX');
			await expect(page.locator('#live-region')).toContainText('Strana 2 z');
			// Longer than a slow page takes to be called one.
			await page.waitForTimeout(800);
			await expect(pager(page)).toContainText('Strana 2 z');
			await answer.release();
		});

		test('kdo odejde do Kontaktů, neslyší tam stranu pošty', async ({ page }) => {
			await openFolder(page, 'off');
			const answer = await holdNextFetch(page, list.request);
			await button(page, 'Další →').press('Enter');
			await answer.started();
			const said = await recordAnnouncements(page);
			await page.keyboard.press('Control+2');
			await page.waitForURL('**/contacts');
			await expect(contactRows(page).first()).toBeVisible();
			await answer.release();
			await page.waitForTimeout(300);
			expect((await said()).filter((text) => text.includes('Strana 2'))).toEqual([]);
		});

		test('odchod do jiné složky a zpět během načítání ohlásí stranu jednou', async ({ page }) => {
			await openFolder(page, 'off');
			const answer = await holdNextFetch(page, list.request);
			await button(page, 'Další →').press('Enter');
			await answer.started();
			const folders = page.getByRole('region', { name: 'Podokno pošty' });
			await folders.locator('a[href$="/mail/1/ARCHIVE"]').click();
			await page.waitForURL('**/mail/1/ARCHIVE');
			await expect(list.rows(page).first()).toHaveAttribute('data-stable-id', /^arch-/);
			const said = await recordAnnouncements(page);
			await folders.locator('a[href$="/mail/1/INBOX"]').click();
			await page.waitForURL('**/mail/1/INBOX');
			await expect(pager(page)).toContainText('Strana 1 z');
			await answer.release();
			await expect.poll(async () => (await said()).join()).toContain('Strana 1 z');
			await page.waitForTimeout(300);
			expect((await said()).filter((text) => text.includes('Strana 1 z'))).toHaveLength(1);
			await expect(pager(page)).toContainText('Strana 1 z');
		});

		test('Delete na starém řádku během načítání nechá fokus v seznamu', async ({ page }) => {
			await sampleFocusEveryFrame(page);
			await openFolder(page, 'off');
			const answer = await holdNextFetch(page, list.request);
			await button(page, 'Další →').press('Enter');
			await answer.started();
			const row = list.rows(page).nth(3);
			const deleted = await row.getAttribute('data-stable-id');
			const cell = row.locator('[data-cell-target]:has(a[href])').first();
			await cell.focus();
			await waitForFocus(cell);
			await watchFocusWithin(page, '[role="grid"], [role="treegrid"]');
			await cell.press('Delete');
			await expect(page.getByText(/^(Zpráva smazána|Smazán)/).first()).toBeAttached();
			await page.waitForTimeout(200);
			expect(await framesFocusWasOutside(page)).toEqual([]);

			await answer.release();
			await expect(pager(page)).toContainText('Strana 2 z');
			await expect(page.locator(`[role="row"][data-stable-id="${deleted}"]`)).toHaveCount(0);
			await expect(list.rows(page).locator('[data-cell-target]:focus')).toHaveCount(1);
			expect(await framesFocusWasOutside(page)).toEqual([]);
		});
	});

	test(`označené zprávy s přechodem na další stranu skončí bez hlášky, že zmizely: ${list.name}`, async ({
		page
	}) => {
		await setPrefs(page, { locale: 'cs', readingPane: 'off', messageGrouping: list.grouping });
		await setMockFlags(page, { mailPageSize: 10 });
		await openApp(page, list.path);
		const ticked = list.rows(page).getByRole('checkbox', { checked: true });
		await page.getByRole('checkbox', { name: 'Vybrat vše' }).check();
		await expect(ticked).not.toHaveCount(0);

		await page
			.getByRole('navigation', { name: list.pager })
			.getByRole('button', { name: 'Další →' })
			.press('Enter');

		const said = page.locator('#live-region');
		await expect(said).toContainText('Strana 2 z');
		expect(await said.innerText()).not.toMatch(/vybran/);
		await expect(ticked).toHaveCount(0);
		await expect(page.getByRole('checkbox', { name: 'Vybrat vše' })).not.toBeChecked();
	});
}

test('pomalá strana řekne, že se načítá, a držený Enter jich neprolistuje víc', async ({
	page
}) => {
	await setPrefs(page, { locale: 'cs', readingPane: 'off', messageGrouping: 'flat' });
	await setMockFlags(page, { mailPageSize: 5 });
	await openApp(page, '/mail/1/INBOX');
	const pager = page.getByRole('navigation', { name: 'Stránkování zpráv' });
	const next = pager.getByRole('button', { name: 'Další →' });
	await expect(pager).toContainText('Strana 1 z 5');
	const answer = await holdNextFetch(page, '/messages/account/');
	await next.press('Enter');
	await answer.started();
	await expect(pager).toContainText('Načítám zprávy…');
	await expect(page.locator('#live-region')).toContainText('Načítám zprávy…');
	await expect(next).toBeFocused();
	await answer.release();
	await expect(pager).toContainText('Strana 2 z 5');

	await waitForFocus(next);
	await page.keyboard.down('Enter');
	await expect(pager).toContainText('Strana 3 z 5');
	for (let repeat = 0; repeat < 3; repeat += 1) await page.keyboard.down('Enter');
	await page.keyboard.up('Enter');
	await page.waitForTimeout(200);
	await expect(pager).toContainText('Strana 3 z 5');
});

test('strana, která se nenačte, dá fokus tlačítku pro nový pokus', async ({ page }) => {
	await setPrefs(page, { locale: 'cs', readingPane: 'off', messageGrouping: 'flat' });
	await setMockFlags(page, { mailPageSize: 10 });
	await openApp(page, '/mail/1/INBOX');
	const pager = page.getByRole('navigation', { name: 'Stránkování zpráv' });
	await expect(pager).toContainText('Strana 1 z 3');
	await page.evaluate(() => {
		const real = window.fetch;
		window.fetch = (...args) => {
			const url = String(args[0] instanceof Request ? args[0].url : args[0]);
			if (!url.includes('/messages/account/')) return real(...args);
			window.fetch = real;
			return Promise.reject(new TypeError('refused by the test'));
		};
	});

	await pager.getByRole('button', { name: 'Další →' }).press('Enter');
	const retry = page.getByRole('button', { name: 'Zkusit znovu' });
	await expect(retry).toBeFocused();
	await retry.press('Enter');
	await expect(pager).toContainText('Strana 2 z 3');
});

test('Zpět a Vpřed mezi stranami hledání ohlásí stranu a nechá fokus na tlačítku', async ({
	page
}) => {
	await setPrefs(page, { locale: 'cs' });
	await setMockFlags(page, { mailPageSize: 10 });
	await openApp(page, '/search/1?q=zpráva');
	const pager = page.getByRole('navigation', { name: 'Stránkování výsledků' });
	const next = pager.getByRole('button', { name: 'Další →' });
	await next.press('Enter');
	await expect(pager).toContainText('Strana 2 z 3');

	const said = await recordAnnouncements(page);
	await page.goBack();
	await expect(pager).toContainText('Strana 1 z 3');
	await expect.poll(said).toEqual(['Strana 1 z 3, 25 zpráv']);
	await expect(next).toBeFocused();
	await page.goForward();
	await expect(pager).toContainText('Strana 2 z 3');
	await expect.poll(said).toEqual(['Strana 1 z 3, 25 zpráv', 'Strana 2 z 3, 25 zpráv']);
});

test('po straně hledání, která mezitím zmizela, vede Zpět rovnou na stranu před ní', async ({
	page
}) => {
	await setPrefs(page, { locale: 'cs' });
	await setMockFlags(page, { mailPageSize: 10 });
	await openApp(page, '/search/1?q=zpráva');
	const pager = page.getByRole('navigation', { name: 'Stránkování výsledků' });
	const next = pager.getByRole('button', { name: 'Další →' });
	await next.press('Enter');
	await expect(pager).toContainText('Strana 2 z 3');
	await page.waitForURL(/page=1/);
	await shortenTo(page, '/search', 2);
	const requests = await countFetches(page, '/search');

	await next.press('Enter');
	await expect(pager).toContainText('Strana 2 z 2');
	await page.waitForURL(/page=1/);
	await expect(pager.getByRole('button', { name: '← Předchozí' })).toBeFocused();
	// The page past the end and the last one there is, and that one not again.
	await page.waitForTimeout(200);
	expect(await requests()).toBe(2);

	await page.goBack();
	await expect(pager).toContainText('Strana 1 z 2');
	await expect(page).not.toHaveURL(/page=/);
});

test('Zpět dřív, než se strana hledání načte, srovná číslo a dovolí ji znovu', async ({ page }) => {
	await setPrefs(page, { locale: 'cs' });
	await setMockFlags(page, { mailPageSize: 10 });
	await openApp(page, '/search/1?q=zpráva');
	const pager = page.getByRole('navigation', { name: 'Stránkování výsledků' });
	const jump = pager.getByRole('spinbutton', { name: 'Přejít na stranu' });
	await expect(pager).toContainText('Strana 1 z 3');
	const said = await recordAnnouncements(page);
	const answer = await holdNextFetch(page, '/search');
	await jump.fill('3');
	await jump.press('Enter');
	await answer.started();
	await page.goBack();
	await expect(jump).toHaveValue('1');
	await expect.poll(said).toEqual(['Strana 1 z 3, 25 zpráv']);
	await jump.fill('3');
	await jump.press('Enter');
	await expect(pager).toContainText('Strana 3 z 3');
	await answer.release();
	await expect.poll(said).toEqual(['Strana 1 z 3, 25 zpráv', 'Strana 3 z 3, 25 zpráv']);
});

test('číslo strany jde poslat znovu, i když se strana po Zpět teprve načítá', async ({ page }) => {
	await setPrefs(page, { locale: 'cs' });
	await setMockFlags(page, { mailPageSize: 10 });
	await openApp(page, '/search/1?q=zpráva');
	const pager = page.getByRole('navigation', { name: 'Stránkování výsledků' });
	const jump = pager.getByRole('spinbutton', { name: 'Přejít na stranu' });
	await expect(pager).toContainText('Strana 1 z 3');
	const third = await holdNextFetch(page, '/search');
	await jump.fill('3');
	await jump.press('Enter');
	await third.started();
	const first = await holdNextFetch(page, '/search');
	await page.goBack();
	await first.started();
	await jump.fill('3');
	await jump.press('Enter');
	await expect(pager).toContainText('Strana 3 z 3');
	await third.release();
	await first.release();
});

test('výsledky, které dorazí po odchodu z hledání, zpět do něj nevedou', async ({ page }) => {
	await setPrefs(page, { locale: 'cs' });
	await setMockFlags(page, { mailPageSize: 24 });
	await openApp(page, '/search/1?q=zpráva&page=1');
	const cell = rowsOf(searchResultsGrid(page)).first().locator('[data-cell-target][data-col="1"]');
	await cell.focus();
	await waitForFocus(cell);
	const answer = await holdNextFetch(page, '/search');
	await cell.press('Delete');
	await answer.started();
	await page.keyboard.press('Control+2');
	await page.waitForURL('**/contacts');
	await expect(contactRows(page).first()).toBeVisible();
	await answer.release();
	await page.waitForTimeout(300);
	await expect(page).toHaveURL(/\/contacts$/);
});

test('pomalá strana hledání řekne, že se načítá', async ({ page }) => {
	await setPrefs(page, { locale: 'cs' });
	await setMockFlags(page, { mailPageSize: 10 });
	await openApp(page, '/search/1?q=zpráva');
	const pager = page.getByRole('navigation', { name: 'Stránkování výsledků' });
	await expect(pager).toContainText('Strana 1 z 3');
	const answer = await holdNextFetch(page, '/search');
	await pager.getByRole('button', { name: 'Další →' }).press('Enter');
	await answer.started();
	await expect(pager).toContainText('Načítám zprávy…');
	await expect(page.locator('#live-region')).toContainText('Načítám zprávy…');
	await answer.release();
	await expect(pager).toContainText('Strana 2 z 3');
});

test('hledání, které selže, jde zopakovat tlačítkem i Enterem a dá fokus výsledku', async ({
	page
}) => {
	await setPrefs(page, { locale: 'cs' });
	await setMockFlags(page, { mailPageSize: 10 });
	await openApp(page, '/search/1?q=zpráva');
	const pager = page.getByRole('navigation', { name: 'Stránkování výsledků' });
	await expect(pager).toContainText('Strana 1 z 3');
	const alert = page.locator('#main-content').getByRole('alert');
	const retry = page.getByRole('button', { name: 'Zkusit znovu' });
	const requests = await countFetches(page, '/search');
	await refuseNext(page, '/search', 4);

	await pager.getByRole('button', { name: 'Další →' }).press('Enter');
	await expect(retry).toBeFocused();
	await expect(alert).toContainText('500');
	// Refused again: the button stays, with the focus.
	const second = await holdNextFetch(page, '/search');
	await retry.press('Enter');
	await second.started();
	await expect(alert).toHaveText('Hledám…');
	await retry.press('Enter');
	await second.release();
	await expect(alert).toContainText('500');
	await expect(retry).toBeFocused();
	// Enter searches from the first page, and once more when that is refused too.
	const box = page.locator('#search-input');
	for (let press = 0; press < 2; press += 1) {
		await box.press('Enter');
		await page.waitForTimeout(200);
		await expect(alert).toContainText('500');
	}
	await retry.press('Enter');

	await expect(pager).toContainText('Strana 1 z 3');
	await expect(
		rowsOf(searchResultsGrid(page)).first().locator('[data-cell-target][data-col="1"]')
	).toBeFocused();
	await expect(page.locator('#live-region')).toContainText('Strana 1 z 3');
	expect(await requests()).toBe(1);
});

test('Zpět po straně hledání, která se nenačetla, ohlásí stranu', async ({ page }) => {
	await setPrefs(page, { locale: 'cs' });
	await setMockFlags(page, { mailPageSize: 10 });
	await openApp(page, '/search/1?q=zpráva');
	const pager = page.getByRole('navigation', { name: 'Stránkování výsledků' });
	await expect(pager).toContainText('Strana 1 z 3');
	await refuseNext(page, '/search', 1);
	await pager.getByRole('button', { name: 'Další →' }).press('Enter');
	await expect(page.getByRole('button', { name: 'Zkusit znovu' })).toBeFocused();
	const said = await recordAnnouncements(page);
	await page.goBack();
	await expect(pager).toContainText('Strana 1 z 3');
	await expect.poll(said).toEqual(['Strana 1 z 3, 25 zpráv']);
});

test('strana hledání, po které nic nezbylo, dá fokus hlášce', async ({ page }) => {
	await setPrefs(page, { locale: 'cs' });
	await setMockFlags(page, { mailPageSize: 10 });
	await openApp(page, '/search/1?q=zpráva');
	const pager = page.getByRole('navigation', { name: 'Stránkování výsledků' });
	await expect(pager).toContainText('Strana 1 z 3');
	await shortenTo(page, '/search', 0);
	await pager.getByRole('button', { name: 'Další →' }).press('Enter');
	await expect(rowsOf(searchResultsGrid(page))).toHaveCount(0);
	await expect(page.getByRole('status').locator(':focus')).toContainText('Žádné');
});

test('adresa za koncem výsledků hledání ukáže poslední stranu', async ({ page }) => {
	await setPrefs(page, { locale: 'cs' });
	await setMockFlags(page, { mailPageSize: 10 });
	await openApp(page, '/search/1?q=zpráva&page=7');
	const pager = page.getByRole('navigation', { name: 'Stránkování výsledků' });
	await expect(pager).toContainText('Strana 3 z 3');
	await expect(rowsOf(searchResultsGrid(page))).toHaveCount(5);
	await page.waitForURL(/page=2/);
	// In place of the address that names no page: Back leaves the search.
	expect(await page.evaluate(() => window.history.length)).toBe(2);
});

test('smazání posledního výsledku na straně ukáže stranu před ní a dá fokus jejímu konci', async ({
	page
}) => {
	await sampleFocusEveryFrame(page);
	await setPrefs(page, { locale: 'cs' });
	await setMockFlags(page, { mailPageSize: 24 });
	await openApp(page, '/search/1?q=zpráva&page=1');
	const rows = rowsOf(searchResultsGrid(page));
	await expect(rows).toHaveCount(1);
	const cell = rows.first().locator('[data-cell-target][data-col="1"]');
	await cell.focus();
	await waitForFocus(cell);
	await watchFocusWithin(page, '[role="grid"]');
	await cell.press('Delete');
	await expect(rows).toHaveCount(24);
	await expect(rows.last().locator('[data-cell-target]:focus')).toHaveCount(1);
	// Straight there: a row on the way would be read first.
	await page.waitForTimeout(200);
	expect(await rowsFocusEntered(page)).toHaveLength(2);
	await expect(page).not.toHaveURL(/page=1/);
});

for (const [what, pageSize, path, pages] of [
	['jediného výsledku strany', 24, '/search/1?q=zpráva&page=1', 1],
	['výsledku', 10, '/search/1?q=zpráva', 0]
] as const) {
	test(`dotaz psaný hned po smazání ${what} zůstane v poli i s fokusem`, async ({ page }) => {
		await setPrefs(page, { locale: 'cs' });
		await setMockFlags(page, { mailPageSize: pageSize });
		await openApp(page, path);
		const cell = rowsOf(searchResultsGrid(page))
			.first()
			.locator('[data-cell-target][data-col="1"]');
		await cell.focus();
		await waitForFocus(cell);
		const said = await recordAnnouncements(page);
		const answer = await holdNextFetch(page, '/search');
		await cell.press('Delete');
		await answer.started();
		const box = page.locator('#search-input');
		await box.fill('nový');
		await waitForFocus(box);
		await answer.release();
		await expect(rowsOf(searchResultsGrid(page))).toHaveCount(pageSize);
		// Past the frame a restore waits for.
		await page.waitForTimeout(200);
		await expect(box).toHaveValue('nový');
		// The page is said when it is another one, not for the row that went.
		expect((await said()).filter((text) => text.includes('Strana'))).toHaveLength(pages);
		await expect(box).toBeFocused();
		// Another search is another matter: the box says what is searched for.
		await box.press('Enter');
		await page.waitForURL(/q=nov/);
		await page.goBack();
		await expect(box).toHaveValue('zpráva');
	});
}

test.describe('Strana kontaktů, která se nenačte', () => {
	const pager = (page: Page) => page.getByRole('navigation', { name: 'Stránkování kontaktů' });
	const retry = (page: Page) => page.getByRole('button', { name: 'Zkusit znovu' });

	/** Turns to the second page, which the server refuses `times` times. */
	async function failSecondPage(page: Page, times: number): Promise<void> {
		await setPrefs(page, { locale: 'cs' });
		await openContacts(page, 30);
		await expect(pager(page)).toContainText('Strana 1 z 2');
		await refuseNext(page, '/contacts?', times);
		await pager(page).getByRole('button', { name: 'Další →' }).press('Enter');
		await expect(retry(page)).toBeFocused();
	}

	test('dá fokus tlačítku pro nový pokus', async ({ page }) => {
		await failSecondPage(page, 2);
		const requests = await countFetches(page, '/contacts?');
		const second = await holdNextFetch(page, '/contacts?');
		await retry(page).press('Enter');
		await second.started();
		await expect(page.locator('#main-content').getByRole('alert')).toHaveText('Načítám…');
		// Already on its way.
		await retry(page).press('Enter');
		await second.release();
		// Answered, and refused again: the button works once more.
		await expect(page.locator('#main-content').getByRole('alert')).toContainText('500');
		expect(await requests()).toBe(1);
		await expect(retry(page)).toBeFocused();
		await retry(page).press('Enter');
		await expect(pager(page)).toContainText('Strana 2 z 2');
		await expect(contactRows(page).first().locator('[data-col="1"]')).toBeFocused();
		await expect(page.locator('#live-region')).toContainText('Strana 2 z 2');
	});

	test('nechá fokus v hledání tomu, kdo tam mezitím odešel', async ({ page }) => {
		await failSecondPage(page, 1);
		const answer = await holdNextFetch(page, '/contacts?');
		await retry(page).press('Enter');
		await answer.started();
		const box = page.locator('#contacts-sidebar-search');
		await box.fill('osoba');
		await waitForFocus(box);
		await answer.release();
		await expect(pager(page)).toContainText('Strana 2 z 2');
		await page.waitForTimeout(200);
		await expect(box).toBeFocused();
	});

	test('dá fokus nadpisu, když už žádný kontakt není', async ({ page }) => {
		await failSecondPage(page, 1);
		await shortenTo(page, '/contacts?', 0);
		await retry(page).press('Enter');
		await expect(retry(page)).toHaveCount(0);
		await expect(page.getByRole('heading', { level: 1 })).toBeFocused();
	});

	test('jde zopakovat i po novém hledání, když první pokus visí', async ({ page }) => {
		await failSecondPage(page, 1);
		const hung = await holdNextFetch(page, '/contacts?');
		await retry(page).press('Enter');
		await hung.started();
		await refuseNext(page, '/contacts?', 1);
		await page.locator('#contacts-sidebar-search').fill('osoba2');
		await page.keyboard.press('Enter');
		await expect(page.locator('#main-content').getByRole('alert')).toContainText('500');
		await retry(page).press('Enter');
		await expect(contactRows(page).first()).toBeVisible();
		await hung.release();
	});

	test('neohlásí stranu v poště tomu, kdo tam odejde', async ({ page }) => {
		await failSecondPage(page, 1);
		const answer = await holdNextFetch(page, '/contacts?');
		await retry(page).press('Enter');
		await answer.started();
		const said = await recordAnnouncements(page);
		await page.keyboard.press('Control+1');
		await page.waitForURL('**/mail/**');
		await answer.release();
		await page.waitForTimeout(300);
		expect((await said()).filter((text) => text.includes('Strana'))).toEqual([]);
	});
});

test('fokus, který je při mazání během načítání jinde, tam zůstane', async ({ page }) => {
	await setPrefs(page, { locale: 'cs', readingPane: 'off', messageGrouping: 'flat' });
	await setMockFlags(page, { mailPageSize: 10 });
	await openApp(page, '/mail/1/INBOX');
	const pager = page.getByRole('navigation', { name: 'Stránkování zpráv' });
	await expect(pager).toContainText('Strana 1 z 3');
	const page2 = await holdNextFetch(page, '/messages/account/');
	await pager.getByRole('button', { name: 'Další →' }).press('Enter');
	await page2.started();
	const cell = rowsOf(messageGrid(page)).nth(3).locator('[data-cell-target]:has(a[href])').first();
	await cell.focus();
	await waitForFocus(cell);
	const deletion = await holdNextFetch(page, '/messages/');
	await cell.press('Delete');
	await deletion.started();
	const box = page.locator('#search-input');
	await box.fill('nov');
	await waitForFocus(box);
	await deletion.release();
	await expect(page.getByText(/^Zpráva smazána/).first()).toBeAttached();
	await page.waitForTimeout(200);
	await expect(box).toBeFocused();
	await page2.release();
	await expect(pager).toContainText('Strana 2 z');
	await page.waitForTimeout(200);
	await expect(box).toBeFocused();
});

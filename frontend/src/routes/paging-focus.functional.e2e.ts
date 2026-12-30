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
				await openApp(page, '/contacts');
				// Its own list first: created before that loads, the contacts would be in it,
				// with a pager that the search then replaces.
				await expect(contactRows(page)).toHaveCount(1);
				await bulkCreateContacts(
					page,
					Array.from({ length: 60 }, (_, index) => ({
						name: 'Osoba',
						surname: String(index + 1).padStart(2, '0'),
						emails: [{ email: `osoba${index + 1}@example.com` }]
					}))
				);
				await page.locator('#contacts-sidebar-search').fill('example.com');
				await page.keyboard.press('Enter');
				await page.waitForURL('**/contacts?q=example.com');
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
			await expect(bodyFrame(page)).toBeVisible();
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

test('adresa za koncem výsledků hledání ukáže poslední stranu', async ({ page }) => {
	await setPrefs(page, { locale: 'cs' });
	await setMockFlags(page, { mailPageSize: 10 });
	await openApp(page, '/search/1?q=zpráva&page=7');
	const pager = page.getByRole('navigation', { name: 'Stránkování výsledků' });
	await expect(pager).toContainText('Strana 3 z 3');
	await expect(rowsOf(searchResultsGrid(page))).toHaveCount(5);
	await page.waitForURL(/page=2/);
});

test('smazání posledního výsledku na straně ukáže stranu před ní a dá fokus jejímu konci', async ({
	page
}) => {
	await setPrefs(page, { locale: 'cs' });
	await setMockFlags(page, { mailPageSize: 24 });
	await openApp(page, '/search/1?q=zpráva&page=1');
	const rows = rowsOf(searchResultsGrid(page));
	await expect(rows).toHaveCount(1);
	const cell = rows.first().locator('[data-cell-target][data-col="1"]');
	await cell.focus();
	await waitForFocus(cell);
	await cell.press('Delete');
	await expect(rows).toHaveCount(24);
	await expect(rows.last().locator('[data-cell-target]:focus')).toHaveCount(1);
	await expect(page).not.toHaveURL(/page=1/);
});

test('strana kontaktů, která se nenačte, dá fokus tlačítku pro nový pokus', async ({ page }) => {
	await setPrefs(page, { locale: 'cs' });
	await openApp(page, '/contacts');
	// Its own list first: created before that loads, the contacts would be in it,
	// with a pager that the search then replaces.
	await expect(contactRows(page)).toHaveCount(1);
	await bulkCreateContacts(
		page,
		Array.from({ length: 30 }, (_, index) => ({
			name: 'Osoba',
			surname: String(index + 1).padStart(2, '0'),
			emails: [{ email: `osoba${index + 1}@example.com` }]
		}))
	);
	await page.locator('#contacts-sidebar-search').fill('example.com');
	await page.keyboard.press('Enter');
	await page.waitForURL('**/contacts?q=example.com');
	const pager = page.getByRole('navigation', { name: 'Stránkování kontaktů' });
	await expect(pager).toContainText('Strana 1 z 2');
	const refuse = (times: number) =>
		page.evaluate((count) => {
			const real = window.fetch;
			let left = count;
			window.fetch = (...args) => {
				const url = String(args[0] instanceof Request ? args[0].url : args[0]);
				if (left === 0 || !url.includes('/contacts?')) return real(...args);
				left -= 1;
				return Promise.resolve(new Response(null, { status: 500 }));
			};
		}, times);
	await refuse(2);

	await pager.getByRole('button', { name: 'Další →' }).press('Enter');
	const retry = page.getByRole('button', { name: 'Zkusit znovu' });
	await expect(retry).toBeFocused();
	await retry.press('Enter');
	// Answered, and refused again: the button works once more.
	await expect(retry).not.toHaveAttribute('aria-disabled', 'true');
	await expect(retry).toBeFocused();
	await retry.press('Enter');
	await expect(pager).toContainText('Strana 2 z 2');
	await expect(contactRows(page).first().locator('[data-col="1"]')).toBeFocused();
	await expect(page.locator('#live-region')).toContainText('Strana 2 z 2');
});

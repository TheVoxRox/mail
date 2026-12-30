import { expect, test, type Page } from '@playwright/test';
import {
	bulkCreateContacts,
	conversationGrid,
	framesFocusWasOutside,
	holdNextFetch,
	messageGrid,
	openApp,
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
	});
}

for (const list of LISTS.filter(({ path }) => path.startsWith('/mail'))) {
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

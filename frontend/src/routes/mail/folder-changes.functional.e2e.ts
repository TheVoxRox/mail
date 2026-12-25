import { expect, test, type Page } from '@playwright/test';
import { openApp, setPrefs } from '../e2e-helpers';

/**
 * Creating, renaming and deleting the user's own folders (#973), from the menu
 * in the mail pane. The mock refuses what the backend refuses; whether a real
 * server carries the changes out is FolderManagementGreenMailIT's to show.
 */
const PROJECTS = encodeURIComponent('Projekty');
const SUBFOLDER = encodeURIComponent('Projekty/2024');

test.beforeEach(async ({ page }) => {
	await setPrefs(page, { locale: 'cs', readingPane: 'right' });
});

const pane = (page: Page) => page.getByRole('region', { name: 'Podokno pošty' });
const folders = (page: Page) => pane(page).getByRole('navigation', { name: 'Složky' });
const folderLink = (page: Page, name: string) =>
	folders(page).getByRole('link', { name, exact: true });
const menuButton = (page: Page) => pane(page).getByRole('button', { name: 'Akce se složkou' });

async function choose(page: Page, item: string): Promise<void> {
	await menuButton(page).press('Enter');
	const entry = page.getByRole('menuitem', { name: item, exact: true });
	await expect(entry).toBeVisible();
	await entry.press('Enter');
}

/** Holds the rename's answer back until the returned function is called. */
async function holdRename(page: Page): Promise<() => Promise<void>> {
	await page.evaluate(() => {
		const real = window.fetch;
		const gate = new Promise<void>((open) => {
			(window as unknown as { answerRename: () => void }).answerRename = open;
		});
		window.fetch = async (input, init) => {
			const url = input instanceof Request ? input.url : String(input);
			if (url.endsWith('/folders/rename')) await gate;
			return real(input, init);
		};
	});
	return () =>
		page.evaluate(() => (window as unknown as { answerRename: () => void }).answerRename());
}

test.describe('Zakládání, přejmenování a mazání složek', () => {
	test('nabídka stojí za složkami, před synchronizací, a otevře se celá v okně', async ({
		page
	}) => {
		await openApp(page, '/mail/1/INBOX');
		await folders(page).getByRole('link').last().press('Tab');
		await expect(menuButton(page)).toBeFocused();
		await page.keyboard.press('Tab');
		await expect(pane(page).getByRole('button', { name: 'Synchronizovat' })).toBeFocused();

		await menuButton(page).press('Enter');
		await expect(page.getByRole('menuitem').first()).toBeFocused();
		await expect(page.getByRole('menu', { name: 'Akce se složkou' })).toBeInViewport({ ratio: 1 });
	});

	test('akce podokna stojí pod vlastním nadpisem v seznamu, mimo navigaci složek', async ({
		page
	}) => {
		await openApp(page, '/mail/1/INBOX');
		await expect(folders(page).getByRole('heading', { name: 'Akce' })).toHaveCount(0);
		await expect(pane(page)).toMatchAriaSnapshot(`
			- heading "Akce" [level=3]
			- list:
			  - listitem:
			    - button "Akce se složkou"
			  - listitem:
			    - button "Synchronizovat"
		`);
	});

	test('nabídka v systémové složce jen zakládá, ve vlastní i přejmenuje a smaže', async ({
		page
	}) => {
		await openApp(page, '/mail/1/INBOX');
		await menuButton(page).press('Enter');
		await expect(page.getByRole('menu', { name: 'Akce se složkou' })).toMatchAriaSnapshot(`
			- menu "Akce se složkou":
			  - menuitem "Nová složka…"
			  - menuitem "Nová složka uvnitř složky Doručené…"
		`);
		await expect(page.getByRole('menuitem')).toHaveCount(2);
		await page.getByRole('menuitem').first().press('Escape');

		await openApp(page, `/mail/1/${PROJECTS}`);
		await menuButton(page).press('Enter');
		await expect(page.getByRole('menuitem')).toHaveText([
			'Nová složka…',
			'Nová složka uvnitř složky Projekty…',
			'Přejmenovat složku Projekty…',
			'Smazat složku Projekty…'
		]);
	});

	test('nová složka přibude v seznamu a fokus se vrátí na nabídku; název, který už je, řekne chybu u pole', async ({
		page
	}) => {
		await openApp(page, '/mail/1/INBOX');
		await choose(page, 'Nová složka…');

		const dialog = page.getByRole('dialog', { name: 'Nová složka' });
		const name = dialog.getByRole('textbox', { name: 'Název složky' });
		await expect(name).toBeFocused();

		await name.press('Enter');
		await expect(name).toHaveAccessibleDescription('Napište název složky.');

		await name.fill('projekty');
		await name.press('Enter');
		await expect(name).toHaveAccessibleDescription(/Složka s tímto názvem tu už je\./);
		await expect(name).toBeFocused();

		await name.fill('Faktury');
		await name.press('Enter');
		await expect(dialog).toHaveCount(0);
		await expect(folderLink(page, 'Faktury')).toBeVisible();
		await expect(menuButton(page)).toBeFocused();
		await expect(
			page.getByRole('region', { name: 'Oznámení' }).getByText('Složka Faktury je vytvořená.')
		).toBeVisible();
		await expect(page).toHaveURL(/\/mail\/1\/INBOX$/);
	});

	test('nová složka uvnitř otevřené složky je v jejím vnořeném seznamu', async ({ page }) => {
		await openApp(page, `/mail/1/${PROJECTS}`);
		await choose(page, 'Nová složka uvnitř složky Projekty…');
		const dialog = page.getByRole('dialog', { name: 'Nová složka' });
		await expect(dialog).toHaveAccessibleDescription('Vznikne uvnitř složky Projekty.');
		await dialog.getByRole('textbox', { name: 'Název složky' }).fill('2025');
		await dialog.getByRole('button', { name: 'Vytvořit' }).click();

		await expect(folders(page)).toMatchAriaSnapshot(`
			- navigation "Složky":
			  - list:
			    - listitem:
			      - link "Projekty"
			      - list:
			        - listitem:
			          - link "2024"
			        - listitem:
			          - link "2025"
		`);
	});

	test('přejmenování nabídne dosavadní název vybraný a otevře složku pod novým, i s podsložkou', async ({
		page
	}) => {
		await openApp(page, `/mail/1/${PROJECTS}`);
		await choose(page, 'Přejmenovat složku Projekty…');
		const name = page
			.getByRole('dialog', { name: 'Přejmenovat složku Projekty' })
			.getByRole('textbox', { name: 'Název složky' });
		await expect(name).toBeFocused();
		await expect(name).toHaveValue('Projekty');
		expect(
			await name.evaluate((el: HTMLInputElement) =>
				el.value.slice(el.selectionStart ?? 0, el.selectionEnd ?? 0)
			)
		).toBe('Projekty');

		await name.fill('Zakázky');
		await name.press('Enter');

		await page.waitForURL(`**/mail/1/${encodeURIComponent('Zakázky')}`);
		await expect(folderLink(page, 'Zakázky')).toHaveAttribute('aria-current', 'page');
		await expect(folderLink(page, 'Projekty')).toHaveCount(0);
		await expect(folderLink(page, '2024')).toHaveAttribute(
			'href',
			new RegExp(`${encodeURIComponent('Zakázky/2024')}$`)
		);
	});

	/*
	 * The dialog holds its own while the server works. It used to close on Escape,
	 * the refusal then had nowhere to appear, and no folder dialog opened again
	 * until the page was reloaded.
	 */
	test('Escape ani klik vedle nezavře dialog, dokud server pracuje; odmítnutí se ukáže u názvu', async ({
		page
	}) => {
		for (const leave of ['Escape', 'click'] as const) {
			await openApp(page, `/mail/1/${PROJECTS}`);
			const release = await holdRename(page);
			await choose(page, 'Přejmenovat složku Projekty…');
			const dialog = page.getByRole('dialog', { name: 'Přejmenovat složku Projekty' });
			const name = dialog.getByRole('textbox', { name: 'Název složky' });
			await name.fill('inbox');
			await name.press('Enter');
			await expect(dialog.getByRole('button', { name: 'Ukládám' })).toBeVisible();

			if (leave === 'Escape') await name.press('Escape');
			else await page.mouse.click(5, 5);
			// bits-ui acts on a click outside 10 ms later, and an answer that came in
			// between would let the dialog close with good reason.
			await page.waitForTimeout(100);
			await expect(dialog).toBeVisible();

			await release();
			await expect(name).toHaveAccessibleDescription(/Složka s tímto názvem tu už je\./);
			await expect(name).toBeFocused();

			// With the answer in, Escape leaves, and the next dialog opens.
			await name.press('Escape');
			await expect(dialog).toHaveCount(0);
			await choose(page, 'Nová složka…');
			await expect(page.getByRole('dialog', { name: 'Nová složka' })).toBeVisible();
		}
	});

	test('dlouhý název složky se v nabídce i v dialozích zalomí', async ({ page }) => {
		const long = 'x'.repeat(180);
		await openApp(page, `/mail/1/${SUBFOLDER}`);
		await choose(page, 'Přejmenovat složku 2024…');
		const name = page.getByRole('textbox', { name: 'Název složky' });
		await name.fill(long);
		await name.press('Enter');
		await page.waitForURL(`**${long}`);

		await menuButton(page).press('Enter');
		const menu = await page.getByRole('menu', { name: 'Akce se složkou' }).boundingBox();
		expect(menu?.width).toBeLessThanOrEqual(400);

		await page.getByRole('menuitem', { name: /^Smazat složku/ }).press('Enter');
		const heading = page.getByRole('dialog').getByRole('heading');
		await expect(heading).toBeVisible();
		expect(await heading.evaluate((el) => el.scrollWidth - el.clientWidth)).toBe(0);
	});

	test('po smazání složky nejvyšší úrovně se otevře doručená pošta a Zpět smazanou složku neukáže', async ({
		page
	}) => {
		const confirmDelete = async (folder: string) => {
			await choose(page, `Smazat složku ${folder}…`);
			await page.getByRole('dialog').getByRole('button', { name: 'Smazat složku' }).click();
			await expect(folderLink(page, folder)).toHaveCount(0);
		};
		await openApp(page, `/mail/1/${SUBFOLDER}`);
		await confirmDelete('2024');
		await folderLink(page, 'Odeslané').click();
		await page.waitForURL('**/mail/1/SENT');
		await folderLink(page, 'Projekty').click();
		await page.waitForURL(`**/mail/1/${PROJECTS}`);
		await confirmDelete('Projekty');
		await page.waitForURL('**/mail/1/INBOX');

		await page.goBack();
		await expect(page).toHaveURL(/\/mail\/1\/SENT$/);
	});

	test('složka s podsložkou se nesmaže; podsložka po potvrzení ano a otevře se nadřazená', async ({
		page
	}) => {
		await openApp(page, `/mail/1/${PROJECTS}`);
		await choose(page, 'Smazat složku Projekty…');
		await expect(
			page.getByRole('region', { name: 'Oznámení' }).getByText('Složka má podsložky.')
		).toBeVisible();
		await expect(page.getByRole('dialog')).toHaveCount(0);

		await openApp(page, `/mail/1/${SUBFOLDER}`);
		await choose(page, 'Smazat složku 2024…');
		const dialog = page.getByRole('dialog', { name: 'Smazat složku 2024' });
		await expect(dialog).toContainText('Tuto akci nelze vzít zpět.');
		await dialog.getByRole('button', { name: 'Zrušit' }).click();
		await expect(menuButton(page)).toBeFocused();
		await expect(folderLink(page, '2024')).toBeVisible();

		await choose(page, 'Smazat složku 2024…');
		await dialog.getByRole('button', { name: 'Smazat složku' }).click();
		await page.waitForURL(`**/mail/1/${PROJECTS}`);
		await expect(folderLink(page, '2024')).toHaveCount(0);
		await expect(
			page.getByRole('region', { name: 'Oznámení' }).getByText('Složka 2024 je smazaná.')
		).toBeVisible();
	});

	test('odmítnutí kvůli zprávám, které server nepřesunul, jmenuje složku a zmizí až s ní', async ({
		page
	}) => {
		await page.addInitScript(() => {
			const original = window.fetch.bind(window);
			let refused = false;
			window.fetch = async (input: RequestInfo | URL, init?: RequestInit) => {
				const url = input instanceof Request ? input.url : String(input);
				if (refused || !url.endsWith('/folders/delete')) return original(input, init);
				refused = true;
				return Response.json(
					{ status: 409, errorCode: 'FOLDER_HOLDS_REFUSED_MOVES', detail: 'Počet zpráv: 3.' },
					{ status: 409, headers: { 'Content-Type': 'application/problem+json' } }
				);
			};
		});
		await openApp(page, `/mail/1/${SUBFOLDER}`);
		const confirmDelete = async () => {
			await choose(page, 'Smazat složku 2024…');
			await page.getByRole('dialog').getByRole('button', { name: 'Smazat složku' }).click();
		};
		await confirmDelete();
		const notice = page
			.getByRole('region', { name: 'Oznámení' })
			.getByText('Složka 2024 nebyla smazána. Počet zpráv: 3.');
		await expect(notice).toBeVisible();
		// Every other toast is gone after five seconds.
		await page.waitForTimeout(5500);
		await expect(notice).toBeVisible();

		await confirmDelete();
		await expect(folderLink(page, '2024')).toHaveCount(0);
		await expect(notice).toHaveCount(0);
	});
});

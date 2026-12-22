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

test.describe('Zakládání, přejmenování a mazání složek', () => {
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
});

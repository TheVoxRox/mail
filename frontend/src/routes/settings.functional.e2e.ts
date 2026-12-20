import { expect, test, type Locator } from '@playwright/test';
import { openApp } from './e2e-helpers';

async function expectArrowDownOpensSelect(locator: Locator): Promise<void> {
	await locator.evaluate((element) => {
		const select = element as HTMLSelectElement & { __showPickerCalls?: number };
		select.__showPickerCalls = 0;
		select.showPicker = () => {
			select.__showPickerCalls = (select.__showPickerCalls ?? 0) + 1;
		};
	});
	await locator.focus();
	await locator.press('ArrowDown');
	await expect(locator).toBeFocused();
	await expect
		.poll(() =>
			locator.evaluate(
				(element) =>
					(element as HTMLSelectElement & { __showPickerCalls?: number }).__showPickerCalls ?? 0
			)
		)
		.toBe(1);
}

test.beforeEach(async ({ page }) => {
	await page.addInitScript(() => {
		window.localStorage.setItem('mail.locale', 'cs');
		window.localStorage.removeItem('mail.readingPane');
	});
});

test.describe('Settings – language', () => {
	test('přepnutí jazyka okamžitě změní UI a uloží volbu do localStorage', async ({ page }) => {
		await openApp(page, '/settings/language');

		await expect(page.getByRole('heading', { level: 1, name: 'Jazyk' })).toBeVisible();
		await expect(page.getByRole('heading', { level: 2, name: 'Jazyk aplikace' })).toBeVisible();

		const select = page.locator('#locale-select');
		await expect(select).toHaveValue('cs');
		await select.selectOption('en');

		await expect(page.getByRole('heading', { level: 1, name: 'Language' })).toBeVisible();
		await expect(
			page.getByRole('heading', { level: 2, name: 'Application language' })
		).toBeVisible();

		const stored = await page.evaluate(() => window.localStorage.getItem('mail.locale'));
		expect(stored).toBe('en');

		const htmlLang = await page.evaluate(() => document.documentElement.lang);
		expect(htmlLang).toBe('en');
	});

	test('rozbalovací seznam jazyka se otevře šipkou dolů', async ({ page }) => {
		await openApp(page, '/settings/language');

		await expectArrowDownOpensSelect(page.locator('#locale-select'));
	});
});

test.describe('Settings – appearance', () => {
	test('výchozí podokno čtení je skryté', async ({ page }) => {
		await openApp(page, '/settings/appearance');

		const select = page.locator('#reading-pane-select');
		await expect(select).toHaveValue('off');
		// Default se do localStorage nezapisuje: kdo si podokno nikdy nenastavil,
		// převezme případný nový default při upgradu (viz stores/persisted.ts).
		expect(await page.evaluate(() => window.localStorage.getItem('mail.readingPane'))).toBeNull();
	});

	/*
	 * The theme reaches what the webview paints itself as well — checkboxes,
	 * scrollbars, a select's list — through `color-scheme`. Without it they
	 * stayed light in the dark theme.
	 */
	test('motiv přepne i prvky, které kreslí webview sám', async ({ page }) => {
		await openApp(page, '/settings/appearance');
		const colorScheme = () =>
			page.evaluate(() => getComputedStyle(document.documentElement).colorScheme);
		const select = page.locator('#theme-select');

		await select.selectOption('dark');
		await expect.poll(colorScheme).toBe('dark');
		await select.selectOption('light');
		await expect.poll(colorScheme).toBe('light');
	});

	test('rozbalovací seznam motivu se otevře šipkou dolů', async ({ page }) => {
		await openApp(page, '/settings/appearance');

		await expectArrowDownOpensSelect(page.locator('#theme-select'));
	});

	test('rozbalovací seznam podokna čtení se otevře šipkou dolů', async ({ page }) => {
		await openApp(page, '/settings/appearance');

		await expectArrowDownOpensSelect(page.locator('#reading-pane-select'));
	});

	/*
	 * The tray itself cannot be driven from Playwright (it is a native Windows
	 * object). What is testable here — and what actually decides whether the
	 * close button surprises anyone — is that the preference exists, defaults to
	 * quitting, and persists under the key `#lib/tray.ts` reads.
	 */
	test('zavření okna má výchozí volbu aplikaci ukončit a volba se uloží', async ({ page }) => {
		await openApp(page, '/settings/appearance');

		const select = page.locator('#close-action-select');
		await expect(select).toHaveValue('quit');
		expect(await page.evaluate(() => window.localStorage.getItem('mail.closeAction'))).toBeNull();

		await select.selectOption('tray');
		expect(await page.evaluate(() => window.localStorage.getItem('mail.closeAction'))).toBe('tray');
		await expectArrowDownOpensSelect(select);
	});

	/*
	 * The notification itself is a native Windows toast, out of Playwright's
	 * reach like the tray. What is testable is that the preference defaults to
	 * on — the tray exists so that someone hears about new mail — and persists
	 * under the key `#lib/newMailNotifications.ts` reads.
	 */
	test('oznámení Windows o nové poště jsou ve výchozím stavu zapnutá a volba se uloží', async ({
		page
	}) => {
		await openApp(page, '/settings/appearance');

		const select = page.locator('#new-mail-notifications-select');
		await expect(select).toHaveValue('on');
		expect(
			await page.evaluate(() => window.localStorage.getItem('mail.newMailNotifications'))
		).toBeNull();

		await select.selectOption('off');
		expect(
			await page.evaluate(() => window.localStorage.getItem('mail.newMailNotifications'))
		).toBe('off');
		await expectArrowDownOpensSelect(select);
	});

	test('zobrazení obsahu zprávy je rozbalovací seznam a volba se uloží', async ({ page }) => {
		await openApp(page, '/settings/appearance');

		const select = page.locator('#message-body-select');
		await expect(select).toHaveValue('html');
		await select.selectOption('plain');

		expect(await page.evaluate(() => window.localStorage.getItem('mail.messageBodyView'))).toBe(
			'plain'
		);
		await expectArrowDownOpensSelect(select);
	});
});

test.describe('Settings – shortcuts', () => {
	test('zkratka je psaná písmem a velikostí textu vedle ní', async ({ page }) => {
		// Preflight gives <kbd> the monospace stack (Consolas on Windows), which
		// set every shortcut on this page apart from the rest of the interface.
		await openApp(page, '/settings/shortcuts');

		const row = page.getByRole('listitem').filter({ hasText: 'Nová zpráva' }).first();
		const typeface = (locator: Locator) =>
			locator.evaluate((element) => {
				const style = getComputedStyle(element);
				return { family: style.fontFamily, size: style.fontSize };
			});

		await expect(row.locator('kbd')).toHaveText('Ctrl+N');
		expect(await typeface(row.locator('kbd'))).toEqual(
			await typeface(row.getByText('Nová zpráva', { exact: true }))
		);
	});

	test('vložení souboru ze schránky jako přílohy je mezi zkratkami psaní zprávy', async ({
		page
	}) => {
		// The compose strip no longer reads its drop hint to a screen reader, so
		// this page is where Ctrl+V as an attachment is told.
		await openApp(page, '/settings/shortcuts');

		const row = page
			.getByRole('listitem')
			.filter({ hasText: 'Přiložit soubor zkopírovaný v Průzkumníkovi' });
		await expect(row.locator('kbd')).toHaveText('Ctrl+V');
		await expect(row).toContainText('Funguje při psaní nové zprávy.');
	});

	test('synchronizace na Ctrl+M je mezi zkratkami zpráv a platí i v textových polích', async ({
		page
	}) => {
		await openApp(page, '/settings/shortcuts');

		const row = page
			.getByRole('listitem')
			.filter({ hasText: 'Synchronizovat poštu aktivního účtu' });
		await expect(row.locator('kbd')).toHaveText('Ctrl+M');
		await expect(row).toContainText('Funguje kdekoli, i v textových polích.');
	});

	test('přidání přílohy zkratkou je mezi zkratkami psaní zprávy', async ({ page }) => {
		await openApp(page, '/settings/shortcuts');

		const row = page.getByRole('listitem').filter({ hasText: 'Přidat přílohu' });
		await expect(row.locator('kbd')).toHaveText('Ctrl+Shift+A');
		await expect(row).toContainText('Funguje při psaní nové zprávy.');
	});
});

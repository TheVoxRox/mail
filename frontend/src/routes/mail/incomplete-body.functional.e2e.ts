import { expect, test } from '@playwright/test';
import {
	bodyFrame,
	expectAnnouncedOnce,
	openApp,
	setMockFlags,
	setPrefs,
	waitForFocus
} from '../e2e-helpers';

const NOTICE =
	'Zpráva není zobrazená celá: její část se nepodařilo načíst, nebo je příliš velká či poškozená. Celou ji otevřete přímo u svého poskytovatele pošty.';

/*
 * A message whose body is not all of it: the backend left a part out as too
 * large or damaged. What is shown would pass for the whole message, so the
 * reader is told, in sight, in speech and on paper.
 */
test.beforeEach(async ({ page }) => {
	await setPrefs(page, { locale: 'cs', readingPane: 'right', messageBodyView: 'html' });
	await setMockFlags(page, { incompleteBody: true });
});

test('zpráva, které chybí část, to řekne nad textem i při otevření', async ({ page }) => {
	await openApp(page, '/mail/1/INBOX');
	await page
		.locator('[role="row"][data-stable-id="incomplete-message"] [data-col="2"]')
		.press('Enter');
	await page.waitForURL('**/mail/1/INBOX/incomplete-message');

	await expect(page.getByRole('region', { name: 'Text zprávy' }).getByText(NOTICE)).toBeVisible();
	await expect(bodyFrame(page).contentFrame().getByText('První část.')).toBeVisible();
	await expectAnnouncedOnce(page, 'Zpráva není zobrazená celá.');
	await waitForFocus(bodyFrame(page));

	await page.emulateMedia({ media: 'print' });
	await expect(page.getByText(NOTICE)).toBeVisible();
});

test('běžná zpráva nic takového neříká', async ({ page }) => {
	await openApp(page, '/mail/1/INBOX');
	await page.locator('[role="row"][data-stable-id="msg-02"] [data-col="2"]').press('Enter');

	// Focus and what is announced come in one step.
	await waitForFocus(bodyFrame(page));
	await expect(page.getByText(NOTICE)).toHaveCount(0);
	await expect(page.locator('#live-region').getByText('Zpráva není zobrazená celá.')).toHaveCount(
		0
	);
});

test('ve výtisku více zpráv to stojí u té, které část chybí', async ({ page }) => {
	await openApp(page, '/mail/1/INBOX');
	// The sheet stays for as long as the print dialog is open.
	await page.evaluate(() => {
		window.print = () => {};
	});
	for (const id of ['incomplete-message', 'msg-02'])
		await page.locator(`[role="row"][data-stable-id="${id}"] input[type="checkbox"]`).check();
	await page.getByRole('button', { name: 'Vytisknout vybrané' }).click();

	const articles = page.locator('[data-print="selection"] article');
	await expect(articles).toHaveCount(2);
	await expect(articles.filter({ hasText: NOTICE })).toHaveCount(1);
	await expect(articles.filter({ hasText: NOTICE })).toContainText('Obří výpis');
	await page.emulateMedia({ media: 'print' });
	await expect(articles.getByText(NOTICE)).toBeVisible();
});

test('koncept, kterému chybí část, se k úpravě neotevře', async ({ page }) => {
	await openApp(page, '/mail/1/DRAFTS');
	await page.getByText('Obří koncept').click();
	await page.waitForURL('**/compose?draft=draft-incomplete');

	await expect(
		page.getByRole('heading', { level: 1, name: 'Koncept nejde upravit' })
	).toBeFocused();
	await expect(
		page.getByText(
			'Aplikace umí zobrazit jen část tohoto konceptu, zbytek se nepodařilo načíst, nebo je příliš velký či poškozený. K úpravě ho neotevře, protože uložení by chybějící část ze serveru smazalo. Koncept zůstává na serveru beze změny. Dokončete ho v programu, ve kterém vznikl.'
		)
	).toBeVisible();
	// The explanation of a draft shown not at all says the opposite.
	await expect(page.getByText('aplikace zobrazit neumí')).toHaveCount(0);
	await expect(page.getByRole('textbox', { name: 'Text zprávy' })).toHaveCount(0);
	await expect(page.getByRole('button', { name: 'Uložit koncept' })).toHaveCount(0);
});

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
	'Zpráva není zobrazená celá: její část je příliš velká nebo poškozená. Celou ji otevřete přímo u svého poskytovatele pošty.';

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
	await openApp(page, '/mail/1/INBOX/msg-02');

	await expect(bodyFrame(page)).toBeVisible();
	await expect(page.getByText(NOTICE)).toHaveCount(0);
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
			'Aplikace umí zobrazit jen jeho část, zbytek je příliš velký nebo poškozený. Upravte ho v programu, ve kterém vznikl.'
		)
	).toBeVisible();
	await expect(page.getByRole('textbox', { name: 'Text zprávy' })).toHaveCount(0);
	await expect(page.getByRole('button', { name: 'Uložit koncept' })).toHaveCount(0);
});

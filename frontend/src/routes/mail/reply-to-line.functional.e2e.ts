import { expect, test } from '@playwright/test';
import { openApp, setPrefs } from '../e2e-helpers';

/*
 * The sender chooses where a reply goes, and the composer puts focus in the
 * text, past the address. So the header names that address, and only when it is
 * not the sender's. In the fixture msg-07 asks for its replies elsewhere and
 * msg-02 does not.
 */

function messageUrl(stableId: string): string {
	return `/mail/1/INBOX/${stableId}`;
}

test.describe('Řádek „Odpověď na:“', () => {
	test('zpráva s jinou adresou pro odpověď ji řekne hned za odesílatelem, a odpověď na ni jde', async ({
		page
	}) => {
		await setPrefs(page, { locale: 'cs', readingPane: 'off' });
		await openApp(page, messageUrl('msg-07'));

		const line = page.getByText('Odpověď na: zakaznik@example.com');
		await expect(line).toBeVisible();
		// In reading order it is the line after the sender's.
		await expect(
			page.locator('p', { hasText: 'Od:' }).locator('xpath=following-sibling::p[1]')
		).toHaveText(/Odpověď na:\s*zakaznik@example\.com/);

		await page.getByRole('toolbar').getByRole('button', { name: 'Odpovědět', exact: true }).click();
		await page.waitForURL('**/compose**');
		await expect(page.getByText('zakaznik@example.com')).toBeVisible();
	});

	test('zpráva, na kterou se odpovídá odesílateli, řádek nemá', async ({ page }) => {
		await setPrefs(page, { locale: 'cs', readingPane: 'off' });
		await openApp(page, messageUrl('msg-02'));

		// The header is up before the absence is asserted, so the check is not
		// passed by a page that has not rendered yet.
		await expect(page.getByText('Datum:')).toBeVisible();
		await expect(page.getByText('Odpověď na:')).toHaveCount(0);
	});

	test('in English the line is English', async ({ page }) => {
		await setPrefs(page, { locale: 'en', readingPane: 'off' });
		await openApp(page, messageUrl('msg-07'));

		await expect(page.getByText('Reply to: zakaznik@example.com')).toBeVisible();
	});
});

import { expect, test } from '@playwright/test';
import { openApp, setPrefs } from '../e2e-helpers';

/*
 * A signed message says so in its header, and says that the app does not check
 * the signature: it verifies none, so the sentence must not read as a vouch for
 * the sender. The signature itself is not an attachment (the backend leaves it
 * out), which the fixture mirrors: msg-01 is S/MIME-signed and lists only its
 * PDF; msg-02 is neither signed nor encrypted.
 */

function messageUrl(stableId: string): string {
	return `/mail/1/INBOX/${stableId}`;
}

test.describe('Podepsaná zpráva', () => {
	test('hlavička podepsané zprávy řekne, že je podepsaná a že podpis neověřujeme', async ({
		page
	}) => {
		await setPrefs(page, { locale: 'cs', readingPane: 'off' });
		await openApp(page, messageUrl('msg-01'));

		await expect(
			page.getByText('Zpráva je elektronicky podepsaná (S/MIME). Aplikace podpis neověřuje.')
		).toBeVisible();
		await expect(page.getByRole('list', { name: 'Přílohy' }).getByRole('listitem')).toHaveCount(1);
	});

	test('nepodepsaná zpráva o podpisu nic neříká', async ({ page }) => {
		await setPrefs(page, { locale: 'cs', readingPane: 'off' });
		await openApp(page, messageUrl('msg-02'));

		// The header is up before the absence is asserted, so the check is not
		// passed by a page that has not rendered yet.
		await expect(page.getByText('Datum:')).toBeVisible();
		await expect(page.getByText(/elektronicky podepsaná/)).toHaveCount(0);
	});

	test('in English the sentence is English', async ({ page }) => {
		await setPrefs(page, { locale: 'en', readingPane: 'off' });
		await openApp(page, messageUrl('msg-01'));

		await expect(
			page.getByText(
				'This message is digitally signed (S/MIME). The app does not verify the signature.'
			)
		).toBeVisible();
	});
});

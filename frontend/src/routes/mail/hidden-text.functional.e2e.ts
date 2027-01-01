import { expect, test } from '@playwright/test';
import { browseTextOf, openApp, setPrefs, waitForFocus } from '../e2e-helpers.js';

/*
 * Text for a screen reader only stands beside the visible text, and the markup
 * drops the space between them. Browse mode then reads the two as one word.
 */
test.describe('Skrytý text vedle viditelného', () => {
	test('nadpis složky a nepřečtená zpráva mají mezi texty mezeru', async ({ page }) => {
		await setPrefs(page, { locale: 'cs' });
		await openApp(page, '/mail/1/INBOX');

		await expect
			.poll(() => browseTextOf(page.getByRole('heading', { level: 1 })))
			.toBe('Doručené 3 nepřečtené');
		expect(
			await browseTextOf(page.getByRole('link', { name: 'Projektové podklady' }).first())
		).toBe('Nepřečtená. Projektové podklady');
	});

	test('konverzace má mezeru před počtem zpráv, odkaz do nového okna před poznámkou', async ({
		page
	}) => {
		await setPrefs(page, { locale: 'cs', messageGrouping: 'grouped' });
		await openApp(page, '/mail/1/ARCHIVE');
		const conversation = page.locator('[role="row"][data-stable-id="arch-03"] a').first();
		await expect(conversation).toBeVisible();
		expect(await browseTextOf(conversation)).toMatch(/\S konverzace, 3 zprávy\.$/);

		await openApp(page, '/settings/feedback');
		const link = page.getByRole('link', { name: '(otevírá se v novém okně)' }).first();
		await expect(link).toBeVisible();
		expect(await browseTextOf(link)).toMatch(/\S \(otevírá se v novém okně\)$/);
	});
});

test('Home vede ze zprávy v konverzaci na její políčko, šipka vlevo na konverzaci', async ({
	page
}) => {
	// What the list of shortcuts in the settings says.
	await setPrefs(page, { locale: 'cs', messageGrouping: 'grouped' });
	await openApp(page, '/mail/1/ARCHIVE');
	const row = page.locator('[role="row"][data-stable-id="arch-03"]').first();
	const subject = row.locator('[data-cell-target][data-col="3"]');
	await subject.press('ArrowRight');
	await expect(row).toHaveAttribute('aria-expanded', 'true');

	const member = page.locator('[role="row"][aria-level="2"]').first();
	const counterpart = member.locator('[data-cell-target][data-col="4"]');
	await counterpart.press('Home');
	await waitForFocus(member.getByRole('checkbox'));

	await counterpart.press('ArrowLeft');
	await waitForFocus(subject);
});

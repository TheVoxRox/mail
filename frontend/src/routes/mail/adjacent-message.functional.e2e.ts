import { expect, test, type Page } from '@playwright/test';
import {
	bodyFrame,
	expectAnnouncedOnce,
	openApp,
	rowsOf,
	setMockFlags,
	setPrefs,
	waitForFocus
} from '../e2e-helpers';

/*
 * Ctrl+. and Ctrl+, in an open message (lib/mail/adjacentMessage.ts). The keys
 * go out with the reading cursor in the body frame, which relays them: that is
 * where a reader is when they want the next message.
 */

const messageRow = (page: Page, stableId: string) =>
	page.locator(`[role="row"][data-stable-id="${stableId}"]`);

async function openFromList(page: Page, path: string, stableId: string): Promise<void> {
	await openApp(page, path);
	await messageRow(page, stableId).press('Enter');
	await expectReading(page, stableId);
}

/** The message is open and the reading cursor is in its body. */
async function expectReading(page: Page, stableId: string): Promise<void> {
	await page.waitForURL(`**/${stableId}`);
	const frame = bodyFrame(page);
	await expect(frame).toBeVisible();
	await waitForFocus(frame);
}

/** Records the tag of every element of the app that takes focus from now on. */
async function recordFocusedTags(page: Page): Promise<() => Promise<string[]>> {
	await page.evaluate(() => {
		const tags: string[] = [];
		(window as { __focusedTags?: string[] }).__focusedTags = tags;
		document.addEventListener('focusin', (event) => tags.push((event.target as Element).tagName));
	});
	return () => page.evaluate(() => (window as { __focusedTags?: string[] }).__focusedTags ?? []);
}

test.describe('Další a předchozí zpráva', () => {
	test('Ctrl+. a Ctrl+, přejdou na sousední zprávu a řeknou její předmět', async ({ page }) => {
		await setPrefs(page, { locale: 'cs', readingPane: 'right' });
		// Two messages already read: marking one read drops it from the cache, and
		// the way back below has to go through the cache.
		await openFromList(page, '/mail/1/INBOX', 'msg-04');
		const focusedTags = await recordFocusedTags(page);

		await page.keyboard.press('Control+.');
		await expectReading(page, 'msg-05');
		await expectAnnouncedOnce(page, 'Testovací zpráva 5');

		// A cached message used to keep the frame, and focus in it never moved.
		await page.keyboard.press('Control+,');
		await expectReading(page, 'msg-04');
		await expectAnnouncedOnce(page, 'Testovací zpráva 4');

		// Straight from body to body. A stop on the folder's heading or on <main>
		// is one a screen reader would read out first.
		expect(await focusedTags()).toEqual(['IFRAME', 'IFRAME']);
	});

	test('podržené Ctrl+. v těle zprávy přejde o jednu zprávu, ne celou složkou', async ({
		page
	}) => {
		await setPrefs(page, { locale: 'cs', readingPane: 'right' });
		await openFromList(page, '/mail/1/INBOX', 'msg-04');

		const opened: (string | undefined)[] = [];
		page.on('framenavigated', (frame) => {
			if (frame === page.mainFrame()) opened.push(frame.url().split('/').pop());
		});

		// A second `down` without an `up` is what a held key sends: a repeat.
		await page.keyboard.down('Control');
		await page.keyboard.down('.');
		await expectReading(page, 'msg-05');
		for (let i = 0; i < 5; i += 1) {
			await page.keyboard.down('.');
			await page.waitForTimeout(60);
		}
		await page.keyboard.up('.');
		await page.keyboard.up('Control');

		// Every message opened on the way counts: each one is marked read.
		await page.keyboard.press('Control+.');
		await expectReading(page, 'msg-06');
		expect(opened).toEqual(['msg-05', 'msg-06']);
	});

	test('seznam vedle zprávy drží krok, takže se do něj Tab vrátí na otevřenou', async ({
		page
	}) => {
		await setPrefs(page, { locale: 'cs', readingPane: 'right' });
		await openFromList(page, '/mail/1/INBOX', 'msg-01');

		await page.keyboard.press('Control+.');
		await expectReading(page, 'msg-02');

		await expect(
			messageRow(page, 'msg-02').locator('[data-cell-target][tabindex="0"]')
		).toHaveCount(1);
		await expect(
			messageRow(page, 'msg-01').locator('[data-cell-target][tabindex="0"]')
		).toHaveCount(0);
	});

	test('na kraji seznamu to řekne a zpráva zůstane otevřená', async ({ page }) => {
		await setPrefs(page, { locale: 'cs', readingPane: 'right' });
		await openFromList(page, '/mail/1/INBOX', 'msg-01');

		await page.keyboard.press('Control+,');

		await expectAnnouncedOnce(page, 'Předchozí zpráva v seznamu není.');
		await expectReading(page, 'msg-01');
	});

	test('bez podokna čtení přejde přes hranici strany a Escape vrátí na řádek', async ({ page }) => {
		await setPrefs(page, { locale: 'cs', readingPane: 'off' });
		await setMockFlags(page, { mailPageSize: 10 });
		await openFromList(page, '/mail/1/INBOX', 'msg-10');

		await page.keyboard.press('Control+.');
		await expectReading(page, 'msg-11');

		await page.keyboard.press('Escape');
		await expect(messageRow(page, 'msg-11').locator('[data-cell-target]:focus')).toHaveCount(1);
		await expect(page.getByRole('navigation', { name: 'Stránkování zpráv' })).toContainText(
			'Strana 2 z 3'
		);
	});

	test('rozbaleným vláknem projde zprávu po zprávě i bez podokna čtení', async ({ page }) => {
		await setPrefs(page, { locale: 'cs', readingPane: 'off', messageGrouping: 'grouped' });
		await openApp(page, '/mail/1/ARCHIVE');
		await page.locator('[data-expand-toggle]').click();
		const members = rowsOf(page).and(page.locator('[data-row-kind="member"]'));
		await expect(members).toHaveCount(3);
		await members.first().press('Enter');
		await expectReading(page, 'arch-01');

		await page.keyboard.press('Control+.');
		await expectReading(page, 'arch-02');
		await page.keyboard.press('Control+.');
		await expectReading(page, 'arch-03');
		await page.keyboard.press('Control+.');
		await expectAnnouncedOnce(page, 'Další zpráva v seznamu není.');
	});

	test('když se zpráva nenačte, fokus nezůstane viset na dokumentu', async ({ page }) => {
		await setPrefs(page, { locale: 'cs', readingPane: 'right' });
		await openFromList(page, '/mail/1/INBOX', 'msg-01');
		await page.evaluate(() => {
			const original = window.fetch;
			window.fetch = (...args) => {
				const url = String(args[0] instanceof Request ? args[0].url : args[0]);
				return url.includes('msg-02')
					? Promise.reject(new TypeError('offline'))
					: original(...args);
			};
		});

		await page.keyboard.press('Control+.');

		await page.waitForURL('**/msg-02');
		await expect(page.getByRole('alert').first()).toBeVisible();
		await waitForFocus(page.getByRole('heading', { level: 1 }));
	});
});

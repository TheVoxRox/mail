import { expect, test, type Locator } from '@playwright/test';
import { bodyFrame, openApp, setPrefs, waitForFocus } from '../e2e-helpers';

/*
 * Screen-reader guidance into an opened message (MessageContent.svelte):
 * opening a message moves focus to the start of the body — the iframe for an
 * HTML message, the text container for plain text — so the reading cursor
 * lands on the text instead of the top of the page (the Outlook model; Esc
 * already restores focus to the list row). The body is additionally wrapped
 * in a named region with a visually hidden heading ("Text zprávy") so it
 * stays reachable via the landmark (D) and heading (H) quick keys.
 */

test.beforeEach(async ({ page }) => {
	await setPrefs(page, { locale: 'cs', readingPane: 'off' });
});

test.describe('Fokus na tělo otevřené zprávy', () => {
	test('dvojklik na HTML zprávu přesune fokus na iframe s tělem', async ({ page }) => {
		await openApp(page, '/mail/1/INBOX');

		// A click anywhere on the row is a deliberate open (the web-mail model),
		// so the reading cursor lands in the body just like it does on Enter.
		await page.locator('[role="row"][data-stable-id="msg-01"]').click();
		await page.waitForURL('**/mail/1/INBOX/msg-01');

		const frame = bodyFrame(page);
		await expect(frame).toBeVisible();
		await waitForFocus(frame);

		// Landmark + hidden heading: in off mode the subject is <h1>, the body <h2>.
		const region = page.getByRole('region', { name: 'Text zprávy' });
		await expect(region).toBeVisible();
		await expect(region.getByRole('heading', { name: 'Text zprávy', level: 2 })).toHaveCount(1);
	});

	test('plain-text zobrazení fokusuje textový kontejner', async ({ page }) => {
		await setPrefs(page, { messageBodyView: 'plain' });
		await openApp(page, '/mail/1/INBOX/msg-01');

		const region = page.getByRole('region', { name: 'Text zprávy' });
		await expect(region).toContainText('Projektové podklady');
		await expect(region.locator('div[tabindex="-1"]')).toBeFocused();
	});

	test('ve split režimu přesune Enter na řádku fokus do čtecího podokna', async ({ page }) => {
		await setPrefs(page, { readingPane: 'right' });
		await openApp(page, '/mail/1/INBOX');

		const row = page.locator('[role="row"][data-stable-id="msg-01"]');
		await expect(row).toBeVisible();
		await row.press('Enter');
		await page.waitForURL('**/mail/1/INBOX/msg-01');

		const frame = bodyFrame(page);
		await waitForFocus(frame);

		// In split mode the subject is <h2>, so the body heading is <h3>.
		const region = page.getByRole('region', { name: 'Text zprávy' });
		await expect(region.getByRole('heading', { name: 'Text zprávy', level: 3 })).toHaveCount(1);
	});
});

/*
 * The ring around the frame (focusRingFrame). The sweep in a11y.e2e.ts measures
 * its contrast in both themes; here is when it comes and goes. msg-02 has no
 * link, so nothing inside the frame can show the focus in its place.
 */
test.describe('Prstenec kolem těla zprávy ukazuje fokus', () => {
	const expectRing = (frame: Locator) => expect(frame).toHaveCSS('outline-style', 'solid');
	const expectNoRing = (frame: Locator) => expect(frame).toHaveCSS('outline-style', 'none');

	test('ukáže se při otevření z klávesnice a Escape vrátí fokus na řádek', async ({ page }) => {
		await setPrefs(page, { readingPane: 'right' });
		await openApp(page, '/mail/1/INBOX');
		const row = page.locator('[role="row"][data-stable-id="msg-02"]');
		await row.press('Enter');
		await page.waitForURL('**/mail/1/INBOX/msg-02');

		const frame = bodyFrame(page);
		await waitForFocus(frame);
		await expectRing(frame);

		await page.keyboard.press('Escape');
		await expect.poll(() => row.evaluate((el) => el.contains(document.activeElement))).toBe(true);
	});

	test('drží se fokusu při paletě, načtení obrázků a kliknutí', async ({ page }) => {
		await openApp(page, '/mail/1/INBOX/msg-02');
		const frame = bodyFrame(page);
		await waitForFocus(frame);
		await expectRing(frame);

		// Relayed from inside the frame, as every shortcut is.
		await page.keyboard.press('Control+k');
		await expect(page.getByRole('dialog')).toBeVisible();
		await expectNoRing(frame);
		await page.keyboard.press('Escape');
		await expect(page.getByRole('dialog')).toHaveCount(0);
		await expectRing(frame);

		const load = page.getByRole('button', { name: 'Načíst obrázky', exact: true });
		await load.focus();
		await expectNoRing(frame);
		await load.click();
		await waitForFocus(frame);
		await expectRing(frame);

		await page.getByRole('heading', { level: 1 }).click();
		await expectNoRing(frame);
		await frame.contentFrame().locator('p').click();
		await expectRing(frame);
	});

	/*
	 * The body is the last stop of the page, so Tab leaves the page from it and
	 * Shift+Tab over the start of the page lands in it. No event reaches the page
	 * in either case; the frame reports the move. On msg-01, whose body has links:
	 * an engine that runs the frame in a process of its own, as Edge does, steps
	 * over a body with nothing to focus in it.
	 */
	test('drží se fokusu při Tabu, i když jde ven ze stránky a zpět', async ({ page }) => {
		// Chromium has a stop or two of its own outside the page, and the links
		// are stops as well, so each way presses until it arrives.
		const pressUntil = (key: string, arrived: () => Promise<boolean>) =>
			expect
				.poll(
					async () => {
						await page.keyboard.press(key);
						return arrived();
					},
					{ intervals: [100] }
				)
				.toBe(true);
		const pageHasFocus = () => page.evaluate(() => document.hasFocus());

		await openApp(page, '/mail/1/INBOX/msg-01');
		const frame = bodyFrame(page);
		const inBody = () => frame.evaluate((el) => el === document.activeElement);
		await waitForFocus(frame);
		await expectRing(frame);
		await pressUntil('Shift+Tab', async () => !(await inBody()));
		await expectNoRing(frame);
		await page.keyboard.press('Tab');
		await waitForFocus(frame);
		await expectRing(frame);

		await pressUntil('Tab', async () => !(await pageHasFocus()));
		await expectNoRing(frame);
		await pressUntil('Tab', pageHasFocus);
		await pressUntil('Shift+Tab', inBody);
		await expectRing(frame);
	});

	/*
	 * Edge stepped over a body with nothing in it to focus, so Tab did not come
	 * back to one without a link. The engine of this suite does come back; run in
	 * Edge (`channel: 'msedge'`), this failed before the frame made itself a stop.
	 */
	test('Tab se vrátí i do těla bez odkazu, a to je jen jedna zastávka', async ({ page }) => {
		await openApp(page, '/mail/1/INBOX/msg-02');
		const frame = bodyFrame(page);
		await waitForFocus(frame);
		const stop = frame.contentFrame().locator('body[tabindex]');
		await expect(stop).toHaveCount(0);

		await page.keyboard.press('Shift+Tab');
		await expectNoRing(frame);
		await expect(stop).toHaveCount(1);
		await page.keyboard.press('Tab');
		await waitForFocus(frame);
		await expectRing(frame);
		await expect(stop).toHaveCount(0);

		await page.keyboard.press('Shift+Tab');
		await expectNoRing(frame);
	});

	/*
	 * Edge at times loses the focus given to the frame while its document was
	 * loading: the element stays active and the keys go nowhere. The document says
	 * so once it has loaded. The engine of this suite does not lose it, so the
	 * report is sent here by hand; what it brings about is the same.
	 */
	test('tělo, které po načtení fokus nemá, ho dostane znovu, a jen když ho má mít', async ({
		page
	}) => {
		await openApp(page, '/mail/1/INBOX/msg-02');
		const frame = bodyFrame(page);
		await waitForFocus(frame);
		await frame.evaluate((el) => {
			for (const type of ['blur', 'focus'])
				el.addEventListener(type, () => {
					el.dataset.moves = `${el.dataset.moves ?? ''}${type} `;
				});
		});
		const reportLost = () =>
			frame
				.contentFrame()
				.locator('html')
				.evaluate(() =>
					window.parent.postMessage({ __voxroxMailFrameFocus: true, lost: true }, '*')
				);

		await reportLost();
		await expect(frame).toHaveAttribute('data-moves', 'blur focus ');
		await expect(frame).toBeFocused();
		await expectRing(frame);

		const elsewhere = page.getByRole('button', { name: 'Načíst obrázky', exact: true });
		await elsewhere.focus();
		await expect(frame).toHaveAttribute('data-moves', 'blur focus blur ');
		await reportLost();
		// The answer to a message sent after it: by then the report was handled.
		await page.evaluate(
			() =>
				new Promise<void>((resolve) => {
					window.addEventListener('message', () => resolve(), { once: true });
					window.postMessage('after', '*');
				})
		);
		await expect(elsewhere).toBeFocused();
		await expect(frame).toHaveAttribute('data-moves', 'blur focus blur ');
	});

	test('na papír se nedostane', async ({ page }) => {
		await openApp(page, '/mail/1/INBOX/msg-02');
		const frame = bodyFrame(page);
		await waitForFocus(frame);
		await expectRing(frame);
		await page.emulateMedia({ media: 'print' });
		await expectNoRing(frame);
	});
});

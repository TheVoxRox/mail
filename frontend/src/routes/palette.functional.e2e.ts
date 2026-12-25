import { expect, test, type Page } from '@playwright/test';
import {
	insetOutlineContrast,
	openApp,
	setMockFlags,
	setPrefs,
	waitForRootRedirect
} from './e2e-helpers';

const fixture = {
	accountId: 1,
	folderName: 'INBOX',
	stableId: 'msg-01',
	moveStableId: 'msg-03',
	replyPrefill: {
		to: 'Jana Novak <jana@example.com>',
		subject: 'Re: Projektové podklady'
	}
};

/**
 * Whether the option `holder` names through `aria-activedescendant` is wholly
 * on screen: inside the results list's scrolled view and inside the window.
 */
async function activeOptionOnScreen(
	page: Page,
	holder = '#command-palette-input'
): Promise<boolean> {
	return page.evaluate((selector) => {
		const id = document.querySelector(selector)?.getAttribute('aria-activedescendant');
		const option = id ? document.getElementById(id) : null;
		const list = option?.closest('[role="listbox"]');
		if (!option || !list) return false;
		const shown = option.getBoundingClientRect();
		const view = list.getBoundingClientRect();
		return (
			shown.top >= Math.max(view.top, 0) - 1 &&
			shown.bottom <= Math.min(view.bottom, window.innerHeight) + 1
		);
	}, holder);
}

/** The result count with no command named, in any of its plural forms. */
const COUNT_ALONE = /^\d+ nalezen\S* příkaz\S*$/;

/** The palette's live region that says how many commands the query found. */
function liveCount(page: Page) {
	return page.getByRole('dialog', { name: 'Příkazy' }).locator('[aria-live="polite"]');
}

/** Records every text the palette's result count takes from now on. */
async function recordLiveCountChanges(page: Page): Promise<void> {
	await liveCount(page).evaluate((region) => {
		const record = window as unknown as { __paletteCountChanges: string[] };
		record.__paletteCountChanges = [];
		new MutationObserver(() => {
			record.__paletteCountChanges.push(region.textContent?.trim() ?? '');
		}).observe(region, { subtree: true, childList: true, characterData: true });
	});
}

async function liveCountChanges(page: Page): Promise<string[]> {
	return page.evaluate(
		() => (window as unknown as { __paletteCountChanges: string[] }).__paletteCountChanges
	);
}

async function openPalette(page: Page): Promise<void> {
	await page.waitForFunction(() => typeof window.__MAIL_E2E__?.openPalette === 'function');
	await page.evaluate(() => {
		window.__MAIL_E2E__?.openPalette();
	});
	await expect(page.getByRole('dialog', { name: 'Příkazy' })).toBeVisible();
	await expect(page.locator('#command-palette-input')).toBeFocused();
	await expect(
		page.getByRole('listbox', { name: 'Výsledky příkazů' }).getByRole('option').first()
	).toBeVisible();
}

const FOLDER_LISTS = /\/api\/v1\/accounts\/\d+\/folders$/;
const ACCOUNTS_AND_FOLDER_LISTS = /\/api\/v1\/accounts(\/\d+\/folders)?$/;

/** Keeps the responses to `urls` back until `releaseHeld`. Call before the app opens. */
async function holdResponses(page: Page, urls: RegExp): Promise<void> {
	await page.addInitScript((source) => {
		const pattern = new RegExp(source);
		let release: () => void = () => {};
		const held = new Promise<void>((resolve) => (release = resolve));
		(window as unknown as { __releaseHeld: () => void }).__releaseHeld = release;
		const origFetch = window.fetch;
		window.fetch = async (input: RequestInfo | URL, init?: RequestInit) => {
			const url =
				typeof input === 'string' ? input : input instanceof Request ? input.url : String(input);
			if (pattern.test(url)) await held;
			return origFetch(input, init);
		};
	}, urls.source);
}

async function releaseHeld(page: Page): Promise<void> {
	await page.evaluate(() => (window as unknown as { __releaseHeld: () => void }).__releaseHeld());
}

test.beforeEach(async ({ page }) => {
	await setPrefs(page, { locale: 'cs', readingPane: 'right' });
	await setMockFlags(page, { e2e: true });
});

test.describe('Command palette', () => {
	test('otevře se zkratkou a zavře se na Escape', async ({ page }) => {
		await openApp(page, '/');

		await openPalette(page);
		const dialog = page.locator('[role="dialog"]');
		await expect(dialog).toBeVisible();
		await expect(page.locator('#palette-title')).toHaveText('Příkazy');
		await expect(page.locator('#command-palette-input')).toBeFocused();

		await page.keyboard.press('Escape');
		await expect(dialog).toBeHidden();
	});

	test('umí navigovat do Nastavení přes filtrovaný příkaz', async ({ page }) => {
		await openApp(page, '/');

		await openPalette(page);
		const input = page.locator('#command-palette-input');
		await input.fill('nastavení');
		const settingsOption = page.getByRole('option', { name: /Přepnout na Nastavení/ });
		await expect(settingsOption).toBeVisible();
		await expect(input).toBeFocused();
		await settingsOption.click();

		await page.waitForURL('**/settings/appearance');
		await expect(page.locator('main h1')).toHaveText('Vzhled');
	});

	/*
	 * A command is found by its title in every interface language. In the Czech
	 * interface "switch language" are words of the English titles alone: no
	 * synonym in either message file carries them.
	 */
	test('najde příkaz podle jeho názvu v jiném jazyce rozhraní', async ({ page }) => {
		await openApp(page, '/settings/language');

		await openPalette(page);
		await page.locator('#command-palette-input').fill('switch language');

		await expect(page.getByRole('option', { name: /^Přepnout jazyk na angličtinu/ })).toBeVisible();
		await expect(page.getByRole('option', { name: /^Přepnout jazyk na češtinu/ })).toBeVisible();
	});

	test('zobrazuje aktuální Ctrl zkratky pro přepínání pracovních sekcí', async ({ page }) => {
		await openApp(page, '/');

		await openPalette(page);
		await page.locator('#command-palette-input').fill('pošta');
		const mailOption = page.getByRole('option', { name: /Přepnout na Poštu/ });

		await expect(mailOption).toContainText('Ctrl+1');
		await expect(mailOption).not.toContainText('Alt+1');
	});

	test('vyhledávací klíčová slova nejsou součástí jména příkazu', async ({ page }) => {
		await openApp(page, `/mail/${fixture.accountId}/${fixture.folderName}`);

		await openPalette(page);
		await page.locator('#command-palette-input').fill('od');
		const sentOption = page.getByRole('option', { name: /Přejít do složky Odeslané/ });

		// Keywords are aliases for matching: the folder name again, its IMAP path,
		// the synonyms from the message files. Rendered under the title, a screen reader
		// read "Odeslané Odeslané, …, slozka" as the option's name.
		await expect(sentOption).toHaveAccessibleName('Přejít do složky Odeslané');
		await expect(sentOption).toHaveText('Přejít do složky Odeslané');
	});

	test('dotaz na začátek slova řadí nad shodu uprostřed slova', async ({ page }) => {
		await openApp(page, `/mail/${fixture.accountId}/${fixture.folderName}`);

		await openPalette(page);
		const input = page.locator('#command-palette-input');
		await input.fill('od');

		// "od" starts "Odeslané" but sits inside "Podokno", which carries the
		// higher command priority and used to win on it.
		const options = page.getByRole('listbox', { name: 'Výsledky příkazů' }).getByRole('option');
		await expect(options.first()).toHaveAccessibleName('Přejít do složky Odeslané');
		await expect(input).toHaveAttribute('aria-activedescendant', 'palette-option-folder-SENT');
		await expect(options.nth(1)).toHaveAccessibleName(/^Podokno čtení/);
	});

	test('výběr přejde na první výsledek, i když složky dorazí až po dotazu', async ({ page }) => {
		/*
		 * The folder commands come from the folder list, which the app loads on
		 * its own schedule; a user can type before it arrives. Here it is held
		 * back until "od" is in the field, so "Podokno čtení vpravo" is the first
		 * result and takes the selection, then "Přejít do složky Odeslané" ranks
		 * above it. The selection belongs on the first result, where Enter runs
		 * it. bits-ui gets it there on its own too, selecting its first item again
		 * as the new options register; this holds the palette's own rule to it.
		 */
		await holdResponses(page, FOLDER_LISTS);
		await openApp(page, `/mail/${fixture.accountId}/${fixture.folderName}`);

		await openPalette(page);
		const input = page.locator('#command-palette-input');
		await input.fill('od');
		const options = page.getByRole('listbox', { name: 'Výsledky příkazů' }).getByRole('option');
		await expect(options.first()).toHaveAccessibleName(/^Podokno čtení/);
		await expect(input).toHaveAttribute(
			'aria-activedescendant',
			'palette-option-view-reading-right'
		);
		const countBefore = await liveCount(page).textContent();
		await recordLiveCountChanges(page);

		await releaseHeld(page);

		await expect(options.first()).toHaveAccessibleName('Přejít do složky Odeslané');
		await expect(input).toHaveAttribute('aria-activedescendant', 'palette-option-folder-SENT');
		// The count follows the results, not only the query (#1151). The
		// selection moved, so it says the count alone: the reader names the
		// option itself, and naming it here as well said it twice.
		await expect(liveCount(page)).not.toHaveText(countBefore!);
		await expect(liveCount(page)).toHaveText(COUNT_ALONE);
		for (const text of await liveCountChanges(page)) expect(text).not.toContain('Odeslané');
	});

	test('přeřazené výsledky: výběr sleduje první, dokud ho uživatel neposune, pak drží jeho volbu', async ({
		page
	}) => {
		/*
		 * "Odpad" and "Odeslané" score the same on "od", so the folder list's own
		 * order decides between them, and each list refreshed after a sync here
		 * comes in the other order. Nothing is added, taken out or renamed.
		 *
		 * Until the user moves the selection, it is the first result, where Enter
		 * runs it. Once they arrow to an option, a refresh must not take it away:
		 * bits-ui selects its first item again whenever the options re-register,
		 * which they do on every refresh, and the user who had arrowed down to
		 * "Podokno čtení vpravo" found the selection back on top.
		 */
		await page.addInitScript(() => {
			let listings = 0;
			const origFetch = window.fetch;
			window.fetch = async (input: RequestInfo | URL, init?: RequestInit) => {
				const url =
					typeof input === 'string' ? input : input instanceof Request ? input.url : String(input);
				const response = await origFetch(input, init);
				if (!/\/api\/v1\/accounts\/1\/folders$/.test(url)) return response;
				const folders = (await response.json()) as unknown[];
				const bin = { displayName: 'Odpad', folderRef: 'Bin', unreadCount: 0, role: 'USER' };
				const reordered = listings++ % 2 === 0 ? [...folders, bin] : [bin, ...folders];
				return new Response(JSON.stringify(reordered), {
					status: response.status,
					headers: response.headers
				});
			};
		});
		await openApp(page, `/mail/${fixture.accountId}/${fixture.folderName}`);
		await page.waitForFunction(() => window.__MAIL_MSW__?.syncStreamConnected() === true);

		await openPalette(page);
		const input = page.locator('#command-palette-input');
		await input.fill('od');
		const options = page.getByRole('listbox', { name: 'Výsledky příkazů' }).getByRole('option');
		await expect(options.first()).toHaveAccessibleName('Přejít do složky Odeslané');
		await expect(input).toHaveAttribute('aria-activedescendant', 'palette-option-folder-SENT');

		await page.evaluate(() => window.__MAIL_MSW__?.pushSyncCycleCompleted(1));

		await expect(options.first()).toHaveAccessibleName('Přejít do složky Odpad');
		await expect(input).toHaveAttribute('aria-activedescendant', 'palette-option-folder-Bin');

		await input.press('ArrowDown');
		await expect(input).toHaveAttribute('aria-activedescendant', 'palette-option-folder-SENT');
		await input.press('ArrowDown');
		await expect(input).toHaveAttribute(
			'aria-activedescendant',
			'palette-option-view-reading-right'
		);

		await page.evaluate(() => window.__MAIL_MSW__?.pushSyncCycleCompleted(1));

		await expect(options.first()).toHaveAccessibleName('Přejít do složky Odeslané');
		await expect(input).toHaveAttribute(
			'aria-activedescendant',
			'palette-option-view-reading-right'
		);
	});

	test('ve výchozím pořadí řadí přepnutí workspace před jednorázové view akce', async ({
		page
	}) => {
		await openApp(page, '/mail/1/INBOX');

		await openPalette(page);
		const optionTexts = await page.getByRole('option').allTextContents();
		const contactsIndex = optionTexts.findIndex((text) => text.includes('Přepnout na Kontakty'));
		const settingsIndex = optionTexts.findIndex((text) => text.includes('Přepnout na Nastavení'));
		const languageIndex = optionTexts.findIndex((text) => text.includes('Přepnout jazyk na'));

		expect(contactsIndex).toBeGreaterThanOrEqual(0);
		expect(settingsIndex).toBeGreaterThanOrEqual(0);
		expect(languageIndex).toBeGreaterThanOrEqual(0);
		expect(contactsIndex).toBeLessThan(languageIndex);
		expect(settingsIndex).toBeLessThan(languageIndex);
	});

	test('Nová zpráva zůstává ve výchozí paletě před jednorázovými nastaveními', async ({ page }) => {
		await openApp(page, '/settings/language');

		await openPalette(page);
		const optionTexts = await page.getByRole('option').allTextContents();
		const composeIndex = optionTexts.findIndex((text) => text.includes('Nová zpráva'));
		const languageIndex = optionTexts.findIndex((text) => text.includes('Přepnout jazyk na'));

		expect(composeIndex).toBeGreaterThanOrEqual(0);
		expect(languageIndex).toBeGreaterThanOrEqual(0);
		expect(composeIndex).toBeLessThan(languageIndex);
	});

	test('šipka dolů posune výběr jen o jeden příkaz', async ({ page }) => {
		await openApp(page, '/');
		// Let the root → mailbox redirect settle before reading the option order
		// and pressing ArrowDown; otherwise the late re-derive can reset the
		// active item back to the first command mid-interaction.
		await waitForRootRedirect(page);

		await openPalette(page);
		const input = page.locator('#command-palette-input');
		await expect(input).toBeFocused();
		await expect(input).toHaveAttribute('aria-activedescendant', 'palette-option-other-compose');
		const options = page.getByRole('listbox', { name: 'Výsledky příkazů' }).getByRole('option');
		const secondOptionId = await options.nth(1).getAttribute('id');
		expect(secondOptionId).toBeTruthy();

		await input.press('ArrowDown');
		await expect(input).toHaveAttribute('aria-activedescendant', secondOptionId!);
		const activeOptionId = await input.getAttribute('aria-activedescendant');
		expect(activeOptionId).toBeTruthy();
		await expect(page.locator(`#${activeOptionId}`)).toHaveAttribute('role', 'option');
	});

	test('aktivní položku předává bez duplicitního live oznámení', async ({ page }) => {
		await openApp(page, '/');

		await openPalette(page);
		const input = page.locator('#command-palette-input');

		await expect(input).toHaveAttribute('aria-activedescendant', 'palette-option-other-compose');
		await expect(page.locator('#palette-active-command')).toHaveCount(0);

		await expect(input).toBeFocused();
		await input.press('ArrowDown');
		await expect(input).toBeFocused();
		await expect(page.locator('#palette-active-command')).toHaveCount(0);
	});

	test('seznam Výsledky příkazů má přístupnou listbox strukturu', async ({ page }) => {
		await openApp(page, '/');

		await openPalette(page);
		const input = page.locator('#command-palette-input');
		const results = page.getByRole('listbox', { name: 'Výsledky příkazů' });
		const visibleOptions = results.getByRole('option');

		await expect(results).toBeVisible();
		await expect(input).toHaveAttribute('aria-controls', 'palette-listbox');
		await expect(input).toHaveAttribute('aria-expanded', 'true');

		const visibleOptionCount = await visibleOptions.count();
		expect(visibleOptionCount).toBeGreaterThan(1);

		const activeOptionId = await input.getAttribute('aria-activedescendant');
		expect(activeOptionId).toBeTruthy();
		await expect(page.locator(`#${activeOptionId}`)).toHaveAttribute('role', 'option');
		await expect(visibleOptions.first()).toHaveAttribute('aria-posinset', '1');
		await expect(visibleOptions.first()).toHaveAttribute('aria-setsize', /\d+/);
		const setSize = Number(await visibleOptions.first().getAttribute('aria-setsize'));
		expect(setSize).toBeGreaterThanOrEqual(visibleOptionCount);

		// With nothing to list the listbox goes, and the sentence that says so sits
		// beside it: a listbox holding only that sentence owns no option, which
		// axe reports as aria-required-children.
		await input.fill('nenajitelnypovel');
		await expect(
			page.getByRole('dialog').locator('p', { hasText: 'Nebyl nalezen žádný odpovídající příkaz.' })
		).toBeVisible();
		await expect(results).toBeHidden();
		await expect(page.getByRole('dialog').getByRole('option')).toHaveCount(0);
		await expect(input).not.toHaveAttribute('aria-activedescendant', /.+/);
	});

	test('prochází příkazy šipkami bez přesunu fokusu z vyhledávacího pole', async ({ page }) => {
		await openApp(page, '/');

		await openPalette(page);
		const input = page.locator('#command-palette-input');

		await expect(input).toBeFocused();
		await expect(input).toHaveAttribute('aria-activedescendant', 'palette-option-other-compose');

		await input.press('ArrowDown');
		await expect(input).toBeFocused();
		let activeOptionId = await input.getAttribute('aria-activedescendant');
		expect(activeOptionId).toBeTruthy();
		await expect(page.locator(`#${activeOptionId}`)).toHaveAttribute('role', 'option');

		await input.press('ArrowUp');
		await expect(input).toBeFocused();
		activeOptionId = await input.getAttribute('aria-activedescendant');
		expect(activeOptionId).toBeTruthy();
		await expect(page.locator(`#${activeOptionId}`)).toHaveAttribute('role', 'option');
	});

	test('na detailu nabídne kontextový Reply command a otevře compose s prefillem', async ({
		page
	}) => {
		await openApp(
			page,
			`/mail/${fixture.accountId}/${encodeURIComponent(fixture.folderName)}/${encodeURIComponent(fixture.stableId)}`
		);
		await expect(page.getByRole('heading', { name: 'Projektové podklady' })).toBeVisible();

		await openPalette(page);
		await page.locator('#command-palette-input').fill('odpovědět');
		await page.keyboard.press('Enter');

		await page.waitForURL(new RegExp(`/compose\\?reply=${fixture.stableId}`));
		await expect(page.getByText(fixture.replyPrefill.to)).toBeVisible();
		await expect(page.locator('#compose-subject')).toHaveValue(fixture.replyPrefill.subject);
		// A reply is written from its body, which the composer focuses itself.
		await expect(page.locator('#compose-body')).toBeFocused();
	});

	test('najde příkaz i při přehozeném pořadí slov dotazu', async ({ page }) => {
		await openApp(
			page,
			`/mail/${fixture.accountId}/${encodeURIComponent(fixture.folderName)}/${encodeURIComponent(fixture.stableId)}`
		);
		await expect(page.getByRole('heading', { name: 'Projektové podklady' })).toBeVisible();

		await openPalette(page);
		await page.locator('#command-palette-input').fill('všem odpovědět');
		await expect(page.getByRole('option', { name: /Odpovědět všem/ })).toBeVisible();
	});

	test('toggle příkaz vrátí fokus na prvek fokusovaný před otevřením palety', async ({ page }) => {
		await openApp(
			page,
			`/mail/${fixture.accountId}/${encodeURIComponent(fixture.folderName)}/${encodeURIComponent(fixture.stableId)}`
		);
		await expect(page.getByRole('heading', { name: 'Projektové podklady' })).toBeVisible();

		const archiveLink = page.getByRole('link', { name: 'Archiv' });
		await archiveLink.focus();
		await expect(archiveLink).toBeFocused();

		await openPalette(page);
		await page.locator('#command-palette-input').fill('hvězdičkou');
		await expect(page.getByRole('option', { name: /Označit hvězdičkou/ })).toBeVisible();
		await page.keyboard.press('Enter');

		await expect(page.getByRole('dialog', { name: 'Příkazy' })).toBeHidden();
		await expect(archiveLink).toBeFocused();
	});

	/*
	 * The palette closes only after the command's navigation has finished, so
	 * the landing that runs after a navigation still found focus in the
	 * palette's input and left it alone; the dialog then returned focus to a
	 * heading the new page had replaced, and focus ended on <body>. A reader
	 * started at the top of the window instead of the new page's heading.
	 *
	 * #1150: nor may the palette hand focus back to the old page's heading on
	 * its way out. It did, about 15 ms before the navigation replaced that
	 * heading, and NVDA announced a heading with no name ahead of the new one.
	 * Every focusin is counted, so a move undone a moment later counts too.
	 */
	for (const target of [
		{ query: 'Přejít do složky Archiv', heading: 'Archiv' },
		{ query: 'Přepnout na Kontakty', heading: 'Kontakty' }
	]) {
		test(`„${target.query}" z palety posadí fokus na nadpis nové stránky`, async ({ page }) => {
			await openApp(page, `/mail/${fixture.accountId}/${encodeURIComponent(fixture.folderName)}`);
			const before = page.getByRole('heading', { level: 1, name: /^Doručené/ });
			await expect(before).toBeFocused();
			// Focus coming back to the same heading with new text left JAWS on
			// <main>, so the heading has to be a new element, not a renamed one.
			await before.evaluate((heading) => heading.setAttribute('data-e2e-previous', ''));

			await openPalette(page);
			const input = page.locator('#command-palette-input');
			await input.fill(target.query);
			await expect(page.getByRole('option', { name: new RegExp(target.query) })).toBeVisible();
			await page.evaluate(() => {
				const record = window as unknown as { __previousHeadingFocus: number };
				record.__previousHeadingFocus = 0;
				document.addEventListener(
					'focusin',
					(event) => {
						if ((event.target as Element).matches('h1[data-e2e-previous]')) {
							record.__previousHeadingFocus++;
						}
					},
					true
				);
			});
			await input.press('Enter');

			await expect(page.getByRole('dialog', { name: 'Příkazy' })).toBeHidden();
			await expect(page.getByRole('heading', { level: 1, name: target.heading })).toBeFocused();
			await expect(page.locator('h1[data-e2e-previous]')).toHaveCount(0);
			const previousHeadingFocus = await page.evaluate(
				() => (window as unknown as { __previousHeadingFocus: number }).__previousHeadingFocus
			);
			expect(previousHeadingFocus).toBe(0);
		});
	}

	/*
	 * #1153: the palette closes once the new page is in, and its input hands
	 * focus straight to the new page's heading. Closed before the navigation,
	 * it left NVDA reading the line of the old page its browse cursor was on
	 * ("Doručené") ahead of the new heading. Recorded as focus leaves the
	 * input: what it went to, and which page's heading was there by then.
	 */
	for (const target of [
		{ query: 'Přejít do složky Archiv', heading: 'Archiv' },
		{ query: 'Přepnout na Kontakty', heading: 'Kontakty' }
	]) {
		test(`„${target.query}" předá fokus z palety rovnou nadpisu nové stránky`, async ({ page }) => {
			await openApp(page, `/mail/${fixture.accountId}/${encodeURIComponent(fixture.folderName)}`);
			await expect(page.getByRole('heading', { level: 1, name: /^Doručené/ })).toBeFocused();

			await openPalette(page);
			const input = page.locator('#command-palette-input');
			await input.fill(target.query);
			await expect(page.getByRole('option', { name: new RegExp(target.query) })).toBeVisible();
			await input.evaluate((element) => {
				const record = window as unknown as { __paletteLeft: { to: string; heading: string } };
				element.addEventListener(
					'focusout',
					(event) => {
						const to = (event as FocusEvent).relatedTarget as Element | null;
						record.__paletteLeft = {
							to: to ? `${to.tagName} ${to.textContent?.trim()}` : 'nothing',
							heading: document.querySelector('#main-content h1')?.textContent?.trim() ?? ''
						};
					},
					{ once: true }
				);
			});
			await input.press('Enter');

			await expect(page.getByRole('dialog', { name: 'Příkazy' })).toBeHidden();
			const left = await page.evaluate(
				() =>
					(window as unknown as { __paletteLeft?: { to: string; heading: string } }).__paletteLeft
			);
			expect(left?.heading).toMatch(new RegExp(`^${target.heading}`));
			expect(left?.to).toMatch(new RegExp(`^H1 ${target.heading}`));
		});
	}

	/*
	 * The palette hands the new page focus only once the navigation has
	 * finished, and until then its focus trap takes back any the page gives
	 * itself. The composer gives its own: "To" for a new message, the body for
	 * a reply, once its prefill is in.
	 */
	test('Nová zpráva z palety skončí v poli Komu', async ({ page }) => {
		await openApp(page, `/mail/${fixture.accountId}/${encodeURIComponent(fixture.folderName)}`);
		await expect(page.getByRole('heading', { level: 1, name: /^Doručené/ })).toBeFocused();

		await openPalette(page);
		const input = page.locator('#command-palette-input');
		await input.fill('Nová zpráva');
		await expect(input).toHaveAttribute('aria-activedescendant', 'palette-option-other-compose');
		await input.press('Enter');

		await page.waitForURL(/\/compose$/);
		await expect(page.getByRole('dialog', { name: 'Příkazy' })).toBeHidden();
		await expect(page.locator('#compose-to')).toBeFocused();
	});

	/*
	 * A page with unsaved work stops the navigation to ask first, and its
	 * dialog opens while the palette is still open. Focus goes to that dialog
	 * alone: given back to where Ctrl+K was pressed meanwhile, it went to the
	 * composer's body and the dialog's trap took it back, twice.
	 */
	test('příkaz na stránku, který zastaví rozepsaná zpráva, nechá fokus jejímu dotazu', async ({
		page
	}) => {
		await openApp(page, '/compose');
		const body = page.locator('#compose-body');
		await body.fill('Text, který musí zůstat.');

		await openPalette(page);
		const input = page.locator('#command-palette-input');
		await input.fill('Přepnout na Kontakty');
		await expect(page.getByRole('option', { name: /Přepnout na Kontakty/ })).toBeVisible();
		await body.evaluate((element) => {
			const record = window as unknown as { __bodyFocus: number };
			record.__bodyFocus = 0;
			element.addEventListener('focus', () => record.__bodyFocus++);
		});
		await input.press('Enter');

		const dialog = page.getByRole('dialog', { name: 'Máte neuložené změny' });
		await expect(dialog).toBeVisible();
		await expect(page.getByRole('dialog', { name: 'Příkazy' })).toBeHidden();
		await expect(dialog.getByRole('button', { name: 'Zůstat' })).toBeFocused();
		const bodyFocus = await page.evaluate(
			() => (window as unknown as { __bodyFocus: number }).__bodyFocus
		);
		expect(bodyFocus).toBe(0);
	});

	test('příkaz na stránku, kde už uživatel je, nechá fokus na jejím nadpisu', async ({ page }) => {
		// The palette returns no focus after a page command (#1150), so the
		// landing alone has to bring it back when the page stays the same.
		await openApp(page, `/mail/${fixture.accountId}/${encodeURIComponent(fixture.folderName)}`);
		const heading = page.getByRole('heading', { level: 1, name: /^Doručené/ });
		await expect(heading).toBeFocused();

		await openPalette(page);
		const input = page.locator('#command-palette-input');
		await input.fill('Přejít do složky Doručené');
		await expect(page.getByRole('option', { name: /Přejít do složky Doručené/ })).toBeVisible();
		await input.press('Enter');

		await expect(page.getByRole('dialog', { name: 'Příkazy' })).toBeHidden();
		await expect(heading).toBeFocused();
	});

	/*
	 * #1148: the result count is a live region inside the dialog, and clearing
	 * the query as the palette closed rewrote it to the count for an empty query
	 * a moment before the dialog left the DOM. NVDA said "43 nalezených
	 * příkazů" after the command's own announcement, with the palette gone.
	 * Every change of the region's text is recorded, so a rewrite counts even
	 * when the region is detached before the recorder looks.
	 */
	test('spuštěný příkaz nenechá paletu při zavírání přepsat počet výsledků', async ({ page }) => {
		await openApp(page, `/mail/${fixture.accountId}/${fixture.folderName}`);
		await openPalette(page);
		const input = page.locator('#command-palette-input');
		await input.fill('Synchronizovat teď');
		await expect(page.getByRole('option', { name: /Synchronizovat teď/ })).toBeVisible();
		await expect(liveCount(page)).toHaveText('1 nalezený příkaz');

		await recordLiveCountChanges(page);
		await input.press('Enter');
		await expect(page.getByRole('dialog', { name: 'Příkazy' })).toBeHidden();
		await expect(page.locator('#live-region')).toContainText('Synchronizace zahájena.');

		expect(await liveCountChanges(page)).toEqual([]);
	});

	test('znovu otevřená paleta začne prázdná a počet výsledků po otevření nepřepisuje', async ({
		page
	}) => {
		// The other half of #1148: the query is now cleared as the palette opens,
		// and that has to happen before the dialog renders. A region rendered with
		// the old query's count and corrected a frame later is a change a screen
		// reader announces as the palette opens.
		await openApp(page, `/mail/${fixture.accountId}/${fixture.folderName}`);
		await openPalette(page);
		const input = page.locator('#command-palette-input');
		await input.fill('Synchronizovat teď');
		await expect(liveCount(page)).toHaveText('1 nalezený příkaz');
		await input.press('Escape');
		await expect(page.getByRole('dialog', { name: 'Příkazy' })).toBeHidden();

		await page.evaluate(() => {
			const record = window as unknown as { __paletteCounts: string[] };
			record.__paletteCounts = [];
			new MutationObserver(() => {
				const region = document.querySelector('[role="dialog"] [aria-live="polite"]');
				const text = region?.textContent?.trim();
				if (text && record.__paletteCounts.at(-1) !== text) record.__paletteCounts.push(text);
			}).observe(document.body, { subtree: true, childList: true, characterData: true });
		});
		await openPalette(page);

		await expect(input).toHaveValue('');
		const counts = await page.evaluate(
			() => (window as unknown as { __paletteCounts: string[] }).__paletteCounts
		);
		expect(counts).toHaveLength(1);
		expect(counts[0]).toMatch(/^\d+ nalezených příkazů$/);
	});

	/*
	 * #1151: a screen reader says the selected option only when
	 * aria-activedescendant moves to another one. Typing on while the list
	 * narrowed around the selected command was heard as a count alone, so the
	 * count names the command whenever the selection stays where it was.
	 */
	test('dotaz, který zúží seznam kolem vybraného příkazu, ho v počtu výsledků jmenuje', async ({
		page
	}) => {
		await openApp(page, `/mail/${fixture.accountId}/${fixture.folderName}`);
		// The folder commands are in once the page has landed; one arriving
		// later would change the count on its own.
		await expect(page.getByRole('heading', { level: 1, name: /^Doručené/ })).toBeFocused();
		await openPalette(page);
		const input = page.locator('#command-palette-input');
		await input.fill('od');
		await expect(input).toHaveAttribute('aria-activedescendant', 'palette-option-folder-SENT');
		// The selection moved here, and the reader names the option itself.
		await expect(liveCount(page)).toHaveText(COUNT_ALONE);

		await recordLiveCountChanges(page);
		await input.pressSequentially('eslané');

		await expect(liveCount(page)).toHaveText('1 nalezený příkaz, Přejít do složky Odeslané');
		await expect(input).toHaveAttribute('aria-activedescendant', 'palette-option-folder-SENT');
		const changes = await liveCountChanges(page);
		// The narrowing #1151 was heard on: two results, the same command first.
		expect(changes).toContain('2 nalezené příkazy, Přejít do složky Odeslané');
		for (const text of changes) expect(text).toMatch(/, Přejít do složky Odeslané$/);
	});

	test('dotaz, který výběr posune, řekne jen počet a šipky počet nemění', async ({ page }) => {
		// Where the selection moves, the reader reads the new option through
		// aria-activedescendant; the count naming it as well said it twice.
		await openApp(page, `/mail/${fixture.accountId}/${fixture.folderName}`);
		await expect(page.getByRole('heading', { level: 1, name: /^Doručené/ })).toBeFocused();
		await openPalette(page);
		const input = page.locator('#command-palette-input');
		// "do" starts "dole", which puts the reading pane command first.
		await input.fill('do');
		const bottom = 'palette-option-view-reading-bottom';
		await expect(input).toHaveAttribute('aria-activedescendant', bottom);
		await expect(liveCount(page)).toHaveText(COUNT_ALONE);

		await recordLiveCountChanges(page);
		await input.press('ArrowDown');
		await expect(input).not.toHaveAttribute('aria-activedescendant', bottom);
		await input.press('ArrowUp');
		await expect(input).toHaveAttribute('aria-activedescendant', bottom);
		expect(await liveCountChanges(page)).toEqual([]);

		await input.press('r');
		await expect(input).toHaveAttribute('aria-activedescendant', 'palette-option-folder-INBOX');
		// The Inbox itself, and the command for a new folder inside it.
		await expect(liveCount(page)).toHaveText('2 nalezené příkazy');
		expect(await liveCountChanges(page)).toEqual(['2 nalezené příkazy']);
	});

	test('dvojité Ctrl+K nerozbije obnovu fokusu po Escape', async ({ page }) => {
		await openApp(page, '/');
		// The global keydown listener attaches on hydration; the E2E hook
		// appearing proves the layout has mounted.
		await page.waitForFunction(() => typeof window.__MAIL_E2E__?.openPalette === 'function');
		// "/" redirects to the inbox only once the folders have loaded, after the
		// hook is there, and the new page then moves focus to its heading. Focusing
		// the link before that let the landing take focus back, so the palette
		// opened from the heading and Escape returned there (CI, twice).
		await expect(page.getByRole('heading', { level: 1, name: /^Doručené/ })).toBeFocused();

		const archiveLink = page.getByRole('link', { name: 'Archiv' });
		await archiveLink.focus();
		await expect(archiveLink).toBeFocused();

		await page.keyboard.press('Control+k');
		await expect(page.getByRole('dialog', { name: 'Příkazy' })).toBeVisible();
		await expect(page.locator('#command-palette-input')).toBeFocused();
		await page.keyboard.press('Control+k');
		await expect(page.getByRole('dialog', { name: 'Příkazy' })).toBeVisible();

		await page.keyboard.press('Escape');
		await expect(page.getByRole('dialog', { name: 'Příkazy' })).toBeHidden();
		await expect(archiveLink).toBeFocused();
	});

	test('na detailu nabídne command pro přesun zprávy do složky', async ({ page }) => {
		await openApp(
			page,
			`/mail/${fixture.accountId}/${encodeURIComponent(fixture.folderName)}/${encodeURIComponent(fixture.moveStableId)}`
		);
		await expect(page.getByRole('heading', { name: 'Testovací zpráva 3' })).toBeVisible();

		await openPalette(page);
		const input = page.locator('#command-palette-input');
		await input.fill('archiv');
		await expect(page.getByRole('option', { name: /Přesunout do složky Archiv/ })).toBeVisible();
		await input.press('Enter');

		await page.waitForURL(`**/mail/${fixture.accountId}/${encodeURIComponent(fixture.folderName)}`);
		await expect(
			page.locator(`[role="row"][data-stable-id="${fixture.moveStableId}"]`)
		).toHaveCount(0);

		// Under the id the Archive gives it: the backend's stableId is per folder.
		await page.getByRole('link', { name: 'Archiv' }).click();
		await page.waitForURL(`**/mail/${fixture.accountId}/ARCHIVE`);
		const archived = page.locator('[role="row"]').filter({ hasText: /Testovací zpráva 3(?!\d)/ });
		await expect(archived).toBeVisible();
		await expect(archived).not.toHaveAttribute('data-stable-id', fixture.moveStableId);
	});
});

test.describe('Command palette – viditelnost výběru a přiblížení', () => {
	const mailbox = `/mail/${fixture.accountId}/${fixture.folderName}`;

	/*
	 * The palette moves the selection itself rather than through bits-ui, so
	 * bits-ui's own scrolling never ran: End, or the eighth ArrowDown, left the
	 * option Enter runs below the list's edge (WCAG 2.4.11).
	 */
	test('vybraný příkaz zůstane vidět, i když ho šipky nebo End posunou pod okraj seznamu', async ({
		page
	}) => {
		await openApp(page, mailbox);
		await openPalette(page);
		const input = page.locator('#command-palette-input');

		await input.press('End');
		await expect.poll(() => activeOptionOnScreen(page)).toBe(true);

		await input.press('Home');
		await expect.poll(() => activeOptionOnScreen(page)).toBe(true);
		for (let step = 0; step < 10; step++) await input.press('ArrowDown');
		await expect.poll(() => activeOptionOnScreen(page)).toBe(true);
	});

	/*
	 * The test above failed once in fifty to a hundred runs on this: accounts and
	 * folders arrived after End, their commands came in above the selected one,
	 * and nothing scrolled the list after it. Both are held back, because with
	 * the accounts already in, the browser's scroll anchoring hides the fault:
	 * the first visible option is then below the place the folders come in at.
	 */
	test('vybraný příkaz zůstane vidět, i když nad ním přibudou příkazy účtů a složek', async ({
		page
	}) => {
		await holdResponses(page, ACCOUNTS_AND_FOLDER_LISTS);
		await openApp(page, mailbox);
		await openPalette(page);
		const input = page.locator('#command-palette-input');

		await input.press('End');
		await expect.poll(() => activeOptionOnScreen(page)).toBe(true);
		const selected = await input.getAttribute('aria-activedescendant');
		await expect(page.locator('#palette-option-account-switch-1')).toHaveCount(0);
		await expect(page.locator('#palette-option-folder-SENT')).toHaveCount(0);

		await releaseHeld(page);

		await expect(page.locator('#palette-option-folder-SENT')).toHaveCount(1);
		await expect(input).toHaveAttribute('aria-activedescendant', selected!);
		await expect.poll(() => activeOptionOnScreen(page)).toBe(true);
	});

	/*
	 * The selection used to be a background tint alone, 1.11:1 against the
	 * other options on the light theme and 1.09:1 on the dark one, where WCAG
	 * 1.4.11 asks 3:1 of the indicator of the focus Enter acts on.
	 */
	for (const theme of ['light', 'dark'] as const) {
		test(`vybraný příkaz má obrys fokusu s kontrastem aspoň 3:1 (${theme})`, async ({ page }) => {
			await setPrefs(page, { theme });
			await openApp(page, mailbox);
			await openPalette(page);
			const dialog = page.getByRole('dialog');
			const selected = dialog.locator('[role="option"][aria-selected="true"]');
			const other = dialog.locator('[role="option"][aria-selected="false"]').first();

			await expect(selected).toHaveCSS('outline-style', 'solid');
			await expect(selected).toHaveCSS('outline-width', '2px');
			await expect(other).toHaveCSS('outline-style', 'none');

			expect(await insetOutlineContrast(selected)).toBeGreaterThanOrEqual(3);
		});
	}

	/*
	 * Under forced colors `outline-hidden` keeps an outline on every option, so
	 * the tint was gone and all of them were outlined alike: the selection could
	 * not be told apart at all.
	 */
	test('ve vynucených barvách má obrys jen vybraný příkaz', async ({ page }) => {
		await page.emulateMedia({ forcedColors: 'active' });
		await openApp(page, mailbox);
		await openPalette(page);
		const dialog = page.getByRole('dialog');

		await expect(dialog.locator('[role="option"][aria-selected="true"]')).toHaveCSS(
			'outline-style',
			'solid'
		);
		await expect(dialog.locator('[role="option"][aria-selected="false"]').first()).toHaveCSS(
			'outline-width',
			'0px'
		);
	});

	/*
	 * The list is a tab stop of its own, because it scrolls. Focused, it named
	 * no option, and the arrows did nothing there: a screen reader heard an
	 * empty list.
	 */
	test('seznam výsledků jako zastávka Tabu jmenuje vybraný příkaz a ovládá se šipkami i Enterem', async ({
		page
	}) => {
		await openApp(page, mailbox);
		await openPalette(page);
		const input = page.locator('#command-palette-input');
		const list = page.getByRole('listbox', { name: 'Výsledky příkazů' });
		const first = await input.getAttribute('aria-activedescendant');
		expect(first).toBeTruthy();

		await input.press('Tab');
		await expect(list).toBeFocused();
		await expect(list).toHaveAttribute('aria-activedescendant', first!);
		await list.press('ArrowDown');
		await expect(list).not.toHaveAttribute('aria-activedescendant', first!);
		await expect.poll(() => activeOptionOnScreen(page, '[role="listbox"]')).toBe(true);
		await list.press('ArrowUp');
		await expect(list).toHaveAttribute('aria-activedescendant', first!);

		await list.press('Shift+Tab');
		await expect(input).toBeFocused();
		await input.fill('Přepnout na Nastavení');
		await expect(list.getByRole('option').first()).toHaveAccessibleName(/^Přepnout na Nastavení/);
		await input.press('Tab');
		await expect(list).toBeFocused();
		await list.press('Enter');
		await page.waitForURL('**/settings/appearance');
	});

	/*
	 * The dialog is fixed 4rem from the top and did not scroll: at 200% zoom on
	 * a 1366×768 screen its last four results could never be brought on screen,
	 * and at 400% on a 1280×1024 one most of the list lay below the window
	 * (WCAG 1.4.10).
	 */
	for (const size of [
		{ width: 683, height: 384 },
		{ width: 320, height: 256 }
	]) {
		test(`při ${size.width}×${size.height} jde každý výsledek dostat na obrazovku`, async ({
			page
		}) => {
			await page.setViewportSize(size);
			await openApp(page, mailbox);
			await openPalette(page);
			const box = await page.getByRole('dialog').boundingBox();
			expect(box!.y + box!.height).toBeLessThanOrEqual(size.height);

			await page.locator('#command-palette-input').press('End');
			await expect.poll(() => activeOptionOnScreen(page)).toBe(true);
		});
	}

	test('na šířce 320 px se názvy příkazů nezkracují', async ({ page }) => {
		await page.setViewportSize({ width: 320, height: 640 });
		await openApp(page, mailbox);
		await openPalette(page);

		const cut = await page
			.getByRole('dialog')
			.getByRole('option')
			.evaluateAll((options) =>
				options.flatMap((option) =>
					[...option.querySelectorAll('span')]
						.filter((span) => span.children.length === 0 && span.scrollWidth > span.clientWidth)
						.map((span) => span.textContent?.trim())
				)
			);
		expect(cut).toEqual([]);
		expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(
			320
		);
	});
});

import { expect, test, type Page } from '@playwright/test';
import {
	conversationGrid,
	framesFocusWasOutside,
	messageGrid,
	openApp,
	recordSeenWrites,
	rowsFocusEntered,
	rowsOf,
	sampleFocusEveryFrame,
	setMockFlags,
	setPrefs,
	waitForFocus,
	watchFocusWithin
} from './e2e-helpers';

test.beforeEach(async ({ page }) => {
	await setPrefs(page, { locale: 'cs', readingPane: 'right' });
	await setMockFlags(page, { e2e: true });
});

/**
 * Has the next response from a listing endpoint whose URL contains `pathPart`
 * lead with two new messages, `new-1` and `new-2`, as a sync that brought new
 * mail answers. The mock adds no mail of its own on `sync_completed`.
 */
async function newMailOnTopOfNextListing(page: Page, pathPart: string): Promise<void> {
	await page.evaluate((part) => {
		const original = window.fetch;
		window.fetch = async (...args) => {
			const response = await original(...args);
			const url = String(args[0] instanceof Request ? args[0].url : args[0]);
			if (!url.includes(part)) return response;
			window.fetch = original;
			const body = await response.json();
			let first = body.content[0];
			if (!first) {
				// An empty folder has no row to copy; the inbox lends one.
				const inbox = new URL(url, location.href);
				inbox.searchParams.set('folderRef', 'INBOX');
				const init = args[0] instanceof Request ? { headers: args[0].headers } : args[1];
				first = (await (await original(inbox, init)).json()).content[0];
			}
			const arrived = (n: number) =>
				first.latest
					? {
							...first,
							threadId: `new-${n}`,
							messageCount: 1,
							latest: { ...first.latest, stableId: `new-${n}`, subject: `New ${n}` }
						}
					: { ...first, stableId: `new-${n}`, subject: `New ${n}` };
			body.content = [arrived(1), arrived(2), ...body.content];
			return new Response(JSON.stringify(body), {
				status: 200,
				headers: { 'content-type': 'application/json' }
			});
		};
	}, pathPart);
}

/** Collects the manual sync triggers the page sends for account 1. */
function recordSyncTriggers(page: Page): string[] {
	const triggers: string[] = [];
	page.on('request', (request) => {
		if (request.method() === 'POST' && request.url().includes('/messages/account/1/sync')) {
			triggers.push(request.url());
		}
	});
	return triggers;
}

test.describe('Sync notifications', () => {
	test('zobrazí toast a aktualizuje unread badge po sync_completed eventu', async ({ page }) => {
		await openApp(page, '/mail/1/INBOX');

		const folders = page.getByRole('region', { name: 'Podokno pošty' });
		const inbox = folders.getByRole('link', { name: /Doručené/ });
		await expect(inbox.getByText('3')).toBeVisible();

		await page.waitForFunction(() => typeof window.__MAIL_MSW__?.pushSyncCompleted === 'function');
		await page.evaluate(() => {
			window.__MAIL_MSW__?.pushSyncCompleted({
				accountId: 1,
				folderName: 'INBOX',
				newMessagesCount: 2
			});
		});

		const notifications = page.getByRole('region', { name: 'Oznámení' });
		await expect(notifications.getByText('2 nové zprávy, Pracovní účet, Doručené')).toBeVisible();
		await expect(inbox.getByText('5')).toBeVisible();

		await page.getByRole('link', { name: 'Nastavení (Ctrl+3)' }).click();
		await page.getByRole('link', { name: 'O aplikaci' }).click();

		await expect(page.getByRole('heading', { name: 'Technická diagnostika' })).toBeVisible();
		await expect(page.getByText('Synchronizace:', { exact: true })).toBeVisible();
		await expect(page.getByText('online')).toBeVisible();
		await expect(page.getByText('Doručené – 2 nové zprávy')).toBeVisible();
	});

	test('zpracuje sync_completed event s CRLF SSE framingem', async ({ page }) => {
		await openApp(page, '/mail/1/INBOX');

		const folders = page.getByRole('region', { name: 'Podokno pošty' });
		const inbox = folders.getByRole('link', { name: /Doručené/ });
		await expect(inbox.getByText('3')).toBeVisible();

		await page.waitForFunction(
			() => typeof window.__MAIL_MSW__?.pushSyncCompletedCrLf === 'function'
		);
		await page.evaluate(() => {
			window.__MAIL_MSW__?.pushSyncCompletedCrLf({
				accountId: 1,
				folderName: 'INBOX',
				newMessagesCount: 4
			});
		});

		const notifications = page.getByRole('region', { name: 'Oznámení' });
		await expect(notifications.getByText('4 nové zprávy, Pracovní účet, Doručené')).toBeVisible();
		await expect(inbox.getByText('7')).toBeVisible();
	});

	test('sync_completed obnoví seznam na místě: zaškrtnutí i fokus zůstanou', async ({ page }) => {
		// #1104: the reload behind every sync used to take the list off the page
		// for a round trip ("Načítám…"), and the ticked messages and the cell focus
		// was on with it.
		await sampleFocusEveryFrame(page);
		await openApp(page, '/mail/1/INBOX');

		const rows = rowsOf(messageGrid(page));
		const ticked = rows.nth(1).locator('input[type="checkbox"]');
		await ticked.check();
		const cell = rows.nth(0).locator('[data-cell-target][data-col="2"]');
		await cell.focus();
		await waitForFocus(cell);
		await watchFocusWithin(page, '[role="grid"]');

		await page.waitForFunction(() => typeof window.__MAIL_MSW__?.pushSyncCompleted === 'function');
		const reloaded = page.evaluate(
			() =>
				new Promise<void>((resolve) => {
					const original = window.fetch;
					window.fetch = async (...args) => {
						const response = await original(...args);
						const url = String(args[0] instanceof Request ? args[0].url : args[0]);
						if (url.includes('/messages/account/1/folder?')) {
							window.fetch = original;
							resolve();
						}
						return response;
					};
				})
		);
		await page.evaluate(() => {
			window.__MAIL_MSW__?.pushSyncCompleted({
				accountId: 1,
				folderName: 'INBOX',
				newMessagesCount: 0
			});
		});
		await reloaded;

		await expect(page.getByRole('status').filter({ hasText: 'Načítám' })).toHaveCount(0);
		await expect(ticked).toBeChecked();
		await expect(cell).toBeFocused();
		expect(await framesFocusWasOutside(page)).toEqual([]);
		expect((await rowsFocusEntered(page)).length).toBe(1);
	});

	for (const view of [
		{ name: 'seznamu zpráv', grouping: 'flat', subjectCol: 2, listing: '/folder?' },
		{
			name: 'seznamu konverzací',
			grouping: 'grouped',
			subjectCol: 3,
			listing: '/folder/conversations?'
		}
	] as const) {
		test(`nová pošta nad fokusem v ${view.name} přesune s řádkem i jeho zarážku tabulátoru`, async ({
			page
		}) => {
			// #1104: the grid stays on the page through the reload, so the row
			// focus is on moves down under it. The keys navigate from the row they
			// are pressed on, but the one tabindex="0" stayed at the old index, and
			// Tab out and back in landed on another message.
			await setPrefs(page, { locale: 'cs', readingPane: 'right', messageGrouping: view.grouping });
			await openApp(page, '/mail/1/INBOX');

			const grid = view.grouping === 'flat' ? messageGrid(page) : conversationGrid(page);
			const row = rowsOf(grid).nth(1);
			const id = await row.getAttribute('data-stable-id');
			const cell = grid.locator(
				`[role="row"][data-stable-id="${id}"] [data-cell-target][data-col="${view.subjectCol}"]`
			);
			await cell.focus();
			await waitForFocus(cell);

			await newMailOnTopOfNextListing(page, view.listing);
			await page.waitForFunction(
				() => typeof window.__MAIL_MSW__?.pushSyncCompleted === 'function'
			);
			await page.evaluate(() => {
				window.__MAIL_MSW__?.pushSyncCompleted({
					accountId: 1,
					folderName: 'INBOX',
					newMessagesCount: 2
				});
			});

			await expect(grid.locator('[role="row"][data-stable-id="new-1"]')).toHaveCount(1);
			await expect(cell).toBeFocused();
			await expect(cell).toHaveAttribute('tabindex', '0');
			await expect(grid.locator('[data-cell-target][tabindex="0"]')).toHaveCount(1);
		});
	}

	for (const view of [
		{ name: 'seznamu zpráv', grouping: 'flat', subjectCol: 2, listing: '/folder?' },
		{
			name: 'seznamu konverzací',
			grouping: 'grouped',
			subjectCol: 3,
			listing: '/folder/conversations?'
		}
	] as const) {
		test(`nová pošta v prázdném ${view.name} převezme fokus z hlášky, že je složka prázdná`, async ({
			page
		}) => {
			// Deleting the last message puts focus on the sentence that says the
			// folder is empty. New mail replaces that sentence with the list, and
			// focus went with it to <body>, where the list's keys do nothing.
			await setPrefs(page, { locale: 'cs', readingPane: 'right', messageGrouping: view.grouping });
			await sampleFocusEveryFrame(page);
			await openApp(page, '/mail/1/SENT');

			const grid = view.grouping === 'flat' ? messageGrid(page) : conversationGrid(page);
			const rows = rowsOf(grid);
			await expect(rows.first()).toBeVisible();
			for (let left = await rows.count(); left > 0; left--) {
				await expect(rows).toHaveCount(left);
				const cell = rows.first().locator(`[data-cell-target][data-col="${view.subjectCol}"]`);
				await cell.press('Delete');
			}
			const empty = page.getByRole('status').filter({ hasText: 'Tato složka je prázdná' });
			await waitForFocus(empty);
			await watchFocusWithin(page, 'main');
			await newMailOnTopOfNextListing(page, view.listing);

			await page.waitForFunction(
				() => typeof window.__MAIL_MSW__?.pushSyncCompleted === 'function'
			);
			await page.evaluate(() => {
				window.__MAIL_MSW__?.pushSyncCompleted({
					accountId: 1,
					folderName: 'SENT',
					newMessagesCount: 2
				});
			});

			await expect(rows).toHaveCount(2);
			const cell = rows.first().locator(`[data-cell-target][data-col="${view.subjectCol}"]`);
			await waitForFocus(cell);
			await expect(cell).toHaveAttribute('tabindex', '0');
			expect(await framesFocusWasOutside(page)).toEqual([]);
		});
	}

	test('tlačítko Synchronizovat ohlásí zahájení do live regionu', async ({ page }) => {
		await openApp(page, '/mail/1/INBOX');

		// The endpoint replies 202 (sync continues in the background), so the
		// truthful immediate feedback is "started" — the end of the pass arrives
		// later as sync_cycle_completed, tested below.
		await page.getByRole('button', { name: 'Synchronizovat' }).click();
		await expect(page.locator('#live-region')).toContainText('Synchronizace zahájena.');
	});

	test('Ctrl+M synchronizuje aktivní účet jako tlačítko, i s kurzorem v textovém poli', async ({
		page
	}) => {
		const syncTriggers = recordSyncTriggers(page);
		await openApp(page, '/mail/1/INBOX');
		await page.waitForFunction(() => window.__MAIL_MSW__?.syncStreamConnected() === true);

		// Outlook's Send/Receive All. A window-level command like Ctrl+P: the
		// cursor in the search box does not swallow it, and types nothing there.
		const search = page.getByRole('searchbox').first();
		await search.press('Control+m');

		await expect(page.locator('#live-region')).toContainText('Synchronizace zahájena.');
		await expect(page.getByRole('button', { name: 'Synchronizuji…' })).toBeVisible();
		expect(syncTriggers).toHaveLength(1);
		await expect(search).toBeFocused();
		await expect(search).toHaveValue('');

		await page.evaluate(() => window.__MAIL_MSW__?.pushSyncCycleCompleted(1, 0));
		await expect(page.getByRole('button', { name: 'Synchronizovat' })).toBeEnabled();
	});

	test('Ctrl+M během běžícího průchodu řekne, že už běží, a druhý nespustí', async ({ page }) => {
		const syncTriggers = recordSyncTriggers(page);
		await openApp(page, '/mail/1/INBOX');
		await page.waitForFunction(() => window.__MAIL_MSW__?.syncStreamConnected() === true);

		const search = page.getByRole('searchbox').first();
		await search.press('Control+m');
		await expect(page.locator('#live-region')).toContainText('Synchronizace zahájena.');

		// The button shows the running pass; a key has nothing on screen to say
		// it landed, so the refusal is spoken.
		await search.press('Control+m');
		await expect(page.locator('#live-region')).toContainText('Synchronizace už běží.');
		expect(syncTriggers).toHaveLength(1);
	});

	test('příkaz Synchronizovat teď z palety ohlásí zahájení a tlačítko počká na konec', async ({
		page
	}) => {
		// The palette had a path of its own: it announced nothing, left the button
		// idle through the pass and refreshed the folders behind the sync's lock.
		await openApp(page, '/mail/1/INBOX');
		await page.waitForFunction(() => window.__MAIL_MSW__?.syncStreamConnected() === true);
		await page.waitForFunction(() => typeof window.__MAIL_E2E__?.openPalette === 'function');
		await page.evaluate(() => window.__MAIL_E2E__?.openPalette());

		const input = page.locator('#command-palette-input');
		await expect(input).toBeFocused();
		await input.fill('Synchronizovat teď');
		const option = page.getByRole('option', { name: 'Synchronizovat teď' });
		await expect(option).toContainText('Ctrl+M');
		await input.press('Enter');

		await expect(page.locator('#live-region')).toContainText('Synchronizace zahájena.');
		await expect(page.getByRole('button', { name: 'Synchronizuji…' })).toBeVisible();
	});

	test('sync_cycle_completed ohlásí konec i bez nové pošty a uvolní tlačítko', async ({ page }) => {
		await openApp(page, '/mail/1/INBOX');
		await page.waitForFunction(() => window.__MAIL_MSW__?.syncStreamConnected() === true);

		await page.getByRole('button', { name: 'Synchronizovat' }).click();
		// The button waits for the pass, not for its own request: the 202 has
		// long returned by the time this assertion runs.
		await expect(page.getByRole('button', { name: 'Synchronizuji…' })).toBeVisible();

		// A pass that downloaded nothing emits no folder event at all — this is
		// the whole reason the cycle event exists.
		await page.evaluate(() => window.__MAIL_MSW__?.pushSyncCycleCompleted(1, 0));

		await expect(page.locator('#live-region')).toContainText(
			'Synchronizace dokončena, žádné nové zprávy.'
		);
		await expect(page.getByRole('button', { name: 'Synchronizovat' })).toBeEnabled();
	});

	test('tlačítko Synchronizovat zůstane zaostřené po celou dobu průchodu', async ({ page }) => {
		await openApp(page, '/mail/1/INBOX');
		await page.waitForFunction(() => window.__MAIL_MSW__?.syncStreamConnected() === true);

		await page.getByRole('button', { name: 'Synchronizovat' }).press('Enter');

		/*
		 * The button disables itself on activation, and `disabled` would take the
		 * focused element out of the focus order — the browser then drops focus to
		 * <body> without firing an event, so the user is nowhere and cannot even
		 * Shift+Tab back to hear the state. Found by listening with NVDA on
		 * 2026-09-01; aria-disabled is what keeps the control reachable, and
		 * aria-busy is only worth setting on something reachable.
		 */
		const busy = page.getByRole('button', { name: 'Synchronizuji…' });
		await expect(busy).toBeFocused();
		await expect(busy).toHaveAttribute('aria-busy', 'true');
		await expect(busy).toHaveAttribute('aria-disabled', 'true');

		await page.evaluate(() => window.__MAIL_MSW__?.pushSyncCycleCompleted(1, 0));
		await expect(page.getByRole('button', { name: 'Synchronizovat' })).toBeFocused();
	});

	test('sync_cycle_completed neopakuje počet, který už řekl toast složky', async ({ page }) => {
		await openApp(page, '/mail/1/INBOX');
		await page.waitForFunction(() => window.__MAIL_MSW__?.syncStreamConnected() === true);

		await page.getByRole('button', { name: 'Synchronizovat' }).click();
		await page.evaluate(() => {
			window.__MAIL_MSW__?.pushSyncCompleted({
				accountId: 1,
				folderName: 'INBOX',
				newMessagesCount: 2
			});
			window.__MAIL_MSW__?.pushSyncCycleCompleted(1, 2);
		});

		const liveRegion = page.locator('#live-region');
		// The folder toast names the count and the folder; the completion only
		// closes the operation, so the screen reader hears the number once.
		await expect(liveRegion).toContainText('2 nové zprávy, Pracovní účet, Doručené');
		await expect(liveRegion).toContainText('Synchronizace dokončena.');
		await expect(liveRegion).not.toContainText('Synchronizace dokončena, 2');
		await expect(page.getByRole('button', { name: 'Synchronizovat' })).toBeEnabled();
	});

	test('návrat sítě zkusí selhávající účet hned, ne až dalším cyklem', async ({ page }) => {
		const syncTriggers = recordSyncTriggers(page);

		await openApp(page, '/mail/1/INBOX');
		await page.waitForFunction(() => window.__MAIL_MSW__?.syncStreamConnected() === true);
		await page.evaluate(() => window.__MAIL_MSW__?.pushSyncFailed(1));
		await expect(page.getByRole('link', { name: /Synchronizace selhává/ })).toBeVisible();

		const beforeReconnect = syncTriggers.length;
		/*
		 * Recovery is only noticed by a pass that finishes cleanly, and passes run
		 * every five minutes, so reconnecting used to be followed by nothing at
		 * all — measured on 2026-09-03, the recovery announcement came five
		 * minutes later, with every surface describing the outage until then.
		 */
		await page.evaluate(() => window.dispatchEvent(new Event('online')));

		await expect.poll(() => syncTriggers.length).toBeGreaterThan(beforeReconnect);
	});

	test('zavření toastu pojmenuje, co zavírá, a nenechá fokus spadnout', async ({ page }) => {
		await openApp(page, '/mail/1/INBOX');
		await page.waitForFunction(() => window.__MAIL_MSW__?.syncStreamConnected() === true);

		// Two persistent toasts, which is the state the stacking produced: a
		// dismiss button named only by its action gives no way to tell them apart.
		await page.evaluate(() => {
			window.__MAIL_MSW__?.pushSyncFailed(1);
			window.__MAIL_MSW__?.pushSyncFailed(2);
		});

		const first = page.getByRole('button', { name: /Zavřít oznámení.*tester@example\.com/ });
		const second = page.getByRole('button', { name: /Zavřít oznámení.*personal@another\.test/ });
		await expect(first).toBeVisible();
		await expect(second).toBeVisible();

		/*
		 * Dismissing removes the focused element, and nothing used to place focus
		 * afterwards — the browser dropped it to <body>, so a keyboard user
		 * clearing a stack had to walk the whole app again for the next one.
		 */
		await second.press('Enter');
		await expect(first).toBeFocused();
	});

	test('chyba seznamu složek se sama nepřečte', async ({ page }) => {
		await openApp(page, '/mail/1/INBOX');
		await page.waitForFunction(() => window.__MAIL_MSW__?.syncStreamConnected() === true);

		await page.evaluate(() => {
			window.__MAIL_MSW__?.setFolderAuthFailure(true);
			// A completed cycle refreshes the folder list, which is what puts the
			// panel into its error state without a reload.
			window.__MAIL_MSW__?.pushSyncCycleCompleted(1, 0);
		});

		const error = page.getByText('Autorizace u Google vypršela nebo byla zrušena.');
		await expect(error).toBeVisible();

		/*
		 * It used to be role="alert", so every failed pass interrupted whatever
		 * was being read to repeat the same backend sentence in full, port number
		 * included. The event is announced once, by the toast that names the
		 * account; this is ambient panel state. Ancestors are checked too, so the
		 * announcement cannot be restored a level up, and role="status" counts as
		 * a live region here — polite still reads it.
		 */
		const liveAncestor = await error.evaluate((element) => {
			const live = element.closest(
				'[aria-live]:not([aria-live="off"]),[role="alert"],[role="status"]'
			);
			return live
				? `${live.tagName.toLowerCase()}[${live.getAttribute('role') ?? 'aria-live'}]`
				: null;
		});
		expect(liveAncestor).toBeNull();
	});

	test('zotavení vrátí seznam složek, který výpadek shodil', async ({ page }) => {
		await openApp(page, '/mail/1/INBOX');
		await page.waitForFunction(() => window.__MAIL_MSW__?.syncStreamConnected() === true);

		await page.evaluate(() => {
			window.__MAIL_MSW__?.setFolderAuthFailure(true);
			window.__MAIL_MSW__?.pushSyncCycleCompleted(1, 0);
		});
		await expect(page.getByText('Autorizace u Google vypršela nebo byla zrušena.')).toBeVisible();

		/*
		 * The navigation is gone from the keyboard at this point, and nothing used
		 * to bring it back: recovery refetched only accounts, and the folder list
		 * is refreshed by sync_cycle_completed, which a scheduled pass with nobody
		 * waiting never sends. Asserted through a folder link rather than the
		 * absence of the error, because "the error went away" would also pass if
		 * the panel rendered nothing at all.
		 */
		await page.evaluate(() => {
			window.__MAIL_MSW__?.setFolderAuthFailure(false);
			window.__MAIL_MSW__?.pushSyncRecovered();
		});

		await expect(page.getByRole('link', { name: /Doručené/ })).toBeVisible();
		await expect(page.getByText('Autorizace u Google vypršela nebo byla zrušena.')).toHaveCount(0);
	});

	test('chyba nového přihlášení vede z oznámení odkazem rovnou na účty', async ({ page }) => {
		await openApp(page, '/mail/1/INBOX');
		// The mock is installed by then; a switch flipped before it is dropped
		// without a word, and the sync is simply accepted.
		await page.waitForFunction(() => window.__MAIL_MSW__?.syncStreamConnected() === true);
		await page.evaluate(() => window.__MAIL_MSW__?.setReauthRequired(true));

		await page.getByRole('button', { name: 'Synchronizovat' }).click();

		/*
		 * The message tells the user to open Settings, Accounts and press the
		 * button there, which for a screen reader user was a walk through the
		 * rail, the settings pane and its list. The toast now has the way there,
		 * and stays until it is used or closed: the announcement reads the message
		 * alone, and five seconds is not enough to reach a link from it.
		 */
		const notifications = page.getByRole('region', { name: 'Oznámení' });
		const message = notifications.getByText(/Přihlášení k účtu tester@example\.com už neplatí/);
		await expect(message).toBeVisible();

		await notifications.getByRole('link', { name: 'Přejít na účty' }).press('Enter');

		await page.waitForURL('**/settings/accounts');
		// Focus lands where it does after any navigation, and the toast that was
		// acted on goes with it.
		await expect(page.getByRole('heading', { level: 1, name: 'Účty' })).toBeFocused();
		await expect(message).toHaveCount(0);
	});

	test('chyba nového přihlášení v panelu složek nabídne cestu k účtům', async ({ page }) => {
		await openApp(page, '/mail/1/INBOX');
		await page.waitForFunction(() => window.__MAIL_MSW__?.syncStreamConnected() === true);

		await page.evaluate(() => {
			window.__MAIL_MSW__?.setReauthRequired(true);
			// A completed cycle refreshes the folder list, which is what puts the
			// panel into its error state without a reload.
			window.__MAIL_MSW__?.pushSyncCycleCompleted(1, 0);
		});

		// The failed list takes the folders out of the tab order; the link is what
		// the panel has left to offer.
		const pane = page.getByRole('region', { name: 'Podokno pošty' });
		await expect(pane.getByText(/Přihlášení k účtu tester@example\.com už neplatí/)).toBeVisible();
		await pane.getByRole('link', { name: 'Přejít na účty' }).click();

		await page.waitForURL('**/settings/accounts');
		await expect(page.getByRole('heading', { level: 1, name: 'Účty' })).toBeVisible();
	});

	test('neúplný průchod se neohlásí jako dokončený', async ({ page }) => {
		await openApp(page, '/mail/1/INBOX');
		await page.waitForFunction(() => window.__MAIL_MSW__?.syncStreamConnected() === true);

		await page.getByRole('button', { name: 'Synchronizovat' }).click();
		/*
		 * allFoldersSynced=false means a folder was skipped or the pass failed
		 * outright, so the count is a floor and neither case may claim the sync
		 * is done. Asserted here and not only in the unit test because this is
		 * the sentence a screen reader gets: with the mail server unreachable it
		 * used to say "Synchronizace dokončena." two seconds before the failure
		 * toast, and on every later failing pass it is the only thing said about
		 * the outcome — sync_failed does not fire again for an unchanged code.
		 */
		await page.evaluate(() => window.__MAIL_MSW__?.pushSyncCycleCompleted(1, 0, false));

		const liveRegion = page.locator('#live-region');
		await expect(liveRegion).toContainText('Synchronizace neproběhla celá.');
		await expect(liveRegion).not.toContainText('Synchronizace dokončena');
	});

	test('selhání synchronizace se ohlásí a nechá v podokně dosažitelný odkaz', async ({ page }) => {
		await openApp(page, '/mail/1/INBOX');
		// The listing has to be hydrated before the synthetic event: the handler
		// refetches accounts, and a pre-hydration push would be dropped.
		await expect(page.getByRole('region', { name: 'Podokno pošty' })).toBeVisible();

		// Gate on the subscription, not on rendering: a push into an empty client
		// set is dropped, and the shell exists before the stream is subscribed.
		await page.waitForFunction(() => window.__MAIL_MSW__?.syncStreamConnected() === true);
		await page.evaluate(() => window.__MAIL_MSW__?.pushSyncFailed());

		const notifications = page.getByRole('region', { name: 'Oznámení' });
		await expect(notifications.getByText(/Účet tester@example.com: /)).toBeVisible();

		/*
		 * The standing indicator is the part a toast cannot cover — the toast is
		 * gone by the time the user wonders why no mail is arriving. It must be a
		 * real control, not an icon-only, non-focusable marker: that is the
		 * mouse-only trap the conversation expand toggle fell into (#221).
		 *
		 * A link, because it does nothing but open the accounts page, which exists
		 * regardless of any sync failing. Reporting a state alongside does not
		 * make it an action.
		 */
		const indicator = page.getByRole('link', {
			name: 'Synchronizace selhává: tester@example.com'
		});
		await expect(indicator).toBeVisible();
		// An item of its own in the pane's actions, ahead of the button it is about.
		await expect(page.getByRole('region', { name: 'Podokno pošty' })).toMatchAriaSnapshot(`
			- heading "Akce" [level=3]
			- list:
			  - listitem:
			    - button "Akce se složkou"
			  - listitem:
			    - link /Synchronizace selhává/
			  - listitem:
			    - button "Synchronizovat"
		`);
		await indicator.focus();
		await expect(indicator).toBeFocused();

		await indicator.click();
		await expect(page.getByRole('heading', { name: 'Účty' })).toBeVisible();
	});

	test('zotavení synchronizace indikátor zase schová', async ({ page }) => {
		await openApp(page, '/mail/1/INBOX');
		await expect(page.getByRole('region', { name: 'Podokno pošty' })).toBeVisible();

		// Gate on the subscription, not on rendering: a push into an empty client
		// set is dropped, and the shell exists before the stream is subscribed.
		await page.waitForFunction(() => window.__MAIL_MSW__?.syncStreamConnected() === true);
		await page.evaluate(() => window.__MAIL_MSW__?.pushSyncFailed());

		const indicator = page.getByRole('link', {
			name: 'Synchronizace selhává: tester@example.com'
		});
		await expect(indicator).toBeVisible();

		await page.evaluate(() => window.__MAIL_MSW__?.pushSyncRecovered());
		await expect(indicator).toBeHidden();
	});
});

/*
 * A flag another client changed reached the local database with the next sync,
 * but the backend reported a cycle only when it downloaded mail, so nothing on
 * screen moved until the user navigated. The open message lagged even after a
 * reload of the list: its toolbar offered "mark as unread" on a message the list
 * read as unread. Now the cycle reports the change, the list and the open
 * message follow it, and the open does not mark the message read a second time.
 */
test.describe('Příznak změněný jiným klientem', () => {
	test('otevřená zpráva ukáže, že ji jiný klient označil jako nepřečtenou, a znovu se neoznačí', async ({
		page
	}) => {
		const writes = recordSeenWrites(page);
		await openApp(page, '/mail/1/INBOX');
		const row = messageGrid(page).locator('[role="row"][data-stable-id="msg-05"]');
		await row.locator('[data-cell-target][data-col="2"]').click();
		await page.waitForURL('**/mail/1/INBOX/msg-05');
		const toolbar = page.getByRole('toolbar', { name: 'Akce se zprávami' });
		// Read when opened, so the open leaves it alone.
		await expect(toolbar.getByRole('button', { name: 'Označit jako nepřečtené' })).toBeVisible();

		// Another client marks it unread, through the backend as a sync would, and
		// the cycle reports the folder with nothing downloaded.
		const status = await page.evaluate(async () => {
			const response = await fetch('/api/v1/messages/msg-05/flags?type=seen&value=false', {
				method: 'PATCH',
				headers: { 'X-API-KEY': 'e2e-test-key' }
			});
			return response.status;
		});
		expect(status).toBe(204);
		await page.waitForFunction(() => typeof window.__MAIL_MSW__?.pushSyncCompleted === 'function');
		const pushChange = () =>
			page.evaluate(() =>
				window.__MAIL_MSW__?.pushSyncCompleted({
					accountId: 1,
					folderName: 'INBOX',
					newMessagesCount: 0
				})
			);
		await pushChange();

		await expect(toolbar.getByRole('button', { name: 'Označit jako přečtené' })).toBeVisible();
		await expect(row).toContainText('Nepřečtená.');

		/*
		 * Nothing marked it read again behind the user's back. Proved after a
		 * second event, whose own request for the detail goes out after any write
		 * the first one could have caused, so that write would be on record.
		 */
		const askedAgain = page.waitForResponse(
			(response) =>
				response.request().method() === 'GET' && response.url().endsWith('/api/v1/messages/msg-05')
		);
		await pushChange();
		await askedAgain;
		expect(writes).toEqual(['msg-05=false']);
		await expect(toolbar.getByRole('button', { name: 'Označit jako přečtené' })).toBeVisible();

		// The toolbar now acts on what the message is.
		await toolbar.getByRole('button', { name: 'Označit jako přečtené' }).click();
		await expect.poll(() => writes).toEqual(['msg-05=false', 'msg-05=true']);
		await expect(row).not.toContainText('Nepřečtená.');
	});
});

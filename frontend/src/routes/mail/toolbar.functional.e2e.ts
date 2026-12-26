import { expect, test } from '@playwright/test';
import { bodyFrame, openApp, setPrefs, waitForFocus } from '../e2e-helpers';

const fixture = {
	accountId: 1,
	folderName: 'INBOX',
	stableId: 'msg-01',
	moveStableId: 'msg-02',
	replyPrefill: {
		to: 'Jana Novak <jana@example.com>',
		subject: 'Re: Projektové podklady'
	}
};

test.beforeEach(async ({ page }) => {
	await setPrefs(page, { locale: 'cs', readingPane: 'right' });
});

test.describe('Mail toolbar', () => {
	test('reply akce v toolbaru otevře compose s prefillem vybrané zprávy', async ({ page }) => {
		await openApp(page, `/mail/${fixture.accountId}/${encodeURIComponent(fixture.folderName)}`);

		const row = page.locator(`[role="row"][data-stable-id="${fixture.stableId}"]`);
		await expect(row).toBeVisible();
		await row.click();

		await page.waitForURL(
			`**/mail/${fixture.accountId}/${encodeURIComponent(fixture.folderName)}/${encodeURIComponent(fixture.stableId)}`
		);
		const toolbar = page.getByRole('toolbar', { name: 'Akce se zprávami' });
		await expect(toolbar).toBeVisible();

		const replyButton = toolbar.getByRole('button', { name: 'Odpovědět', exact: true });
		await expect(replyButton).toHaveAttribute('aria-keyshortcuts', 'Control+R');
		await replyButton.click();

		await page.waitForURL(new RegExp(`/compose\\?reply=${fixture.stableId}`));
		await expect(page.getByText(fixture.replyPrefill.to)).toBeVisible();
		await expect(page.locator('#compose-subject')).toHaveValue(fixture.replyPrefill.subject);
	});

	test('po flag PATCH se znovu otevřený detail nenačte ze staré cache', async ({ page }) => {
		await openApp(page, `/mail/${fixture.accountId}/${encodeURIComponent(fixture.folderName)}`);

		const row = page.locator(`[role="row"][data-stable-id="${fixture.moveStableId}"]`);
		await expect(row).toBeVisible();
		await row.click();
		await page.waitForURL(
			`**/mail/${fixture.accountId}/${encodeURIComponent(fixture.folderName)}/${encodeURIComponent(fixture.moveStableId)}`
		);

		const toolbar = page.getByRole('toolbar', { name: 'Akce se zprávami' });
		await expect(toolbar.getByRole('button', { name: 'Zrušit hvězdičku' })).toBeVisible();
		await toolbar.getByRole('button', { name: 'Zrušit hvězdičku' }).click();
		await expect(toolbar.getByRole('button', { name: 'Označit hvězdičkou' })).toBeVisible();

		await page.getByRole('button', { name: 'Zpět' }).click();
		await page.waitForURL(`**/mail/${fixture.accountId}/${encodeURIComponent(fixture.folderName)}`);

		await page.locator(`[role="row"][data-stable-id="${fixture.moveStableId}"]`).click();
		await page.waitForURL(
			`**/mail/${fixture.accountId}/${encodeURIComponent(fixture.folderName)}/${encodeURIComponent(fixture.moveStableId)}`
		);
		await expect(toolbar.getByRole('button', { name: 'Označit hvězdičkou' })).toBeVisible();
	});

	test('samostatné přepnutí hvězdičky a přečtení se ohlásí do live regionu', async ({ page }) => {
		await openApp(page, `/mail/${fixture.accountId}/${encodeURIComponent(fixture.folderName)}`);

		// msg-02 is flagged in the fixtures; opening it auto-marks it read
		// (that path is deliberately silent — only the explicit toggles talk).
		await page.locator(`[role="row"][data-stable-id="${fixture.moveStableId}"]`).click();
		await page.waitForURL(
			`**/mail/${fixture.accountId}/${encodeURIComponent(fixture.folderName)}/${encodeURIComponent(fixture.moveStableId)}`
		);

		const toolbar = page.getByRole('toolbar', { name: 'Akce se zprávami' });
		await toolbar.getByRole('button', { name: 'Zrušit hvězdičku' }).click();
		await expect(page.locator('#live-region')).toContainText('Hvězdička zrušena.');

		await toolbar.getByRole('button', { name: 'Označit jako nepřečtené' }).click();
		await expect(page.locator('#live-region')).toContainText('Označeno jako nepřečtené.');
	});

	test('přesun zprávy pošle MoveRequest a refreshne zdrojový i cílový seznam', async ({ page }) => {
		const moveBodies: unknown[] = [];
		page.on('request', (request) => {
			if (request.method() === 'POST' && /\/api\/v1\/messages\/msg-02\/move$/.test(request.url())) {
				moveBodies.push(request.postDataJSON());
			}
		});

		await openApp(page, `/mail/${fixture.accountId}/${encodeURIComponent(fixture.folderName)}`);

		await page.locator(`[role="row"][data-stable-id="${fixture.moveStableId}"]`).click();
		await page.waitForURL(
			`**/mail/${fixture.accountId}/${encodeURIComponent(fixture.folderName)}/${encodeURIComponent(fixture.moveStableId)}`
		);

		const toolbar = page.getByRole('toolbar', { name: 'Akce se zprávami' });
		await toolbar.getByRole('button', { name: 'Přesunout', exact: true }).click();
		await page.getByRole('menuitem', { name: 'Archiv', exact: true }).click();

		await page.waitForURL(`**/mail/${fixture.accountId}/${encodeURIComponent(fixture.folderName)}`);
		await expect(
			page.getByRole('status').filter({ hasText: 'Zpráva přesunuta do složky Archiv.' })
		).toBeVisible();
		await expect(
			page.locator(`[role="row"][data-stable-id="${fixture.moveStableId}"]`)
		).toHaveCount(0);
		expect(moveBodies).toEqual([{ folderRef: 'ARCHIVE' }]);

		// In the Archive the message is a row of its own, under the id that folder
		// gives it: the backend's stableId is per folder (MessageStableId).
		await page.getByRole('link', { name: 'Archiv' }).click();
		await page.waitForURL(`**/mail/${fixture.accountId}/ARCHIVE`);
		const archived = page.locator('[role="row"]').filter({ hasText: /Testovací zpráva 2(?!\d)/ });
		await expect(archived).toBeVisible();
		await expect(archived).not.toHaveAttribute('data-stable-id', fixture.moveStableId);
	});

	test('přesun do spamu přes nabídku Přesunout pošle JUNK na move endpoint', async ({ page }) => {
		const junkBodies: unknown[] = [];
		page.on('request', (request) => {
			if (request.method() === 'POST' && /\/api\/v1\/messages\/msg-07\/move$/.test(request.url())) {
				junkBodies.push(request.postDataJSON());
			}
		});

		await openApp(page, `/mail/${fixture.accountId}/${encodeURIComponent(fixture.folderName)}`);

		await page.locator('[role="row"][data-stable-id="msg-07"]').click();
		await page.waitForURL(
			`**/mail/${fixture.accountId}/${encodeURIComponent(fixture.folderName)}/msg-07`
		);

		const toolbar = page.getByRole('toolbar', { name: 'Akce se zprávami' });
		await toolbar.getByRole('button', { name: 'Přesunout', exact: true }).click();
		await page.getByRole('menuitem', { name: 'Spam', exact: true }).click();

		await page.waitForURL(`**/mail/${fixture.accountId}/${encodeURIComponent(fixture.folderName)}`);
		await expect(
			page.getByRole('status').filter({ hasText: 'Zpráva přesunuta do složky Spam.' })
		).toBeVisible();
		expect(junkBodies).toEqual([{ folderRef: 'JUNK' }]);
		await expect(page.locator('[role="row"][data-stable-id="msg-07"]')).toHaveCount(0);
	});

	/*
	 * The message's own folder comes with its detail, and the button waits for
	 * it. A detail that failed to load never brings one, so the button stayed
	 * unavailable while Delete beside it worked.
	 */
	test('zprávu, jejíž detail se nenačetl, jde přesunout', async ({ page }) => {
		const moves: unknown[] = [];
		page.on('request', (request) => {
			if (request.method() === 'POST' && /\/messages\/msg-07\/move$/.test(request.url())) {
				moves.push(request.postDataJSON());
			}
		});
		await openApp(page, `/mail/${fixture.accountId}/${encodeURIComponent(fixture.folderName)}`);
		// Patched here because MSW answers before page.route could.
		await page.evaluate(() => {
			const original = window.fetch;
			window.fetch = async (...args) => {
				const request = new Request(...args);
				if (request.method === 'GET' && request.url.endsWith('/messages/msg-07')) {
					return new Response('{}', { status: 500 });
				}
				return original(...args);
			};
		});
		await page.locator('[role="row"][data-stable-id="msg-07"]').click();
		await page.waitForURL('**/msg-07');

		const toolbar = page.getByRole('toolbar', { name: 'Akce se zprávami' });
		await toolbar.getByRole('button', { name: 'Přesunout', exact: true }).click();
		const menu = page.getByRole('menu', { name: 'Přesunout' });
		await menu.getByRole('menuitem', { name: 'Archiv', exact: true }).click();

		await expect.poll(() => moves).toEqual([{ folderRef: 'ARCHIVE' }]);
		await expect(page.locator('[role="row"][data-stable-id="msg-07"]')).toHaveCount(0);
	});

	/*
	 * The menu took its own folder from the flat list. In the grouped view that
	 * store is not loaded, and on the search screen it keeps the folder last
	 * listed, so the menu offered the folder the message was in, which the
	 * backend refuses, and hid the other one.
	 */
	test('nabídka Přesunout vynechá složku otevřené zprávy v seskupeném seznamu i ve hledání', async ({
		page
	}) => {
		const toolbar = page.getByRole('toolbar', { name: 'Akce se zprávami' });
		const menu = page.getByRole('menu', { name: 'Přesunout' });
		const openMoveMenu = async () => {
			await toolbar.getByRole('button', { name: 'Přesunout', exact: true }).click();
			await expect(menu.getByRole('menuitem', { name: 'Spam', exact: true })).toBeVisible();
		};
		const archive = menu.getByRole('menuitem', { name: 'Archiv', exact: true });
		const inbox = menu.getByRole('menuitem', { name: 'Doručené', exact: true });

		// The search opens from the Inbox, so the flat list still names that folder.
		await openApp(page, '/mail/1/INBOX');
		await expect(page.locator('[role="row"][data-stable-id="msg-01"]')).toBeVisible();
		await page.locator('#search-input').fill('plán');
		await page.keyboard.press('Enter');
		await page.waitForURL('**/search/1?q=*');
		await page.locator('[role="row"][data-stable-id="arch-03"]').click();
		await openMoveMenu();
		await expect(archive).toHaveCount(0);
		await expect(inbox).toHaveCount(1);

		await setPrefs(page, { locale: 'cs', messageGrouping: 'grouped', readingPane: 'right' });
		await openApp(page, '/mail/1/ARCHIVE');
		await page.locator('[role="row"][data-stable-id="arch-03"]').first().click();
		await page.waitForURL('**/mail/1/ARCHIVE/arch-03');
		await openMoveMenu();
		await expect(archive).toHaveCount(0);
		await expect(inbox).toHaveCount(1);
	});

	test('multiselect zpráv podporuje hromadné přečtení, přesun a smazání', async ({ page }) => {
		const flagRequests: string[] = [];
		const moveBodies: unknown[] = [];
		const deleteRequests: string[] = [];

		page.on('request', (request) => {
			const url = request.url();
			if (request.method() === 'PATCH' && /\/api\/v1\/messages\/msg-0[12]\/flags/.test(url)) {
				flagRequests.push(url);
			}
			if (request.method() === 'POST' && /\/api\/v1\/messages\/msg-0[34]\/move$/.test(url)) {
				moveBodies.push(request.postDataJSON());
			}
			if (request.method() === 'DELETE' && /\/api\/v1\/messages\/msg-0[56]$/.test(url)) {
				deleteRequests.push(url);
			}
		});

		await openApp(page, `/mail/${fixture.accountId}/${encodeURIComponent(fixture.folderName)}`);

		await page.getByRole('checkbox', { name: 'Vybrat zprávu Projektové podklady' }).check();
		await page
			.getByRole('checkbox', { name: 'Vybrat zprávu Testovací zpráva 2', exact: true })
			.check();
		await expect(page.getByText('2 vybrané zprávy')).toBeVisible();

		await page.getByRole('button', { name: 'Označit jako…', exact: true }).click();
		await page.getByRole('menuitem', { name: 'Přečtené', exact: true }).click();
		await expect(
			page.getByRole('status').filter({ hasText: 'Označeny 2 zprávy jako přečtené.' })
		).toBeVisible();
		expect(flagRequests).toHaveLength(2);
		expect(
			flagRequests.every((url) => url.includes('type=seen') && url.includes('value=true'))
		).toBe(true);

		await page
			.getByRole('checkbox', { name: 'Vybrat zprávu Testovací zpráva 3', exact: true })
			.check();
		await page
			.getByRole('checkbox', { name: 'Vybrat zprávu Testovací zpráva 4', exact: true })
			.check();
		await page.getByRole('button', { name: 'Přesunout vybrané' }).click();
		await page.getByRole('menuitem', { name: 'Archiv', exact: true }).click();
		await expect(
			page.getByRole('status').filter({ hasText: 'Přesunuty 2 zprávy do složky Archiv.' })
		).toBeVisible();
		expect(moveBodies).toEqual([{ folderRef: 'ARCHIVE' }, { folderRef: 'ARCHIVE' }]);
		await expect(page.locator('[role="row"][data-stable-id="msg-03"]')).toHaveCount(0);
		await expect(page.locator('[role="row"][data-stable-id="msg-04"]')).toHaveCount(0);

		await page
			.getByRole('checkbox', { name: 'Vybrat zprávu Testovací zpráva 5', exact: true })
			.check();
		await page
			.getByRole('checkbox', { name: 'Vybrat zprávu Testovací zpráva 6', exact: true })
			.check();
		await page.getByRole('button', { name: 'Smazat vybrané' }).click();
		await expect(page.getByRole('status').filter({ hasText: 'Smazány 2 zprávy.' })).toBeVisible();
		expect(deleteRequests).toHaveLength(2);
		await expect(page.locator('[role="row"][data-stable-id="msg-05"]')).toHaveCount(0);
		await expect(page.locator('[role="row"][data-stable-id="msg-06"]')).toHaveCount(0);
	});

	test('výběr zprávy oznámí dostupné hromadné akce a panel má roli toolbar', async ({ page }) => {
		await openApp(page, `/mail/${fixture.accountId}/${encodeURIComponent(fixture.folderName)}`);

		const bulkToolbar = page.getByRole('toolbar', { name: 'Hromadné akce', exact: true });
		await expect(bulkToolbar).toBeVisible();
		// Action buttons are absent until something is selected.
		await expect(bulkToolbar.getByRole('button', { name: 'Smazat vybrané' })).toHaveCount(0);

		await page.getByRole('checkbox', { name: 'Vybrat zprávu Projektové podklady' }).check();

		// First selection announces the available actions to screen readers.
		await expect(page.locator('#live-region')).toContainText('Hromadné akce nad seznamem');

		// The action buttons now live inside the labelled bulk toolbar.
		await expect(
			bulkToolbar.getByRole('button', { name: 'Označit jako…', exact: true })
		).toBeVisible();
		await expect(bulkToolbar.getByRole('button', { name: 'Smazat vybrané' })).toBeVisible();
	});

	test('hromadné označení nepřečtené přes dropdown Označit jako… pošle value=false', async ({
		page
	}) => {
		const flagRequests: string[] = [];
		page.on('request', (request) => {
			const url = request.url();
			if (request.method() === 'PATCH' && /\/api\/v1\/messages\/msg-0[12]\/flags/.test(url)) {
				flagRequests.push(url);
			}
		});

		await openApp(page, `/mail/${fixture.accountId}/${encodeURIComponent(fixture.folderName)}`);

		await page.getByRole('checkbox', { name: 'Vybrat zprávu Projektové podklady' }).check();
		await page
			.getByRole('checkbox', { name: 'Vybrat zprávu Testovací zpráva 2', exact: true })
			.check();

		await page.getByRole('button', { name: 'Označit jako…', exact: true }).click();
		await page.getByRole('menuitem', { name: 'Nepřečtené', exact: true }).click();

		await expect(
			page.getByRole('status').filter({ hasText: 'Označeny 2 zprávy jako nepřečtené.' })
		).toBeVisible();
		expect(flagRequests).toHaveLength(2);
		expect(
			flagRequests.every((url) => url.includes('type=seen') && url.includes('value=false'))
		).toBe(true);
	});

	test('smazání jedné zprávy klávesou Delete ohlásí její předmět', async ({ page }) => {
		await openApp(page, `/mail/${fixture.accountId}/${encodeURIComponent(fixture.folderName)}`);

		const row = page.locator(`[role="row"][data-stable-id="${fixture.stableId}"]`);
		await expect(row).toBeVisible();
		await row.focus();
		await row.press('Delete');

		// The single-delete outcome names which message was deleted, so a
		// screen-reader user hears what just disappeared (not a bare "deleted").
		await expect(
			page.getByRole('status').filter({ hasText: 'Zpráva smazána: Projektové podklady' })
		).toBeVisible();
		await expect(page.locator(`[role="row"][data-stable-id="${fixture.stableId}"]`)).toHaveCount(0);
	});

	test('hromadné smazání nepřečtených aktualizuje počet v nadpisu složky', async ({ page }) => {
		await openApp(page, `/mail/${fixture.accountId}/${encodeURIComponent(fixture.folderName)}`);

		// INBOX starts with 3 unread (msg-01/02/03) in the fixtures. The name is
		// the heading's own text, not an aria-label over hidden content: JAWS
		// has nothing to put its reading cursor on in a heading like that.
		const heading = page.getByRole('heading', { level: 1 });
		await expect(heading).toHaveAccessibleName('Doručené 3 nepřečtené');
		await expect(heading).not.toHaveAttribute('aria-label');

		// Deleting two unread messages must drop the heading badge immediately —
		// the trash move is async, so a server re-fetch would leave it stale.
		await page.getByRole('checkbox', { name: 'Vybrat zprávu Projektové podklady' }).check();
		await page
			.getByRole('checkbox', { name: 'Vybrat zprávu Testovací zpráva 2', exact: true })
			.check();
		await page.getByRole('button', { name: 'Smazat vybrané' }).click();

		await expect(page.getByRole('status').filter({ hasText: 'Smazány 2 zprávy.' })).toBeVisible();
		await expect(heading).toHaveAccessibleName('Doručené 1 nepřečtená');
	});

	/*
	 * Both bulk menus carry the defect the row actions menu was fixed for:
	 * bits-ui parks focus on the panel when the menu opens and only reaches the
	 * first item an `afterTick` later, and a screen reader reads the nameless
	 * container by reciting its contents (NVDA read out every item — heard
	 * 2026-09-02 on the row menu, whose cause is in the library and therefore
	 * shared). Asserted by counting focus events, since the settled state is
	 * the same either way and only the route to it differs.
	 */
	for (const menu of [
		{ trigger: 'Označit jako…', name: 'Označit jako…' },
		{ trigger: 'Přesunout vybrané', name: 'Přesunout vybrané' }
	]) {
		test(`hromadné menu ${menu.trigger} nedá fokus svému kontejneru`, async ({ page }) => {
			await openApp(page, `/mail/${fixture.accountId}/${encodeURIComponent(fixture.folderName)}`);
			await page.getByRole('checkbox', { name: 'Vybrat zprávu Projektové podklady' }).check();
			await expect(page.getByText('1 vybraná zpráva')).toBeVisible();

			const trigger = page.getByRole('button', { name: menu.trigger, exact: true });
			await trigger.focus();
			await waitForFocus(trigger);
			await page.evaluate(() => {
				const seen: string[] = [];
				(window as unknown as { __menuFocus: string[] }).__menuFocus = seen;
				document.addEventListener(
					'focusin',
					(e) => {
						const role = (e.target as HTMLElement | null)?.getAttribute?.('role');
						if (role === 'menu' || role === 'menuitem') seen.push(role);
					},
					true
				);
			});

			await page.keyboard.press('Enter');
			const panel = page.getByRole('menu');
			// Whichever item is first — the move menu lists folders, whose order
			// belongs to the folder store, not to this assertion.
			await expect(panel.getByRole('menuitem').first()).toBeFocused();
			await page.waitForTimeout(60);

			const focused = await page.evaluate(
				() => (window as unknown as { __menuFocus: string[] }).__menuFocus
			);
			expect(focused).not.toContain('menu');
			expect(focused).toContain('menuitem');
			await expect(panel).toHaveAccessibleName(menu.name);
		});
	}

	// The third menu with the same defect, and the only one reached from an open
	// message rather than from a selection — hence its own setup rather than a
	// third turn of the loop above.
	test('nabídka Přesunout v otevřené zprávě nedá fokus svému kontejneru', async ({ page }) => {
		await openApp(page, `/mail/${fixture.accountId}/${encodeURIComponent(fixture.folderName)}`);
		await page.locator(`[role="row"][data-stable-id="${fixture.moveStableId}"]`).click();
		await page.waitForURL(
			`**/mail/${fixture.accountId}/${encodeURIComponent(fixture.folderName)}/${encodeURIComponent(fixture.moveStableId)}`
		);

		// Opening a message parks focus in the body frame a frame later, so a
		// trigger focused inside that gap has it stolen back and the key lands
		// in the frame instead: the menu never opens. Let the move settle first.
		await waitForFocus(bodyFrame(page));

		const toolbar = page.getByRole('toolbar', { name: 'Akce se zprávami' });
		const trigger = toolbar.getByRole('button', { name: 'Přesunout', exact: true });
		await trigger.focus();
		await waitForFocus(trigger);
		await page.evaluate(() => {
			const seen: string[] = [];
			(window as unknown as { __menuFocus: string[] }).__menuFocus = seen;
			document.addEventListener(
				'focusin',
				(e) => {
					const role = (e.target as HTMLElement | null)?.getAttribute?.('role');
					if (role === 'menu' || role === 'menuitem') seen.push(role);
				},
				true
			);
		});

		await page.keyboard.press('Enter');
		const panel = page.getByRole('menu');
		await expect(panel.getByRole('menuitem').first()).toBeFocused();
		await page.waitForTimeout(60);

		const focused = await page.evaluate(
			() => (window as unknown as { __menuFocus: string[] }).__menuFocus
		);
		expect(focused).not.toContain('menu');
		expect(focused).toContain('menuitem');
		await expect(panel).toHaveAccessibleName('Přesunout');
	});

	test('nabídka Více v panelu zprávy nedá fokus svému kontejneru', async ({ page }) => {
		/*
		 * The fifth menu, and the one that shows why the handler had to stop being
		 * something a menu opts into. #372 and #373 fixed four panels by adding
		 * `focusFirstMenuItem` to each by hand; this one was never in either list,
		 * so it kept giving focus to its own container while the fix was described
		 * as complete. It even had the accessible name already — #372 cited it as
		 * the example the row menu was copying — which is exactly why nobody
		 * looked at it twice.
		 *
		 * It is fixed here by construction rather than by another call site:
		 * MenuContent installs the handler, so the question "did this menu
		 * remember?" no longer has a per-menu answer.
		 *
		 * It only renders below 640px, where the toolbar collapses its buttons
		 * into an overflow menu — which is the other half of why it was missed,
		 * and no reason to leave it broken: the window is resizable and the menu
		 * is a real one when it is there.
		 */
		await page.setViewportSize({ width: 600, height: 800 });
		await openApp(page, `/mail/${fixture.accountId}/${encodeURIComponent(fixture.folderName)}`);
		await page.locator(`[role="row"][data-stable-id="${fixture.moveStableId}"]`).click();
		await page.waitForURL(
			`**/mail/${fixture.accountId}/${encodeURIComponent(fixture.folderName)}/${encodeURIComponent(fixture.moveStableId)}`
		);

		// Opening a message parks focus in the body frame a frame later, so a
		// trigger focused inside that gap has it stolen back and the key lands
		// in the frame instead: the menu never opens. Let the move settle first.
		await waitForFocus(bodyFrame(page));

		const toolbar = page.getByRole('toolbar', { name: 'Akce se zprávami' });
		const trigger = toolbar.getByRole('button', { name: 'Více', exact: true });
		await trigger.focus();
		await waitForFocus(trigger);
		await page.evaluate(() => {
			const seen: string[] = [];
			(window as unknown as { __menuFocus: string[] }).__menuFocus = seen;
			document.addEventListener(
				'focusin',
				(e) => {
					const role = (e.target as HTMLElement | null)?.getAttribute?.('role');
					if (role === 'menu' || role === 'menuitem') seen.push(role);
				},
				true
			);
		});

		await page.keyboard.press('Enter');
		const panel = page.getByRole('menu');
		await expect(panel.getByRole('menuitem').first()).toBeFocused();
		await page.waitForTimeout(60);

		const focused = await page.evaluate(
			() => (window as unknown as { __menuFocus: string[] }).__menuFocus
		);
		expect(focused).not.toContain('menu');
		expect(focused).toContain('menuitem');
		await expect(panel).toHaveAccessibleName('Více');
	});
});

test.describe('Mail toolbar – šířka', () => {
	/*
	 * The labels go when they would not fit in the toolbar, whatever the window
	 * is. A 1366px window with the default sidebar and no reading pane is the
	 * case that broke: a window breakpoint kept the Czech labels there, which
	 * need more than the toolbar has, and scrolled the move button out of view.
	 * Folding the sidebar gives the toolbar room for them again.
	 */
	test('popisky se skryjí, když se do lišty nevejdou, a vrátí se, když ano', async ({ page }) => {
		await page.setViewportSize({ width: 1366, height: 768 });
		await setPrefs(page, { locale: 'cs', readingPane: 'off' });
		await openApp(
			page,
			`/mail/${fixture.accountId}/${encodeURIComponent(fixture.folderName)}/${encodeURIComponent(fixture.stableId)}`
		);

		const toolbar = page.getByRole('toolbar', { name: 'Akce se zprávami' });
		const replyLabel = toolbar.getByText('Odpovědět', { exact: true });
		const overflows = () => toolbar.evaluate((el) => el.scrollWidth > el.clientWidth);
		await expect(toolbar.getByRole('button', { name: 'Přesunout' })).toBeVisible();

		await expect(replyLabel).toHaveClass(/\bsr-only\b/);
		expect(await overflows()).toBe(false);

		await page.getByRole('button', { name: 'Zobrazit nebo skrýt podokno pošty' }).click();
		await expect(replyLabel).not.toHaveClass(/\bsr-only\b/);
		expect(await overflows()).toBe(false);
	});
});

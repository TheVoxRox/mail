import { readFileSync } from 'node:fs';
import { expect, test, type Page } from '@playwright/test';
import { bodyFrame, openApp, recordSeenWrites, setPrefs, waitForFocus } from '../e2e-helpers';

/*
 * Regression cover for the message-body iframe key bridge (lib/mail/mailFrame.ts).
 * The body renders in a script-sandboxed, opaque-origin iframe; a keydown inside
 * it never reaches the parent's global shortcut handler on its own. A hash-pinned
 * forwarder postMessages real keystrokes out so Delete, Ctrl+R, … keep working
 * even while the reader's focus is inside the message body.
 */

test.beforeEach(async ({ page }) => {
	await setPrefs(page, { locale: 'cs', readingPane: 'right', messageBodyView: 'html' });
});

async function openHtmlMessage(page: import('@playwright/test').Page) {
	await openApp(page, '/mail/1/INBOX');
	await page.locator('[role="row"][data-stable-id="msg-01"]').click();
	await page.waitForURL('**/mail/1/INBOX/msg-01');
	const frame = bodyFrame(page);
	await expect(frame).toBeVisible();
	/*
	 * Visible is not settled: opening a message parks focus in the frame a beat
	 * behind the navigation, and a test that takes focus away inside that gap
	 * has it stolen back — here without failing, because the frame forwards the
	 * keystroke to the parent anyway (mailFrame.ts). Measured three runs of
	 * three: focus <main> straight after waitForURL and it ends up on the frame
	 * regardless, so the "focus outside the body" test below silently became a
	 * copy of the one above it. waitForFocus is where that mechanism is written
	 * down, for every suite that opens a message.
	 */
	await waitForFocus(frame);
	return frame;
}

test('Delete s focusem uvnitř těla zprávy smaže otevřenou zprávu', async ({ page }) => {
	const deleteRequests: string[] = [];
	page.on('request', (r) => {
		if (r.method() === 'DELETE' && /\/api\/v1\/messages\/msg-01$/.test(r.url())) {
			deleteRequests.push(r.url());
		}
	});

	// No focus() call of its own: openHtmlMessage waits for the app to park focus
	// inside the frame, which is precisely the precondition this test is about.
	await openHtmlMessage(page);

	await page.keyboard.press('Delete');

	await page.waitForURL('**/mail/1/INBOX', { timeout: 5000 });
	expect(deleteRequests).toHaveLength(1);
});

/** The ids of the messages the page asks the backend to delete, in order. */
function recordDeletes(page: Page): string[] {
	const deleted: string[] = [];
	page.on('request', (r) => {
		const match = /\/api\/v1\/messages\/(msg-\d+)$/.exec(r.url());
		if (r.method() === 'DELETE' && match) deleted.push(match[1]);
	});
	return deleted;
}

/** What a key held down sends: a further `down` without an `up` is an auto-repeat. */
async function repeatDelete(page: Page, times: number) {
	for (let i = 0; i < times; i += 1) {
		await page.keyboard.down('Delete');
		await page.waitForTimeout(33);
	}
}

/*
 * A held Delete, first with the reading cursor in the body, then on a list row.
 * Deleting moves focus to the neighbouring row, so the repeats go on arriving
 * there: the body case needs the guard of both handlers, the row case that of
 * the row. Each ends with a fresh press, which deletes the row focus landed on.
 * It shows that only the repeats are dropped, and that every earlier keystroke
 * has been handled by the time the requests are counted.
 */
test('podržené Delete v těle zprávy smaže jednu zprávu, ne jednu za druhou', async ({ page }) => {
	const deleted = recordDeletes(page);
	await openHtmlMessage(page);

	await page.keyboard.down('Delete');
	await repeatDelete(page, 5);
	expect(deleted).toEqual(['msg-01']);
	// Whichever cell the opening click made the roving one, now in the next row.
	const next = page.locator(
		'[role="row"][data-stable-id="msg-02"] [data-cell-target][tabindex="0"]'
	);
	await waitForFocus(next);
	await repeatDelete(page, 5);
	await page.keyboard.up('Delete');
	expect(deleted).toEqual(['msg-01']);

	await waitForFocus(next);
	await page.keyboard.press('Delete');
	await expect(page.locator('[role="row"][data-stable-id="msg-02"]')).toHaveCount(0);
	expect(deleted).toEqual(['msg-01', 'msg-02']);
});

test('podržené Delete na řádku seznamu smaže jednu zprávu, ne jednu za druhou', async ({
	page
}) => {
	const deleted = recordDeletes(page);
	await openApp(page, '/mail/1/INBOX');

	// Focused without being opened: only the grid row handler can delete it.
	const row = page.locator('[role="row"][data-stable-id="msg-02"] [data-col="2"]');
	await expect(row).toBeVisible();
	await row.focus();
	await waitForFocus(row);

	await page.keyboard.down('Delete');
	const next = page.locator('[role="row"][data-stable-id="msg-03"] [data-col="2"]');
	await waitForFocus(next);
	await repeatDelete(page, 5);
	await page.keyboard.up('Delete');
	expect(deleted).toEqual(['msg-02']);

	await waitForFocus(next);
	await page.keyboard.press('Delete');
	await expect(page.locator('[role="row"][data-stable-id="msg-03"]')).toHaveCount(0);
	expect(deleted).toEqual(['msg-02', 'msg-03']);
});

test('Backspace s focusem uvnitř těla zprávy přesune otevřenou zprávu do archivu', async ({
	page
}) => {
	const moves: unknown[] = [];
	page.on('request', (r) => {
		if (r.method() === 'POST' && /\/api\/v1\/messages\/msg-01\/move$/.test(r.url())) {
			moves.push(r.postDataJSON());
		}
	});

	// As with Delete above: the precondition is the reading cursor in the frame,
	// which the frame relays out with nothing to cancel there first.
	await openHtmlMessage(page);

	await page.keyboard.press('Backspace');

	await page.waitForURL('**/mail/1/INBOX', { timeout: 5000 });
	expect(moves).toEqual([{ folderRef: 'ARCHIVE' }]);
	await expect(page.locator('[role="row"][data-stable-id="msg-01"]')).toHaveCount(0);
});

test('Ctrl+M s fokusem uvnitř těla zprávy spustí synchronizaci', async ({ page }) => {
	const syncTriggers: string[] = [];
	page.on('request', (r) => {
		if (r.method() === 'POST' && /\/api\/v1\/messages\/account\/1\/sync$/.test(r.url())) {
			syncTriggers.push(r.url());
		}
	});

	// The reading cursor in the frame, as after any open: the frame cancels the
	// key and relays it, and the parent synchronises as from anywhere else.
	await openHtmlMessage(page);

	await page.keyboard.press('Control+m');

	await expect(page.locator('#live-region')).toContainText('Synchronizace zahájena.');
	expect(syncTriggers).toHaveLength(1);
});

test('Backspace na fokusovaném řádku seznamu přesune tu zprávu do archivu', async ({ page }) => {
	const moved: string[] = [];
	page.on('request', (r) => {
		const match = /\/api\/v1\/messages\/(msg-\d+)\/move$/.exec(r.url());
		if (r.method() === 'POST' && match && r.postDataJSON()?.folderRef === 'ARCHIVE') {
			moved.push(match[1]);
		}
	});

	await openApp(page, '/mail/1/INBOX');

	// Focus the row without opening it, as the Delete test below does: no
	// message is open, so only the grid row handler can archive it.
	const row = page.locator('[role="row"][data-stable-id="msg-02"]');
	await expect(row).toBeVisible();
	await row.press('Backspace');

	await expect(row).toHaveCount(0);
	expect(moved).toEqual(['msg-02']);
});

/*
 * Ctrl+Q / Ctrl+U on a list row, as in Outlook's list. The row is focused
 * without being opened, like the Backspace test above: no message is open, so
 * only the grid row handler can act — the open-message handler, which used to
 * be the only one, reached nothing here and said nothing.
 */
test('Ctrl+U na fokusovaném řádku seznamu označí tu zprávu jako nepřečtenou', async ({ page }) => {
	const writes = recordSeenWrites(page);
	await openApp(page, '/mail/1/INBOX');

	const row = page.locator('[role="row"][data-stable-id="msg-04"]');
	await expect(row).toBeVisible();
	await expect(row.getByText('Nepřečtená.', { exact: true })).toHaveCount(0);
	await row.press('Control+u');

	await expect(page.locator('#live-region')).toContainText('Označeno jako nepřečtené.');
	await expect(row.getByText('Nepřečtená.', { exact: true })).toHaveCount(1);
	expect(writes).toEqual(['msg-04=false']);
	// Marked in place: the key opened nothing.
	expect(new URL(page.url()).pathname).toBe('/mail/1/INBOX');
});

test('Ctrl+Q na fokusovaném řádku seznamu označí tu zprávu jako přečtenou', async ({ page }) => {
	const writes = recordSeenWrites(page);
	await openApp(page, '/mail/1/INBOX');

	const row = page.locator('[role="row"][data-stable-id="msg-02"]');
	await expect(row.getByText('Nepřečtená.', { exact: true })).toHaveCount(1);
	await row.press('Control+q');

	await expect(page.locator('#live-region')).toContainText('Označeno jako přečtené.');
	await expect(row.getByText('Nepřečtená.', { exact: true })).toHaveCount(0);
	expect(writes).toEqual(['msg-02=true']);
	expect(new URL(page.url()).pathname).toBe('/mail/1/INBOX');
});

test('Ctrl+U na jiném řádku, než je otevřená zpráva, označí řádek, ne otevřenou zprávu', async ({
	page
}) => {
	/*
	 * Outlook marks what is selected in the list. Here the open message and the
	 * row in focus part as soon as the arrows move on, and the row claims the
	 * key before the open-message handler could take it.
	 */
	const writes = recordSeenWrites(page);
	await openHtmlMessage(page);

	const row = page.locator('[role="row"][data-stable-id="msg-05"]');
	await row.press('Control+u');

	await expect(row.getByText('Nepřečtená.', { exact: true })).toHaveCount(1);
	// Opening msg-01 marks it read on its own; whenever that write goes out, it
	// is the only one msg-01 gets — the key did not reach the open message.
	expect(writes.filter((write) => write !== 'msg-01=true')).toEqual(['msg-05=false']);
	expect(new URL(page.url()).pathname).toBe('/mail/1/INBOX/msg-01');
});

/*
 * The suites that press a key, click a link or load an image in the body prove
 * something about an installed app only while the page they run in carries the
 * app's policy (vite.config.ts): the frame inherits it. Served without one,
 * they passed while every release blocked the forwarder (audit F7).
 */
test('stránka e2e nese stejnou politiku obsahu jako zabalená aplikace', async ({ page }) => {
	const config = JSON.parse(readFileSync('src-tauri/tauri.conf.json', 'utf8')) as {
		app: { security: { csp: Record<string, string> } };
	};

	const response = await page.goto('/');
	const served = new Map(
		((await response?.headerValue('content-security-policy')) ?? '')
			.split(';')
			.map((directive) => directive.trim().split(' '))
			.map(([name, ...sources]) => [name, sources])
	);

	for (const [name, value] of Object.entries(config.app.security.csp)) {
		const sources = served.get(name) ?? [];
		const expected = value.split(' ');
		expect(sources.slice(0, expected.length), name).toEqual(expected);
		// Only the bootstrap script's hash may come on top, as Tauri adds it too.
		expect(sources.length - expected.length, name).toBe(name === 'script-src' ? 1 : 0);
	}
});

test('tělo zprávy: CSP zablokuje jiný než hash-připnutý skript', async ({ page }) => {
	await openHtmlMessage(page);

	// Take the exact srcdoc the app ships and graft an extra, NON-hash-pinned
	// inline script onto it. If the frame CSP is enforced, only the pinned
	// forwarder may run and the grafted script is blocked — so no message
	// arrives. This guards the "scripts blocked by hash mismatch" security claim.
	const evilRan = await page.evaluate(async () => {
		const real = document.querySelector('iframe')?.getAttribute('srcdoc') ?? '';
		const augmented = real.replace(
			'</head>',
			'<script>window.parent.postMessage("__EVIL__", "*")</scr' + 'ipt></head>'
		);
		return await new Promise<boolean>((resolve) => {
			let evil = false;
			function onMessage(event: MessageEvent) {
				// The probe is a sandboxed, allow-scripts frame → opaque origin.
				if (event.origin !== 'null') return;
				if (event.data === '__EVIL__') evil = true;
			}
			window.addEventListener('message', onMessage);
			const probe = document.createElement('iframe');
			probe.setAttribute('sandbox', 'allow-scripts');
			probe.srcdoc = augmented;
			probe.style.position = 'fixed';
			probe.style.left = '-9999px';
			probe.addEventListener('load', () => {
				setTimeout(() => {
					window.removeEventListener('message', onMessage);
					probe.remove();
					resolve(evil);
				}, 300);
			});
			document.body.appendChild(probe);
		});
	});

	expect(evilRan).toBe(false);
});

test('Delete s focusem na aplikaci (mimo tělo) zprávu stále smaže', async ({ page }) => {
	const deleteRequests: string[] = [];
	page.on('request', (r) => {
		if (r.method() === 'DELETE' && /\/api\/v1\/messages\/msg-01$/.test(r.url())) {
			deleteRequests.push(r.url());
		}
	});

	await openHtmlMessage(page);
	const main = page.locator('#main-content');
	await main.focus();
	// Confirm the app really gave focus up before the key goes out, so a future
	// theft fails here rather than passing as the wrong test.
	await waitForFocus(main);

	await page.keyboard.press('Delete');

	await page.waitForURL('**/mail/1/INBOX', { timeout: 5000 });
	expect(deleteRequests).toHaveLength(1);
});

/*
 * Counterpart to the open-message Delete tests above: on a focused list row a
 * MODIFIED Delete (Shift/Ctrl+Delete) must be a no-op, matching the plain-Delete
 * guard in the open-message handler (globalShortcuts.ts). Uses two rows so the
 * assertion is deterministic without a timeout — a plain Delete on a second row
 * both proves the handler is wired and flushes the queued modified keystrokes.
 */
test('Shift/Ctrl+Delete na fokusovaném řádku seznamu zprávu nesmaže', async ({ page }) => {
	const deletedIds: string[] = [];
	page.on('request', (r) => {
		const match = /\/api\/v1\/messages\/(msg-\d+)$/.exec(r.url());
		if (r.method() === 'DELETE' && match) deletedIds.push(match[1]);
	});

	await openApp(page, '/mail/1/INBOX');

	// Focus the row directly (a click would open the message and hand Delete to
	// the open-message handler instead of the grid row handler under test).
	const guarded = page.locator('[role="row"][data-stable-id="msg-02"]');
	await expect(guarded).toBeVisible();
	await guarded.press('Shift+Delete');
	await page.keyboard.press('Control+Delete');

	// Plain Delete on another row deletes it — and completing that round-trip is a
	// deterministic signal that the earlier modified keystrokes were processed.
	const control = page.locator('[role="row"][data-stable-id="msg-01"]');
	await control.press('Delete');
	await expect(control).toHaveCount(0);

	await expect(guarded).toBeVisible();
	expect(deletedIds).toEqual(['msg-01']);
});

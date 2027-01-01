import { expect, test, type Locator, type Page } from '@playwright/test';
import {
	expectNoFindings,
	insetOutlineContrast,
	openApp,
	setMockFlags,
	setPrefs,
	waitForFocus,
	wcagScan
} from './e2e-helpers';

test.beforeEach(async ({ page }) => {
	await setPrefs(page, { locale: 'cs', readingPane: 'right' });
});

/**
 * Moves the highlight with the arrow keys onto the suggestion that matches.
 * Moving is part of the gesture under test: Delete forgets a suggestion only
 * once the user has moved through the list, so a test cannot stay on the row
 * the list opens with.
 */
async function highlightSuggestion(page: Page, field: Locator, name: RegExp): Promise<void> {
	const options = page.getByRole('listbox', { name: 'Návrhy adres' }).getByRole('option');
	const index = (await options.allTextContents()).findIndex((text) => name.test(text));
	expect(index, `no suggestion matches ${name}`).toBeGreaterThanOrEqual(0);
	await field.press('ArrowDown');
	if (index === 0) await field.press('ArrowUp');
	for (let step = 1; step < index; step += 1) await field.press('ArrowDown');
	await expect(options.nth(index)).toHaveAttribute('aria-selected', 'true');
}

/**
 * Dispatches a paste on the focused element, with clipboard data shaped as
 * Edge 155 hands it over (measured): every file, an image on the clipboard
 * among them, is in `files` and in `items`, and only a file copied in
 * Explorer has a file system entry. A DataTransfer built in a page cannot
 * hold an entry, so the data is a stand-in. Resolves to whether the paste was
 * left to the browser, that is, not cancelled.
 */
async function paste(
	page: Page,
	files: { name: string; type: string; content: string; fromFileSystem: boolean }[]
): Promise<boolean> {
	return page.evaluate((specs) => {
		const fileObjects = specs.map(
			(spec) => new File([spec.content], spec.name, { type: spec.type })
		);
		const clipboardData = {
			files: fileObjects,
			items: specs.map((spec, index) => ({
				kind: 'file',
				type: spec.type,
				getAsFile: () => fileObjects[index],
				webkitGetAsEntry: () => (spec.fromFileSystem ? { isFile: true } : null)
			})),
			getData: () => ''
		};
		const event = new ClipboardEvent('paste', { bubbles: true, cancelable: true });
		Object.defineProperty(event, 'clipboardData', { value: clipboardData });
		return (document.activeElement ?? document.body).dispatchEvent(event);
	}, files);
}

test.describe('Compose', () => {
	test('sidebar používá tlačítko Nová zpráva a Ctrl+N otevře compose', async ({ page }) => {
		await openApp(page, '/mail/1/INBOX');

		const sidebar = page.getByRole('region', { name: 'Podokno pošty' });
		await expect(sidebar.getByRole('link', { name: /Nová zpráva/ })).toHaveCount(0);

		await sidebar.getByRole('button', { name: 'Nová zpráva Ctrl+N' }).click();
		await page.waitForURL('**/compose');
		await expect(page.getByRole('heading', { level: 1, name: 'Nová zpráva' })).toBeVisible();

		await openApp(page, '/mail/1/INBOX');
		await page.locator('body').dispatchEvent('keydown', {
			key: 'n',
			code: 'KeyN',
			ctrlKey: true,
			bubbles: true,
			cancelable: true
		});
		await page.waitForURL('**/compose');
		await expect(page.getByRole('heading', { level: 1, name: 'Nová zpráva' })).toBeVisible();
	});

	test('composer se nepředstaví dvakrát, než se dojde ke Komu', async ({ page }) => {
		/*
		 * Ctrl+N used to say "Nová zpráva" twice before the To field: the <main>
		 * landmark is named after the route title ("Pošta – Nová zpráva") and the
		 * <form> inside it carried aria-label="Nová zpráva", which made it a second
		 * landmark whose whole name was the <h1> immediately inside it. Found by
		 * NVDA listening on 2026-09-03.
		 *
		 * The name is what makes a <form> a landmark, so dropping it removes the
		 * landmark rather than leaving an unnamed one — which is the point: the
		 * composer is the whole of main here, so a region spanning exactly main
		 * adds a navigation target that goes nowhere new. The contact form keeps
		 * its name for a reason that does not apply here: there the landmark
		 * carries an aria-describedby hint (see a11y.e2e.ts).
		 */
		await openApp(page, '/compose');

		await expect(page.getByRole('main', { name: 'Pošta – Nová zpráva' })).toBeVisible();
		await expect(page.getByRole('heading', { level: 1, name: 'Nová zpráva' })).toBeVisible();
		// No third one. Asserted over every form landmark rather than the name, so
		// re-introducing it under any wording has to be a deliberate choice.
		await expect(page.getByRole('form')).toHaveCount(0);
	});

	test('nová zpráva fokusuje Komu a reply fokusuje tělo zprávy', async ({ page }) => {
		await openApp(page, '/compose');
		await expect(page.locator('#compose-to')).toBeFocused();

		await openApp(page, '/compose?reply=msg-01&all=0');
		await expect(page.locator('#compose-body')).toBeFocused();
		await expect(page.locator('#compose-subject')).toHaveValue(/Re:/);
	});

	for (const query of ['reply=msg-01&all=0', 'forward=msg-01']) {
		test(`${query}: psaní v těle začne nad citací`, async ({ page }) => {
			await openApp(page, `/compose?${query}`);

			const body = page.locator('#compose-body');
			await expect(body).toHaveValue(/^\n\n--- /);
			await body.press('A');
			await expect(body).toHaveValue(/^A\n\n--- /);
		});
	}

	test('psaní v nové zprávě začne nad podpisem, i po změně účtu Od', async ({ page }) => {
		for (const [id, signature] of [
			[1, 'Jan Novák'],
			[2, 'VoxRox']
		] as const) {
			// The mock keeps accounts for as long as the page lives.
			if (id === 1) await openApp(page, '/settings/accounts/1');
			else await page.locator('a[href="/settings/accounts/2"]').first().click();
			await page.locator('#acc-signature').fill(signature);
			await page
				.getByRole('checkbox', { name: 'Vkládat podpis automaticky do nových zpráv' })
				.check();
			await page.getByRole('button', { name: 'Uložit změny' }).click();
			await page.waitForURL('**/settings/accounts');
		}
		await page.getByRole('heading', { level: 1 }).first().waitFor();
		await page.keyboard.press('Control+1');
		await page.waitForURL('**/mail/**');
		await page.keyboard.press('Control+n');

		const body = page.locator('#compose-body');
		await expect(body).toHaveValue('\n\n-- \nJan Novák');
		await page.locator('#compose-from').selectOption('2');
		await expect(body).toHaveValue('\n\n-- \nVoxRox');
		await body.press('A');
		await expect(body).toHaveValue('A\n\n-- \nVoxRox');
		await page.locator('#compose-from').selectOption('1');
		await expect(body).toHaveValue('A\n\n-- \nJan Novák');
		await body.press('B');
		await expect(body).toHaveValue('AB\n\n-- \nJan Novák');
	});

	/*
	 * Markdown is rendered by the backend on send, so the composer never shows the
	 * formatting — this hint is the only place the feature is discoverable. It has
	 * to reach a screen reader, hence the accessible-description assertion rather
	 * than a check that the text is merely on screen.
	 */
	test('tělo zprávy má nápovědu k formátování ve své přístupné popisce', async ({ page }) => {
		await openApp(page, '/compose');

		const body = page.locator('#compose-body');
		await expect(body).toHaveAccessibleDescription(/formátovat/);
		await expect(page.locator('#compose-body-hint')).toHaveText(
			'Text můžete formátovat: **tučně**, # nadpis, - odrážka.'
		);
	});

	/*
	 * The compose fields draw `focusRingInset`, which is painted inside the box.
	 * With no horizontal padding the caret at the start of an empty field sat on
	 * the ring's left edge and testers could not see it. Measured as padding
	 * rather than in pixels on screen because the caret blinks.
	 */
	test('textová pole compose mají odstup, aby kurzor nesplynul s focus ringem', async ({
		page
	}) => {
		await openApp(page, '/compose');
		await expect(page.locator('#compose-body')).toBeVisible();

		const ids = ['compose-to', 'compose-cc', 'compose-bcc', 'compose-subject', 'compose-body'];
		const paddings = await page.evaluate(
			(fieldIds) =>
				fieldIds.map((id) => {
					const field = document.getElementById(id);
					return field ? parseFloat(getComputedStyle(field).paddingLeft) : null;
				}),
			ids
		);

		// The ring is 2px; the caret needs clear space beyond it.
		for (const [index, padding] of paddings.entries()) {
			expect(padding, ids[index]).toBeGreaterThanOrEqual(6);
		}
	});

	test('forward prefill doplní Fwd předmět a citované tělo', async ({ page }) => {
		await openApp(page, '/compose?forward=msg-01');

		// A forward has no recipient yet, so it starts where one is typed.
		await expect(page.locator('#compose-to')).toBeFocused();
		await expect(page.locator('#compose-subject')).toHaveValue('Fwd: Projektové podklady');
		await expect(page.locator('#compose-body')).toHaveValue(
			/\n\n--- Přeposlaná zpráva ---\nText zprávy Projektové podklady/
		);
	});

	test('forward přenese přílohy původní zprávy a odešle je', async ({ page }) => {
		// The backend's forward prefill holds only the quoted body; the composer
		// downloads the original's attachments itself, as it does for a draft.
		// It did not, so a forward left every attachment behind.
		const sendBodies: unknown[] = [];
		page.on('request', (request) => {
			if (
				request.method() === 'POST' &&
				request.url().includes('/api/v1/messages/account/1/send')
			) {
				sendBodies.push(request.postDataJSON());
			}
		});

		await openApp(page, '/compose?forward=msg-01');

		await expect(page.getByRole('grid', { name: 'Přílohy' }).getByText('brief.pdf')).toBeVisible();
		await page.locator('#compose-to').fill('forward-recipient@example.com');
		await page.getByRole('button', { name: 'Odeslat' }).click();

		await page.waitForURL('**/mail/1/INBOX');
		expect(sendBodies).toHaveLength(1);
		expect(sendBodies[0]).toMatchObject({
			subject: 'Fwd: Projektové podklady',
			attachments: [
				{
					fileName: 'brief.pdf',
					contentType: 'application/pdf',
					base64Data: Buffer.from('fixture attachment').toString('base64')
				}
			]
		});
	});

	test('reply prefill doplní adresáta, Re, citaci a reply hlavičky do draftu', async ({ page }) => {
		const draftBodies: unknown[] = [];
		page.on('request', (request) => {
			if (request.method() === 'POST' && request.url().includes('/api/v1/accounts/1/drafts')) {
				draftBodies.push(request.postDataJSON());
			}
		});

		await openApp(page, '/compose?reply=msg-01&all=0');

		await expect(page.getByText('Jana Novak <jana@example.com>')).toBeVisible();
		await expect(page.locator('#compose-subject')).toHaveValue('Re: Projektové podklady');
		await expect(page.locator('#compose-body')).toHaveValue(
			/\n\n--- Původní zpráva ---\nText zprávy Projektové podklady/
		);

		await page.getByRole('button', { name: 'Uložit koncept' }).click();
		await page.waitForURL('**/mail/1/INBOX');

		expect(draftBodies).toHaveLength(1);
		expect(draftBodies[0]).toMatchObject({
			to: 'Jana Novak <jana@example.com>',
			subject: 'Re: Projektové podklady',
			body: expect.stringContaining('--- Původní zpráva ---\nText zprávy Projektové podklady'),
			inReplyTo: '<msg-01@example.com>',
			references: '<msg-01@example.com>'
		});
	});

	test('draft prefill načte existující koncept a při uložení ho nahradí', async ({ page }) => {
		const draftPosts: string[] = [];
		page.on('request', (request) => {
			if (request.method() === 'POST' && request.url().includes('/api/v1/accounts/1/drafts')) {
				draftPosts.push(request.url());
			}
		});

		await openApp(page, '/compose?draft=draft-42');

		await expect(page.locator('#compose-body')).toBeFocused();
		await expect(page.getByText('tester@example.com', { exact: true })).toBeVisible();
		await expect(page.locator('#compose-subject')).toHaveValue('Rozepsaný koncept');
		// The composer is a plain-text editor; the HTML draft body is flattened on prefill.
		await expect(page.locator('#compose-body')).toHaveValue('HTML obsah pro Rozepsaný koncept.');

		await page.locator('#compose-body').fill('Upravený text existujícího konceptu.');
		await page.getByRole('button', { name: 'Uložit koncept' }).click();
		await page.waitForURL('**/mail/1/INBOX');

		expect(draftPosts).toHaveLength(1);
		expect(new URL(draftPosts[0]).searchParams.get('replaces')).toBe('draft-42');
	});

	/*
	 * A picture sent without a file name is in the text and not among the files.
	 * The composer holds plain text, so the first save replaced the draft on the
	 * server with one that had no picture, and said nothing.
	 */
	test('koncept s obrázkem bez názvu ho po úpravě uloží jako přílohu', async ({ page }) => {
		const PICTURE = 'R0lGODlhAQABAAAAACH5BAEKAAEALAAAAAABAAEAAAICTAEAOw==';
		await page.addInitScript((data) => {
			const origFetch = window.fetch;
			window.fetch = async (input: RequestInfo | URL, init?: RequestInit) => {
				const url = input instanceof Request ? input.url : String(input);
				const response = await origFetch(input, init);
				if (!/\/content(\?|$)/.test(url)) return response;
				const content = `<p>Text.</p><img src="data:image/gif;base64,${data}">`;
				return Response.json({ ...(await response.json()), content });
			};
		}, PICTURE);
		const saved = page.waitForRequest(
			(request) =>
				request.method() === 'POST' && request.url().includes('/api/v1/accounts/1/drafts')
		);

		await openApp(page, '/compose?draft=draft-42');
		await expect(page.locator('#compose-body')).toHaveValue('Text.');
		await expect(
			page.getByRole('grid', { name: 'Přílohy' }).getByText('image001.gif')
		).toBeVisible();
		await page.locator('#compose-body').fill('Upravený text.');
		await page.getByRole('button', { name: 'Uložit koncept' }).click();

		expect((await saved).postDataJSON()).toMatchObject({
			body: 'Upravený text.',
			attachments: [{ fileName: 'image001.gif', contentType: 'image/gif', base64Data: PICTURE }]
		});
	});

	/**
	 * Opens draft-42, saves an edit and goes back to it, as a user does who opens
	 * the revision again from a Drafts list that shows the newer save's row only
	 * once the backend has stored it (IMAP/SMTP audit B1-26). The mock stores at
	 * once and drops draft-42, so only the compose session can open what was saved.
	 * With `fromAccount`, the save goes from that account.
	 */
	async function saveEditAndReopen(
		page: Page,
		fromAccount?: string
	): Promise<{ newest: string; posts: URL[] }> {
		const posts: URL[] = [];
		const draftSave = /\/api\/v1\/accounts\/\d+\/drafts(\?|$)/;
		page.on('request', (request) => {
			if (request.method() !== 'POST') return;
			if (draftSave.test(request.url()) || request.url().includes('/send')) {
				posts.push(new URL(request.url()));
			}
		});
		await openApp(page, '/compose?draft=draft-42');
		await expect(page.locator('#compose-body')).toHaveValue('HTML obsah pro Rozepsaný koncept.');

		if (fromAccount) await page.locator('#compose-from').selectOption(fromAccount);
		await page.locator('#compose-body').fill('Naposledy uložený text.');
		const saved = page.waitForResponse(
			(response) => response.request().method() === 'POST' && draftSave.test(response.url())
		);
		await page.getByRole('button', { name: 'Uložit koncept' }).click();
		const { stableId } = (await (await saved).json()) as { stableId: string };
		await page.waitForURL('**/mail/**');

		await page.goBack();
		await page.waitForURL('**/compose?draft=draft-42');
		return { newest: stableId, posts };
	}

	/*
	 * The backend refuses a subject over 500 characters, in a send and in a
	 * draft save alike. The send failed with a message naming no limit, and
	 * every autosave failed the same way. Now neither goes out: the status
	 * says why autosave holds off, Send and Save draft say it at the subject,
	 * and the edit that brings it back under the limit saves again.
	 */
	test('předmět přes limit neodešle ani neuloží a řekne to u pole', async ({ page }) => {
		const draftSave = /\/api\/v1\/accounts\/\d+\/drafts(\?|$)/;
		const posts: string[] = [];
		page.on('request', (request) => {
			if (request.method() !== 'POST') return;
			if (draftSave.test(request.url()) || request.url().includes('/send')) {
				posts.push(request.url());
			}
		});
		await openApp(page, '/compose?draft=draft-42');
		const subject = page.locator('#compose-subject');
		await expect(subject).toHaveValue('Rozepsaný koncept');
		await expect(subject).not.toHaveAttribute('maxlength');

		await subject.fill('a'.repeat(501));
		await expect(
			page.getByRole('main').getByText('Koncept se neukládá, předmět má víc než 500 znaků.')
		).toBeVisible();
		await page.waitForTimeout(4_000);
		expect(posts).toHaveLength(0);

		const tooLong = 'Předmět má 501 znaků, může mít nejvýš 500.';
		await page.getByRole('button', { name: 'Odeslat' }).click();
		await expect(page.getByRole('alert').filter({ hasText: tooLong })).toBeVisible();
		await expect(subject).toBeFocused();
		expect(posts).toHaveLength(0);

		await page.getByRole('button', { name: 'Uložit koncept' }).click();
		await expect(page.getByRole('alert').filter({ hasText: tooLong })).toBeVisible();
		await expect(subject).toBeFocused();
		expect(posts).toHaveLength(0);

		// Back at the limit: the error goes and the draft saves again.
		await subject.press('Backspace');
		await expect(page.getByRole('alert').filter({ hasText: tooLong })).toHaveCount(0);
		await expect.poll(() => posts.length, { timeout: 10_000 }).toBe(1);
	});

	test('znovu otevřená revize, kterou uložení nahradilo, ukáže naposledy uložený text a naváže na něj', async ({
		page
	}) => {
		const { newest, posts } = await saveEditAndReopen(page);

		await expect(page.locator('#compose-body')).toHaveValue('Naposledy uložený text.');
		await expect(page.locator('#compose-subject')).toHaveValue('Rozepsaný koncept');
		await page.locator('#compose-body').fill('Pokračování po znovuotevření.');
		await page.getByRole('button', { name: 'Uložit koncept' }).click();
		await page.waitForURL('**/mail/1/INBOX');

		expect(posts).toHaveLength(2);
		expect(posts[1].searchParams.get('replaces')).toBe(newest);
	});

	test('znovu otevřená revize se neodešle jako koncept na serveru, ale z polí', async ({
		page
	}) => {
		const { newest, posts } = await saveEditAndReopen(page);
		await expect(page.locator('#compose-body')).toHaveValue('Naposledy uložený text.');

		// The newest save may still be waiting for the server, so an untouched send
		// rebuilds the message from the fields instead of sending a draft as-is.
		await page.getByRole('button', { name: 'Odeslat' }).click();
		await page.waitForURL('**/mail/1/INBOX');

		const send = posts.at(-1);
		expect(send?.pathname).toBe('/api/v1/messages/account/1/send');
		expect(send?.searchParams.get('supersedesDraftId')).toBe(newest);
	});

	test('znovu otevřená revize se uloží z účtu, ze kterého šlo poslední uložení', async ({
		page
	}) => {
		const { newest, posts } = await saveEditAndReopen(page, '2');

		await expect(page.locator('#compose-from')).toHaveValue('2');
		await page.locator('#compose-body').fill('Pokračování z druhého účtu.');
		await page.getByRole('button', { name: 'Uložit koncept' }).click();
		await page.waitForURL('**/mail/**');

		expect(posts).toHaveLength(2);
		expect(posts[0].pathname).toBe('/api/v1/accounts/2/drafts');
		expect(posts[1].pathname).toBe('/api/v1/accounts/2/drafts');
		expect(posts[1].searchParams.get('replaces')).toBe(newest);
	});

	test('odešle novou zprávu přes MSW API a vrátí se do inboxu', async ({ page }) => {
		await openApp(page, '/compose');

		await expect(page.getByRole('heading', { level: 1, name: 'Nová zpráva' })).toBeVisible();
		await expect(page.getByRole('region', { name: 'Podokno pošty' })).toBeVisible();

		await page.locator('#compose-to').fill('recipient@example.com');
		await page.locator('#compose-subject').fill('E2E odeslání');
		await page.locator('#compose-body').fill('Tělo testovací zprávy.');
		await page.getByRole('button', { name: 'Odeslat' }).click();

		await page.waitForURL('**/mail/1/INBOX');
		await expect(page.getByRole('heading', { name: 'Doručené' })).toBeVisible();
	});

	test('zmínka přílohy bez přílohy otevře potvrzení: Zrušit neodešle, potvrzení odešle', async ({
		page
	}) => {
		let sendRequests = 0;
		page.on('request', (request) => {
			if (request.method() === 'POST' && request.url().includes('/send')) sendRequests += 1;
		});

		await openApp(page, '/compose');

		await page.locator('#compose-to').fill('recipient@example.com');
		await page.locator('#compose-subject').fill('Faktura');
		await page.locator('#compose-body').fill('Posílám fakturu v příloze.');
		await page.getByRole('button', { name: 'Odeslat' }).click();

		const dialog = page.getByRole('dialog', { name: 'Odeslat bez přílohy?' });
		await expect(dialog).toBeVisible();
		await dialog.getByRole('button', { name: 'Zrušit' }).click();
		await expect(dialog).toHaveCount(0);

		// Cancel keeps the composer intact and nothing was sent.
		await expect(page.getByRole('heading', { level: 1, name: 'Nová zpráva' })).toBeVisible();
		await expect(page.locator('#compose-body')).toHaveValue('Posílám fakturu v příloze.');
		expect(sendRequests).toBe(0);

		await page.getByRole('button', { name: 'Odeslat' }).click();
		await expect(dialog).toBeVisible();
		await dialog.getByRole('button', { name: 'Odeslat bez přílohy' }).click();

		await page.waitForURL('**/mail/1/INBOX');
		expect(sendRequests).toBe(1);
	});

	test('zpráva s připojenou přílohou se odešle bez potvrzovacího dialogu', async ({ page }) => {
		await openApp(page, '/compose');

		await page.locator('#compose-to').fill('recipient@example.com');
		await page.locator('#compose-subject').fill('Faktura');
		await page.locator('#compose-body').fill('Posílám fakturu v příloze.');
		await page.locator('input[type="file"]').setInputFiles({
			name: 'faktura.txt',
			mimeType: 'text/plain',
			buffer: Buffer.from('Obsah faktury')
		});
		await expect(
			page.getByRole('grid', { name: 'Přílohy' }).getByText('faktura.txt')
		).toBeVisible();

		await page.getByRole('button', { name: 'Odeslat' }).click();

		await page.waitForURL('**/mail/1/INBOX');
		await expect(page.getByRole('dialog', { name: 'Odeslat bez přílohy?' })).toHaveCount(0);
	});

	test('odeslání bez příjemce zobrazí chybu u pole Komu a zůstane na compose', async ({ page }) => {
		await openApp(page, '/compose');

		await page.locator('#compose-subject').fill('Bez příjemce');
		await page.locator('#compose-body').fill('Tato zpráva nesmí odejít.');
		await page.getByRole('button', { name: 'Odeslat' }).click();

		await page.waitForURL('**/compose');
		await expect(page.locator('#compose-to')).toHaveAttribute('aria-invalid', 'true');
		await expect(page.locator('#compose-to')).toHaveAttribute(
			'aria-describedby',
			'compose-to-error'
		);
		await expect(page.locator('#compose-to-error')).toContainText('Vyplňte adresu příjemce.');
		await expect(page.locator('#compose-body')).toHaveValue('Tato zpráva nesmí odejít.');
	});

	test('neplatná adresa v Komu se označí u adresního pole', async ({ page }) => {
		await openApp(page, '/compose');

		await page.locator('#compose-to').fill('neplatna-adresa');
		await page.locator('#compose-subject').fill('Neplatný příjemce');
		await page.locator('#compose-body').fill('Tato zpráva nesmí odejít.');
		await page.getByRole('button', { name: 'Odeslat' }).click();

		await page.waitForURL('**/compose');
		await expect(page.locator('#compose-to')).toHaveAttribute('aria-invalid', 'true');
		await expect(page.locator('#compose-to-error')).toContainText(
			'Adresa neplatna-adresa není platná. Zadejte ji ve tvaru jmeno@domena.cz.'
		);
		await expect(page.locator('#compose-body')).toHaveValue('Tato zpráva nesmí odejít.');
	});

	test('autocomplete adresátů vloží e-mail kontaktu do pole Komu', async ({ page }) => {
		await openApp(page, '/compose');

		await page.locator('#compose-to').fill('jana');
		const suggestions = page.getByRole('listbox', { name: 'Návrhy adres' });
		await expect(suggestions).toBeVisible();
		await suggestions.getByRole('option', { name: /jana@example\.com/ }).click();

		await expect(page.getByText('jana@example.com')).toBeVisible();
		await expect(page.locator('#compose-to')).toHaveValue('');
	});

	test('našeptávač nabídne adresu z historie a řekne, že není v kontaktech', async ({ page }) => {
		await openApp(page, '/compose');

		await page.locator('#compose-to').fill('jan');
		const suggestions = page.getByRole('listbox', { name: 'Návrhy adres' });
		await expect(suggestions).toBeVisible();

		// jan.dvorak je jen v historii — v adresáři žádný takový kontakt není.
		// Označení musí být součástí přístupného jména položky, ne vizuál vedle
		// ní: v listboxu odečítač čte jméno option, takže odznak mimo tlačítko
		// (nebo skrytý před stromem přístupnosti) by uživatel nikdy neslyšel.
		const historyOption = suggestions.getByRole('option', {
			name: /jan\.dvorak@example\.com.*není v kontaktech/
		});
		await expect(historyOption).toBeVisible();

		// jana@example.com má kontakt i záznam v historii — server je slučuje,
		// takže se smí objevit právě jednou a bez označení.
		await expect(suggestions.getByRole('option', { name: /jana@example\.com/ })).toHaveCount(1);
		await expect(
			suggestions.getByRole('option', { name: /jana@example\.com.*není v kontaktech/ })
		).toHaveCount(0);

		// no-reply@example.com je v historii taky, ale robotí adresy se nenabízejí.
		await expect(suggestions.getByRole('option', { name: /no-reply/ })).toHaveCount(0);

		await historyOption.click();
		await expect(page.getByText('jan.dvorak@example.com')).toBeVisible();
	});

	test('Delete po pohybu šipkou zapomene návrh z historie a zvýraznění přejde na další', async ({
		page
	}) => {
		await openApp(page, '/compose');

		const to = page.locator('#compose-to');
		await to.fill('jan');
		const suggestions = page.getByRole('listbox', { name: 'Návrhy adres' });
		const dvorak = suggestions.getByRole('option', { name: /jan\.dvorak@example\.com/ });
		await expect(dvorak).toBeVisible();

		await highlightSuggestion(page, to, /jan\.dvorak@example\.com/);
		const before = await to.getAttribute('aria-activedescendant');
		await to.press('Delete');

		await expect(page.locator('#live-region')).toContainText(
			'Odebráno z návrhů: jan.dvorak@example.com'
		);
		await expect(dvorak).toHaveCount(0);
		// Zvýraznění zůstane na stejném místě, tedy na návrhu, který nastoupil za
		// zapomenutý. Id aktivní položky se přitom změní: se stejným id by
		// odečítač nový návrh nepřečetl.
		await expect(to).not.toHaveAttribute('aria-activedescendant', before ?? '');
		const activeId = await to.getAttribute('aria-activedescendant');
		await expect(page.locator(`#${activeId}`)).toHaveAccessibleName(/jan\.kral@example\.com/);
		// Klávesa nic nesmazala z pole ani nevložila adresu.
		await expect(to).toHaveValue('jan');
		await expect(to).toBeFocused();

		// Server ho zapomněl: nový dotaz nabídne jen druhý návrh.
		await to.fill('jan.');
		await expect(suggestions.getByRole('option', { name: /jan\.kral@example\.com/ })).toBeVisible();
		await expect(dvorak).toHaveCount(0);
	});

	test('Delete bez pohybu šipkou ani s kurzorem uvnitř textu návrh nezapomene', async ({
		page
	}) => {
		await openApp(page, '/compose');

		const to = page.locator('#compose-to');
		await to.fill('jan.d');
		const suggestions = page.getByRole('listbox', { name: 'Návrhy adres' });
		const dvorak = suggestions.getByRole('option', { name: /jan\.dvorak@example\.com/ });
		await expect(dvorak).toHaveAttribute('aria-selected', 'true');

		// Seznam se otevřel se zvýrazněným prvním návrhem, ale uživatel se v něm
		// nepohnul: klávesa nesmí odebrat návrh, který neslyšel.
		await to.press('Delete');
		await expect(dvorak).toBeVisible();
		await expect(to).toHaveValue('jan.d');

		// Po pohybu šipkou, ale s kurzorem uvnitř textu, maže Delete znak jako vždy.
		await to.press('ArrowDown');
		await to.press('Home');
		await to.press('Delete');
		await expect(to).toHaveValue('an.d');

		await expect(page.locator('#live-region')).not.toContainText('Odebráno z návrhů');
		await to.fill('jan.d');
		await expect(dvorak).toBeVisible();
	});

	test('Delete na návrhu z Kontaktů nic neodebere a řekne, kde se odebírá', async ({ page }) => {
		await openApp(page, '/compose');

		const to = page.locator('#compose-to');
		await to.fill('jana');
		const jana = page
			.getByRole('listbox', { name: 'Návrhy adres' })
			.getByRole('option', { name: /jana@example\.com/ });
		await expect(jana).toBeVisible();

		await highlightSuggestion(page, to, /jana@example\.com/);
		await to.press('Delete');

		await expect(page.locator('#live-region')).toContainText(
			'Tento návrh je z Kontaktů, odebrat ho jde tam.'
		);
		await expect(jana).toBeVisible();
		await expect(to).toHaveValue('jana');
	});

	test('křížek u návrhu z historie ho zapomene myší a adresu nevloží', async ({ page }) => {
		await openApp(page, '/compose');

		const to = page.locator('#compose-to');
		await to.fill('jan');
		const kral = page
			.getByRole('listbox', { name: 'Návrhy adres' })
			.getByRole('option', { name: /jan\.kral@example\.com/ });
		await expect(kral).toBeVisible();

		await kral.locator('[title="Odebrat z návrhů"]').click();

		await expect(page.locator('#live-region')).toContainText(
			'Odebráno z návrhů: jan.kral@example.com'
		);
		await expect(kral).toHaveCount(0);
		// Klik na křížek nesmí zároveň vybrat návrh, který odebírá.
		await expect(page.getByRole('button', { name: 'Odebrat jan.kral@example.com' })).toHaveCount(0);
		await expect(to).toHaveValue('jan');
		await expect(to).toBeFocused();
	});

	test('když se zapomenutí nepovede, návrh zůstane a chyba se ohlásí', async ({ page }) => {
		await openApp(page, '/compose');
		await page.waitForFunction(
			() => typeof window.__MAIL_MSW__?.failNextHistoryForget === 'function'
		);
		await page.evaluate(() => window.__MAIL_MSW__?.failNextHistoryForget());

		const to = page.locator('#compose-to');
		await to.fill('jan');
		const dvorak = page
			.getByRole('listbox', { name: 'Návrhy adres' })
			.getByRole('option', { name: /jan\.dvorak@example\.com/ });
		await expect(dvorak).toBeVisible();

		await highlightSuggestion(page, to, /jan\.dvorak@example\.com/);
		await to.press('Delete');

		await expect(page.getByRole('alert')).toContainText(
			'Návrh jan.dvorak@example.com se nepodařilo odebrat.'
		);
		await expect(dvorak).toBeVisible();
		await expect(page.locator('#live-region')).not.toContainText('Odebráno z návrhů');
	});

	test('Escape v poli adresátů zavře jen našeptávač, další Escape teprve zahazuje', async ({
		page
	}) => {
		await openApp(page, '/compose');

		await page.locator('#compose-to').fill('jana');
		const suggestions = page.getByRole('listbox', { name: 'Návrhy adres' });
		await expect(suggestions).toBeVisible();

		await page.keyboard.press('Escape');
		await expect(suggestions).toHaveCount(0);
		await expect(page.getByRole('dialog', { name: 'Zahodit rozepsanou zprávu?' })).toHaveCount(0);

		await page.keyboard.press('Escape');
		await expect(page.getByRole('dialog', { name: 'Zahodit rozepsanou zprávu?' })).toBeVisible();
	});

	test('přílohu lze přidat a odebrat přístupným tlačítkem, obojí se ohlásí', async ({ page }) => {
		// Neither step moves anything a screen reader follows by itself: the file
		// dialog hands focus back to the add button, and the removed chip took
		// the focused button with it, which dropped focus on <body>. Both are
		// announced, and a removal lands on the add button — handed straight
		// over from the remove button while the chip is still there. Moved there
		// only after the chip had gone, focus ended up in the same place, but
		// JAWS kept its cursor where the chip had been.
		await openApp(page, '/compose');
		const attachments = page.getByRole('grid', { name: 'Přílohy' });
		const content = 'Text přílohy';

		await page.locator('input[type="file"]').setInputFiles({
			name: 'poznamka.txt',
			mimeType: 'text/plain',
			buffer: Buffer.from(content)
		});

		await expect(attachments.getByText('poznamka.txt')).toBeVisible();
		await expect(page.locator('#live-region')).toContainText(
			`Přidána příloha poznamka.txt, ${Buffer.byteLength(content)} B.`
		);
		await page.evaluate(() => {
			const label = (node: EventTarget | null) =>
				node instanceof Element ? node.getAttribute('aria-label') : null;
			const moves: { from: string | null; to: string | null }[] = [];
			(window as { __focusMoves?: typeof moves }).__focusMoves = moves;
			document.addEventListener(
				'focusout',
				(event) => moves.push({ from: label(event.target), to: label(event.relatedTarget) }),
				true
			);
		});
		await page.getByRole('button', { name: 'Odebrat přílohu poznamka.txt' }).click();
		await expect(attachments.getByText('poznamka.txt')).toHaveCount(0);
		await expect(page.locator('#live-region')).toContainText('Příloha poznamka.txt odebrána.');
		await expect(page.getByRole('button', { name: 'Přidat přílohu' })).toBeFocused();
		expect(
			await page.evaluate(() => (window as { __focusMoves?: unknown[] }).__focusMoves)
		).toContainEqual({ from: 'Odebrat přílohu poznamka.txt', to: 'Přidat přílohu' });
	});

	test('Ctrl+Shift+A otevře výběr souboru a vybraný soubor přiloží', async ({ page }) => {
		await openApp(page, '/compose');
		const body = page.locator('#compose-body');

		const chooser = page.waitForEvent('filechooser');
		await body.press('Control+Shift+A');
		await (
			await chooser
		).setFiles({ name: 'zkratkou.txt', mimeType: 'text/plain', buffer: Buffer.from('Text') });

		await expect(
			page.getByRole('grid', { name: 'Přílohy' }).getByText('zkratkou.txt')
		).toBeVisible();
		await expect(page.getByRole('button', { name: 'Přidat přílohu' })).toHaveAttribute(
			'aria-keyshortcuts',
			'Control+Shift+A'
		);
	});

	test('pod přílohami je jejich součet proti limitu zprávy', async ({ page }) => {
		await openApp(page, '/compose');

		await page.locator('input[type="file"]').setInputFiles([
			{ name: 'prvni.txt', mimeType: 'text/plain', buffer: Buffer.alloc(300) },
			{ name: 'druha.txt', mimeType: 'text/plain', buffer: Buffer.alloc(200) }
		]);

		await expect(page.getByText('Celkem 500 B z 25,0 MB.')).toBeVisible();
	});

	test('tentýž soubor podruhé se přeskočí, ostatní z dávky se přidají a řekne se to', async ({
		page
	}) => {
		await openApp(page, '/compose');
		const fileInput = page.locator('input[type="file"]');
		const attachments = page.getByRole('grid', { name: 'Přílohy' });
		const note = {
			name: 'poznamka.txt',
			mimeType: 'text/plain',
			buffer: Buffer.from('Text přílohy')
		};

		await fileInput.setInputFiles(note);
		await expect(attachments.getByText('poznamka.txt')).toBeVisible();
		await fileInput.setInputFiles([
			note,
			{ name: 'dalsi.txt', mimeType: 'text/plain', buffer: Buffer.from('Další') }
		]);

		await expect(page.getByRole('alert')).toHaveText(
			'Soubor poznamka.txt už je přiložený, podruhé se nepřidal.'
		);
		await expect(attachments.getByText('dalsi.txt')).toBeVisible();
		await expect(attachments.getByText('poznamka.txt')).toHaveCount(1);
	});

	test('nápověda k přetažení je vidět jen bez příloh a čtečka ji nečte', async ({ page }) => {
		// Read on every pass through the strip, though files are not dragged with
		// a screen reader; Ctrl+V is on the shortcuts page instead.
		await openApp(page, '/compose');
		const hint = page.getByText('Přetáhněte sem soubory nebo vložte přílohu ze schránky.');

		await expect(hint).toBeVisible();
		await expect(hint).toHaveAttribute('aria-hidden', 'true');

		await page.locator('input[type="file"]').setInputFiles({
			name: 'poznamka.txt',
			mimeType: 'text/plain',
			buffer: Buffer.from('Text přílohy')
		});
		await expect(
			page.getByRole('grid', { name: 'Přílohy' }).getByText('poznamka.txt')
		).toBeVisible();
		await expect(hint).toHaveCount(0);
	});

	test('velká příloha se potvrzuje dialogem, který říká, co velikost znamená', async ({ page }) => {
		await openApp(page, '/compose');

		await page.locator('input[type="file"]').setInputFiles({
			name: 'velka-priloha.bin',
			mimeType: 'application/octet-stream',
			buffer: Buffer.alloc(6 * 1024 * 1024)
		});

		const dialog = page.getByRole('dialog', { name: 'Velká příloha' });
		await expect(dialog).toContainText(
			'Zpráva se pak bude déle ukládat i odesílat a poštovní server příjemce ji může odmítnout. Přesto ji připojit?'
		);
		await expect(dialog).not.toContainText('paměti');
		await dialog.getByRole('button', { name: 'Připojit' }).click();
		await expect(
			page.getByRole('grid', { name: 'Přílohy' }).getByText('velka-priloha.bin')
		).toBeVisible();
	});

	test('více příloh najednou se ohlásí počtem a součtem, odebrání jedné přesune fokus na další přílohu', async ({
		page
	}) => {
		await openApp(page, '/compose');
		const attachments = page.getByRole('grid', { name: 'Přílohy' });

		await page.locator('input[type="file"]').setInputFiles([
			{ name: 'prvni.txt', mimeType: 'text/plain', buffer: Buffer.alloc(300) },
			{ name: 'druha.txt', mimeType: 'text/plain', buffer: Buffer.alloc(200) }
		]);

		await expect(page.locator('#live-region')).toContainText('Přidány 2 přílohy, celkem 500 B.');
		await page.getByRole('button', { name: 'Odebrat přílohu prvni.txt' }).click();
		await expect(page.locator('#live-region')).toContainText('Příloha prvni.txt odebrána.');
		// The same cell of the next attachment, as the arrows would reach it.
		await expect(page.getByRole('button', { name: 'Odebrat přílohu druha.txt' })).toBeFocused();
		await expect(attachments.getByText('prvni.txt')).toHaveCount(0);
		await expect(attachments.getByText('druha.txt')).toBeVisible();
	});

	test('přílohy jsou jedna zastávka Tabu, šipky se v nich pohybují a Delete přílohu odebere', async ({
		page
	}) => {
		// As a list of buttons, Tab from the subject to the body stopped on every
		// remove button.
		await openApp(page, '/compose');
		const grid = page.getByRole('grid', { name: 'Přílohy' });
		const file = (name: string) => grid.getByRole('rowheader', { name: new RegExp(name) });
		const remove = (name: string) => page.getByRole('button', { name: `Odebrat přílohu ${name}` });

		await page.locator('input[type="file"]').setInputFiles([
			{ name: 'prvni.txt', mimeType: 'text/plain', buffer: Buffer.alloc(300) },
			{ name: 'druha.txt', mimeType: 'text/plain', buffer: Buffer.alloc(200) },
			{ name: 'treti.txt', mimeType: 'text/plain', buffer: Buffer.alloc(100) }
		]);
		await expect(grid.getByRole('rowheader')).toHaveCount(3);

		await page.locator('#compose-subject').press('Tab');
		await expect(page.getByRole('button', { name: 'Přidat přílohu' })).toBeFocused();
		await page.keyboard.press('Tab');
		await expect(file('prvni.txt')).toBeFocused();
		await page.keyboard.press('Tab');
		await expect(page.locator('#compose-body')).toBeFocused();
		await page.keyboard.press('Shift+Tab');
		await expect(file('prvni.txt')).toBeFocused();

		await page.keyboard.press('ArrowDown');
		await expect(file('druha.txt')).toBeFocused();
		await page.keyboard.press('ArrowRight');
		await expect(remove('druha.txt')).toBeFocused();

		await page.keyboard.press('Delete');
		await expect(page.locator('#live-region')).toContainText('Příloha druha.txt odebrána.');
		await expect(remove('treti.txt')).toBeFocused();

		// After the last attachment, the one before it.
		await page.keyboard.press('Delete');
		await expect(remove('prvni.txt')).toBeFocused();

		await page.keyboard.press('ArrowLeft');
		await expect(file('prvni.txt')).toBeFocused();
		await page.keyboard.press('Delete');
		await expect(page.getByRole('button', { name: 'Přidat přílohu' })).toBeFocused();
		await expect(grid).toHaveCount(0);
	});

	test('podržené Delete nebo Backspace odebere jednu přílohu, ne jednu za druhou', async ({
		page
	}) => {
		await openApp(page, '/compose');
		const grid = page.getByRole('grid', { name: 'Přílohy' });
		const files = grid.getByRole('rowheader');
		const file = (name: string) => grid.getByRole('rowheader', { name: new RegExp(name) });

		await page.locator('input[type="file"]').setInputFiles([
			{ name: 'prvni.txt', mimeType: 'text/plain', buffer: Buffer.alloc(400) },
			{ name: 'druha.txt', mimeType: 'text/plain', buffer: Buffer.alloc(300) },
			{ name: 'treti.txt', mimeType: 'text/plain', buffer: Buffer.alloc(200) },
			{ name: 'ctvrta.txt', mimeType: 'text/plain', buffer: Buffer.alloc(100) }
		]);
		await expect(files).toHaveCount(4);
		await file('prvni.txt').focus();
		await waitForFocus(file('prvni.txt'));

		// A second `down` without an `up` is what a held key sends: a repeat. The
		// row that moved up has focus by then, so each repeat reaches the next one.
		await page.keyboard.down('Delete');
		await expect(files).toHaveCount(3);
		await page.keyboard.down('Delete');
		await page.keyboard.down('Delete');
		await page.keyboard.up('Delete');
		await expect(file('druha.txt')).toBeFocused();

		await page.keyboard.down('Backspace');
		await expect(files).toHaveCount(2);
		await page.keyboard.down('Backspace');
		await page.keyboard.up('Backspace');
		await expect(file('treti.txt')).toBeFocused();

		// Handled after every repeat, so the count below is the final one.
		await page.keyboard.press('ArrowDown');
		await expect(file('ctvrta.txt')).toBeFocused();
		await expect(files).toHaveCount(2);
	});

	test('odeslání během načítání přílohy se zablokuje, ať se příloha neztratí', async ({ page }) => {
		// Čtení souboru drží otevřená brána — test ji uvolní, žádné časování.
		await page.addInitScript(() => {
			const original = FileReader.prototype.readAsDataURL;
			const gate = new Promise<void>((resolve) => {
				(window as { __releaseFileRead?: () => void }).__releaseFileRead = resolve;
			});
			FileReader.prototype.readAsDataURL = function (blob: Blob) {
				void gate.then(() => original.call(this, blob));
			};
		});
		const sendBodies: unknown[] = [];
		page.on('request', (request) => {
			if (request.method() === 'POST' && request.url().includes('/messages/account/1/send')) {
				sendBodies.push(request.postDataJSON());
			}
		});

		await openApp(page, '/compose');

		await page.locator('#compose-to').fill('recipient@example.com');
		await page.locator('#compose-subject').fill('Zpráva s pomalou přílohou');
		await page.locator('input[type="file"]').setInputFiles({
			name: 'pomala-priloha.txt',
			mimeType: 'text/plain',
			buffer: Buffer.from('Obsah pomalé přílohy')
		});

		await page.getByRole('button', { name: 'Odeslat' }).click();
		await expect(
			page.getByText('Příloha se ještě načítá. Počkejte na dokončení a zkuste to znovu.')
		).toBeVisible();
		expect(sendBodies).toHaveLength(0);

		// Uvolni čtení; příloha se objeví v seznamu a odeslání už projde — i s přílohou.
		await page.evaluate(() => (window as { __releaseFileRead?: () => void }).__releaseFileRead?.());
		await expect(
			page.getByRole('grid', { name: 'Přílohy' }).getByText('pomala-priloha.txt')
		).toBeVisible();
		await page.getByRole('button', { name: 'Odeslat' }).click();
		await page.waitForURL('**/mail/1/INBOX');
		expect(sendBodies).toHaveLength(1);
		expect(sendBodies[0]).toMatchObject({
			attachments: [expect.objectContaining({ fileName: 'pomala-priloha.txt' })]
		});
	});

	test('přílohu lze přidat přetažením souboru do compose', async ({ page }) => {
		await openApp(page, '/compose');

		const dataTransfer = await page.evaluateHandle(() => {
			const transfer = new DataTransfer();
			transfer.items.add(
				new File(['Obsah přetažené přílohy'], 'pretazena-priloha.txt', {
					type: 'text/plain'
				})
			);
			return transfer;
		});

		const dropTarget = page.getByRole('group', { name: 'Přílohy zprávy' });
		await dropTarget.dispatchEvent('dragenter', { dataTransfer });
		await expect(page.getByText('Pusťte soubory pro přidání do zprávy.')).toBeVisible();
		await dropTarget.dispatchEvent('drop', { dataTransfer });

		await expect(
			page.getByRole('grid', { name: 'Přílohy' }).getByText('pretazena-priloha.txt')
		).toBeVisible();
	});

	test('přílohu lze přetáhnout i na tělo zprávy, nejen na pruh příloh', async ({ page }) => {
		// The attachment strip is two lines tall between the recipients and the
		// body, and the body is where a file dragged at the compose window lands.
		// That drop used to reach the window drop guard unclaimed and be
		// cancelled, so nothing happened at all.
		await openApp(page, '/compose');

		const dataTransfer = await page.evaluateHandle(() => {
			const transfer = new DataTransfer();
			transfer.items.add(
				new File(['Obsah přílohy z těla'], 'z-tela-zpravy.txt', { type: 'text/plain' })
			);
			return transfer;
		});

		const messageBody = page.getByRole('textbox', { name: 'Text zprávy' });
		await messageBody.dispatchEvent('dragenter', { dataTransfer });
		await expect(page.getByText('Pusťte soubory pro přidání do zprávy.')).toBeVisible();
		await messageBody.dispatchEvent('drop', { dataTransfer });

		await expect(
			page.getByRole('grid', { name: 'Přílohy' }).getByText('z-tela-zpravy.txt')
		).toBeVisible();
	});

	test('soubor zkopírovaný v Průzkumníkovi lze vložit přes Ctrl+V jako přílohu a odeslat', async ({
		page
	}) => {
		const sendBodies: unknown[] = [];
		page.on('request', (request) => {
			if (
				request.method() === 'POST' &&
				request.url().includes('/api/v1/messages/account/1/send')
			) {
				sendBodies.push(request.postDataJSON());
			}
		});

		await openApp(page, '/compose');

		await page.locator('#compose-body').focus();
		const leftToBrowser = await paste(page, [
			{
				name: 'vlozena-priloha.txt',
				type: 'text/plain',
				content: 'Obsah vložené přílohy',
				fromFileSystem: true
			}
		]);
		expect(leftToBrowser).toBe(false);

		await expect(
			page.getByRole('grid', { name: 'Přílohy' }).getByText('vlozena-priloha.txt')
		).toBeVisible();
		// A paste leaves focus in the body, so nothing else says a file was added.
		await expect(page.locator('#live-region')).toContainText(
			`Ze schránky přidána příloha vlozena-priloha.txt, ${Buffer.byteLength('Obsah vložené přílohy')} B.`
		);

		await page.locator('#compose-to').fill('clipboard-attachment@example.com');
		await page.locator('#compose-subject').fill('Příloha ze schránky');
		await page.locator('#compose-body').fill('Zpráva s přílohou ze schránky.');
		await page.getByRole('button', { name: 'Odeslat' }).click();

		await page.waitForURL('**/mail/1/INBOX');
		expect(sendBodies).toHaveLength(1);
		expect(sendBodies[0]).toMatchObject({
			attachments: [
				{
					fileName: 'vlozena-priloha.txt',
					contentType: 'text/plain',
					base64Data: Buffer.from('Obsah vložené přílohy').toString('base64')
				}
			]
		});
	});

	test('obrázek ze schránky se nepřiloží, jen soubor z disku', async ({ page }) => {
		// An image on the clipboard is a file to the paste too, named image.png.
		// Taking it attached a screenshot, and the picture Excel puts beside the
		// text of copied cells.
		await openApp(page, '/compose');

		await page.locator('#compose-body').focus();
		const leftToBrowser = await paste(page, [
			{ name: 'image.png', type: 'image/png', content: 'png', fromFileSystem: false }
		]);

		expect(leftToBrowser).toBe(true);
		await expect(page.getByRole('grid', { name: 'Přílohy' })).toHaveCount(0);
	});

	test('příliš velká příloha zobrazí lokalizovanou chybu a nepřidá se do payloadu', async ({
		page
	}) => {
		await openApp(page, '/compose');

		await page.locator('input[type="file"]').setInputFiles({
			name: 'velka-priloha.bin',
			mimeType: 'application/octet-stream',
			buffer: Buffer.alloc(11 * 1024 * 1024)
		});

		await expect(
			page.getByText('Příloha velka-priloha.bin je větší než limit 10,0 MB.')
		).toBeVisible();
		await expect(page.getByText('velka-priloha.bin')).toHaveCount(1);
		await expect(
			page.getByRole('button', { name: 'Odebrat přílohu velka-priloha.bin' })
		).toHaveCount(0);
	});

	test('prázdný soubor se odmítne srozumitelnou chybou a nepřiloží se', async ({ page }) => {
		// An empty file read as empty data, which the backend refused on every
		// autosave and send with a message about Base64.
		await openApp(page, '/compose');

		await page.locator('input[type="file"]').setInputFiles({
			name: 'prazdny.txt',
			mimeType: 'text/plain',
			buffer: Buffer.alloc(0)
		});

		await expect(
			page
				.getByRole('alert')
				.filter({ hasText: 'Soubor prazdny.txt je prázdný, nelze ho přiložit.' })
		).toBeVisible();
		await expect(page.getByRole('grid', { name: 'Přílohy' })).toHaveCount(0);
	});

	test('příloha nad strop 500 se odmítne při přidání a řekne, kolik se ještě vejde', async ({
		page
	}) => {
		// Only the backend held the cap: the one past it was added, and
		// every autosave and the send then failed with a generic message.
		await openApp(page, '/compose');

		const fileInput = page.locator('input[type="file"]');
		const files = (count: number, prefix: string) =>
			Array.from({ length: count }, (_, index) => ({
				name: `${prefix}-${index + 1}.txt`,
				mimeType: 'text/plain',
				buffer: Buffer.from(`${prefix} ${index + 1}`)
			}));
		const attachments = page.getByRole('grid', { name: 'Přílohy' }).getByRole('rowheader');
		const tooMany = page
			.getByRole('alert')
			.filter({ hasText: 'Ke zprávě lze přiložit nejvýš 500 příloh.' });

		await fileInput.setInputFiles(files(499, 'prvni'));
		await expect(attachments).toHaveCount(499);

		await fileInput.setInputFiles(files(2, 'druha'));
		await expect(tooMany.filter({ hasText: 'Přidat lze ještě jednu.' })).toBeVisible();
		await expect(attachments).toHaveCount(499);

		await fileInput.setInputFiles(files(1, 'treti'));
		await expect(attachments).toHaveCount(500);

		await fileInput.setInputFiles(files(1, 'ctvrta'));
		await expect(tooMany.filter({ hasText: 'Další už přidat nelze.' })).toBeVisible();
		await expect(attachments).toHaveCount(500);
	});

	test('odeslání bez předmětu zobrazí chybu u pole Předmět a zůstane na compose', async ({
		page
	}) => {
		await openApp(page, '/compose');

		await page.locator('#compose-to').fill('recipient@example.com');
		await page.locator('#compose-body').fill('Zpráva bez předmětu.');

		await page.getByRole('button', { name: 'Odeslat' }).click();

		await page.waitForURL('**/compose');
		await expect(page.locator('#compose-subject')).toBeFocused();
		await expect(page.locator('#compose-subject')).toHaveAttribute('aria-invalid', 'true');
		await expect(page.locator('#compose-subject')).toHaveAttribute(
			'aria-describedby',
			'compose-subject-error'
		);
		await expect(page.locator('#compose-subject-error')).toContainText('Vyplňte předmět zprávy.');

		// Po doplnění předmětu chyba zmizí a odeslání projde.
		await page.locator('#compose-subject').fill('Doplněný předmět');
		await expect(page.locator('#compose-subject-error')).toHaveCount(0);
		await page.getByRole('button', { name: 'Odeslat' }).click();
		await page.waitForURL('**/mail/1/INBOX');
		await expect(page.getByRole('heading', { name: 'Doručené' })).toBeVisible();
	});

	test('odeslání zobrazí průběžný toast a po send_completed potvrdí úspěch', async ({ page }) => {
		await openApp(page, '/compose');

		await page.locator('#compose-to').fill('vysledek@example.com');
		await page.locator('#compose-subject').fill('Sledování odeslání');
		await page.locator('#compose-body').fill('Tělo zprávy.');
		await page.getByRole('button', { name: 'Odeslat' }).click();

		await page.waitForURL('**/mail/1/INBOX');
		// Pending indicator survives the navigation (toast region lives in the layout).
		const notifications = page.getByRole('region', { name: 'Oznámení' });
		await expect(notifications.getByText('Odesílá se příjemci vysledek@example.com')).toBeVisible();

		await page.waitForFunction(() => typeof window.__MAIL_MSW__?.pushSendCompleted === 'function');
		await page.evaluate(() => window.__MAIL_MSW__?.pushSendCompleted());

		await expect(
			notifications.getByText('Zpráva odeslána příjemci vysledek@example.com')
		).toBeVisible();
		await expect(notifications.getByText('Odesílá se příjemci vysledek@example.com')).toHaveCount(
			0
		);
	});

	test('po send_failed zobrazí chybu odeslání', async ({ page }) => {
		await openApp(page, '/compose');

		await page.locator('#compose-to').fill('chyba@example.com');
		await page.locator('#compose-subject').fill('Selhání odeslání');
		await page.locator('#compose-body').fill('Tělo zprávy.');
		await page.getByRole('button', { name: 'Odeslat' }).click();

		await page.waitForURL('**/mail/1/INBOX');
		const notifications = page.getByRole('region', { name: 'Oznámení' });
		await expect(notifications.getByText('Odesílá se příjemci chyba@example.com')).toBeVisible();

		await page.waitForFunction(() => typeof window.__MAIL_MSW__?.pushSendFailed === 'function');
		await page.evaluate(() => window.__MAIL_MSW__?.pushSendFailed());

		await expect(
			notifications.getByText('Zprávu se nepodařilo odeslat příjemci chyba@example.com')
		).toBeVisible();
		await expect(notifications.getByText('Odesílá se příjemci chyba@example.com')).toHaveCount(0);
	});

	test('compose formulář nemá axe porušení po validaci a přidání přílohy', async ({ page }) => {
		await openApp(page, '/compose');

		await page.getByRole('button', { name: 'Odeslat' }).click();
		await page.locator('input[type="file"]').setInputFiles({
			name: 'a11y.txt',
			mimeType: 'text/plain',
			buffer: Buffer.from('A11y příloha')
		});

		// Scoped to the form element, not to a name: the composer's form is
		// deliberately unnamed, so it is no longer addressable by aria-label.
		const results = await wcagScan(page).include('#main-content form').analyze();
		await expectNoFindings(page, results);
	});

	test('Ctrl+Enter odešle novou zprávu z editoru', async ({ page }) => {
		await openApp(page, '/compose');

		await page.locator('#compose-to').fill('shortcut-send@example.com');
		await page.locator('#compose-subject').fill('E2E odeslání zkratkou');
		await page.locator('#compose-body').fill('Text poslaný přes Ctrl+Enter.');
		await page.keyboard.press('Control+Enter');

		await page.waitForURL('**/mail/1/INBOX');
		await expect(page.getByRole('heading', { name: 'Doručené' })).toBeVisible();
	});

	test('uloží koncept ručně přes MSW API a vrátí se do inboxu', async ({ page }) => {
		await openApp(page, '/compose');

		await expect(page.getByRole('heading', { level: 1, name: 'Nová zpráva' })).toBeVisible();
		await expect(page.getByRole('region', { name: 'Podokno pošty' })).toBeVisible();

		await page.locator('#compose-to').fill('draft-recipient@example.com');
		await page.locator('#compose-subject').fill('E2E koncept');
		await page.locator('#compose-body').fill('Rozepsaný text konceptu.');
		await page.getByRole('button', { name: 'Uložit koncept' }).click();

		await page.waitForURL('**/mail/1/INBOX');
		await expect(page.getByRole('heading', { name: 'Doručené' })).toBeVisible();
	});

	test('Ctrl+S uloží koncept z editoru', async ({ page }) => {
		await openApp(page, '/compose');

		await page.locator('#compose-to').fill('shortcut-draft@example.com');
		await page.locator('#compose-subject').fill('E2E koncept zkratkou');
		await page.locator('#compose-body').fill('Koncept uložený přes Ctrl+S.');
		await page.keyboard.press('Control+S');

		await page.waitForURL('**/mail/1/INBOX');
		await expect(page.getByRole('heading', { name: 'Doručené' })).toBeVisible();
	});

	test('Gmail zkratky Ctrl+Shift+C a Ctrl+Shift+B přesunou fokus na kopie', async ({ page }) => {
		await openApp(page, '/compose');

		await page.locator('#compose-body').press('Control+Shift+C');
		await expect(page.locator('#compose-cc')).toBeFocused();

		await page.locator('#compose-body').press('Control+Shift+B');
		await expect(page.locator('#compose-bcc')).toBeFocused();
	});

	test('Gmail zkratka Ctrl+Shift+D otevře potvrzení a umí zahodit rozepsanou zprávu', async ({
		page
	}) => {
		await openApp(page, '/compose');

		await expect(page.getByRole('button', { name: 'Zahodit' })).toHaveAttribute(
			'aria-keyshortcuts',
			'Control+Shift+D'
		);
		await page.locator('#compose-body').fill('Text k zahození.');
		await page.keyboard.press('Control+Shift+D');
		const dialog = page.getByRole('dialog', { name: 'Zahodit rozepsanou zprávu?' });
		await expect(dialog).toBeVisible();
		await dialog.getByRole('button', { name: 'Zahodit' }).click();

		await page.waitForURL('**/mail/1/INBOX');
		await expect(page.getByRole('heading', { name: 'Doručené' })).toBeVisible();
	});

	test('Escape otevře potvrzení pro zahození rozepsané zprávy', async ({ page }) => {
		await openApp(page, '/compose');

		await page.locator('#compose-body').fill('Text k ověření Escape.');
		await page.keyboard.press('Escape');

		await expect(page.getByRole('dialog', { name: 'Zahodit rozepsanou zprávu?' })).toBeVisible();
		await page.getByRole('button', { name: 'Zůstat' }).click();
		await expect(page.locator('#compose-body')).toHaveValue('Text k ověření Escape.');
	});

	test('navigace pryč z compose nabídne zůstat a zachová rozepsaný text', async ({ page }) => {
		await openApp(page, '/compose');

		await page.locator('#compose-body').fill('Text, který musí zůstat.');
		await page.getByRole('link', { name: 'Kontakty (Ctrl+2)' }).click();

		await expect(page.getByRole('dialog', { name: 'Máte neuložené změny' })).toBeVisible();
		await page.getByRole('button', { name: 'Zůstat' }).click();

		await page.waitForURL('**/compose');
		await expect(page.locator('#compose-body')).toHaveValue('Text, který musí zůstat.');
	});

	test('navigace pryč z compose umí nejdřív uložit koncept a pak pokračovat', async ({ page }) => {
		await openApp(page, '/compose');

		await page.locator('#compose-to').fill('leave-after-save@example.com');
		await page.locator('#compose-body').fill('Text, který se má uložit před odchodem.');
		await page.getByRole('link', { name: 'Kontakty (Ctrl+2)' }).click();

		const dialog = page.getByRole('dialog', { name: 'Máte neuložené změny' });
		await expect(dialog).toBeVisible();
		await dialog.getByRole('button', { name: 'Uložit koncept' }).click();

		await page.waitForURL('**/contacts');
		await expect(
			page.getByRole('main').getByRole('heading', { level: 1, name: 'Kontakty' })
		).toBeVisible();
	});

	test('tichý autosave zobrazí chybový stav, když uložení konceptu selže', async ({ page }) => {
		await openApp(page, '/compose');

		await page.locator('#compose-to').fill('autosave@example.com');
		await page.locator('#compose-subject').fill('__FAIL_DRAFT__');
		await page.locator('#compose-body').fill('Tento text spustí autosave.');

		await expect(page.getByRole('main').getByText('Koncept se nepodařilo uložit.')).toBeVisible({
			timeout: 7000
		});
		await expect(page.getByRole('button', { name: 'Odeslat' })).toBeEnabled();
	});

	/*
	 * A save or send disables the form while it runs, and a control disabled
	 * while focused loses focus to <body>. Success navigates away, so that never
	 * showed; a failure keeps the user here, and focus then went to Komu —
	 * the field's autofocus ran again every time the form was re-enabled. With a
	 * screen reader that read as the app moving you to the recipients at the
	 * moment it said something had gone wrong.
	 */
	test('neúspěšné uložení konceptu vrátí fokus na tlačítko, ne do Komu', async ({ page }) => {
		await openApp(page, '/compose');
		await page.locator('#compose-to').fill('fail@example.com');
		await page.locator('#compose-subject').fill('__FAIL_DRAFT__');
		await page.locator('#compose-body').fill('Text.');

		const save = page
			.getByRole('main')
			.getByRole('button', { name: 'Uložit koncept', exact: true });
		await save.press('Enter');

		await expect(
			page.getByRole('alert').filter({ hasText: 'Koncept se nepodařilo uložit.' })
		).toBeVisible();
		await expect(save).toBeEnabled();
		await expect(save).toBeFocused();
	});

	test('neúspěšné Ctrl+S nechá fokus v těle zprávy', async ({ page }) => {
		await openApp(page, '/compose');
		await page.locator('#compose-to').fill('fail@example.com');
		await page.locator('#compose-subject').fill('__FAIL_DRAFT__');
		const body = page.locator('#compose-body');
		await body.fill('Text.');

		await body.press('Control+s');

		await expect(
			page.getByRole('alert').filter({ hasText: 'Koncept se nepodařilo uložit.' })
		).toBeVisible();
		await expect(body).toBeEnabled();
		await expect(body).toBeFocused();
	});

	test('neúspěšné odeslání vrátí fokus tam, odkud se odesílalo', async ({ page }) => {
		await openApp(page, '/compose');
		await page.locator('#compose-to').fill('fail@example.com');
		await page.locator('#compose-subject').fill('__FAIL_SEND__');
		const body = page.locator('#compose-body');
		await body.fill('Text.');

		await body.press('Control+Enter');

		await expect(
			page.getByRole('alert').filter({ hasText: 'Zprávu se nepodařilo odeslat.' })
		).toBeVisible();
		await expect(page).toHaveURL(/\/compose$/);
		await expect(body).toBeEnabled();
		await expect(body).toBeFocused();
	});

	test('autosave nové zprávy po prvním uložení používá replaces a nevytváří další nový koncept', async ({
		page
	}) => {
		const draftPosts: string[] = [];
		page.on('request', (request) => {
			if (request.method() === 'POST' && request.url().includes('/api/v1/accounts/1/drafts')) {
				draftPosts.push(request.url());
			}
		});

		await openApp(page, '/compose');

		await page.locator('#compose-to').fill('autosave-replaces@example.com');
		await page.locator('#compose-subject').fill('E2E autosave replaces');
		await page.locator('#compose-body').fill('První verze autosave konceptu.');

		await expect.poll(() => draftPosts.length, { timeout: 8000 }).toBeGreaterThanOrEqual(1);

		await page.locator('#compose-body').fill('Druhá verze autosave konceptu.');

		await expect.poll(() => draftPosts.length, { timeout: 8000 }).toBeGreaterThanOrEqual(2);

		expect(new URL(draftPosts[0]).searchParams.has('replaces')).toBe(false);
		expect(new URL(draftPosts[1]).searchParams.get('replaces')).toMatch(/^draft-/);
	});

	test('Zahodit smaže koncept, který se mezitím autosavnul', async ({ page }) => {
		let savedStableId: string | null = null;
		const deletedIds: string[] = [];
		page.on('response', async (response) => {
			const request = response.request();
			if (
				request.method() === 'POST' &&
				/\/api\/v1\/accounts\/1\/drafts(\?|$)/.test(response.url())
			) {
				const body = (await response.json().catch(() => null)) as { stableId?: string } | null;
				if (body?.stableId) savedStableId = body.stableId;
			}
		});
		page.on('request', (request) => {
			const match = request.url().match(/\/api\/v1\/messages\/([^/?]+)$/);
			if (request.method() === 'DELETE' && match) deletedIds.push(decodeURIComponent(match[1]));
		});

		await openApp(page, '/compose');

		await page.locator('#compose-to').fill('smazat@example.com');
		await page.locator('#compose-subject').fill('Koncept k zahození');
		await page.locator('#compose-body').fill('Tento koncept se autosavne a pak zahodí.');

		await expect.poll(() => savedStableId, { timeout: 8000 }).not.toBeNull();
		const draftId = savedStableId!;

		await page.getByRole('button', { name: 'Zahodit', exact: true }).click();
		const dialog = page.getByRole('dialog', { name: 'Zahodit rozepsanou zprávu?' });
		await expect(dialog).toBeVisible();
		await expect(dialog).toContainText('Koncept bude smazán.');
		await dialog.getByRole('button', { name: 'Zahodit' }).click();

		await page.waitForURL('**/mail/1/INBOX');
		// The delete runs in the session module, which outlives the composer.
		await expect.poll(() => deletedIds, { timeout: 8000 }).toContain(draftId);
	});

	test('Zahodit smaže otevřený koncept a potvrzení to říká', async ({ page }) => {
		const deletedIds: string[] = [];
		page.on('request', (request) => {
			const match = request.url().match(/\/api\/v1\/messages\/([^/?]+)$/);
			if (request.method() === 'DELETE' && match) deletedIds.push(decodeURIComponent(match[1]));
		});

		await openApp(page, '/compose?draft=draft-42');
		await expect(page.locator('#compose-subject')).toHaveValue('Rozepsaný koncept');

		await page.getByRole('button', { name: 'Zahodit', exact: true }).click();
		const dialog = page.getByRole('dialog', { name: 'Zahodit rozepsanou zprávu?' });
		await expect(dialog).toBeVisible();
		await expect(dialog).toContainText('Koncept bude smazán.');
		await dialog.getByRole('button', { name: 'Zahodit' }).click();

		await page.waitForURL('**/mail/1/INBOX');
		await expect.poll(() => deletedIds, { timeout: 8000 }).toContain('draft-42');
	});

	test('po send_failed s obnoveným konceptem toast odkáže na Rozepsané', async ({ page }) => {
		await openApp(page, '/compose');

		await page.locator('#compose-to').fill('recovery@example.com');
		await page.locator('#compose-subject').fill('Selhání s obnovou');
		await page.locator('#compose-body').fill('Obsah, který se má dát obnovit.');
		await page.getByRole('button', { name: 'Odeslat' }).click();

		await page.waitForURL('**/mail/1/INBOX');
		const notifications = page.getByRole('region', { name: 'Oznámení' });
		await expect(notifications.getByText('Odesílá se příjemci recovery@example.com')).toBeVisible();

		await page.waitForFunction(() => typeof window.__MAIL_MSW__?.pushSendFailed === 'function');
		await page.evaluate(() => window.__MAIL_MSW__?.pushSendFailed());

		await expect(
			notifications.getByText(
				'Zprávu se nepodařilo odeslat příjemci recovery@example.com. Obsah je uložen ve složce Rozepsané.'
			)
		).toBeVisible();
	});

	test('Bcc přežije uložení konceptu a jeho znovuotevření', async ({ page }) => {
		await openApp(page, '/compose');

		await page.locator('#compose-to').fill('viditelny@example.com');
		await page.locator('#compose-bcc').fill('skryta-kopie@example.com');
		await page.locator('#compose-subject').fill('Koncept se skrytou kopií');
		await page.locator('#compose-body').fill('Tělo konceptu s Bcc.');
		await page.getByRole('button', { name: 'Uložit koncept' }).click();
		await page.waitForURL('**/mail/1/INBOX');

		// Reopen the runtime-created draft via in-app (SPA) navigation — a full
		// page.goto would reload the MSW worker and reset its fixtures, wiping it.
		await page.getByRole('link', { name: 'Rozepsané' }).click();
		await page.waitForURL('**/mail/1/DRAFTS');
		// A click on the draft opens it in the composer (the web-mail model).
		await page.getByText('Koncept se skrytou kopií').click();
		await page.waitForURL(/\/compose\?draft=/);

		// Reopened recipients render as token chips (the input itself is empty).
		await expect(page.getByText('skryta-kopie@example.com')).toBeVisible();
	});
});

/*
 * The suggestions name the highlighted one through `aria-activedescendant`, as
 * the command palette names its selection, and showed it the same way the
 * palette did before its fix: a tint alone, 1.11:1 against the other
 * suggestions on the light theme and 1.09:1 on the dark one (WCAG 1.4.11 asks
 * 3:1), and under forced colors not at all, every suggestion outlined alike.
 */
test.describe('Návrhy adres – viditelnost zvýrazněného návrhu', () => {
	for (const theme of ['light', 'dark'] as const) {
		test(`zvýrazněný návrh má obrys s kontrastem aspoň 3:1 (${theme})`, async ({ page }) => {
			await setPrefs(page, { theme });
			await openApp(page, '/compose');
			const to = page.locator('#compose-to');
			await to.fill('jan');
			const options = page.getByRole('listbox', { name: 'Návrhy adres' }).getByRole('option');
			await expect(options.first()).toHaveAttribute('aria-selected', 'true');

			await expect(options.first()).toHaveCSS('outline-style', 'solid');
			await expect(options.first()).toHaveCSS('outline-width', '2px');
			await expect(options.nth(1)).toHaveCSS('outline-style', 'none');
			expect(await insetOutlineContrast(options.first())).toBeGreaterThanOrEqual(3);

			await to.press('ArrowDown');
			await expect(options.nth(1)).toHaveAttribute('aria-selected', 'true');
			await expect(options.nth(1)).toHaveCSS('outline-style', 'solid');
			await expect(options.first()).toHaveCSS('outline-style', 'none');
		});
	}

	test('ve vynucených barvách má obrys jen zvýrazněný návrh', async ({ page }) => {
		await page.emulateMedia({ forcedColors: 'active' });
		await openApp(page, '/compose');
		await page.locator('#compose-to').fill('jan');
		const listbox = page.getByRole('listbox', { name: 'Návrhy adres' });
		await expect(listbox.locator('[role="option"][aria-selected="true"]')).toHaveCSS(
			'outline-width',
			'2px'
		);

		const others = await listbox
			.locator('[role="option"][aria-selected="false"]')
			.evaluateAll((options) => options.map((option) => getComputedStyle(option).outlineWidth));
		expect(others.length).toBeGreaterThan(0);
		expect([...new Set(others)]).toEqual(['0px']);
	});
});

/*
 * A draft whose text the app cannot show, here one another client stored
 * encrypted in S/MIME, opens a notice in place of the form (content-rendering
 * audit, F6). Opened as a form it took the backend's sentence in place of its
 * body as the body, and the first save replaced the encrypted draft on the
 * server with that sentence.
 */
test.describe('Koncept, jehož text aplikace neumí ukázat', () => {
	test.beforeEach(async ({ page }) => {
		await setMockFlags(page, { withheldDraft: true });
	});

	/** Every request that would save, send, delete or move a draft, or fetch its attachments. */
	function recordDraftWrites(page: Page): string[] {
		const writes: string[] = [];
		const message = /^\/api\/v1\/messages\/[^/]+(?:\/move)?$/;
		page.on('request', (request) => {
			const { pathname } = new URL(request.url());
			const changes =
				request.method() !== 'GET' &&
				(pathname.includes('/drafts') || pathname.endsWith('/send') || message.test(pathname));
			if (changes || pathname.includes('/attachments/')) {
				writes.push(`${request.method()} ${request.url()}`);
			}
		});
		return writes;
	}

	test('z Rozepsaných otevře místo editoru oznámení a koncept na serveru nechá', async ({
		page
	}) => {
		const writes = recordDraftWrites(page);
		await openApp(page, '/mail/1/DRAFTS');
		await page.getByText('Zašifrovaný koncept').click();
		await page.waitForURL('**/compose?draft=draft-encrypted');

		await expect(
			page.getByRole('heading', { level: 1, name: 'Koncept nejde upravit' })
		).toBeFocused();
		await expect(
			page.getByText(
				'Text tohoto konceptu aplikace zobrazit neumí, a tak ho k úpravě neotevře: uložení by koncept na serveru přepsalo. Na serveru zůstává beze změny.'
			)
		).toBeVisible();
		await expect(
			page.getByText(
				'Zpráva je zašifrovaná (S/MIME) a aplikace šifrované zprávy otevřít neumí. Přečtěte ji v programu, ve kterém máte svůj certifikát.'
			)
		).toBeVisible();
		// No field to take the sentence as the body, and nothing to save or send it.
		await expect(page.getByRole('textbox', { name: 'Text zprávy' })).toHaveCount(0);
		await expect(page.getByRole('button', { name: 'Odeslat' })).toHaveCount(0);
		await expect(page.getByRole('button', { name: 'Uložit koncept' })).toHaveCount(0);

		// Leaving asks nothing, since nothing was written, and the draft is still there.
		await page.getByRole('link', { name: 'Rozepsané' }).click();
		await page.waitForURL('**/mail/1/DRAFTS');
		await expect(page.getByText('Zašifrovaný koncept')).toBeVisible();
		expect(writes).toEqual([]);
	});

	test('in English the notice and the reason are English', async ({ page }) => {
		await setPrefs(page, { locale: 'en' });
		await openApp(page, '/compose?draft=draft-encrypted');

		await expect(
			page.getByRole('heading', { level: 1, name: 'This draft cannot be edited' })
		).toBeFocused();
		await expect(
			page.getByText(
				'This message is encrypted (S/MIME), and the app cannot open encrypted messages. Read it in a program that holds your certificate.'
			)
		).toBeVisible();
	});

	/*
	 * Heard with NVDA. The composer drew its form while the draft loaded and the
	 * layout focused the form's heading; the notice then threw the form away,
	 * focus fell to the body, and NVDA said "unknown" before the notice's
	 * heading. Drawing no form while loading let the layout land on <main>
	 * instead, which NVDA read whole, notice and all, before the heading. The
	 * content answers late here, so the layout's landing surely comes first.
	 */
	test('k oznámení vede fokus rovnou na jeho nadpis', async ({ page }) => {
		await slowContentWithFocusTrail(page);
		await openApp(page, '/mail/1/DRAFTS');
		await page.getByText('Zašifrovaný koncept').click();

		// While it loads, the composer says so and offers nothing to edit or send.
		// Counted at once: a retrying assertion would pass once the notice is in.
		await expect(
			page.getByRole('status').filter({ hasText: 'Načítám rozepsanou zprávu…' })
		).toBeVisible();
		expect(await page.getByRole('button', { name: 'Odeslat' }).count()).toBe(0);

		await expect(
			page.getByRole('heading', { level: 1, name: 'Koncept nejde upravit' })
		).toBeFocused();
		expect(await focusTrail(page)).toEqual(['H1']);
	});

	/*
	 * The same landing for a draft that does open: drawn only once it has
	 * loaded, it must not leave the layout to land on <main>, which NVDA would
	 * read whole with the form in it.
	 */
	test('běžný koncept vede fokus rovnou do textu zprávy', async ({ page }) => {
		await slowContentWithFocusTrail(page);
		await openApp(page, '/mail/1/DRAFTS');
		await page.getByText('Rozepsaný koncept', { exact: true }).click();

		await expect(page.getByRole('textbox', { name: 'Text zprávy' })).toBeFocused();
		expect(await focusTrail(page)).toEqual(['TEXTAREA#compose-body']);
	});
});

/** What `slowContentWithFocusTrail` records: every element focused on the compose route. */
interface FocusTrailWindow {
	__focusTrail?: Element[];
}

/**
 * Delays every message content response by 400 ms, so a draft's prefill comes
 * after the layout's landing focus, and records each element focused on the
 * compose route. An init script, so call it before `openApp`.
 */
async function slowContentWithFocusTrail(page: Page): Promise<void> {
	await page.addInitScript(() => {
		const trail: Element[] = [];
		(window as FocusTrailWindow).__focusTrail = trail;
		document.addEventListener(
			'focusin',
			(event) => {
				if (location.pathname === '/compose') trail.push(event.target as Element);
			},
			true
		);
		const fetch = window.fetch.bind(window);
		window.fetch = async (input, init) => {
			const url = input instanceof Request ? input.url : String(input);
			if (url.includes('/content')) await new Promise((resolve) => setTimeout(resolve, 400));
			return fetch(input, init);
		};
	});
}

/**
 * The compose route's focus trail as `TAG#id`, the body (where SvelteKit puts
 * focus on every navigation) left out, and an element since removed marked
 * "(removed)": focus that sat on it fell to the body when it went.
 */
async function focusTrail(page: Page): Promise<string[]> {
	return page.evaluate(() =>
		((window as FocusTrailWindow).__focusTrail ?? [])
			.filter((element) => element !== document.body)
			.map(
				(element) =>
					`${element.tagName}${element.id ? `#${element.id}` : ''}${element.isConnected ? '' : ' (removed)'}`
			)
	);
}

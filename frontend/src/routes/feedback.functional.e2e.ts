import { expect, test, type Locator, type Page, type Request } from '@playwright/test';
import { openApp, setMockFlags, setPrefs } from './e2e-helpers';

test.beforeEach(async ({ page }) => {
	await setPrefs(page, { locale: 'cs', readingPane: 'right' });
});

async function fillReport(page: Page, summary = 'Přesunutá zpráva zmizí'): Promise<void> {
	await page.getByRole('radio', { name: 'Chyba v aplikaci' }).check();
	await page.getByRole('textbox', { name: 'Shrnutí jednou větou' }).fill(summary);
	await page
		.getByRole('textbox', { name: 'Popis' })
		.fill('Přesunu zprávu do Archivu a není ani tam, ani v Doručené.');
}

/** The send requests the page makes, in order. */
function recordSends(page: Page): Request[] {
	const sends: Request[] = [];
	page.on('request', (request) => {
		if (
			request.method() === 'POST' &&
			/\/api\/v1\/messages\/account\/\d+\/send$/.test(request.url())
		) {
			sends.push(request);
		}
	});
	return sends;
}

const sendButton = (page: Page) => page.getByRole('button', { name: 'Odeslat', exact: true });

/**
 * The `invalid` state Chromium hands a screen reader for the element, read from the
 * accessibility tree rather than from `aria-invalid`: Chromium marks a required radio
 * group with nothing checked invalid by itself, which the attribute does not show.
 */
async function exposedInvalid(page: Page, control: Locator): Promise<unknown> {
	const id = await control.evaluate((element) => element.id);
	const cdp = await page.context().newCDPSession(page);
	try {
		await cdp.send('Accessibility.enable');
		const { root } = await cdp.send('DOM.getDocument');
		const { nodeId } = await cdp.send('DOM.querySelector', {
			nodeId: root.nodeId,
			selector: `#${id}`
		});
		const { nodes } = await cdp.send('Accessibility.getPartialAXTree', {
			nodeId,
			fetchRelatives: false
		});
		return nodes[0].properties?.find((property) => property.name === 'invalid')?.value.value;
	} finally {
		await cdp.detach();
	}
}

test.describe('Napište nám', () => {
	test('prázdný formulář označí všechna pole a fokus dá na první z nich', async ({ page }) => {
		const sends = recordSends(page);
		await openApp(page, '/settings/feedback');

		await sendButton(page).click();

		const firstRadio = page.getByRole('radio', { name: 'Chyba v aplikaci' });
		await expect(firstRadio).toBeFocused();
		await expect(firstRadio).toHaveAccessibleDescription('Vyberte, o co jde.');
		await expect(
			page.getByRole('textbox', { name: 'Shrnutí jednou větou' })
		).toHaveAccessibleDescription(/Napište stručné shrnutí\./);
		await expect(page.getByRole('textbox', { name: 'Popis' })).toHaveAccessibleDescription(
			/Napište popis\./
		);
		// Only the field focus went to speaks up; the others are read with their fields.
		await expect(page.getByRole('alert')).toHaveText('Vyberte, o co jde.');
		expect(sends).toHaveLength(0);
	});

	test('typ hlášení není neplatný, dokud ho odeslání nenajde prázdný', async ({ page }) => {
		await openApp(page, '/settings/feedback');
		const radios = page.getByRole('group', { name: 'Čeho se zpráva týká' }).getByRole('radio');
		await expect(radios).toHaveCount(4);
		const options = await radios.all();

		for (const option of options) {
			await expect.poll(() => exposedInvalid(page, option)).toBe('false');
		}
		await sendButton(page).click();
		for (const option of options) {
			await expect.poll(() => exposedInvalid(page, option)).toBe('true');
		}
		await options[1].check();
		for (const option of options) {
			await expect.poll(() => exposedInvalid(page, option)).toBe('false');
		}
	});

	test('nápověda k popisu se řídí typem hlášení', async ({ page }) => {
		await openApp(page, '/settings/feedback');
		const description = page.getByRole('textbox', { name: 'Popis' });

		await expect(description).toHaveAccessibleDescription('Napište nám, co potřebujete.');
		await page.getByRole('radio', { name: 'Nápad na vylepšení' }).check();
		await expect(description).toHaveAccessibleDescription('Co by aplikace měla umět a proč?');
	});

	test('hlášení odejde i s diagnostikou z formuláře, který se pak vyprázdní', async ({ page }) => {
		const sends = recordSends(page);
		await openApp(page, '/settings/feedback');

		// What the body ends with is listed before the user sends it.
		const technical = page.getByRole('list', {
			name: 'Na konec zprávy se připojí tyto technické údaje:'
		});
		await expect(technical.getByRole('listitem')).toHaveCount(4);
		await expect(technical).toContainText('Jazyk rozhraní: Čeština');

		await fillReport(page);
		await page.getByRole('checkbox', { name: 'Přiložit diagnostiku' }).check();
		await sendButton(page).click();

		await expect.poll(() => sends.length).toBe(1);
		expect(sends[0].url()).toMatch(/\/messages\/account\/1\/send$/);
		const sent = sends[0].postDataJSON() as {
			to: string;
			subject: string;
			body: string;
			attachments?: { fileName: string; base64Data: string }[];
		};
		expect(sent).toMatchObject({
			to: 'info@voxrox.org',
			subject: '[VoxRox Mail] Chyba: Přesunutá zpráva zmizí',
			attachments: [expect.objectContaining({ fileName: 'mail-diagnostic.zip' })]
		});
		expect(sent.attachments?.[0].base64Data).not.toBe('');
		expect(sent.body).toMatch(
			/^Přesunu zprávu do Archivu a není ani tam, ani v Doručené\.\n\nTechnické údaje:\n- Verze aplikace: .+\n- Verze služby pošty: /
		);
		expect(sent.body).toMatch(/\n- Jazyk rozhraní: Čeština$/);

		const notifications = page.getByRole('region', { name: 'Oznámení' });
		await expect(notifications.getByText('Odesílá se příjemci info@voxrox.org')).toBeVisible();
		await expect(page).toHaveURL(/\/settings\/feedback$/);
		await expect(page.getByRole('textbox', { name: 'Shrnutí jednou větou' })).toHaveValue('');
		await expect(page.getByRole('textbox', { name: 'Popis' })).toHaveValue('');
		await expect(page.getByRole('radio', { name: 'Chyba v aplikaci' })).not.toBeChecked();
		await expect(page.getByRole('checkbox', { name: 'Přiložit diagnostiku' })).not.toBeChecked();

		await page.waitForFunction(() => typeof window.__MAIL_MSW__?.pushSendCompleted === 'function');
		await page.evaluate(() => window.__MAIL_MSW__?.pushSendCompleted());
		await expect(
			notifications.getByText('Zpráva odeslána příjemci info@voxrox.org.')
		).toBeVisible();
	});

	test('hlášení odejde z účtu vybraného ve formuláři', async ({ page }) => {
		const sends = recordSends(page);
		await openApp(page, '/settings/feedback');
		await fillReport(page);

		await page
			.getByRole('combobox', { name: 'Odeslat z účtu' })
			.selectOption({ label: 'personal@another.test' });
		await sendButton(page).click();

		await expect.poll(() => sends.length).toBe(1);
		expect(sends[0].url()).toMatch(/\/messages\/account\/2\/send$/);
		expect(sends[0].postDataJSON()).not.toHaveProperty('attachments');
	});

	test('odmítnuté odeslání řekne proč a text nechá ve formuláři', async ({ page }) => {
		await openApp(page, '/settings/feedback');
		await fillReport(page, '__FAIL_SEND__');

		await sendButton(page).click();

		await expect(page.getByRole('alert')).toContainText('Zprávu se nepodařilo odeslat.');
		await expect(page.getByRole('textbox', { name: 'Shrnutí jednou větou' })).toHaveValue(
			'__FAIL_SEND__'
		);
		await expect(page.getByRole('radio', { name: 'Chyba v aplikaci' })).toBeChecked();
	});

	test('rozepsaný text vydrží odchod na jinou stránku Nastavení', async ({ page }) => {
		await openApp(page, '/settings/feedback');
		await page.getByRole('textbox', { name: 'Shrnutí jednou větou' }).fill('Rozepsané shrnutí');

		const sidebar = page.getByRole('region', { name: 'Podokno nastavení' });
		await sidebar.getByRole('link', { name: 'O aplikaci' }).click();
		await page.waitForURL(/\/settings\/about$/);
		await sidebar.getByRole('link', { name: 'Napište nám' }).click();
		await page.waitForURL(/\/settings\/feedback$/);

		await expect(page.getByRole('textbox', { name: 'Shrnutí jednou větou' })).toHaveValue(
			'Rozepsané shrnutí'
		);
	});

	test('bez účtu nabídne jen náhradní cestu', async ({ page }) => {
		await setMockFlags(page, { noAccounts: true });
		await openApp(page, '/settings/feedback');

		await expect(page.getByText(/Nemáte nastavený žádný poštovní účet/)).toBeVisible();
		await expect(sendButton(page)).toHaveCount(0);
		await expect(page.getByRole('checkbox', { name: 'Přiložit diagnostiku' })).toHaveCount(0);
		await expect(page.getByRole('combobox', { name: 'Odeslat z účtu' })).toHaveCount(0);
		await expect(page.getByRole('button', { name: 'Zkopírovat zprávu' })).toBeVisible();
	});

	test('zkopíruje zprávu i s adresou a předmětem', async ({ page }) => {
		await page.addInitScript(() => {
			Object.defineProperty(navigator, 'clipboard', {
				configurable: true,
				value: {
					writeText: async (text: string) => {
						(window as unknown as { copiedText?: string }).copiedText = text;
					}
				}
			});
		});
		await openApp(page, '/settings/feedback');
		await fillReport(page);

		await page.getByRole('button', { name: 'Zkopírovat zprávu' }).click();

		await expect(page.getByRole('status').filter({ hasText: 'Zpráva je zkopírovaná' })).toHaveText(
			'Zpráva je zkopírovaná do schránky.'
		);
		const copied = await page.evaluate(
			() => (window as unknown as { copiedText?: string }).copiedText
		);
		expect(copied).toMatch(
			/^Komu: info@voxrox\.org\nPředmět: \[VoxRox Mail\] Chyba: Přesunutá zpráva zmizí\n\nPřesunu zprávu/
		);
	});

	test('příkazová paleta otevře formulář', async ({ page }) => {
		await setMockFlags(page, { e2e: true });
		await openApp(page, '/');
		await page.waitForFunction(() => typeof window.__MAIL_E2E__?.openPalette === 'function');
		await page.evaluate(() => {
			window.__MAIL_E2E__?.openPalette();
		});
		const input = page.locator('#command-palette-input');
		await expect(input).toBeFocused();

		await input.fill('nahlásit chybu');
		await page.getByRole('option', { name: 'Nahlásit problém nebo navrhnout funkci' }).click();

		await page.waitForURL(/\/settings\/feedback$/);
		await expect(page.locator('main h1')).toHaveText('Napište nám');
	});
});

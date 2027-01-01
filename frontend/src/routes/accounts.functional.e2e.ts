import { expect, test, type Page } from '@playwright/test';
import { openApp, setMockFlags, setPrefs } from './e2e-helpers';

test.beforeEach(async ({ page }) => {
	await setPrefs(page, { locale: 'cs', readingPane: 'right' });
});

type AccountMutationMethod = 'POST' | 'PUT';
type ProblemBody = { errorCode?: string };

async function accountApiRequest(
	page: Page,
	method: AccountMutationMethod,
	path: string,
	body: unknown
): Promise<{ status: number; body: ProblemBody | null }> {
	return page.evaluate(
		async ({ requestMethod, requestPath, requestBody }) => {
			const response = await fetch(requestPath, {
				method: requestMethod,
				headers: {
					Accept: 'application/json',
					'Content-Type': 'application/json',
					'X-API-KEY': 'e2e-test-key'
				},
				body: JSON.stringify(requestBody)
			});
			let responseBody: ProblemBody | null;
			try {
				responseBody = (await response.json()) as ProblemBody;
			} catch {
				responseBody = null;
			}
			return { status: response.status, body: responseBody };
		},
		{ requestMethod: method, requestPath: path, requestBody: body }
	);
}

test.describe('Accounts', () => {
	test('prázdný seznam účtů nabídne onboarding a otevře přidání prvního účtu', async ({ page }) => {
		await setMockFlags(page, { noAccounts: true });

		await openApp(page, '/settings/accounts');

		await expect(
			page.getByRole('heading', { level: 2, name: 'Přidejte první poštovní účet' })
		).toBeVisible();
		await expect(
			page.getByText('Začněte e-mailovou adresou. Známé poskytovatele předvyplníme automaticky')
		).toBeVisible();

		await page.getByRole('button', { name: 'Přidat první účet' }).click();
		await page.waitForURL('**/settings/accounts/new');
		await expect(page.locator('#wizard-email')).toBeFocused();
		await expect(page.locator('#wizard-email')).toHaveAttribute('placeholder', 'jmeno@domena.cz');
	});

	test('Gmail e-mail otevře OAuth panel s Google CTA bez IMAP formuláře', async ({ page }) => {
		await openApp(page, '/settings/accounts/new');

		await page.locator('#wizard-email').fill('someone@gmail.com');
		await page.getByRole('button', { name: 'Pokračovat' }).click();

		await expect(
			page.getByRole('heading', {
				name: 'Přihlášení k účtu someone@gmail.com'
			})
		).toBeVisible();
		await expect(page.getByRole('button', { name: 'Přihlásit přes Google' })).toBeVisible();
		await expect(page.locator('#acc-imap-host')).toHaveCount(0);
		// The page header said it again, "Přihlášení dokončete u poskytovatele.",
		// above the heading and the provider's own description, where focus on
		// the sign-in button passed it by.
		await expect(page.getByText('Přihlášení dokončete u poskytovatele')).toHaveCount(0);
	});

	/*
	 * The wizard matched the sign-in by the typed address alone, so an address an
	 * account already had was found on the first poll and reported added before the
	 * user had signed in. An address a sign-in owns is now refused before the
	 * browser opens: signing in again would only renew that account's sign-in.
	 */
	test('adresu, kterou už vlastní přihlášený účet, průvodce odmítne před otevřením prohlížeče', async ({
		page
	}) => {
		await setMockFlags(page, { oauthAccount: true });
		await openApp(page, '/settings/accounts/new');

		await page.locator('#wizard-email').fill('OAuth.User@gmail.com');
		await page.getByRole('button', { name: 'Pokračovat' }).click();
		await page.getByRole('button', { name: 'Přihlásit přes Google' }).click();

		await expect(page.getByRole('alert')).toHaveText(
			'Účet OAuth.User@gmail.com už v aplikaci je. Pokud vyžaduje nové přihlášení, použijte u něj v seznamu účtů tlačítko Znovu přihlásit.'
		);
		// Still on the sign-in step: nothing was started, so nothing is awaited.
		await expect(
			page.getByRole('heading', { name: 'Přihlášení k účtu OAuth.User@gmail.com' })
		).toBeVisible();
		await expect(page.getByText('Čekám na dokončení v prohlížeči…')).toHaveCount(0);
	});

	test('Outlook e-mail otevře OAuth panel s Microsoft CTA bez IMAP formuláře', async ({ page }) => {
		await openApp(page, '/settings/accounts/new');

		await page.locator('#wizard-email').fill('user@outlook.com');
		await page.getByRole('button', { name: 'Pokračovat' }).click();

		await expect(
			page.getByRole('heading', { name: 'Přihlášení k účtu user@outlook.com' })
		).toBeVisible();
		await expect(page.getByRole('button', { name: 'Přihlásit přes Microsoft' })).toBeVisible();
		await expect(page.locator('#acc-imap-host')).toHaveCount(0);
		// Microsoft takes no password over IMAP, an app password included, so the
		// way to one is not offered: it led to a login refused every time.
		await expect(page.getByRole('button', { name: 'Přihlásit se heslem aplikace' })).toHaveCount(0);
	});

	test('Seznam e-mail otevře provider flow s popisem hesla při 2FA a odkazem', async ({ page }) => {
		// Seznam takes the account password unless two-factor authentication is
		// on; the note used to say an app password was needed regardless. It is
		// the password field's description now, read on entering the field, not
		// a box above it that tabbing passed by.
		await openApp(page, '/settings/accounts/new');

		await page.locator('#wizard-email').fill('user@seznam.cz');
		await page.getByRole('button', { name: 'Pokračovat' }).click();

		await expect(page.getByRole('heading', { name: 'Detekováno: Seznam.cz' })).toBeVisible();
		// The page header used to add "Zkontrolujte údaje k účtu a doplňte
		// přihlášení k poštovnímu serveru.", which the heading and the fields
		// below already say, and which focus in the password field passed by.
		await expect(page.getByText('Zkontrolujte údaje k účtu')).toHaveCount(0);
		const passwordInput = page.locator('#acc-password');
		await expect(passwordInput).toBeFocused();
		await expect(passwordInput).toHaveAccessibleDescription(
			'Zadejte heslo k účtu na Seznam.cz. Máte-li tam zapnuté dvoufázové ověření, použijte místo něj heslo aplikace.'
		);
		await expect(page.getByRole('note')).toHaveCount(0);
		await expect(page.getByText('Zadejte heslo aplikace pro')).toHaveCount(0);
		await expect(
			page.getByRole('link', {
				name: 'Jak vytvořit heslo aplikace pro Seznam.cz (otevírá se v novém okně)',
				exact: true
			})
		).toHaveAttribute(
			'href',
			'https://o-seznam.cz/napoveda/ucet/dvoufazove-overeni/postovni-programy/'
		);
	});

	test('Gmail přes IMAP popíše heslo jako heslo aplikace', async ({ page }) => {
		await openApp(page, '/settings/accounts/new');

		await page.locator('#wizard-email').fill('jana@gmail.com');
		await page.getByRole('button', { name: 'Pokračovat' }).click();
		await page.getByRole('button', { name: 'Přihlásit se heslem aplikace' }).click();

		const form = page.getByRole('form', { name: 'Účet' });
		await expect(form.getByLabel('Heslo', { exact: true })).toHaveAccessibleDescription(
			'Zadejte heslo aplikace pro Google, ne hlavní heslo k účtu.'
		);
		await expect(
			form.getByRole('link', { name: 'Jak vytvořit heslo aplikace pro Google' })
		).toHaveAttribute('href', 'https://support.google.com/accounts/answer/185833');
	});

	test('Gmail přes IMAP pošle heslo aplikace bez mezer, se kterými ho Google ukazuje', async ({
		page
	}) => {
		await openApp(page, '/settings/accounts/new');

		await page.locator('#wizard-email').fill('jana@gmail.com');
		await page.getByRole('button', { name: 'Pokračovat' }).click();
		await page.getByRole('button', { name: 'Přihlásit se heslem aplikace' }).click();
		// As Google's dialog shows it: four groups of four.
		await page.locator('#acc-password').fill('abcd efgh ijkl mnop');

		const probeRequest = page.waitForRequest(
			(request) =>
				request.url().endsWith('/api/v1/accounts/test-connection') && request.method() === 'POST'
		);
		const createRequest = page.waitForRequest(
			(request) => request.url().endsWith('/api/v1/accounts') && request.method() === 'POST'
		);
		await page.getByRole('button', { name: 'Vytvořit účet' }).click();

		expect((await probeRequest).postDataJSON()).toMatchObject({
			providerId: 3,
			username: 'jana@gmail.com',
			password: 'abcdefghijklmnop'
		});
		expect((await createRequest).postDataJSON()).toMatchObject({
			providerId: 3,
			username: 'jana@gmail.com',
			password: 'abcdefghijklmnop'
		});
		await expect(page).toHaveURL(/\/settings\/accounts$/);
	});

	test('auto-resolve providera reaguje i na změnu e-mailové domény', async ({ page }) => {
		await openApp(page, '/settings/accounts/new');

		// Email-first wizard: manual setup opens the full form; switch to provider
		// mode and test auto-resolve inside the form, not in the stepped wizard.
		await page.getByRole('button', { name: 'Nastavit ručně' }).click();
		await expect(page.locator('#acc-email')).toBeFocused();
		await page.getByRole('radio', { name: 'Vybrat poskytovatele' }).click();

		const email = page.locator('#acc-email');
		const provider = page.locator('#acc-provider');
		const accountName = page.locator('#acc-accountName');

		await email.fill('tester@example.com');
		await expect(provider).toHaveValue('1');
		// Account name is derived from the e-mail domain label, first letter capitalised.
		await expect(accountName).toHaveValue('Example');

		await email.fill('personal@another.test');
		await expect(provider).toHaveValue('2');
		await expect(accountName).toHaveValue('Another');
	});

	/*
	 * What auto-detection found is said through the persistent live region, and
	 * an unknown domain says so on screen as well. The chip used to be a
	 * role="status" element inserted with its text already in it, which a
	 * screen reader does not reliably announce, and an unknown domain said
	 * nothing at all. The field's hint stays the hint: "looking up" used to
	 * replace it for the milliseconds the lookup takes.
	 */
	test('ruční nastavení ohlásí nalezeného poskytovatele i neznámou doménu', async ({ page }) => {
		await openApp(page, '/settings/accounts/new');
		await page.getByRole('button', { name: 'Nastavit ručně' }).click();
		await expect(page.locator('#acc-email')).toBeFocused();
		await page.getByRole('radio', { name: 'Vybrat poskytovatele' }).click();
		const email = page.locator('#acc-email');
		const live = page.locator('#live-region');
		// The same sentences also sit in the live region; what the form shows is asked of the form.
		const form = page.getByRole('form');

		await email.fill('tester@example.com');
		await expect(page.locator('#acc-provider')).toHaveValue('1');
		await expect(live).toContainText('Detekováno: Example Mail');
		await expect(email).toHaveAccessibleDescription('Adresa, ze které budete posílat poštu.');

		const unknown =
			'Poskytovatele pro tuto doménu neznáme, vyberte ho ze seznamu nebo použijte vlastní nastavení.';
		await email.fill('jan@neznama-domena.cz');
		await expect(form.getByText(unknown)).toBeVisible();
		await expect(live).toContainText(unknown);
		await expect(form.getByText('Detekováno: Example Mail')).toHaveCount(0);
		await expect(email).toHaveAccessibleDescription('Adresa, ze které budete posílat poštu.');
	});

	test('ruční výběr OAuth poskytovatele ve formuláři nabídne přihlášení místo hesla', async ({
		page
	}) => {
		await openApp(page, '/settings/accounts/new');

		// Unknown domain hosted at Microsoft → the wizard opens the form in "Vlastní nastavení".
		await page.locator('#wizard-email').fill('jan@firma.cz');
		await page.getByRole('button', { name: 'Pokračovat' }).click();
		await expect(page.getByRole('radio', { name: 'Vlastní nastavení' })).toBeChecked();

		// Switch to provider selection and pick Microsoft manually (Outlook OAuth flow).
		await page.getByRole('radio', { name: 'Vybrat poskytovatele' }).click();
		const providerSelect = page.locator('#acc-provider');
		// OAuth brands show up in the list as Google / Microsoft, not Gmail / Outlook.
		await expect(providerSelect.getByRole('option', { name: 'Google', exact: true })).toHaveCount(
			1
		);
		await expect(
			providerSelect.getByRole('option', { name: 'Microsoft', exact: true })
		).toHaveCount(1);
		await expect(providerSelect.getByRole('option', { name: 'Gmail', exact: true })).toHaveCount(0);
		await expect(providerSelect.getByRole('option', { name: 'Outlook', exact: true })).toHaveCount(
			0
		);
		await providerSelect.selectOption({ label: 'Microsoft' });

		// Microsoft takes no password, an app password included, so the sign-in is
		// the only way on. The username and password went, and so did Create and
		// Test connection: each logged in with a password refused every time.
		// Asked of the form: the work-account offer above it has a button of the
		// same name.
		const form = page.getByRole('form', { name: 'Účet' });
		const oauthCta = form.getByRole('button', { name: 'Přihlásit přes Microsoft' });
		const note = 'Microsoft nepřijímá přihlášení heslem, účet přidáte jen tímto přihlášením.';
		await expect(oauthCta).toBeVisible();
		await expect(oauthCta).toHaveAccessibleDescription(note);
		// Said as it appears: the fields it took went out of sight of the select.
		await expect(page.locator('#live-region')).toContainText(note);
		await expect(form.getByLabel('Uživatelské jméno')).toHaveCount(0);
		await expect(form.getByLabel('Heslo', { exact: true })).toHaveCount(0);
		await expect(form.getByRole('button', { name: 'Vytvořit účet' })).toHaveCount(0);
		await expect(form.getByRole('button', { name: 'Otestovat připojení' })).toHaveCount(0);
		// The sign-in is the next stop after the provider.
		await providerSelect.press('Tab');
		await expect(oauthCta).toBeFocused();
		await oauthCta.click();

		// Move on to the dedicated OAuth step with the entered e-mail, no IMAP/password.
		await expect(
			page.getByRole('heading', { name: 'Přihlášení k účtu jan@firma.cz' })
		).toBeVisible();
		await expect(page.getByRole('button', { name: 'Přihlásit přes Microsoft' })).toBeVisible();
		await expect(page.locator('#acc-imap-host')).toHaveCount(0);
		await expect(page.locator('#acc-password')).toHaveCount(0);
	});

	/*
	 * A form the wizard opened for one provider kept that provider's password
	 * description and offer after another was picked from the list, so Seznam
	 * switched to Microsoft still asked for a password and offered no sign-in.
	 */
	test('formulář otevřený pro Seznam po výběru Microsoftu nabídne jen přihlášení', async ({
		page
	}) => {
		await openApp(page, '/settings/accounts/new');
		await page.locator('#wizard-email').fill('user@seznam.cz');
		await page.getByRole('button', { name: 'Pokračovat' }).click();
		await page.getByRole('button', { name: 'Pokročilé nastavení' }).click();
		await page.getByRole('button', { name: 'Poskytovatel…' }).click();

		const form = page.getByRole('form', { name: 'Účet' });
		const providerSelect = form.getByLabel('Poskytovatel', { exact: true });
		await providerSelect.selectOption({ label: 'Microsoft' });
		await expect(form.getByRole('button', { name: 'Přihlásit přes Microsoft' })).toBeVisible();
		await expect(form.getByLabel('Heslo', { exact: true })).toHaveCount(0);
		await expect(form.getByRole('button', { name: 'Vytvořit účet' })).toHaveCount(0);

		// Back on Seznam, its password and its description return.
		await providerSelect.selectOption({ label: 'Seznam' });
		await expect(form.getByRole('button', { name: 'Přihlásit přes Microsoft' })).toHaveCount(0);
		await expect(form.getByLabel('Heslo', { exact: true })).toHaveAccessibleDescription(
			'Zadejte heslo k účtu na Seznam.cz. Máte-li tam zapnuté dvoufázové ověření, použijte místo něj heslo aplikace.'
		);
		await expect(form.getByRole('button', { name: 'Vytvořit účet' })).toBeVisible();
	});

	/*
	 * With Microsoft the sign-in is the form's only action, and it checks the
	 * address as Create does. An empty field used to reach the sign-in step
	 * with no address in its heading.
	 */
	test('přihlášení z formuláře bez e-mailu vrátí fokus na e-mail', async ({ page }) => {
		await openApp(page, '/settings/accounts/new');
		await page.getByRole('button', { name: 'Nastavit ručně' }).click();
		await page.getByRole('radio', { name: 'Vybrat poskytovatele' }).click();
		await page.locator('#acc-provider').selectOption({ label: 'Microsoft' });

		const form = page.getByRole('form', { name: 'Účet' });
		await form.getByRole('button', { name: 'Přihlásit přes Microsoft' }).click();

		const email = form.getByLabel('E-mail', { exact: true });
		await expect(email).toBeFocused();
		await expect(email).toHaveAttribute('aria-invalid', 'true');
		await expect(form.getByRole('alert')).toHaveText('Vyplňte e-mail.');
		await expect(page.getByRole('heading', { name: /^Přihlášení k účtu/ })).toHaveCount(0);
	});

	/*
	 * A Microsoft 365 or Google Workspace account signs in under its
	 * organization's own domain, which no template lists. The way to it used to
	 * be switching the form to provider selection and picking Microsoft from the
	 * list; the wizard now offers it next to the server settings.
	 */
	test('neznámá doména nabídne přihlášení pracovního nebo školního účtu', async ({ page }) => {
		await openApp(page, '/settings/accounts/new');

		await page.locator('#wizard-email').fill('jan@firma.cz');
		await page.getByRole('button', { name: 'Pokračovat' }).click();
		await expect(page.getByRole('radio', { name: 'Vlastní nastavení' })).toBeChecked();

		const offer = page.getByRole('group', { name: 'Pracovní nebo školní účet?' });
		await expect(offer.getByRole('button')).toHaveText([
			'Přihlásit přes Microsoft',
			'Přihlásit přes Google'
		]);
		await offer.getByRole('button', { name: 'Přihlásit přes Microsoft' }).click();

		await expect(
			page.getByRole('heading', { name: 'Přihlášení k účtu jan@firma.cz' })
		).toBeVisible();
		await expect(page.getByText('schválil správce vaší organizace')).toBeVisible();
		await expect(page.getByRole('button', { name: 'Přihlásit přes Microsoft' })).toBeVisible();
		await expect(page.locator('#acc-password')).toHaveCount(0);
	});

	test('známá doména nabídku pracovního účtu neukáže', async ({ page }) => {
		await openApp(page, '/settings/accounts/new');

		await page.locator('#wizard-email').fill('user@seznam.cz');
		await page.getByRole('button', { name: 'Pokračovat' }).click();

		await expect(page.getByRole('heading', { name: 'Detekováno: Seznam.cz' })).toBeVisible();
		await expect(page.getByRole('group', { name: 'Pracovní nebo školní účet?' })).toHaveCount(0);
	});

	test('založení účtu s vlastním IMAP/SMTP pošle imap+smtp blok bez providerId', async ({
		page
	}) => {
		await openApp(page, '/settings/accounts/new');

		// Unknown domain → the wizard sends us straight to form mode with
		// "Vlastní nastavení" preselected (no template matches the firma.cz domain).
		await page.locator('#wizard-email').fill('majitel@firma.cz');
		await page.getByRole('button', { name: 'Pokračovat' }).click();

		// The custom-settings toggle must be active.
		await expect(page.getByRole('radio', { name: 'Vlastní nastavení' })).toBeChecked();
		// Domain label "firma" → "Firma" (works for custom servers too, no provider needed).
		await expect(page.locator('#acc-accountName')).toHaveValue('Firma');
		await expect(page.locator('#acc-imap-host')).toHaveAttribute('placeholder', 'imap.domena.cz');
		await expect(page.locator('#acc-smtp-host')).toHaveAttribute('placeholder', 'smtp.domena.cz');

		await page.locator('#acc-imap-host').fill('imap.firma.cz');
		await page.locator('#acc-smtp-host').fill('smtp.firma.cz');
		await page.locator('#acc-accountName').fill('Firemní pošta');
		await page.locator('#acc-username').fill('majitel@firma.cz');
		await page.locator('#acc-password').fill('secret123');

		// Watch the outgoing requests — the credential probe has to precede the
		// create, and the create carries the XOR payload.
		const probeRequest = page.waitForRequest(
			(request) =>
				request.url().endsWith('/api/v1/accounts/test-connection') && request.method() === 'POST'
		);
		const createRequest = page.waitForRequest(
			(request) => request.url().endsWith('/api/v1/accounts') && request.method() === 'POST'
		);
		const initialSyncRequest = page.waitForRequest(
			(request) =>
				/\/api\/v1\/messages\/account\/\d+\/sync$/.test(request.url()) &&
				request.method() === 'POST'
		);
		await page.getByRole('button', { name: 'Vytvořit účet' }).click();
		await probeRequest;
		const request = await createRequest;
		const body = JSON.parse(request.postData() ?? '{}');

		expect(body.providerId).toBeUndefined();
		expect(body.imap).toMatchObject({ host: 'imap.firma.cz', port: 993, useSsl: true });
		expect(body.smtp).toMatchObject({ host: 'smtp.firma.cz', port: 465, useSsl: true });

		// After a successful create we return to the list; the new account carries the "Vlastní" label.
		await initialSyncRequest;
		await expect(page).toHaveURL(/\/settings\/accounts$/);
	});

	test('odmítnuté heslo účet nevytvoří a vrátí fokus na pole hesla', async ({ page }) => {
		await setMockFlags(page, { connectionTestAuthFailure: true });

		const createRequests: string[] = [];
		page.on('request', (request) => {
			if (request.method() === 'POST' && request.url().endsWith('/api/v1/accounts')) {
				createRequests.push(request.url());
			}
		});

		await openApp(page, '/settings/accounts/new');

		await page.locator('#wizard-email').fill('majitel@firma.cz');
		await page.getByRole('button', { name: 'Pokračovat' }).click();
		await page.locator('#acc-imap-host').fill('imap.firma.cz');
		await page.locator('#acc-smtp-host').fill('smtp.firma.cz');
		await page.locator('#acc-username').fill('majitel@firma.cz');
		await page.locator('#acc-password').fill('spatne-heslo');

		const probeRequest = page.waitForRequest(
			(request) =>
				request.url().endsWith('/api/v1/accounts/test-connection') && request.method() === 'POST'
		);
		await page.getByRole('button', { name: 'Vytvořit účet' }).click();
		await probeRequest;

		await expect(page.getByRole('alert')).toContainText('Chybné přihlašovací údaje k e-mailu.');
		// The account must not exist: no POST /accounts, and the wizard stays open.
		expect(createRequests).toHaveLength(0);
		await expect(page).toHaveURL(/\/settings\/accounts\/new$/);
		await expect(page.locator('#acc-password')).toBeFocused();
	});

	test('test připojení ověří formulář bez vytvoření účtu', async ({ page }) => {
		await openApp(page, '/settings/accounts/new');

		await page.locator('#wizard-email').fill('majitel@firma.cz');
		await page.getByRole('button', { name: 'Pokračovat' }).click();
		await page.locator('#acc-imap-host').fill('imap.firma.cz');
		await page.locator('#acc-smtp-host').fill('smtp.firma.cz');
		await page.locator('#acc-username').fill('majitel@firma.cz');
		await page.locator('#acc-password').fill('secret123');

		const testRequest = page.waitForRequest(
			(request) =>
				request.url().endsWith('/api/v1/accounts/test-connection') && request.method() === 'POST'
		);
		await page.getByRole('button', { name: 'Otestovat připojení' }).click();
		const request = await testRequest;
		const body = JSON.parse(request.postData() ?? '{}');

		expect(body).toMatchObject({
			accountId: null,
			email: 'majitel@firma.cz',
			username: 'majitel@firma.cz',
			password: 'secret123',
			imap: { host: 'imap.firma.cz', port: 993, useSsl: true },
			smtp: { host: 'smtp.firma.cz', port: 465, useSsl: true }
		});
		await expect(
			page.getByText('Připojení k serverům pro příjem i odesílání pošty je ověřené.')
		).toBeVisible();
		await expect(page).toHaveURL(/\/settings\/accounts\/new$/);
	});

	test('Zadat jiný e-mail vrátí wizard na první krok', async ({ page }) => {
		await openApp(page, '/settings/accounts/new');

		await page.locator('#wizard-email').fill('majitel@firma.cz');
		await page.getByRole('button', { name: 'Pokračovat' }).click();
		await expect(page.locator('#acc-email')).toHaveValue('majitel@firma.cz');

		await page.getByRole('button', { name: 'Zadat jiný e-mail' }).click();

		await expect(page.locator('#wizard-email')).toBeVisible();
		await expect(page.locator('#wizard-email')).toBeFocused();
		await expect(page.locator('#acc-email')).toHaveCount(0);
	});

	test('toggle umožní přepnout z provider na vlastní a zpět bez ztráty zadaných údajů', async ({
		page
	}) => {
		await openApp(page, '/settings/accounts/new');
		await page.getByRole('button', { name: 'Nastavit ručně' }).click();
		await page.getByRole('radio', { name: 'Vybrat poskytovatele' }).click();

		// In provider mode fill the e-mail; auto-resolve matches a template.
		await page.locator('#acc-email').fill('tester@example.com');
		const providerSelect = page.locator('#acc-provider');
		await expect(providerSelect).toHaveValue('1');

		// Switching to "Vlastní nastavení" takes the host/ports over from the selected template.
		await page.getByRole('radio', { name: 'Vlastní nastavení' }).click();
		await expect(page.locator('#acc-imap-host')).toHaveValue('imap.example.com');
		await expect(page.locator('#acc-imap-port')).toHaveValue('993');
		await expect(page.locator('#acc-smtp-host')).toHaveValue('smtp.example.com');

		// Back to provider mode — the dropdown shows again.
		await page.getByRole('radio', { name: 'Vybrat poskytovatele' }).click();
		await expect(providerSelect).toBeVisible();
	});

	test('MSW odmítne neplatné account payloady stejně jako backend kontrakt', async ({ page }) => {
		await openApp(page, '/settings/accounts/new');
		await page.waitForFunction(() => typeof window.__MAIL_MSW__?.reset === 'function');
		await page.evaluate(() => window.__MAIL_MSW__?.reset());

		const validProviderPayload = {
			accountName: 'Nový účet',
			email: 'valid-provider@example.test',
			displayName: null,
			providerId: 1,
			username: 'valid-provider@example.test',
			password: 'secret123',
			active: true
		};
		const validCustomPayload = {
			accountName: 'Nový účet',
			email: 'valid-custom@example.test',
			displayName: null,
			imap: { host: 'imap.example.test', port: 993, useSsl: true },
			smtp: { host: 'smtp.example.test', port: 465, useSsl: true },
			username: 'valid-custom@example.test',
			password: 'secret123',
			active: true
		};

		const providerCustomConflict = {
			status: 400,
			errorCode: 'ACCOUNT_XOR',
			byMethod: {
				POST: { ...validProviderPayload, imap: validCustomPayload.imap },
				PUT: { ...validProviderPayload, imap: validCustomPayload.imap }
			}
		};
		const missingServerConfig = {
			status: 400,
			errorCode: 'ACCOUNT_CONFIG_REQUIRED',
			byMethod: {
				POST: {
					accountName: 'Bez serveru',
					email: 'missing-config@example.test',
					username: 'missing-config@example.test',
					password: 'secret123'
				},
				PUT: {
					accountName: 'Bez serveru',
					email: 'missing-config@example.test',
					username: 'missing-config@example.test',
					password: 'secret123',
					active: true
				}
			}
		};
		const incompleteCustomConfig = {
			status: 400,
			errorCode: 'ACCOUNT_CUSTOM_INCOMPLETE',
			byMethod: {
				POST: { ...validCustomPayload, smtp: undefined },
				PUT: { ...validCustomPayload, smtp: undefined }
			}
		};
		const missingProvider = {
			status: 404,
			errorCode: 'PROVIDER_NOT_FOUND',
			byMethod: {
				POST: { ...validProviderPayload, providerId: 999 },
				PUT: { ...validProviderPayload, providerId: 999 }
			}
		};
		const duplicateEmail = {
			status: 409,
			errorCode: 'ACCOUNT_EXISTS',
			byMethod: {
				POST: { ...validProviderPayload, email: 'tester@example.com' },
				PUT: { ...validProviderPayload, email: 'personal@another.test' }
			}
		};

		const cases: Array<{
			method: AccountMutationMethod;
			path: string;
			body: unknown;
			status: number;
			errorCode: string;
		}> = [
			providerCustomConflict,
			missingServerConfig,
			incompleteCustomConfig,
			missingProvider,
			duplicateEmail
		].flatMap(({ status, errorCode, byMethod }) =>
			(Object.entries(byMethod) as Array<[AccountMutationMethod, unknown]>).map(
				([method, body]) => ({
					method,
					path: method === 'POST' ? '/api/v1/accounts' : '/api/v1/accounts/1',
					body,
					status,
					errorCode
				})
			)
		);

		for (const item of cases) {
			const response = await accountApiRequest(page, item.method, item.path, item.body);
			expect(response.status).toBe(item.status);
			expect(response.body).toMatchObject({ errorCode: item.errorCode });
		}
	});

	test('seznam účtů zobrazí všechny existující účty s odkazem Upravit a tlačítkem Smazat', async ({
		page
	}) => {
		await openApp(page, '/settings/accounts');

		await expect(page.getByRole('heading', { level: 1, name: 'Účty' })).toBeVisible();

		const workRow = page.getByRole('listitem').filter({ hasText: 'Pracovní účet' });
		await expect(workRow.getByText('tester@example.com')).toBeVisible();
		await expect(workRow.getByRole('link', { name: 'Upravit' })).toBeVisible();
		await expect(workRow.getByRole('button', { name: 'Smazat' })).toBeVisible();

		const personalRow = page.getByRole('listitem').filter({ hasText: 'Soukromý účet' });
		await expect(personalRow.getByText('personal@another.test')).toBeVisible();
		await expect(personalRow.getByRole('link', { name: 'Upravit' })).toBeVisible();

		// The edit affordance opens an account that already exists, at its own
		// route, so it is a link and carries the address it goes to. "Přidat účet"
		// stays a button — it makes an account rather than opening one.
		await workRow.getByRole('link', { name: 'Upravit' }).click();
		await page.waitForURL('**/settings/accounts/1');
	});

	/*
	 * By name, not in the order added: the fixture adds the Gmail account last.
	 * The From field and the "Contact us" form name an account by its sender, so
	 * the order shows there by the address. The account switcher's order is held
	 * in a11y.e2e.ts.
	 */
	test('Nastavení, pole Od i Napište nám řadí účty podle názvu a předvyberou aktivní účet', async ({
		page
	}) => {
		await setMockFlags(page, { oauthAccount: true });
		await setPrefs(page, { activeAccountId: 1 });
		await openApp(page, '/settings/accounts');

		await expect(
			page.getByRole('main').getByRole('listitem').filter({ hasText: 'Upravit' })
		).toContainText(['Gmail', 'Pracovní účet', 'Soukromý účet']);

		for (const [path, name] of [
			['/compose', 'Od:'],
			['/settings/feedback', 'Odeslat z účtu']
		] as const) {
			await openApp(page, path);

			const from = page.getByRole('combobox', { name, exact: true });
			await expect(from.getByRole('option')).toHaveText([
				'oauth.user@gmail.com',
				'Tester <tester@example.com>',
				'personal@another.test'
			]);
			await expect(from).toHaveValue('1');
		}
	});

	test('účet s trvalou chybou má v seznamu chybový stav místo Aktivní', async ({ page }) => {
		await openApp(page, '/settings/accounts');

		const workRow = page.getByRole('listitem').filter({ hasText: 'Pracovní účet' });
		await expect(workRow.getByText('Aktivní')).toBeVisible();

		// Gate on the subscription, not on rendering: a push into an empty client
		// set is dropped, and the shell exists before the stream is subscribed.
		await page.waitForFunction(() => window.__MAIL_MSW__?.syncStreamConnected() === true);
		await page.evaluate(() =>
			window.__MAIL_MSW__?.pushSyncFailed(
				1,
				'MAIL_SYNC_ACCOUNT_FAILED',
				'Account sync failed: MailAuthenticationException'
			)
		);

		// `active` stays true throughout — the badge has to follow the standing
		// error, otherwise a rejected password reads as a healthy account.
		await expect(workRow.getByText('Chyba', { exact: true })).toBeVisible();
		await expect(workRow.getByText('Aktivní')).toHaveCount(0);
		await expect(
			workRow.getByText('Account sync failed: MailAuthenticationException')
		).toBeVisible();
	});

	/*
	 * A sign-in that succeeded left the row as it was, warning badge, button and
	 * the provider's refusal under them, until the app was restarted: the backend
	 * clears the flag when the sign-in's callback lands, and nothing told the list.
	 */
	test('úspěšné nové přihlášení z výpisu smaže chybu, kterou výpis ukazoval', async ({ page }) => {
		await setMockFlags(page, { oauthAccountRequiresReauth: true });
		const syncRequests: string[] = [];
		page.on('request', (request) => {
			if (
				request.method() === 'POST' &&
				/\/api\/v1\/messages\/account\/3\/sync$/.test(request.url())
			) {
				syncRequests.push(request.url());
			}
		});

		await openApp(page, '/settings/accounts');

		const row = page.getByRole('listitem').filter({ hasText: 'oauth.user@gmail.com' });
		const refusal = row.getByText(/Poskytovatel pošty odmítl aplikaci přístup ke schránce/);
		await expect(row.getByText('Vyžaduje nové přihlášení')).toBeVisible();
		await expect(refusal).toBeVisible();

		const signIn = row.getByRole('button', { name: 'Znovu přihlásit' });
		await signIn.click();
		await expect(signIn).toBeFocused();
		// The e2e build opens no browser; this is the sign-in's callback landing.
		await page.evaluate(() => window.__MAIL_MSW__?.completeReauth(3));

		await expect(row.getByText('Aktivní')).toBeVisible();
		await expect(refusal).toHaveCount(0);
		await expect(signIn).toHaveCount(0);
		// The button took focus with it, which left it on <body>.
		await expect(row.getByRole('link', { name: 'Upravit' })).toBeFocused();
		await expect(
			page
				.getByRole('region', { name: 'Oznámení' })
				.getByText('Účet oauth.user@gmail.com je znovu přihlášený.')
		).toBeVisible();
		// Synchronized now, not at the next scheduled pass.
		await expect.poll(() => syncRequests.length).toBe(1);
	});

	test('smazání účtu z výpisu zavolá DELETE a odebere řádek ze seznamu', async ({ page }) => {
		const deleteUrls: string[] = [];
		page.on('request', (request) => {
			if (request.method() === 'DELETE' && /\/api\/v1\/accounts\/\d+$/.test(request.url())) {
				deleteUrls.push(request.url());
			}
		});

		await openApp(page, '/settings/accounts');

		const personalRow = page.getByRole('listitem').filter({ hasText: 'Soukromý účet' });
		await personalRow.getByRole('button', { name: 'Smazat' }).click();

		const dialog = page.getByRole('dialog', { name: 'Smazat účet' });
		await expect(dialog).toBeVisible();
		await dialog.getByRole('button', { name: 'Smazat' }).click();

		await expect(page.getByText('Soukromý účet')).toHaveCount(0);
		await expect(page.getByText('Pracovní účet')).toBeVisible();
		expect(deleteUrls).toHaveLength(1);
		expect(deleteUrls[0]).toMatch(/\/api\/v1\/accounts\/2$/);
	});

	test('úprava existujícího účtu uloží změnu jména přes PUT a vrátí na výpis', async ({ page }) => {
		const putBodies: unknown[] = [];
		const probeRequests: string[] = [];
		page.on('request', (request) => {
			if (request.method() === 'PUT' && /\/api\/v1\/accounts\/2$/.test(request.url())) {
				putBodies.push(request.postDataJSON());
			}
			if (request.url().endsWith('/api/v1/accounts/test-connection')) {
				probeRequests.push(request.url());
			}
		});

		await openApp(page, '/settings/accounts/2');

		await expect(
			page.getByRole('heading', { level: 1, name: /Upravit účet: Soukromý účet/ })
		).toBeVisible();

		const accountNameInput = page.locator('#acc-accountName');
		await expect(accountNameInput).toHaveValue('Soukromý účet');
		await accountNameInput.fill('Soukromý – přejmenovaný');

		await page.getByRole('button', { name: 'Uložit změny' }).click();

		await page.waitForURL('**/settings/accounts');
		await expect(page.getByText('Soukromý – přejmenovaný')).toBeVisible();

		expect(putBodies).toHaveLength(1);
		expect(putBodies[0]).toMatchObject({
			accountName: 'Soukromý – přejmenovaný',
			email: 'personal@another.test'
		});
		// Nothing touched the login, so the save must not have gone near the
		// server — an unreachable host cannot hold a rename hostage.
		expect(probeRequests).toHaveLength(0);
	});

	test('úprava účtu pošle textová pole bez okolních mezer, podpis jako blok, prázdné jako null', async ({
		page
	}) => {
		const putBodies: unknown[] = [];
		const probeRequests: string[] = [];
		page.on('request', (request) => {
			if (request.method() === 'PUT' && /\/api\/v1\/accounts\/2$/.test(request.url())) {
				putBodies.push(request.postDataJSON());
			}
			if (request.url().endsWith('/api/v1/accounts/test-connection')) {
				probeRequests.push(request.url());
			}
		});

		await openApp(page, '/settings/accounts/2');
		await expect(page.locator('#acc-accountName')).toHaveValue('Soukromý účet');

		await page.locator('#acc-accountName').fill('  Soukromý účet ');
		// A pasted address with a trailing space: the form's check trims it, the
		// server's used to refuse it.
		await page.locator('#acc-email').fill('personal@another.test ');
		await page.locator('#acc-displayName').fill('   ');
		// A signature is a block: its blank lines at the ends go, the indentation
		// its lines share stays.
		await page.locator('#acc-signature').fill('\n  Jan Novák\n  VoxRox  \n\n');
		await page.getByRole('button', { name: 'Uložit změny' }).click();

		await page.waitForURL('**/settings/accounts');
		expect(putBodies).toHaveLength(1);
		expect(putBodies[0]).toMatchObject({
			accountName: 'Soukromý účet',
			email: 'personal@another.test',
			displayName: null,
			signature: '  Jan Novák\n  VoxRox'
		});
		// Stripped, the address is the one already stored, so the save did not
		// treat it as a changed login.
		expect(probeRequests).toHaveLength(0);
	});

	test('změna hesla v editaci se neuloží, když ho server odmítne', async ({ page }) => {
		await setMockFlags(page, { connectionTestAuthFailure: true });

		const putRequests: string[] = [];
		page.on('request', (request) => {
			if (request.method() === 'PUT' && /\/api\/v1\/accounts\/2$/.test(request.url())) {
				putRequests.push(request.url());
			}
		});

		await openApp(page, '/settings/accounts/2');

		await page.getByRole('button', { name: 'Změnit heslo' }).click();
		await page.locator('#acc-password').fill('spatne-heslo');

		const probeRequest = page.waitForRequest(
			(request) =>
				request.url().endsWith('/api/v1/accounts/test-connection') && request.method() === 'POST'
		);
		await page.getByRole('button', { name: 'Uložit změny' }).click();
		await probeRequest;

		await expect(page.getByRole('alert')).toContainText('Chybné přihlašovací údaje k e-mailu.');
		expect(putRequests).toHaveLength(0);
		await expect(page).toHaveURL(/\/settings\/accounts\/2$/);
		await expect(page.locator('#acc-password')).toBeFocused();
	});

	test('vypnout rozbitý účet jde i když by se přihlášení nepovedlo', async ({ page }) => {
		await setMockFlags(page, { connectionTestAuthFailure: true });

		const putBodies: unknown[] = [];
		const probeRequests: string[] = [];
		page.on('request', (request) => {
			if (request.method() === 'PUT' && /\/api\/v1\/accounts\/2$/.test(request.url())) {
				putBodies.push(request.postDataJSON());
			}
			if (request.url().endsWith('/api/v1/accounts/test-connection')) {
				probeRequests.push(request.url());
			}
		});

		await openApp(page, '/settings/accounts/2');

		// A password the server rejects, plus the account switched off: the point
		// of unticking is to stop a failing account, so the probe must not gate it.
		await page.getByRole('button', { name: 'Změnit heslo' }).click();
		await page.locator('#acc-password').fill('spatne-heslo');
		await page.getByRole('checkbox', { name: 'Účet je aktivní (synchronizuje se)' }).uncheck();

		await page.getByRole('button', { name: 'Uložit změny' }).click();

		await page.waitForURL('**/settings/accounts');
		expect(probeRequests).toHaveLength(0);
		expect(putBodies).toHaveLength(1);
		expect(putBodies[0]).toMatchObject({ active: false });
	});

	test('heslo se v editaci otevírá tlačítkem Změnit heslo a jde ho zase ponechat', async ({
		page
	}) => {
		const putBodies: unknown[] = [];
		const probeRequests: string[] = [];
		page.on('request', (request) => {
			if (request.method() === 'PUT' && /\/api\/v1\/accounts\/2$/.test(request.url())) {
				putBodies.push(request.postDataJSON());
			}
			if (request.url().endsWith('/api/v1/accounts/test-connection')) {
				probeRequests.push(request.url());
			}
		});

		await openApp(page, '/settings/accounts/2');

		// The stored password is a state, not an empty box with a note under it.
		const form = page.getByRole('form', { name: 'Účet' });
		const change = form.getByRole('button', { name: 'Změnit heslo' });
		await expect(change).toHaveAccessibleDescription('Uložené heslo zůstane, dokud ho nezměníte.');
		await expect(form.getByLabel('Heslo', { exact: true })).toHaveCount(0);

		await change.click();
		const passwordInput = form.getByLabel('Heslo', { exact: true });
		await expect(passwordInput).toBeFocused();
		await passwordInput.fill('rozepsane-heslo');

		await form.getByRole('button', { name: 'Ponechat uložené heslo' }).click();
		await expect(change).toBeFocused();
		await expect(form.getByLabel('Heslo', { exact: true })).toHaveCount(0);

		await form.getByRole('button', { name: 'Uložit změny' }).click();
		await page.waitForURL('**/settings/accounts');
		// What was typed before "keep" went with the field: nothing to send, nothing to probe.
		expect(putBodies).toHaveLength(1);
		expect(putBodies[0]).toMatchObject({ password: null });
		expect(probeRequests).toHaveLength(0);
	});

	/*
	 * The backend's limits are checked in the form and said at the field, the
	 * first one focused. The signature used to stop typing at its maxlength
	 * and the rest went to the server, whose answer named no field.
	 */
	test('příliš dlouhé zobrazované jméno a podpis odmítne u polí, bez odeslání', async ({
		page
	}) => {
		const putRequests: string[] = [];
		page.on('request', (request) => {
			if (request.method() === 'PUT' && /\/api\/v1\/accounts\/2$/.test(request.url())) {
				putRequests.push(request.url());
			}
		});

		await openApp(page, '/settings/accounts/2');
		const form = page.getByRole('form', { name: 'Účet' });
		const displayName = form.getByLabel('Zobrazované jméno', { exact: true });
		const signature = form.getByLabel('Text podpisu', { exact: true });
		await expect(signature).not.toHaveAttribute('maxlength');

		await displayName.fill('d'.repeat(101));
		await signature.fill('s'.repeat(10001));
		await expect(signature).toHaveValue('s'.repeat(10001));
		await form.getByRole('button', { name: 'Uložit změny' }).click();

		await expect(displayName).toBeFocused();
		await expect(displayName).toHaveAccessibleDescription(
			/Zobrazované jméno může mít nejvýš 100 znaků\.$/
		);
		await expect(signature).toHaveAccessibleDescription(/Podpis může mít nejvýš 10 000 znaků\.$/);
		expect(putRequests).toHaveLength(0);
	});

	test('otevřené pole pro nové heslo nejde uložit prázdné', async ({ page }) => {
		const putRequests: string[] = [];
		page.on('request', (request) => {
			if (request.method() === 'PUT' && /\/api\/v1\/accounts\/2$/.test(request.url())) {
				putRequests.push(request.url());
			}
		});

		await openApp(page, '/settings/accounts/2');
		const form = page.getByRole('form', { name: 'Účet' });
		await form.getByRole('button', { name: 'Změnit heslo' }).click();
		await form.getByRole('button', { name: 'Uložit změny' }).click();

		const passwordInput = form.getByLabel('Heslo', { exact: true });
		await expect(passwordInput).toBeFocused();
		await expect(passwordInput).toHaveAccessibleDescription('Vyplňte heslo.');
		expect(putRequests).toHaveLength(0);
	});

	test('odmítnuté uložené heslo pošle fokus na Změnit heslo', async ({ page }) => {
		await setMockFlags(page, { connectionTestAuthFailure: true });

		const putRequests: string[] = [];
		page.on('request', (request) => {
			if (request.method() === 'PUT' && /\/api\/v1\/accounts\/2$/.test(request.url())) {
				putRequests.push(request.url());
			}
		});

		await openApp(page, '/settings/accounts/2');

		// A new username is probed with the stored password. When the server
		// refuses it, the fix may be either, so focus goes to the password's
		// control without opening a field that would then insist on a password.
		const form = page.getByRole('form', { name: 'Účet' });
		await form.getByLabel('Uživatelské jméno', { exact: true }).fill('jiny@another.test');

		const probeRequest = page.waitForRequest(
			(request) =>
				request.url().endsWith('/api/v1/accounts/test-connection') && request.method() === 'POST'
		);
		await form.getByRole('button', { name: 'Uložit změny' }).click();
		await probeRequest;

		await expect(page.getByRole('alert')).toContainText('Chybné přihlašovací údaje k e-mailu.');
		expect(putRequests).toHaveLength(0);
		await expect(form.getByRole('button', { name: 'Změnit heslo' })).toBeFocused();
		await expect(form.getByLabel('Heslo', { exact: true })).toHaveCount(0);
	});

	test('účet s přihlášením přes Google nenabízí uživatelské jméno ani heslo', async ({ page }) => {
		await setMockFlags(page, { oauthAccount: true });

		const putBodies: unknown[] = [];
		page.on('request', (request) => {
			if (request.method() === 'PUT' && /\/api\/v1\/accounts\/3$/.test(request.url())) {
				putBodies.push(request.postDataJSON());
			}
		});

		await openApp(page, '/settings/accounts/3');

		// The address the account signs in with is the E-mail field's; nothing
		// stands in for Username and Password to say it a second time.
		const form = page.getByRole('form', { name: 'Účet' });
		await expect(form.getByLabel('E-mail', { exact: true })).toHaveValue('oauth.user@gmail.com');
		await expect(form.getByLabel('Uživatelské jméno', { exact: true })).toHaveCount(0);
		await expect(form.getByRole('button', { name: 'Změnit heslo' })).toHaveCount(0);
		await expect(form.getByLabel('Heslo', { exact: true })).toHaveCount(0);

		// The rest of the account still saves, with the stored username sent back
		// as it was: the backend does not take a different one for such an account.
		await form.getByLabel('Název účtu', { exact: true }).fill('Gmail – přejmenovaný');
		await form.getByRole('button', { name: 'Uložit změny' }).click();
		await page.waitForURL('**/settings/accounts');
		expect(putBodies).toHaveLength(1);
		expect(putBodies[0]).toMatchObject({
			accountName: 'Gmail – přejmenovaný',
			username: 'oauth.user@gmail.com',
			password: null
		});
	});

	test('poznámka o hesle aplikace u Seznamu patří k otevřenému poli hesla', async ({ page }) => {
		// On an edit the note used to stand above "Změnit heslo" and talk about a
		// field that was not there. It now comes with the field, as its
		// description, and the guide link follows the field.
		await setMockFlags(page, { seznamAccount: true });
		await openApp(page, '/settings/accounts/5');

		const form = page.getByRole('form', { name: 'Účet' });
		const change = form.getByRole('button', { name: 'Změnit heslo' });
		await expect(change).toBeVisible();
		await expect(form.getByText('dvoufázové ověření')).toHaveCount(0);
		await expect(form.getByRole('link', { name: /Jak vytvořit heslo aplikace/ })).toHaveCount(0);

		await change.click();
		const passwordInput = form.getByLabel('Heslo', { exact: true });
		await expect(passwordInput).toBeFocused();
		await expect(passwordInput).toHaveAccessibleDescription(
			'Zadejte heslo k účtu na Seznam.cz. Máte-li tam zapnuté dvoufázové ověření, použijte místo něj heslo aplikace.'
		);
		// The description is read with the field and hidden where it stands, so
		// browse mode does not read it twice; the guide link is the next stop.
		await expect(form).toMatchAriaSnapshot(`
			- textbox "Heslo"
			- link "Jak vytvořit heslo aplikace pro Seznam.cz (otevírá se v novém okně)"
			- button "Ponechat uložené heslo"
		`);
	});
});

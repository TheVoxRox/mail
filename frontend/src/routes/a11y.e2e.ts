import { fileURLToPath } from 'node:url';
import { expect, test, type Locator, type Page } from '@playwright/test';
import {
	apgLosses,
	bodyFrame,
	choiceLabelLosses,
	contactGrid,
	contextChangeLosses,
	czechLosses,
	languageLosses,
	conversationGrid,
	expectNoFindings,
	focusIndicatorLosses,
	messageGrid,
	openApp,
	recordServedText,
	reflowLosses,
	rowsOf,
	searchResultsGrid,
	setMockFlags,
	setPrefs,
	textSpacingLosses,
	waitForFocus,
	waitForRootRedirect,
	wcagScan,
	zoomLosses,
	type Locale,
	type MockFlags
} from './e2e-helpers';

test.setTimeout(60000);

const mailFixture = {
	accountId: 1,
	folderName: 'INBOX',
	stableId: 'msg-01'
};

/**
 * Every screen of the app that must pass the basic a11y check.
 * `/` is not listed — it redirects right away; the other tests below cover it.
 *
 * `ready` is what the scan waits for, and it has to be the page's own content.
 * `openApp` returns once `<main>` exists, which is already true of the boot
 * screen ("Spouštím službu pošty…"), and that is what every
 * scan here used to measure: the same eight elements on all fourteen routes,
 * while the data and most of the controls arrived after axe had finished. The
 * scans stayed green through a badge that failed 1.4.3 for that reason (#675).
 * So `ready` names something only the loaded page has — its data where it has
 * any, its heading where it does not. It takes the locale, because the
 * English sweep waits for the same element by its English name.
 */
const routes: ReadonlyArray<{
	path: string;
	name: string;
	ready: (page: Page, locale: Locale) => Locator;
	flags?: MockFlags;
}> = [
	{
		path: '/settings/appearance',
		name: 'Nastavení vzhledu',
		ready: (page, locale) => page.getByRole('combobox', { name: say(locale, 'Téma', 'Theme') })
	},
	{
		path: '/settings/language',
		name: 'Nastavení jazyka',
		ready: (page, locale) => page.getByRole('combobox', { name: say(locale, 'Jazyk', 'Language') })
	},
	{
		path: '/settings/shortcuts',
		name: 'Nastavení klávesových zkratek',
		ready: (page, locale) =>
			page.getByRole('heading', { name: say(locale, 'Navigace', 'Navigation') })
	},
	{
		path: '/settings/about',
		name: 'Nastavení aplikace',
		ready: (page, locale) =>
			page.getByText(
				say(
					locale,
					'Aplikace je připojená ke službě pošty.',
					'The application is connected to the mail service.'
				)
			)
	},
	{
		path: '/settings/feedback',
		name: 'Napište nám',
		ready: (page, locale) =>
			page.getByRole('textbox', {
				name: say(locale, 'Shrnutí jednou větou', 'Summary in one sentence')
			})
	},
	{
		path: '/settings/feedback',
		name: 'Napište nám bez účtu',
		ready: (page, locale) =>
			page.getByRole('button', { name: say(locale, 'Zkopírovat zprávu', 'Copy the message') }),
		flags: { noAccounts: true }
	},
	{
		path: '/settings/accounts',
		name: 'Seznam účtů',
		ready: (page) => page.getByText('tester@example.com')
	},
	{
		path: '/settings/accounts/new',
		name: 'Nový účet',
		ready: (page) => page.getByRole('textbox', { name: /^E-?mail/ })
	},
	{
		path: '/settings/accounts/1',
		name: 'Detail účtu',
		ready: (page, locale) => page.getByRole('form', { name: say(locale, 'Účet', 'Account') })
	},
	{
		path: '/settings/accounts/4',
		name: 'Detail účtu s vlastním serverem',
		ready: (page, locale) => page.getByRole('form', { name: say(locale, 'Účet', 'Account') }),
		flags: { customAccount: true }
	},
	{
		path: '/compose',
		name: 'Nová zpráva',
		// Send is disabled until the prefill is done; the body field is there before it.
		ready: (page, locale) =>
			page
				.getByRole('button', { name: say(locale, 'Odeslat', 'Send') })
				.and(page.locator(':enabled'))
	},
	{
		// A draft whose text the app cannot show opens a notice in place of the
		// form (content-rendering audit, F6), a state of the composer no other
		// screen reaches.
		path: '/compose?draft=draft-encrypted',
		name: 'Koncept, který nejde upravit',
		ready: (page, locale) =>
			page.getByRole('heading', {
				level: 1,
				name: say(locale, 'Koncept nejde upravit', 'This draft cannot be edited')
			}),
		flags: { withheldDraft: true }
	},
	{
		path: '/compose?draft=draft-incomplete',
		name: 'Koncept, kterému chybí část',
		ready: (page, locale) =>
			page.getByRole('heading', {
				level: 1,
				name: say(locale, 'Koncept nejde upravit', 'This draft cannot be edited')
			}),
		flags: { incompleteBody: true }
	},
	{
		path: '/contacts',
		name: 'Kontakty bez účtu',
		ready: (page, locale) => contactGrid(page, locale).getByRole('row').nth(1),
		flags: { noAccounts: true }
	},
	{
		path: '/contacts',
		name: 'Kontakty',
		ready: (page, locale) => contactGrid(page, locale).getByRole('row').nth(1)
	},
	{
		path: '/contacts?create=1',
		name: 'Nový kontakt',
		ready: (page, locale) =>
			page.getByRole('form', { name: say(locale, 'Nový kontakt', 'New contact') })
	},
	{
		path: '/search/1?q=test',
		name: 'Hledání',
		ready: (page, locale) => rowsOf(searchResultsGrid(page, locale)).first()
	},
	{
		path: '/mail/1/INBOX',
		name: 'Výpis složky',
		ready: (page, locale) => rowsOf(messageGrid(page, locale)).first()
	},
	{
		// The bulk bar offers emptying the folder here, with nothing ticked (#1078).
		path: '/mail/1/TRASH',
		name: 'Koš',
		ready: (page, locale) => rowsOf(messageGrid(page, locale)).first()
	},
	{
		path: `/mail/${mailFixture.accountId}/${mailFixture.folderName}/${mailFixture.stableId}`,
		name: 'Detail zprávy',
		ready: (page, locale) => bodyFrame(page, locale).contentFrame().locator('body')
	},
	{
		// With no link in the body, the focus indicator is the frame's own. On the
		// message above the link's ring passes for it.
		path: `/mail/${mailFixture.accountId}/${mailFixture.folderName}/msg-03`,
		name: 'Detail zprávy bez odkazu',
		ready: (page, locale) => bodyFrame(page, locale).contentFrame().locator('body')
	},
	{
		// A message a part of which is missing says so above its body.
		path: '/mail/1/INBOX/incomplete-message',
		name: 'Detail neúplné zprávy',
		ready: (page, locale) => bodyFrame(page, locale).contentFrame().locator('body'),
		flags: { incompleteBody: true }
	},
	{
		path: '/compose?draft=draft-incomplete',
		name: 'Neúplný koncept, který nejde upravit',
		ready: (page, locale) =>
			page.getByRole('heading', {
				level: 1,
				name: say(locale, 'Koncept nejde upravit', 'This draft cannot be edited')
			}),
		flags: { incompleteBody: true }
	}
];

/** UI text in the locale under test, written out in both languages. */
function say(locale: Locale, cs: string, en: string): string {
	return locale === 'cs' ? cs : en;
}

/*
 * The checks whose result depends on the words run in English as well. Every
 * English string is written into en.json by hand beside its Czech one, so an
 * accessible name can drift from the visible label it has to contain (2.5.3,
 * which axe checks), and a longer word can push a box past its edge at 200 %,
 * at 320 px or under the text spacing of 1.4.12. Contrast, focus indicators
 * and the keyboard contract do not change with the language and are measured
 * in Czech alone.
 */
const LOCALES = [
	['cs', ''],
	['en', ' v angličtině']
] as const;

/**
 * The pages the system browser shows at the end of an OAuth sign-in. The
 * backend serves them from its own static resources, so they are not part of
 * the frontend build, but they are as much the product as any screen of it.
 * Served here at the preview origin through `page.route`, which keeps them on
 * http as the backend does; the failure page's script reads `?reason=`.
 */
const STATIC_DIR = fileURLToPath(
	new URL('../../../backend/src/main/resources/static/', import.meta.url)
);
const oauthPages = [
	{
		file: 'auth-finished.html',
		query: '',
		name: 'Přihlášení dokončeno',
		englishName: 'Login Successful'
	},
	{
		file: 'auth-failed.html',
		query: '?reason=invalid_grant',
		name: 'Přihlášení se nezdařilo',
		englishName: 'Login Failed'
	}
];

async function openPalette(page: Page): Promise<void> {
	await page.waitForFunction(() => typeof window.__MAIL_E2E__?.openPalette === 'function');
	await page.evaluate(() => {
		window.__MAIL_E2E__?.openPalette();
	});
	await expect(page.locator('[role="dialog"]')).toBeVisible();
}

test.beforeEach(async ({ page }) => {
	await setPrefs(page, { locale: 'cs', readingPane: 'right' });
	await setMockFlags(page, { e2e: true });
});

test.describe('Přístupnost', () => {
	test('hlavní stránka nemá a11y porušení', async ({ page }) => {
		await openApp(page, '/');
		// `/` lands in the inbox; scan that, not the boot screen it starts on.
		await waitForRootRedirect(page);
		await expect(rowsOf(messageGrid(page)).first()).toBeVisible();
		const results = await wcagScan(page).analyze();
		await expectNoFindings(page, results);
	});

	test('skip-link odkazy jsou přítomné a funkční', async ({ page }) => {
		await openApp(page, '/');
		const skipLink = page.locator('a[href="#main-content"]');
		await expect(skipLink).toBeAttached();

		await skipLink.focus();
		await expect(skipLink).toBeVisible();

		const shortcutsLink = page.getByRole('link', { name: 'Přejít na klávesové zkratky' });
		await expect(shortcutsLink).toHaveAttribute('href', '/settings/shortcuts');
		await shortcutsLink.focus();
		await expect(shortcutsLink).toBeVisible();
	});

	test('vestavěný oznamovač route je umlčený', async ({ page }) => {
		await openApp(page, '/');
		/*
		 * The root redirect has to land before the test navigates itself, or the
		 * two race and the redirect wins — which is how this test first failed,
		 * on `toHaveURL`, with the app back at the mailbox.
		 */
		await waitForRootRedirect(page);

		const announcer = page.locator('#svelte-announcer');
		await expect(announcer).toBeAttached();

		/*
		 * A client-side navigation is what makes SvelteKit write into the
		 * announcer, so the assertion needs one — over a plain load the region
		 * can still be empty and the test would be passing on nothing.
		 *
		 * Worth noting what it writes. document.title is correct here, but the
		 * region holds the title from *before* the navigation: SvelteKit samples
		 * document.title one tick after the page store updates, and the new
		 * route's <svelte:head> title lands after that. So the announcement was
		 * not merely duplicating the focus move to <main> — it was naming the
		 * page the user had just left.
		 */
		const shortcutsLink = page.getByRole('link', { name: 'Přejít na klávesové zkratky' });
		await shortcutsLink.focus();
		await shortcutsLink.press('Enter');
		await expect(page).toHaveURL(/\/settings\/shortcuts/);
		await expect(page).toHaveTitle('Pošta – Nastavení – Klávesové zkratky');
		await expect(announcer).not.toBeEmpty();

		/*
		 * The write still happens and still cannot be heard: `display: none`
		 * (see app.css) keeps the region out of the accessibility tree, so its
		 * assertive live region never fires. What announces the route instead is
		 * the focus move to <main> that the layout does after every navigation.
		 */
		await expect(announcer).toBeHidden();
	});

	test('stránka má správné ARIA landmarks', async ({ page }) => {
		await openApp(page, '/');
		await expect(page.locator('main')).toBeAttached();
		await expect(page.locator('nav[aria-label="Přepínač prostředí"]')).toBeAttached();
	});

	test('stránka má nastavený jazyk', async ({ page }) => {
		await openApp(page, '/');
		const lang = await page.locator('html').getAttribute('lang');
		expect(lang).toBe('cs');
	});

	test('detail pošty v režimu right obsahuje přístupný separator', async ({ page }) => {
		await openApp(
			page,
			`/mail/${mailFixture.accountId}/${encodeURIComponent(mailFixture.folderName)}/${encodeURIComponent(mailFixture.stableId)}`
		);
		await expect(
			page.locator('[role="separator"][aria-orientation="vertical"][tabindex="0"]')
		).toBeAttached();
	});

	test('detail pošty v režimu off zůstává bez split separatoru', async ({ page }) => {
		await setPrefs(page, { readingPane: 'off' });
		await openApp(
			page,
			`/mail/${mailFixture.accountId}/${encodeURIComponent(mailFixture.folderName)}/${encodeURIComponent(mailFixture.stableId)}`
		);
		await expect(
			page.locator('[role="separator"][aria-orientation="vertical"][tabindex="0"]')
		).toHaveCount(0);
	});

	test('text zprávy se řídí nastavením velikosti textu (1.4.4)', async ({ page }) => {
		// The body frame is a document of its own, which the root font size of
		// the app never reached: the body stayed at 14px at every step. A style
		// the frame's CSP refused would leave the browser's 16px.
		for (const [textSize, fontSize] of [
			['small', '13.125px'],
			['medium', '14px'],
			['large', '15.75px']
		] as const) {
			await setPrefs(page, { textSize });
			await openApp(
				page,
				`/mail/${mailFixture.accountId}/${mailFixture.folderName}/${mailFixture.stableId}`
			);
			await expect(bodyFrame(page).contentFrame().locator('body')).toHaveCSS('font-size', fontSize);
		}
	});

	test('rozbalený konverzační treegrid nemá a11y porušení', async ({ page }) => {
		await setPrefs(page, { messageGrouping: 'grouped' });
		await openApp(page, `/mail/${mailFixture.accountId}/ARCHIVE`);

		const treegrid = conversationGrid(page);
		await expect(treegrid).toBeVisible();
		// The representative fills both a parent row and a child row of the
		// expanded thread, so rows are addressed by kind, not by stableId alone.
		const parent = treegrid.locator(
			'[role="row"][data-row-kind="conversation"][data-stable-id="arch-03"]'
		);
		const member = treegrid.locator(
			'[role="row"][data-row-kind="member"][data-stable-id="arch-02"]'
		);
		await expect(parent).toBeVisible();
		// Scan the expanded state so the nested member rows are in the tree.
		await parent.locator('[data-expand-toggle]').click();
		await expect(parent).toHaveAttribute('aria-expanded', 'true');
		await expect(member).toBeVisible();
		// Tick one member so the scan also covers the member checkboxes and the
		// parent's `mixed` state, which only exists with a partial selection.
		await member.locator('input[type="checkbox"]').check();
		await expect(parent.locator('input[type="checkbox"]')).toBeChecked({ indeterminate: true });

		const results = await wcagScan(page).analyze();
		await expectNoFindings(page, results);
	});

	test('toolbar Akce se zprávami zůstane jednou zastávkou Tabu při přechodu na další zprávu (APG)', async ({
		page
	}) => {
		// The per-screen walk opens the detail directly. Here the message is
		// opened from the list and then left for the next one, while the
		// toolbar stays mounted over a message that changes under it.
		await openApp(page, `/mail/${mailFixture.accountId}/${mailFixture.folderName}`);
		const rows = rowsOf(messageGrid(page));
		await rows.first().click();
		await waitForFocus(bodyFrame(page));
		const toolbar = page.getByRole('toolbar', { name: 'Akce se zprávami' });
		await expect(toolbar.locator('[tabindex="0"]')).toHaveCount(1);

		await rows.nth(1).click();
		await expect(page).toHaveURL(
			new RegExp(`/${await rows.nth(1).getAttribute('data-stable-id')}$`)
		);
		await waitForFocus(bodyFrame(page));
		await expect(toolbar.locator('[tabindex="0"]')).toHaveCount(1);
		expect(await apgLosses(page)).toEqual([]);
	});

	test('dialog vyprázdnění koše nemá a11y porušení a zrušení vrátí fokus na tlačítko', async ({
		page
	}) => {
		await openApp(page, `/mail/${mailFixture.accountId}/TRASH`);
		await expect(rowsOf(messageGrid(page)).first()).toBeVisible();
		const emptyButton = page
			.getByRole('toolbar', { name: 'Hromadné akce' })
			.getByRole('button', { name: 'Vyprázdnit koš' });
		await emptyButton.click();

		const dialog = page.getByRole('dialog', { name: 'Vyprázdnit koš' });
		await expect(dialog).toBeVisible();
		const results = await wcagScan(page).include('[role="dialog"]').analyze();
		await expectNoFindings(page, results);

		await dialog.getByRole('button', { name: 'Zrušit' }).click();
		await expect(emptyButton).toBeFocused();
	});

	test('dialog názvu složky nemá a11y porušení, ani s chybou, a zrušení vrátí fokus na nabídku', async ({
		page
	}) => {
		await openApp(page, `/mail/${mailFixture.accountId}/${mailFixture.folderName}`);
		const menuButton = page
			.getByRole('region', { name: 'Podokno pošty' })
			.getByRole('button', { name: 'Akce se složkou' });
		await menuButton.click();
		await page.getByRole('menuitem', { name: 'Nová složka…' }).click();

		const dialog = page.getByRole('dialog', { name: 'Nová složka' });
		await dialog.getByRole('button', { name: 'Vytvořit' }).click();
		await expect(dialog.getByRole('alert')).toHaveText('Napište název složky.');
		const results = await wcagScan(page).include('[role="dialog"]').analyze();
		await expectNoFindings(page, results);

		await dialog.getByRole('button', { name: 'Zrušit' }).click();
		await expect(menuButton).toBeFocused();
	});

	test('toolbar hromadných akcí je jedna zastávka Tabu a projdou jím šipky (APG)', async ({
		page
	}) => {
		// The per-screen walk sees the list with nothing ticked, where this
		// toolbar does not exist; it comes with the first ticked row.
		await openApp(page, `/mail/${mailFixture.accountId}/${mailFixture.folderName}`);
		await rowsOf(messageGrid(page)).first().locator('input[type="checkbox"]').check();
		const bulk = page.getByRole('toolbar', { name: 'Hromadné akce' });
		await expect(bulk).toBeVisible();
		expect(await apgLosses(page)).toEqual([]);

		// Tab from its stop leaves it at once, and Shift+Tab comes back to it.
		const stop = bulk.locator('[tabindex="0"]');
		await expect(stop).toHaveCount(1);
		await stop.press('End');
		const last = bulk.locator('[tabindex="0"]');
		await expect(last).toBeFocused();
		await last.press('Tab');
		await expect(bulk.locator(':focus')).toHaveCount(0);
		await page.keyboard.press('Shift+Tab');
		await expect(last).toBeFocused();
	});

	test('nabídka Přesunout se skupinou podsložek nemá a11y porušení', async ({ page }) => {
		// The page scan covers the sidebar's nested list; the menu exists only
		// while it is open, and its role="group" is the one place a menu here
		// holds something other than menuitems.
		await openApp(page, `/mail/${mailFixture.accountId}/${mailFixture.folderName}`);
		await rowsOf(messageGrid(page)).first().click();
		await waitForFocus(bodyFrame(page));
		await page
			.getByRole('toolbar', { name: 'Akce se zprávami' })
			.getByRole('button', { name: 'Přesunout', exact: true })
			.click();
		await expect(
			page.getByRole('menu').getByRole('group', { name: 'Projekty' }).getByRole('menuitem')
		).toBeVisible();

		const results = await wcagScan(page).analyze();
		await expectNoFindings(page, results);
	});

	test('indikátor selhané synchronizace nemá a11y porušení', async ({ page }) => {
		// The per-route sweep never reaches this state: the indicator only exists
		// after a sync_failed notification, so without this case the axe scan
		// would silently skip the whole affordance.
		await openApp(
			page,
			`/mail/${mailFixture.accountId}/${encodeURIComponent(mailFixture.folderName)}`
		);

		// Gate on the subscription, not on rendering: a push into an empty client
		// set is dropped, and the shell exists before the stream is subscribed.
		await page.waitForFunction(() => window.__MAIL_MSW__?.syncStreamConnected() === true);
		await page.evaluate(() => window.__MAIL_MSW__?.pushSyncFailed());

		const indicator = page.getByRole('link', {
			name: 'Synchronizace selhává: tester@example.com'
		});
		await expect(indicator).toBeVisible();

		/*
		 * Page-wide, which also puts the error toast under the scanner — the state
		 * no other axe case reaches. It was scoped to the sidebar while
		 * `text-destructive` was still used as body text (3.95:1 on its own tint);
		 * the --destructive-foreground pair fixed that, and widening the scan back
		 * is what keeps it fixed.
		 */
		const results = await wcagScan(page).analyze();
		await expectNoFindings(page, results);
	});

	test('search landmark není vnořený v navigaci (pošta i kontakty)', async ({ page }) => {
		// The sidebar is a named region; the search and the folder-list <nav>
		// sit side by side inside it — a search landmark nested in nav is
		// semantically wrong.
		await openApp(
			page,
			`/mail/${mailFixture.accountId}/${encodeURIComponent(mailFixture.folderName)}`
		);
		const mailPane = page.getByRole('region', { name: 'Podokno pošty' });
		await expect(mailPane.getByRole('search', { name: 'Hledání v poště' })).toHaveCount(1);
		const foldersNav = mailPane.getByRole('navigation', { name: 'Složky' });
		await expect(foldersNav).toBeVisible();
		await expect(page.getByRole('navigation').getByRole('search')).toHaveCount(0);
		// Folders are navigation targets — real links with href, not buttons
		// inside the <nav> (consistent with the app rail).
		await expect(foldersNav.getByRole('link', { name: /Doručené/ })).toBeVisible();
		await expect(foldersNav.getByRole('button')).toHaveCount(0);

		await openApp(page, `/contacts`);
		const contactsPane = page.getByRole('region', { name: 'Podokno kontaktů' });
		await expect(contactsPane.getByRole('search', { name: 'Hledání v kontaktech' })).toHaveCount(1);
		await expect(page.getByRole('navigation').getByRole('search')).toHaveCount(0);
		// Contact views mirror the mail folder list: real links inside a named
		// <nav>; the import/export actions stay buttons outside of it.
		const contactsNav = contactsPane.getByRole('navigation', { name: 'Zobrazení kontaktů' });
		await expect(contactsNav).toBeVisible();
		await expect(contactsNav.getByRole('link', { name: /^Všechny kontakty/ })).toBeVisible();
		await expect(contactsNav.getByRole('button')).toHaveCount(0);
		await expect(
			contactsPane.getByRole('button', { name: 'Importovat kontakty (.vcf)' })
		).toBeVisible();
	});

	test('podokno nastavení je region bez vnořené navigace', async ({ page }) => {
		// The settings pane must announce like the mail and contacts panes —
		// a named region. Its links are the pane's sole content, so there is
		// no inner <nav>: a nested navigation landmark would only add noise.
		await openApp(page, '/settings/appearance');
		const settingsPane = page.getByRole('region', { name: 'Podokno nastavení' });
		await expect(settingsPane).toBeVisible();
		await expect(settingsPane.getByRole('navigation')).toHaveCount(0);
		await expect(settingsPane.getByRole('link', { name: 'Vzhled' })).toBeVisible();
	});

	test('tlačítko exportu vCard je dostupné přes roli a název', async ({ page }) => {
		await openApp(page, `/contacts`);

		const sidebar = page.getByRole('region', { name: 'Podokno kontaktů' });
		const exportButton = sidebar.getByRole('button', { name: 'Exportovat kontakty (.vcf)' });
		await expect(exportButton).toBeAttached();
		await expect(exportButton).toHaveAttribute('type', 'button');
		await expect(exportButton).toBeEnabled();
		const ariaBusy = await exportButton.getAttribute('aria-busy');
		expect(ariaBusy === null || ariaBusy === 'false').toBe(true);
	});

	test('tlačítko importu vCard je dostupné přes roli a název', async ({ page }) => {
		// The vCard import must not be drag-and-drop-only — a keyboard or
		// screen-reader user reaches it through a real button that proxies a
		// file input.
		await openApp(page, `/contacts`);

		const sidebar = page.getByRole('region', { name: 'Podokno kontaktů' });
		const importButton = sidebar.getByRole('button', { name: 'Importovat kontakty (.vcf)' });
		await expect(importButton).toBeAttached();
		await expect(importButton).toHaveAttribute('type', 'button');
		await expect(importButton).toBeEnabled();
		const ariaBusy = await importButton.getAttribute('aria-busy');
		expect(ariaBusy === null || ariaBusy === 'false').toBe(true);

		// The proxied input only accepts vCards and never enters the tab order.
		const fileInput = sidebar.locator('input[type="file"]');
		await expect(fileInput).toHaveAttribute('accept', '.vcf,text/vcard,text/x-vcard');
		await expect(fileInput).toBeHidden();
	});

	test('formulář nového kontaktu má jednoznačně pojmenované seznamy typů adres', async ({
		page
	}) => {
		await openApp(page, `/contacts?create=1`);

		// Form landmark names carry no role word ("Formulář …") — the SR appends
		// the role itself. This form keeps its name where the composer's lost it:
		// the name is what makes it a landmark, and the landmark is what carries
		// the aria-describedby hint asserted below. The composer had no hint to
		// carry, so there the name only repeated the <h1> inside it.
		const form = page.getByRole('form', { name: 'Nový kontakt' });
		await expect(form).toBeVisible();
		// The intro hint is linked to the form, otherwise focus-mode users
		// never hear it.
		await expect(form).toHaveAttribute('aria-describedby', 'contact-form-hint');
		await expect(page.locator('#contact-form-hint')).toHaveText(
			'Jméno je volitelné, alespoň jeden e-mail je povinný.'
		);

		const firstLabelSelect = page.getByRole('combobox', { name: 'Typ adresy 1' });
		await expect(firstLabelSelect).toHaveCount(1);
		await expect(firstLabelSelect).toHaveAccessibleName('Typ adresy 1');
		await expect(firstLabelSelect).toHaveValue('');
		// The type is announced through the app-wide announcer, which drops the
		// message again. The form itself must hold no live region of its own: one
		// that keeps its text is also ordinary content, so a screen reader walking
		// past the select reads the selection a second time (reported 2026-08-10).
		await expect(page.locator('[id$="-label-status"]')).toHaveCount(0);
		await expect(page.locator('#live-region')).toBeEmpty();
		await firstLabelSelect.evaluate((element) => {
			const select = element as HTMLSelectElement & { __showPickerCalls?: number };
			select.__showPickerCalls = 0;
			select.showPicker = () => {
				select.__showPickerCalls = (select.__showPickerCalls ?? 0) + 1;
			};
		});
		await firstLabelSelect.press('ArrowDown');
		await expect(firstLabelSelect).toHaveValue('');
		await expect
			.poll(() =>
				firstLabelSelect.evaluate(
					(element) =>
						(element as HTMLSelectElement & { __showPickerCalls?: number }).__showPickerCalls ?? 0
				)
			)
			.toBe(1);
		await firstLabelSelect.selectOption('WORK');
		await expect(page.locator('#live-region')).toContainText('Typ adresy 1: Práce');
		await firstLabelSelect.selectOption('HOME');
		await expect(firstLabelSelect).toHaveValue('HOME');
		await expect(page.locator('#live-region')).toContainText('Typ adresy 1: Domov');
		// The announcer drops its text again, so browsing the form afterwards does
		// not run into a stale copy of it.
		await expect(page.locator('#live-region')).toBeEmpty({ timeout: 5000 });

		await page.getByRole('button', { name: 'Přidat e-mail' }).click();

		const secondLabelSelect = page.getByRole('combobox', { name: 'Typ adresy 2' });
		await expect(secondLabelSelect).toHaveCount(1);
		await expect(secondLabelSelect).toHaveAccessibleName('Typ adresy 2');
		await expect(secondLabelSelect).toHaveValue('');
		// A newly added row announces nothing either — the row appearing is not a
		// type selection, and the user has not chosen anything yet.
		await expect(page.locator('#live-region')).toBeEmpty();
		await secondLabelSelect.selectOption('HOME');
		await expect(page.locator('#live-region')).toContainText('Typ adresy 2: Domov');
	});

	test('volba hlavní adresy se nabídne, až když je z čeho vybírat', async ({ page }) => {
		// A single address is primary by construction, so its radio would be a tab
		// stop that decides nothing: checked, not uncheckable, nowhere to switch.
		await openApp(page, `/contacts?create=1`);

		// Named by its own <label>, so every row's radio is called "hlavní" and the
		// row is what tells them apart — scope the locator, never the name.
		const primaryRadio = (index: number) =>
			page.locator(`[data-email-row="${index - 1}"]`).getByRole('radio', { name: 'hlavní' });
		const allPrimaryRadios = () => page.getByRole('radio', { name: 'hlavní' });

		// Anchor on the rendered row first — an absence assertion fired before the
		// form mounts passes for the wrong reason (verified: without it the test
		// still passes with the radio present).
		await expect(page.locator('#contact-email-0')).toBeVisible();
		await expect(allPrimaryRadios()).toHaveCount(0);

		await page.getByRole('button', { name: 'Přidat e-mail' }).click();
		await expect(primaryRadio(1)).toBeChecked();
		await expect(primaryRadio(2)).not.toBeChecked();

		// The <label> must be the accessible name, not decoration next to an
		// aria-label: when aria-label wins, the label text drops out of the name
		// and a screen reader reads it a second time as a stray word.
		await expect(primaryRadio(1)).toHaveAccessibleName('hlavní');
		await expect(primaryRadio(1)).not.toHaveAttribute('aria-label', /./);

		// The route-level sweep scans the create form with a single address, where
		// the group no longer exists — this is now the only axe pass that sees it,
		// and the only line check.
		const results = await wcagScan(page).analyze();
		await expectNoFindings(page, results);
		expect(await choiceLabelLosses(page)).toEqual([]);

		// Arrow keys are the only way into the unchecked radio: a radio group is one
		// tab stop, so row 2's control is reachable from row 1's, not by Tab.
		await primaryRadio(1).press('ArrowDown');
		await expect(primaryRadio(2)).toBeFocused();
		await expect(primaryRadio(2)).toBeChecked();

		// The second address is primary now (the arrow key moved the selection with
		// the focus). Drop the first one: the group vanishes with the choice, and
		// the survivor keeps the flag — visible again once a second row is added.
		await page
			.locator('[data-email-row="0"]')
			.getByRole('button', { name: 'Odebrat e-mail' })
			.click();
		await expect(allPrimaryRadios()).toHaveCount(0);

		await page.getByRole('button', { name: 'Přidat e-mail' }).click();
		await expect(primaryRadio(1)).toBeChecked();
		await expect(primaryRadio(2)).not.toBeChecked();
	});

	test('přidání a odebrání adresy v kontaktu neztratí fokus', async ({ page }) => {
		// Both actions destroy the focused button (Add moves to the new last
		// row, Remove disappears with its row) — focus must land on an e-mail
		// input, not drop silently to <body>.
		await openApp(page, `/contacts?create=1`);

		await page.getByRole('button', { name: 'Přidat e-mail' }).click();
		await expect(page.locator('#contact-email-1')).toBeFocused();

		await page
			.locator('[data-email-row="1"]')
			.getByRole('button', { name: 'Odebrat e-mail' })
			.click();
		await expect(page.locator('#contact-email-1')).toHaveCount(0);
		await expect(page.locator('#contact-email-0')).toBeFocused();
	});

	test('filtr štítků v kontaktech používá standardní select s explicitním použitím', async ({
		page
	}) => {
		await openApp(page, `/contacts`);

		const labelFilter = page.getByRole('combobox', { name: 'Filtr podle štítku' });
		const applyFilter = page.getByRole('button', { name: 'Použít filtr' });
		await expect(labelFilter).toHaveCount(1);
		await expect(labelFilter).toHaveAccessibleName('Filtr podle štítku');
		await expect(labelFilter).toHaveValue('');
		await expect(page.getByRole('listbox')).toHaveCount(0);
		await expect(applyFilter).toBeDisabled();

		// The options are the address book labels, so select by visible name.
		await labelFilter.selectOption({ label: 'Klienti' });
		await expect(labelFilter).toHaveValue('1');
		expect(new URL(page.url()).searchParams.get('labelId')).toBeNull();
		expect(new URL(page.url()).searchParams.get('sort')).toBeNull();
		await expect(applyFilter).toBeEnabled();
		await applyFilter.click();
		await page.waitForURL('**/contacts?labelId=1');
		// The filtered reload keeps focus on the Apply button, so the result
		// is announced through the persistent live region.
		await expect(page.locator('#live-region')).toContainText('Strana 1 z 1, 1 kontakt');
	});

	test('řazení kontaktů používá standardní select s dostupným názvem a stavem', async ({
		page
	}) => {
		await openApp(page, `/contacts`);

		const sortSelect = page.getByRole('combobox', { name: 'Řadit podle' });
		const applyFilter = page.getByRole('button', { name: 'Použít filtr' });
		await expect(sortSelect).toHaveCount(1);
		await expect(sortSelect).toHaveAccessibleName('Řadit podle');
		await expect(sortSelect).toHaveValue('surname');
		await expect(page.getByRole('listbox')).toHaveCount(0);
		await expect(applyFilter).toBeDisabled();

		await sortSelect.selectOption('name');
		await expect(sortSelect).toHaveValue('name');
		expect(new URL(page.url()).searchParams.get('sort')).toBeNull();
		expect(new URL(page.url()).searchParams.get('label')).toBeNull();
		await expect(applyFilter).toBeEnabled();
		await applyFilter.click();
		await page.waitForURL('**/contacts?sort=name');
		await expect(sortSelect).toHaveValue('name');
	});

	test('export vCard oznamuje busy stav a success/error toast přístupně', async ({ page }) => {
		await openApp(page, `/contacts`);
		await page.waitForFunction(
			() =>
				typeof window.__MAIL_MSW__?.setVCardExportDelayMs === 'function' &&
				typeof window.__MAIL_MSW__?.failNextVCardExport === 'function'
		);

		await page.evaluate(() => {
			window.__MAIL_MSW__?.setVCardExportDelayMs(1000);
		});

		const exportButton = page.getByRole('button', { name: 'Exportovat kontakty (.vcf)' });
		const downloadPromise = page.waitForEvent('download');
		await exportButton.click();

		await expect(exportButton).toBeDisabled();
		await expect(exportButton).toHaveAttribute('aria-busy', 'true');
		await expect(exportButton).toHaveText('Exportuji…');

		const download = await downloadPromise;
		expect(download.suggestedFilename()).toBe('contacts.vcf');
		await expect(exportButton).toBeEnabled();
		await expect(exportButton).toHaveAttribute('aria-busy', 'false');

		const successToast = page.getByRole('status').filter({ hasText: 'Adresář byl exportován.' });
		await expect(successToast).toBeVisible();
		await expect(successToast.getByRole('button', { name: 'Zavřít oznámení' })).toBeVisible();

		await page.evaluate(() => {
			window.__MAIL_MSW__?.setVCardExportDelayMs(0);
			window.__MAIL_MSW__?.failNextVCardExport();
		});
		await exportButton.click();

		// The backend's own localized detail. The download path used to drop the
		// response body and show "API error 500: …" in English instead (3.1.2).
		const errorToast = page.getByRole('alert').filter({ hasText: 'Export vCard se nepodařil.' });
		await expect(errorToast).toBeVisible();
		await expect(errorToast).not.toContainText('API error');
		await expect(errorToast.getByRole('button', { name: 'Zavřít oznámení' })).toBeVisible();
	});

	test('dialog sloučení kontaktů nemá a11y porušení a preview oznamuje výsledek živě', async ({
		page
	}) => {
		await openApp(page, `/contacts`);
		await page.waitForFunction(() => typeof window.__MAIL_MSW__?.reset === 'function');
		await page.evaluate(() => window.__MAIL_MSW__?.reset());

		// Default fixture has a single contact; a merge needs at least two.
		const created = await page.evaluate(async () => {
			const res = await fetch('/api/v1/contacts/bulk', {
				method: 'POST',
				headers: {
					Accept: 'application/json',
					'Content-Type': 'application/json',
					'X-API-KEY': 'e2e-test-key'
				},
				body: JSON.stringify({
					contacts: [
						{ name: 'Jan', surname: 'Novak', emails: [{ email: 'jan@example.com', label: 'WORK' }] }
					]
				})
			});
			return res.status;
		});
		expect(created).toBe(200);

		await page.locator('#contacts-sidebar-search').fill('example.com');
		await page.keyboard.press('Enter');
		await page.waitForURL('**/contacts?q=example.com');
		await expect(page.getByText('Jan Novak')).toBeVisible();

		await page.getByLabel('Vybrat kontakt Jana Novak').check();
		await page.getByLabel('Vybrat kontakt Jan Novak').check();
		await page.getByRole('button', { name: 'Sloučit' }).click();

		const dialog = page.getByRole('dialog', { name: 'Sloučit kontakty' });
		await expect(dialog).toBeVisible();

		// The merge target is chosen from a labelled radio group (fieldset/legend).
		const targetGroup = dialog.getByRole('group', { name: 'Hlavní kontakt po sloučení' });
		await expect(targetGroup).toBeVisible();
		// Each choice is a radio and one line, the contact and its first address,
		// as in the app's other radio groups, with nothing read after it. No list
		// inside the group: a screen reader said "list, 2 items" between the
		// legend and the first choice.
		await expect(targetGroup.getByRole('radio')).toHaveCount(2);
		for (const name of ['Jana Novak, jana@example.com', 'Jan Novak, jan@example.com']) {
			await expect(
				targetGroup.getByRole('radio', { name, exact: true })
			).toHaveAccessibleDescription('');
		}
		await expect(targetGroup.getByRole('list')).toHaveCount(0);

		// The preview lives in a polite, atomic live region so a screen reader reads
		// the whole resulting address set — and re-reads it when the target changes.
		const preview = dialog.locator('section[aria-live="polite"][aria-atomic="true"]');
		await expect(preview).toHaveCount(1);
		await expect(preview.getByRole('heading', { name: /Po sloučení \(3 e-maily\)/ })).toBeVisible();

		const results = await wcagScan(page).include('[role="dialog"]').analyze();
		await expectNoFindings(page, results);
		expect(await choiceLabelLosses(page)).toEqual([]);
	});

	test('dialog správy štítků nemá a11y porušení a potvrzení mazání je živé', async ({ page }) => {
		await openApp(page, `/contacts`);

		await page
			.getByRole('region', { name: 'Podokno kontaktů' })
			.getByRole('button', { name: 'Spravovat štítky' })
			.click();
		const dialog = page.getByRole('dialog', { name: 'Štítky kontaktů' });
		await expect(dialog).toBeVisible();

		// The delete prompt replaces a modal confirmation, so it has to announce
		// itself — role="alert" is the only thing that reaches a focus-mode user.
		await dialog.getByRole('button', { name: 'Smazat štítek Klienti' }).click();
		const confirm = dialog.getByRole('alert');
		await expect(confirm).toContainText('Smazat štítek Klienti?');

		const results = await wcagScan(page).include('[role="dialog"]').analyze();
		await expectNoFindings(page, results);

		// Cancelling returns focus to the button that raised the prompt rather
		// than dropping it to <body> when the strip leaves the DOM.
		await confirm.getByRole('button', { name: 'Zrušit' }).click();
		await expect(dialog.getByRole('button', { name: 'Smazat štítek Klienti' })).toBeFocused();
	});

	test('dialog přiřazení štítků nemá a11y porušení a smíšený stav je oznámen', async ({ page }) => {
		await openApp(page, `/contacts`);
		await page.waitForFunction(() => typeof window.__MAIL_MSW__?.reset === 'function');

		// A second, label-less contact so one label lands in the mixed state.
		const created = await page.evaluate(async () => {
			const res = await fetch('/api/v1/contacts/bulk', {
				method: 'POST',
				headers: {
					Accept: 'application/json',
					'Content-Type': 'application/json',
					'X-API-KEY': 'e2e-test-key'
				},
				body: JSON.stringify({
					contacts: [{ name: 'Bez', surname: 'Stitku', emails: [{ email: 'bez@example.com' }] }]
				})
			});
			return res.status;
		});
		expect(created).toBe(200);

		await page.locator('#contacts-sidebar-search').fill('example.com');
		await page.keyboard.press('Enter');
		await page.waitForURL('**/contacts?q=example.com');
		await expect(page.getByText('Bez Stitku')).toBeVisible();

		await page.getByLabel('Vybrat kontakt Jana Novak').check();
		await page.getByLabel('Vybrat kontakt Bez Stitku').check();
		await page.getByRole('button', { name: 'Přiřadit štítky' }).click();

		const dialog = page.getByRole('dialog', { name: 'Štítky vybraných kontaktů' });
		await expect(dialog).toBeVisible();

		// "Mixed" alone says the state but not what it means over a selection —
		// the accessible name spells out that only part of it carries the label.
		const klienti = dialog.getByRole('checkbox', { name: /Klienti/ });
		await expect(klienti).toHaveJSProperty('indeterminate', true);
		await expect(klienti).toHaveAccessibleName(/má jen část výběru/);

		const results = await wcagScan(page).include('[role="dialog"]').analyze();
		await expectNoFindings(page, results);
		expect(await choiceLabelLosses(page)).toEqual([]);
	});

	test('AppRail je přítomný a aktivní tlačítko odpovídá módu', async ({ page }) => {
		const cases = [
			{
				path: `/mail/${mailFixture.accountId}/${encodeURIComponent(mailFixture.folderName)}`,
				label: 'Pošta (Ctrl+1)'
			},
			{ path: `/contacts`, label: 'Kontakty (Ctrl+2)' },
			{ path: '/settings/appearance', label: 'Nastavení (Ctrl+3)' }
		];

		for (const testCase of cases) {
			await openApp(page, testCase.path);
			const rail = page.locator('nav[aria-label="Přepínač prostředí"]');
			await expect(rail).toBeAttached();
			await expect(rail.locator('a[aria-current="page"]')).toHaveAccessibleName(testCase.label);
			// The title alone names every rail control: beside an aria-label,
			// Chromium exposes the same title as the description and the name is
			// offered twice. Playwright reads the title as the description either
			// way, so the attribute is what can be checked. The landmark holds the
			// three workspace links and nothing else: the pane toggle switches no
			// workspace and stands outside it (viewport.functional.e2e.ts).
			await expect(rail.locator('a, button')).toHaveCount(3);
			for (const control of await rail.locator('a, button').all()) {
				await expect(control).not.toHaveAttribute('aria-label');
			}
		}
	});

	test('nastavení vzhledu má čitelnou osnovu a select podokna čtení', async ({ page }) => {
		await openApp(page, '/settings/appearance');

		await expect(page.getByRole('heading', { level: 1, name: 'Vzhled' })).toBeVisible();

		/*
		 * Each card's heading is its select's label: a <label for> inside the
		 * <h2>. Both halves are checked, since putting the label there could
		 * cost either one: the heading must still be in the outline under its
		 * own text, and the select's accessible name must be exactly that text —
		 * one name per control, and the one a voice-control user can read off
		 * the screen.
		 *
		 * The label is the heading's own and the only one for its select, so a
		 * second wording cannot come back beside it. No `aria-labelledby`
		 * either: it would outrank the label in the name calculation, and the
		 * name would stay right while the label stopped naming anything. The
		 * `label[for]` count is scoped to these selects so an unrelated checkbox
		 * added to this page later is free to have one.
		 */
		const cards: ReadonlyArray<{ id: string; heading: string }> = [
			{ id: 'theme-select', heading: 'Téma' },
			{ id: 'text-size-select', heading: 'Velikost textu' },
			{ id: 'reading-pane-select', heading: 'Rozložení podokna čtení' },
			{ id: 'list-size-select', heading: 'Velikost seznamu zpráv' },
			{ id: 'message-grouping-select', heading: 'Seskupení zpráv ve složce' },
			{ id: 'close-action-select', heading: 'Co udělá zavření okna' },
			{ id: 'new-mail-notifications-select', heading: 'Oznámení Windows o nové poště' },
			{ id: 'message-body-select', heading: 'Výchozí zobrazení obsahu zprávy' },
			{ id: 'toast-dismissal-select', heading: 'Zavírání oznámení' }
		];
		for (const { id, heading } of cards) {
			const cardHeading = page.getByRole('heading', { level: 2, name: heading, exact: true });
			await expect(cardHeading).toBeVisible();
			await expect(page.locator(`#${id}`)).toHaveAccessibleName(heading);
			await expect(page.locator(`#${id}`)).not.toHaveAttribute('aria-labelledby');
			await expect(page.locator(`label[for="${id}"]`)).toHaveCount(1);
			await expect(cardHeading.locator(`label[for="${id}"]`)).toHaveText(heading);
		}

		const readingPaneSelect = page.getByRole('combobox', { name: 'Rozložení podokna čtení' });
		await expect(readingPaneSelect).toHaveCount(1);
		await expect(readingPaneSelect).toHaveAccessibleName('Rozložení podokna čtení');
		await expect(readingPaneSelect).toHaveValue('right');
		await expect(readingPaneSelect.locator('option')).toHaveText(['Vpravo', 'Dole', 'Skryté']);

		// Hints must be linked via aria-describedby — an unlinked hint <p> is
		// silent when the user tabs through the form in focus mode.
		await expect(page.getByRole('combobox', { name: 'Téma' })).toHaveAccessibleDescription(
			/Volba se projeví ihned/
		);
		await expect(readingPaneSelect).toHaveAccessibleDescription(/detail zprávy/);

		const messageBodySelect = page.getByRole('combobox', {
			name: 'Výchozí zobrazení obsahu zprávy'
		});
		await expect(messageBodySelect).toHaveCount(1);
		await expect(messageBodySelect).toHaveAccessibleDescription(/text zprávy/);
		await expect(messageBodySelect.locator('option')).toHaveText([
			'Formátovaný text (HTML)',
			'Prostý text'
		]);
	});

	test('velikost seznamu jde nastavit jedním kliknutím, bez tažení děliče (2.5.7)', async ({
		page
	}) => {
		// The divider sizes the list by dragging or by the arrow keys; 2.5.7 asks
		// for a way that needs neither, and the presets in Settings are it.
		await openApp(page, '/settings/appearance');
		const listSize = page.getByRole('combobox', { name: 'Velikost seznamu zpráv' });
		await expect(listSize).toHaveValue('default');
		await expect(listSize.locator('option')).toHaveText(['Menší', 'Výchozí', 'Větší']);
		await listSize.selectOption('larger');

		await openApp(page, `/mail/${mailFixture.accountId}/${mailFixture.folderName}`);
		const divider = page.locator('[role="separator"][aria-orientation="vertical"]');
		await expect(divider).toHaveAttribute('aria-valuenow', '50');

		// A step of the divider leaves the presets. Settings then says so, with
		// "Vlastní" shown but not something to choose.
		await divider.press('ArrowRight');
		await expect(divider).toHaveAttribute('aria-valuenow', '55');
		await openApp(page, '/settings/appearance');
		await expect(listSize).toHaveValue('custom');
		await expect(listSize.locator('option[value="custom"]')).toBeDisabled();
	});

	test('nový účet vystavuje provider/custom přepínač a chybové stavy přes role', async ({
		page
	}) => {
		await openApp(page, '/settings/accounts/new');

		await page.getByRole('button', { name: 'Nastavit ručně' }).click();
		await expect(page.locator('#acc-email')).toBeFocused();

		const serverModeGroup = page.getByRole('group', { name: 'Konfigurace serveru' });
		await expect(serverModeGroup).toBeVisible();
		await expect(
			serverModeGroup.getByRole('radio', { name: 'Vybrat poskytovatele', exact: true })
		).toHaveAccessibleName('Vybrat poskytovatele');
		await expect(
			serverModeGroup.getByRole('radio', { name: 'Vlastní nastavení', exact: true })
		).toHaveAccessibleName('Vlastní nastavení');

		await page.getByRole('radio', { name: 'Vybrat poskytovatele' }).click();
		await page.locator('#acc-email').fill('manual-no-provider@unknown.invalid');
		await page.locator('#acc-accountName').fill('Bez providera');
		await page.locator('#acc-username').fill('manual-no-provider@unknown.invalid');
		await page.locator('#acc-password').fill('secret123');
		await page.getByRole('button', { name: 'Vytvořit účet' }).click();

		const provider = page.locator('#acc-provider');
		await expect(provider).toHaveAttribute('aria-invalid', 'true');
		await expect(provider).toHaveAccessibleDescription('Vyberte poskytovatele.');
		await expect(provider).toBeFocused();

		await page.getByRole('radio', { name: 'Vlastní nastavení' }).click();
		await page.getByRole('button', { name: 'Vytvořit účet' }).click();

		await expect(page.locator('#acc-imap-host')).toHaveAccessibleDescription(
			'Vyplňte hostitele IMAP serveru.'
		);
		await expect(page.locator('#acc-smtp-host')).toHaveAccessibleDescription(
			'Vyplňte hostitele SMTP serveru.'
		);
		await expect(page.locator('#acc-imap-host')).toBeFocused();
	});

	test('formulář účtu označí každé chybné pole a řekne, co do něj patří (3.3.1, 3.3.3)', async ({
		page
	}) => {
		// The backend checked these fields too, and answered with one line that
		// named them by their Java names ("accountName: …"), no field marked
		// invalid and focus left on the button.
		await openApp(page, '/settings/accounts/new');
		await page.getByRole('button', { name: 'Nastavit ručně' }).click();
		await page.getByRole('button', { name: 'Vytvořit účet' }).click();

		for (const [id, message] of [
			['acc-email', 'Vyplňte e-mail.'],
			['acc-accountName', 'Vyplňte název účtu.'],
			['acc-imap-host', 'Vyplňte hostitele IMAP serveru.'],
			['acc-smtp-host', 'Vyplňte hostitele SMTP serveru.'],
			['acc-username', 'Vyplňte uživatelské jméno.'],
			['acc-password', 'Vyplňte heslo.']
		]) {
			const field = page.locator(`#${id}`);
			await expect(field).toHaveAttribute('aria-invalid', 'true');
			// The error comes after the field's hint, where there is one.
			await expect(field).toHaveAccessibleDescription(
				new RegExp(`${message.replaceAll('.', '\\.')}$`)
			);
		}
		await expect(page.locator('#acc-email')).toBeFocused();
		// One announcement, for the field focus went to. With every error an
		// alert, a screen reader was handed six at once and the focus move cut
		// them off; the rest are read with their fields.
		await expect(page.locator('#main-content').getByRole('alert')).toHaveCount(1);
		await expect(page.locator('#acc-email-error')).toHaveAttribute('role', 'alert');

		await page.locator('#acc-email').fill('jan.example.com');
		await page.getByRole('button', { name: 'Vytvořit účet' }).click();
		await expect(page.locator('#acc-email')).toHaveAccessibleDescription(
			/Zadejte e-mail ve tvaru jmeno@domena\.cz\.$/
		);
	});

	test('kroky průvodce za e-mailem nemají a11y porušení', async ({ page }) => {
		// The per-screen scans see the wizard's first step only. The provider
		// details on the later ones were a <div> named by aria-label, a name the
		// browser drops without a role, which axe files as undecided.
		await openApp(page, '/settings/accounts/new');
		await page.locator('#wizard-email').fill('jana@gmail.com');
		await page.getByRole('button', { name: 'Pokračovat' }).click();
		const useImap = page.getByRole('button', { name: 'Přihlásit se heslem aplikace' });
		await expect(useImap).toBeVisible();
		await expectNoFindings(page, await wcagScan(page).analyze());

		// The full form, with the detected provider in a box of its own.
		await useImap.click();
		await expect(page.locator('#acc-username')).toBeVisible();
		await expectNoFindings(page, await wcagScan(page).analyze());
		await expect(page.getByRole('group', { name: 'Detaily poskytovatele' })).toBeVisible();

		// The compact form of a password provider has the other such box.
		await page.getByRole('button', { name: 'Zadat jiný e-mail' }).click();
		await page.locator('#wizard-email').fill('jana@seznam.cz');
		await page.getByRole('button', { name: 'Pokračovat' }).click();
		await expect(page.getByRole('heading', { name: 'Detekováno: Seznam.cz' })).toBeVisible();
		await expectNoFindings(page, await wcagScan(page).analyze());
		await expect(page.getByRole('group', { name: 'Detaily poskytovatele' })).toBeVisible();
	});

	for (const [textSize, sizeName] of [
		['medium', 'běžné'],
		['large', 'velké']
	] as const) {
		test(`kroky průvodce za e-mailem se přeskládají na šířku 320 px, ${sizeName} písmo (1.4.10)`, async ({
			page
		}) => {
			// The per-screen reflow scan sees the wizard's first step only. The
			// text buttons of the later ones became link-style Buttons (#688), which
			// did not wrap: the app-password button ran 25px out of its card,
			// and at the large text size 41px out of the window. Inside the page's
			// scroll area and a pixel short of the edge, reflowLosses let the first
			// pass, hence the check on the cards themselves.
			const outsideTheirCard = () =>
				page.evaluate(() =>
					[...document.querySelectorAll('main section button, main section a')]
						.filter((el) => {
							const box = el.getBoundingClientRect();
							const card = el.closest('section')!.getBoundingClientRect();
							return box.right > card.right + 1 || box.left < card.left - 1;
						})
						.map((el) => (el.textContent ?? '').trim())
				);
			await setPrefs(page, { textSize });
			await page.setViewportSize({ width: 320, height: 256 });
			await openApp(page, '/settings/accounts/new');
			await page.locator('#wizard-email').fill('jana@gmail.com');
			await page.getByRole('button', { name: 'Pokračovat' }).click();
			const useImap = page.getByRole('button', { name: 'Přihlásit se heslem aplikace' });
			await expect(useImap).toBeVisible();
			expect(await outsideTheirCard()).toEqual([]);
			expect(await reflowLosses(page)).toEqual([]);

			await useImap.click();
			await expect(page.locator('#acc-password')).toBeVisible();
			expect(await outsideTheirCard()).toEqual([]);
			expect(await reflowLosses(page)).toEqual([]);
		});
	}

	test('zpráva s velmi dlouhou adresou se přeskládá na šířku 320 px (1.4.10)', async ({ page }) => {
		// An address has no blank to break at. The header did not break it, and
		// the whole message scrolled sideways.
		await page.addInitScript(() => {
			const real = window.fetch;
			window.fetch = async (...args) => {
				const response = await real(...args);
				const url = String(args[0] instanceof Request ? args[0].url : args[0]);
				if (!/\/messages\/msg-07$/.test(url) || !response.ok) return response;
				const long = `${'dlouhy.ucet.'.repeat(12)}@${'poddomena'.repeat(6)}.example.com`;
				const detail = await response.json();
				return Response.json({
					...detail,
					subject: 'Predmet'.repeat(30),
					sender: long,
					replyTo: `odpoved-${long}`,
					recipientsTo: `komu-${long}`,
					recipientsCc: `kopie-${long}`
				});
			};
		});
		await page.setViewportSize({ width: 320, height: 256 });
		await openApp(page, '/mail/1/INBOX/msg-07');
		await expect(page.getByText('kopie-dlouhy')).toBeVisible();
		expect(await reflowLosses(page)).toEqual([]);
	});

	test('průvodce účtem řekne, proč nemůže pokračovat (3.3.1)', async ({ page }) => {
		// Continue used to be disabled until the address was valid: not a tab
		// stop, so a keyboard user never reached it, and Enter did nothing.
		await openApp(page, '/settings/accounts/new');
		const email = page.getByRole('textbox', { name: 'E-mail' });
		await expect(email).toBeFocused();
		// The error comes after the field's hint.
		const hint = 'Když doménu známe, nastavíme účet automaticky.';

		await email.press('Enter');
		await expect(email).toHaveAttribute('aria-invalid', 'true');
		await expect(email).toHaveAccessibleDescription(`${hint} Vyplňte e-mail.`);

		await email.fill('jan');
		await page.getByRole('button', { name: 'Pokračovat' }).click();
		await expect(email).toHaveAccessibleDescription(
			`${hint} Zadejte e-mail ve tvaru jmeno@domena.cz.`
		);
		await expect(email).toBeFocused();
	});

	test('první krok průvodce účtem řekne, co udělá, u pole samotného', async ({ page }) => {
		// Focus lands in the address field on arrival, so the sentence saying
		// what the step does sat in the page header where a screen reader passed
		// it by. A heading and a form name asked for the e-mail again besides,
		// each in its own words, on top of the field's label.
		await openApp(page, '/settings/accounts/new');
		const email = page.getByRole('textbox', { name: 'E-mail', exact: true });
		await expect(email).toBeFocused();
		const hint = 'Když doménu známe, nastavíme účet automaticky.';
		await expect(email).toHaveAccessibleDescription(hint);

		const main = page.locator('#main-content');
		await expect(main.getByText(hint)).toHaveCount(1);
		await expect(main.getByRole('heading', { level: 2 })).toHaveCount(0);
		await expect(main.getByRole('form')).toHaveCount(0);
	});

	test('čekání na přihlášení v prohlížeči drží fokus na Zrušit a řekne stav u něj', async ({
		page
	}) => {
		// The sign-in button goes away with its step, and focus went with it to
		// the page body: back from the browser, a screen reader had nothing to
		// read. The status was a live region inserted with its text already in
		// it, which screen readers do not reliably announce, so focus carries it.
		await openApp(page, '/settings/accounts/new');
		await page.locator('#wizard-email').fill('jana@gmail.com');
		await page.getByRole('button', { name: 'Pokračovat' }).click();
		await page.getByRole('button', { name: 'Přihlásit přes Google' }).click();

		const cancel = page.getByRole('button', { name: 'Zrušit', exact: true });
		await expect(cancel).toBeFocused();
		await expect(cancel).toHaveAccessibleDescription(
			'Čekám na dokončení v prohlížeči… Až se přihlásíte k účtu jana@gmail.com, automaticky ho přidáme.'
		);
		// It looked like the step's heading and was a paragraph; the other steps
		// open with a heading of this level.
		const status = page.getByRole('heading', {
			level: 2,
			name: 'Čekám na dokončení v prohlížeči…'
		});
		await expect(status).toBeVisible();
		// Said once, by focus: a live region around it as well would say it twice.
		await expect(
			status.locator('xpath=ancestor-or-self::*[@aria-live or @role="status"]')
		).toHaveCount(0);
		// Out of the suite's reach until the e2e build stopped trying to open a browser.
		await expectNoFindings(page, await wcagScan(page).analyze());

		// The wait can run for minutes; the spinner beside it stops for a user
		// who asked the system for less motion.
		const spinner = page.locator('.animate-spin');
		await expect(spinner).toHaveCount(1);
		await page.emulateMedia({ reducedMotion: 'reduce' });
		expect(await spinner.evaluate((element) => getComputedStyle(element).animationName)).toBe(
			'none'
		);

		await cancel.click();
		await expect(page.getByRole('button', { name: 'Přihlásit přes Google' })).toBeFocused();
	});

	test('dialog štítků řekne, že chybí název, místo zakázaného tlačítka (3.3.1)', async ({
		page
	}) => {
		await openApp(page, '/contacts');
		await page
			.getByRole('region', { name: 'Podokno kontaktů' })
			.getByRole('button', { name: 'Spravovat štítky' })
			.click();
		const dialog = page.getByRole('dialog', { name: 'Štítky kontaktů' });
		const name = dialog.getByLabel('Název nového štítku');

		// The length hint comes first, as Field orders a hint before an error.
		await dialog.getByRole('button', { name: 'Přidat štítek' }).click();
		await expect(name).toHaveAttribute('aria-invalid', 'true');
		await expect(name).toHaveAccessibleDescription('Nejvýš 60 znaků. Vyplňte název štítku.');
		await expect(name).toBeFocused();

		await dialog.getByRole('button', { name: 'Upravit štítek Klienti' }).click();
		const rename = dialog.getByLabel('Nový název štítku Klienti');
		await rename.fill('');
		await rename.press('Enter');
		await expect(rename).toHaveAccessibleDescription('Nejvýš 60 znaků. Vyplňte název štítku.');
		await expect(rename).toBeFocused();
	});

	test('počet nepřečtených u aktuální složky má dostatečný kontrast', async ({ page }) => {
		// The badge's tint once stacked on the current item's and fell to 4.38:1.
		// The per-screen scan below did not catch it, so this one waits for the
		// count before scanning; the number is one character, which axe judges
		// only with ignoreLength (CHECK_OPTIONS in a11y-target.ts).
		await openApp(page, '/mail/1/INBOX');
		const badge = page.getByRole('link', { name: /^Doručené/ }).getByLabel('3 nepřečtené');
		await expect(badge).toHaveText('3');
		await expect(badge.locator('xpath=..')).toHaveAttribute('aria-current', 'page');

		const results = await wcagScan(page)
			.include('a[aria-current="page"] [aria-label="3 nepřečtené"]')
			.analyze();

		await expectNoFindings(page, results);
		// Passing on no node would also leave violations empty.
		expect(results.passes.map((rule) => rule.id)).toContain('color-contrast');
	});

	test('přepínač účtu přepne až volbou v nabídce, ne klávesou na zavřeném prvku (3.2.2)', async ({
		page
	}) => {
		/*
		 * It was a select that switched on `change`, and a closed select changes
		 * its value without opening: End, PageDown or a typed letter left the
		 * mailbox for the other account's and put focus on its heading. As a menu
		 * button those keys do nothing, and inside the menu they only move the
		 * highlight; Enter on an item is the one thing that switches.
		 */
		await setMockFlags(page, { oauthAccount: true });
		await openApp(page, '/mail/1/INBOX');
		await expect(rowsOf(messageGrid(page)).first()).toBeVisible();

		const trigger = page.getByRole('button', {
			name: 'Aktivní účet: Pracovní účet: tester@example.com'
		});
		await expect(trigger).toHaveAttribute('aria-haspopup', 'menu');
		for (const key of ['End', 'PageDown', 's']) {
			await trigger.press(key);
			await expect(trigger).toBeFocused();
		}
		await expect(page.getByRole('menu')).toHaveCount(0);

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
		await trigger.press('Enter');
		const menu = page.getByRole('menu', { name: 'Vybrat aktivní účet' });
		const work = menu.getByRole('menuitem', { name: 'Pracovní účet: tester@example.com' });
		const personal = menu.getByRole('menuitem', {
			name: 'Soukromý účet: personal@another.test'
		});
		// By name, not in the order added: the Gmail account is the last one added.
		await expect(menu.getByRole('menuitem')).toHaveText([
			'Gmail: oauth.user@gmail.com',
			'Pracovní účet: tester@example.com',
			'Soukromý účet: personal@another.test'
		]);
		await waitForFocus(menu.getByRole('menuitem').first());
		await page.waitForTimeout(60);
		// Focus goes to the first, never the panel.
		const focused = await page.evaluate(
			() => (window as unknown as { __menuFocus: string[] }).__menuFocus
		);
		expect(focused).not.toContain('menu');
		// Plain items, the active account marked current: NVDA says a radio item twice.
		await expect(menu.getByRole('menuitemradio')).toHaveCount(0);
		await expect(menu.locator('[aria-current]')).toHaveCount(1);
		await expect(work).toHaveAttribute('aria-current', 'true');
		await expectNoFindings(page, await wcagScan(page).include('[role="menu"]').analyze());

		// Typeahead moves the highlight and nothing else.
		await page.keyboard.press('s');
		await waitForFocus(personal);
		await page.waitForTimeout(60);
		expect(new URL(page.url()).pathname).toBe('/mail/1/INBOX');

		await page.keyboard.press('Enter');
		await page.waitForURL('**/mail/2/INBOX');
		await expect(
			page.getByRole('button', { name: 'Aktivní účet: Soukromý účet: personal@another.test' })
		).toBeVisible();
	});

	test('odkaz u odesílatele se od adresy liší i jinak než barvou (1.4.1)', async ({ page }) => {
		// It stands inside the sender's line, and its colour sits at 1.16:1
		// against that text (1.03:1 dark): 1.4.1 asks 3:1 before colour alone
		// may mark a link in text, so the underline is not only for hover.
		await openApp(
			page,
			`/mail/${mailFixture.accountId}/${mailFixture.folderName}/${mailFixture.stableId}`
		);
		const link = page.getByRole('link', { name: 'Upravit kontakt, jana@example.com' });
		await expect(link).toBeVisible();
		await expect(link.locator('xpath=..')).toContainText('jana@example.com');
		expect(
			await link.evaluate((element) => getComputedStyle(element).textDecorationLine)
		).toContain('underline');
	});

	test('volby jazyka říkají, v jakém jazyce je jejich název (3.1.2)', async ({ page }) => {
		await openApp(page, '/settings/language');
		const select = page.getByRole('combobox', { name: 'Jazyk' });
		await expect(select.locator('option[value="en"]')).toHaveText('English');
		await expect(select.locator('option[value="en"]')).toHaveAttribute('lang', 'en');
		await expect(select.locator('option[value="cs"]')).toHaveAttribute('lang', 'cs');
	});

	test('vlastní server řadí stejně pojmenovaná pole do skupin IMAP a SMTP', async ({ page }) => {
		// Both blocks hold a "Hostitel", a "Port" and an SSL checkbox. Only the group
		// name tells a screen reader which server a field belongs to (WCAG 1.3.1).
		await openApp(page, '/settings/accounts/new');
		await page.getByRole('button', { name: 'Nastavit ručně' }).click();
		await page.getByRole('radio', { name: 'Vlastní nastavení' }).click();

		for (const [name, prefix] of [
			['IMAP (příchozí pošta)', 'acc-imap'],
			['SMTP (odchozí pošta)', 'acc-smtp']
		]) {
			const group = page.getByRole('group', { name, exact: true });
			await expect(group.getByRole('textbox', { name: 'Hostitel' })).toHaveAttribute(
				'id',
				`${prefix}-host`
			);
			await expect(group.getByRole('spinbutton', { name: 'Port' })).toHaveAttribute(
				'id',
				`${prefix}-port`
			);
			await expect(group.getByRole('checkbox', { name: 'Šifrování SSL/TLS' })).toHaveCount(1);
		}
	});

	test('ruční nastavení nepojmenuje skupinu serverů stejně jako nadpis kroku', async ({ page }) => {
		// The step heading names the choice, as "Detekováno: Google" names a
		// detected provider. The server fields under it were a group of the same
		// name, so a screen reader announced "Vlastní IMAP/SMTP" twice.
		await openApp(page, '/settings/accounts/new');
		await page.getByRole('button', { name: 'Nastavit ručně' }).click();

		await expect(page.getByRole('heading', { name: 'Vlastní IMAP/SMTP' })).toBeVisible();
		await expect(page.getByRole('group', { name: 'Vlastní IMAP/SMTP' })).toHaveCount(0);
		const servers = page.getByRole('group', { name: 'Poštovní servery', exact: true });
		await expect(servers.getByRole('group', { name: 'IMAP (příchozí pošta)' })).toBeVisible();
		await expect(servers.getByRole('group', { name: 'SMTP (odchozí pošta)' })).toBeVisible();
	});

	test('pole účtu říkají, jaký údaj o uživateli sbírají (1.3.5)', async ({ page }) => {
		await openApp(page, '/settings/accounts/1');
		const form = page.getByRole('form', { name: 'Účet' });
		await expect(form).toBeVisible();
		// An edit shows the password field once asked to change it.
		await form.getByRole('button', { name: 'Změnit heslo' }).click();
		for (const [label, purpose] of [
			['E-mail', 'email'],
			['Zobrazované jméno', 'name'],
			['Uživatelské jméno', 'username'],
			['Heslo', 'current-password']
		]) {
			await expect(form.getByLabel(label, { exact: true })).toHaveAttribute(
				'autocomplete',
				purpose
			);
		}
	});

	test('podpis je vlastní skupina a aktivní účet zůstává u nastavení účtu', async ({ page }) => {
		// "Účet je aktivní" followed the signature and read as part of it; the
		// signature now has a group of its own, after everything about the account.
		await openApp(page, '/settings/accounts/1');
		const form = page.getByRole('form', { name: 'Účet' });
		const signature = form.getByRole('group', { name: 'Podpis', exact: true });
		await expect(signature.getByRole('textbox', { name: 'Text podpisu' })).toBeVisible();
		await expect(
			signature.getByRole('checkbox', { name: 'Vkládat podpis automaticky do nových zpráv' })
		).toBeVisible();
		await expect(signature.getByRole('checkbox', { name: /Účet je aktivní/ })).toHaveCount(0);
		await expect(form).toMatchAriaSnapshot(`
			- button "Změnit heslo"
			- checkbox "Účet je aktivní (synchronizuje se)"
			- group "Podpis"
		`);
	});

	test('servery poskytovatele popisují výběr a nesplývají s dalším popiskem', async ({ page }) => {
		// Chromium drops the divs around the servers line, so left in the tree
		// it and the next label made one line in browse mode: "IMAP …, SMTP …
		// Uživatelské jméno". It describes the select instead, as a Field hint
		// does, and is gone from where it stands.
		await openApp(page, '/settings/accounts/1');
		const form = page.getByRole('form', { name: 'Účet' });
		await expect(form.getByRole('combobox', { name: 'Poskytovatel' })).toHaveAccessibleDescription(
			'IMAP imap.example.com:993, SMTP smtp.example.com:465'
		);
		await expect(form).toMatchAriaSnapshot(`
			- combobox "Poskytovatel"
			- text: Uživatelské jméno
			- textbox "Uživatelské jméno"
		`);
	});

	test('odznak účtu s vlastním serverem zní stejně, jak vypadá', async ({ page }) => {
		// Read from the accessibility tree, which is what a screen reader gets: an
		// aria-label on the paragraph showed up in the DOM and nowhere else.
		await setMockFlags(page, { customAccount: true });
		await openApp(page, '/settings/accounts/4');
		await expect(page.getByRole('form', { name: 'Účet' })).toBeVisible();
		await expect(page.getByRole('main')).toMatchAriaSnapshot('- paragraph: Vlastní konfigurace');
	});

	test('compose validace, autosave stav a dialog neuložených změn jsou přístupné', async ({
		page
	}) => {
		await openApp(page, '/compose');

		await expect(page.getByRole('heading', { level: 1, name: 'Nová zpráva' })).toBeVisible();
		await page.locator('#compose-subject').fill('A11y bez příjemce');
		await page.getByRole('button', { name: 'Odeslat' }).click();

		const toInput = page.locator('#compose-to');
		await expect(toInput).toHaveAttribute('aria-invalid', 'true');
		await expect(toInput).toHaveAttribute('aria-describedby', 'compose-to-error');
		await expect(page.locator('#compose-to-error')).toHaveAttribute('role', 'alert');
		await expect(page.locator('#compose-to-error')).toContainText('Vyplňte adresu příjemce.');

		await toInput.fill('autosave-a11y@example.com');
		await page.locator('#compose-body').fill('Text pro ověření autosave stavu.');
		await expect(page.locator('#live-region')).toContainText('Koncept uložen', { timeout: 8000 });

		await page.locator('#compose-body').fill('Rozepsaná změna pro dialog.');
		await page.getByRole('link', { name: 'Kontakty (Ctrl+2)' }).click();

		const dialog = page.getByRole('dialog', { name: 'Máte neuložené změny' });
		await expect(dialog).toBeVisible();
		await expect(dialog).toContainText('Rozepsaná zpráva obsahuje změny');
		await expect(dialog.getByRole('button', { name: 'Zůstat' })).toBeVisible();
		await expect(dialog.getByRole('button', { name: 'Uložit koncept' })).toBeVisible();
		await expect(dialog.getByRole('button', { name: 'Zahodit změny' })).toBeVisible();
	});

	test('tlačítko Přidat přílohu se čte jednou, bez stejného textu před sebou', async ({ page }) => {
		// The chip's visible caption stayed in the tree beside the file input,
		// which carries the same name, so browse mode read "Přidat přílohu" as a
		// line of text and then the button that said it again.
		await openApp(page, '/compose');
		const tree = await page.getByRole('group', { name: 'Přílohy zprávy' }).ariaSnapshot();
		expect(tree).toContain('- button "Přidat přílohu"');
		expect(tree.match(/Přidat přílohu/g)).toHaveLength(1);
	});

	test('seznam příloh v otevřené zprávě se pojmenuje jednou, bez popisku před sebou', async ({
		page
	}) => {
		// The visible "Přílohy:" caption sat in the tree right above a list named
		// "Přílohy", so reading down the header said the word twice in a row.
		await openApp(
			page,
			`/mail/${mailFixture.accountId}/${mailFixture.folderName}/${mailFixture.stableId}`
		);
		const list = page.getByRole('list', { name: 'Přílohy' });
		await expect(list.getByRole('button', { name: /brief\.pdf/ })).toBeVisible();
		const tree = await list.locator('..').ariaSnapshot();
		expect(tree).toContain('- list "Přílohy"');
		expect(tree.match(/Přílohy/g)).toHaveLength(1);
	});

	test('Esc na detailu zprávy zavře detail a vrátí fokus do seznamu', async ({ page }) => {
		const folderHref = `/mail/${mailFixture.accountId}/${encodeURIComponent(mailFixture.folderName)}`;
		const detailHref = `${folderHref}/${encodeURIComponent(mailFixture.stableId)}`;

		await openApp(page, detailHref);

		await expect(
			page.locator(`[role="row"][data-stable-id="${mailFixture.stableId}"]`)
		).toHaveAttribute('aria-current', 'page');

		// The aria-current row only proves the list hydrated. The Esc handler
		// (MessageDetail) no-ops until selectedMessage resolves from the API,
		// and MessageContent then moves focus into the body iframe — so an
		// Escape pressed too early is either ignored or lands inside the
		// iframe document and never reaches the window listener. Wait for the
		// loaded body and for the focus move to settle before focusing <main>.
		const bodyRegion = page.getByRole('region', { name: 'Text zprávy' });
		await expect(bodyRegion).toBeVisible();
		const frame = bodyFrame(page);
		await waitForFocus(frame);

		const main = page.locator('main');
		await main.focus();
		// Confirm the app really gave focus up before the key goes out, so a
		// future theft fails here rather than passing as the wrong test.
		await waitForFocus(main);
		await page.keyboard.press('Escape');

		await page.waitForURL((url) => url.pathname === folderHref);
		await expect(
			page.locator(`[role="row"][data-stable-id="${mailFixture.stableId}"]`)
		).not.toHaveAttribute('aria-current', 'page');
	});

	test('seznam i detail v podokně čtení se posouvají, místo aby se ořízly', async ({ page }) => {
		// The split pane's sections were plain blocks, so `flex-1` on what they hold
		// did nothing: the message grid grew to all 25 rows and the open message to
		// its full height, and the section's overflow-hidden cut both off. Neither
		// scrolled under a mouse wheel; only keyboard focus, which scrolls clipped
		// boxes too, still reached the rest. A short window makes both overflow.
		await page.setViewportSize({ width: 1280, height: 520 });
		await openApp(
			page,
			`/mail/${mailFixture.accountId}/${mailFixture.folderName}/${mailFixture.stableId}`
		);
		await expect(rowsOf(messageGrid(page)).first()).toBeVisible();
		await expect(page.getByRole('region', { name: 'Text zprávy' })).toBeVisible();

		for (const scroller of [messageGrid(page), page.locator('[data-print="document"]')]) {
			await expect
				.poll(() =>
					scroller.evaluate((el) => {
						const section = el.closest('section')!.getBoundingClientRect();
						return {
							insideSection: el.getBoundingClientRect().bottom <= section.bottom + 0.5,
							scrolls: el.scrollHeight > el.clientHeight
						};
					})
				)
				.toEqual({ insideSection: true, scrolls: true });
		}
	});

	test('oznámení se nezavře samo, dokud je na něm ukazatel nebo fokus (2.2.1)', async ({
		page
	}) => {
		// The page clock stands in for the seconds a toast waits; it runs on its
		// own between the steps, as a real one does.
		await page.clock.install();
		await openApp(
			page,
			`/mail/${mailFixture.accountId}/${mailFixture.folderName}/${mailFixture.stableId}`
		);
		await expect(page.getByRole('region', { name: 'Text zprávy' })).toBeVisible();
		await page.getByRole('button', { name: /brief\.pdf/ }).click();
		const toast = page
			.getByRole('region', { name: 'Oznámení' })
			.getByRole('status')
			.filter({ hasText: 'Příloha brief.pdf stažena.' });
		await expect(toast).toBeVisible();

		await toast.hover();
		await page.clock.runFor(10_000);
		await expect(toast).toBeVisible();

		const close = toast.getByRole('button');
		await close.focus();
		await page.mouse.move(0, 0);
		await page.clock.runFor(10_000);
		await expect(toast).toBeVisible();

		await page.locator('main').focus();
		await page.clock.runFor(10_000);
		await expect(toast).toHaveCount(0);
	});

	test('zavření oznámení myší nenechá odpočet ostatních zastavený (2.2.1)', async ({ page }) => {
		// The clocks stop while the pointer is on a toast. Closing the one under
		// the pointer takes the node the pointer was on out of the page, and the
		// region's resume rests on Chromium then sending the next pointerout from
		// the nearest ancestor still there, the region itself. With no pointerout
		// handled at all this test fails, so it holds that behaviour.
		await page.clock.install();
		await openApp(
			page,
			`/mail/${mailFixture.accountId}/${mailFixture.folderName}/${mailFixture.stableId}`
		);
		await expect(page.getByRole('region', { name: 'Text zprávy' })).toBeVisible();
		const attachment = page.getByRole('button', { name: /^brief\.pdf/ });
		const toasts = page
			.getByRole('region', { name: 'Oznámení' })
			.getByRole('status')
			.filter({ hasText: 'Příloha brief.pdf stažena.' });
		await attachment.click();
		await expect(toasts).toHaveCount(1);
		await attachment.click();
		await expect(toasts).toHaveCount(2);

		await toasts.last().getByRole('button').click();
		await expect(toasts).toHaveCount(1);
		// Off the toasts, and focus with it: nothing holds the clocks any more.
		await page.getByRole('heading', { level: 1 }).first().click();
		await page.clock.runFor(10_000);
		await expect(toasts).toHaveCount(0);
	});

	test('oznámení ustoupí prvku s fokusem, který by zakrylo (2.4.11)', async ({ page }) => {
		// Kept until closed, a stack of toasts lies over the top right of the
		// content for good. With the reading pane below, the list's row actions
		// and dates sit there, and one that took focus was under the stack, all
		// of it once a toast ran to a few lines, with nothing to put the stack
		// away short of moving focus.
		await setPrefs(page, { toastDismissal: 'manual', readingPane: 'bottom' });
		await openApp(
			page,
			`/mail/${mailFixture.accountId}/${mailFixture.folderName}/${mailFixture.stableId}`
		);
		await expect(page.getByRole('region', { name: 'Text zprávy' })).toBeVisible();
		const attachment = page.getByRole('button', { name: /^brief\.pdf/ });
		const region = page.getByRole('region', { name: 'Oznámení' });
		for (let count = 1; count <= 3; count++) {
			await attachment.click();
			await expect(region.getByRole('status')).toHaveCount(count);
		}

		// Whether any toast overlaps the element marked data-covered-by-toast.
		const overlapped = () =>
			region.evaluate((el) => {
				const target = document.querySelector('[data-covered-by-toast]');
				if (!target) return null;
				const box = target.getBoundingClientRect();
				return [...el.children].some((toast) => {
					const r = toast.getBoundingClientRect();
					return (
						r.left < box.right && r.right > box.left && r.top < box.bottom && r.bottom > box.top
					);
				});
			});
		// A focus stop in the content that the stack lies over where it stands,
		// and small enough for the stack to be out of its way somewhere.
		await region.evaluate((el) => {
			const toasts = [...el.children].map((toast) => toast.getBoundingClientRect());
			const control = [
				...document.querySelectorAll<HTMLElement>(
					'main button, main a[href], main select, main [tabindex]'
				)
			].find((candidate) => {
				const box = candidate.getBoundingClientRect();
				return (
					candidate.offsetParent !== null &&
					box.width <= 320 &&
					box.height <= 100 &&
					toasts.some(
						(r) =>
							r.left < box.right && r.right > box.left && r.top < box.bottom && r.bottom > box.top
					)
				);
			});
			control?.setAttribute('data-covered-by-toast', '');
		});
		expect(await overlapped()).toBe(true);

		await page.locator('[data-covered-by-toast]').focus();
		await expect.poll(overlapped).toBe(false);
	});

	test('s volbou nechat oznámení do zavření se nezavře ani bez ukazatele (2.2.1)', async ({
		page
	}) => {
		await setPrefs(page, { toastDismissal: 'manual' });
		await page.clock.install();
		await openApp(
			page,
			`/mail/${mailFixture.accountId}/${mailFixture.folderName}/${mailFixture.stableId}`
		);
		await expect(page.getByRole('region', { name: 'Text zprávy' })).toBeVisible();
		await page.getByRole('button', { name: /brief\.pdf/ }).click();
		const toast = page
			.getByRole('region', { name: 'Oznámení' })
			.getByRole('status')
			.filter({ hasText: 'Příloha brief.pdf stažena.' });
		await expect(toast).toBeVisible();
		await page.mouse.move(0, 0);
		await page.clock.runFor(60_000);
		await expect(toast).toBeVisible();
	});

	test('fokus v posunutém detailu zprávy nezapadne pod lištu nástrojů (2.4.11)', async ({
		page
	}) => {
		// Read to the end of a message that scrolls, then move focus back up: the
		// attachment button landed under the sticky toolbar, entirely hidden, and
		// nothing scrolled, because the toolbar sits inside the area the browser
		// scrolls focus into. Shift+Tab out of the body did the same in the running
		// app; focus() is the same scroll without depending on which element of
		// the message body the key reaches first.
		await page.setViewportSize({ width: 1280, height: 520 });
		await openApp(
			page,
			`/mail/${mailFixture.accountId}/${mailFixture.folderName}/${mailFixture.stableId}`
		);
		await expect(page.getByRole('region', { name: 'Text zprávy' })).toBeVisible();
		// Opening parks focus in the body a frame later; let it, or it takes
		// focus back from the button below.
		await waitForFocus(bodyFrame(page));
		const pane = page.locator('[data-print="document"]');
		await expect
			.poll(() => pane.evaluate((el) => el.scrollHeight - el.clientHeight))
			.toBeGreaterThan(100);
		await pane.evaluate((el) => el.scrollTo({ top: el.scrollHeight }));

		const attachment = page.getByRole('button', { name: /brief\.pdf/ });
		await attachment.focus();
		await waitForFocus(attachment);
		const toolbar = await pane.locator('> .sticky').boundingBox();
		const target = await attachment.boundingBox();
		expect(target!.y).toBeGreaterThanOrEqual(toolbar!.y + toolbar!.height);
	});

	test('MessageList podporuje Home, End, PageDown a PageUp', async ({ page }) => {
		await openApp(
			page,
			`/mail/${mailFixture.accountId}/${encodeURIComponent(mailFixture.folderName)}`
		);

		const grid = messageGrid(page);
		await expect(grid).toBeAttached();
		const rows = rowsOf(grid);
		await expect(rows.first()).toBeAttached();

		const firstId = await rows.first().getAttribute('data-stable-id');
		const lastId = await rows.last().getAttribute('data-stable-id');
		const count = await rows.count();
		expect(count).toBeGreaterThan(10);
		if (!firstId || !lastId) throw new Error('MessageList neobsahuje data-stable-id atributy.');

		const subjectCell = (id: string) =>
			page.locator(`[role="row"][data-stable-id="${id}"] [data-cell-target][data-col="1"]`);

		// Each of these keys both moves the roving cell AND opens the message, so
		// focus settles asynchronously (selectAndFocus → goto → tick → focusCell).
		// Poll the active cell (row + column) rather than asserting once, otherwise
		// a late-resolving in-flight goto can re-focus and flake the check.
		const activeCell = () =>
			page.evaluate(() => {
				const el = document.activeElement;
				return {
					stableId: el?.closest('[data-stable-id]')?.getAttribute('data-stable-id') ?? null,
					col: el?.getAttribute('data-col') ?? null
				};
			});

		await subjectCell(firstId).press('Control+End');
		await expect.poll(activeCell).toEqual({ stableId: lastId, col: '1' });

		await page.keyboard.press('Control+Home');
		await expect.poll(activeCell).toEqual({ stableId: firstId, col: '1' });

		await page.keyboard.press('PageDown');
		await expect.poll(async () => (await activeCell()).stableId).not.toBe(firstId);
		expect((await activeCell()).stableId).toBeTruthy();

		await page.keyboard.press('PageUp');
		await expect.poll(activeCell).toEqual({ stableId: firstId, col: '1' });
	});

	test('MessageList ArrowLeft/ArrowRight přepíná mezi buňkami v rámci řádku', async ({ page }) => {
		await openApp(
			page,
			`/mail/${mailFixture.accountId}/${encodeURIComponent(mailFixture.folderName)}`
		);

		const grid = messageGrid(page);
		await expect(grid).toBeAttached();
		const firstId = await rowsOf(grid).first().getAttribute('data-stable-id');
		if (!firstId) throw new Error('MessageList neobsahuje data-stable-id atributy.');

		const cell = (col: number) =>
			page.locator(
				`[role="row"][data-stable-id="${firstId}"] [data-cell-target][data-col="${col}"]`
			);

		await cell(1).focus();
		await expect(cell(1)).toBeFocused();

		await page.keyboard.press('ArrowRight');
		await expect(cell(2)).toBeFocused();

		await page.keyboard.press('ArrowRight');
		await expect(cell(3)).toBeFocused();

		await page.keyboard.press('ArrowRight');
		await expect(cell(4)).toBeFocused();

		await page.keyboard.press('ArrowRight');
		await expect(cell(5)).toBeFocused();

		await page.keyboard.press('ArrowRight');
		await expect(cell(5)).toBeFocused();

		await page.keyboard.press('ArrowLeft');
		await expect(cell(4)).toBeFocused();

		await page.keyboard.press('ArrowLeft');
		await expect(cell(3)).toBeFocused();

		await page.keyboard.press('ArrowLeft');
		await expect(cell(2)).toBeFocused();

		await page.keyboard.press('ArrowLeft');
		await expect(cell(1)).toBeFocused();

		await page.keyboard.press('ArrowLeft');
		await expect(cell(0)).toBeFocused();

		await page.keyboard.press('ArrowLeft');
		await expect(cell(0)).toBeFocused();
	});

	test('zaškrtávátko výběru řádku má ukazovátkový cíl 24×24 v obou režimech', async ({ page }) => {
		// WCAG 2.5.8: the box stays 16px for looks, the label around it is the
		// target. The status cell sits flush against this one, so the spacing
		// exception cannot carry it and only size can. Asserted by geometry
		// because axe cannot see it — its target-size rule measures the input's own
		// rect and never merges a wrapping label, so it reports "incomplete" either
		// way (verified against axe-core 4.12).
		const assertTarget = async (checkboxId: string) => {
			const label = page.locator(`label:has(#${checkboxId})`);
			await expect(label).toHaveCount(1);
			const box = await label.boundingBox();
			expect(box, `${checkboxId}: label wrapper missing`).not.toBeNull();
			expect(box!.width).toBeGreaterThanOrEqual(24);
			expect(box!.height).toBeGreaterThanOrEqual(24);
			// The padding is only a target if it really toggles — and it must not
			// reach the row underneath and open the message. Click through the
			// locator, not page.mouse: it recomputes the box at click time and waits
			// for the element to stop moving, where measure-then-click-by-coordinate
			// raced a reflow and missed under load.
			const before = page.url();
			await label.click({ position: { x: 2, y: 2 } });
			await expect(page.locator(`#${checkboxId}`)).toBeChecked();
			expect(page.url()).toBe(before);
		};

		await openApp(page, `/mail/${mailFixture.accountId}/${mailFixture.folderName}`);
		await assertTarget(`message-select-${mailFixture.stableId}`);

		await setPrefs(page, { messageGrouping: 'grouped' });
		await openApp(page, `/mail/${mailFixture.accountId}/ARCHIVE`);
		const conversationBox = page.getByRole('checkbox', { name: /^Vybrat konverzaci/ }).first();
		await expect(conversationBox).toBeVisible();
		const conversationLabel = page.locator('label').filter({ has: conversationBox }).first();
		await expect(conversationLabel).toHaveCount(1);
		const wrapper = await conversationLabel.boundingBox();
		expect(wrapper).not.toBeNull();
		expect(wrapper!.width).toBeGreaterThanOrEqual(24);
		expect(wrapper!.height).toBeGreaterThanOrEqual(24);
		const beforeUrl = page.url();
		await conversationLabel.click({ position: { x: 2, y: 2 } });
		await expect(conversationBox).toBeChecked();
		expect(page.url()).toBe(beforeUrl);
	});

	test('zaškrtávátko kontaktu má ukazovátkový cíl 24×24 a netrefa neotevře úpravu', async ({
		page
	}) => {
		// WCAG 2.5.8 as in the mail list, with one difference that made it a
		// failure rather than a judgement call: a click on the row's background
		// opens the contact, so the box sat inside another target and a near miss
		// opened the editor. The label is the target now, and it must stay out of
		// the row's activation.
		await openApp(page, '/contacts');
		// Page-rooted, not grid-rooted: it is also the `has` of the label below,
		// and a `has` locator resolves inside the label, where the grid is not.
		const box = page.getByRole('checkbox', { name: /^Vybrat kontakt/ }).first();
		await expect(box).toBeVisible();
		const label = page.locator('label').filter({ has: box });
		await expect(label).toHaveCount(1);
		const target = await label.boundingBox();
		expect(target).not.toBeNull();
		expect(target!.width).toBeGreaterThanOrEqual(24);
		expect(target!.height).toBeGreaterThanOrEqual(24);

		const before = page.url();
		await label.click({ position: { x: 2, y: 2 } });
		await expect(box).toBeChecked();
		expect(page.url()).toBe(before);
		await expect(page.getByRole('form', { name: 'Úprava kontaktu' })).toHaveCount(0);
	});

	test('výsledky hledání tvoří grid s navigací po buňkách a otevření přesune fokus na text zprávy', async ({
		page
	}) => {
		await openApp(page, '/search/1?q=test');

		const grid = searchResultsGrid(page);
		await expect(grid).toBeAttached();
		const firstId = await rowsOf(grid).first().getAttribute('data-stable-id');
		if (!firstId) throw new Error('SearchResultsGrid neobsahuje data-stable-id atributy.');

		const cell = (col: number) =>
			page.locator(
				`[role="row"][data-stable-id="${firstId}"] [data-cell-target][data-col="${col}"]`
			);

		// Roving cell navigation: subject (1) → sender (2) → End jumps to the
		// trailing actions column (5), Home returns to the status cell (0).
		await cell(1).focus();
		await expect(cell(1)).toBeFocused();
		await page.keyboard.press('ArrowRight');
		await expect(cell(2)).toBeFocused();
		await page.keyboard.press('End');
		await expect(cell(5)).toBeFocused();
		await page.keyboard.press('Home');
		await expect(cell(0)).toBeFocused();

		// Opening a result from a content cell swaps the list for the detail in
		// place (no route change). Focus first anchors on <main> (so it cannot
		// fall back to <body> when the focused grid cell unmounts) and then
		// lands on the message body once it renders (MessageContent.svelte).
		await page.keyboard.press('Enter');
		await expect(page.getByRole('toolbar', { name: 'Akce se zprávami' })).toBeVisible();
		// activeElement check instead of a `:focus` locator — Chromium does not
		// match the pseudo-class on a programmatically focused <iframe>.
		const region = page.getByRole('region', { name: 'Text zprávy' });
		await expect(region).toBeVisible();
		await expect
			.poll(() => region.evaluate((el) => el.contains(document.activeElement)))
			.toBe(true);
	});

	test('AccountForm vystavuje per-field aria-invalid u IMAP/SMTP polí', async ({ page }) => {
		await openApp(page, '/settings/accounts/new');

		await page.getByRole('button', { name: 'Nastavit ručně' }).click();
		await page.getByRole('radio', { name: 'Vlastní nastavení' }).click();

		await page.locator('#acc-email').fill('manual@example.com');
		await page.locator('#acc-accountName').fill('Manuálně');
		await page.locator('#acc-username').fill('manual@example.com');
		await page.locator('#acc-password').fill('secret123');
		await page.getByRole('button', { name: 'Vytvořit účet' }).click();

		const imapHost = page.locator('#acc-imap-host');
		await expect(imapHost).toHaveAttribute('aria-invalid', 'true');
		await expect(imapHost).toHaveAttribute('aria-describedby', 'acc-imap-host-error');
		await expect(imapHost).toBeFocused();
		await expect(page.locator('#acc-imap-host-error')).toHaveAttribute('role', 'alert');
		await expect(page.locator('#acc-imap-host-error')).toContainText(
			'Vyplňte hostitele IMAP serveru.'
		);
		// Marked as well, and read with its field rather than announced beside
		// the IMAP one: the form announces the error focus goes to.
		await expect(page.locator('#acc-smtp-host')).toHaveAttribute('aria-invalid', 'true');
		await expect(page.locator('#acc-smtp-host-error')).not.toHaveAttribute('role', 'alert');

		await imapHost.fill('imap.example.com');
		await page.locator('#acc-imap-port').fill('99999');
		await page.getByRole('button', { name: 'Vytvořit účet' }).click();

		const imapPort = page.locator('#acc-imap-port');
		await expect(imapPort).toHaveAttribute('aria-invalid', 'true');
		await expect(imapPort).toHaveAttribute('aria-describedby', 'acc-imap-port-error');
		await expect(page.locator('#acc-imap-port-error')).toHaveAttribute('role', 'alert');
	});

	test('AddressTokenField listbox propojuje aktivní option přes aria-activedescendant', async ({
		page
	}) => {
		await openApp(page, '/compose');

		const toInput = page.locator('#compose-to');
		await toInput.fill('jana');

		const listbox = page.locator('#compose-to-suggestions');
		await expect(listbox).toBeVisible();
		await expect(toInput).toHaveRole('combobox');
		await expect(toInput).toHaveAttribute('aria-expanded', 'true');
		await expect(listbox).toHaveAttribute('role', 'listbox');

		const activeId = await toInput.getAttribute('aria-activedescendant');
		expect(activeId).toBeTruthy();
		if (!activeId) throw new Error('AddressTokenField nepředal aria-activedescendant.');
		expect(activeId).toMatch(/^compose-to-suggestion-\d+-\d+$/);

		const activeOption = page.locator(`#${activeId}`);
		await expect(activeOption).toHaveAttribute('role', 'option');
		await expect(activeOption).toHaveAttribute('aria-selected', 'true');

		await expect(toInput).toBeFocused();

		await toInput.press('Escape');
		await expect(listbox).toHaveCount(0);
		await expect(toInput).toHaveAttribute('aria-expanded', 'false');
	});

	test('command palette dialog nemá a11y porušení', async ({ page }) => {
		await openApp(page, '/');
		await openPalette(page);

		const results = await wcagScan(page).include('[role="dialog"]').analyze();

		await expectNoFindings(page, results);
	});

	/*
	 * The empty result was the one state of the palette this suite did not scan,
	 * and the one that failed: the sentence saying nothing matched sat inside the
	 * listbox, which then owned no option (aria-required-children).
	 */
	test('command palette bez výsledků nemá a11y porušení', async ({ page }) => {
		await openApp(page, '/mail/1/INBOX');
		await openPalette(page);
		await page.locator('#command-palette-input').fill('nenajitelnypovel');
		await expect(page.getByRole('dialog').locator('[aria-live]')).toHaveText(
			'Nebyl nalezen žádný odpovídající příkaz.'
		);

		const results = await wcagScan(page).include('[role="dialog"]').analyze();

		await expectNoFindings(page, results);
	});

	test('command palette drží fokus ve vyhledávání a aktivní příkaz předává přes combobox', async ({
		page
	}) => {
		await openApp(page, '/');
		await openPalette(page);

		const input = page.locator('#command-palette-input');
		await expect(input).toBeFocused();
		const initialActiveId = await input.getAttribute('aria-activedescendant');
		expect(initialActiveId).toBeTruthy();
		if (!initialActiveId)
			throw new Error('Command palette did not expose an initial active option.');
		await expect(page.locator(`#${initialActiveId}`)).toHaveAttribute('role', 'option');

		await input.press('ArrowDown');
		await expect(input).toBeFocused();
		const activeOptionId = await input.getAttribute('aria-activedescendant');
		expect(activeOptionId).toBeTruthy();
		if (!activeOptionId) throw new Error('Command palette did not expose an active option.');
		await expect(page.locator(`#${activeOptionId}`)).toHaveAttribute('role', 'option');

		await input.press('ArrowUp');
		await expect(input).toBeFocused();
		await expect(page.locator(`#${initialActiveId}`)).toHaveAttribute('role', 'option');
	});
});

/*
 * A hint belongs to one control: it is read with that control, once. Linked by
 * aria-describedby it is announced when focus or the reading cursor lands on
 * the control; left in the accessibility tree as well, the next line in browse
 * mode read the same sentence a second time. The paragraph stays on screen for
 * sighted users and is hidden from the tree only, which leaves the description
 * intact: a node referenced directly by aria-describedby counts even when
 * hidden. Both halves are asserted, because either alone is the bug.
 */
test.describe('Nápověda k ovládacímu prvku se čte jednou', () => {
	const cases = [
		{
			name: 'zaškrtávací políčko kontroly aktualizací',
			path: '/settings/about',
			control: (page: Page) =>
				page.getByRole('checkbox', { name: 'Kontrolovat aktualizace při spuštění aplikace' }),
			hint: 'Když je tato volba vypnutá, aplikace se ke GitHubu připojí jen tehdy, když zvolíte Zkontrolovat aktualizace.'
		},
		{
			name: 'nápověda komponenty Field u kanálu aktualizací',
			path: '/settings/about',
			control: (page: Page) => page.getByRole('combobox', { name: 'Kanál aktualizací' }),
			hint: 'Beta dostává nové verze dříve, na otestování před stabilním vydáním. Volba se projeví při příští kontrole aktualizací.'
		},
		{
			name: 'nápověda k formátování pod textem zprávy',
			path: '/compose',
			control: (page: Page) => page.getByRole('textbox', { name: 'Text zprávy' }),
			hint: 'Text můžete formátovat: **tučně**, # nadpis, - odrážka.'
		}
	];

	for (const { name, path, control, hint } of cases) {
		test(`${name}: popis prvku ano, samostatný řádek ne`, async ({ page }) => {
			await openApp(page, path);
			await expect(control(page)).toHaveAccessibleDescription(hint);
			await expect(page.getByText(hint, { exact: true })).toBeVisible();
			await expect(page.getByRole('paragraph').filter({ hasText: hint })).toHaveCount(0);
		});
	}
});

test.describe('Zaškrtávátko a přepínač se čtou na jednom řádku s popiskem', () => {
	// One case per component that draws a labelled box, so the sweep below is
	// known to have judged each of them rather than passed a page without one.
	const cases: ReadonlyArray<{
		name: string;
		path: string;
		flags?: MockFlags;
		control: (page: Page) => Locator;
	}> = [
		{
			name: 'kontrola aktualizací při spuštění',
			path: '/settings/about',
			control: (page) =>
				page.getByRole('checkbox', { name: 'Kontrolovat aktualizace při spuštění aplikace' })
		},
		{
			name: 'aktivní účet',
			path: '/settings/accounts/1',
			control: (page) => page.getByRole('checkbox', { name: 'Účet je aktivní (synchronizuje se)' })
		},
		{
			name: 'vkládání podpisu',
			path: '/settings/accounts/1',
			control: (page) =>
				page.getByRole('checkbox', { name: 'Vkládat podpis automaticky do nových zpráv' })
		},
		{
			name: 'poskytovatel nebo vlastní server',
			path: '/settings/accounts/1',
			control: (page) => page.getByRole('radio', { name: 'Vybrat poskytovatele' })
		},
		{
			name: 'šifrování u vlastního serveru',
			path: '/settings/accounts/4',
			flags: { customAccount: true },
			control: (page) => page.getByRole('checkbox', { name: 'Šifrování SSL/TLS' }).first()
		},
		{
			name: 'výběr všech zpráv',
			path: '/mail/1/INBOX',
			control: (page) => page.getByRole('checkbox', { name: 'Vybrat vše' })
		},
		{
			name: 'výběr všech kontaktů',
			path: '/contacts',
			control: (page) => page.getByRole('checkbox', { name: 'Vybrat vše' })
		},
		{
			name: 'štítek ve formuláři kontaktu',
			path: '/contacts?create=1',
			control: (page) => page.getByRole('checkbox', { name: 'Klienti' })
		}
	];

	for (const { name, path, flags, control } of cases) {
		test(`${name}: jeden řádek a <label for>`, async ({ page }) => {
			if (flags) await setMockFlags(page, flags);
			await openApp(page, path);
			await expect(control(page)).toBeVisible();
			expect(await choiceLabelLosses(page)).toEqual([]);
		});
	}
});

test.describe('Přístupnost – jednotlivé obrazovky', () => {
	for (const { path, name, ready, flags } of routes) {
		for (const [theme, themeName] of [
			['light', 'světlý'],
			['dark', 'tmavý']
		] as const) {
			test(`${name} (${path}) ukáže fokus na každé zastávce Tabu, ${themeName} motiv (2.4.7, 1.4.11)`, async ({
				page
			}) => {
				await setPrefs(page, { theme });
				if (flags) await setMockFlags(page, flags);
				await openApp(page, path);
				await expect(ready(page, 'cs')).toBeVisible();
				expect(await focusIndicatorLosses(page)).toEqual([]);
			});
		}

		for (const [locale, inLocale] of LOCALES) {
			test(`${name} (${path})${inLocale} unese zvětšení na 200 % (1.4.4)`, async ({ page }) => {
				// The app opens maximized, and a 1280px window at 200% is 640 CSS px.
				await page.setViewportSize({ width: 640, height: 400 });
				await setPrefs(page, { locale });
				if (flags) await setMockFlags(page, flags);
				await openApp(page, path);
				await expect(ready(page, locale)).toBeVisible();
				expect(await zoomLosses(page)).toEqual([]);
			});

			test(`${name} (${path})${inLocale} se přeskládá na šířku 320 px (1.4.10)`, async ({
				page
			}) => {
				// 400% zoom of a 1280px window. Below 768px the workspace pane folds
				// away (stores/workspacePane.ts), so the content has the width to itself.
				await page.setViewportSize({ width: 320, height: 256 });
				await setPrefs(page, { locale });
				if (flags) await setMockFlags(page, flags);
				await openApp(page, path);
				await expect(ready(page, locale)).toBeVisible();
				expect(await reflowLosses(page)).toEqual([]);
			});

			test(`${name} (${path})${inLocale} unese rozestupy textu (1.4.12)`, async ({ page }) => {
				await setPrefs(page, { locale });
				if (flags) await setMockFlags(page, flags);
				await openApp(page, path);
				await expect(ready(page, locale)).toBeVisible();
				expect(await textSpacingLosses(page)).toEqual([]);
			});
		}

		/*
		 * Both themes, as the focus walk above: each has its own palette, and a
		 * colour pair that holds 4.5:1 in one says nothing about the other. The
		 * scan ran in the light theme alone, so the dark one's contrast went
		 * unmeasured by anything but the focus walk. English runs in the light
		 * theme only: the language changes the names and the text, not the
		 * colours.
		 */
		for (const [locale, inLocale, theme, themeName] of [
			['cs', '', 'light', 'světlý'],
			['cs', '', 'dark', 'tmavý'],
			['en', ' v angličtině', 'light', 'světlý']
		] as const) {
			test(`${name} (${path})${inLocale} nemá a11y porušení, ${themeName} motiv`, async ({
				page
			}) => {
				await setPrefs(page, { theme, locale });
				if (flags) await setMockFlags(page, flags);
				await openApp(page, path);
				await expect(ready(page, locale)).toBeVisible();
				const results = await wcagScan(page).analyze();
				await expectNoFindings(page, results);
			});
		}

		test(`${name} (${path}) čte zaškrtávátka na jednom řádku s popiskem`, async ({ page }) => {
			if (flags) await setMockFlags(page, flags);
			await openApp(page, path);
			await expect(ready(page, 'cs')).toBeVisible();
			expect(await choiceLabelLosses(page)).toEqual([]);
		});

		test(`${name} (${path}) ovládá widgety klávesnicí podle vzorů APG`, async ({ page }) => {
			if (flags) await setMockFlags(page, flags);
			await openApp(page, path);
			await expect(ready(page, 'cs')).toBeVisible();
			expect(await apgLosses(page)).toEqual([]);
		});

		test(`${name} (${path}) nemá anglický text bez lang (3.1.2)`, async ({ page }) => {
			if (flags) await setMockFlags(page, flags);
			await openApp(page, path);
			await expect(ready(page, 'cs')).toBeVisible();
			expect(await languageLosses(page)).toEqual([]);
		});

		/*
		 * 3.1.1 and 3.1.2 from the English side: the page says it is English,
		 * which a store sets as the app starts (app.html says `cs` until then),
		 * and shows no Czech that nothing marks as Czech.
		 */
		test(`${name} (${path}) v angličtině má jazyk stránky en a žádný český text bez lang (3.1.1, 3.1.2)`, async ({
			page
		}) => {
			await setPrefs(page, { locale: 'en' });
			await recordServedText(page);
			if (flags) await setMockFlags(page, flags);
			await openApp(page, path);
			await expect(ready(page, 'en')).toBeVisible();
			await expect(page.locator('html')).toHaveAttribute('lang', 'en');
			expect(await czechLosses(page)).toEqual([]);
		});

		test(`${name} (${path}) nezmění kontext změnou hodnoty prvku (3.2.2)`, async ({ page }) => {
			if (flags) await setMockFlags(page, flags);
			await openApp(page, path);
			await expect(ready(page, 'cs')).toBeVisible();
			expect(await contextChangeLosses(page)).toEqual([]);
		});

		test(`${name} (${path}) má živou oblast, skip-link a main landmark`, async ({ page }) => {
			if (flags) await setMockFlags(page, flags);
			await openApp(page, path);
			await expect(ready(page, 'cs')).toBeVisible();
			await expect(page.locator('a[href="#main-content"]')).toBeAttached();
			await expect(page.getByRole('link', { name: 'Přejít na klávesové zkratky' })).toBeAttached();
			await expect(page.locator('main#main-content')).toBeAttached();
			await expect(page.locator('#live-region[aria-live="polite"]')).toBeAttached();
		});
	}
});

/**
 * Waits for an alert that says something, up to 5 s, and returns either way:
 * a screen shows its failure in its own way, and not every way is an alert.
 */
async function waitForAlert(page: Page): Promise<void> {
	await page
		.waitForFunction(
			() => [...document.querySelectorAll('[role="alert"]')].some((el) => el.textContent?.trim()),
			undefined,
			{ timeout: 5000 }
		)
		.catch(() => undefined);
}

/*
 * The error states, which the screens above never show: every request for
 * data fails, once with an empty 500 and once as a network error, the two
 * shapes whose English text (#929: "API error 500: …", "Failed to fetch")
 * reached the screen. In English the same failures are judged the other way
 * round: with no detail from the backend the app words them itself, and none
 * of that may be Czech. The test waits for an alert to say something rather
 * than for a known element, and scans whatever is there once it has, or
 * after the wait if none comes.
 */
test.describe('Přístupnost – jazyk chybových stavů', () => {
	for (const { path, name, flags } of routes) {
		for (const dataFailure of ['bare', 'network'] as const) {
			test(`${name} (${path}) při selhání dat (${dataFailure}) nemá anglický text bez lang (3.1.2)`, async ({
				page
			}) => {
				await setMockFlags(page, { ...flags, dataFailure });
				await openApp(page, path);
				await waitForAlert(page);
				expect(await languageLosses(page)).toEqual([]);
			});

			test(`${name} (${path}) v angličtině při selhání dat (${dataFailure}) nemá český text bez lang (3.1.2)`, async ({
				page
			}) => {
				await setPrefs(page, { locale: 'en' });
				await recordServedText(page);
				await setMockFlags(page, { ...flags, dataFailure });
				await openApp(page, path);
				await waitForAlert(page);
				expect(await czechLosses(page)).toEqual([]);
			});
		}
	}
});

test.describe('Přístupnost – stránky po přihlášení OAuth', () => {
	for (const { file, query, name, englishName } of oauthPages) {
		test(`${name} (${file}) nemá a11y porušení`, async ({ page }) => {
			await page.route(`**/${file}*`, (route) => route.fulfill({ path: STATIC_DIR + file }));
			await page.goto(`/${file}${query}`);
			await expect(page.getByRole('heading', { name, exact: true })).toBeVisible();
			const results = await wcagScan(page).analyze();
			await expectNoFindings(page, results);
		});

		// WCAG 3.1.2, which axe cannot judge: the page is `lang="cs"`, so without
		// its own `lang` the English half is read with Czech pronunciation.
		test(`${name} (${file}) označí anglickou polovinu jako angličtinu`, async ({ page }) => {
			await page.route(`**/${file}*`, (route) => route.fulfill({ path: STATIC_DIR + file }));
			await page.goto(`/${file}${query}`);
			const heading = page.getByRole('heading', { name: englishName, exact: true });
			await expect(heading).toBeVisible();
			expect(await heading.evaluate((el) => el.closest('[lang]')?.getAttribute('lang'))).toBe('en');
		});
	}

	/*
	 * The failure page has words of its own for the reasons whose advice
	 * differs from signing in again (OAuth2CallbackController); any other code,
	 * Spring's included, keeps the general text. Each variant is scanned and
	 * its English checked for its `lang`, as the page above is, and the code
	 * itself is shown as text whatever it holds.
	 */
	const failureReasons = [
		{ reason: 'invalid_grant', says: 'toto okno a v aplikaci', englishSays: 'this window and' },
		{
			reason: 'missing_scope',
			says: 'nedostala při přihlášení přístup k vaší poště',
			englishSays: 'was not given access to your mail'
		},
		{
			reason: 'account_already_exists',
			says: 'Účet najdete v aplikaci VoxRox Mail',
			englishSays: 'You will find the account'
		},
		{
			reason: '<b>missing_scope</b>',
			says: 'toto okno a v aplikaci',
			englishSays: 'this window and'
		}
	];
	for (const { reason, says, englishSays } of failureReasons) {
		test(`auth-failed.html s důvodem ${reason} řekne, co dělat, v obou jazycích`, async ({
			page
		}) => {
			await page.route('**/auth-failed.html*', (route) =>
				route.fulfill({ path: STATIC_DIR + 'auth-failed.html' })
			);
			await page.goto(`/auth-failed.html?reason=${encodeURIComponent(reason)}`);
			await expect(page.getByText(says)).toBeVisible();
			const english = page.getByText(englishSays);
			await expect(english).toBeVisible();
			expect(await english.evaluate((el) => el.closest('[lang]')?.getAttribute('lang'))).toBe('en');
			await expect(page.locator('[data-reason]:visible')).toHaveCount(2);
			await expect(page.locator('#reason')).toContainText(reason);
			await expect(page.locator('#reason b')).toHaveCount(0);
			await expectNoFindings(page, await wcagScan(page).analyze());
		});
	}
});

/*
 * WCAG 3.3.2 (Level A), #1054: a field that must be filled says so, to the eye
 * and to a screen reader. The asterisk after the label is aria-hidden and the
 * control carries `required`, so a reader says "povinné" once, and a note at
 * the head of the form explains the asterisk. Optional fields carry neither.
 */
test.describe('Povinná pole jsou označená, viditelně i pro čtečku (3.3.2)', () => {
	const NOTE = 'Pole označená * jsou povinná.';
	const cases: ReadonlyArray<{
		name: string;
		path: string;
		flags?: MockFlags;
		open?: (page: Page) => Promise<void>;
		required: ReadonlyArray<{ id: string; name: string }>;
		optional: ReadonlyArray<{ id: string; name: string }>;
	}> = [
		{
			name: 'Kontaktujte nás',
			path: '/settings/feedback',
			required: [
				{ id: 'feedback-summary', name: 'Shrnutí jednou větou' },
				{ id: 'feedback-description', name: 'Popis' }
			],
			optional: []
		},
		{
			name: 'Nový účet',
			path: '/settings/accounts/new',
			required: [{ id: 'wizard-email', name: 'E-mail' }],
			optional: []
		},
		{
			name: 'Účet s vlastním serverem',
			path: '/settings/accounts/4',
			flags: { customAccount: true },
			required: [
				{ id: 'acc-email', name: 'E-mail' },
				{ id: 'acc-accountName', name: 'Název účtu' },
				{ id: 'acc-username', name: 'Uživatelské jméno' },
				{ id: 'acc-imap-host', name: 'Hostitel' },
				{ id: 'acc-imap-port', name: 'Port' },
				{ id: 'acc-smtp-host', name: 'Hostitel' },
				{ id: 'acc-smtp-port', name: 'Port' }
			],
			optional: [{ id: 'acc-displayName', name: 'Zobrazované jméno' }]
		},
		{
			name: 'Nový kontakt',
			path: '/contacts?create=1',
			required: [{ id: 'contact-email-0', name: 'Adresa 1' }],
			optional: [
				{ id: 'contact-name', name: 'Jméno' },
				{ id: 'contact-note', name: 'Poznámka' }
			]
		},
		{
			name: 'Štítky kontaktů',
			path: '/contacts',
			open: async (page) => {
				await page
					.getByRole('region', { name: 'Podokno kontaktů' })
					.getByRole('button', { name: 'Spravovat štítky' })
					.click();
				await expect(page.getByRole('dialog', { name: 'Štítky kontaktů' })).toBeVisible();
			},
			required: [{ id: 'contact-label-new', name: 'Název nového štítku' }],
			optional: []
		}
	];

	for (const { name, path, flags, open, required, optional } of cases) {
		test(`${name}: hvězdička, vysvětlivka a required u povinných polí`, async ({ page }) => {
			if (flags) await setMockFlags(page, flags);
			await openApp(page, path);
			await open?.(page);

			// Seen, and kept from a screen reader, which hears "povinné" on each field.
			await expect(page.getByText(NOTE, { exact: true })).toBeVisible();
			await expect(page.getByRole('paragraph').filter({ hasText: NOTE })).toHaveCount(0);

			// The asterisk stands right after the label, outside it, so the label's
			// text is the field's name and nothing else, for a screen reader and
			// for a lookup by label text alike.
			const mark = (id: string) => page.locator(`label[for="${id}"] + span[aria-hidden="true"]`);
			for (const field of required) {
				const control = page.locator(`#${field.id}`);
				await expect(control).toHaveAttribute('required', '');
				await expect(control).toHaveAccessibleName(field.name);
				await expect(page.locator(`label[for="${field.id}"]`)).toHaveText(field.name);
				await expect(mark(field.id)).toHaveText('*');
				await expect(mark(field.id)).toBeVisible();
			}
			for (const field of optional) {
				await expect(page.locator(`#${field.id}`)).not.toHaveAttribute('required');
				await expect(page.locator(`label[for="${field.id}"]`)).toHaveText(field.name);
				await expect(mark(field.id)).toHaveCount(0);
			}
		});
	}

	test('Kontaktujte nás: skupina kategorií má hvězdičku a každá volba required', async ({
		page
	}) => {
		await openApp(page, '/settings/feedback');
		const group = page.getByRole('group', { name: 'Čeho se zpráva týká' });
		await expect(group.locator('legend')).toHaveText('Čeho se zpráva týká*');
		const radios = group.getByRole('radio');
		await expect(radios).not.toHaveCount(0);
		for (const radio of await radios.all()) {
			await expect(radio).toHaveAttribute('required', '');
		}
	});
});

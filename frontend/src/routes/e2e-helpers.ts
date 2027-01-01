import AxeBuilder from '@axe-core/playwright';
import { expect, type ElementHandle, type Locator, type Page } from '@playwright/test';
import { CHECK_OPTIONS, FORCED_RULES, WCAG_TAGS } from './a11y-target.js';
import type {
	MessageBodyView,
	MessageGrouping,
	ReadingPane,
	ToastDismissal
} from '#lib/stores/uiLayout.js';
import type { TextSize } from '#lib/stores/textSize.js';
import type { ThemePreference } from '#lib/stores/theme.js';

/**
 * The layout renders `<main>` only after i18n has loaded, so waiting for it
 * is what keeps an assertion — or an axe scan — off the "…" placeholder.
 */
export async function waitForShell(page: Page): Promise<void> {
	await page.waitForSelector('main', { state: 'attached' });
}

/**
 * The root route ('/') redirects to the default mailbox once accounts load
 * (see routes/+page.svelte). That redirect mutates `page.url.pathname` and
 * fills the folders store asynchronously, both of which re-derive the command
 * list (lib/stores/commands.ts). Interacting with order-sensitive UI — e.g.
 * moving the command-palette selection with ArrowDown — before the redirect
 * settles lets the late re-derive run the palette's reset effect and snap the
 * active item back to the first command. `waitForShell` only guarantees the
 * shell is mounted (accounts ready), not that the redirect has landed, so wait
 * for the mailbox URL before dispatching such interactions.
 *
 * And for the mailbox's heading after it. A start on `/` opens its folder while
 * the boot screen is still up (lib/mail/startFolder.ts), so the URL can be the
 * mailbox's a moment before the shell that shows it exists.
 */
export async function waitForRootRedirect(page: Page): Promise<void> {
	await page.waitForURL('**/mail/**');
	await page.locator('main#main-content[aria-label] h1').waitFor();
}

/**
 * Wait until `target` is the document's active element.
 *
 * Preferred over `toBeFocused()` anywhere the message body is in play: that
 * matcher additionally requires `document.hasFocus()`, which headless Chromium
 * reports false on the outer document while the programmatically focused
 * sandbox `<iframe>` holds focus (flaky in CI). Comparing `activeElement` has
 * no such dependency.
 *
 * What makes it a helper rather than a workaround is the waiting half. Opening
 * a message parks focus in the body frame a frame later — MessageContent defers
 * it so the move lands after SvelteKit's own post-navigation focus reset — so a
 * visible frame says nothing about focus having arrived. A test that takes
 * focus away inside that gap has it stolen back, and because the frame forwards
 * keystrokes to the parent (lib/mail/mailFrame.ts) the key still lands: the test
 * passes while covering something other than what it claims (#284, #293). Wait
 * for focus to settle, then assert who holds it before sending a key — both
 * halves are this one call.
 */
export async function waitForFocus(target: Locator): Promise<void> {
	await expect.poll(() => target.evaluate((el) => el === document.activeElement)).toBe(true);
}

/**
 * The name the browser itself gives the focused element, which is what a screen
 * reader says as focus arrives. Playwright works names out on its own, and gives
 * a paragraph none, where Chromium names a focusable one by its text.
 */
export async function nameOfFocus(page: Page): Promise<string> {
	const cdp = await page.context().newCDPSession(page);
	try {
		const { result } = await cdp.send('Runtime.evaluate', {
			expression: 'document.activeElement'
		});
		const { nodes } = await cdp.send('Accessibility.getPartialAXTree', {
			objectId: result.objectId,
			fetchRelatives: false
		});
		return String(nodes[0]?.name?.value ?? '');
	} finally {
		await cdp.detach();
	}
}

/**
 * What a screen reader reads of an element in browse mode: the texts inside it
 * joined as they are, without the spaces the browser puts between boxes when it
 * works out a name. Hidden text placed beside visible text ran into it there
 * ("Inbox3 unread"), while `toHaveAccessibleName` saw the space.
 */
export async function browseTextOf(target: Locator): Promise<string> {
	const page = target.page();
	await target.evaluate((el) => el.setAttribute('data-browse-text', ''));
	const cdp = await page.context().newCDPSession(page);
	try {
		const { result } = await cdp.send('Runtime.evaluate', {
			expression: 'document.querySelector("[data-browse-text]")'
		});
		const { node } = await cdp.send('DOM.describeNode', { objectId: result.objectId });
		const { nodes } = await cdp.send('Accessibility.getFullAXTree');
		const byId = new Map(nodes.map((entry) => [entry.nodeId, entry]));
		const read = (entry: (typeof nodes)[number] | undefined): string => {
			if (!entry) return '';
			if (entry.role?.value === 'StaticText') return String(entry.name?.value ?? '');
			return (entry.childIds ?? []).map((id) => read(byId.get(id))).join('');
		};
		return read(nodes.find((entry) => entry.backendDOMNodeId === node.backendNodeId));
	} finally {
		await cdp.detach();
		await target.evaluate((el) => el.removeAttribute('data-browse-text'));
	}
}

/**
 * Waits for `text` in the polite live region and asserts it is there once: a
 * second copy is read a second time. The count is read once, as soon as the
 * first copy shows, not retried — the region drops each message 1.5 s after
 * it arrives, and a copy pushed in the same tick leaves in the same instant,
 * so a retrying `toHaveCount(1)` could pass in the gap between the removals.
 */
export async function expectAnnouncedOnce(page: Page, text: string): Promise<void> {
	const copies = page.locator('#live-region').getByText(text, { exact: true });
	await expect(copies.first()).toBeAttached();
	expect(await copies.count(), `"${text}" in the live region`).toBe(1);
}

/** What `sampleFocusEveryFrame` keeps on the page. */
interface FocusSampleWindow {
	__focusSamples?: {
		within: string | null;
		outside: string[];
		rows: string[];
		enter(element: Element | null): void;
	};
}

/**
 * Samples where focus is once per animation frame and keeps every sample in
 * which it was outside the element `watchFocusWithin` names, and the row of
 * every element focus enters inside it. A focused element that unmounts sends
 * no event: focus falls to `<body>` in silence and comes back with the next
 * restore, and a screen reader that is told of the gap reads the document,
 * the main region and the grid again before the row (#1104). Only sampling
 * sees that. A detour through another row is heard too, as that row. An init
 * script, so call it before `openApp`.
 */
export async function sampleFocusEveryFrame(page: Page): Promise<void> {
	await page.addInitScript(() => {
		const samples: NonNullable<FocusSampleWindow['__focusSamples']> = {
			within: null,
			outside: [],
			rows: [],
			enter(element) {
				const scope = samples.within ? document.querySelector(samples.within) : null;
				const row = element?.closest('[role="row"]');
				if (!scope || !row || !scope.contains(row)) return;
				const kind = row.getAttribute('data-row-kind');
				const name = `${kind ? `${kind} ` : ''}${row.getAttribute('data-stable-id') ?? '?'}`;
				if (samples.rows.at(-1) !== name) samples.rows.push(name);
			}
		};
		(window as FocusSampleWindow).__focusSamples = samples;
		const sample = (): void => {
			if (samples.within) {
				const active = document.activeElement;
				const scope = document.querySelector(samples.within);
				if (!scope || !active || !scope.contains(active)) {
					const role = active?.getAttribute('role');
					const where = `${active?.tagName ?? 'nothing'}${role ? `[role=${role}]` : ''}`;
					samples.outside.push(scope ? where : `${where} (the list is gone)`);
				}
			}
			requestAnimationFrame(sample);
		};
		requestAnimationFrame(sample);
		document.addEventListener('focusin', (event) => samples.enter(event.target as Element), true);
	});
}

/** Starts watching focus against `selector`, from the row it is in now. */
export async function watchFocusWithin(page: Page, selector: string): Promise<void> {
	await page.evaluate((within) => {
		const samples = (window as FocusSampleWindow).__focusSamples;
		if (!samples) throw new Error('sampleFocusEveryFrame was not installed before openApp');
		samples.within = within;
		samples.outside = [];
		samples.rows = [];
		samples.enter(document.activeElement);
	}, selector);
}

/** Where focus was in each frame it spent outside since `watchFocusWithin`. */
export async function framesFocusWasOutside(page: Page): Promise<string[]> {
	return page.evaluate(() => [...((window as FocusSampleWindow).__focusSamples?.outside ?? [])]);
}

/** What `holdNextFetch` keeps on the page. */
interface HeldFetchWindow {
	__heldFetches?: { started: boolean; release: () => void }[];
}

/**
 * Holds the next `fetch` whose URL contains `pathPart` until `release`, and
 * lets every other one through. For a test that acts inside a round trip, such
 * as a list showing its rows from before an action until the reload after it
 * lands: a delay only hopes to land in that window, a hold is in it. Patches
 * `window.fetch`, which is what the app calls and `page.route` does not see
 * under MSW.
 */
export async function holdNextFetch(
	page: Page,
	pathPart: string
): Promise<{ started(): Promise<void>; release(): Promise<void> }> {
	const index = await page.evaluate((part) => {
		const original = window.fetch;
		let release = (): void => {};
		const gate = new Promise<void>((resolve) => (release = resolve));
		const held = { started: false, release: () => release() };
		const all = ((window as HeldFetchWindow).__heldFetches ??= []);
		all.push(held);
		window.fetch = async (...args) => {
			const url = String(args[0] instanceof Request ? args[0].url : args[0]);
			if (!url.includes(part)) return original(...args);
			window.fetch = original;
			held.started = true;
			await gate;
			return original(...args);
		};
		return all.length - 1;
	}, pathPart);
	return {
		started: async () => {
			await page.waitForFunction(
				(at) => (window as HeldFetchWindow).__heldFetches?.[at].started === true,
				index
			);
		},
		release: async () => {
			await page.evaluate((at) => (window as HeldFetchWindow).__heldFetches?.[at].release(), index);
		}
	};
}

/** Counts the `fetch` calls whose URL contains `pathPart` from now on. */
export async function countFetches(page: Page, pathPart: string): Promise<() => Promise<number>> {
	await page.evaluate((part) => {
		const original = window.fetch;
		(window as { __fetchCount?: number }).__fetchCount = 0;
		window.fetch = (...args) => {
			const url = String(args[0] instanceof Request ? args[0].url : args[0]);
			if (url.includes(part)) {
				(window as { __fetchCount?: number }).__fetchCount! += 1;
			}
			return original(...args);
		};
	}, pathPart);
	return () => page.evaluate(() => (window as { __fetchCount?: number }).__fetchCount ?? 0);
}

/**
 * Fails every `fetch` whose URL contains `pathPart` as a network error, until the
 * returned function is called.
 */
export async function failFetches(page: Page, pathPart: string): Promise<() => Promise<void>> {
	await page.evaluate((part) => {
		const original = window.fetch;
		(window as { __healFetch?: () => void }).__healFetch = () => (window.fetch = original);
		window.fetch = (...args) => {
			const url = String(args[0] instanceof Request ? args[0].url : args[0]);
			return url.includes(part)
				? Promise.reject(new TypeError('Failed to fetch'))
				: original(...args);
		};
	}, pathPart);
	return () => page.evaluate(() => (window as { __healFetch?: () => void }).__healFetch?.());
}

/**
 * Has the next response from a listing endpoint whose URL contains `pathPart`
 * lead with two new messages, `new-1` and `new-2`, as a sync that brought new
 * mail answers. The mock adds no mail of its own on `sync_completed`.
 */
export async function newMailOnTopOfNextListing(page: Page, pathPart: string): Promise<void> {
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
							folderMessageIds: [`new-${n}`],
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

/** Reports a finished sync of the folder, as the backend's event stream does. */
export async function pushSyncCompleted(page: Page, folderName: string): Promise<void> {
	await page.waitForFunction(() => window.__MAIL_MSW__?.syncStreamConnected() === true);
	await page.evaluate(
		(name) =>
			window.__MAIL_MSW__?.pushSyncCompleted({
				accountId: 1,
				folderName: name,
				newMessagesCount: 1
			}),
		folderName
	);
}

/**
 * The rows focus was in since `watchFocusWithin`, in order and starting with
 * the one it was in then; a row entered again straight after itself counts
 * once, so focus put back on its own row adds nothing. Each is named by
 * `data-row-kind` where the grid sets it, then `data-stable-id`.
 */
export async function rowsFocusEntered(page: Page): Promise<string[]> {
	return page.evaluate(() => [...((window as FocusSampleWindow).__focusSamples?.rows ?? [])]);
}

/**
 * Go to `path` and wait for the shell — what all but two navigations in the
 * suite do, and what the two exceptions deliberately do not: the boot specs
 * navigate to observe the pre-shell loading state, so they still call
 * `page.goto` themselves and the difference now reads as intent rather than
 * as an omission.
 *
 * Worth a helper because forgetting the wait does not fail: the assertion that
 * follows races the mount and passes on a fast machine, then flakes in CI.
 */
export async function openApp(page: Page, path: string): Promise<void> {
	await page.goto(path);
	await waitForShell(page);
}

/**
 * Persisted app preferences, seeded before the app boots.
 *
 * The value types come from the stores themselves rather than being restated
 * here, so a preference that gains or loses a value breaks the tests that set
 * it at compile time instead of silently falling back to the default.
 */
export interface AppPrefs {
	locale?: 'cs' | 'en';
	readingPane?: ReadingPane;
	messageGrouping?: MessageGrouping;
	messageBodyView?: MessageBodyView;
	theme?: ThemePreference;
	textSize?: TextSize;
	toastDismissal?: ToastDismissal;
	activeAccountId?: number;
}

/**
 * Switches the e2e build's mock backend reads (`src/test-fixtures/msw`, plus
 * the sidecar and boot stores). Named exhaustively on purpose: a mistyped flag
 * is invisible at runtime — the mock simply stays on its default and the test
 * goes on to assert the unswitched behaviour, passing for the wrong reason.
 */
export interface MockFlags {
	/** Master switch some fixtures gate on. */
	e2e?: boolean;
	bootSlowMs?: number;
	bootVerySlowMs?: number;
	bootTimeoutMs?: number;
	connectionTestAuthFailure?: boolean;
	contactsBrokenRow?: boolean;
	contactsLegacyShape?: boolean;
	folderAuthFailure?: boolean;
	/** Fails every request for data, with an empty 500 (`bare`) or as a network error. */
	dataFailure?: 'bare' | 'network';
	inboxThreadMember?: boolean;
	trashThreadMember?: boolean;
	mailPageSize?: number;
	/** Cuts the folder listing at this many messages, as the backend does past its local window. */
	mailListingDepth?: number;
	noAccounts?: boolean;
	/** Adds a Gmail account a Google sign-in owns (`oauth.user@gmail.com`). */
	oauthAccount?: boolean;
	/** Adds that Gmail account, id 3, flagged for a new sign-in with its standing error. */
	oauthAccountRequiresReauth?: boolean;
	/** Adds a password account on hand-typed servers, id 4, with no provider. */
	customAccount?: boolean;
	/** Adds a password account on the Seznam provider, id 5 (`jana@seznam.cz`). */
	seznamAccount?: boolean;
	/** Adds `draft-encrypted` to Drafts: an S/MIME draft whose body the content endpoint withholds. */
	withheldDraft?: boolean;
	/** Adds `incomplete-message` to the Inbox and `draft-incomplete` to Drafts: a part of each is missing. */
	incompleteBody?: boolean;
	readinessDelayMs?: number;
	readinessFailures?: number;
	sessionDelayMs?: number;
	/** `exit:<code>` fails once the way a backend exiting with that code does. */
	sidecarFailure?: 'once' | 'always' | `exit:${number}`;
}

/** Booleans go in as the '1' the readers check for; everything else as-is. */
function serialize(value: string | number | boolean): string {
	return typeof value === 'boolean' ? '1' : String(value);
}

async function seed(page: Page, entries: [string, string][]): Promise<void> {
	// addInitScript serializes the callback, so the values travel as an
	// argument rather than being closed over. Its Disposable return is dropped
	// on purpose — these seeds live for the whole test.
	await page.addInitScript((pairs: [string, string][]) => {
		for (const [key, value] of pairs) window.localStorage.setItem(key, value);
	}, entries);
}

/**
 * Seeds preferences before the app boots. Call it in `test.beforeEach` (or at
 * the top of a single test) — after `page.goto` it is too late.
 *
 * `locale: 'cs'` is what almost every spec wants, because the assertions are
 * against the Czech UI; it is still written out at each call site rather than
 * defaulted here, so a spec that reads in Czech says so.
 */
export function setPrefs(page: Page, prefs: AppPrefs): Promise<void> {
	const entries = Object.entries(prefs)
		.filter(([, value]) => value !== undefined)
		.map(([key, value]) => [`mail.${key}`, serialize(value)] as [string, string]);
	return seed(page, entries);
}

/** The mock-backend counterpart of `setPrefs`, under the `mail.e2e.` prefix. */
export function setMockFlags(page: Page, flags: MockFlags): Promise<void> {
	const entries = Object.entries(flags)
		.filter(([, value]) => value !== undefined && value !== false)
		.map(
			([key, value]) =>
				[key === 'e2e' ? 'mail.e2e' : `mail.e2e.${key}`, serialize(value)] as [string, string]
		);
	return seed(page, entries);
}

/**
 * Every read-state write the app sends from now on, as `stableId=value`, in
 * the order the requests went out. The array fills as the page runs.
 */
export function recordSeenWrites(page: Page): string[] {
	const writes: string[] = [];
	page.on('request', (request) => {
		const match = /\/api\/v1\/messages\/([^/]+)\/flags\?type=seen&value=(true|false)$/.exec(
			request.url()
		);
		if (request.method() === 'PATCH' && match) writes.push(`${match[1]}=${match[2]}`);
	});
	return writes;
}

/** The UI language a spec runs the app in. */
export type Locale = NonNullable<AppPrefs['locale']>;

/*
 * The lists, by their accessible names. Czech unless asked otherwise: the
 * suite runs under `mail.locale = 'cs'` and asserts against the real UI text,
 * and making the selectors locale-agnostic is a separate task (see the policy
 * note in docs/translation-whitelist.txt). The English names serve the a11y
 * suite, which walks its screens in English as well. One place per list is
 * the point — a renamed grid used to mean a sweep across two dozen spec files.
 */

/** The flat message list (MessageList). */
export const messageGrid = (page: Page, locale: Locale = 'cs'): Locator =>
	page.getByRole('grid', { name: locale === 'cs' ? 'Seznam zpráv' : 'Message list' });

/** The conversation treegrid (ConversationList), in grouped mode. */
export const conversationGrid = (page: Page, locale: Locale = 'cs'): Locator =>
	page.getByRole('treegrid', {
		name: locale === 'cs' ? 'Seznam konverzací' : 'Conversation list'
	});

/** The search results grid (SearchResultsGrid). */
export const searchResultsGrid = (page: Page, locale: Locale = 'cs'): Locator =>
	page.getByRole('grid', { name: locale === 'cs' ? 'Výsledky' : 'Results' });

/** The contact list (ContactList) — a native table carrying grid roles. */
export const contactGrid = (page: Page, locale: Locale = 'cs'): Locator =>
	page.getByRole('grid', { name: locale === 'cs' ? 'Seznam kontaktů' : 'Contacts list' });

/**
 * The message-body iframe (MessageContent), by its accessible title — never by
 * tag: the page can hold a second frame (the CSP probe in shortcuts builds one),
 * and a bare `iframe` locator turns that into a strict-mode failure in tests
 * that have nothing to do with it.
 */
export const bodyFrame = (page: Page, locale: Locale = 'cs'): Locator =>
	page.getByTitle(locale === 'cs' ? 'Obsah zprávy' : 'Message content');

/**
 * The data rows under `root`, in render order — never the sr-only header row,
 * which carries no `data-stable-id`. `root` is usually one of the grids above;
 * passing the page counts every row on screen, which is what a couple of specs
 * want when they assert a page size.
 */
export const rowsOf = (root: Page | Locator): Locator =>
	root.locator('[role="row"][data-stable-id]');

/**
 * An axe run configured for the conformance target in a11y-target.ts. Every
 * scan in the repository goes through here, and `a11y-target.test.ts` fails a
 * spec that builds its own — a scan pinned to a narrower tag list is invisible
 * in a green suite, which is how one of them sat on the 2.0 baseline after the
 * rest moved to 2.2.
 *
 * Returns the builder rather than the results so a caller can still narrow the
 * context (`.include('[role="dialog"]')`) before calling `.analyze()`, which
 * first waits for running animations to end (`waitForAnimations`). Judge what
 * it returns with `expectNoFindings`.
 *
 * Order matters: `options()` replaces the whole options object, so it has to
 * come before `withTags()`, which writes `runOnly` into it.
 */
export const wcagScan = (page: Page): AxeBuilder =>
	new SettledAxeBuilder(page).options(scanOptions()).withTags(WCAG_TAGS);

class SettledAxeBuilder extends AxeBuilder {
	constructor(private readonly target: Page) {
		super({ page: target });
	}

	override async analyze(): Promise<AxeResults> {
		await waitForAnimations(this.target);
		return super.analyze();
	}
}

type AxeResults = Awaited<ReturnType<AxeBuilder['analyze']>>;
type AxeNode = AxeResults['incomplete'][number]['nodes'][number];

/**
 * Fails on what axe found, and on what it could not decide unless that has
 * been judged against the criterion and passes.
 *
 * axe files a result it cannot settle under `incomplete`, and a scan that reads
 * only `violations` passes it. That is not a corner case here: a label on a
 * paragraph, which the browser dropped so a screen reader heard a bare
 * "Vlastní", came back as an incomplete `aria-prohibited-attr` and every scan
 * stayed green (#680). So an incomplete fails the test until a case in
 * `REVIEWED_INCOMPLETE` covers it, and a case says why the criterion is met,
 * narrowly enough that a different element with the same rule still fails.
 *
 * It does not make axe see more than it does. The 16px contact checkbox inside
 * a clickable row failed 2.5.8 without axe reporting it at all, the row not
 * being focusable, so that one is held by its own geometry test (#681).
 */
export async function expectNoFindings(page: Page, results: AxeResults): Promise<void> {
	expect(results.violations).toEqual([]);
	const undecided: string[] = [];
	for (const rule of results.incomplete) {
		for (const node of rule.nodes) {
			const covered = await Promise.all(
				REVIEWED_INCOMPLETE.filter((judged) => judged.rule === rule.id).map((judged) =>
					judged.covers(page, node)
				)
			);
			if (!covered.includes(true)) {
				undecided.push(`${rule.id} ${node.target.join(' ')}: ${node.failureSummary ?? ''}`);
			}
		}
	}
	expect(undecided).toEqual([]);
}

/**
 * Whether the text of the element at `selector` meets WCAG 1.4.3 over its own
 * background, for the case axe gives up on. Runs in the page through
 * `page.evaluate`, so it refers to nothing outside itself.
 *
 * Strict where it cannot see: a background image, an opacity below 1 or a
 * foreign element between the text and the first opaque background (sampled
 * at nine points across the element) all make it answer false, and the result
 * then stays undecided and fails the scan.
 */
function meetsContrastOverOwnBackground(selector: unknown): boolean {
	type Rgba = [number, number, number, number];
	const el = typeof selector === 'string' ? document.querySelector(selector) : null;
	if (!el) return false;

	// Any CSS colour, oklch() included, resolved by painting one pixel.
	const canvas = document.createElement('canvas');
	canvas.width = 1;
	canvas.height = 1;
	const ctx = canvas.getContext('2d', { willReadFrequently: true });
	if (!ctx) return false;
	const rgba = (css: string): Rgba => {
		ctx.clearRect(0, 0, 1, 1);
		ctx.fillStyle = css;
		ctx.fillRect(0, 0, 1, 1);
		const [r, g, b, a] = ctx.getImageData(0, 0, 1, 1).data;
		return [r, g, b, a / 255];
	};
	const over = (top: Rgba, bottom: Rgba): Rgba => [
		top[0] * top[3] + bottom[0] * (1 - top[3]),
		top[1] * top[3] + bottom[1] * (1 - top[3]),
		top[2] * top[3] + bottom[2] * (1 - top[3]),
		1
	];

	const layers: Rgba[] = [];
	let opaque: Element | null = null;
	for (let node: Element | null = el; node; node = node.parentElement) {
		const style = getComputedStyle(node);
		if (style.backgroundImage !== 'none' || Number(style.opacity) < 1) return false;
		const colour = rgba(style.backgroundColor);
		if (colour[3] > 0) layers.push(colour);
		if (colour[3] === 1) {
			opaque = node;
			break;
		}
	}
	if (!opaque) return false;

	const box = el.getBoundingClientRect();
	for (const fx of [0.05, 0.5, 0.95]) {
		for (const fy of [0.25, 0.5, 0.75]) {
			const stack = document.elementsFromPoint(
				box.left + box.width * fx,
				box.top + box.height * fy
			);
			const at = stack.indexOf(el);
			if (at < 0) return false;
			for (const below of stack.slice(at + 1)) {
				if (!below.contains(el)) return false;
				if (below === opaque) break;
			}
		}
	}

	let background = layers[layers.length - 1];
	for (let i = layers.length - 2; i >= 0; i--) background = over(layers[i], background);
	const style = getComputedStyle(el);
	const text = over(rgba(style.color), background);
	const luminance = ([r, g, b]: Rgba) => {
		const [lr, lg, lb] = [r, g, b].map((channel) => {
			const c = channel / 255;
			return c <= 0.04045 ? c / 12.92 : ((c + 0.055) / 1.055) ** 2.4;
		});
		return 0.2126 * lr + 0.7152 * lg + 0.0722 * lb;
	};
	const [light, dark] = [luminance(text), luminance(background)].sort((a, b) => b - a);
	const ratio = (light + 0.05) / (dark + 0.05);
	const size = parseFloat(style.fontSize);
	const large = size >= 24 || (Number(style.fontWeight) >= 700 && size >= 18.66);
	return ratio >= (large ? 3 : 4.5);
}

/**
 * Whether the element at `selector` lies wholly outside the visible box of its
 * nearest vertically scrolling ancestor: scrolled away, not shown. Runs in the
 * page through `page.evaluate`, so it refers to nothing outside itself.
 *
 * Strict the same way: an element still partly inside that box, or with no
 * scrolling ancestor at all, answers false and stays undecided.
 */
function scrolledOutOfItsScrollArea(selector: unknown): boolean {
	const el = typeof selector === 'string' ? document.querySelector(selector) : null;
	if (!el) return false;
	const box = el.getBoundingClientRect();
	for (let node = el.parentElement; node; node = node.parentElement) {
		const { overflowY } = getComputedStyle(node);
		if (overflowY !== 'auto' && overflowY !== 'scroll') continue;
		const view = node.getBoundingClientRect();
		return box.bottom <= view.top || box.top >= view.bottom;
	}
	return false;
}

/** The axe check data of a node, by check: what `messageKey` it carries. */
const messageKeys = (node: AxeNode): string[] =>
	[...node.any, ...node.all, ...node.none].flatMap((check) => {
		const data = check.data as { messageKey?: unknown } | null | undefined;
		return typeof data?.messageKey === 'string' ? [data.messageKey] : [];
	});

const REVIEWED_INCOMPLETE: ReadonlyArray<{
	rule: string;
	/** Why the criterion is met. */
	reason: string;
	covers: (page: Page, node: AxeNode) => Promise<boolean>;
}> = [
	{
		rule: 'color-contrast',
		reason:
			'The element holds a lone symbol, not text: the ▾ of a select, the ★ of a badge, both ' +
			'aria-hidden beside text that says the same. 1.4.3 is about text.',
		covers: async (_page, node) => messageKeys(node).includes('nonBmp')
	},
	{
		rule: 'color-contrast',
		reason:
			'axe could not settle the background because the element overlaps others (a dialog ' +
			'over the page). Decided in the page instead: at points across the element, everything ' +
			'between it and the first opaque background must be its own ancestors, and the ratio ' +
			'against those backgrounds must meet 1.4.3.',
		covers: (page, node) =>
			messageKeys(node).includes('elmPartiallyObscuring')
				? page.evaluate(meetsContrastOverOwnBackground, node.target[0])
				: Promise.resolve(false)
	},
	{
		rule: 'color-contrast',
		reason:
			'The text is scrolled out of the scroll area it sits in, so it is not on screen and ' +
			'there is no contrast to judge: axe counts only overflow: hidden as clipping, and found ' +
			"whatever lies under that spot instead, the command palette's overlay for its results " +
			'once the dialog itself could scroll. Decided in the page instead: the element must lie ' +
			'wholly outside the visible box of its nearest scrolling ancestor.',
		covers: (page, node) =>
			messageKeys(node).includes('elmPartiallyObscured')
				? page.evaluate(scrolledOutOfItsScrollArea, node.target[0])
				: Promise.resolve(false)
	},
	{
		rule: 'label-content-name-mismatch',
		reason:
			'The visible label holds no letter or digit (the × of a toast), and 2.5.3 concerns ' +
			'labels made of text; there is no visible word for the spoken name to contain.',
		covers: (page, node) =>
			page.evaluate((selector) => {
				const el = typeof selector === 'string' ? document.querySelector(selector) : null;
				if (!el) return false;
				const walker = document.createTreeWalker(el, NodeFilter.SHOW_TEXT);
				let visible = '';
				for (let text = walker.nextNode(); text; text = walker.nextNode()) {
					const box = text.parentElement?.getBoundingClientRect();
					// sr-only text is clipped to a 1px box: spoken, not seen.
					if (box && box.width > 1 && box.height > 1) visible += text.textContent ?? '';
				}
				return visible.trim() !== '' && !/[\p{L}\p{N}]/u.test(visible);
			}, node.target[0])
	},
	{
		rule: 'target-size',
		reason:
			'Decided by geometry in the page, per element (WCAG 2.5.8). A grid cell is a focus ' +
			'position of the roving tabindex, not a pointer target: a click on it reaches the row. ' +
			'A checkbox inside a label has the label as its target, which axe does not merge; it ' +
			'passes at 24 × 24. A link inside a data row passes as Equivalent: a click on the row ' +
			'background opens what the link opens (rowActivation.ts), and the row is at least 24px tall.',
		covers: (page, node) =>
			page.evaluate((selector) => {
				const el = typeof selector === 'string' ? document.querySelector(selector) : null;
				if (!el) return false;
				if (el.matches('[role="gridcell"], [role="rowheader"]')) return true;
				const label = el.matches('input') ? el.closest('label') : null;
				if (label) {
					const box = label.getBoundingClientRect();
					return box.width >= 24 && box.height >= 24;
				}
				const row = el.matches('a[href]') ? el.closest('[role="row"], tr') : null;
				return row !== null && row.getBoundingClientRect().height >= 24;
			}, node.target[0])
	}
];

/**
 * A fresh object per scan, since `withTags()` writes into it. axe reads
 * `checks` from the run options (`getCheckOption` in axe-core) though its
 * `RunOptions` type leaves the key out, and a returned object, unlike a
 * literal at the call, is not refused for the extra key.
 */
const scanOptions = () => ({ rules: FORCED_RULES, checks: CHECK_OPTIONS });

/**
 * Text that the WCAG 1.4.12 text spacing pushes out of its box: line height
 * 1.5, letter spacing 0.12em, word spacing 0.16em and 2em after a paragraph,
 * the values the criterion says a page must take without losing content.
 *
 * Applies them for one measurement and takes them off again, and reports each
 * element holding text of its own that overflows with them and did not
 * without, whether its box clips the text or lets it run over its
 * neighbours. Left out on purpose: a box that cuts its text with an ellipsis,
 * which the list columns do at any spacing and whose full text the opened
 * item shows, and the 1px boxes of screen-reader-only text, which are clipped
 * by design.
 */
export function textSpacingLosses(page: Page): Promise<string[]> {
	return page.evaluate(() => {
		const overflowing = () => {
			const found = new Map<Element, string>();
			for (const el of document.querySelectorAll('body *')) {
				if (!(el instanceof HTMLElement) || !el.offsetParent) continue;
				const box = el.getBoundingClientRect();
				if (box.width <= 1 || box.height <= 1) continue;
				const ownText = [...el.childNodes].some(
					(node) => node.nodeType === Node.TEXT_NODE && (node.textContent ?? '').trim()
				);
				if (!ownText) continue;
				const style = getComputedStyle(el);
				if (style.textOverflow === 'ellipsis') continue;
				const down = el.scrollHeight > el.clientHeight + 1;
				const across = el.scrollWidth > el.clientWidth + 1;
				if (!down && !across) continue;
				const clips = /hidden|clip/.test(down ? style.overflowY : style.overflowX);
				const text = (el.textContent ?? '').replace(/\s+/g, ' ').trim().slice(0, 60);
				found.set(el, `${clips ? 'cut off' : 'runs over'} ${down ? 'below' : 'beside'}: "${text}"`);
			}
			return found;
		};

		const before = overflowing();
		const spacing = document.createElement('style');
		spacing.textContent =
			'*, *::before, *::after { line-height: 1.5 !important; letter-spacing: 0.12em !important;' +
			' word-spacing: 0.16em !important; } p { margin-bottom: 2em !important; }';
		document.head.append(spacing);
		const after = overflowing();
		spacing.remove();
		return [...after].filter(([el]) => !before.has(el)).map(([, line]) => line);
	});
}

/**
 * Wait for every finite animation and CSS transition on the page to end.
 *
 * axe reads colours as computed at the moment it looks, and a control that has
 * just changed state is still on its way between two palettes: Send in compose
 * turns from the muted disabled look to the primary one over `transition-all`,
 * and a scan on a loaded machine once read both its colours about 83% of the
 * way there, at 3.43:1. That is a colour the user sees only in passing, so the
 * scan waits for the end state. Infinite animations (a spinner) are left out:
 * they never finish.
 */
async function waitForAnimations(page: Page): Promise<void> {
	await page.evaluate(() =>
		Promise.all(
			document
				.getAnimations()
				.filter((animation) => animation.effect?.getComputedTiming().endTime !== Infinity)
				.map((animation) => animation.finished.catch(() => undefined))
		)
	);
}

/**
 * Contrast of the outline `target` draws inside its own edge against what it
 * lies on: the element's background over every ancestor's, since a
 * translucent tint, such as Delete's red in a menu, only has a colour once it
 * lies over something. Colours are painted onto a 1x1 canvas, which is how
 * the `oklch()` that Tailwind 4 computes becomes channels to measure.
 */
export function insetOutlineContrast(target: Locator): Promise<number> {
	return target.evaluate((el) => {
		const canvas = document.createElement('canvas');
		canvas.width = canvas.height = 1;
		const context = canvas.getContext('2d', { willReadFrequently: true });
		if (!context) throw new Error('No 2D canvas to paint colours on.');
		const paint = (color: string) => {
			context.fillStyle = color;
			context.fillRect(0, 0, 1, 1);
		};
		const luminance = () => {
			const [r, g, b] = [...context.getImageData(0, 0, 1, 1).data.slice(0, 3)].map((value) => {
				const s = value / 255;
				return s <= 0.04045 ? s / 12.92 : ((s + 0.055) / 1.055) ** 2.4;
			});
			return 0.2126 * r + 0.7152 * g + 0.0722 * b;
		};
		const layers: Element[] = [];
		for (let node: Element | null = el; node; node = node.parentElement) layers.unshift(node);
		// The browser's own canvas, under a root that paints nothing.
		paint('#fff');
		for (const layer of layers) paint(getComputedStyle(layer).backgroundColor);
		const fill = luminance();
		paint(getComputedStyle(el).outlineColor);
		const ring = luminance();
		return (Math.max(ring, fill) + 0.05) / (Math.min(ring, fill) + 0.05);
	});
}

/**
 * Tab stops whose focus indicator cannot be seen (WCAG 2.4.7), or does not
 * reach 3:1 against what was there before it (1.4.11).
 *
 * Walks the page with Tab until a stop comes round again, and photographs
 * each stop's box, 4px wider for a ring drawn outside it, once with focus and
 * once with focus taken away. A stop fails when no pixel changes, or when no
 * pixel changes by 3:1 or more in relative luminance. How large the indicator
 * is goes unjudged; that is 2.4.13, at AAA. A control hidden inside a visible
 * box, such as an sr-only file input in its label, is measured on the
 * smallest box around it wider and taller than 2px, which is where its
 * indicator has to be. Transitions are switched off for the walk, so each
 * photograph shows a finished state.
 */
export async function focusIndicatorLosses(page: Page): Promise<string[]> {
	const still = await page.addStyleTag({
		content: '*, *::before, *::after { transition: none !important; animation: none !important; }'
	});
	await page.evaluate(() => {
		(document.activeElement as HTMLElement | null)?.blur();
		(window as unknown as { focusWalk: Set<Element> }).focusWalk = new Set();
	});
	const viewport = page.viewportSize() ?? { width: 1280, height: 720 };
	const losses: string[] = [];
	for (let press = 0; press < 200; press++) {
		await page.keyboard.press('Tab');
		const stop = await page.evaluate(() => {
			const walk = (window as unknown as { focusWalk: Set<Element> }).focusWalk;
			const el = document.activeElement as HTMLElement | null;
			if (!el || el === document.body) return { kind: 'outside' as const };
			if (walk.has(el)) return { kind: el === [...walk].at(-1) ? 'same' : 'done' } as const;
			walk.add(el);
			let box: Element = el;
			while (box.parentElement) {
				const rect = box.getBoundingClientRect();
				if (rect.width > 2 && rect.height > 2) break;
				box = box.parentElement;
			}
			const { x, y, width, height } = box.getBoundingClientRect();
			const name =
				el.getAttribute('aria-label') ??
				(el as HTMLInputElement).labels?.[0]?.textContent ??
				el.textContent ??
				'';
			const role = el.getAttribute('role');
			return {
				kind: 'stop' as const,
				box: { x, y, width, height },
				label: `${role ?? el.tagName.toLowerCase()} "${name.replace(/\s+/g, ' ').trim().slice(0, 40)}"`
			};
		});
		if (stop.kind === 'done') break;
		if (stop.kind !== 'stop') continue;
		const left = Math.max(0, Math.floor(stop.box.x - 4));
		const top = Math.max(0, Math.floor(stop.box.y - 4));
		const clip = {
			x: left,
			y: top,
			width: Math.max(
				1,
				Math.min(viewport.width, Math.ceil(stop.box.x + stop.box.width + 4)) - left
			),
			height: Math.max(
				1,
				Math.min(viewport.height, Math.ceil(stop.box.y + stop.box.height + 4)) - top
			)
		};
		const focused = await page.screenshot({ clip });
		const target = await page.evaluateHandle(() => document.activeElement as HTMLElement);
		await target.evaluate((el) => el.blur());
		const blurred = await page.screenshot({ clip });
		await target.evaluate((el) => el.focus({ preventScroll: true }));
		await target.dispose();
		const strongest = await page.evaluate(
			async ([withFocus, withoutFocus]) => {
				const pixels = async (png: string) => {
					const image = new Image();
					image.src = `data:image/png;base64,${png}`;
					await image.decode();
					const canvas = document.createElement('canvas');
					canvas.width = image.width;
					canvas.height = image.height;
					const context = canvas.getContext('2d');
					if (!context) throw new Error('No 2D canvas to compare focus screenshots on.');
					context.drawImage(image, 0, 0);
					return context.getImageData(0, 0, image.width, image.height).data;
				};
				const channel = (value: number) => {
					const s = value / 255;
					return s <= 0.04045 ? s / 12.92 : ((s + 0.055) / 1.055) ** 2.4;
				};
				const luminance = (data: Uint8ClampedArray, i: number) =>
					0.2126 * channel(data[i]) + 0.7152 * channel(data[i + 1]) + 0.0722 * channel(data[i + 2]);
				const a = await pixels(withFocus);
				const b = await pixels(withoutFocus);
				let best: number | null = null;
				for (let i = 0; i < a.length; i += 4) {
					if (a[i] === b[i] && a[i + 1] === b[i + 1] && a[i + 2] === b[i + 2]) continue;
					const la = luminance(a, i);
					const lb = luminance(b, i);
					best = Math.max(best ?? 1, (Math.max(la, lb) + 0.05) / (Math.min(la, lb) + 0.05));
				}
				return best;
			},
			[focused.toString('base64'), blurred.toString('base64')] as const
		);
		if (strongest === null) losses.push(`no indicator: ${stop.label}`);
		else if (strongest < 3) losses.push(`${strongest.toFixed(2)}:1: ${stop.label}`);
	}
	await still.evaluate((style) => (style as HTMLStyleElement).remove());
	return losses;
}

/**
 * What the page loses at 200% zoom (WCAG 1.4.4), on a viewport the caller has
 * narrowed to the CSS width that zoom leaves: the app opens maximized, and a
 * 1280px window at 200% is 640 CSS px wide.
 *
 * Reports an element in `<main>` that reaches past the right edge with no
 * scroll container around it to bring it back, outermost only, and text whose
 * own box clips it. At this width a clip is a loss whether or not it was
 * there before, so unlike `textSpacingLosses` nothing is compared; text cut
 * with an ellipsis is still left out, for the reason given there.
 */
export function zoomLosses(page: Page): Promise<string[]> {
	return page.evaluate(() => {
		const losses: string[] = [];
		const text = (el: Element) => (el.textContent ?? '').replace(/\s+/g, ' ').trim().slice(0, 50);
		// The id as well: an <input> has no text to tell it by.
		const tag = (el: Element) => el.tagName.toLowerCase() + (el.id ? `#${el.id}` : '');
		const scrolls = (el: Element) => /auto|scroll/.test(getComputedStyle(el).overflowX);
		const pastEdge = (el: Element) => {
			const box = el.getBoundingClientRect();
			return box.right > innerWidth + 1 && box.left < innerWidth;
		};
		for (const el of document.querySelectorAll('main *')) {
			if (!(el instanceof HTMLElement) || !el.offsetParent || !pastEdge(el)) continue;
			if (el.parentElement && pastEdge(el.parentElement) && !scrolls(el.parentElement)) continue;
			let scroller: Element | null = el.parentElement;
			while (scroller && !scrolls(scroller)) scroller = scroller.parentElement;
			if (!scroller) losses.push(`past the right edge: <${tag(el)}> "${text(el)}"`);
		}
		for (const el of document.querySelectorAll('body *')) {
			if (!(el instanceof HTMLElement) || !el.offsetParent) continue;
			const box = el.getBoundingClientRect();
			if (box.width <= 1 || box.height <= 1) continue;
			const ownText = [...el.childNodes].some(
				(node) => node.nodeType === Node.TEXT_NODE && (node.textContent ?? '').trim()
			);
			if (!ownText) continue;
			const style = getComputedStyle(el);
			if (style.textOverflow === 'ellipsis') continue;
			const down = el.scrollHeight > el.clientHeight + 1;
			const across = el.scrollWidth > el.clientWidth + 1;
			if (!down && !across) continue;
			if (!/hidden|clip/.test(down ? style.overflowY : style.overflowX)) continue;
			losses.push(`cut off ${down ? 'below' : 'beside'}: "${text(el)}"`);
		}
		return losses;
	});
}

/**
 * What the page loses when it has to reflow to 320 CSS px, the width of a
 * 1280px window at 400% zoom (WCAG 1.4.10), on a viewport the caller has
 * narrowed to it. Everything `zoomLosses` reports, and two things it lets
 * pass because 1.4.4 allows them: a container that scrolls sideways, unless
 * it holds a table or grid, which the criterion exempts as two-dimensional
 * content; and an element its own container cuts off at the side, outermost
 * only, which is how a button can disappear without any text being clipped.
 */
export async function reflowLosses(page: Page): Promise<string[]> {
	const losses = await zoomLosses(page);
	const more = await page.evaluate(() => {
		const found: string[] = [];
		const text = (el: Element) => (el.textContent ?? '').replace(/\s+/g, ' ').trim().slice(0, 50);
		const tag = (el: Element) => el.tagName.toLowerCase() + (el.id ? `#${el.id}` : '');
		const grids = 'table, [role="grid"], [role="treegrid"], [role="table"]';
		const twoDimensional = (el: Element) => el.matches(grids) || el.querySelector(grids) !== null;
		for (const el of document.querySelectorAll('body *')) {
			if (!(el instanceof HTMLElement) || !el.offsetParent) continue;
			if (!/auto|scroll/.test(getComputedStyle(el).overflowX)) continue;
			if (el.scrollWidth <= el.clientWidth + 1 || twoDimensional(el)) continue;
			found.push(`scrolls sideways: <${tag(el)}> "${text(el)}"`);
		}
		const cutBy = (el: Element): Element | null => {
			const box = el.getBoundingClientRect();
			for (let up = el.parentElement; up; up = up.parentElement) {
				const overflow = getComputedStyle(up).overflowX;
				if (overflow === 'visible') continue;
				if (/auto|scroll/.test(overflow)) return null; // reachable, judged above
				const edge = up.getBoundingClientRect();
				return box.right > edge.right + 1 || box.left < edge.left - 1 ? up : null;
			}
			return null;
		};
		for (const el of document.querySelectorAll('body *')) {
			if (!(el instanceof HTMLElement) || !el.offsetParent || el.closest(grids)) continue;
			const box = el.getBoundingClientRect();
			if (box.width <= 1 || box.height <= 1) continue;
			if (!cutBy(el) || (el.parentElement && cutBy(el.parentElement))) continue;
			found.push(`cut off by its container: <${tag(el)}> "${text(el)}"`);
		}
		return found;
	});
	return [...losses, ...more];
}

/**
 * Checkboxes and radios with label text that a screen reader would not read on
 * one line with it, or that no `<label for>` names.
 *
 * NVDA's browse mode starts a new line at any element whose `display` is not
 * inline, inline-block or inline-flex, and a flex or grid item is a block
 * whatever its class says: a box in a flex label read as a line of its own
 * ahead of its text, where JAWS read the two as one (see `nativeChoiceClass`).
 * So the check walks up from the box, and from the first text of its label, to
 * the element that holds both, and fails anything on either path that would
 * start a line. A label that only wraps its box fails too: the WAI forms
 * tutorial prefers the explicit association as the better supported one. A box
 * whose label has no text, like a grid row's named by aria-label, is not judged.
 */
export function choiceLabelLosses(page: Page): Promise<string[]> {
	return page.evaluate(() => {
		const inline = new Set(['inline', 'inline-block', 'inline-flex', 'contents']);
		const tag = (el: Element) =>
			el.tagName.toLowerCase() + (el.id ? `#${el.id}` : '') + ` (${getComputedStyle(el).display})`;
		const firstText = (label: HTMLLabelElement): Text | null => {
			const walker = document.createTreeWalker(label, NodeFilter.SHOW_TEXT);
			for (let node = walker.nextNode(); node; node = walker.nextNode()) {
				if (node.textContent?.trim()) return node as Text;
			}
			return null;
		};
		const breaksBetween = (from: Element | null, stop: Element): Element | null => {
			for (let el = from; el && el !== stop; el = el.parentElement) {
				if (!inline.has(getComputedStyle(el).display)) return el;
			}
			return null;
		};
		const losses: string[] = [];
		const choices = document.querySelectorAll<HTMLInputElement>(
			'input[type="checkbox"], input[type="radio"]'
		);
		for (const input of choices) {
			if (input.getClientRects().length === 0) continue;
			const labels = [...(input.labels ?? [])];
			const labelled = labels.find((label) => firstText(label));
			if (!labelled) continue;
			const text = firstText(labelled)!;
			const name = `${input.type} "${(labelled.textContent ?? '').replace(/\s+/g, ' ').trim().slice(0, 40)}"`;
			if (!input.id || !labels.some((label) => label.htmlFor === input.id)) {
				losses.push(`${name}: no <label for> names it`);
			}
			let common: Element = input;
			while (!common.contains(text) && common.parentElement) common = common.parentElement;
			const breaker = breaksBetween(input, common) ?? breaksBetween(text.parentElement, common);
			if (breaker) losses.push(`${name}: <${tag(breaker)}> starts a line between box and text`);
		}
		return losses;
	});
}

/**
 * Selects, radio buttons and checkboxes whose new value changes the context
 * (WCAG 3.2.2 On Input): the page leaves its URL, a dialog opens, or focus
 * leaves the control.
 *
 * Each control gets keys that set a value and do nothing else. A closed select
 * takes End, Home and PageDown without opening, which is how the sidebar's
 * account switcher, a select that switched on `change`, left the mailbox for
 * the other account's and put focus on its heading (#929). ArrowDown is not
 * among them: the app's Select turns it into showPicker, and an open list is
 * not a new value. A radio button takes ArrowDown and ArrowUp, which move focus
 * to another button of its group by design, so focus anywhere in the group
 * still counts as staying. A checkbox takes Space twice and ends as it began.
 *
 * A navigation lands once its load functions have run, not with the key, so
 * each control is judged a fixed while after its keys. With that switcher put
 * back, its navigation had landed 40 ms after the keys in the mock build, and
 * the walk still failed on it; 250 ms leaves room for a slower runner. A new
 * URL or an open dialog ends the walk, since what follows is no longer this
 * screen.
 */
export async function contextChangeLosses(page: Page): Promise<string[]> {
	const KEYS: Record<string, string[]> = {
		select: ['End', 'Home', 'PageDown'],
		radio: ['ArrowDown', 'ArrowUp'],
		checkbox: ['Space', 'Space']
	};
	const SETTLE_MS = 250;
	const openDialogs = () =>
		page.evaluate(
			() =>
				[
					...document.querySelectorAll('[role="dialog"], [role="alertdialog"], dialog[open]')
				].filter((el) => el.checkVisibility()).length
		);
	const controls = page.locator('select, input[type="radio"], input[type="checkbox"]');
	const startUrl = page.url();
	const startDialogs = await openDialogs();
	const losses: string[] = [];
	for (let i = 0; i < (await controls.count()); i++) {
		const control = controls.nth(i);
		if (!(await control.isVisible()) || !(await control.isEnabled())) continue;
		const handle = await control.elementHandle();
		if (!handle) continue;
		const { kind, label } = await handle.evaluate((el) => {
			const field = el as HTMLInputElement | HTMLSelectElement;
			const kind = field instanceof HTMLSelectElement ? 'select' : field.type;
			const name =
				el.getAttribute('aria-label') ??
				field.labels?.[0]?.textContent ??
				el.getAttribute('name') ??
				'';
			return { kind, label: `${kind} "${name.replace(/\s+/g, ' ').trim().slice(0, 40)}"` };
		});
		// A key that navigates leaves the next one a detached control to press,
		// so a failed press is judged after the URL, and only a control the
		// page really dropped counts as removed; anything else is rethrown.
		let pressError: unknown = null;
		try {
			for (const key of KEYS[kind] ?? []) await handle.press(key);
		} catch (error) {
			pressError = error;
		}
		await page.waitForTimeout(SETTLE_MS);
		if (pressError && page.url() === startUrl) {
			if (await handle.evaluate((el) => el.isConnected)) throw pressError;
			losses.push(`${label}: removed from the page by its own new value`);
			await handle.dispose();
			continue;
		}
		if (page.url() !== startUrl) {
			losses.push(
				`${label}: left ${new URL(startUrl).pathname} for ${new URL(page.url()).pathname}`
			);
			await handle.dispose();
			break;
		}
		if ((await openDialogs()) > startDialogs) {
			losses.push(`${label}: opened a dialog`);
			await handle.dispose();
			break;
		}
		const elsewhere = await handle.evaluate((el) => {
			const active = document.activeElement;
			if (active === el) return null;
			const sameGroup =
				el instanceof HTMLInputElement &&
				el.type === 'radio' &&
				active instanceof HTMLInputElement &&
				active.type === 'radio' &&
				active.name !== '' &&
				active.name === el.name &&
				active.form === el.form;
			if (sameGroup) return null;
			if (!active || active === document.body) return 'the page body';
			const text = (active.getAttribute('aria-label') ?? active.textContent ?? '')
				.replace(/\s+/g, ' ')
				.trim()
				.slice(0, 40);
			return `${active.getAttribute('role') ?? active.tagName.toLowerCase()} "${text}"`;
		});
		await handle.dispose();
		if (elsewhere) losses.push(`${label}: moved focus to ${elsewhere}`);
	}
	return losses;
}

/**
 * The arrow keys a composite widget moves with. A toolbar, tablist or menubar
 * is horizontal unless it says otherwise, and its cross axis belongs to the
 * control: ArrowDown on a menu button in a toolbar opens the menu, which is
 * the pattern, not focus escaping. A grid moves on both axes.
 */
function arrowsOf(widget: ElementHandle<HTMLElement>): Promise<string[]> {
	return widget.evaluate((el) => {
		const linear = ['toolbar', 'tablist', 'menubar'].includes(el.getAttribute('role') ?? '');
		if (!linear) return ['ArrowDown', 'ArrowRight', 'ArrowUp', 'ArrowLeft'];
		return el.getAttribute('aria-orientation') === 'vertical'
			? ['ArrowDown', 'ArrowUp']
			: ['ArrowRight', 'ArrowLeft'];
	});
}

/**
 * Composite widgets and menu buttons that break the keyboard contract of their
 * WAI-ARIA Authoring Practices pattern.
 *
 * A grid, treegrid, toolbar, tablist, radiogroup or menubar is one Tab stop:
 * at most one element inside it is in the Tab order, exactly one as soon as
 * anything in it can be used, the others are reached by the arrow keys, and
 * no arrow key takes focus out of it. A menu button (`aria-haspopup` "menu" or
 * "true") opens its menu on Enter with focus on an item and says
 * `aria-expanded="true"` while it is open; Escape closes the menu and gives
 * focus back to the button. Of the menu buttons in a grid only the first is
 * opened: every row renders the same one.
 *
 * The screen is measured as it loaded. Tab stops are counted first, before
 * any key; the menus come next, since Enter and Escape leave the screen as
 * they found it; the arrow keys come last, because in a message list they
 * open the next message and change what the rest would see.
 *
 * What a widget does with the keys beyond that, such as which cell an arrow
 * reaches, is the widget's own test. This holds every widget on a screen to
 * the part of its pattern they all share, so a new one is held to it without
 * a test of its own.
 */
export async function apgLosses(page: Page): Promise<string[]> {
	const COMPOSITES =
		'[role="grid"], [role="treegrid"], [role="toolbar"], [role="tablist"], [role="radiogroup"], [role="menubar"]';
	const losses: string[] = [];

	const widgets: { handle: ElementHandle<HTMLElement>; label: string }[] = [];
	for (const handle of (await page
		.locator(COMPOSITES)
		.elementHandles()) as ElementHandle<HTMLElement>[]) {
		const { label, stops, usable } = await handle.evaluate((el) => {
			const focusable = [
				...el.querySelectorAll<HTMLElement>(
					'a[href], button, input, select, textarea, summary, iframe, [tabindex], [contenteditable="true"]'
				)
			].filter(
				(node) =>
					!(node as HTMLButtonElement).disabled &&
					!node.closest('[inert]') &&
					node.checkVisibility()
			);
			return {
				label: `${el.getAttribute('role')} "${el.getAttribute('aria-label') ?? el.id}"`,
				stops: el.checkVisibility() ? focusable.filter((node) => node.tabIndex >= 0).length : -1,
				usable: focusable.length
			};
		});
		if (stops === -1) {
			await handle.dispose();
		} else if (stops > 1 || (stops === 0 && usable > 0)) {
			losses.push(`${label}: ${stops} Tab stops, not one`);
			await handle.dispose();
		} else if (stops === 1) {
			widgets.push({ handle, label });
		} else {
			await handle.dispose();
		}
	}

	const gridsSeen = new Set<string>();
	const triggers = (await page
		.locator('[aria-haspopup="menu"], [aria-haspopup="true"]')
		.elementHandles()) as ElementHandle<HTMLElement>[];
	for (const [index, handle] of triggers.entries()) {
		const { label, grid, usable } = await handle.evaluate((el) => {
			const owner = el.closest('[role="grid"], [role="treegrid"]');
			const name = (el.getAttribute('aria-label') ?? el.textContent ?? '')
				.replace(/\s+/g, ' ')
				.trim()
				.slice(0, 40);
			return {
				label: `menu button "${name}"`,
				grid: owner ? (owner.getAttribute('aria-label') ?? owner.id) : null,
				usable: el.checkVisibility() && !(el as HTMLButtonElement).disabled
			};
		});
		if (!usable || (grid !== null && gridsSeen.has(grid))) {
			await handle.dispose();
			continue;
		}
		if (grid !== null) gridsSeen.add(grid);
		const url = page.url();
		await handle.press('Enter');
		const opened = await page
			.waitForFunction(
				() => {
					const active = document.activeElement;
					return (
						!!active?.closest('[role="menu"]') &&
						/^menuitem/.test(active.getAttribute('role') ?? '')
					);
				},
				undefined,
				{ timeout: 2000 }
			)
			.then(
				() => true,
				() => false
			);
		if (page.url() !== url) {
			losses.push(`${label}: Enter left the page instead of opening a menu`);
			// The walk ends here; the handles it will not reach are let go too.
			await Promise.all(triggers.slice(index).map((rest) => rest.dispose()));
			break;
		}
		if (!opened) {
			losses.push(`${label}: Enter puts no focus on an item of an open menu`);
		} else if ((await handle.getAttribute('aria-expanded')) !== 'true') {
			losses.push(`${label}: aria-expanded is not "true" while its menu is open`);
		}
		const menuShown = await page.evaluate(() =>
			[...document.querySelectorAll('[role="menu"]')].some((menu) => menu.checkVisibility())
		);
		// Escape on anything but an open menu can close the reading pane or a
		// dialog, which would change the screen under the rest of the walk.
		if (menuShown) {
			await page.keyboard.press('Escape');
			const returned = await handle.evaluate(
				(el) =>
					new Promise<boolean>((resolve) => {
						const started = performance.now();
						const poll = () => {
							const menuGone = ![...document.querySelectorAll('[role="menu"]')].some((menu) =>
								menu.checkVisibility()
							);
							if (menuGone && document.activeElement === el) resolve(true);
							else if (performance.now() - started > 2000) resolve(false);
							else requestAnimationFrame(poll);
						};
						poll();
					})
			);
			if (!returned) {
				losses.push(`${label}: Escape does not close the menu and give focus back`);
			} else if ((await handle.getAttribute('aria-expanded')) === 'true') {
				losses.push(`${label}: aria-expanded stays "true" after Escape`);
			}
		}
		await handle.dispose();
	}

	for (const { handle, label } of widgets) {
		const stop = (
			await handle.evaluateHandle((el) =>
				[...el.querySelectorAll<HTMLElement>('*')].find(
					(node) => node.tabIndex >= 0 && node.checkVisibility()
				)
			)
		).asElement();
		if (stop && (await handle.evaluate((el) => el.isConnected))) {
			for (const key of await arrowsOf(handle)) {
				await stop.press(key);
				if (!(await handle.evaluate((el) => el.contains(document.activeElement)))) {
					losses.push(`${label}: ${key} takes focus out of it`);
					break;
				}
			}
		}
		await stop?.dispose();
		await handle.dispose();
	}
	return losses;
}

/**
 * English on a Czech screen that nothing marks as English (WCAG 3.1.2,
 * Language of Parts). A screen reader reads such text with Czech
 * pronunciation, and axe cannot see it: it judges whether `lang` values are
 * valid, not whether the text matches them.
 *
 * The words looked for are the ones English reaches a screen in, the raw text
 * of an error: "Failed to fetch", "API error 500", "undefined", "TypeError".
 * #929 found some forty places that showed such text; they now go through the
 * error helpers, and this keeps a new one from showing it again. A real
 * English word list would also catch product names and the user's own mail,
 * which are no failure, so the list stays this narrow on purpose.
 *
 * Visible text, screen-reader-only text and live regions are read, and the
 * names given by `aria-label`, `title`, `alt` and `placeholder`. Whatever sits
 * under `lang="en"` is English by declaration and passes, as do the message
 * body frame and form field values, which hold the user's content.
 *
 * The error states come from the `dataFailure` mock flag; with `toErrorMessage`
 * returning the error's own text, as before #929, they fail with "Failed to
 * fetch" and "API error 500: Internal Server Error".
 */
export function languageLosses(page: Page): Promise<string[]> {
	return unmarkedTextLosses(page, { foreign: ENGLISH_ERROR_TEXT, language: 'en' });
}

const ENGLISH_ERROR_TEXT =
	/\b(?:error|failed|failure|fetch|undefined|null|NaN|exception|unexpected|invalid|request|response|network|timeout|timed out|cannot|unable|not found|forbidden|unauthorized|bad request|server error|TypeError|SyntaxError|object Object)\b/i;

/** The letters of Czech that English has none of; en.json holds not one. */
const CZECH_LETTERS = /[áčďéěíňóřšťúůýž]/iu;

/** Where `recordServedText` keeps what the backend sent. */
interface ServedTextWindow {
	__servedText?: { text: Set<string>; reading: Promise<void>[] };
}

/**
 * Records every string the backend sends, for `czechLosses`. The mock's
 * mailbox is Czech — senders, subjects, contacts, folder names — and an
 * English screen shows it as it is, as it would show a real user's Czech
 * mail. That text is the user's, in a language the app cannot know and so
 * does not declare.
 *
 * Wraps `window.fetch`, which every request of the browser build goes through
 * (`lib/api/http.ts`), and keeps each string value of a JSON response. It is
 * an init script, so call it before `openApp`. Text that arrives any other
 * way, such as on the notification stream, is not recorded and is judged as
 * the app's own.
 */
export async function recordServedText(page: Page): Promise<void> {
	await page.addInitScript(() => {
		const record = { text: new Set<string>(), reading: [] as Promise<void>[] };
		(window as ServedTextWindow).__servedText = record;
		const collect = (value: unknown): void => {
			if (typeof value === 'string') record.text.add(value);
			else if (value && typeof value === 'object') Object.values(value).forEach(collect);
		};
		const fetch = window.fetch.bind(window);
		window.fetch = async (input, init) => {
			const response = await fetch(input, init);
			if ((response.headers.get('content-type') ?? '').includes('json')) {
				record.reading.push(
					response
						.clone()
						.json()
						.then(collect, () => undefined)
				);
			}
			return response;
		};
	});
}

/**
 * Czech on an English screen that nothing marks as Czech: the English UI's
 * counterpart of `languageLosses` (WCAG 3.1.2). A screen reader reads it with
 * English pronunciation, and axe cannot see it any more than it sees the
 * other direction.
 *
 * Czech is told by its letters, á č ď é ě í ň ó ř š ť ú ů ý ž. A Czech word
 * with none of them, such as "Smazat", goes unseen; most Czech strings have
 * one, and what shows Czech where English belongs — a component reading the
 * Czech bundle, a date formatted for `cs`, a fallback to the default locale —
 * shows more than one string.
 *
 * Text the backend served passes, as the user's own (`recordServedText`,
 * which has to run before the app loads): text that is part of a served
 * string, such as a subject split by a search highlight, and text left with
 * no Czech letter once the served strings are taken out of it, such as a name
 * that says whose row a checkbox selects. The mock answers in Czech whatever
 * `Accept-Language` asks for, so a problem detail from it passes too; what
 * the real backend says in English is the backend's own test.
 */
export async function czechLosses(page: Page): Promise<string[]> {
	const served = await page.evaluate(async () => {
		const record = (window as ServedTextWindow).__servedText;
		if (!record) return null;
		await Promise.all(record.reading);
		return [...record.text];
	});
	if (served === null) {
		throw new Error('czechLosses needs recordServedText, called before openApp.');
	}
	return unmarkedTextLosses(page, {
		foreign: CZECH_LETTERS,
		language: 'cs',
		served: served.filter((text) => CZECH_LETTERS.test(text))
	});
}

/**
 * Text that `foreign` matches and nothing marks as being in `language`, which
 * is what `languageLosses` and `czechLosses` both look for. Runs in the page.
 *
 * Visible text, screen-reader-only text and live regions are read, and the
 * names given by `aria-label`, `title`, `alt` and `placeholder`. Whatever sits
 * under a `lang` of `language` passes by declaration, as do the message body
 * frame, a document of its own, and form field values, which hold the user's
 * content. So does text from `served` as `czechLosses` describes it.
 */
function unmarkedTextLosses(
	page: Page,
	options: { foreign: RegExp; language: string; served?: string[] }
): Promise<string[]> {
	return page.evaluate(
		({ source, flags, language, served }) => {
			const foreign = new RegExp(source, flags);
			const squeeze = (text: string) => text.replace(/\s+/g, ' ').trim();
			// Longest first, so a name inside a subject leaves with the subject.
			const own = served
				.map(squeeze)
				.filter(Boolean)
				.sort((a, b) => b.length - a.length);
			const userContent = (text: string) => {
				const squeezed = squeeze(text);
				if (own.some((string) => string.includes(squeezed))) return true;
				let rest = squeezed;
				for (const string of own) rest = rest.split(string).join(' ');
				return !foreign.test(rest);
			};
			const declared = new RegExp(`^${language}\\b`, 'i');
			const declaredForeign = (el: Element) =>
				declared.test(el.closest('[lang]')?.getAttribute('lang') ?? '');
			const losses = new Set<string>();
			const report = (where: Element, text: string) => {
				if (!foreign.test(text) || declaredForeign(where) || userContent(text)) return;
				const tag = where.getAttribute('role') ?? where.tagName.toLowerCase();
				losses.add(`${tag}: "${squeeze(text).slice(0, 80)}"`);
			};

			const walker = document.createTreeWalker(document.body, NodeFilter.SHOW_TEXT);
			for (let node = walker.nextNode(); node; node = walker.nextNode()) {
				const parent = node.parentElement;
				const text = node.textContent ?? '';
				if (!parent || !text.trim()) continue;
				if (parent.closest('script, style, template, noscript')) continue;
				// Hidden text still counts when it is what a screen reader reads:
				// sr-only spans and live regions are exactly where an error is said.
				const hidden = !parent.checkVisibility() && !parent.closest('.sr-only, [aria-live]');
				if (hidden) continue;
				report(parent, text);
			}
			for (const el of document.body.querySelectorAll(
				'[aria-label], [title], img[alt], [placeholder]'
			)) {
				if (!el.checkVisibility() && !el.closest('.sr-only')) continue;
				for (const attribute of ['aria-label', 'title', 'alt', 'placeholder']) {
					const value = el.getAttribute(attribute);
					if (value) report(el, value);
				}
			}
			return [...losses];
		},
		{
			source: options.foreign.source,
			flags: options.foreign.flags,
			language: options.language,
			served: options.served ?? []
		}
	);
}

type ContactSeed = {
	name: string;
	surname?: string | null;
	note?: string | null;
	emails: Array<{ email: string; label?: 'WORK' | 'HOME' | 'OTHER' | null }>;
};

/** Puts contacts into the mock's address book, which a list on screen shows only once it loads again. */
export async function bulkCreateContacts(page: Page, contacts: ContactSeed[]) {
	await page.waitForFunction(() => typeof window.__MAIL_MSW__?.reset === 'function');
	const response = await page.evaluate(async (items) => {
		const res = await fetch('/api/v1/contacts/bulk', {
			method: 'POST',
			headers: {
				Accept: 'application/json',
				'Content-Type': 'application/json',
				'X-API-KEY': 'e2e-test-key'
			},
			body: JSON.stringify({ contacts: items })
		});
		return { status: res.status };
	}, contacts);
	expect(response.status).toBe(200);
}

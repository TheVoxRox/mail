// @vitest-environment jsdom
import { createHash } from 'node:crypto';
import { readFileSync } from 'node:fs';
import { beforeAll, describe, expect, it } from 'vitest';
import {
	clampMailFramePrintHeight,
	isMailFrameHeightMessage,
	MAX_MAIL_FRAME_PRINT_HEIGHT,
	NO_MAIL_FRAME_PRINT_HEIGHT,
	printHeightFor,
	MAIL_FRAME_SCRIPT,
	MAIL_FRAME_SCRIPT_SHA256,
	MAIL_FRAME_STYLE,
	MAIL_FRAME_STYLE_SHA256,
	buildMailFrameSrcdoc,
	countRemoteImages,
	isMailFrameKeyMessage,
	isMailFrameLinkMessage,
	isOpenableMailLink,
	mailFrameCsp,
	mailFrameKeyToEvent,
	type MailFrameKeyMessage,
	type MailFrameLinkMessage
} from './mailFrame.js';
import { ROOT_FONT_SIZE, TEXT_SIZES } from '#lib/stores/textSize.js';

// The frame renders with remote images blocked until the user opts in, so the
// default flag is what the pinned hashes below have to hold for.
const defaultCsp = mailFrameCsp(false);

describe('MAIL_FRAME_SCRIPT_SHA256', () => {
	it('matches the actual SHA-256 of the forwarder script', () => {
		// If this fails, the CSP hash no longer pins the script and the body
		// frame would silently block ALL scripts — including the forwarder —
		// so every shortcut would break. Update the constant to the value below.
		const actual = createHash('sha256').update(MAIL_FRAME_SCRIPT, 'utf8').digest('base64');
		expect(actual).toBe(MAIL_FRAME_SCRIPT_SHA256);
	});

	it('is referenced by the frame CSP script-src', () => {
		expect(defaultCsp).toContain(`script-src 'sha256-${MAIL_FRAME_SCRIPT_SHA256}'`);
		expect(defaultCsp).toContain("default-src 'none'");
		expect(defaultCsp).toContain('img-src data:');
	});
});

describe('MAIL_FRAME_STYLE_SHA256', () => {
	it.each(TEXT_SIZES)('matches the actual SHA-256 of the %s base stylesheet', (size) => {
		// If this fails, the CSP hash no longer pins the base style and the frame
		// would block it — mail bodies would render unstyled (default black text,
		// no light background). Update the constant to the value below.
		const actual = createHash('sha256').update(MAIL_FRAME_STYLE[size], 'utf8').digest('base64');
		expect(actual).toBe(MAIL_FRAME_STYLE_SHA256[size]);
	});

	it('is referenced by the frame CSP style-src, the medium one by default', () => {
		expect(defaultCsp).toContain(`style-src 'sha256-${MAIL_FRAME_STYLE_SHA256.medium}'`);
	});

	it.each(TEXT_SIZES)('admits the %s style alone in that size’s CSP', (size) => {
		const csp = mailFrameCsp(false, size);
		expect(csp).toContain(`style-src 'sha256-${MAIL_FRAME_STYLE_SHA256[size]}';`);
		for (const other of TEXT_SIZES.filter((s) => s !== size)) {
			expect(csp).not.toContain(MAIL_FRAME_STYLE_SHA256[other]);
		}
	});

	it.each(TEXT_SIZES)('keeps the %s mail surface light regardless of app theme', (size) => {
		expect(MAIL_FRAME_STYLE[size]).toContain('color-scheme:light');
		expect(MAIL_FRAME_STYLE[size]).toContain('background:#ffffff');
	});

	it('sizes the body against the app’s root size for each step', () => {
		// The frame is its own document, so the app's <html> font size never
		// reaches it; each step carries the app's own value instead.
		for (const size of TEXT_SIZES) {
			expect(MAIL_FRAME_STYLE[size]).toContain(
				`:root{color-scheme:light;font-size:${ROOT_FONT_SIZE[size]}}`
			);
			expect(MAIL_FRAME_STYLE[size]).toContain('font-size:0.875rem');
		}
	});
});

/*
 * The packaged app's policy reaches into the frame: a srcdoc document inherits
 * the policy of the page embedding it, and what runs or loads there has to pass
 * both. Every release up to v0.2.2 shipped an app policy that admitted neither
 * the forwarder nor a remote image (audit F7).
 */
describe('the app policy the frame inherits', () => {
	type Policy = Record<string, string>;
	const { csp, devCsp } = (
		JSON.parse(readFileSync('src-tauri/tauri.conf.json', 'utf8')) as {
			app: { security: { csp: Policy; devCsp: Policy } };
		}
	).app.security;
	const policies: [string, Policy][] = [
		['csp', csp],
		['devCsp', devCsp]
	];

	it.each(policies)('%s runs the forwarder, and no script but it and the app’s own', (_name, p) => {
		expect(p['script-src']).toBe(`'self' 'sha256-${MAIL_FRAME_SCRIPT_SHA256}'`);
	});

	it.each(policies)('%s lets through every image source of the opted-in frame', (_name, p) => {
		const frameSources = /img-src ([^;]+);/.exec(mailFrameCsp(true))?.[1].split(' ') ?? [];
		expect(frameSources).toContain('https:');
		expect(p['img-src'].split(' ')).toEqual(["'self'", ...frameSources]);
	});

	it.each(policies)('%s lets the frame’s base style apply', (_name, p) => {
		// A hash or a nonce beside it would switch 'unsafe-inline' off.
		expect(p['style-src']).toBe("'self' 'unsafe-inline'");
	});
});

describe('buildMailFrameSrcdoc', () => {
	it('embeds the meta CSP, the hash-pinned forwarder and the base style', () => {
		const doc = buildMailFrameSrcdoc('<p>hello</p>');
		expect(doc).toContain('<meta http-equiv="Content-Security-Policy"');
		expect(doc).toContain(`script-src 'sha256-${MAIL_FRAME_SCRIPT_SHA256}'`);
		expect(doc).toContain(`<script>${MAIL_FRAME_SCRIPT}</script>`);
		expect(doc).toContain(`<style>${MAIL_FRAME_STYLE.medium}</style>`);
		expect(doc).toContain('<p>hello</p>');
	});

	it('carries the style and the CSP hash of the text size it is given', () => {
		const doc = buildMailFrameSrcdoc('<p>hello</p>', { textSize: 'large' });
		expect(doc).toContain(`<style>${MAIL_FRAME_STYLE.large}</style>`);
		expect(doc).toContain(`style-src 'sha256-${MAIL_FRAME_STYLE_SHA256.large}'`);
		expect(doc).not.toContain(MAIL_FRAME_STYLE.medium);
	});

	it('still sanitizes hostile mail HTML before embedding it', () => {
		const doc = buildMailFrameSrcdoc(
			'<p onclick="steal()">hi</p><script>window.__xss=1</script><img src="https://t.test/p.png">'
		);
		// The only <script> in the document is the trusted forwarder. Counted by
		// string split (not a tag-matching regex) — the srcdoc is built by us and
		// the sanitizer removes script elements wholesale, so casing never varies.
		expect(doc.split('<script>').length - 1).toBe(1);
		expect(doc).not.toContain('window.__xss');
		expect(doc).not.toContain('onclick');
		expect(doc).not.toContain('https://t.test');
		expect(doc).toContain('hi');
	});

	it('carries the no-referrer meta so a loaded image leaks no referrer', () => {
		expect(buildMailFrameSrcdoc('<p>hi</p>')).toContain(
			'<meta name="referrer" content="no-referrer">'
		);
	});
});

describe('remote-image opt-in', () => {
	const remote =
		'<div><p>hi</p><img data-voxrox-remote-src="https://cdn.test/logo.png" alt="l"></div>';

	it('CSP relaxes img-src to https only when opted in', () => {
		expect(mailFrameCsp(false)).toContain('img-src data:;');
		expect(mailFrameCsp(false)).not.toContain('https:');
		expect(mailFrameCsp(true)).toContain('img-src data: https:');
		// The rest of the policy is unchanged in both modes.
		expect(mailFrameCsp(true)).toContain(`script-src 'sha256-${MAIL_FRAME_SCRIPT_SHA256}'`);
		expect(mailFrameCsp(true)).toContain("default-src 'none'");
	});

	it('keeps remote images inert by default (no live src, attr preserved)', () => {
		const doc = buildMailFrameSrcdoc(remote);
		expect(doc).toContain('data-voxrox-remote-src="https://cdn.test/logo.png"');
		// A live src is space-separated from the tag; the data-*-remote-src attr is not.
		expect(doc).not.toContain(' src="https://cdn.test/logo.png"');
		expect(doc).toContain('img-src data:;');
	});

	it('promotes remote images to a real src and relaxes CSP when opted in', () => {
		const doc = buildMailFrameSrcdoc(remote, { loadRemoteImages: true });
		expect(doc).toContain('src="https://cdn.test/logo.png"');
		expect(doc).not.toContain('data-voxrox-remote-src');
		expect(doc).toContain('img-src data: https:');
	});

	it('countRemoteImages counts preserved remote images on the sanitized body', () => {
		expect(countRemoteImages(remote)).toBe(1);
		expect(countRemoteImages('<p>no images</p>')).toBe(0);
		// A live http/https src is not a preserved remote image (sanitizer drops it).
		expect(countRemoteImages('<img src="https://cdn.test/x.png">')).toBe(0);
	});
});

describe('isMailFrameKeyMessage', () => {
	const valid: MailFrameKeyMessage = {
		__voxroxMailFrameKey: true,
		key: 'Delete',
		code: 'Delete',
		ctrlKey: false,
		metaKey: false,
		altKey: false,
		shiftKey: false,
		repeat: false
	};

	it('accepts a well-formed forwarder message', () => {
		expect(isMailFrameKeyMessage(valid)).toBe(true);
	});

	it.each([
		['null', null],
		['a string', 'Delete'],
		['missing marker', { key: 'Delete', code: 'Delete' }],
		['wrong marker', { ...valid, __voxroxMailFrameKey: false }],
		['non-boolean modifier', { ...valid, ctrlKey: 'yes' }],
		['missing key', { ...valid, key: undefined }],
		['missing repeat', { ...valid, repeat: undefined }]
	])('rejects %s', (_label, data) => {
		expect(isMailFrameKeyMessage(data)).toBe(false);
	});
});

describe('MAIL_FRAME_SCRIPT link forwarding', () => {
	it('relays body-link clicks and blocks their default navigation', () => {
		// The sandbox has no allow-popups, so a target="_blank" link is dead
		// unless the forwarder preventDefaults the click and posts the href out.
		expect(MAIL_FRAME_SCRIPT).toContain('addEventListener("click"');
		expect(MAIL_FRAME_SCRIPT).toContain('preventDefault');
		expect(MAIL_FRAME_SCRIPT).toContain('__voxroxMailFrameLink');
		// Only genuine user clicks are relayed (a synthetic click can never loop).
		expect(MAIL_FRAME_SCRIPT).toContain('e.isTrusted');
	});
});

describe('MAIL_FRAME_SCRIPT keyboard forwarding', () => {
	/*
	 * The forwarder is executed here rather than string-matched: what matters is
	 * which keystrokes it cancels, and a containment check would pass just as
	 * happily on an inverted condition or a wrong key list.
	 *
	 * Its keydown listener is captured instead of dispatching real events,
	 * because the forwarder ignores anything with `isTrusted === false` and
	 * jsdom makes `isTrusted` a non-configurable own property — a dispatched
	 * synthetic event can never look genuine, so every case would vacuously
	 * "pass" by being skipped.
	 */
	type FrameKeyEvent = {
		isTrusted: boolean;
		key: string;
		code: string;
		ctrlKey: boolean;
		metaKey: boolean;
		altKey: boolean;
		shiftKey: boolean;
		preventDefault: () => void;
	};
	let onKeydown: (event: FrameKeyEvent) => void;

	beforeAll(() => {
		const original = window.addEventListener;
		window.addEventListener = ((type: string, handler: unknown) => {
			if (type === 'keydown') onKeydown = handler as (event: FrameKeyEvent) => void;
		}) as typeof window.addEventListener;
		new Function(MAIL_FRAME_SCRIPT)();
		window.addEventListener = original;
	});

	function press(init: Partial<FrameKeyEvent>): boolean {
		let prevented = false;
		onKeydown({
			isTrusted: true,
			key: '',
			code: '',
			ctrlKey: false,
			metaKey: false,
			altKey: false,
			shiftKey: false,
			...init,
			preventDefault: () => {
				prevented = true;
			}
		});
		return prevented;
	}

	// The reported case: with focus in the body, this both flagged the message
	// and opened the webview's find bar, and the find bar is what got spoken.
	it('cancels Ctrl+Shift+G so the webview does not also find-previous', () => {
		expect(press({ key: 'G', code: 'KeyG', ctrlKey: true, shiftKey: true })).toBe(true);
	});

	it.each([
		['k', 'KeyK'],
		['r', 'KeyR'],
		['f', 'KeyF'],
		['q', 'KeyQ'],
		['u', 'KeyU'],
		// Into the workspace pane (globalShortcuts.ts); matched by `key`, since Y
		// and Z swap places on the Czech layout.
		['y', 'KeyZ'],
		// Synchronise the active account, Outlook's Send/Receive All.
		['m', 'KeyM']
	])('cancels Ctrl+%s, which the app claims', (key, code) => {
		expect(press({ key, code, ctrlKey: true })).toBe(true);
	});

	/*
	 * Ctrl+N and the workspace digits are matched by `code` in
	 * handleGlobalKeydown so they survive layouts whose top row types letters;
	 * the frame has to mirror that or it cancels the wrong keys on those
	 * layouts. The Czech layout types punctuation and accented letters across
	 * the top row, so `key` there is nothing like the digit.
	 */
	it.each([
		['n', 'KeyN'],
		['+', 'Digit1'],
		[String.fromCodePoint(0x011b), 'Digit2'],
		[String.fromCodePoint(0x0161), 'Digit3']
	])('cancels the app claim on code %s regardless of the typed character', (key, code) => {
		expect(press({ key, code, ctrlKey: true })).toBe(true);
	});

	it.each([
		['c', 'KeyC'],
		['a', 'KeyA'],
		['x', 'KeyX'],
		['z', 'KeyZ']
	])('leaves the editing shortcut Ctrl+%s alone so the body stays copyable', (key, code) => {
		expect(press({ key, code, ctrlKey: true })).toBe(false);
	});

	it('leaves an unmodified letter alone', () => {
		expect(press({ key: 'g', code: 'KeyG' })).toBe(false);
	});

	// Ctrl+Shift+R is the reply-all claim, so Shift does not simply disqualify a
	// keystroke — it selects a different, shorter list.
	it('cancels Ctrl+Shift+R, which the app claims as reply all', () => {
		expect(press({ key: 'R', code: 'KeyR', ctrlKey: true, shiftKey: true })).toBe(true);
	});

	// Outlook's "go to Inbox"; in a browser the same chord opens devtools.
	it('cancels Ctrl+Shift+I, which the app claims as go to the Inbox', () => {
		expect(press({ key: 'I', code: 'KeyI', ctrlKey: true, shiftKey: true })).toBe(true);
	});

	// Outlook's "go to the InfoBar"; here it moves focus to the blocked-images
	// offer, which sits just above this very frame.
	it('cancels Ctrl+Shift+W, which the app claims as go to the blocked-images offer', () => {
		expect(press({ key: 'W', code: 'KeyW', ctrlKey: true, shiftKey: true })).toBe(true);
	});

	it('leaves Ctrl+W alone, which the app claims only with Shift', () => {
		expect(press({ key: 'w', code: 'KeyW', ctrlKey: true })).toBe(false);
	});

	/*
	 * The other half of that rule. handleGlobalKeydown matches Ctrl+K, Ctrl+F,
	 * Ctrl+Q, Ctrl+U and the code-matched Ctrl+N / Ctrl+1-3 under
	 * `!event.shiftKey`, so with Shift held the app claims none of them and the
	 * frame has nothing to keep the webview away from. Cancelling them anyway
	 * left the keystroke doing nothing at all: the webview default gone and no
	 * app action in its place.
	 */
	it.each([
		['k', 'KeyK'],
		['f', 'KeyF'],
		['q', 'KeyQ'],
		['u', 'KeyU'],
		['y', 'KeyY'],
		['m', 'KeyM'],
		['n', 'KeyN'],
		['1', 'Digit1']
	])('leaves Ctrl+Shift+%s alone, which the app claims only without Shift', (key, code) => {
		expect(press({ key, code, ctrlKey: true, shiftKey: true })).toBe(false);
	});

	// Ctrl+G is find-next in the webview; the app claims Ctrl+Shift+G and not it.
	it('leaves Ctrl+G alone so find-next keeps working in the body', () => {
		expect(press({ key: 'g', code: 'KeyG', ctrlKey: true })).toBe(false);
	});

	// The workspace and new-item keys are Ctrl-only: handleWorkspaceShortcut
	// bails on metaKey, unlike handleMessageShortcut, which folds Meta into Ctrl.
	it('leaves Meta+N alone, since the workspace claim is Ctrl-only', () => {
		expect(press({ key: 'n', code: 'KeyN', metaKey: true })).toBe(false);
	});

	it('leaves Ctrl+Alt combinations alone — the app claims none of them', () => {
		expect(press({ key: 'f', code: 'KeyF', ctrlKey: true, altKey: true })).toBe(false);
	});

	it('ignores an untrusted keystroke entirely', () => {
		expect(press({ isTrusted: false, key: 'G', code: 'KeyG', ctrlKey: true, shiftKey: true })).toBe(
			false
		);
	});
});

describe('isMailFrameLinkMessage', () => {
	const valid: MailFrameLinkMessage = {
		__voxroxMailFrameLink: true,
		href: 'https://example.test/path'
	};

	it('accepts a well-formed link message', () => {
		expect(isMailFrameLinkMessage(valid)).toBe(true);
	});

	it.each([
		['null', null],
		['a string', 'https://example.test'],
		['missing marker', { href: 'https://example.test' }],
		['wrong marker', { ...valid, __voxroxMailFrameLink: false }],
		['non-string href', { ...valid, href: 42 }],
		['missing href', { __voxroxMailFrameLink: true }]
	])('rejects %s', (_label, data) => {
		expect(isMailFrameLinkMessage(data)).toBe(false);
	});
});

describe('isOpenableMailLink', () => {
	/*
	 * Passed explicitly everywhere below: the app origin decides half of these
	 * answers, and reading it from the test harness's own URL would make the
	 * cases depend on which port vitest happened to serve from.
	 */
	const appOrigin = 'https://app.test';

	it.each(['http://example.test', 'https://example.test/x', 'mailto:a@b.test', 'tel:+420123'])(
		'allows the safe scheme %s',
		(href) => {
			expect(isOpenableMailLink(href, appOrigin)).toBe(true);
		}
	);

	it.each([
		'javascript:alert(1)',
		'file:///etc/passwd',
		'about:srcdoc#section',
		'data:text/html,<script>alert(1)</script>',
		'vbscript:msgbox',
		'not a url',
		'#fragment'
	])('rejects the unsafe or non-openable value %s', (href) => {
		expect(isOpenableMailLink(href, appOrigin)).toBe(false);
	});

	/*
	 * What the frame actually posts for a relative href. A srcdoc document
	 * inherits the container's base URL rather than resolving against
	 * `about:srcdoc`, so these arrive already pointing at the app itself —
	 * verified in Chromium, and the reason the check is not protocol-only.
	 */
	it.each([
		['a bare placeholder anchor', 'https://app.test/mail/1/INBOX/msg-01#'],
		['an in-message anchor', 'https://app.test/mail/1/INBOX/msg-01#section'],
		['a relative href', 'https://app.test/foo'],
		['the app root', 'https://app.test/']
	])('refuses %s, which resolved onto the app origin', (_label, href) => {
		expect(isOpenableMailLink(href, appOrigin)).toBe(false);
	});

	it('still allows a real link to another host on the same scheme', () => {
		expect(isOpenableMailLink('https://example.test/app.test', appOrigin)).toBe(true);
	});

	it('falls back to the window origin when none is given', () => {
		expect(isOpenableMailLink(`${window.location.origin}/foo`)).toBe(false);
		expect(isOpenableMailLink('https://example.test/x')).toBe(true);
	});
});

describe('mailFrameKeyToEvent', () => {
	it('reconstructs a keydown carrying the forwarded modifiers', () => {
		const event = mailFrameKeyToEvent({
			__voxroxMailFrameKey: true,
			key: 'r',
			code: 'KeyR',
			ctrlKey: true,
			metaKey: false,
			altKey: false,
			shiftKey: true,
			repeat: true
		});
		expect(event.type).toBe('keydown');
		expect(event.key).toBe('r');
		expect(event.code).toBe('KeyR');
		expect(event.ctrlKey).toBe(true);
		expect(event.shiftKey).toBe(true);
		expect(event.altKey).toBe(false);
		// A held key stays a held key, so what acts once per press still does.
		expect(event.repeat).toBe(true);
		// Synthetic events are never trusted, so they cannot loop back through
		// the frame forwarder (which only relays isTrusted keystrokes).
		expect(event.isTrusted).toBe(false);
	});
});

describe('frame height reporting', () => {
	it('accepts what the forwarder posts', () => {
		expect(isMailFrameHeightMessage({ __voxroxMailFrameHeight: true, height: 1200 })).toBe(true);
	});

	it('rejects anything that is not that message', () => {
		expect(isMailFrameHeightMessage(null)).toBe(false);
		expect(isMailFrameHeightMessage({ height: 1200 })).toBe(false);
		expect(isMailFrameHeightMessage({ __voxroxMailFrameHeight: true })).toBe(false);
		expect(isMailFrameHeightMessage({ __voxroxMailFrameHeight: true, height: '1200' })).toBe(false);
		expect(isMailFrameHeightMessage({ __voxroxMailFrameHeight: 'yes', height: 1200 })).toBe(false);
	});

	it('keeps a plausible height, rounded', () => {
		expect(clampMailFramePrintHeight(1200)).toBe(1200);
		expect(clampMailFramePrintHeight(1200.6)).toBe(1201);
	});

	it('refuses what a hostile or broken body can post in place of a height', () => {
		// The number is authored by the mail, so every one of these is reachable.
		expect(clampMailFramePrintHeight(Number.NaN)).toBe(0);
		expect(clampMailFramePrintHeight(Number.POSITIVE_INFINITY)).toBe(0);
		expect(clampMailFramePrintHeight(-5000)).toBe(0);
		expect(clampMailFramePrintHeight(0)).toBe(0);
	});

	it('caps a height that would ask for a print of a few thousand sheets', () => {
		expect(clampMailFramePrintHeight(50_000_000)).toBe(MAX_MAIL_FRAME_PRINT_HEIGHT);
	});

	it('gives the frame a height only for the document that was measured', () => {
		const measured = { srcdoc: '<p>first</p>', height: 9000 };

		expect(printHeightFor(measured, '<p>first</p>')).toBe(9000);
		// The element is reused when another message is opened, so a measurement
		// that belongs to the previous body must not be applied to this one: it
		// prints blank sheets when the new message is shorter, and clips it when
		// it is longer, which is the failure this path exists to prevent.
		expect(printHeightFor(measured, '<p>second</p>')).toBe(0);
	});

	it('has nothing to give before the first frame has reported', () => {
		expect(printHeightFor(NO_MAIL_FRAME_PRINT_HEIGHT, '<p>first</p>')).toBe(0);
		expect(printHeightFor({ srcdoc: '<p>first</p>', height: 0 }, '<p>first</p>')).toBe(0);
	});

	it('measures the document from inside, because the parent cannot', () => {
		// The sandbox is opaque-origin on purpose, so scrollHeight is unreadable
		// from the parent; the pinned forwarder is what posts it out.
		expect(MAIL_FRAME_SCRIPT).toContain('__voxroxMailFrameHeight');
		expect(MAIL_FRAME_SCRIPT).toContain('scrollHeight');
	});

	/*
	 * The forwarder runs here against a document whose size the test sets, in a
	 * window that has its width from the start, as Edge has it in the later of the
	 * two states without a layout. The width in `size` is the body's. It runs with
	 * the timer in the test's hands and no ResizeObserver, which is what a frame
	 * off screen amounts to: the engine has one there and never runs it.
	 */
	function runForwarder(size: { height: number; width: number }) {
		const posted: number[] = [];
		const waits: number[] = [];
		let next: (() => void) | null = null;
		let onLoad = () => {};
		const root = {
			get scrollHeight() {
				return size.height;
			},
			get offsetWidth() {
				return size.width;
			}
		};
		new Function('window', 'document', 'setTimeout', MAIL_FRAME_SCRIPT)(
			{
				innerWidth: 638,
				addEventListener: (type: string, handler: () => void) => {
					if (type === 'load') onLoad = handler;
				},
				parent: {
					postMessage: (data: unknown) => {
						if (isMailFrameHeightMessage(data)) posted.push(data.height);
					}
				}
			},
			{ documentElement: root, body: root },
			(run: (...args: number[]) => void, wait: number, ...args: number[]) => {
				waits.push(wait);
				next = () => run(...args);
			}
		);
		onLoad();
		/** Runs the waiting timer; false when there is none. */
		const tick = () => {
			const run = next;
			next = null;
			run?.();
			return run !== null;
		};
		return { posted, waits, tick };
	}

	it('measures a document that has its size once, on load', () => {
		const { posted, tick } = runForwarder({ height: 466, width: 638 });
		expect(posted).toEqual([466]);
		expect(tick()).toBe(false);
	});

	// All three were measured: 801 is the height of text at no width, and 518 that
	// of the frame's box, which a document without a layout reports.
	it.each([0, 801, 518])(
		'reports nothing while the body has no width (height %i) and measures again until it has one',
		(early) => {
			const size = { height: early, width: 0 };
			const { posted, tick } = runForwarder(size);
			tick();
			expect(posted).toEqual([]);

			Object.assign(size, { height: 6264, width: 638 });
			tick();

			expect(posted).toEqual([6264]);
			expect(tick()).toBe(false);
		}
	);

	it('gives up after about the five seconds the print sheet waits', () => {
		const { posted, waits, tick } = runForwarder({ height: 0, width: 0 });
		while (tick()) {
			if (waits.length > 50) throw new Error('the forwarder never stops measuring');
		}
		const total = waits.reduce((sum, wait) => sum + wait, 0);
		expect(total).toBeGreaterThan(4500);
		expect(total).toBeLessThan(6500);
		expect(posted).toEqual([]);
		// A layout that comes late in the wait is still measured within it.
		expect(Math.max(...waits)).toBeLessThanOrEqual(320);
	});

	it('claims Ctrl+P inside the frame, as the app binds it', () => {
		// Same promise as Ctrl+R and Ctrl+F: the parent reacts to a synthetic
		// replay, so only the frame can cancel the genuine event.
		expect(MAIL_FRAME_SCRIPT).toContain('/^[kpmrfquy]$/i');
	});
});

/**
 * Builds the `srcdoc` for the message-body iframe and bridges keyboard
 * shortcuts back out of it.
 *
 * The body renders in a sandboxed iframe so hostile mail HTML cannot script
 * the app (Boundary 4 of the threat model). A pure `sandbox=""` frame, however,
 * is a keyboard black hole: a `keydown` inside a nested browsing context never
 * reaches the parent's global shortcut handler, so Delete, Ctrl+R, … are
 * silently swallowed while the user reads a message.
 *
 * Fix without weakening isolation: the frame gets `sandbox="allow-scripts"`
 * (scripts on, but NO `allow-same-origin` → the document stays in an opaque
 * origin with no access to the parent, cookies, storage, or same-origin
 * network) plus a `<meta>` CSP that allows exactly ONE script — this
 * first-party key forwarder, pinned by hash. Every other script (i.e. anything
 * the sanitizer ever missed in the mail body) is blocked by the hash mismatch,
 * so the body still cannot run its own code. The forwarder relays only genuine
 * (`isTrusted`) user keystrokes via `postMessage`; the parent re-dispatches them
 * as synthetic keydowns so the existing `handleGlobalKeydown` reacts.
 *
 * The same forwarder also relays body-link clicks: an opaque-origin
 * `sandbox="allow-scripts"` frame has no `allow-popups`, so a `target="_blank"`
 * link is blocked by the engine and clicking it does nothing. The forwarder
 * `preventDefault`s a genuine anchor click and posts the resolved `href` to the
 * parent, which validates it — the protocol, and that it leads out of the app
 * rather than back into it (see `isOpenableMailLink`) — and opens it in the OS
 * browser via `shell:allow-open`, restoring working links without granting the
 * frame any navigation or popup capability.
 *
 * The CSP hash is over the exact bytes of MAIL_FRAME_SCRIPT; mailFrame.test.ts
 * recomputes it so any edit to the script that forgets to update the hash (which
 * would silently break every shortcut) fails the build.
 *
 * The frame's own policy is not the only one. A `srcdoc` document also inherits
 * the policy of the page that embeds it, and the packaged app is served with
 * `app.security.csp` of tauri.conf.json, so whatever this frame is to run or
 * load has to be admitted there as well: the hash of the script, and `https:`
 * for the images the user asked for. Without them an installed app blocked both
 * while `tauri dev`, which gets no policy from Vite, worked. mailFrame.test.ts
 * holds the two policies together.
 */

import { ROOT_FONT_SIZE, type TextSize } from '#lib/stores/textSize.js';
import { REMOTE_IMAGE_ATTR, sanitizeMailHtml } from './content-sanitizer.js';

/**
 * The only script allowed to run inside the mail-body frame. Kept on one line
 * so its bytes — and therefore its CSP hash — are stable and easy to reproduce.
 * Forwards real keystrokes and body-link clicks to the parent; it can do nothing
 * else (opaque origin, `default-src 'none'`).
 *
 * It also has to cancel the browser default for the combinations the app claims,
 * and that is not something the parent can do for it. Relaying a keystroke means
 * the parent reacts to a *synthetic* replay, and `preventDefault` on a synthetic
 * event cancels nothing — the genuine event stayed in the frame, unprevented, so
 * the webview ran its own accelerator as well. With the reader's focus in the
 * body that made Ctrl+Shift+G both flag the message and open the webview's find
 * bar, which is what the reader actually heard; Ctrl+R, Ctrl+F and Ctrl+U shadow
 * reload, find and view-source the same way. `handleMessageShortcut` says it
 * consumes these keys "so the webview never reacts" — this is where that promise
 * is kept for the frame.
 *
 * The claimed set mirrors `handleGlobalKeydown`, and mirrors how it matches:
 * by `key` for the letters and by `code` for Ctrl+N and the workspace digits,
 * which must survive layouts whose top row types letters. Editing keys are
 * deliberately absent: Ctrl+C and Ctrl+A have to keep working on the message
 * text. Ctrl+Y, Redo in a text field, is not one here: the body is never
 * editable, and the app claims it for the workspace pane.
 *
 * Shift splits the set, because it splits it in the parent too. With Shift the
 * app claims only Ctrl+Shift+R (reply all), Ctrl+Shift+G (flag),
 * Ctrl+Shift+I (go to the Inbox) and Ctrl+Shift+W (go to the blocked-images
 * offer); without it, Ctrl+K, Ctrl+P, Ctrl+M, Ctrl+R, Ctrl+F, Ctrl+Q, Ctrl+U,
 * Ctrl+Y and the `code`-matched Ctrl+N and Ctrl+1-3 — every one of which
 * `handleGlobalKeydown` matches under `!event.shiftKey`. One letter list for
 * both cases therefore cancelled defaults the app never claims: while the
 * reading cursor was in the body,
 * Ctrl+G (find next) and Ctrl+Shift+F/Q/U/K/N/1-3 did nothing at all — the
 * frame swallowed them and the parent ignored the relay.
 *
 * Meta folds into Ctrl for the letters and not for the codes, again mirroring
 * the parent: `handleMessageShortcut` reads `ctrlKey || metaKey`, while
 * `handleWorkspaceShortcut` bails on `metaKey`.
 *
 * The last part measures the document for printing, at the widths the paper
 * gives it (MAIL_FRAME_PRINT_WIDTHS) and not at the one it has on screen: the
 * reading pane is wider or narrower than the paper, and a height taken there
 * cut the end of a long message or added blank sheets after it. The document is
 * given each width in turn and its own back before anything is painted, and the
 * scroll position too, which a shorter layout can move.
 *
 * Measuring once on `load` is not enough. The engine may run the frame in a
 * process of its own, where the document can load before the frame has been
 * given its size, and in that state it measures 0, or as tall as the frame's own
 * box. The body has no width then, so it is the one asked. And `load` waits for
 * every image, so one whose server never answers would leave the message without
 * a height. The document is therefore measured from `DOMContentLoaded` on, on a
 * timer, until it has been measured loaded, or for about five seconds, as long
 * as the print sheet waits. The `ResizeObserver` cannot stand in for the timer
 * in the print sheet: it runs with rendering, and a frame off screen is not
 * rendered.
 *
 * It also says when the focus comes to the document or leaves it, for the ring
 * the parent draws around the frame. The parent sees most of these moves by
 * itself, but not one between the frame and the outside of the page: Shift+Tab
 * past the start of the page lands in the body, and no event reaches the parent.
 *
 * And once, a moment after it has loaded, it says when it does not have the
 * focus. An engine that runs the frame in a process of its own, as Edge does,
 * at times loses the focus given to the frame while the document
 * was loading: the frame stays the parent's active element, and the keys go
 * nowhere. Only this document knows. Where the focus does arrive, it arrives
 * within some 30 ms of the load.
 *
 * Such an engine also steps over a document with nothing in it to focus: Tab
 * went past a message without a link, and nothing but a click led back into it.
 * So while the focus is elsewhere the body of such a message is a stop of its
 * own. It stops being one as the focus arrives, or the next Tab would find it
 * inside the message and stay there.
 */
export const MAIL_FRAME_SCRIPT =
	'window.addEventListener("keydown",function(e){if(!e.isTrusted)return;if(!e.altKey&&(e.ctrlKey||e.metaKey)&&(e.shiftKey?/^[rgiw]$/i.test(e.key):/^[kpmrfquy]$/i.test(e.key)||e.ctrlKey&&!e.metaKey&&/^(KeyN|Digit[123]|Numpad[123])$/.test(e.code)))e.preventDefault();window.parent.postMessage({__voxroxMailFrameKey:true,key:e.key,code:e.code,ctrlKey:e.ctrlKey,metaKey:e.metaKey,altKey:e.altKey,shiftKey:e.shiftKey,repeat:e.repeat},"*");});window.addEventListener("click",function(e){if(!e.isTrusted)return;var a=e.target.closest?e.target.closest("a[href]"):null;if(!a)return;e.preventDefault();window.parent.postMessage({__voxroxMailFrameLink:true,href:a.href},"*");});var _h="",_l=false;function _m(w){var e=document.documentElement;e.style.width=w+"px";return Math.max(e.scrollHeight,document.body.scrollHeight);}function _r(){var b=document.body,x,y,l,n,k;if(!b||!b.offsetWidth)return;x=window.scrollX;y=window.scrollY;l=document.readyState==="complete";n=[400,640,960].map(_m);document.documentElement.style.width="";if(window.scrollX!==x||window.scrollY!==y)window.scrollTo(x,y);k=n+"|"+l;if(k===_h)return;_h=k;_l=l;window.parent.postMessage({__voxroxMailFrameHeight:true,heights:n,loaded:l},"*");}function _t(d,s){_r();if(!_l&&s<4800)setTimeout(_t,d,Math.min(d*2,320),s+d);}window.addEventListener("DOMContentLoaded",function(){_t(10,0);if(window.ResizeObserver)new ResizeObserver(_r).observe(document.documentElement);});window.addEventListener("load",function(){_t(10,0);});function _f(){window.parent.postMessage({__voxroxMailFrameFocus:true},"*");}window.addEventListener("focus",_f);window.addEventListener("blur",_f);window.addEventListener("DOMContentLoaded",function(){setTimeout(function(){if(!document.hasFocus())window.parent.postMessage({__voxroxMailFrameFocus:true,lost:true},"*");},250);});function _b(){var b=document.body;if(!b)return;if(document.hasFocus())b.removeAttribute("tabindex");else if(!document.links.length)b.tabIndex=0;}window.addEventListener("focus",_b);window.addEventListener("blur",_b);window.addEventListener("DOMContentLoaded",_b);';

/** Base64 SHA-256 of MAIL_FRAME_SCRIPT — asserted in mailFrame.test.ts. */
export const MAIL_FRAME_SCRIPT_SHA256 = 'Ceeo07GvAbDdv0q27k+8o3ZeYckRYGaYiGMU+C3o4vE=';

/**
 * Base stylesheet for the mail body, one per text-size step. The sanitizer
 * strips every style element and attribute from the mail, so this is the ONLY
 * styling in the frame — and it deliberately stays light in both app themes:
 * mail HTML is authored against a white background, so rendering it on the
 * app's dark background makes default-black text unreadable. Colors are the hex
 * equivalents of the app's light-theme tokens (foreground, primary, border,
 * muted-foreground). Kept on one line so its bytes — and therefore its CSP hash
 * — stay stable.
 *
 * One per step because the frame is a document of its own: the root font size
 * the text-size setting puts on the app's `<html>` never reaches it, and the
 * body sat at 14px whatever the setting while the rest of the window grew. Each
 * style sets the frame's root to the app's value for its step and the body to
 * 0.875rem, which is the 14px the medium step always had. A frame carries one
 * of them, and its CSP admits that one only.
 *
 * The print rule keeps the scrollbar off the paper. A message longer than its
 * pane has one on screen and brought it to the print, where it took 15 pixels
 * from every line. The text wrapped into more lines than were measured for it,
 * so it still overflowed and the scrollbar stayed: the last lines were lost.
 */
const frameStyle = (rootFontSize: string) =>
	`:root{color-scheme:light;font-size:${rootFontSize}}body{margin:12px;background:#ffffff;color:#0b1219;font-family:system-ui,sans-serif;font-size:0.875rem;line-height:1.6;overflow-wrap:break-word}a{color:#00566b}img{max-width:100%;height:auto}table{max-width:100%;border-collapse:collapse}blockquote{margin:8px 0 8px 4px;padding-left:12px;border-left:3px solid #dae0e8;color:#4b5763}pre{white-space:pre-wrap}@media print{html{overflow:hidden}}`;

export const MAIL_FRAME_STYLE: Record<TextSize, string> = {
	small: frameStyle(ROOT_FONT_SIZE.small),
	medium: frameStyle(ROOT_FONT_SIZE.medium),
	large: frameStyle(ROOT_FONT_SIZE.large)
};

/** Base64 SHA-256 of each MAIL_FRAME_STYLE — asserted in mailFrame.test.ts. */
export const MAIL_FRAME_STYLE_SHA256: Record<TextSize, string> = {
	small: 'J4aX3ryRjIDQw3ulTuLtJ4K6qIbHik8Of0JvdYIvHOE=',
	medium: 'lmLMO2umoLVgm6bkski3atSFOCbsBGUR+x4UTBxyw6k=',
	large: 'eXvDNItJ3Mh3HtpM1cWHuNosmDKWNa1rssnB+jd9jXE='
};

/**
 * CSP enforced inside the frame: nothing loads by default, inline images stay
 * (the sanitizer already restricts them to `data:`), the only executable script
 * is the hash-pinned forwarder above, and the only stylesheet is the hash-pinned
 * base style — anything the sanitizer ever missed still cannot style or script
 * the frame.
 *
 * `img-src` is the ONLY direction that relaxes, and only when the user has
 * explicitly opted into loading remote images for the message (audit F2): it
 * then also allows `https:` so preserved `data-voxrox-remote-src` images can
 * load. Everything else — script/style/`default-src`, the opaque-origin sandbox
 * — stays locked; `http` (cleartext) images are never allowed.
 */
export function mailFrameCsp(loadRemoteImages = false, textSize: TextSize = 'medium'): string {
	const imgSrc = loadRemoteImages ? 'img-src data: https:' : 'img-src data:';
	return (
		`default-src 'none'; ${imgSrc}; script-src 'sha256-${MAIL_FRAME_SCRIPT_SHA256}'; ` +
		`style-src 'sha256-${MAIL_FRAME_STYLE_SHA256[textSize]}'; base-uri 'none'; form-action 'none'`
	);
}

/**
 * Promotes each preserved remote image (`data-voxrox-remote-src`) to a real
 * `src` on the already-sanitized body. Only called when the user has opted in;
 * re-parsing sanitized (script-free) HTML is safe.
 */
function promoteRemoteImages(sanitizedHtml: string): string {
	if (typeof DOMParser === 'undefined') return sanitizedHtml;
	const doc = new DOMParser().parseFromString(sanitizedHtml, 'text/html');
	doc.querySelectorAll(`img[${REMOTE_IMAGE_ATTR}]`).forEach((img) => {
		const url = img.getAttribute(REMOTE_IMAGE_ATTR);
		if (url) {
			img.setAttribute('src', url);
			img.removeAttribute(REMOTE_IMAGE_ATTR);
		}
	});
	return doc.body.innerHTML;
}

/**
 * Number of blocked remote images in the message (counted on the sanitized body
 * so it matches exactly what the frame would show). Drives the "N blocked
 * images" opt-in banner.
 */
export function countRemoteImages(rawHtml: string): number {
	if (typeof DOMParser === 'undefined') return 0;
	const doc = new DOMParser().parseFromString(sanitizeMailHtml(rawHtml), 'text/html');
	return doc.querySelectorAll(`img[${REMOTE_IMAGE_ATTR}]`).length;
}

/**
 * Wraps sanitized mail HTML into the full sandboxed document served via srcdoc.
 * `loadRemoteImages` promotes preserved remote images to real `src`s and relaxes
 * the frame CSP `img-src` to allow `https:`; a `no-referrer` meta keeps any such
 * load from leaking a referrer. `textSize` picks the base style (see
 * MAIL_FRAME_STYLE).
 */
export function buildMailFrameSrcdoc(
	rawHtml: string,
	opts: { loadRemoteImages?: boolean; textSize?: TextSize } = {}
): string {
	const loadRemoteImages = opts.loadRemoteImages ?? false;
	const textSize = opts.textSize ?? 'medium';
	let body = sanitizeMailHtml(rawHtml);
	if (loadRemoteImages) {
		body = promoteRemoteImages(body);
	}
	return (
		'<!doctype html><html><head><meta charset="utf-8">' +
		'<meta name="referrer" content="no-referrer">' +
		`<meta http-equiv="Content-Security-Policy" content="${mailFrameCsp(loadRemoteImages, textSize)}">` +
		`<style>${MAIL_FRAME_STYLE[textSize]}</style>` +
		`<script>${MAIL_FRAME_SCRIPT}</script>` +
		`</head><body>${body}</body></html>`
	);
}

/** Shape of the message the frame forwarder posts to the parent. */
export interface MailFrameKeyMessage {
	__voxroxMailFrameKey: true;
	key: string;
	code: string;
	ctrlKey: boolean;
	metaKey: boolean;
	altKey: boolean;
	shiftKey: boolean;
	/** A held key. The parent acts once on some keys (Ctrl+., Backspace). */
	repeat: boolean;
}

/** Narrowing guard for an untrusted `MessageEvent.data`. */
export function isMailFrameKeyMessage(data: unknown): data is MailFrameKeyMessage {
	if (typeof data !== 'object' || data === null) return false;
	const d = data as Record<string, unknown>;
	return (
		d.__voxroxMailFrameKey === true &&
		typeof d.key === 'string' &&
		typeof d.code === 'string' &&
		typeof d.ctrlKey === 'boolean' &&
		typeof d.metaKey === 'boolean' &&
		typeof d.altKey === 'boolean' &&
		typeof d.shiftKey === 'boolean' &&
		typeof d.repeat === 'boolean'
	);
}

/** Shape of the message the frame forwarder posts when a body link is clicked. */
export interface MailFrameLinkMessage {
	__voxroxMailFrameLink: true;
	href: string;
}

/** Narrowing guard for an untrusted `MessageEvent.data`. */
export function isMailFrameLinkMessage(data: unknown): data is MailFrameLinkMessage {
	if (typeof data !== 'object' || data === null) return false;
	const d = data as Record<string, unknown>;
	return d.__voxroxMailFrameLink === true && typeof d.href === 'string';
}

/**
 * Largest frame height the parent will adopt for printing.
 *
 * The number is measured and posted by the frame, which means it is authored by
 * the mail: a body can report whatever it likes. It buys nothing — the height
 * is applied only between `beforeprint` and `afterprint`, never to the pane on
 * screen — but an unclamped one would still let a message ask for a print of a
 * few thousand sheets. 20 000 CSS pixels is a little over twenty A4 pages of
 * body at the frame's 14px/1.6 type, which is longer than any mail that is
 * still a mail.
 */
export const MAX_MAIL_FRAME_PRINT_HEIGHT = 20_000;

/**
 * The widths a message body has on paper, in CSS pixels. The parent cannot know
 * the paper before the print dialog opens, and nothing can be measured once it
 * has, so the body gets one of these widths and the height measured at it. Which
 * one is up to the print rules in app.css, by the width of the paper: the first
 * for A5 or an enlarged print, the second for A4 and Letter, the third for the
 * same on their side. MAIL_FRAME_SCRIPT repeats the numbers, since it is pinned
 * by its bytes, and so does app.css; mailFrame.test.ts holds the three together.
 */
export const MAIL_FRAME_PRINT_WIDTHS = [400, 640, 960] as const;

/**
 * Shape of the message the frame forwarder posts once it has measured itself.
 *
 * The frame is the only thing that can measure it: the sandbox is opaque-origin
 * on purpose, so the parent cannot read `contentDocument.scrollHeight`. Nothing
 * new is granted by asking — the forwarder already posts to the parent, and a
 * body that got a script past the CSP hash could always have posted anything —
 * so, exactly as for keys and links, the parent treats this as untrusted input
 * and validates it.
 */
export interface MailFrameHeightMessage {
	__voxroxMailFrameHeight: true;
	/** One per MAIL_FRAME_PRINT_WIDTHS, in that order. */
	heights: number[];
	/** False while something in the document, an image, is still on its way. */
	loaded: boolean;
}

/**
 * Posted when the focus comes to the frame's document or leaves it. It does not
 * say which: the parent reads that from its own document, so all a message can
 * do is make it look again. `lost` says that the document has loaded and is
 * without the focus, which is wrong only where the frame is the parent's active
 * element; there the parent gives it once more.
 */
export interface MailFrameFocusMessage {
	__voxroxMailFrameFocus: true;
	lost?: true;
}

/** Narrowing guard for an untrusted `MessageEvent.data`. */
export function isMailFrameFocusMessage(data: unknown): data is MailFrameFocusMessage {
	if (typeof data !== 'object' || data === null) return false;
	return (data as Record<string, unknown>).__voxroxMailFrameFocus === true;
}

/** Narrowing guard for an untrusted `MessageEvent.data`. */
export function isMailFrameHeightMessage(data: unknown): data is MailFrameHeightMessage {
	if (typeof data !== 'object' || data === null) return false;
	const d = data as Record<string, unknown>;
	return (
		d.__voxroxMailFrameHeight === true &&
		typeof d.loaded === 'boolean' &&
		Array.isArray(d.heights) &&
		d.heights.length === MAIL_FRAME_PRINT_WIDTHS.length &&
		d.heights.every((height) => typeof height === 'number')
	);
}

/**
 * The height the parent will actually give the frame, or 0 for "keep the one it
 * has". Rejects what a hostile or broken body can post in place of a number:
 * NaN and the infinities, negatives and zero, and anything over the cap.
 */
export function clampMailFramePrintHeight(height: number): number {
	if (!Number.isFinite(height) || height <= 0) return 0;
	return Math.min(Math.round(height), MAX_MAIL_FRAME_PRINT_HEIGHT);
}

/** The heights of a frame's document, and the document they were measured on. */
export interface MailFramePrintHeights {
	srcdoc: string;
	/** One per MAIL_FRAME_PRINT_WIDTHS, clamped. */
	heights: number[];
}

/** Nothing measured yet. */
export const NO_MAIL_FRAME_PRINT_HEIGHTS: MailFramePrintHeights = { srcdoc: '', heights: [] };

/**
 * The style properties that give the frame its size on paper, by name, or null
 * for "keep the one it has". app.css reads them (`iframe[data-print-measured]`).
 *
 * A measurement belongs to the document it was taken on, and the frame gets a
 * new one whenever the remote images are loaded or the text size changes — the
 * element is reused, so nothing else marks the change. The new document
 * reports its own heights only once it has been parsed, and a print started in
 * that gap would otherwise stretch the new body to the previous document's:
 * blank sheets when it is shorter, and, when it is the longer of the two, the
 * clipped print this whole path exists to prevent.
 */
export function printHeightProperties(
	measured: MailFramePrintHeights,
	srcdoc: string
): Array<[name: string, value: string]> | null {
	if (measured.srcdoc !== srcdoc || measured.heights.length === 0) return null;
	if (measured.heights.some((height) => height <= 0)) return null;
	return MAIL_FRAME_PRINT_WIDTHS.map((width, i) => [
		`--mail-print-height-${width}`,
		`${measured.heights[i]}px`
	]);
}

/**
 * Protocols the parent will hand to the OS opener. Mirrors the sanitizer's
 * `allowedUriProtocols` (content-sanitizer.ts) so a forwarded href can only ever
 * reach `shell:allow-open` for the same safe schemes the body was allowed to
 * carry — never `file:`, `javascript:`, `about:srcdoc#…` fragments, or a custom
 * scheme, even if a compromised frame posted an arbitrary href.
 */
const OPENABLE_LINK_PROTOCOLS = new Set(['http:', 'https:', 'mailto:', 'tel:']);

/**
 * True when a forwarded body-link href is safe to open in the OS browser.
 *
 * The protocol allow-list is not enough on its own, because the href arrives
 * already resolved: the forwarder posts `a.href`, and a `srcdoc` document does
 * NOT resolve a relative href against `about:srcdoc` — it inherits the base URL
 * of the container document (HTML: fallback base URL). Verified in Chromium:
 * inside a `sandbox="allow-scripts"` srcdoc frame whose parent is
 * `https://host/mail/1/INBOX/msg-01`, `href="#"` arrives as
 * `https://host/mail/1/INBOX/msg-01#` and `href="/foo"` as `https://host/foo`.
 * Both carry an allowed protocol, so without the origin test below a bare
 * `href="#"` — what the decorative half of marketing mail is built from — would
 * hand the app's own URL to the OS browser, and a relative href would let a
 * message pick any path on the app origin to open there.
 *
 * Refusing the app's own origin is the whole fix, and it is also the honest
 * verdict: an in-message anchor has no target either, since the sanitizer keeps
 * no `id` on any element. `origin` is the opaque `"null"` for `mailto:` and
 * `tel:`, which therefore never collide with the app's.
 *
 * `appOrigin` is a parameter for the same reason `sanitizeMailHtml` takes one —
 * the check has to be testable without a window, and the two must agree on
 * which origin is "ours".
 */
export function isOpenableMailLink(href: string, appOrigin?: string): boolean {
	const ownOrigin =
		appOrigin ?? (typeof window === 'undefined' ? 'http://localhost' : window.location.origin);
	try {
		const url = new URL(href);
		return OPENABLE_LINK_PROTOCOLS.has(url.protocol) && url.origin !== ownOrigin;
	} catch {
		return false;
	}
}

/**
 * Rebuilds a synthetic `keydown` from a forwarded message. Dispatched on
 * `window` so the app's global handler treats it exactly like a keystroke that
 * happened in the app chrome. (Synthetic events have `isTrusted === false`, so
 * they can never loop back through the frame forwarder.)
 */
export function mailFrameKeyToEvent(message: MailFrameKeyMessage): KeyboardEvent {
	return new KeyboardEvent('keydown', {
		key: message.key,
		code: message.code,
		ctrlKey: message.ctrlKey,
		metaKey: message.metaKey,
		altKey: message.altKey,
		shiftKey: message.shiftKey,
		repeat: message.repeat,
		bubbles: true,
		cancelable: true
	});
}

import { landingTarget } from '#lib/landingFocus.js';

/**
 * Closing a message while the focus is in its body.
 *
 * The body is a frame, with a document of its own. When it is removed while it
 * has the focus, the browser tells assistive technology about the focus once
 * more, in a document that is already gone: NVDA said "unknown" before the row
 * the focus went to. Moving the focus in the same step as the removal does not
 * help, the browser reports the end of the frame first. So the frame outlives its
 * message until the focus has left it, and the row is all that is reported.
 */

/** Long enough for the browser to report a move of the focus. */
export const FOCUS_REPORT_MS = 60;

/** How long a list may take to claim the focus before the page's heading gets it. */
const HOLD_MS = 500;

const HELD = '[data-held-body]';

/**
 * Whether focus is only kept in the body of a message that has closed. Nobody has
 * placed it since, as when it is on `<body>`.
 */
export function isHeldBody(element: Element | null): boolean {
	return element?.closest(HELD) != null;
}

/**
 * Keeps the frame that has the focus, if it is a message's body, when the message
 * is removed right after this. `moveBefore` takes an element elsewhere without
 * loading a frame anew or dropping its focus.
 */
export function holdFocusedBody(): void {
	const frame = document.activeElement;
	if (!(frame instanceof HTMLIFrameElement) || !frame.closest('[data-print="document"]')) return;
	const holder = document.createElement('div');
	if (!('moveBefore' in holder)) return;
	holder.dataset.heldBody = '';
	holder.dataset.print = 'chrome';
	holder.style.cssText =
		'position:fixed;inset:0;overflow:hidden;opacity:0;pointer-events:none;z-index:-1';
	document.body.append(holder);
	holder.moveBefore(frame, null);

	const since = Date.now();
	const look = () => {
		if (document.activeElement === frame) {
			if (Date.now() - since < HOLD_MS) {
				setTimeout(look, FOCUS_REPORT_MS / 2);
				return;
			}
			landingTarget()?.focus({ preventScroll: true });
		}
		setTimeout(() => holder.remove(), FOCUS_REPORT_MS);
	};
	setTimeout(look, FOCUS_REPORT_MS / 2);
}

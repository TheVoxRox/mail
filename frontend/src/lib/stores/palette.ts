import { browser } from '$app/env';
import { get, writable } from 'svelte/store';
import { landingTarget } from '#lib/landingFocus.js';

const paletteOpenState = writable(false);

let previouslyFocusedElement: HTMLElement | null = null;
/** What `previouslyFocusedElement` stood in, the nearest first. */
let openerSurroundings: HTMLElement[] = [];

export const paletteOpen = {
	subscribe: paletteOpenState.subscribe
};

export function openPalette(): void {
	// Re-invoking Ctrl+K while the palette is open must not overwrite the
	// remembered focus target with the palette's own input — the dialog
	// unmounts on close, so the restore would silently drop focus to <body>.
	if (get(paletteOpenState)) return;
	if (browser && document.activeElement instanceof HTMLElement) {
		previouslyFocusedElement = document.activeElement;
		openerSurroundings = [];
		for (let e = previouslyFocusedElement.parentElement; e; e = e.parentElement) {
			openerSurroundings.push(e);
		}
	}
	paletteOpenState.set(true);
}

/**
 * Where focus goes when the element Ctrl+K was pressed on is gone: a deleted
 * row, or a button of the bulk bar. The list leaves the focus alone while a
 * dialog has it, so nothing else would take it off <body>. The Tab stop of the
 * nearest grid still there, else where a navigation lands.
 */
function besideOpener(): HTMLElement | null {
	// Unless a command has already given focus to something of the page.
	const active = document.activeElement;
	if (active && active !== document.body && !active.closest('[role="dialog"]')) return null;
	for (const element of openerSurroundings) {
		if (!element.isConnected) continue;
		const cell = element.querySelector<HTMLElement>('[data-cell-target][tabindex="0"]');
		if (cell) return cell;
	}
	return landingTarget();
}

/** The element Ctrl+K was pressed on, kept for the dialog's own close (below). */
let restoreTarget: HTMLElement | null = null;
/** Where focus lands after a page command, asked at the dialog's own close: closePaletteOnto. */
let landingOnClose: (() => HTMLElement | null) | null = null;

/**
 * When closing gives focus back to the element Ctrl+K was pressed on:
 *
 * - `now`: at once, and again as the dialog unmounts (below). Escape, and a
 *   command that has already run.
 * - `onUnmount`: only as the dialog unmounts, for a command that runs after
 *   the close and starts from there.
 *
 * A command that opens another page returns nothing: closePaletteOnto.
 */
export type PaletteFocusReturn = 'now' | 'onUnmount';

export function closePalette(options?: { returnFocus?: PaletteFocusReturn }): void {
	const returnFocus = options?.returnFocus ?? 'now';
	paletteOpenState.set(false);

	const target = previouslyFocusedElement;
	previouslyFocusedElement = null;
	restoreTarget = target;
	landingOnClose = null;
	if (returnFocus !== 'now' || !browser || !target) return;

	queueMicrotask(() => {
		// The target may have been removed while the palette was open
		// (e.g. the command deleted the focused row); focusing a detached
		// element is a silent no-op, so skip it instead of pretending.
		if (target.isConnected) target.focus();
	});
}

/**
 * Closes the palette after a command that opens another page (#1153): focus
 * goes from the input to `landing(opener)`, asked as the dialog unmounts.
 * Until then the dialog's focus trap takes back any focus outside it, so that
 * is the first moment the new page can have it. Null moves focus nowhere, for
 * a page that places focus itself once its data is in, or a dialog that took
 * it. `opener` is the element Ctrl+K was pressed on, for a command that
 * opened no page after all; after a new page it is no landing, as it left
 * with the old page, and focus given to it while it was about to go was
 * announced as a heading with no name (#1150).
 */
export function closePaletteOnto(
	landing: (opener: HTMLElement | null) => HTMLElement | null
): void {
	paletteOpenState.set(false);
	const opener = previouslyFocusedElement;
	previouslyFocusedElement = null;
	restoreTarget = null;
	landingOnClose = () => landing(opener);
}

/**
 * The palette dialog's close-autofocus. bits-ui moves focus once more when the
 * dialog's content unmounts, after the restore above, to whatever was focused
 * when its focus scope mounted. That is the element Ctrl+K was pressed on only
 * if the scope mounted before the palette's input took focus through its
 * autofocus; the other way round it is the input, which is gone a moment
 * later, and focus fell to <body>. The order is not ours to fix, so this
 * does bits-ui's move with the element meant: the one Ctrl+K was pressed on,
 * whether or not closePalette restored to it. A command that runs after the
 * close (`onUnmount`) starts from there as it always did, and printing relies
 * on it to leave focus where the palette was opened. After closePaletteOnto it
 * moves focus to the landing of the page the command opened.
 */
export function paletteCloseAutoFocus(event: Event): void {
	event.preventDefault();
	const target = landingOnClose
		? landingOnClose()
		: restoreTarget && !restoreTarget.isConnected
			? besideOpener()
			: restoreTarget;
	restoreTarget = null;
	openerSurroundings = [];
	landingOnClose = null;
	if (target?.isConnected) target.focus();
}

/**
 * Tells focus the app has yet to place from focus the user has already placed.
 *
 * A delete takes away the row focus was on, and the list puts focus on another
 * one once it has the rows to choose from. That can take a round trip to the
 * backend, and the user does not wait for it: focus is by then in the search
 * box, say, and a restore that lands anyway takes the rest of what they type
 * to the list.
 */
import { isHeldBody } from '#lib/mail/bodyFrameFocus.js';
import type { ListingContext } from '#lib/mail/currentListing.js';

/** Where the user was when the action that asks for the restore began. */
export interface FocusRestoreScope {
	/** The folder the list showed. */
	listing: ListingContext | null;
	/** What had focus. */
	focused: Element | null;
	/** The dialog or menu that was in, which hands focus back as it closes. */
	overlay: Element | null;
}

const OVERLAY = '[role="dialog"], [role="alertdialog"], [role="menu"]';

export function focusRestoreScope(listing: ListingContext | null): FocusRestoreScope {
	const focused = typeof document === 'undefined' ? null : document.activeElement;
	return { listing, focused, overlay: focused?.closest(OVERLAY) ?? null };
}

/** Whether the list on screen is of another folder than the one the action was taken in. */
export function isAnotherListing(
	scope: FocusRestoreScope | undefined,
	shown: ListingContext | null
): boolean {
	const taken = scope?.listing;
	if (!taken || !shown) return false;
	return taken.accountId !== shown.accountId || taken.folderName !== shown.folderName;
}

/** The dialog or menu `element` is in, unless it is only closing. */
function openOverlayOf(element: Element): Element | null {
	const overlay = element.closest(OVERLAY);
	return overlay?.getAttribute('data-state') === 'closed' ? null : overlay;
}

const TEXT_FIELD = 'input:not([type="checkbox"], [type="radio"], [type="button"]), textarea';

/**
 * Whether the user has since moved focus elsewhere, so that a restore into
 * `list` has to be dropped.
 *
 * Not told by the last key pressed: a screen reader moves focus with none the
 * page hears. Focus the app placed itself does not count. After a navigation
 * that is a heading or `<main>`, which no Tab reaches (`tabIndex` -1). As a
 * dialog or a menu closes it is the control that opened it, which cannot be
 * told from one the user went to, so there only a text field counts, where a
 * wrong restore costs what is being typed, and a dialog or a menu that is open:
 * focus taken out of it leaves it open behind the list.
 *
 * In the list itself the row the action took away is gone by the time of the
 * restore, so focus on a row there is the user's, unless `isPlaced` says the
 * list put it on that row.
 */
export function userHasMovedOn(
	scope: FocusRestoreScope | undefined,
	list: Element | null,
	isPlaced: (row: Element) => boolean = () => false
): boolean {
	const active = document.activeElement;
	if (!scope || !(active instanceof HTMLElement) || active === document.body) return false;
	if (active === scope.focused || isHeldBody(active)) return false;
	if (list?.contains(active)) {
		const row = active.closest('[role="row"]');
		return row !== null && !isPlaced(row);
	}
	const overlay = openOverlayOf(active);
	if (overlay) return overlay !== scope.overlay;
	if (active.matches(TEXT_FIELD) || active.isContentEditable) return true;
	return active.tabIndex >= 0 && !scope.overlay && active.closest(OVERLAY) === null;
}

/** Whether what had focus is gone and nothing has taken it since. */
export function isFocusNowhere(): boolean {
	const active = document.activeElement;
	return active === document.body || isHeldBody(active);
}

/**
 * Whether focus is nobody's, for a restore whose row is not in `list`: it fell
 * to `<body>`, or the app parked it on a heading meanwhile. Stricter than
 * `userHasMovedOn`, since such a restore has only a guess to offer: a control
 * that is still there keeps its focus, and so does anything when no scope says
 * where the user was.
 */
export function isFocusUnclaimed(
	scope: FocusRestoreScope | undefined,
	list: Element | null
): boolean {
	const active = document.activeElement;
	if (!active || active === document.body || isHeldBody(active)) return true;
	return scope !== undefined && active !== scope.focused && !userHasMovedOn(scope, list);
}

/**
 * `userHasMovedOn` for a list that keeps no scope: whether focus is on a
 * control outside `list`, where only the user can have put it.
 */
export function isFocusElsewhere(list: Element | null): boolean {
	if (list?.contains(document.activeElement)) return false;
	return userHasMovedOn({ listing: null, focused: null, overlay: null }, list);
}

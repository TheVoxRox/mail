/**
 * Tells focus the app has yet to place from focus the user has already placed.
 *
 * A delete takes away the row focus was on, and the list puts focus on another
 * one once it has the rows to choose from. That can take a round trip to the
 * backend, and the user does not wait for it: focus is by then in the search
 * box, say, and a restore that lands anyway takes the rest of what they type
 * to the list.
 */
import type { ListingContext } from '#lib/mail/currentListing.js';

/** Where the user was when the action that asks for the restore began. */
export interface FocusRestoreScope {
	/** The folder the list showed. */
	listing: ListingContext | null;
	/** What had focus. */
	focused: Element | null;
	/** It was in a dialog or a menu, which hands focus back as it closes. */
	inOverlay: boolean;
}

const OVERLAY = '[role="dialog"], [role="alertdialog"], [role="menu"]';

export function focusRestoreScope(listing: ListingContext | null): FocusRestoreScope {
	const focused = typeof document === 'undefined' ? null : document.activeElement;
	return { listing, focused, inOverlay: focused?.closest(OVERLAY) != null };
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

const TEXT_FIELD = 'input:not([type="checkbox"], [type="radio"], [type="button"]), textarea';

/**
 * Whether the user has since moved focus to somewhere outside `list`, so that
 * a restore into it has to be dropped.
 *
 * Not told by the last key pressed: a screen reader moves focus with none the
 * page hears. Focus the app placed itself does not count. After a navigation
 * that is a heading or `<main>`, which no Tab reaches (`tabIndex` -1). As a
 * dialog or a menu closes it is the control that opened it, which cannot be
 * told from one the user went to, so there only a text field counts, where a
 * wrong restore costs what is being typed.
 */
export function userHasMovedOn(
	scope: FocusRestoreScope | undefined,
	list: Element | null
): boolean {
	const active = document.activeElement;
	if (!scope || !(active instanceof HTMLElement) || active === document.body) return false;
	if (active === scope.focused || list?.contains(active)) return false;
	if (active.matches(TEXT_FIELD) || active.isContentEditable) return true;
	return active.tabIndex >= 0 && !scope.inOverlay && active.closest(OVERLAY) === null;
}

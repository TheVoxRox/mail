/**
 * Store for the currently selected message – holds the detail (headers +
 * attachments) and the content (HTML/plain), fetched together. A simple LRU
 * cache for detail/content enables fast switching between messages.
 */

import { get, writable } from 'svelte/store';
import { getMessageContent, getMessageDetail } from '#lib/api/mailRead.js';
import { ApiError } from '#lib/api/client.js';
import { toError } from '#lib/api/errors.js';
import type { FocusRestoreScope } from '#lib/mail/focusOrigin.js';
import { reloadCurrentPage } from '#lib/stores/messages.js';
import type { MailContentResponse, MailDetailResponse } from '#lib/types.js';

const CACHE_LIMIT = 30;

export interface SelectedMessage {
	stableId: string;
	detail: MailDetailResponse | null;
	content: MailContentResponse | null;
	loading: boolean;
	error: Error | null;
	/** The message no longer exists under this id (404) — a "ghost" from a stale list. */
	notFound: boolean;
	/**
	 * The detail on show is the cached copy of an earlier open, and the backend
	 * is being asked for it again (#1114). What it says about the flags may still
	 * change, so opening the message decides nothing from it until this clears.
	 * Absent means false.
	 */
	revalidating?: boolean;
}

export const selectedMessage = writable<SelectedMessage | null>(null);

/**
 * Where the message list should put focus after a mutation took away the
 * control the user was on.
 *
 * `row` names a message to land on: the flat list's neighbouring row, and in
 * the grouped list the conversation that message represents. `conversation` is
 * the grouped list's own shape — a thread survives a delete whenever another of
 * its messages is still in the folder, and then it is the row the user was
 * reading, but which message represents it has changed, so it is named by
 * thread and carries a neighbouring row for when it does not survive.
 * `emptied` says the page has no rows left. In a folder with no more mail the
 * empty-state message is then the only place focus can go — without it focus
 * would fall to `<body>`. Otherwise another page takes its place, and `fromPage`,
 * the page that was emptied, says which of its rows is next to the one that
 * went (`rowAfterEmptiedPage`).
 */
export type ListFocusTarget =
	| { kind: 'row'; stableId: string }
	| { kind: 'conversation'; threadId: string; fallbackStableId: string | null; fromPage: number }
	| { kind: 'emptied'; fromPage: number };

/** A request without a scope is honoured wherever the user is. */
export type ListFocusRestore = ListFocusTarget & { scope?: FocusRestoreScope };

export const listFocusRestore = writable<ListFocusRestore | null>(null);

const detailCache = new Map<string, MailDetailResponse>();
const contentCache = new Map<string, MailContentResponse>();

function touch<T>(cache: Map<string, T>, key: string, value: T) {
	cache.delete(key);
	cache.set(key, value);
	while (cache.size > CACHE_LIMIT) {
		const oldest = cache.keys().next().value;
		if (oldest === undefined) break;
		cache.delete(oldest);
	}
}

let currentToken = 0;

export function clearSelection(): void {
	currentToken++;
	selectedMessage.set(null);
}

export function requestListFocusRestore(stableId: string, scope?: FocusRestoreScope): void {
	listFocusRestore.set({ kind: 'row', stableId, scope });
}

/** The grouped list's restore request — see {@link ListFocusRestore}. */
export function requestConversationFocusRestore(
	threadId: string,
	fallbackStableId: string | null,
	fromPage: number,
	scope?: FocusRestoreScope
): void {
	listFocusRestore.set({ kind: 'conversation', threadId, fallbackStableId, fromPage, scope });
}

/** The mutation removed the last row of the page `fromPage` — see {@link ListFocusRestore}. */
export function requestEmptyListFocus(fromPage = 0, scope?: FocusRestoreScope): void {
	listFocusRestore.set({ kind: 'emptied', fromPage, scope });
}

export function clearListFocusRestore(): void {
	listFocusRestore.set(null);
}

export async function selectMessage(stableId: string): Promise<void> {
	const token = ++currentToken;
	const detailCached = detailCache.get(stableId) ?? null;
	const contentCached = contentCache.get(stableId) ?? null;

	selectedMessage.set({
		stableId,
		detail: detailCached,
		content: contentCached,
		loading: !detailCached || !contentCached,
		error: null,
		notFound: false,
		revalidating: detailCached !== null
	});

	// Both requests start at once: the detail is read from the local database and
	// the content is the body, fetched from the mail server when it is not cached,
	// so the header does not wait for the body. The store still takes them in that
	// order, so the body never shows under a header that is not there yet.
	const detailRequest = detailCached ? Promise.resolve(detailCached) : getMessageDetail(stableId);
	const contentRequest = contentCached
		? Promise.resolve(contentCached)
		: getMessageContent(stableId);
	// A failed body is handled below, once the detail has settled; until then this
	// keeps it from being reported as unhandled. When the detail fails as well,
	// the detail's error is the one that counts.
	void contentRequest.catch(() => undefined);
	if (detailCached) void revalidateCachedDetail(stableId, detailCached, token);

	try {
		const detail = await detailRequest;
		if (!detailCached) touch(detailCache, stableId, detail);
		if (token !== currentToken) return;

		// A cached detail went into the store above. Writing it again could only
		// undo a newer copy put there since: the revalidation's, or a flag change.
		if (!detailCached) {
			selectedMessage.update((s) => (s && s.stableId === stableId ? { ...s, detail } : s));
		}

		const content = await contentRequest;
		if (!contentCached) touch(contentCache, stableId, content);
		if (token !== currentToken) return;

		selectedMessage.update((s) =>
			s && s.stableId === stableId ? { ...s, content, loading: false } : s
		);
	} catch (err) {
		if (token !== currentToken) return;
		// A 404 means the message no longer exists under this id — typically a
		// "ghost" left in a stale list after the folder was re-synced. Recover
		// gracefully instead of wedging on a raw error: drop it from the cache,
		// reload the list so the stale row disappears, and flag notFound so the
		// detail pane shows a friendly "no longer available" notice.
		if (err instanceof ApiError && err.status === 404) {
			invalidateMessage(stableId);
			void reloadCurrentPage();
			selectedMessage.update((s) =>
				s && s.stableId === stableId
					? { ...s, detail: null, content: null, error: null, notFound: true, loading: false }
					: s
			);
			return;
		}
		const error = toError(err);
		selectedMessage.update((s) =>
			s && s.stableId === stableId ? { ...s, error, loading: false } : s
		);
	}
}

/**
 * Asks for the detail of a message that was opened from the cache again, and
 * puts the answer in place of the cached copy when the two differ.
 *
 * The cache hears only of the app's own changes to a message. A flag another
 * client changed reaches the list through sync, but the cached detail went on
 * saying what it said when the message was first opened — and opening a
 * message decides from the detail whether to mark it read, so a message marked
 * unread in webmail stayed unread however often it was reopened (#1114). The
 * cached copy is still what the pane shows at once; the detail is read from the
 * local database, so asking again costs one local request.
 */
async function revalidateCachedDetail(
	stableId: string,
	cached: MailDetailResponse,
	token: number
): Promise<void> {
	// On a failure the cached copy stays, as it did before this request existed.
	const fresh = await getMessageDetail(stableId).catch(() => null);
	const replaces =
		fresh !== null &&
		// The app changed the message while the request was out: a flag change
		// patches the cached copy or drops it. That change is newer than whatever
		// this request read, whichever of the two the backend answered first.
		detailCache.get(stableId) === cached &&
		// Nothing changed: the pane keeps the object it has and renders nothing again.
		JSON.stringify(fresh) !== JSON.stringify(cached);
	if (replaces) touch(detailCache, stableId, fresh);
	// The open that asked is settled whatever the answer: the copy on show is now
	// the one its mark-as-read may decide from. An open since has its own request.
	const settles = token === currentToken;
	selectedMessage.update((s) => {
		if (!s) return s;
		// The pane takes the answer only while it still shows that copy: not once
		// another message is open.
		const detail = replaces && s.detail === cached ? fresh : s.detail;
		return { ...s, detail, revalidating: settles ? false : s.revalidating };
	});
}

/**
 * Asks again for the detail of the open message, after a sync changed the
 * folder it is in, and shows the answer when it differs.
 *
 * Another client's change reaches the list when a sync event reloads it, and
 * the open message has to follow, or the pane and the list disagree about it:
 * the toolbar offered "mark as unread" on a message the list read as unread,
 * pressing it asked for the state it already had, and the folder badge counted
 * that as a change. The detail is read from the local database, so this costs
 * one local request per event.
 *
 * The answer is dropped when the pane no longer shows what it showed when the
 * request left: another message is open, or the app changed this one since,
 * and that change is newer than whatever the request read. Opening the message
 * decided once whether to mark it read, so a message another client marked
 * unread stays unread here until the user opens it again (MessageDetail).
 */
export async function refreshSelectedDetail(): Promise<void> {
	const open = get(selectedMessage);
	const shown = open?.detail;
	if (!open || !shown) return;
	const { stableId } = open;
	const fresh = await getMessageDetail(stableId).catch(() => null);
	if (fresh === null || JSON.stringify(fresh) === JSON.stringify(shown)) return;
	let taken = false;
	selectedMessage.update((s) => {
		if (!s || s.detail !== shown) return s;
		taken = true;
		return { ...s, detail: fresh };
	});
	if (taken) touch(detailCache, stableId, fresh);
}

/** Invalidates the cache for a message (e.g. after a flag change reflected in detail). */
export function invalidateMessage(stableId: string): void {
	detailCache.delete(stableId);
	contentCache.delete(stableId);
}

/**
 * Forgets the cached bodies of one sender's messages, so the next open asks
 * the backend again.
 *
 * A cached body carries `remoteImagesAllowedForSender` as it was when the body
 * was fetched. Trusting a sender, or taking that trust back in the account
 * settings, changes the answer for every message of theirs at once, and a
 * message reopened from the cache would go on acting on the old one: images
 * loading by themselves from a sender the user had just removed, for as long
 * as the entry stayed in the cache. Dropped rather than patched, because the
 * flag is the backend's to derive — it depends on the account and on the
 * folder's role, and a cached body knows neither.
 */
export function forgetContentFromSender(senderEmail: string): void {
	const sender = senderEmail.trim().toLowerCase();
	for (const [stableId, content] of contentCache) {
		// Optional on the wire (see schema.d.ts), whatever types.ts promises.
		const cachedSender: string | undefined = content.senderEmail;
		if ((cachedSender ?? '').trim().toLowerCase() === sender) contentCache.delete(stableId);
	}
}

export function patchSelectedMessageDetail(
	stableId: string,
	patch: Partial<MailDetailResponse>
): void {
	const cachedDetail = detailCache.get(stableId);
	if (cachedDetail) {
		touch(detailCache, stableId, {
			...cachedDetail,
			...patch
		});
	}

	selectedMessage.update((state) => {
		if (!state || state.stableId !== stableId || !state.detail) return state;
		const detail = {
			...state.detail,
			...patch
		};
		touch(detailCache, stableId, detail);
		return {
			...state,
			detail
		};
	});
}

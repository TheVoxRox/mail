/**
 * Keeps a folder's unread count in step with what the user does to messages.
 *
 * The backend sends no folder event for a message read or marked here, and its
 * folder listing lags behind such a change, so the count on screen is shifted
 * by what is known locally and the next sync event reconciles it. Without the
 * shift, a folder kept counting a message as unread after it was read, in the
 * folder pane, in the heading and in the tray icon's tooltip.
 */
import { get } from 'svelte/store';
import { currentListingContext } from '#lib/mail/currentListing.js';
import { conversationsState } from '#lib/stores/conversations.js';
import { adjustFolderUnread } from '#lib/stores/folders.js';
import { messagesState } from '#lib/stores/messages.js';
import { searchState } from '#lib/stores/search.js';
import { selectedMessage } from '#lib/stores/selectedMessage.js';

export interface FolderMessages {
	accountId: number;
	folderName: string;
	ids: ReadonlySet<string>;
}

/**
 * Whether a message is read, from whatever holds its state; `undefined` when
 * nothing does, so an unknown message never moves a folder's count.
 *
 * The open detail answers first. It is the copy the app keeps patched — opening
 * a message marks it read through `patchSelectedMessageDetail` — while a
 * grouped row is never patched locally, so trusting the row would subtract a
 * message that had already been counted as read the moment it was opened.
 */
function knownSeen(stableId: string): boolean | undefined {
	const open = get(selectedMessage);
	if (open?.stableId === stableId && open.detail) return Boolean(open.detail.seen);
	const messages = get(messagesState);
	if (messages.status === 'ready') {
		const row = messages.page.content.find((message) => message.stableId === stableId);
		if (row) return Boolean(row.seen);
	}
	const conversations = get(conversationsState);
	if (conversations.status === 'ready') {
		const row = conversations.page.content.find((entry) => entry.latest.stableId === stableId);
		if (row) return Boolean(row.latest.seen);
	}
	const search = get(searchState);
	if (search.status === 'ready') {
		const row = search.page.content.find((message) => message.stableId === stableId);
		if (row) return Boolean(row.seen);
	}
	return undefined;
}

/**
 * Those of the messages that are read, or unread, by the folder whose count
 * they belong to. Take it before the change: afterwards the rows are gone or
 * already say the new state.
 *
 * A message counts in the folder it is in, not in the one being listed: opened
 * from the search results it is often in another, and deleting it there took
 * one off the badge of the folder last looked at.
 */
export function messagesByFolder(
	stableIds: readonly string[],
	state: 'read' | 'unread'
): FolderMessages[] {
	const listing = currentListingContext();
	const open = get(selectedMessage);
	const search = get(searchState);
	const found = new Map<string, { accountId: number; folderName: string; ids: Set<string> }>();
	for (const id of stableIds) {
		if (knownSeen(id) !== (state === 'read')) continue;
		const openFolder = open?.stableId === id ? open.detail?.folderName : undefined;
		const result =
			search.status === 'ready'
				? { row: search.page.content.find((row) => row.stableId === id), context: search.context }
				: undefined;
		// The results can be of an account whose folders were never listed.
		const accountId = result?.row ? result.context.accountId : listing?.accountId;
		const folderName = openFolder || result?.row?.folderName || listing?.folderName;
		if (accountId === undefined || !folderName) continue;
		const key = `${accountId}/${folderName}`;
		const entry = found.get(key) ?? { accountId, folderName, ids: new Set<string>() };
		entry.ids.add(id);
		found.set(key, entry);
	}
	return [...found.values()];
}

/**
 * Moves each folder's count by its messages that the change went through for.
 * A folder none of them is in is left alone: a zero adjustment writes the
 * folder list back unchanged, which redraws the sidebar for no news.
 */
export function shiftFolderUnread(
	folders: readonly FolderMessages[],
	changedIds: readonly string[],
	by: 1 | -1
): void {
	for (const { accountId, folderName, ids } of folders) {
		const changed = changedIds.filter((id) => ids.has(id)).length;
		if (changed > 0) adjustFolderUnread(accountId, folderName, by * changed);
	}
}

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
import { memberRowsArrived } from '#lib/mail/memberRows.js';
import { conversationsState } from '#lib/stores/conversations.js';
import { adjustFolderUnread } from '#lib/stores/folders.js';
import { messagesState } from '#lib/stores/messages.js';
import { searchState } from '#lib/stores/search.js';
import { selectedMessage } from '#lib/stores/selectedMessage.js';

/** A folder, and which of its messages are unread. */
export interface ListedUnread {
	accountId: number;
	folderName: string;
	unreadIds: readonly string[];
}

/** What a folder's count holds of a message that is being changed. */
interface Counted {
	accountId: number;
	folderName: string;
	unread: boolean;
	gone: boolean;
	/** The changes that are running for the message. */
	changes: number;
	/** When the first of them began. */
	since: number;
	/** What took its place when it was no longer waited for. */
	replacedBy?: Counted;
}

/**
 * How long a change of a message is waited for. The backend answers from its
 * own database, in far less, and a request has no timeout: one that is never
 * answered must not decide about the message until the app is restarted.
 */
export const CHANGE_ANSWER_MS = 30_000;

/**
 * The messages being changed, by what the counts hold of them.
 *
 * Two changes of one message can run at once: opening a message marks it read
 * by itself and the user deletes it meanwhile, or presses Ctrl+Q twice. Each
 * then found the message unread as it began and took it off the count, which
 * ended one too low. Here the second finds what the first has done to it.
 */
const changing = new Map<string, Counted>();

/** One change of some messages, from before its requests until the rows say it. */
export interface UnreadChange {
	/** It went through for this message. In the order the answers come. */
	done(stableId: string): void;
	/** Moves the counts on screen by what went through so far. */
	apply(): void;
	/**
	 * Applies, and lets the messages go once whatever lists them says the new
	 * state: at once, or after the reload of the conversations that brings it and
	 * the fetch of the messages under them.
	 */
	end(reload?: Promise<void> | void): void;
}

/**
 * Starts a change of the messages to read or unread, or their removal. Before
 * the requests: afterwards the rows are gone or already say the new state.
 *
 * `listed` is what a list knows of its messages that no store holds: the
 * members of a conversation. Without it each message is looked up.
 */
export function beginUnreadChange(
	stableIds: readonly string[],
	to: 'read' | 'unread' | 'gone',
	listed?: ListedUnread
): UnreadChange {
	const mine = new Map<string, Counted>();
	for (const id of new Set(stableIds)) {
		const running = changing.get(id);
		const answers = running && Date.now() - running.since <= CHANGE_ANSWER_MS;
		const counted = answers ? running : countedNow(id, listed);
		if (!counted) continue;
		if (running && running !== counted) running.replacedBy = counted;
		counted.changes++;
		changing.set(id, counted);
		mine.set(id, counted);
	}
	const shifts = new Map<string, { accountId: number; folderName: string; by: number }>();

	const release = () => {
		for (const [id, counted] of mine) {
			if (--counted.changes === 0 && changing.get(id) === counted) changing.delete(id);
		}
		mine.clear();
	};
	const apply = () => {
		for (const { accountId, folderName, by } of shifts.values()) {
			// A zero adjustment would redraw the sidebar for no news.
			if (by !== 0) adjustFolderUnread(accountId, folderName, by);
		}
		shifts.clear();
	};
	return {
		done(stableId) {
			let counted = mine.get(stableId);
			// Answered late: whoever did not wait for it counts from here on.
			while (counted?.replacedBy) counted = counted.replacedBy;
			if (!counted || counted.gone) return;
			const unread = to === 'unread';
			const by = Number(unread) - Number(counted.unread);
			counted.unread = unread;
			counted.gone = to === 'gone';
			const { accountId, folderName } = counted;
			const key = `${accountId}/${folderName}`;
			const shift = shifts.get(key) ?? { accountId, folderName, by: 0 };
			shift.by += by;
			shifts.set(key, shift);
		},
		apply,
		end(reload) {
			apply();
			if (reload) void reload.then(memberRowsArrived).finally(release);
			else release();
		}
	};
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
 * What the count of its folder holds of a message that nothing is changing, or
 * `undefined` when that is not known.
 *
 * A message counts in the folder it is in, not in the one being listed: opened
 * from the search results it is often in another, and deleting it there took
 * one off the badge of the folder last looked at.
 */
function countedNow(id: string, listed: ListedUnread | undefined): Counted | undefined {
	const since = Date.now();
	if (listed) {
		const { accountId, folderName, unreadIds } = listed;
		return {
			accountId,
			folderName,
			unread: unreadIds.includes(id),
			gone: false,
			changes: 0,
			since
		};
	}
	const seen = knownSeen(id);
	if (seen === undefined) return undefined;
	const listing = currentListingContext();
	const open = get(selectedMessage);
	const search = get(searchState);
	const openFolder = open?.stableId === id ? open.detail?.folderName : undefined;
	const result =
		search.status === 'ready'
			? { row: search.page.content.find((row) => row.stableId === id), context: search.context }
			: undefined;
	// The results can be of an account whose folders were never listed.
	const accountId = result?.row ? result.context.accountId : listing?.accountId;
	const folderName = openFolder || result?.row?.folderName || listing?.folderName;
	if (accountId === undefined || !folderName) return undefined;
	return { accountId, folderName, unread: !seen, gone: false, changes: 0, since };
}

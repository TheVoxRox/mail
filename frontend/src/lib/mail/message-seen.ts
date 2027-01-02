import { setMessageFlag } from '#lib/api/mailAction.js';
import { groupedListingIsShowing } from '#lib/mail/currentListing.js';
import { beginUnreadChange } from '#lib/mail/folderUnread.js';
import { reloadCurrentConversationsPage } from '#lib/stores/conversations.js';
import { markSeenLocally } from '#lib/stores/messages.js';
import { markSearchResultSeenLocally } from '#lib/stores/search.js';
import {
	invalidateMessage,
	patchSelectedMessageDetail,
	type SelectedMessage
} from '#lib/stores/selectedMessage.js';

export type MessageSeenTracker = {
	selectedStableId: string | null;
	/**
	 * The message this open has decided about: marked read for having been
	 * opened, or found read and left alone. See {@link seenDecisionDue}.
	 */
	seenDecidedFor: string | null;
};

export function resetSeenTrackerForSelection(
	nextStableId: string | null,
	tracker: MessageSeenTracker
): MessageSeenTracker {
	if (nextStableId === tracker.selectedStableId) {
		return tracker;
	}

	// A different message is open now, so what the user asked for about the last
	// one is spent — and whatever was once recorded about this one belongs to an
	// earlier open of it, not to this one.
	if (tracker.selectedStableId !== null) overruled.delete(tracker.selectedStableId);
	if (nextStableId !== null) overruled.delete(nextStableId);

	return {
		selectedStableId: nextStableId,
		seenDecidedFor: null
	};
}

/**
 * Whether opening the message is due to decide about its read state: mark it
 * read when the detail says unread, leave it when read.
 *
 * Once per open, from the first detail the open settles on. A cached copy is
 * not that detail while the backend is asked for it again: a message another
 * client marked unread reads as read there (#1114). And once decided, a later
 * copy does not decide again: the open message is refreshed when a sync changes
 * its folder, and a message another client marked unread while it was open
 * would otherwise be marked read again at once, behind the user's back. The
 * user's own way back is opening it again, or the toolbar.
 */
export function seenDecisionDue(
	message: SelectedMessage | null,
	tracker: Pick<MessageSeenTracker, 'seenDecidedFor'>
): message is SelectedMessage & { detail: NonNullable<SelectedMessage['detail']> } {
	return Boolean(
		message?.detail && !message.revalidating && tracker.seenDecidedFor !== message.stableId
	);
}

/**
 * Messages whose read state the user set while this module was marking them
 * read for having been opened, and what they asked for.
 *
 * Opening a message marks it read by itself, and that request is in flight for
 * as long as the backend takes. A user acting inside that window is acting on
 * the newer intention, so this records it rather than letting the open's own
 * request settle over it.
 */
const overruled = new Map<string, boolean>();

/**
 * Records that the user set the read state of `stableId` themselves, which the
 * open's own mark-as-read then yields to — whether it has already left the
 * ground or has not started yet. Called by every path that sets the flag on the
 * user's behalf; it costs one map entry for a message nobody is opening, and
 * the entry is dropped when the selection moves.
 */
export function overruleAutoMarkSeen(stableId: string, seen: boolean): void {
	overruled.set(stableId, seen);
}

export async function markMessageSeen(stableId: string): Promise<void> {
	/*
	 * The user got there first: they asked for unread before this open's own
	 * mark-as-read left the ground. Sending it would be asking the backend for
	 * the opposite of the newer intention, and the answer would then be written
	 * over their state on screen.
	 */
	if (overruled.get(stableId) === false) return;

	const change = beginUnreadChange([stableId], 'read');
	try {
		await setMessageFlag(stableId, 'seen', true);
	} catch (err) {
		change.end();
		throw err;
	}
	const asked = overruled.get(stableId);
	overruled.delete(stableId);

	if (asked !== false) {
		change.done(stableId);
		markSeenLocally(stableId, true);
		markSearchResultSeenLocally(stableId, true);
		patchSelectedMessageDetail(stableId, { seen: true });
		invalidateMessage(stableId);
		/*
		 * The flat list is patched in place above. The conversation list has no
		 * patch (see groupedListingIsShowing): a conversation row counts its
		 * unread members, and only the backend knows which of them this folder's
		 * row counted. Its row kept counting a message read this way as unread
		 * until the next sync event (#1108), so it refetches, as after the grouped
		 * view's own actions. The listing is local data on the backend, with no
		 * sync behind it, and is not awaited: the pane already shows the message.
		 */
		change.end(groupedListingIsShowing() ? reloadCurrentConversationsPage() : undefined);
		return;
	}
	// It ends unread, and their request counts it if the folder did not.
	change.end();

	/*
	 * The user asked for unread while this was in flight. Their request and this
	 * one are on their own connections, so theirs may have reached the backend
	 * first and the flag would settle on what the open did rather than on what
	 * they asked for. Re-sent now that this one has landed, which orders it
	 * last. The local state already says unread — their path wrote it — so this
	 * only reconciles the server, and the cache entry goes with it.
	 */
	await setMessageFlag(stableId, 'seen', false);
	invalidateMessage(stableId);
}

/**
 * Mailbox facade — owns the optimistic pipeline for message mutations.
 *
 * Unifies single + bulk operations under one path (executeBulkMessageAction)
 * and centralises "after mutation" side-effects: local cache, invalidation
 * of the selected message, folder refresh, navigation away from a
 * deleted/moved message and toast. Callers (`mail/actions.ts`,
 * `commands/*`) should not orchestrate these steps manually.
 */
import { goto } from '$app/navigation';
import { get } from 'svelte/store';
import { deleteMessage, moveMessage, setMessageFlag } from '#lib/api/mailAction.js';
import { getMessageDetail } from '#lib/api/mailRead.js';
import { folders as folderList, adjustFolderUnread } from '#lib/stores/folders.js';
import { searchState } from '#lib/stores/search.js';
import { conversationsState, reloadCurrentConversationsPage } from '#lib/stores/conversations.js';
import { confirmAction } from '#lib/stores/confirmDialog.js';
import {
	clearSelection,
	invalidateMessage,
	patchSelectedMessageDetail,
	requestConversationFocusRestore,
	requestEmptyListFocus,
	requestListFocusRestore,
	selectedMessage,
	type ListFocusTarget
} from '#lib/stores/selectedMessage.js';
import {
	markSeenLocally,
	patchMessageLocally,
	removeMessageLocally,
	type MessagesState,
	messagesState
} from '#lib/stores/messages.js';
import { dropFromMessageSelection } from '#lib/stores/messageSelection.js';
import { _ } from '#lib/i18n/index.js';
import { pushErrorToast } from '#lib/api/errors.js';
import {
	currentFolderHref,
	currentListingContext,
	groupedListingIsShowing,
	listingContexts
} from '#lib/mail/currentListing.js';
import { closeOpenDetail } from '#lib/mail/detailHost.js';
import { focusRestoreScope, type FocusRestoreScope } from '#lib/mail/focusOrigin.js';
import { folderLabel } from '#lib/mail/folderLabel.js';
import { overruleAutoMarkSeen } from '#lib/mail/message-seen.js';
import { announcePolite, pushToast } from '#lib/stores/toasts.js';
import type { MailDetailResponse } from '#lib/types.js';

interface BulkResult {
	succeeded: number;
	failed: number;
	succeededIds: string[];
	failedIds: string[];
	/** Rejection reason of the first failed item — error feedback for single ops. */
	firstError?: unknown;
}

interface ExecuteBulkOptions {
	ids: readonly string[];
	perItem: (stableId: string) => Promise<void>;
	/** Folds the effect into MessageSelection: successful items are removed from the selection. */
	pruneSelection?: boolean;
	/**
	 * When true and the successfully processed message is currently open in
	 * the detail view, close the detail and navigate back to the folder
	 * (typical for delete/move).
	 */
	clearDetailIfAffected?: boolean;
	/**
	 * On success optimistically decrements the source folder's unread count by
	 * the number of unread messages removed (for delete/move). The server-side
	 * op is async, so a folder re-fetch here would read the stale pre-op count
	 * and clobber the heading badge; the next sync reconciles the real value.
	 */
	adjustSourceFolderUnread?: boolean;
	/** i18n key for the toast with {count, failed}. */
	toastKey?: string;
	/** Extra values for the toast (e.g. folder). */
	toastValues?: Record<string, string | number>;
}

function currentMessagesState(): MessagesState {
	return get(messagesState);
}

/** A subject worth announcing, or nothing — blank and whitespace-only alike. */
function spokenSubject(subject: string | null | undefined): string | undefined {
	const trimmed = subject?.trim();
	return trimmed ? trimmed : undefined;
}

/**
 * Subject of a message for an outcome announcement, from whichever screen
 * knows it; falls back only when none of them does.
 *
 * The flat list is not the only place these actions start from. The grouped
 * view lists from its own store and never loads this one, search results sit
 * in a third, and a message opened from any of them is deleted from the detail
 * toolbar, its shortcut or the command palette — all of which land here.
 * Reading the flat rows alone made every one of those announce "(no subject)"
 * for a message that had one; in grouped mode, where this store stays idle,
 * that was every delete of an open message.
 *
 * The open detail answers last because it is the one source that knows a
 * single message rather than a list — right when the action came from the
 * detail, silent otherwise.
 */
function messageSubjectLabel(stableId: string): string {
	const messages = currentMessagesState();
	const listRow =
		messages.status === 'ready'
			? messages.page.content.find((message) => message.stableId === stableId)
			: undefined;
	const search = get(searchState);
	const searchRow =
		search.status === 'ready'
			? search.page.content.find((message) => message.stableId === stableId)
			: undefined;
	const conversations = get(conversationsState);
	const conversationRow =
		conversations.status === 'ready'
			? conversations.page.content.find((row) => row.latest.stableId === stableId)?.latest
			: undefined;
	const open = get(selectedMessage);
	const openDetail = open?.stableId === stableId ? open.detail : null;
	return (
		spokenSubject(listRow?.subject) ??
		spokenSubject(searchRow?.subject) ??
		spokenSubject(conversationRow?.subject) ??
		spokenSubject(openDetail?.subject) ??
		get(_)('messages.noSubject')
	);
}

/**
 * Whether a message was still unread just before the mutation, from whatever
 * holds its state; `false` when nothing does, so an unknown message is never
 * subtracted from a folder's badge.
 *
 * The open detail answers first here, unlike the subject above. It is the copy
 * the app keeps patched — opening a message marks it read through
 * `patchSelectedMessageDetail` — while a grouped row is never patched locally,
 * so trusting the row would subtract a message that had already been counted
 * as read the moment it was opened.
 */
function wasUnread(stableId: string): boolean {
	const open = get(selectedMessage);
	if (open?.stableId === stableId && open.detail) return !open.detail.seen;
	const messages = currentMessagesState();
	if (messages.status === 'ready') {
		const row = messages.page.content.find((message) => message.stableId === stableId);
		if (row) return !row.seen;
	}
	const conversations = get(conversationsState);
	if (conversations.status === 'ready') {
		const row = conversations.page.content.find((entry) => entry.latest.stableId === stableId);
		if (row) return !row.latest.seen;
	}
	return false;
}

/**
 * The folders whose badge counts these messages as unread, with how many it
 * would lose if each of them went.
 *
 * A message counts in the folder it is in, not in the one being listed: opened
 * from the search results it is often in another, and deleting it there took
 * one off the badge of the folder last looked at.
 */
function unreadByFolder(
	stableIds: readonly string[]
): { accountId: number; folderName: string; ids: Set<string> }[] {
	const listing = currentListingContext();
	const open = get(selectedMessage);
	const search = get(searchState);
	const found = new Map<string, { accountId: number; folderName: string; ids: Set<string> }>();
	for (const id of stableIds) {
		if (!wasUnread(id)) continue;
		const openFolder = open?.stableId === id ? open.detail?.folderName : undefined;
		const fromSearch =
			search.status === 'ready' && search.page.content.some((row) => row.stableId === id);
		// The results can be of an account whose folders were never listed.
		const accountId = fromSearch ? search.context.accountId : listing?.accountId;
		const folderName = openFolder || listing?.folderName;
		if (accountId === undefined || !folderName) continue;
		const key = `${accountId}/${folderName}`;
		const entry = found.get(key) ?? { accountId, folderName, ids: new Set<string>() };
		entry.ids.add(id);
		found.set(key, entry);
	}
	return [...found.values()];
}

/**
 * The row focus goes to when the rows `goes` picks leave a list: the next one
 * that stays after the first of them, which is `rows[first]`, else the one
 * before it.
 */
function survivorBeside<T>(
	rows: readonly T[],
	first: number,
	goes: (row: T) => boolean
): T | undefined {
	return rows.slice(first + 1).find((row) => !goes(row)) ?? rows[first - 1];
}

/**
 * Where focus goes once the messages leave the list. `null` means none of them
 * has a row on the page the list is showing (the action came from search
 * results, or from another page), so this list has no say; `emptied` means they
 * were all the rows of the page, so focus goes to the page that takes its
 * place, or to the empty state.
 *
 * Both listings answer, because both can be the one the user came from and the
 * one they are dropped back into — and the grouped list, which is never
 * mounted while a message is open in `off` mode, cannot work this out for
 * itself afterwards: by then the row is gone and the page has been refetched.
 */
function focusTargetAfterRemoving(stableIds: readonly string[]): ListFocusTarget | null {
	const going = new Set(stableIds);
	const state = currentMessagesState();
	if (state.status === 'ready') {
		const goes = (message: { stableId: string }) => going.has(message.stableId);
		const index = state.page.content.findIndex(goes);
		if (index >= 0) {
			const neighbour = survivorBeside(state.page.content, index, goes);
			return neighbour
				? { kind: 'row', stableId: neighbour.stableId }
				: { kind: 'emptied', fromPage: state.context.page };
		}
	}
	const conversations = get(conversationsState);
	if (conversations.status !== 'ready') return null;
	const rows = conversations.page.content;
	const goes = (row: (typeof rows)[number]) => going.has(row.latest.stableId);
	const index = rows.findIndex(goes);
	// Only a conversation's representative is resolvable here: a member of an
	// expanded thread lives in the list's own cache, which this store does not
	// carry. That row keeps the list's own restore (`pendingRowFocus`), because
	// a member is opened from a list that stays mounted.
	if (index < 0) return null;
	const neighbour = survivorBeside(rows, index, goes);
	const threadId = rows[index].threadId;
	const fromPage = conversations.context.page;
	// A thread the backfill has not processed yet is a singleton, so its row
	// goes with the message and only the neighbour is left to land on.
	if (threadId === null) {
		return neighbour
			? { kind: 'row', stableId: neighbour.latest.stableId }
			: { kind: 'emptied', fromPage };
	}
	return {
		kind: 'conversation',
		threadId,
		fallbackStableId: neighbour?.latest.stableId ?? null,
		fromPage
	};
}

/**
 * The row focus goes to when these messages leave the list, or `null` when no
 * row of the page stays. For the flat list, whose bulk buttons go before the
 * action is done and asks for the restore.
 */
export function rowAfterRemoving(stableIds: readonly string[]): string | null {
	const target = focusTargetAfterRemoving(stableIds);
	return target?.kind === 'row' ? target.stableId : null;
}

/** Applies a target from `focusTargetAfterRemoving`; a null target asks for nothing. */
function requestFocusTarget(target: ListFocusTarget | null, scope: FocusRestoreScope): void {
	if (!target) return;
	if (target.kind === 'row') requestListFocusRestore(target.stableId, scope);
	else if (target.kind === 'conversation')
		requestConversationFocusRestore(
			target.threadId,
			target.fallbackStableId,
			target.fromPage,
			scope
		);
	else requestEmptyListFocus(target.fromPage, scope);
}

/**
 * The open message's detail, asked for only while it is still loading. Null
 * when it cannot be had, and the user has been told: the actions that read it
 * change nothing then, and a key that does nothing and says nothing looks like
 * one that never arrived.
 */
async function openMessageDetail(stableId: string): Promise<MailDetailResponse | null> {
	const current = get(selectedMessage);
	if (current?.stableId === stableId && current.detail) {
		return current.detail;
	}
	try {
		return await getMessageDetail(stableId);
	} catch (err) {
		pushErrorToast(err);
		return null;
	}
}

/**
 * The messages a delete or a move is running for. Their rows stay until the
 * server has answered, and a second Delete meanwhile was refused by it, so a
 * delete that went well ended with "message not found". What is asked of them
 * in that time is dropped, as it is on a row that waits for the reload
 * (`isLeaving`).
 *
 * By when it began. The backend answers from its own database, in far less than
 * `REMOVAL_ANSWER_MS`, and a request has no timeout: one that is never answered
 * must not keep the message from being deleted until the app is restarted.
 */
const beingRemoved = new Map<string, number>();
const REMOVAL_ANSWER_MS = 30_000;

function notBeingRemoved(ids: readonly string[]): string[] {
	const now = Date.now();
	return ids.filter((id) => {
		const since = beingRemoved.get(id);
		return since === undefined || now - since > REMOVAL_ANSWER_MS;
	});
}

async function executeBulkMessageAction(options: ExecuteBulkOptions): Promise<BulkResult> {
	const ids = notBeingRemoved(Array.from(new Set(options.ids)));
	if (ids.length === 0) {
		return { succeeded: 0, failed: 0, succeededIds: [], failedIds: [] };
	}
	const removes = options.clearDetailIfAffected === true;

	// Compute the focus target before the mutation — after removeMessageLocally
	// the messages are no longer in the list and findIndex would return -1.
	const focusTarget = options.clearDetailIfAffected ? focusTargetAfterRemoving(ids) : null;

	// Before the request goes out too: the user can move on while it runs.
	const focusScope = focusRestoreScope(currentListingContext());

	// Snapshot which ids were unread and where — before the mutation, while the
	// rows are still in the list — for the optimistic folder-unread adjustment.
	const unreadBefore = options.adjustSourceFolderUnread ? unreadByFolder(ids) : [];

	const since = Date.now();
	if (removes) for (const id of ids) beingRemoved.set(id, since);
	const settled = await Promise.allSettled(
		ids.map((id) => options.perItem(id).finally(() => removes && beingRemoved.delete(id)))
	);
	const succeededIds = ids.filter((_, i) => settled[i]?.status === 'fulfilled');
	const failedIds = ids.filter((_, i) => settled[i]?.status !== 'fulfilled');
	const firstRejection = settled.find(
		(outcome): outcome is PromiseRejectedResult => outcome.status === 'rejected'
	);
	const result: BulkResult = {
		succeeded: succeededIds.length,
		failed: failedIds.length,
		succeededIds,
		failedIds,
		firstError: firstRejection?.reason
	};

	if (options.pruneSelection) {
		// Only what the action took: what failed stays ticked for another try, and
		// so does what the user ticked while it ran, here or in another folder.
		dropFromMessageSelection(succeededIds);
	}

	/*
	 * Each action patches the flat list in place as its items settle; the
	 * grouped list has no such patch (see groupedListingIsShowing) and used to
	 * keep showing the message until the next sync event — as a row that was
	 * gone, or with counts and a representative that had moved on. It refetches
	 * instead, exactly as the grouped view's own actions do.
	 *
	 * Deliberately not awaited: the store marks itself `refreshing` at once,
	 * which is what the list's restore below waits on, and holding the open
	 * message on screen for a round trip would be a worse answer than a list
	 * that redraws a moment later.
	 */
	if (result.succeeded > 0 && groupedListingIsShowing()) {
		void reloadCurrentConversationsPage(options.clearDetailIfAffected ? succeededIds : []);
	}

	if (options.clearDetailIfAffected) {
		/*
		 * What focus was on goes with the messages: the open message's toolbar,
		 * the cell or menu trigger of a row deleted while another message is open
		 * or none is, or the buttons of the bulk bar, which leaves with the
		 * selection. Without a restore focus falls to <body>. Hand it to a
		 * neighbouring row — or, when those were the last rows, to the empty state.
		 *
		 * Not when a message was refused: it stays, and so does what the action
		 * was started from. In the bulk bar the refused ones are still ticked, and
		 * focus is on the button that tries them again.
		 */
		if (result.failed === 0) requestFocusTarget(focusTarget, focusScope);
		const selected = get(selectedMessage);
		if (selected && succeededIds.includes(selected.stableId)) {
			/*
			 * Closing goes through whoever is showing the detail (see
			 * mail/detailHost.ts): on the mail route that means back to the
			 * folder list, while the search screen closes in place — navigating
			 * to a mail folder from there would drop the user in the inbox with
			 * the results and the query gone. The fallback keeps the mail
			 * behaviour for a selection with no detail mounted.
			 *
			 * reset: false mirrors closeCurrentMessageDetail. There the reset
			 * demonstrably ate the restore; here the list re-renders (the row is
			 * gone) which gives the restore a second, later attempt, so it lands
			 * either way — the flag keeps this path from depending on that
			 * ordering.
			 */
			const handled = await closeOpenDetail({ removedStableId: selected.stableId });
			if (!handled) {
				clearSelection();
				await goto(currentFolderHref(), { reset: false });
			}
		}
	}

	for (const { accountId, folderName, ids: unread } of unreadBefore) {
		const removedUnread = succeededIds.filter((id) => unread.has(id)).length;
		// Nothing unread went: a zero adjustment writes the folder list back
		// unchanged, which redraws the sidebar for no news. Same guard the
		// grouped view's own pipeline keeps.
		if (removedUnread > 0) adjustFolderUnread(accountId, folderName, -removedUnread);
	}

	if (options.toastKey) {
		pushToast(
			get(_)(options.toastKey, {
				values: {
					count: result.succeeded,
					failed: result.failed,
					...(options.toastValues ?? {})
				}
			}),
			{ tone: result.failed > 0 ? 'error' : 'success' }
		);
	}

	return result;
}

/*
 * Flag mutations patch the list row locally instead of reloading the page:
 * after a successful PATCH the server row equals the optimistic patch, and a
 * reload would re-hit the list endpoint (an extra request that also
 * dispatches a background folder sync) just to redraw identical data. Less
 * churn also keeps the screen-reader experience calm — no list re-render to
 * re-announce.
 */
export async function markMessagesSeen(
	stableIds: readonly string[],
	seen: boolean
): Promise<BulkResult> {
	const result = await executeBulkMessageAction({
		ids: stableIds,
		perItem: async (id) => {
			// Recorded before the request goes out: opening a message marks it read
			// on its own, and a user acting while that is in flight is acting on the
			// newer intention (see message-seen.ts).
			overruleAutoMarkSeen(id, seen);
			await setMessageFlag(id, 'seen', seen);
			markSeenLocally(id, seen);
			patchSelectedMessageDetail(id, { seen });
			invalidateMessage(id);
		},
		// Multi-select bulk action resolves the selection on success, same as
		// delete/move — the page reload that used to clear it as a side effect
		// (messagesState leaving `ready`) is gone.
		pruneSelection: stableIds.length > 1,
		// Bulk call only makes sense in a multi-select context; toast only then.
		toastKey:
			stableIds.length > 1
				? seen
					? 'messages.bulkMarkReadDone'
					: 'messages.bulkMarkUnreadDone'
				: undefined
	});
	announceSingleOutcome(
		stableIds,
		result,
		seen ? 'messages.markedReadAnnounce' : 'messages.markedUnreadAnnounce'
	);
	return result;
}

export async function markMessagesFlagged(
	stableIds: readonly string[],
	flagged: boolean
): Promise<BulkResult> {
	const result = await executeBulkMessageAction({
		ids: stableIds,
		perItem: async (id) => {
			await setMessageFlag(id, 'flagged', flagged);
			patchMessageLocally(id, { flagged });
			patchSelectedMessageDetail(id, { flagged });
			invalidateMessage(id);
		},
		pruneSelection: stableIds.length > 1
	});
	announceSingleOutcome(
		stableIds,
		result,
		flagged ? 'messages.flaggedAnnounce' : 'messages.unflaggedAnnounce'
	);
	return result;
}

/*
 * A single flag/seen toggle changes the row visually but was inaudible: no
 * toast (deliberate — the visual state already flips) and no live-region
 * text. Announce the outcome politely; a failure changes nothing on screen
 * either, so it gets a real error toast instead. Only user-invoked toggles
 * route through here — the auto-mark-on-open path lives in message-seen.ts
 * and stays silent by design.
 */
function announceSingleOutcome(
	stableIds: readonly string[],
	result: BulkResult,
	successKey: string
): void {
	if (stableIds.length !== 1) return;
	if (result.succeeded === 1) {
		announcePolite(get(_)(successKey));
	} else if (result.failed === 1) {
		pushErrorToast(result.firstError);
	}
}

/**
 * True when any of the targeted messages sits in the trash folder — there a
 * delete is permanent (server-side expunge), not a move to trash, so it needs
 * an explicit confirmation. The folder of each message is resolved from
 * everything the UI is showing: the flat list page, the search results, the
 * grouped list, and the open message detail, whose `folderName` exists for
 * exactly this check.
 *
 * Any of them placing the message in the trash is enough to ask. They can
 * disagree — the detail cache survives a background sync that moved the
 * message, and the store the mounted view does not use keeps whatever it held
 * before — and an extra dialog is the cheap half of being wrong: a false
 * positive costs one press, a false negative permanently deletes without
 * asking. For the same reason an id none of them knows falls back to the
 * folder being listed, which is known even while the list is still loading or
 * errored, and in grouped mode is known only to the conversations store —
 * where its absence used to make the answer "not the trash" by default.
 */
function anyMessageInTrash(stableIds: readonly string[]): boolean {
	const trashRef = get(folderList).find((folder) => folder.role === 'TRASH')?.folderRef;
	if (!trashRef) return false;
	const foldersOf = new Map<string, string[]>();
	const note = (stableId: string, folderName: string) => {
		const known = foldersOf.get(stableId);
		if (known) known.push(folderName);
		else foldersOf.set(stableId, [folderName]);
	};
	const messages = currentMessagesState();
	if (messages.status === 'ready') {
		for (const message of messages.page.content) note(message.stableId, message.folderName);
	}
	const search = get(searchState);
	if (search.status === 'ready') {
		for (const message of search.page.content) note(message.stableId, message.folderName);
	}
	const conversations = get(conversationsState);
	if (conversations.status === 'ready') {
		for (const row of conversations.page.content) note(row.latest.stableId, row.latest.folderName);
	}
	const selected = get(selectedMessage);
	if (selected?.detail) note(selected.stableId, selected.detail.folderName);
	const browsedFolders = listingContexts().map((listing) => listing.folderName);
	return stableIds.some((id) => (foldersOf.get(id) ?? browsedFolders).includes(trashRef));
}

export async function deleteMessages(stableIds: readonly string[]): Promise<BulkResult> {
	// Before the question, which a second Delete must not ask again.
	if (anyMessageInTrash(notBeingRemoved(stableIds))) {
		const t = get(_);
		const confirmed = await confirmAction({
			title: t('messages.permanentDeleteConfirmTitle'),
			description: t('messages.permanentDeleteConfirm', { values: { count: stableIds.length } }),
			confirmLabel: t('messages.permanentDeleteConfirmAction'),
			cancelLabel: t('common.cancel'),
			tone: 'destructive'
		});
		if (!confirmed) {
			return { succeeded: 0, failed: 0, succeededIds: [], failedIds: [] };
		}
	}
	const single = stableIds.length === 1;
	// Capture the subject before the row is removed locally, so a single delete
	// can name which message was deleted — screen-reader feedback for an
	// otherwise-silent destructive action.
	const subject = single ? messageSubjectLabel(stableIds[0]) : undefined;
	const result = await executeBulkMessageAction({
		ids: stableIds,
		perItem: async (id) => {
			await deleteMessage(id);
			removeMessageLocally(id);
			invalidateMessage(id);
		},
		pruneSelection: stableIds.length > 1,
		clearDetailIfAffected: true,
		adjustSourceFolderUnread: true,
		// Single delete gets a named toast below; bulk keeps the count summary.
		toastKey: single ? undefined : 'messages.bulkDeleteDone'
	});
	if (single) {
		if (result.succeeded === 1) {
			pushToast(get(_)('toolbar.deleteDoneNamed', { values: { subject: subject ?? '' } }), {
				tone: 'success'
			});
		} else if (result.failed === 1) {
			pushErrorToast(result.firstError);
		}
	}
	return result;
}

export async function moveMessages(
	stableIds: readonly string[],
	targetFolderName: string
): Promise<BulkResult> {
	const targetFolder = get(folderList).find((folder) => folder.folderRef === targetFolderName);
	const targetFolderLabel = targetFolder ? folderLabel(targetFolder, get(_)) : targetFolderName;
	const single = stableIds.length === 1;

	const result = await executeBulkMessageAction({
		ids: stableIds,
		perItem: async (id) => {
			await moveMessage(id, { folderRef: targetFolderName });
			removeMessageLocally(id);
			invalidateMessage(id);
		},
		pruneSelection: stableIds.length > 1,
		clearDetailIfAffected: true,
		adjustSourceFolderUnread: true,
		// The text for a single move has no words for a failure, so a refused one
		// was reported as done. It is told below, as a single delete is.
		toastKey: single ? undefined : 'messages.bulkMoveDone',
		toastValues: { folder: targetFolderLabel }
	});
	if (single) {
		if (result.succeeded === 1) {
			pushToast(get(_)('toolbar.moveDone', { values: { folder: targetFolderLabel } }), {
				tone: 'success'
			});
		} else if (result.failed === 1) {
			pushErrorToast(result.firstError);
		}
	}
	return result;
}

/**
 * Where Backspace archives mail living in `sourceFolder`: the folder whose role
 * is ARCHIVE. Null when there is nowhere to go — the account has no such
 * folder, or the mail is already in it — after saying so: the key would
 * otherwise do nothing audible, and a screen-reader user could not tell a
 * refused press from one that never arrived. Shared by the open message and
 * both lists, so the three refuse alike.
 */
export function archiveTargetFor(sourceFolder: string | undefined): string | null {
	const t = get(_);
	const archive = get(folderList).find((folder) => folder.role === 'ARCHIVE');
	if (!archive) {
		pushToast(t('messages.noArchiveFolder'), { tone: 'info' });
		return null;
	}
	if (sourceFolder === archive.folderRef) {
		pushToast(t('messages.alreadyArchived'), { tone: 'info' });
		return null;
	}
	return archive.folderRef;
}

/**
 * Moves one message to the account's Archive folder — Outlook's Backspace.
 *
 * A caller that knows the message's folder passes it; the list does, from the
 * row. Otherwise it comes from the open detail first, since a conversation can
 * surface an archived member in the Inbox, and falls back to the folder being
 * listed while the detail is still loading.
 */
export async function archiveMessage(
	stableId: string,
	sourceFolder?: string
): Promise<BulkResult | undefined> {
	const selected = get(selectedMessage);
	const detailFolder = selected?.stableId === stableId ? selected.detail?.folderName : undefined;
	const target = archiveTargetFor(
		sourceFolder ?? detailFolder ?? currentListingContext()?.folderName
	);
	if (!target) return undefined;
	return moveMessages([stableId], target);
}

/*
 * For the open message: its toolbar, shortcut and palette command. A row of a
 * list knows its own state and sets the opposite itself
 * (MessageRowActionsMenu.svelte).
 */
export async function toggleMessageSeen(stableId: string): Promise<void> {
	const detail = await openMessageDetail(stableId);
	if (detail) await markMessagesSeen([stableId], !detail.seen);
}

export async function toggleMessageFlag(stableId: string): Promise<void> {
	const detail = await openMessageDetail(stableId);
	if (detail) await markMessagesFlagged([stableId], !detail.flagged);
}

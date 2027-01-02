/**
 * Bulk mutations for the conversation-grouped view (threading Phase 2).
 *
 * Unlike {@link mailbox.ts}, which is bound to the flat `messages` store, these
 * operate on already-resolved member stableIds and refresh the `conversations`
 * store instead. Whole-conversation semantics: the caller resolves each selected
 * conversation to all its folder members before calling here, so a delete/move
 * acts on the entire thread in the folder, not just the representative.
 *
 * A deliberately separate pipeline (not a mailbox refactor) so the heavily used,
 * data-destructive flat delete/move path stays untouched. The trash confirmation
 * is driven by the folder role the grouped view already knows — mailbox's
 * cross-store `anyMessageInTrash` resolution does not see the conversations
 * store and would miss the confirmation here.
 */
import { get } from 'svelte/store';
import { deleteMessage, moveMessage, setMessageFlag } from '#lib/api/mailAction.js';
import { confirmAction } from '#lib/stores/confirmDialog.js';
import { reloadCurrentConversationsPage } from '#lib/stores/conversations.js';
import { folders as folderList } from '#lib/stores/folders.js';
import {
	invalidateMessage,
	patchSelectedMessageDetail,
	selectedMessage
} from '#lib/stores/selectedMessage.js';
import { closeOpenDetail } from '#lib/mail/detailHost.js';
import { folderLabel } from '#lib/mail/folderLabel.js';
import { beginUnreadChange, type ListedUnread, type UnreadChange } from '#lib/mail/folderUnread.js';
import { overruleAutoMarkSeen } from '#lib/mail/message-seen.js';
import { _ } from '#lib/i18n/index.js';
import { announcePolite, pushToast } from '#lib/stores/toasts.js';

export interface ConversationBulkContext {
	accountId: number;
	folderName: string;
	/** Role of the folder in view — `TRASH` makes delete a permanent expunge. */
	folderRole: string | undefined;
	/** Member ids currently unread, for the optimistic source-folder badge. */
	unreadMemberIds: readonly string[];
	/**
	 * Set when the action covers one conversation, so a delete can say which:
	 * `subject` is the message's own when a single message is all it covers,
	 * the conversation's otherwise. Left out for a selection spanning several
	 * conversations, which is reported as a count.
	 */
	named?: { subject: string | undefined };
}

interface RunOutcome {
	succeeded: string[];
	failed: string[];
}

async function runPerItem(
	ids: readonly string[],
	perItem: (stableId: string) => Promise<unknown>
): Promise<RunOutcome> {
	const unique = Array.from(new Set(ids));
	const settled = await Promise.allSettled(unique.map((id) => perItem(id)));
	const succeeded = unique.filter((_, index) => settled[index]?.status === 'fulfilled');
	const failed = unique.filter((_, index) => settled[index]?.status !== 'fulfilled');
	/*
	 * Drop the cached detail/content of every touched message, exactly as the
	 * flat pipeline does per item. Without this the cache keeps the pre-mutation
	 * folder and seen flag — and the trash confirmation reads the open detail's
	 * folderName, so a thread moved to the trash from here could later be deleted
	 * from the detail toolbar without the permanent-delete prompt.
	 */
	for (const id of succeeded) invalidateMessage(id);
	return { succeeded, failed };
}

function listedUnread(ctx: ConversationBulkContext): ListedUnread {
	const { accountId, folderName, unreadMemberIds } = ctx;
	return { accountId, folderName, unreadIds: unreadMemberIds };
}

function reportOutcome(
	outcome: RunOutcome,
	toastKey: string,
	extraValues: Record<string, string | number> = {}
): void {
	pushToast(
		get(_)(toastKey, {
			values: { count: outcome.succeeded.length, failed: outcome.failed.length, ...extraValues }
		}),
		{ tone: outcome.failed.length > 0 ? 'error' : 'success' }
	);
}

/**
 * A delete that covered one conversation says what went, the way a delete of
 * the open message does (`toolbar.deleteDoneNamed`, in mail/mailbox.ts): a
 * bare count told a screen-reader user neither which message it was nor, for
 * a conversation, that it took more than one. A selection spanning several
 * conversations, and any outcome with a failure in it, keeps the count.
 */
function reportDeleted(outcome: RunOutcome, named: ConversationBulkContext['named']): void {
	const count = outcome.succeeded.length;
	if (!named || count === 0 || outcome.failed.length > 0) {
		reportOutcome(outcome, 'messages.bulkDeleteDone');
		return;
	}
	const t = get(_);
	const subject = named.subject?.trim() || t('messages.noSubject');
	pushToast(
		count === 1
			? t('toolbar.deleteDoneNamed', { values: { subject } })
			: t('messages.grouping.deleteDoneNamed', { values: { count, subject } }),
		{ tone: 'success' }
	);
}

/** Closes the reading-pane detail if the open message was among those removed. */
async function closeDetailIfRemoved(removedIds: readonly string[]): Promise<void> {
	const open = get(selectedMessage)?.stableId;
	if (open && removedIds.includes(open)) await closeOpenDetail({ removedStableId: open });
}

/** Takes what was removed off the screen: the open message, the count, the rows. */
async function showRemoved(outcome: RunOutcome, change: UnreadChange): Promise<void> {
	change.apply();
	let reload: Promise<void> | void = undefined;
	try {
		await closeDetailIfRemoved(outcome.succeeded);
		reload = reloadCurrentConversationsPage(outcome.succeeded);
	} finally {
		change.end(reload);
	}
	await reload;
}

export async function deleteConversationMembers(
	memberIds: readonly string[],
	ctx: ConversationBulkContext
): Promise<boolean> {
	if (memberIds.length === 0) return false;
	if (ctx.folderRole === 'TRASH') {
		const t = get(_);
		const confirmed = await confirmAction({
			title: t('messages.permanentDeleteConfirmTitle'),
			description: t('messages.permanentDeleteConfirm', { values: { count: memberIds.length } }),
			confirmLabel: t('messages.permanentDeleteConfirmAction'),
			cancelLabel: t('common.cancel'),
			tone: 'destructive'
		});
		if (!confirmed) return false;
	}
	const change = beginUnreadChange(memberIds, 'gone', listedUnread(ctx));
	const outcome = await runPerItem(memberIds, (id) =>
		deleteMessage(id).then(() => change.done(id))
	);
	await showRemoved(outcome, change);
	reportDeleted(outcome, ctx.named);
	// Nothing changed server-side when every item failed — keep the selection so
	// the user can retry without reselecting.
	return outcome.succeeded.length > 0;
}

export async function moveConversationMembers(
	memberIds: readonly string[],
	targetFolderRef: string,
	ctx: ConversationBulkContext
): Promise<boolean> {
	if (memberIds.length === 0) return false;
	const target = get(folderList).find((folder) => folder.folderRef === targetFolderRef);
	const label = target ? folderLabel(target, get(_)) : targetFolderRef;
	const change = beginUnreadChange(memberIds, 'gone', listedUnread(ctx));
	const outcome = await runPerItem(memberIds, (id) =>
		moveMessage(id, { folderRef: targetFolderRef }).then(() => change.done(id))
	);
	await showRemoved(outcome, change);
	reportOutcome(outcome, 'messages.bulkMoveDone', { folder: label });
	return outcome.succeeded.length > 0;
}

/**
 * Puts a flag change the backend has taken into the message that is open, as
 * the flat list's actions do (mailbox.ts). The cached copies of the members it
 * reached are already dropped by runPerItem.
 *
 * The reload that follows refreshes the rows only. With the reading pane on, the open
 * message can be one of the members: Ctrl+U on its row marked it unread while
 * the toolbar went on offering "mark as unread", and the command palette with
 * it (#1118). No sync puts that right, since the server already holds what the
 * app wrote.
 */
function followInOpenMessage(
	succeeded: readonly string[],
	patch: { seen: boolean } | { flagged: boolean }
): void {
	for (const id of succeeded) patchSelectedMessageDetail(id, patch);
}

export async function markConversationMembersSeen(
	memberIds: readonly string[],
	seen: boolean,
	ctx: ConversationBulkContext
): Promise<boolean> {
	if (memberIds.length === 0) return false;
	// Marking read clears unread members; marking unread re-adds members that were seen.
	const change = beginUnreadChange(memberIds, seen ? 'read' : 'unread', listedUnread(ctx));
	const outcome = await runPerItem(memberIds, (id) => {
		// Same as the flat pipeline: a member being marked here may be the message
		// that is open, whose own mark-as-read can still be in flight.
		overruleAutoMarkSeen(id, seen);
		return setMessageFlag(id, 'seen', seen).then(() => change.done(id));
	});
	followInOpenMessage(outcome.succeeded, { seen });
	const reload = reloadCurrentConversationsPage();
	change.end(reload);
	await reload;
	reportOutcome(outcome, seen ? 'messages.bulkMarkReadDone' : 'messages.bulkMarkUnreadDone');
	return outcome.succeeded.length > 0;
}

/**
 * Star / unstar. Unlike the three above this has no bulk-bar counterpart — it
 * exists for the row actions menu, which acts on a single message (a member, or
 * a conversation's representative, whose flags are what the row displays).
 *
 * It therefore follows the flat list's single-toggle convention from
 * `mailbox.ts`: one message that succeeded gets no toast, because the star in
 * the row flips visibly, only a polite announcement so the change is not silent
 * for a screen reader. Every other outcome reports a counted toast — the
 * announcement is phrased for a single message, so using it for a batch would
 * state neither how many were starred nor that any of them failed.
 * The gate is on the deduplicated count `runPerItem` actually acted on, not on
 * `memberIds.length`.
 */
export async function flagConversationMembers(
	memberIds: readonly string[],
	flagged: boolean,
	_ctx: ConversationBulkContext
): Promise<boolean> {
	if (memberIds.length === 0) return false;
	const outcome = await runPerItem(memberIds, (id) => setMessageFlag(id, 'flagged', flagged));
	followInOpenMessage(outcome.succeeded, { flagged });
	await reloadCurrentConversationsPage();
	const touched = outcome.succeeded.length + outcome.failed.length;
	if (touched === 1 && outcome.failed.length === 0) {
		announcePolite(get(_)(flagged ? 'messages.flaggedAnnounce' : 'messages.unflaggedAnnounce'));
	} else {
		reportOutcome(outcome, flagged ? 'messages.bulkFlagDone' : 'messages.bulkUnflagDone');
	}
	return outcome.succeeded.length > 0;
}

/** Politely announces that bulk actions became available (first selection). */
export function announceBulkActionsAvailable(): void {
	announcePolite(get(_)('messages.bulkActionsAvailable'));
}

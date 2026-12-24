/**
 * Emptying the trash or the junk folder (#1078): the one action on a whole
 * folder rather than on messages, shared by the list toolbar and the command
 * palette.
 *
 * The count the confirmation names comes from the server, not from the list:
 * the list mirrors only part of a folder, and pages hold only part of that.
 * The preview's bounds go back with the confirmed request, so mail that
 * arrives while the dialog is open is not deleted unseen.
 *
 * The server empties the folder before it answers, so what is left to do here
 * is to show the result: close an open message of the folder, redraw the
 * listing and the folder counts, and put focus somewhere that says what
 * happened — the empty state, or the first row when mail arrived in between.
 * A failure part way may have emptied part of the folder, so the listing is
 * redrawn then too.
 */
import { goto } from '$app/navigation';
import { get } from 'svelte/store';
import { emptyFolder as emptyFolderOnServer, previewEmptyFolder } from '#lib/api/folders.js';
import type { EmptyFolderResponse } from '#lib/api/generated.js';
import { pushErrorToast } from '#lib/api/errors.js';
import { _ } from '#lib/i18n/index.js';
import { currentFolderHref, groupedListingIsShowing } from '#lib/mail/currentListing.js';
import { closeOpenDetail } from '#lib/mail/detailHost.js';
import { folderLabel } from '#lib/mail/folderLabel.js';
import { closeRefusedMoveNotices, showRefusedMoveNotice } from '#lib/mail/refusedMoveNotice.js';
import { confirmAction } from '#lib/stores/confirmDialog.js';
import { conversationsState, reloadCurrentConversationsPage } from '#lib/stores/conversations.js';
import { adjustFolderUnread, folders as folderList, refreshFolders } from '#lib/stores/folders.js';
import { clearMessageSelection } from '#lib/stores/messageSelection.js';
import { messagesState, reloadCurrentPage } from '#lib/stores/messages.js';
import {
	clearSelection,
	requestEmptyListFocus,
	requestListFocusRestore,
	selectedMessage
} from '#lib/stores/selectedMessage.js';
import { pushToast } from '#lib/stores/toasts.js';
import type { FolderResponse, FolderRole } from '#lib/types.js';

/** The roles of the folders that can be emptied; the backend refuses any other. */
export type EmptiableRole = Extract<FolderRole, 'TRASH' | 'JUNK'>;

/** The folder's role when it can be emptied, otherwise null. */
export function emptiableRole(folder: FolderResponse | undefined): EmptiableRole | null {
	return folder?.role === 'TRASH' || folder?.role === 'JUNK' ? folder.role : null;
}

/** What the toolbar button and the confirmation's title say for a folder of this role. */
function emptyFolderLabelKey(role: EmptiableRole): string {
	return role === 'TRASH' ? 'messages.emptyTrash' : 'messages.emptyJunk';
}

/** What the list's toolbar offers for emptying the folder it shows. */
export interface EmptyFolderAction {
	/** "Empty Trash" or "Empty Spam", by the folder's role. */
	label: string;
	onEmpty: () => void;
}

/**
 * The toolbar's action for the folder a list shows, or null unless it is the
 * trash or the junk folder. The list owns the busy state, which the bar
 * shares with its other actions: one runs at a time, and a press while
 * another runs does nothing.
 */
export function emptyFolderAction(
	accountId: number,
	folder: FolderResponse | undefined,
	label: (key: string) => string,
	busy: { isBusy: () => boolean; set: (busy: boolean) => void }
): EmptyFolderAction | null {
	const role = emptiableRole(folder);
	if (!folder || !role) return null;
	return {
		label: label(emptyFolderLabelKey(role)),
		onEmpty: () => {
			if (busy.isBusy()) return;
			void emptyFolder(accountId, folder, { onBusy: busy.set });
		}
	};
}

interface EmptyFolderOptions {
	/**
	 * Told while the folder is being emptied, from the confirmation to the
	 * redrawn list. The bar then says "Emptying…". Not during the preview, which
	 * only counts: a screen reader heard "Emptying…" on the press, with the
	 * confirmation still to come (2026-12-07).
	 */
	onBusy?: (busy: boolean) => void;
}

/**
 * Whether an emptying is under way, from the press to the redrawn list. A
 * second press meanwhile, from the bar or the palette, does nothing: it would
 * stack a second confirmation over the first. Kept here rather than in the
 * bar's busy state, which would announce a busy control during the preview.
 */
let running = false;

/**
 * Asks the server what `folder` holds, confirms with the user, and empties it.
 * Does nothing for a folder that is neither the trash nor the junk folder, or
 * while another emptying is under way.
 */
export async function emptyFolder(
	accountId: number,
	folder: FolderResponse,
	options: EmptyFolderOptions = {}
): Promise<void> {
	const role = emptiableRole(folder);
	if (!role || running) return;
	running = true;
	try {
		await confirmAndEmpty(accountId, folder, role, options.onBusy ?? (() => {}));
	} finally {
		running = false;
	}
}

async function confirmAndEmpty(
	accountId: number,
	folder: FolderResponse,
	role: EmptiableRole,
	busy: (busy: boolean) => void
): Promise<void> {
	const t = get(_);

	let preview;
	try {
		preview = await previewEmptyFolder(accountId, folder.folderRef);
	} catch (err) {
		pushErrorToast(err);
		return;
	}
	if (preview.messageCount === 0) {
		pushToast(t('messages.empty'), { tone: 'info' });
		return;
	}

	const confirmed = await confirmAction({
		title: t(emptyFolderLabelKey(role)),
		// The trash's text is the one a delete inside the trash asks with; the junk
		// folder's says too that nothing goes to the trash.
		description: t(
			role === 'TRASH' ? 'messages.permanentDeleteConfirm' : 'messages.emptyJunkConfirm',
			{ values: { count: preview.messageCount } }
		),
		confirmLabel: t('messages.permanentDeleteConfirmAction'),
		cancelLabel: t('common.cancel'),
		tone: 'destructive'
	});
	if (!confirmed) return;

	busy(true);
	try {
		let emptied: EmptyFolderResponse | null = null;
		try {
			emptied = await emptyFolderOnServer(accountId, {
				folderRef: folder.folderRef,
				uidValidity: preview.uidValidity,
				uidNext: preview.uidNext
			});
		} catch (err) {
			pushErrorToast(err);
		}
		await showWhatIsLeft(accountId, folder.folderRef, emptied?.unreadCount ?? null);
		if (emptied) sayWhatHappened(accountId, folder, emptied);
	} finally {
		busy(false);
	}
}

/**
 * How many messages went and, when the server had refused to move some out of
 * the folder, how many were left there for that. Nothing else tells the user of
 * the refusal, and the next emptying deletes those messages, so this one is an
 * error and stays on screen until it is closed, or the folder is emptied again:
 * the new answer counts anew what is still there. One toast, not two: the
 * second announcement would cut the first one off.
 */
function sayWhatHappened(
	accountId: number,
	folder: FolderResponse,
	{ removed, refusedLeft }: EmptyFolderResponse
): void {
	const t = get(_);
	closeRefusedMoveNotices(accountId, folder.folderRef);
	const done = t('messages.emptyFolderDone', { values: { count: removed } });
	if (refusedLeft === 0) {
		pushToast(done, { tone: 'success' });
		return;
	}
	const left = t('messages.emptyFolderRefusedLeft', {
		values: { count: refusedLeft, folder: folderLabel(folder, t) }
	});
	showRefusedMoveNotice(accountId, folder.folderRef, removed === 0 ? left : `${done} ${left}`);
}

/**
 * Redraws what the emptying changed. An open message of the folder is gone
 * from the server, so its detail closes first; the listing then reloads, which
 * unmounts the toolbar that held focus, so focus is placed again once the page
 * is back.
 *
 * The folder's unread badge takes the count the emptying answered with,
 * `unreadLeft`, rather than the folder list asked again: that asks each
 * folder's `STATUS` on another connection, and Gmail answered it with the
 * count from before the emptying, so an emptied Spam folder still said seven
 * unread (2026-12-07). Only a failure, which answers with no count and may
 * have emptied part of the folder, asks the list again.
 */
async function showWhatIsLeft(
	accountId: number,
	folderRef: string,
	unreadLeft: number | null
): Promise<void> {
	clearMessageSelection();
	const open = get(selectedMessage);
	// A detail still loading has no folder yet; it was opened from this listing.
	if (open && (!open.detail || open.detail.folderName === folderRef)) {
		const handled = await closeOpenDetail({ removedStableId: open.stableId });
		if (!handled) {
			clearSelection();
			await goto(currentFolderHref(), { reset: false });
		}
	}

	if (unreadLeft === null) {
		void refreshFolders(accountId).catch(() => {
			// The sidebar keeps its last counts; the next sync refreshes them.
		});
	} else {
		const shown = get(folderList).find((entry) => entry.folderRef === folderRef)?.unreadCount;
		if (shown !== undefined) adjustFolderUnread(accountId, folderRef, unreadLeft - shown);
	}

	if (groupedListingIsShowing()) {
		await reloadCurrentConversationsPage();
		const state = get(conversationsState);
		if (state.status !== 'ready') return;
		const first = state.page.content[0]?.latest.stableId;
		if (first) requestListFocusRestore(first);
		else requestEmptyListFocus();
		return;
	}
	await reloadCurrentPage();
	const state = get(messagesState);
	if (state.status !== 'ready') return;
	const first = state.page.content[0]?.stableId;
	if (first) requestListFocusRestore(first);
	else requestEmptyListFocus();
}

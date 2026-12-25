/**
 * Creating, renaming and deleting the user's own folders (#973), shared by the
 * folder menu in the mail pane and the command palette.
 *
 * The mail server does each before it answers, so what is left here is to show
 * the result: the folder list is read again, and when the folder on screen is
 * the one renamed or deleted, the app goes to its new name, or to the folder
 * it was in, or to the Inbox.
 */
import { get, writable } from 'svelte/store';
import {
	createFolder as createOnServer,
	deleteFolder as deleteOnServer,
	previewDeleteFolder,
	renameFolder as renameOnServer
} from '#lib/api/folders.js';
import { ApiError } from '#lib/api/client.js';
import { pushErrorToast, toErrorMessage } from '#lib/api/errors.js';
import { _ } from '#lib/i18n/index.js';
import { goToFolder, goToInbox } from '#lib/mail/actions.js';
import { folderLabel } from '#lib/mail/folderLabel.js';
import { closeRefusedMoveNotices, showRefusedMoveNotice } from '#lib/mail/refusedMoveNotice.js';
import { confirmAction } from '#lib/stores/confirmDialog.js';
import { folderNameDialog } from '#lib/stores/folderNameDialog.js';
import { refreshFolders } from '#lib/stores/folders.js';
import { pushToast } from '#lib/stores/toasts.js';
import type { FolderResponse } from '#lib/types.js';

/** Whether the folder is one the user made, and so may rename and delete. */
export function canChangeFolder(folder: FolderResponse | undefined): folder is FolderResponse {
	return folder?.role === 'USER';
}

/** Whether a new folder is offered inside this one: anywhere but the trash and the junk folder. */
export function canHoldNewFolder(folder: FolderResponse | undefined): folder is FolderResponse {
	return folder !== undefined && folder.role !== 'TRASH' && folder.role !== 'JUNK';
}

/**
 * A folder is being deleted. The menu button says so: the confirmation is
 * gone by then, and the server can take seconds.
 */
export const deletingFolder = writable(false);

/** Asks for a name and creates the folder, inside `parent` when there is one. */
export function createFolder(accountId: number, parent: FolderResponse | null): void {
	const t = get(_);
	folderNameDialog.set({
		title: t('folders.createTitle'),
		description: parent
			? t('folders.createInside', { values: { folder: folderLabel(parent, t) } })
			: undefined,
		initialName: '',
		submitLabel: t('folders.createAction'),
		submit: async (name) => {
			const created = await createOnServer(accountId, {
				name,
				parentRef: parent?.folderRef ?? null
			});
			await showFolders(accountId);
			pushToast(t('folders.created', { values: { folder: created.displayName } }), {
				tone: 'success'
			});
		}
	});
}

/** Asks for the folder's new name and renames it, with the folders inside it. */
export function renameFolder(accountId: number, folder: FolderResponse): void {
	if (!canChangeFolder(folder)) return;
	const t = get(_);
	folderNameDialog.set({
		title: t('folders.renameTitle', { values: { folder: folder.displayName } }),
		initialName: folder.displayName,
		submitLabel: t('folders.renameAction'),
		submit: async (name) => {
			const renamed = await renameOnServer(accountId, { folderRef: folder.folderRef, name });
			await showFolders(accountId);
			if (isShowing(accountId, folder.folderRef) && renamed.folderRef !== folder.folderRef) {
				await goToFolder(accountId, renamed.folderRef, { replace: true });
			}
			pushToast(t('folders.renamed', { values: { folder: renamed.displayName } }), {
				tone: 'success'
			});
		}
	});
}

/**
 * Asks the server what the folder holds, confirms it with the user, and
 * deletes the folder. The confirmed numbers go back with the request, so a
 * folder that got new mail meanwhile is kept.
 */
export async function deleteFolder(accountId: number, folder: FolderResponse): Promise<void> {
	if (!canChangeFolder(folder) || running) return;
	running = true;
	try {
		await confirmAndDelete(accountId, folder);
	} catch (err) {
		if (err instanceof ApiError && err.problem?.errorCode === 'FOLDER_HOLDS_REFUSED_MOVES') {
			// Said once, before a delete that takes those messages along.
			const kept = get(_)('folders.notDeleted', { values: { folder: folder.displayName } });
			showRefusedMoveNotice(accountId, folder.folderRef, `${kept} ${toErrorMessage(err)}`);
		} else {
			pushErrorToast(err);
		}
	} finally {
		deletingFolder.set(false);
		running = false;
	}
}

/** From the press to the end: a second press would stack a second confirmation. */
let running = false;

async function confirmAndDelete(accountId: number, folder: FolderResponse): Promise<void> {
	const t = get(_);
	const values = { folder: folder.displayName };
	const preview = await previewDeleteFolder(accountId, folder.folderRef);

	let description = 'folders.deleteEmptyConfirm';
	if (preview.messageCount > 0) {
		description = preview.messagesKept ? 'folders.deleteLabelConfirm' : 'folders.deleteConfirm';
	}
	const confirmed = await confirmAction({
		title: t('folders.deleteTitle', { values }),
		description: t(description, { values: { ...values, count: preview.messageCount } }),
		confirmLabel: t('folders.deleteAction'),
		cancelLabel: t('common.cancel'),
		tone: 'destructive'
	});
	if (!confirmed) return;

	deletingFolder.set(true);
	await deleteOnServer(accountId, {
		folderRef: folder.folderRef,
		messageCount: preview.messageCount,
		uidValidity: preview.uidValidity,
		uidNext: preview.uidNext
	});
	closeRefusedMoveNotices(accountId, folder.folderRef);
	const wasShowing = isShowing(accountId, folder.folderRef);
	await showFolders(accountId);
	if (wasShowing) {
		// In place of the deleted folder, which Back would show as an empty one.
		if (folder.parentRef) await goToFolder(accountId, folder.parentRef, { replace: true });
		else await goToInbox({ replace: true });
	}
	pushToast(t('folders.deleted', { values }), { tone: 'success' });
}

/** The folder's list or one of its messages is on screen, whatever is in the stores. */
function isShowing(accountId: number, folderRef: string): boolean {
	const [, section, account, folder] = window.location.pathname.split('/');
	return (
		section === 'mail' &&
		account === String(accountId) &&
		decodeURIComponent(folder ?? '') === folderRef
	);
}

/** The change is done; a list that cannot be read again says so in the pane itself. */
async function showFolders(accountId: number): Promise<void> {
	await refreshFolders(accountId).catch(() => undefined);
}

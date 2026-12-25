/**
 * What the app says of messages the server refused to move out of a folder
 * (audit B1-31). It is said once and the user has to act on it, so it stays on
 * screen until closed, wherever the user goes meanwhile. It therefore names its
 * folder, and goes once the folder has been emptied again. Nothing else closes
 * it: it stays when the user deletes the message by hand.
 */
import { dismissToast, pushToast } from '#lib/stores/toasts.js';

/** The notices shown for each folder. One the user closed may still be here. */
const shown = new Map<string, { id: number; message: string }[]>();

function keyOf(accountId: number, folderRef: string): string {
	return `${accountId}/${folderRef}`;
}

/** Shows the notice, in place of an older one for the folder in the same words. */
export function showRefusedMoveNotice(accountId: number, folderRef: string, message: string): void {
	const key = keyOf(accountId, folderRef);
	const older = shown.get(key) ?? [];
	for (const notice of older) if (notice.message === message) dismissToast(notice.id);
	const id = pushToast(message, { tone: 'error', ttl: 0 });
	shown.set(key, [...older.filter((notice) => notice.message !== message), { id, message }]);
}

/** Closes what was said of the folder: it has been emptied again. */
export function closeRefusedMoveNotices(accountId: number, folderRef: string): void {
	const key = keyOf(accountId, folderRef);
	for (const { id } of shown.get(key) ?? []) dismissToast(id);
	shown.delete(key);
}

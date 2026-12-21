/**
 * Opens the folder Mail starts on while the boot screen is still up (#1162).
 *
 * A start on `/` used to bring the shell up on `/` itself, which then asked for
 * the folder list and navigated on. To a screen reader that was a page of its
 * own between the boot and the mailbox: the document was renamed to the bare
 * workspace, focus landed on a <main> that held only the loading line, and the
 * navigation to the folder reset focus to the document, which NVDA read out
 * again with the line under its cursor before the folder's heading. Heard on
 * the installed build on 2026-12-21. Opened from here, the wait for the folder
 * list is one more line of the boot's own status, the shell's first page is
 * the mailbox, and the document is renamed once.
 *
 * It decides the way `/` does (routes/+page.ts, routes/+page.svelte): the
 * active account, the folder it last showed, else its INBOX, else its first
 * folder. Only on a start at `/`: a start at another address opens what that
 * address names, and a user who leaves during the wait (the Ctrl+number keys
 * and the command palette work on the boot screen) stays where they went, also
 * while the page they asked for is still on its way. Whatever keeps it from
 * deciding (no account, no folder, a list that fails or that the boot stops
 * waiting for) leaves the start on `/`, which shows that state once the shell
 * is up, as it always did.
 */
import { goto } from '$app/navigation';
import { navigating, page } from '$app/state';
import { get } from 'svelte/store';
import { accountsState, resolvedActiveAccountId, setActiveAccount } from '#lib/stores/accounts.js';
import { loadFolders } from '#lib/stores/folders.js';
import type { FolderResponse } from '#lib/types.js';
import { folderHref, lastFolderRef, pickEntryFolder } from './entryFolder.js';

interface StartFolderOptions {
	/** Called once there is a folder list to wait for, so the boot can say so. */
	onWait: () => void;
	/** The boot's own: aborted when it times out or a newer attempt replaces it. */
	signal: AbortSignal;
}

export async function openStartFolder({ onWait, signal }: StartFolderOptions): Promise<void> {
	if (leftRoot()) return;
	const accounts = get(accountsState);
	if (accounts.status !== 'ready' || accounts.accounts.length === 0) return;

	const accountId = get(resolvedActiveAccountId) ?? accounts.accounts[0].id;
	// Before the list is read, so the rest of the app agrees on which mailbox
	// this is, as in routes/+page.ts.
	setActiveAccount(accountId);

	onWait();
	const list = await folderListUnlessAborted(accountId, signal);
	if (list === null || signal.aborted || leftRoot()) return;
	const entry = pickEntryFolder(list, lastFolderRef(accountId));
	if (!entry) return;

	/*
	 * `reset: false`: the shell is not up, so there is nothing to put focus on
	 * yet, and SvelteKit's reset would focus <body> for a moment and take it
	 * away again, which NVDA reads as focus coming back into the document. The
	 * layout lands focus on the folder's heading once the shell exists.
	 */
	await goto(folderHref(accountId, entry), { replace: true, reset: false });
}

/**
 * Whether the start is no longer the decision on `/`: it is somewhere else, or
 * a navigation the user began is on its way there. A pending navigation has not
 * changed `page.route` yet, and a `goto` from here would replace it, so the
 * command the user picked in the palette would end in the Inbox instead.
 */
function leftRoot(): boolean {
	return page.route.id !== '/' || navigating.to !== null;
}

/**
 * The account's folder list, or `null` when it fails or the boot stops waiting.
 * Never rejects: a list that fails after the boot gave up would otherwise
 * surface as an unhandled rejection, reported as a client error.
 */
function folderListUnlessAborted(
	accountId: number,
	signal: AbortSignal
): Promise<FolderResponse[] | null> {
	return new Promise((resolve) => {
		if (signal.aborted) {
			resolve(null);
			return;
		}
		const onAbort = () => resolve(null);
		signal.addEventListener('abort', onAbort, { once: true });
		void loadFolders(accountId)
			.catch(() => null)
			.then((list) => {
				signal.removeEventListener('abort', onAbort);
				resolve(list);
			});
	});
}

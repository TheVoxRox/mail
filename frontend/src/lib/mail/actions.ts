/**
 * Navigation helpers for mail screens. Message mutations live in
 * `mail/mailbox.ts` and are imported directly by their consumers.
 */
import { goto } from '$app/navigation';
import { resolve } from '$app/paths';
import { get } from 'svelte/store';
import { pushErrorToast } from '#lib/api/errors.js';
import { triggerAccountSync } from '#lib/api/mailAction.js';
import { _ } from '#lib/i18n/index.js';
import { folders, loadFolders } from '#lib/stores/folders.js';
import { resolvedActiveAccountId, setActiveAccount } from '#lib/stores/accounts.js';
import { abandonManualSync, beginManualSync, syncingAccountIds } from '#lib/stores/manualSync.js';
import { announcePolite } from '#lib/stores/toasts.js';
import {
	clearSelection,
	requestListFocusRestore,
	selectedMessage
} from '#lib/stores/selectedMessage.js';
import {
	currentWorkspaceMode,
	workspaceHref,
	type WorkspaceMode
} from '#lib/stores/workspaceMode.js';
import { currentFolderHref } from '#lib/mail/currentListing.js';
import { pickEntryFolder } from '#lib/mail/entryFolder.js';

/**
 * goto's options, for a caller that opens the page with focus in hand: the
 * command palette passes `{ reset: false }` (CommandFocus, #1153).
 */
export type NavigationOptions = Parameters<typeof goto>[1];

export async function goToWorkspaceMode(
	mode: WorkspaceMode,
	options?: NavigationOptions
): Promise<void> {
	await goto(workspaceHref(mode), options);
}

export async function goToAccounts(options?: NavigationOptions): Promise<void> {
	await goto(resolve('settings/accounts'), options);
}

export async function goToSearch(options?: NavigationOptions): Promise<void> {
	const accountId = get(resolvedActiveAccountId);
	if (accountId == null) return;
	await goto(resolve('/search/[accountId]', { accountId: String(accountId) }), options);
}

export async function goToCompose(options?: NavigationOptions): Promise<void> {
	await goto(resolve('compose'), options);
}

/** The "Contact us" form in Settings, for a bug report or an idea. */
export async function goToFeedback(options?: NavigationOptions): Promise<void> {
	await goto(resolve('settings/feedback'), options);
}

export async function goToFolder(
	accountId: number,
	folderName: string,
	options?: NavigationOptions
): Promise<void> {
	setActiveAccount(accountId);
	await goto(
		resolve('/mail/[accountId]/[folderName]', {
			accountId: String(accountId),
			folderName: encodeURIComponent(folderName)
		}),
		options
	);
}

/**
 * The active account's Inbox (Ctrl+Shift+I), whatever folder Mail would
 * reopen on: `/` returns to the last folder shown (entryFolder.ts), so this
 * picks the folder itself and leaves the memory out. An account without an
 * Inbox opens on its first folder, as `/` would on a first visit. With no
 * account, or no folder list to pick from, `/` shows the state that explains
 * why.
 */
export async function goToInbox(options?: NavigationOptions): Promise<void> {
	const accountId = get(resolvedActiveAccountId);
	if (accountId == null) {
		await goto(resolve('/'), options);
		return;
	}
	const cached = get(folders);
	const list = cached.length > 0 ? cached : await loadFolders(accountId).catch(() => []);
	const inbox = pickEntryFolder(list);
	if (!inbox) {
		await goto(resolve('/'), options);
		return;
	}
	await goToFolder(accountId, inbox.folderRef, options);
}

export async function switchToAccount(
	accountId: number,
	options?: NavigationOptions
): Promise<void> {
	setActiveAccount(accountId);
	const mode = currentWorkspaceMode();
	await goto(workspaceHref(mode), options);
}

/**
 * Synchronises the active account now: the Synchronise button, the palette
 * command and Ctrl+M, Outlook's Send/Receive All. There is no outbox to send —
 * a message leaves when it is sent — so receiving is all of it, and for the
 * active account, as the button always did.
 *
 * One path for all three because the palette used to have its own: it said
 * nothing when the sync started, left the button looking idle through the
 * pass, and followed the trigger with the folder refresh the button had
 * dropped (see below).
 *
 * "Is a sync running" lives in `manualSync`, which the end of the pass on the
 * notification stream clears. A second press while it runs is refused and
 * says so: the button shows the state, the key and the palette have nothing
 * else to tell the user it landed.
 */
export async function syncCurrentAccount(): Promise<void> {
	const accountId = get(resolvedActiveAccountId);
	if (accountId == null) return;
	if (get(syncingAccountIds).includes(accountId)) {
		announcePolite(get(_)('nav.syncAlreadyRunning'));
		return;
	}
	beginManualSync(accountId);
	try {
		await triggerAccountSync(accountId);
	} catch (err) {
		// Nothing was accepted, so no pass is coming to report the end and the
		// button would otherwise wait out its whole timeout.
		abandonManualSync(accountId);
		pushErrorToast(err);
		return;
	}
	/*
	 * Announce on the 202. "Started" becomes true the moment the trigger is
	 * accepted, and there is nothing left to wait for: this used to be followed
	 * by a folder refresh, which fetched the counts as they were *before* the
	 * sync it had just started — and queued behind the IMAP lock that sync was
	 * already holding, putting the announcement ~3.7 s late (measured). The
	 * counts now arrive with `sync_cycle_completed`, at the moment they mean
	 * something.
	 */
	announcePolite(get(_)('nav.syncStarted'));
}

export async function closeCurrentMessageDetail(options?: {
	restoreFocus?: boolean;
}): Promise<void> {
	const restoreFocus = options?.restoreFocus ?? false;
	const stableId = get(selectedMessage)?.stableId;

	if (restoreFocus && stableId) {
		requestListFocusRestore(stableId);
	}

	clearSelection();
	/*
	 * reset: false: the restore above lands on the list row as soon as the store
	 * changes, which with a split reading pane (list already mounted next to
	 * the detail) happens *before* this navigation settles — SvelteKit's own
	 * post-navigation focus reset would then drop focus back on <body> and the
	 * layout's afterNavigate would park it on <main>. Measured: without the
	 * flag, Esc on a message the roving selection opened ends on <main>.
	 */
	await goto(currentFolderHref(), { reset: false });
}

export async function replyToMessage(
	stableId: string,
	all = false,
	options?: NavigationOptions
): Promise<void> {
	await goto(
		`${resolve('compose')}?reply=${encodeURIComponent(stableId)}&all=${all ? '1' : '0'}`,
		options
	);
}

export async function forwardMessage(stableId: string, options?: NavigationOptions): Promise<void> {
	await goto(`${resolve('compose')}?forward=${encodeURIComponent(stableId)}`, options);
}

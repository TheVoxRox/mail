/**
 * SSE notifications: after each `sync_completed` invalidates the current
 * message list page (if it matches the notified account/folder) and forces
 * a folder refresh for that account (unread counts). `sync_cycle_completed`
 * does the same for a whole user-triggered pass and is what ends the
 * Synchronise button's wait.
 */

import { get, writable } from 'svelte/store';
import { _ } from 'svelte-i18n';
import { accountShortLabel } from '#lib/accounts/accountLabel.js';
import { reauthRemedy } from '#lib/api/errors.js';
import { SseClient } from '#lib/api/notifications.js';
import { triggerAccountSync } from '#lib/api/mailAction.js';
import { folderLabel } from '#lib/mail/folderLabel.js';
import { notifyArrivedMail } from '#lib/newMailNotifications.js';
import type {
	FolderResponse,
	SendNotification,
	StreamNotification,
	SyncCycleNotification,
	SyncNotification,
	SyncStatusNotification
} from '#lib/types.js';
import { messagesState, reloadCurrentPage } from './messages.js';
import { conversationsState, reloadCurrentConversationsPage } from './conversations.js';
import { refreshFolders } from './folders.js';
import { accountsState, refreshAccounts } from './accounts.js';
import {
	failingSyncAccountIds,
	forgetPauseAnnouncement,
	markSyncFailed,
	markSyncRecovered,
	takePauseAnnouncement
} from './syncHealth.js';
import { completeManualSync, releaseManualSyncsOnStreamLoss } from './manualSync.js';
import { refreshSelectedDetail, selectedMessage } from './selectedMessage.js';
import { dismissToast, pushToast } from './toasts.js';

type NotificationsStatus = 'idle' | 'connecting' | 'open' | 'error';

export const notificationsStatus = writable<NotificationsStatus>('idle');
export const lastSync = writable<SyncNotification | null>(null);

let client: SseClient | null = null;

export function startNotifications(): void {
	/*
	 * Every boot calls this, the one after an automatic backend restart too, and
	 * that later boot keeps the account list it read before the restart — so a
	 * client that already exists means the list predates the backend now running.
	 */
	void announcePausedSyncs(client !== null).catch(() => undefined);
	if (client) return;
	notificationsStatus.set('connecting');
	client = new SseClient({
		onOpen: () => notificationsStatus.set('open'),
		onError: () => {
			notificationsStatus.set('error');
			// A reconnect opens a fresh emitter and nothing is replayed, so a
			// completion that has not arrived by now never will.
			releaseManualSyncsOnStreamLoss();
		}
	});
	client.on(handleStreamNotification);
	client.start();
	retryFailingAccountsOnReconnect();
}

/**
 * A machine that comes back online must not wait out the sync interval.
 *
 * Recovery is only noticed by a pass that completes cleanly, and passes are
 * scheduled every five minutes, so plugging the cable back in used to produce
 * nothing at all: measured on 2026-09-03, the recovery announcement arrived
 * five minutes later, long after the user had stopped listening, and until then
 * every surface on screen still described an outage that was over. Pressing
 * Synchronise would have shortened it — but nothing tells the user that.
 *
 * Scoped to accounts already known to be failing, so a flapping adapter cannot
 * turn this into a sync trigger for a healthy mailbox. The pass reports its own
 * completion the way a pressed button's would; that is the point, since it is
 * the answer the user is waiting for.
 */
function retryFailingAccountsOnReconnect(): void {
	if (typeof window === 'undefined') return;
	window.addEventListener('online', () => {
		for (const accountId of get(failingSyncAccountIds)) {
			void triggerAccountSync(accountId).catch(() => undefined);
		}
	});
}

export function handleStreamNotification(event: StreamNotification): void {
	if (event.type === 'send_completed' || event.type === 'send_failed') {
		handleSendOutcome(event as SendNotification);
		return;
	}
	if (event.type === 'sync_completed') {
		handleSyncCompleted(event as SyncNotification);
		return;
	}
	if (event.type === 'sync_cycle_completed') {
		handleSyncCycleCompleted(event as SyncCycleNotification);
		return;
	}
	if (event.type === 'sync_failed' || event.type === 'sync_recovered') {
		void handleSyncStatus(event as SyncStatusNotification);
	}
}

/**
 * A sync failure or recovery. The backend emits these on the transition only,
 * so one toast per event is one toast per state change — not one every five
 * minutes for as long as a mail server stays down.
 *
 * The failure toast is persistent (`ttl: 0`) like the send failure: "mail
 * stopped arriving" must not scroll away unnoticed. The lasting indicator lives
 * in the sidebar; the toast only tells the user the moment it happened.
 */
async function handleSyncStatus(event: SyncStatusNotification): Promise<void> {
	// A transition the backend reports means the standing error moved on, so a
	// pause that follows it is announced again (announcePausedSyncs).
	forgetPauseAnnouncement(event.accountId);
	// Refetch first: the toast text is the account's localized `lastError`, which
	// the backend resolves in AccountMapper. Refetching also keeps Settings →
	// Accounts in step, so the two surfaces describe the same failure.
	const accounts = await refreshAccounts();
	const account = accounts.find((candidate) => candidate.id === event.accountId);
	const accountLabel = account?.email ?? `#${event.accountId}`;
	const translate = get(_);

	if (event.type === 'sync_recovered') {
		markSyncRecovered(event.accountId);
		/*
		 * Reload what the outage left broken. A failed folder refresh puts the
		 * sidebar into its error state and takes the whole folder list out of the
		 * tab order, and nothing else ever retried it: recovery only refetched
		 * accounts, and the folder list is refreshed by `sync_cycle_completed`,
		 * which a scheduled pass with nobody waiting does not send. Measured
		 * during an NVDA session on 2026-09-03 — the account recovered, the
		 * failure indicator disappeared as it should, and the user was left with
		 * a stale error where the navigation used to be until they reloaded the
		 * app.
		 */
		void refreshFolders(event.accountId).catch(() => []);
		const messages = get(messagesState);
		if (messages.status !== 'idle' && messages.context.accountId === event.accountId) {
			void reloadCurrentPage();
		}
		const conversations = get(conversationsState);
		if (conversations.status !== 'idle' && conversations.context.accountId === event.accountId) {
			void reloadCurrentConversationsPage();
		}
		refreshOpenMessageIn();
		pushToast(translate('toast.syncRecovered', { values: { account: accountLabel } }), {
			tone: 'success',
			ttl: 6000
		});
		return;
	}

	markSyncFailed(event.accountId);
	const detail = account?.lastError;
	const message = detail
		? translate('toast.syncFailedDetail', { values: { account: accountLabel, detail } })
		: translate('toast.syncFailed', { values: { account: accountLabel } });
	// The detail of a sync that stopped for a new sign-in tells the user to open
	// Settings, Accounts; the toast takes them there, as the request errors do.
	pushToast(message, {
		tone: 'error',
		ttl: 0,
		...(account?.requiresReauth ? { action: reauthRemedy() } : {})
	});
}

/** The standing error the backend's crash guard writes when it pauses a sync. */
const SYNC_PAUSED_CODE = 'MAIL_SYNC_PAUSED_AFTER_CRASHES';

/**
 * Tells the user about a sync the backend paused while it started.
 *
 * The pause is decided before the backend takes its first request
 * (SyncCrashGuard.java), so the `sync_failed` it would send has nobody to
 * reach: the stream connects later and nothing is replayed. The pause stays
 * in the account's standing error, so a boot that finds it says so as the
 * event would have — the toast and the indicator — once per pause, also for an
 * account the indicator already shows failing for an older reason.
 *
 * @param refetch whether the account list predates this backend. A boot after
 *   an automatic restart keeps the list it had, which was read before the
 *   pause existed.
 */
export async function announcePausedSyncs(refetch: boolean): Promise<void> {
	const state = get(accountsState);
	const accounts = refetch
		? await refreshAccounts()
		: state.status === 'ready'
			? state.accounts
			: [];
	const translate = get(_);
	for (const account of accounts) {
		if (account.lastErrorCode !== SYNC_PAUSED_CODE) {
			forgetPauseAnnouncement(account.id);
			continue;
		}
		if (!takePauseAnnouncement(account.id)) continue;
		markSyncFailed(account.id);
		const message = account.lastError
			? translate('toast.syncFailedDetail', {
					values: { account: account.email, detail: account.lastError }
				})
			: translate('toast.syncFailed', { values: { account: account.email } });
		pushToast(message, { tone: 'error', ttl: 0 });
	}
}

/*
 * Pending sends are tracked outside any component (the compose view unmounts
 * right after the request) so the eventual SSE outcome can resolve the right
 * "sending…" toast. An outcome that arrives before the composer managed to
 * register (the 202 response and the SSE event race) is parked for a short
 * TTL and resolved immediately at registration. If the outcome never arrives
 * (e.g. SSE was disconnected), the fallback timer flips the pending toast to
 * a visible warning instead of silently dropping it — the user must not be
 * left believing the message went out.
 */
interface PendingSend {
	toastId: number;
	recipient: string;
	timer: ReturnType<typeof setTimeout>;
}

interface ParkedOutcome {
	event: SendNotification;
	timer: ReturnType<typeof setTimeout>;
}

const PENDING_SEND_FALLBACK_MS = 60_000;
const PARKED_OUTCOME_TTL_MS = 30_000;
const pendingSends = new Map<string, PendingSend>();
const parkedOutcomes = new Map<string, ParkedOutcome>();

export function registerPendingSend(sendId: string, recipient: string): void {
	const parked = parkedOutcomes.get(sendId);
	if (parked) {
		// The outcome beat the registration — resolve it now, no pending toast.
		clearTimeout(parked.timer);
		parkedOutcomes.delete(sendId);
		renderSendOutcome(parked.event, recipient);
		return;
	}
	const translate = get(_);
	const toastId = pushToast(translate('toast.sendPending', { values: { recipient } }), {
		tone: 'info',
		ttl: 0
	});
	const timer = setTimeout(() => {
		pendingSends.delete(sendId);
		dismissToast(toastId);
		pushToast(translate('toast.sendUnverified', { values: { recipient } }), {
			tone: 'error',
			ttl: 0
		});
	}, PENDING_SEND_FALLBACK_MS);
	pendingSends.set(sendId, { toastId, recipient, timer });
}

function handleSendOutcome(event: SendNotification): void {
	const pending = pendingSends.get(event.sendId);
	if (!pending) {
		const timer = setTimeout(() => parkedOutcomes.delete(event.sendId), PARKED_OUTCOME_TTL_MS);
		parkedOutcomes.set(event.sendId, { event, timer });
		return;
	}
	clearTimeout(pending.timer);
	dismissToast(pending.toastId);
	pendingSends.delete(event.sendId);
	renderSendOutcome(event, pending.recipient);
}

function renderSendOutcome(event: SendNotification, recipient: string): void {
	const translate = get(_);
	if (event.type === 'send_completed') {
		pushToast(translate('toast.sendCompleted', { values: { recipient } }), {
			tone: 'success',
			ttl: 6000
		});
		return;
	}
	// A brand-new compose whose content the backend parked as a recovery draft
	// (B2) gets a message pointing at Drafts — the composer is long unmounted.
	const message = event.recoveryDraftStableId
		? translate('toast.sendFailedRecoveryDraft', { values: { recipient } })
		: translate('toast.sendFailed', { values: { recipient } });
	pushToast(message, { tone: 'error', ttl: 0 });
}

function handleSyncCompleted(event: SyncNotification): void {
	lastSync.set(event);

	const state = get(messagesState);
	/*
	 * Also cover the `loading` state: on first entry into a not-yet-synced
	 * folder the sync may finish before the (empty) DB response returns.
	 * Without this, after the original request finishes the page would
	 * still appear empty even though messages are already in the DB. The
	 * token in loadPage ensures the original (stale) response is dropped.
	 */
	if (
		state.status !== 'idle' &&
		state.context.accountId === event.accountId &&
		state.context.folderName === event.folderName
	) {
		void reloadCurrentPage();
	}

	// The conversation-grouped view mirrors the same folder; refresh it too when
	// it is the one currently loaded (only one of the two is mounted at a time).
	const convState = get(conversationsState);
	if (
		convState.status !== 'idle' &&
		convState.context.accountId === event.accountId &&
		convState.context.folderName === event.folderName
	) {
		void reloadCurrentConversationsPage();
	}

	refreshOpenMessageIn(event.folderName);

	/*
	 * The refreshed list also resolves the folder label for the announcement
	 * below. The SSE event carries only the raw server-side name (folderRef),
	 * and the account-scoped `folders` derived store cannot be used instead:
	 * the event may belong to a non-active account.
	 */
	const refreshedFolders = refreshFolders(event.accountId).catch((): FolderResponse[] => []);

	/*
	 * Only mail that arrived is news. Every other download — a first sync's
	 * window, the copy of a sent message mirrored into Sent, a hole refilled —
	 * reloads the list above and stays quiet: "1 new message" in Sent for what
	 * the user just wrote, or a first sync read out folder by folder, is noise
	 * that buries the announcements that matter.
	 */
	if (event.arrivedMessagesCount > 0) {
		void announceNewMessages(event, refreshedFolders);
	}
}

/**
 * The open message follows a sync of the folder it is in, as the list does: a
 * flag another client changed reaches the list on the same event, and the pane
 * must not go on saying the opposite. Without a folder, any folder of the
 * account may have changed. A message whose folder is not known is asked for
 * anyway; an answer that matches what is shown changes nothing.
 */
function refreshOpenMessageIn(folderName?: string): void {
	const shownIn = get(selectedMessage)?.detail?.folderName;
	if (folderName !== undefined && shownIn !== undefined && shownIn !== folderName) return;
	void refreshSelectedDetail();
}

/**
 * A user-triggered pass finished. It lets the Synchronise button stop waiting
 * on the truth rather than on its own request returning. The reloads below are
 * a second chance at what each changed folder's `sync_completed` already did:
 * a pass the user waited for ends on the current state even when one of those
 * events was lost on the way, which the stream does not replay.
 */
function handleSyncCycleCompleted(event: SyncCycleNotification): void {
	completeManualSync(event.accountId, event.newMessagesCount, event.allFoldersSynced);

	const state = get(messagesState);
	if (state.status !== 'idle' && state.context.accountId === event.accountId) {
		void reloadCurrentPage();
	}

	const convState = get(conversationsState);
	if (convState.status !== 'idle' && convState.context.accountId === event.accountId) {
		void reloadCurrentConversationsPage();
	}

	refreshOpenMessageIn();
	void refreshFolders(event.accountId).catch(() => []);
}

async function announceNewMessages(
	event: SyncNotification,
	foldersPromise: Promise<FolderResponse[]>
): Promise<void> {
	const folder = (await foldersPromise).find((f) => f.folderRef === event.folderName);
	const accountsNow = get(accountsState);
	const known = accountsNow.status === 'ready' ? accountsNow.accounts : [];
	const account = known.find((a) => a.id === event.accountId);
	const accountLabel = account ? accountShortLabel(account, known) : `#${event.accountId}`;
	const translate = get(_);
	const folderName = folder ? folderLabel(folder, translate) : event.folderName;
	const message = translate('toast.newMessages', {
		values: {
			count: event.arrivedMessagesCount,
			account: accountLabel,
			folder: folderName
		}
	});
	pushToast(message, { tone: 'success', ttl: 6000 });

	/*
	 * The toast above reaches only someone looking at the window; the same
	 * sentence goes to Windows for whoever is not. Rust drops it if the window
	 * has the focus, since the toast was just read out there.
	 */
	await notifyArrivedMail(
		{ count: event.arrivedMessagesCount, account: accountLabel, folder: folderName },
		translate
	).catch((err) => console.warn('[notifications] Windows notification failed', err));
}

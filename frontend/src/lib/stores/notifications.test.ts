import { get } from 'svelte/store';
import { addMessages, init } from 'svelte-i18n';
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';
import csMessages from '#lib/i18n/messages/cs.json';
import { listAccounts } from '#lib/api/accounts.js';
import { listFolders } from '#lib/api/folders.js';
import { getMessageDetail } from '#lib/api/mailRead.js';
import { notifyArrivedMail } from '#lib/newMailNotifications.js';
import {
	announcePausedSyncs,
	handleStreamNotification,
	lastSync,
	registerPendingSend,
	startNotifications
} from './notifications.js';
import { accountsState } from './accounts.js';
import { failingSyncAccounts, resetSyncHealth } from './syncHealth.js';
import { beginManualSync, resetManualSync, syncingAccountIds } from './manualSync.js';
import { politeAnnouncements, toasts } from './toasts.js';
import { selectedMessage } from './selectedMessage.js';
import type {
	AccountResponse,
	MailDetailResponse,
	SendNotification,
	SyncNotification,
	SyncStatusNotification
} from '#lib/types.js';

vi.mock('#lib/api/accounts.js', () => ({ listAccounts: vi.fn() }));
vi.mock('#lib/api/folders.js', () => ({ listFolders: vi.fn(() => Promise.resolve([])) }));
vi.mock('#lib/api/mailRead.js', () => ({ getMessageDetail: vi.fn(), getMessageContent: vi.fn() }));
// The Windows side has its own suite (newMailNotifications.test.ts); here only
// what the store hands it matters.
vi.mock('#lib/newMailNotifications.js', () => ({
	notifyArrivedMail: vi.fn(() => Promise.resolve(false))
}));
// Only startNotifications opens a stream; nothing here needs a real one.
vi.mock('#lib/api/notifications.js', () => ({
	SseClient: class {
		on(): void {}
		start(): void {}
	}
}));

beforeAll(() => {
	addMessages('cs', csMessages);
	void init({ fallbackLocale: 'cs', initialLocale: 'cs' });
});

describe('pending send outcome handling', () => {
	beforeEach(() => {
		vi.useFakeTimers();
		toasts.set([]);
	});

	afterEach(() => {
		vi.useRealTimers();
	});

	function completed(sendId: string): SendNotification {
		return {
			type: 'send_completed',
			sendId,
			accountId: 1,
			errorCode: null,
			recoveryDraftStableId: null
		};
	}

	function failed(sendId: string, recoveryDraftStableId: string | null = null): SendNotification {
		return {
			type: 'send_failed',
			sendId,
			accountId: 1,
			errorCode: 'SMTP_SEND_FAILED',
			recoveryDraftStableId
		};
	}

	function toastMessages(): string[] {
		return get(toasts).map((toast) => toast.message);
	}

	it('resolves the pending toast when the outcome follows the registration', () => {
		registerPendingSend('send-a', 'jana@example.com');
		expect(toastMessages()).toEqual(['Odesílá se příjemci jana@example.com…']);

		handleStreamNotification(completed('send-a'));
		expect(toastMessages()).toEqual(['Zpráva odeslána příjemci jana@example.com.']);
	});

	it('parks an outcome that beats the registration and resolves it immediately at register time', () => {
		// SSE can deliver the outcome before the 202 response reaches the client.
		handleStreamNotification(completed('send-b'));
		expect(toastMessages()).toEqual([]);

		registerPendingSend('send-b', 'jana@example.com');
		// No transient "sending…" toast — straight to the outcome.
		expect(toastMessages()).toEqual(['Zpráva odeslána příjemci jana@example.com.']);
	});

	it('expires a parked outcome after its TTL', () => {
		handleStreamNotification(completed('send-c'));
		vi.advanceTimersByTime(30_000);

		registerPendingSend('send-c', 'jana@example.com');
		expect(toastMessages()).toEqual(['Odesílá se příjemci jana@example.com…']);
	});

	it('flips the pending toast to a visible warning when no outcome arrives within 60 s', () => {
		registerPendingSend('send-d', 'jana@example.com');
		vi.advanceTimersByTime(60_000);

		const remaining = get(toasts);
		expect(remaining).toHaveLength(1);
		expect(remaining[0].message).toBe(
			'Výsledek odeslání příjemci jana@example.com se nepodařilo ověřit – zkontrolujte složku Odeslané.'
		);
		expect(remaining[0].tone).toBe('error');

		// A very late outcome after the fallback is parked, not lost silently.
		handleStreamNotification(completed('send-d'));
		expect(get(toasts)).toHaveLength(1);
	});

	it('points the user at Drafts when a failed send parked a recovery draft', () => {
		registerPendingSend('send-e', 'jana@example.com');
		handleStreamNotification(failed('send-e', 'draft-999'));

		expect(toastMessages()).toEqual([
			'Zprávu se nepodařilo odeslat příjemci jana@example.com. Obsah je uložen ve složce Rozepsané.'
		]);
	});

	it('keeps the plain failure message when there is no recovery draft', () => {
		registerPendingSend('send-f', 'jana@example.com');
		handleStreamNotification(failed('send-f'));

		expect(toastMessages()).toEqual(['Zprávu se nepodařilo odeslat příjemci jana@example.com.']);
	});
});

describe('sync cycle completion', () => {
	beforeEach(() => {
		resetManualSync();
		politeAnnouncements.set([]);
	});

	afterEach(() => {
		resetManualSync();
	});

	it('ends the wait for the account the finished pass belongs to', () => {
		beginManualSync(4);
		beginManualSync(9);

		handleStreamNotification({
			type: 'sync_cycle_completed',
			accountId: 4,
			newMessagesCount: 0,
			allFoldersSynced: true,
			timestamp: '2026-08-31T10:00:00Z'
		});

		expect(get(syncingAccountIds)).toEqual([9]);
		expect(get(politeAnnouncements).map((entry) => entry.message)).toContain(
			'Synchronizace dokončena, žádné nové zprávy.'
		);
	});
});

describe('new mail in a folder', () => {
	function account(id: number, accountName: string, email: string): AccountResponse {
		return { ...({} as AccountResponse), id, accountName, email };
	}

	beforeEach(() => {
		toasts.set([]);
		lastSync.set(null);
		vi.mocked(notifyArrivedMail).mockClear();
		vi.mocked(listFolders).mockClear();
		accountsState.set({
			status: 'ready',
			accounts: [account(3, 'Work', 'jana@example.com')]
		});
	});

	function synced(
		newMessagesCount: number,
		arrivedMessagesCount: number,
		folderName = 'INBOX'
	): SyncNotification {
		return {
			type: 'sync_completed',
			accountId: 3,
			folderName,
			newMessagesCount,
			arrivedMessagesCount,
			timestamp: '2026-11-09T10:00:00Z'
		};
	}

	/** Lets the folder refresh resolve, which is what the announcement waits on. */
	async function settle(): Promise<void> {
		await new Promise((resolve) => setTimeout(resolve, 0));
	}

	it('announces only the mail that arrived, in the toast and to Windows alike', async () => {
		// Five downloaded, two of them new mail: three were holes refilled
		// inside the mirror, which reload the list but are no news.
		handleStreamNotification(synced(5, 2));

		await vi.waitFor(() => expect(notifyArrivedMail).toHaveBeenCalledOnce());
		expect(vi.mocked(notifyArrivedMail).mock.calls[0]?.[0]).toEqual(
			expect.objectContaining({ count: 2, folder: 'INBOX' })
		);
		expect(get(toasts)).toHaveLength(1);
		expect(get(toasts)[0]?.message).toMatch(/^2 /);
	});

	it('keeps a download that is not news quiet, while the folder still refreshes', async () => {
		// The copy of a message the user just sent, mirrored into Sent with the
		// next cycle: the folder changed, nothing arrived.
		handleStreamNotification(synced(1, 0, '[Gmail]/Sent'));
		await settle();

		expect(listFolders).toHaveBeenCalledWith(3);
		expect(get(lastSync)?.folderName).toBe('[Gmail]/Sent');
		expect(get(toasts)).toEqual([]);
		expect(notifyArrivedMail).not.toHaveBeenCalled();
	});

	it('names the account by its name, not its address', async () => {
		handleStreamNotification(synced(2, 2));

		await vi.waitFor(() => expect(get(toasts)).toHaveLength(1));
		expect(get(toasts)[0]?.message).toMatch(/, Work, INBOX$/);
		expect(vi.mocked(notifyArrivedMail).mock.calls[0]?.[0]).toEqual(
			expect.objectContaining({ account: 'Work' })
		);
	});

	it('adds the address where another account carries the same name', async () => {
		// The default name is the capitalised domain, so two Gmail accounts both
		// start as "Gmail" and the name alone would not say which one.
		accountsState.set({
			status: 'ready',
			accounts: [account(3, 'Gmail', 'jana@gmail.com'), account(8, 'Gmail', 'petr@gmail.com')]
		});

		handleStreamNotification(synced(1, 1));

		await vi.waitFor(() => expect(get(toasts)).toHaveLength(1));
		expect(get(toasts)[0]?.message).toMatch(/, Gmail: jana@gmail\.com, INBOX$/);
	});
});

describe('the open message after a sync', () => {
	function shown(folderName: string, seen: boolean): MailDetailResponse {
		return { stableId: 'open-1', folderName, seen } as unknown as MailDetailResponse;
	}

	beforeEach(() => {
		vi.mocked(getMessageDetail).mockReset();
		vi.mocked(getMessageDetail).mockResolvedValue(shown('INBOX', false));
		selectedMessage.set({
			stableId: 'open-1',
			detail: shown('INBOX', true),
			content: null,
			loading: false,
			error: null,
			notFound: false
		});
	});

	afterEach(() => {
		selectedMessage.set(null);
	});

	function synced(folderName: string): SyncNotification {
		return {
			type: 'sync_completed',
			accountId: 3,
			folderName,
			newMessagesCount: 0,
			arrivedMessagesCount: 0,
			timestamp: '2026-12-13T10:00:00Z'
		};
	}

	it('follows a sync of the folder it is in, as the list does', async () => {
		// Another client marked it unread: the cycle downloaded nothing.
		handleStreamNotification(synced('INBOX'));

		await vi.waitFor(() => expect(get(selectedMessage)?.detail?.seen).toBe(false));
		expect(getMessageDetail).toHaveBeenCalledWith('open-1');
	});

	it('is not asked for again on a sync of another folder', () => {
		handleStreamNotification(synced('Archive'));

		expect(getMessageDetail).not.toHaveBeenCalled();
	});

	it('follows a finished pass of the account, whichever folders it changed', async () => {
		handleStreamNotification({
			type: 'sync_cycle_completed',
			accountId: 3,
			newMessagesCount: 0,
			allFoldersSynced: true,
			timestamp: '2026-12-13T10:00:00Z'
		});

		await vi.waitFor(() => expect(get(selectedMessage)?.detail?.seen).toBe(false));
	});
});

describe('sync status notifications', () => {
	const account: AccountResponse = {
		...({} as AccountResponse),
		id: 4,
		email: 'jana@example.com',
		// The shape the backend actually produces since the cause classification:
		// a localized sentence that stands on its own, with no exception class name
		// and no English developer string inside it.
		lastError: 'Nepodařilo se spojit s poštovním serverem. Zkontrolujte připojení k internetu.',
		lastErrorCode: 'MAIL_SYNC_CONNECTION_FAILED',
		lastErrorArgs: {}
	};

	beforeEach(() => {
		toasts.set([]);
		resetSyncHealth();
		accountsState.set({ status: 'ready', accounts: [account] });
		vi.mocked(listAccounts).mockResolvedValue([account]);
	});

	function statusEvent(type: 'sync_failed' | 'sync_recovered'): SyncStatusNotification {
		return {
			type,
			accountId: 4,
			errorCode: type === 'sync_failed' ? 'MAIL_SYNC_CONNECTION_FAILED' : null,
			timestamp: '2026-08-06T10:00:00Z'
		};
	}

	it('surfaces a failure as a persistent toast carrying the localized detail', async () => {
		handleStreamNotification(statusEvent('sync_failed'));
		await vi.waitFor(() => expect(get(toasts)).toHaveLength(1));

		const [toast] = get(toasts);
		expect(toast.message).toBe(
			'Účet jana@example.com: Nepodařilo se spojit s poštovním serverem. Zkontrolujte připojení k internetu.'
		);
		// Persistent: "mail stopped arriving" must not scroll away unnoticed.
		expect(toast.tone).toBe('error');
		expect(toast.ttl).toBe(0);
		expect(get(failingSyncAccounts).map((a) => a.id)).toEqual([4]);
		// Nothing about this failure is fixed in Settings, Accounts.
		expect(toast).not.toHaveProperty('action');
	});

	it('links a sync stopped for a new sign-in to the account list', async () => {
		vi.mocked(listAccounts).mockResolvedValue([
			{ ...account, requiresReauth: true, lastErrorCode: 'OAUTH2_IMAP_ACCESS_DENIED' }
		]);
		handleStreamNotification(statusEvent('sync_failed'));
		await vi.waitFor(() => expect(get(toasts)).toHaveLength(1));

		const [toast] = get(toasts);
		expect(toast.ttl).toBe(0);
		expect(toast.action?.href).toBe('/settings/accounts');
	});

	it('clears the indicator on recovery', async () => {
		handleStreamNotification(statusEvent('sync_failed'));
		await vi.waitFor(() => expect(get(failingSyncAccounts)).toHaveLength(1));

		vi.mocked(listAccounts).mockResolvedValue([
			{ ...account, lastError: null, lastErrorCode: null }
		]);
		handleStreamNotification(statusEvent('sync_recovered'));

		await vi.waitFor(() => expect(get(failingSyncAccounts)).toHaveLength(0));
		expect(get(toasts).at(-1)?.message).toBe('Synchronizace účtu jana@example.com znovu funguje.');
	});

	describe('a sync the backend paused while it started', () => {
		/*
		 * SyncCrashGuard pauses before the backend takes a request, so no sync_failed
		 * reaches a stream that is not connected yet; the boot reads it off the
		 * account instead.
		 */
		const pausedDetail =
			'Sync of this account is paused because the app kept closing while it ran.';
		const paused: AccountResponse = {
			...account,
			lastError: pausedDetail,
			lastErrorCode: 'MAIL_SYNC_PAUSED_AFTER_CRASHES'
		};

		it('is announced the way a sync_failed would be, from the list the boot loaded', async () => {
			accountsState.set({ status: 'ready', accounts: [paused] });

			await announcePausedSyncs(false);

			expect(listAccounts).not.toHaveBeenCalled();
			const [toast] = get(toasts);
			expect(toast.message).toContain('jana@example.com');
			expect(toast.message).toContain(pausedDetail);
			expect(toast.tone).toBe('error');
			expect(toast.ttl).toBe(0);
			expect(get(failingSyncAccounts).map((a) => a.id)).toEqual([4]);
		});

		it('refetches a list that predates an automatic restart', async () => {
			vi.mocked(listAccounts).mockClear();
			vi.mocked(listAccounts).mockResolvedValue([paused]);

			await announcePausedSyncs(true);

			expect(listAccounts).toHaveBeenCalledOnce();
			expect(get(toasts)).toHaveLength(1);
		});

		it('is announced once, not again on the next boot of the same page', async () => {
			accountsState.set({ status: 'ready', accounts: [paused] });

			await announcePausedSyncs(false);
			await announcePausedSyncs(false);

			expect(get(toasts)).toHaveLength(1);
		});

		it('is looked for on every boot, with the list refetched once a stream already exists', async () => {
			accountsState.set({ status: 'ready', accounts: [paused] });
			vi.mocked(listAccounts).mockClear();
			vi.mocked(listAccounts).mockResolvedValue([paused]);

			// The first boot of the page: the list was loaded a moment ago.
			startNotifications();
			await vi.waitFor(() => expect(get(toasts)).toHaveLength(1));
			expect(listAccounts).not.toHaveBeenCalled();

			// The boot after an automatic restart keeps the list it had.
			resetSyncHealth();
			toasts.set([]);
			startNotifications();
			await vi.waitFor(() => expect(get(toasts)).toHaveLength(1));
			expect(listAccounts).toHaveBeenCalledOnce();
		});

		it('leaves any other standing error to the event that reported it', async () => {
			await announcePausedSyncs(false);

			expect(get(toasts)).toHaveLength(0);
			expect(get(failingSyncAccounts)).toHaveLength(0);
		});

		it('is announced for an account the indicator already shows failing for an older reason', async () => {
			// A connection failure before the crash loop lit the indicator; the pause
			// that followed is a different thing to know, and how to get out of it.
			handleStreamNotification(statusEvent('sync_failed'));
			await vi.waitFor(() => expect(get(toasts)).toHaveLength(1));
			accountsState.set({ status: 'ready', accounts: [paused] });

			await announcePausedSyncs(false);

			expect(get(toasts)).toHaveLength(2);
			expect(get(toasts).at(-1)?.message).toContain(pausedDetail);
			expect(get(failingSyncAccounts).map((a) => a.id)).toEqual([4]);
		});

		it('is announced again when the account pauses again after a boot found it running', async () => {
			accountsState.set({ status: 'ready', accounts: [paused] });
			await announcePausedSyncs(false);

			// Resumed by a manual sync; the next boot finds no pause.
			accountsState.set({
				status: 'ready',
				accounts: [{ ...account, lastError: null, lastErrorCode: null }]
			});
			await announcePausedSyncs(false);

			// The message is still there, and three more restarts pause it again.
			accountsState.set({ status: 'ready', accounts: [paused] });
			await announcePausedSyncs(false);

			expect(get(toasts).filter((toast) => toast.message.includes(pausedDetail))).toHaveLength(2);
		});
	});

	it('does not stack indicators when the same account is reported twice', async () => {
		// The backend is edge-triggered, but a reconnecting stream may replay; the
		// indicator must not count the same account twice.
		handleStreamNotification(statusEvent('sync_failed'));
		await vi.waitFor(() => expect(get(failingSyncAccounts)).toHaveLength(1));
		handleStreamNotification(statusEvent('sync_failed'));
		await vi.waitFor(() => expect(get(toasts)).toHaveLength(2));

		expect(get(failingSyncAccounts)).toHaveLength(1);
	});
});

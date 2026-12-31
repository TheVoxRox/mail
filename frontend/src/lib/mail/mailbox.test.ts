import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

vi.mock('$app/navigation', () => ({
	goto: vi.fn().mockResolvedValue(undefined)
}));

vi.mock('$app/paths', () => ({
	resolve: vi.fn((path: string) => path)
}));

vi.mock('#lib/api/mailAction.js', () => ({
	deleteMessage: vi.fn().mockResolvedValue(undefined),
	moveMessage: vi.fn().mockResolvedValue(undefined),
	setMessageFlag: vi.fn().mockResolvedValue(undefined)
}));

vi.mock('#lib/api/mailRead.js', () => ({
	getMessageDetail: vi.fn()
}));

vi.mock('#lib/stores/folders.js', async () => {
	const { writable } = await import('svelte/store');
	return {
		folders: writable([]),
		adjustFolderUnread: vi.fn()
	};
});

vi.mock('#lib/stores/search.js', async () => {
	const { writable } = await import('svelte/store');
	return {
		searchState: writable({ status: 'idle' }),
		markSearchResultSeenLocally: vi.fn()
	};
});

vi.mock('#lib/stores/confirmDialog.js', () => ({
	confirmAction: vi.fn()
}));

vi.mock('#lib/stores/accounts.js', async () => {
	const { readable } = await import('svelte/store');
	return {
		resolvedActiveAccountId: readable(1)
	};
});

vi.mock('#lib/stores/selectedMessage.js', async () => {
	const { writable } = await import('svelte/store');
	return {
		selectedMessage: writable(null),
		clearSelection: vi.fn(),
		invalidateMessage: vi.fn(),
		patchSelectedMessageDetail: vi.fn(),
		requestConversationFocusRestore: vi.fn(),
		requestListFocusRestore: vi.fn(),
		requestEmptyListFocus: vi.fn()
	};
});

vi.mock('#lib/stores/conversations.js', async () => {
	const { writable } = await import('svelte/store');
	return {
		conversationsState: writable({ status: 'idle' }),
		reloadCurrentConversationsPage: vi.fn()
	};
});

vi.mock('#lib/stores/messages.js', async () => {
	const { writable } = await import('svelte/store');
	return {
		messagesState: writable({ status: 'idle' }),
		markSeenLocally: vi.fn(),
		patchMessageLocally: vi.fn(),
		removeMessageLocally: vi.fn()
	};
});

vi.mock('#lib/stores/messageSelection.js', () => ({
	dropFromMessageSelection: vi.fn()
}));

vi.mock('#lib/i18n/index.js', async () => {
	const { readable } = await import('svelte/store');
	return {
		_: readable((key: string, options?: { values?: Record<string, unknown> }) =>
			options?.values ? `${key} ${JSON.stringify(options.values)}` : key
		)
	};
});

vi.mock('#lib/api/errors.js', () => ({
	pushErrorToast: vi.fn(),
	toErrorMessage: vi.fn((err: unknown) => String(err))
}));

vi.mock('#lib/mail/folderLabel.js', () => ({
	folderLabel: vi.fn((folder: { displayName: string }) => folder.displayName)
}));

vi.mock('#lib/stores/toasts.js', () => ({
	announcePolite: vi.fn(),
	pushToast: vi.fn()
}));

import {
	archiveMessage,
	deleteMessages,
	markMessagesSeen,
	moveMessages,
	toggleMessageFlag,
	toggleMessageSeen
} from './mailbox.js';
import { pushErrorToast } from '#lib/api/errors.js';
import { deleteMessage, moveMessage, setMessageFlag } from '#lib/api/mailAction.js';
import { getMessageDetail } from '#lib/api/mailRead.js';
import { folders } from '#lib/stores/folders.js';
import { markSearchResultSeenLocally, searchState } from '#lib/stores/search.js';
import { confirmAction } from '#lib/stores/confirmDialog.js';
import { messagesState } from '#lib/stores/messages.js';
import { conversationsState, reloadCurrentConversationsPage } from '#lib/stores/conversations.js';
import { adjustFolderUnread } from '#lib/stores/folders.js';
import {
	requestConversationFocusRestore,
	requestEmptyListFocus,
	requestListFocusRestore
} from '#lib/stores/selectedMessage.js';
import { messageGrouping } from '#lib/stores/uiLayout.js';
import { announcePolite, pushToast } from '#lib/stores/toasts.js';
import { selectedMessage } from '#lib/stores/selectedMessage.js';
import type { Writable } from 'svelte/store';
import type { Mock } from 'vitest';

const foldersStore = folders as unknown as Writable<unknown>;
const messagesStore = messagesState as unknown as Writable<unknown>;
const searchStore = searchState as unknown as Writable<unknown>;
const selectedStore = selectedMessage as unknown as Writable<unknown>;
const conversationsStore = conversationsState as unknown as Writable<unknown>;
const pushToastMock = pushToast as Mock;
const reloadConversationsMock = reloadCurrentConversationsPage as Mock;
const adjustFolderUnreadMock = adjustFolderUnread as Mock;
const requestConversationFocusRestoreMock = requestConversationFocusRestore as Mock;
const requestListFocusRestoreMock = requestListFocusRestore as Mock;
const confirmActionMock = confirmAction as Mock;
const deleteMessageMock = deleteMessage as Mock;
const moveMessageMock = moveMessage as Mock;

const TRASH_REF = 'Trash';

function folderList() {
	return [
		{ displayName: 'Inbox', folderRef: 'INBOX', unreadCount: 0, role: 'INBOX', parentRef: null },
		{ displayName: 'Trash', folderRef: TRASH_REF, unreadCount: 0, role: 'TRASH', parentRef: null }
	];
}

interface RowSpec {
	stableId: string;
	subject?: string;
	/** Only when the row is not in the folder being listed. */
	folderName?: string;
	seen?: boolean;
}

function readyRows(folderName: string, rows: RowSpec[]) {
	return {
		status: 'ready',
		context: { accountId: 1, folderName, page: 0, size: 50 },
		page: {
			content: rows.map((row) => ({ folderName, ...row })),
			totalElements: rows.length,
			totalPages: 1,
			number: 0
		}
	};
}

function readyMessages(folderName: string, stableIds: string[]) {
	return readyRows(
		folderName,
		stableIds.map((stableId) => ({ stableId }))
	);
}

/** The grouped view's store: one row per conversation, keyed by its newest message. */
function readyConversations(folderName: string, rows: RowSpec[]) {
	const flat = readyRows(folderName, rows);
	return {
		...flat,
		page: {
			...flat.page,
			content: flat.page.content.map((latest) => ({
				threadId: `t-${latest.stableId}`,
				latest,
				messageCount: 1,
				unreadCount: 0,
				folderMessageIds: [latest.stableId]
			}))
		}
	};
}

function openMessage(
	stableId: string,
	detail: { subject?: string; folderName: string; seen?: boolean; flagged?: boolean }
) {
	return { stableId, detail, content: null, loading: false, error: null, notFound: false };
}

describe('deleteMessages – where focus goes after several messages', () => {
	beforeEach(() => {
		vi.clearAllMocks();
		foldersStore.set(folderList());
		messagesStore.set(readyMessages('INBOX', ['m1', 'm2', 'm3', 'm4', 'm5']));
		searchStore.set({ status: 'idle' });
		conversationsStore.set({ status: 'idle' });
		selectedStore.set(null);
	});

	it.each([
		{ removed: ['m2', 'm3'], lands: 'm4', where: 'the row below them' },
		{ removed: ['m5', 'm2'], lands: 'm3', where: 'the row below the first of them' },
		{ removed: ['m4', 'm5'], lands: 'm3', where: 'the row above when none is left below' }
	])('asks for $where', async ({ removed, lands }) => {
		await deleteMessages(removed);

		expect(requestListFocusRestoreMock).toHaveBeenCalledExactlyOnceWith(lands, expect.anything());
	});

	it('asks for the page that takes over when every row went', async () => {
		await deleteMessages(['m1', 'm2', 'm3', 'm4', 'm5']);

		expect(requestEmptyListFocus).toHaveBeenCalledExactlyOnceWith(0, expect.anything());
		expect(requestListFocusRestoreMock).not.toHaveBeenCalled();
	});

	it('leaves focus alone while a refused message stays selected', async () => {
		deleteMessageMock.mockResolvedValueOnce(undefined).mockRejectedValueOnce(new Error('refused'));

		const result = await deleteMessages(['m2', 'm3']);

		expect(result.failedIds).toEqual(['m3']);
		expect(requestListFocusRestoreMock).not.toHaveBeenCalled();
	});
});

/*
 * The row stays until the server has answered, so the second press of the key
 * comes to the same message. The server refused it, and a delete that went well
 * ended with "message not found".
 */
describe('a message whose delete or move is still running', () => {
	beforeEach(() => {
		vi.clearAllMocks();
		foldersStore.set(folderList());
		messagesStore.set(readyMessages('INBOX', ['m1', 'm2', 'm3']));
		searchStore.set({ status: 'idle' });
		conversationsStore.set({ status: 'idle' });
		selectedStore.set(null);
	});

	function holdRequest(mock: Mock) {
		let settle = { answer: () => {}, refuse: () => {} };
		mock.mockReturnValueOnce(
			new Promise<void>((resolve, reject) => {
				settle = { answer: resolve, refuse: () => reject(new Error('refused')) };
			})
		);
		return settle;
	}

	it('is not deleted, moved or marked again', async () => {
		const request = holdRequest(deleteMessageMock);
		const first = deleteMessages(['m1']);

		expect(await deleteMessages(['m1'])).toMatchObject({ succeeded: 0, failed: 0 });
		expect(await moveMessages(['m1'], TRASH_REF)).toMatchObject({ succeeded: 0, failed: 0 });
		expect(await markMessagesSeen(['m1'], true)).toMatchObject({ succeeded: 0, failed: 0 });
		expect(pushToastMock).not.toHaveBeenCalled();
		request.answer();

		expect(await first).toMatchObject({ succeeded: 1 });
		expect(deleteMessageMock).toHaveBeenCalledExactlyOnceWith('m1');
		expect(moveMessageMock).not.toHaveBeenCalled();
		expect(setMessageFlag).not.toHaveBeenCalled();
		expect(pushErrorToast).not.toHaveBeenCalled();
	});

	it('does not hold back the others', async () => {
		const request = holdRequest(moveMessageMock);
		const first = moveMessages(['m1'], TRASH_REF);

		expect(await deleteMessages(['m1', 'm2'])).toMatchObject({ succeededIds: ['m2'] });
		request.answer();
		await first;
	});

	it('can be deleted while it is only being marked', async () => {
		const request = holdRequest(setMessageFlag as Mock);
		const first = markMessagesSeen(['m1'], true);

		expect(await deleteMessages(['m1'])).toMatchObject({ succeededIds: ['m1'] });
		request.answer();
		await first;
	});

	it('can be deleted again when the first request was never answered', async () => {
		vi.useFakeTimers({ toFake: ['Date'] });
		try {
			holdRequest(deleteMessageMock);
			void deleteMessages(['m1']);
			vi.advanceTimersByTime(29_000);
			expect(await deleteMessages(['m1'])).toMatchObject({ succeeded: 0 });

			vi.advanceTimersByTime(2_000);
			expect(await deleteMessages(['m1'])).toMatchObject({ succeededIds: ['m1'] });
		} finally {
			vi.useRealTimers();
		}
	});

	it('is not asked about again in the trash', async () => {
		messagesStore.set(readyMessages(TRASH_REF, ['m1', 'm2']));
		confirmActionMock.mockResolvedValue(true);
		const request = holdRequest(deleteMessageMock);
		const first = deleteMessages(['m1']);
		await vi.waitFor(() => expect(deleteMessageMock).toHaveBeenCalledOnce());

		await deleteMessages(['m1']);

		expect(confirmActionMock).toHaveBeenCalledOnce();
		request.answer();
		await first;
	});

	it('can be deleted again once the first try was refused', async () => {
		const request = holdRequest(deleteMessageMock);
		const first = deleteMessages(['m1']);
		request.refuse();
		expect(await first).toMatchObject({ failed: 1 });

		expect(await deleteMessages(['m1'])).toMatchObject({ succeeded: 1 });
	});
});

describe('deleteMessages – permanent-delete confirmation in trash', () => {
	beforeEach(() => {
		vi.clearAllMocks();
		foldersStore.set(folderList());
		messagesStore.set({ status: 'idle' });
		searchStore.set({ status: 'idle' });
		conversationsStore.set({ status: 'idle' });
		selectedStore.set(null);
	});

	it('deletes without confirmation outside the trash folder', async () => {
		messagesStore.set(readyMessages('INBOX', ['m1', 'm2']));

		const result = await deleteMessages(['m1', 'm2']);

		expect(confirmActionMock).not.toHaveBeenCalled();
		expect(deleteMessageMock).toHaveBeenCalledTimes(2);
		expect(result.succeeded).toBe(2);
	});

	it('asks for confirmation and deletes when confirmed in the trash folder', async () => {
		messagesStore.set(readyMessages(TRASH_REF, ['m1', 'm2']));
		confirmActionMock.mockResolvedValue(true);

		const result = await deleteMessages(['m1', 'm2']);

		expect(confirmActionMock).toHaveBeenCalledWith(
			expect.objectContaining({
				title: 'messages.permanentDeleteConfirmTitle',
				tone: 'destructive'
			})
		);
		expect(deleteMessageMock).toHaveBeenCalledTimes(2);
		expect(result.succeeded).toBe(2);
	});

	it('does nothing when the trash confirmation is cancelled', async () => {
		messagesStore.set(readyMessages(TRASH_REF, ['m1', 'm2']));
		confirmActionMock.mockResolvedValue(false);

		const result = await deleteMessages(['m1', 'm2']);

		expect(deleteMessageMock).not.toHaveBeenCalled();
		expect(result).toEqual({ succeeded: 0, failed: 0, succeededIds: [], failedIds: [] });
	});

	it('recognises a trash message surfaced through search results', async () => {
		messagesStore.set({ status: 'idle' });
		searchStore.set({
			status: 'ready',
			context: { accountId: 1, query: 'q', page: 0, size: 50 },
			page: {
				content: [{ stableId: 's1', folderName: TRASH_REF }],
				totalElements: 1,
				totalPages: 1,
				number: 0
			}
		});
		confirmActionMock.mockResolvedValue(false);

		const result = await deleteMessages(['s1']);

		expect(confirmActionMock).toHaveBeenCalledOnce();
		expect(deleteMessageMock).not.toHaveBeenCalled();
		expect(result.succeeded).toBe(0);
	});

	it('does not ask for confirmation when no trash folder is known', async () => {
		foldersStore.set([]);
		messagesStore.set(readyMessages(TRASH_REF, ['m1']));

		await deleteMessages(['m1']);

		expect(confirmActionMock).not.toHaveBeenCalled();
		expect(deleteMessageMock).toHaveBeenCalledTimes(1);
	});

	it('resolves the folder from the open message detail when no list row shows it', async () => {
		// Detail open, list elsewhere (e.g. paged away) — the detail's own
		// folderName is the only source and must still trigger the confirmation.
		messagesStore.set(readyMessages('INBOX', ['other']));
		selectedStore.set({
			stableId: 'd1',
			detail: { folderName: TRASH_REF },
			content: null,
			loading: false,
			error: null,
			notFound: false
		});
		confirmActionMock.mockResolvedValue(false);

		const result = await deleteMessages(['d1']);

		expect(confirmActionMock).toHaveBeenCalledOnce();
		expect(deleteMessageMock).not.toHaveBeenCalled();
		expect(result.succeeded).toBe(0);
	});

	it('lets a fresh trash list row win over a stale cached detail', async () => {
		// The detail cache is not invalidated by background syncs, so a message
		// moved into the trash elsewhere can still carry its old folder in the
		// open detail; the freshly fetched list row must win, otherwise the
		// purge would skip the confirmation.
		messagesStore.set(readyMessages(TRASH_REF, ['m1']));
		selectedStore.set({
			stableId: 'm1',
			detail: { folderName: 'INBOX' },
			content: null,
			loading: false,
			error: null,
			notFound: false
		});
		confirmActionMock.mockResolvedValue(false);

		const result = await deleteMessages(['m1']);

		expect(confirmActionMock).toHaveBeenCalledOnce();
		expect(deleteMessageMock).not.toHaveBeenCalled();
		expect(result.succeeded).toBe(0);
	});

	it('uses the browsed folder even while the trash list is still loading', async () => {
		// Deep-link onto a trash message: the detail toolbar's Delete is live
		// before either the list or the detail resolves, and the loading state
		// already knows which folder it is fetching.
		messagesStore.set({
			status: 'loading',
			context: { accountId: 1, folderName: TRASH_REF, page: 0, size: 50 }
		});
		confirmActionMock.mockResolvedValue(false);

		const result = await deleteMessages(['d1']);

		expect(confirmActionMock).toHaveBeenCalledOnce();
		expect(deleteMessageMock).not.toHaveBeenCalled();
		expect(result.succeeded).toBe(0);
	});

	it('falls back to the browsed folder for an id nothing on screen resolves', async () => {
		// Browsing the trash, deleting an id the current page no longer shows:
		// unresolvable must fail safe — confirm rather than purge silently.
		messagesStore.set(readyMessages(TRASH_REF, ['m1']));
		confirmActionMock.mockResolvedValue(false);

		const result = await deleteMessages(['paged-away']);

		expect(confirmActionMock).toHaveBeenCalledOnce();
		expect(deleteMessageMock).not.toHaveBeenCalled();
		expect(result.succeeded).toBe(0);
	});

	it('resolves the folder from a grouped row', async () => {
		// The grouped view lists from its own store, and the flat one it
		// replaces is never loaded: without this store the row was invisible
		// and the purge went ahead unasked.
		conversationsStore.set(
			readyConversations('INBOX', [{ stableId: 'c1', folderName: TRASH_REF }])
		);

		confirmActionMock.mockResolvedValue(false);

		const result = await deleteMessages(['c1']);

		expect(confirmActionMock).toHaveBeenCalledOnce();
		expect(deleteMessageMock).not.toHaveBeenCalled();
		expect(result.succeeded).toBe(0);
	});

	it('uses the browsed folder while the grouped trash list is still loading', async () => {
		// Delete acts on the open message as soon as the route knows its id, so
		// in grouped mode it runs with no list row and no detail yet — the state
		// in which nothing at all used to place the message in the trash.
		conversationsStore.set({
			status: 'loading',
			context: { accountId: 1, folderName: TRASH_REF, page: 0, size: 50 }
		});
		selectedStore.set({
			stableId: 'c1',
			detail: null,
			content: null,
			loading: true,
			error: null,
			notFound: false
		});
		confirmActionMock.mockResolvedValue(false);

		const result = await deleteMessages(['c1']);

		expect(confirmActionMock).toHaveBeenCalledOnce();
		expect(deleteMessageMock).not.toHaveBeenCalled();
		expect(result.succeeded).toBe(0);
	});

	it('does not use the fallback outside the trash folder', async () => {
		messagesStore.set(readyMessages('INBOX', ['m1']));

		await deleteMessages(['unknown-id']);

		expect(confirmActionMock).not.toHaveBeenCalled();
		expect(deleteMessageMock).toHaveBeenCalledTimes(1);
	});
});

describe('deleteMessages - the subject the single-delete outcome names', () => {
	beforeEach(() => {
		vi.clearAllMocks();
		foldersStore.set(folderList());
		messagesStore.set({ status: 'idle' });
		searchStore.set({ status: 'idle' });
		conversationsStore.set({ status: 'idle' });
		selectedStore.set(null);
	});

	it('takes the subject from the flat list row', async () => {
		messagesStore.set(readyRows('INBOX', [{ stableId: 'm1', subject: 'Quarterly report' }]));

		await deleteMessages(['m1']);

		expect(pushToastMock).toHaveBeenCalledWith(expect.stringContaining('Quarterly report'), {
			tone: 'success'
		});
	});

	it('takes the subject of the open message while the grouped view is listing', async () => {
		// The grouped view has its own store and leaves the flat one idle, yet
		// the detail toolbar, the Delete shortcut and the palette all delete
		// through here - which used to announce "(no subject)" for every open
		// message in the mode that is on by default.
		conversationsStore.set(readyConversations('INBOX', [{ stableId: 'c1', subject: 'Thread' }]));
		selectedStore.set(openMessage('d1', { subject: 'Invoice 14', folderName: 'INBOX' }));

		await deleteMessages(['d1']);

		expect(pushToastMock).toHaveBeenCalledWith(expect.stringContaining('Invoice 14'), {
			tone: 'success'
		});
	});

	it('takes the subject from a grouped row', async () => {
		conversationsStore.set(readyConversations('INBOX', [{ stableId: 'c1', subject: 'Standup' }]));

		await deleteMessages(['c1']);

		expect(pushToastMock).toHaveBeenCalledWith(expect.stringContaining('Standup'), {
			tone: 'success'
		});
	});

	it('takes the subject from a search result row', async () => {
		// Search results are a third list, and the message opened from one is
		// off the browsed folder's page as often as not.
		searchStore.set(readyRows('ARCHIVE', [{ stableId: 's1', subject: 'Contract draft' }]));

		await deleteMessages(['s1']);

		expect(pushToastMock).toHaveBeenCalledWith(expect.stringContaining('Contract draft'), {
			tone: 'success'
		});
	});

	it('falls back when nothing on screen knows the message', async () => {
		messagesStore.set(readyRows('INBOX', [{ stableId: 'other', subject: 'Some other mail' }]));

		await deleteMessages(['paged-away']);

		expect(pushToastMock).toHaveBeenCalledWith(expect.stringContaining('messages.noSubject'), {
			tone: 'success'
		});
	});

	it('falls back for a message whose subject is blank', async () => {
		messagesStore.set(readyRows('INBOX', [{ stableId: 'm1', subject: '   ' }]));

		await deleteMessages(['m1']);

		expect(pushToastMock).toHaveBeenCalledWith(expect.stringContaining('messages.noSubject'), {
			tone: 'success'
		});
	});
});

describe('deleteMessages - the listing the grouped view is left with', () => {
	beforeEach(() => {
		vi.clearAllMocks();
		foldersStore.set(folderList());
		messagesStore.set({ status: 'idle' });
		searchStore.set({ status: 'idle' });
		conversationsStore.set({ status: 'idle' });
		selectedStore.set(null);
		// The grouped view on screen is what leaves the flat store idle.
		messageGrouping.set('grouped');
	});

	afterEach(() => {
		messageGrouping.set('flat');
	});

	it('refetches the grouped page, which has no local patch to mirror', async () => {
		conversationsStore.set(readyConversations('INBOX', [{ stableId: 'c1' }, { stableId: 'c2' }]));

		await deleteMessages(['c1']);

		expect(reloadConversationsMock).toHaveBeenCalledOnce();
	});

	it('leaves the grouped page alone while the flat list is the one showing', async () => {
		messageGrouping.set('flat');
		messagesStore.set(readyRows('INBOX', [{ stableId: 'm1' }]));
		conversationsStore.set(readyConversations('INBOX', [{ stableId: 'c1' }]));

		await deleteMessages(['m1']);

		expect(reloadConversationsMock).not.toHaveBeenCalled();
	});

	it('points focus at the thread the message represented, neighbour as fallback', async () => {
		// The thread survives whenever another of its messages is still in the
		// folder, and then it is the row the user was reading - but which message
		// represents it has changed, so it can only be named by thread.
		conversationsStore.set(readyConversations('INBOX', [{ stableId: 'c1' }, { stableId: 'c2' }]));
		selectedStore.set(openMessage('c1', { folderName: 'INBOX' }));

		await deleteMessages(['c1']);

		expect(requestConversationFocusRestoreMock).toHaveBeenCalledWith(
			't-c1',
			'c2',
			0,
			expect.objectContaining({ listing: { accountId: 1, folderName: 'INBOX' } })
		);
		// Its row stays until the refetched page is in, and must not act meanwhile.
		expect(reloadConversationsMock).toHaveBeenCalledWith(['c1']);
		expect(requestListFocusRestoreMock).not.toHaveBeenCalled();
	});

	it('subtracts an unread message from the folder badge', async () => {
		conversationsStore.set(readyConversations('INBOX', [{ stableId: 'c1' }]));
		selectedStore.set(openMessage('c1', { folderName: 'INBOX', seen: false }));

		await deleteMessages(['c1']);

		expect(adjustFolderUnreadMock).toHaveBeenCalledWith(1, 'INBOX', -1);
	});

	it('leaves the badge alone for a message already read', async () => {
		// The open detail is the copy the app patches when a message is opened,
		// so it is what says whether the badge still counts it.
		conversationsStore.set(readyConversations('INBOX', [{ stableId: 'c1' }]));
		selectedStore.set(openMessage('c1', { folderName: 'INBOX', seen: true }));

		await deleteMessages(['c1']);

		expect(adjustFolderUnreadMock).not.toHaveBeenCalled();
	});
});

describe('deleteMessages - the badge of the folder the message was in', () => {
	beforeEach(() => {
		vi.clearAllMocks();
		foldersStore.set(folderList());
		conversationsStore.set({ status: 'idle' });
		messagesStore.set(readyMessages('INBOX', ['m1', 'm2']));
		selectedStore.set(null);
		searchStore.set({ status: 'idle' });
	});

	afterEach(() => selectedStore.set(null));

	it('is the one it was found in, not the one last listed', async () => {
		searchStore.set(readyRows('Reports', [{ stableId: 's1' }]));
		selectedStore.set(openMessage('s1', { folderName: 'Reports', seen: false }));

		await deleteMessages(['s1']);

		expect(adjustFolderUnreadMock).toHaveBeenCalledExactlyOnceWith(1, 'Reports', -1);
	});

	it('belongs to the account that was searched', async () => {
		const results = readyRows('INBOX', [{ stableId: 's1' }]);
		searchStore.set({ ...results, context: { ...results.context, accountId: 2 } });
		selectedStore.set(openMessage('s1', { folderName: 'INBOX', seen: false }));

		await deleteMessages(['s1']);

		expect(adjustFolderUnreadMock).toHaveBeenCalledExactlyOnceWith(2, 'INBOX', -1);
	});

	it('loses only what went, each folder its own', async () => {
		messagesStore.set(readyMessages('INBOX', ['m1', 'm2', 'm3']));
		selectedStore.set(openMessage('m3', { folderName: 'Reports', seen: false }));
		deleteMessageMock.mockImplementation((id: string) =>
			id === 'm2' ? Promise.reject(new Error('refused')) : Promise.resolve()
		);

		await deleteMessages(['m1', 'm2', 'm3']);
		deleteMessageMock.mockResolvedValue(undefined);

		expect(adjustFolderUnreadMock.mock.calls).toEqual([
			[1, 'INBOX', -1],
			[1, 'Reports', -1]
		]);
	});
});

describe('markMessagesSeen - the count of the folder the message is in', () => {
	beforeEach(() => {
		vi.clearAllMocks();
		foldersStore.set(folderList());
		conversationsStore.set({ status: 'idle' });
		messagesStore.set(
			readyRows('INBOX', [
				{ stableId: 'read', seen: true },
				{ stableId: 'unread-1', seen: false },
				{ stableId: 'unread-2', seen: false }
			])
		);
		selectedStore.set(null);
		searchStore.set({ status: 'idle' });
	});

	afterEach(() => {
		selectedStore.set(null);
		searchStore.set({ status: 'idle' });
		messagesStore.set({ status: 'idle' });
	});

	it('loses the unread ones marked read, and not one that was read already', async () => {
		await markMessagesSeen(['read', 'unread-1', 'unread-2'], true);

		expect(adjustFolderUnreadMock).toHaveBeenCalledExactlyOnceWith(1, 'INBOX', -2);
	});

	it('gains the read ones marked unread, and not one that was unread already', async () => {
		await markMessagesSeen(['read', 'unread-1'], false);

		expect(adjustFolderUnreadMock).toHaveBeenCalledExactlyOnceWith(1, 'INBOX', 1);
	});

	it('stays for a message the server refused to mark', async () => {
		(setMessageFlag as Mock).mockRejectedValueOnce(new Error('refused'));

		await markMessagesSeen(['unread-1', 'unread-2'], true);

		expect(adjustFolderUnreadMock).toHaveBeenCalledExactlyOnceWith(1, 'INBOX', -1);
	});

	it('goes by the open message rather than by a row that lags behind it', async () => {
		selectedStore.set(openMessage('unread-1', { folderName: 'INBOX', seen: true }));

		await markMessagesSeen(['unread-1'], true);

		expect(adjustFolderUnreadMock).not.toHaveBeenCalled();
	});

	it('is the one a search result is in, not the one last listed', async () => {
		const results = readyRows('Reports', [{ stableId: 's1', seen: false }]);
		searchStore.set({ ...results, context: { accountId: 2, query: 'x', page: 0, size: 50 } });

		await markMessagesSeen(['s1'], true);

		expect(adjustFolderUnreadMock).toHaveBeenCalledExactlyOnceWith(2, 'Reports', -1);
		expect(markSearchResultSeenLocally).toHaveBeenCalledWith('s1', true);
	});

	it('stays for a message nothing knows the state of', async () => {
		await markMessagesSeen(['elsewhere'], true);

		expect(adjustFolderUnreadMock).not.toHaveBeenCalled();
	});
});

describe('archiveMessage - Backspace on the open message', () => {
	const ARCHIVE_REF = 'Archives';

	beforeEach(() => {
		vi.clearAllMocks();
		foldersStore.set([
			...folderList(),
			// A server name that is not "Archive": the role picks the target, not the name.
			{
				displayName: 'Archives',
				folderRef: ARCHIVE_REF,
				unreadCount: 0,
				role: 'ARCHIVE',
				parentRef: null
			}
		]);
		messagesStore.set(readyMessages('INBOX', ['m1']));
		searchStore.set({ status: 'idle' });
		conversationsStore.set({ status: 'idle' });
		selectedStore.set(openMessage('m1', { folderName: 'INBOX' }));
	});

	it('moves the message to the folder whose role is ARCHIVE', async () => {
		const result = await archiveMessage('m1');

		expect(moveMessageMock).toHaveBeenCalledExactlyOnceWith('m1', { folderRef: ARCHIVE_REF });
		expect(result?.succeeded).toBe(1);
		expect(pushToastMock).toHaveBeenCalledWith(
			`toolbar.moveDone ${JSON.stringify({ folder: 'Archives' })}`,
			{ tone: 'success' }
		);
	});

	it('says why a move was refused, not that the message was moved', async () => {
		const refusal = new Error('refused');
		moveMessageMock.mockRejectedValueOnce(refusal);

		const result = await archiveMessage('m1');

		expect(result?.failed).toBe(1);
		expect(pushToastMock).not.toHaveBeenCalled();
		expect(pushErrorToast).toHaveBeenCalledExactlyOnceWith(refusal);
	});

	it('says so instead of moving when the account has no Archive folder', async () => {
		foldersStore.set(folderList());

		const result = await archiveMessage('m1');

		expect(result).toBeUndefined();
		expect(moveMessageMock).not.toHaveBeenCalled();
		expect(pushToastMock).toHaveBeenCalledExactlyOnceWith('messages.noArchiveFolder', {
			tone: 'info'
		});
	});

	it('says so instead of moving when the message is already archived', async () => {
		messagesStore.set(readyMessages(ARCHIVE_REF, ['m1']));
		selectedStore.set(openMessage('m1', { folderName: ARCHIVE_REF }));

		const result = await archiveMessage('m1');

		expect(result).toBeUndefined();
		expect(moveMessageMock).not.toHaveBeenCalled();
		expect(pushToastMock).toHaveBeenCalledExactlyOnceWith('messages.alreadyArchived', {
			tone: 'info'
		});
	});

	it('reads the folder from the open message, not the listing it was opened from', async () => {
		// A conversation in the Inbox can surface its archived member; that one
		// is already where Backspace would send it.
		selectedStore.set(openMessage('m1', { folderName: ARCHIVE_REF }));

		await archiveMessage('m1');

		expect(moveMessageMock).not.toHaveBeenCalled();
		expect(pushToastMock).toHaveBeenCalledWith('messages.alreadyArchived', { tone: 'info' });
	});

	it('falls back to the folder being listed while the detail is still loading', async () => {
		messagesStore.set(readyMessages(ARCHIVE_REF, ['m1']));
		selectedStore.set({ ...openMessage('m1', { folderName: '' }), detail: null, loading: true });

		await archiveMessage('m1');

		expect(moveMessageMock).not.toHaveBeenCalled();
		expect(pushToastMock).toHaveBeenCalledWith('messages.alreadyArchived', { tone: 'info' });
	});
});

describe('archiveMessage - Backspace on a list row', () => {
	beforeEach(() => {
		vi.clearAllMocks();
		foldersStore.set([
			...folderList(),
			{
				displayName: 'Archive',
				folderRef: 'Archive',
				unreadCount: 0,
				role: 'ARCHIVE',
				parentRef: null
			}
		]);
		messagesStore.set(readyMessages('INBOX', ['m1', 'm2']));
		searchStore.set({ status: 'idle' });
		conversationsStore.set({ status: 'idle' });
		// The reading pane shows m1 while focus sits on m2's row.
		selectedStore.set(openMessage('m1', { folderName: 'INBOX' }));
	});

	it('archives the row it was pressed on, not the open message', async () => {
		await archiveMessage('m2', 'INBOX');

		expect(moveMessageMock).toHaveBeenCalledExactlyOnceWith('m2', { folderRef: 'Archive' });
	});

	it('takes the folder the row names over the open detail', async () => {
		selectedStore.set(openMessage('m2', { folderName: 'INBOX' }));

		await archiveMessage('m2', 'Archive');

		expect(moveMessageMock).not.toHaveBeenCalled();
		expect(pushToastMock).toHaveBeenCalledWith('messages.alreadyArchived', { tone: 'info' });
	});
});

/*
 * The star and the read state of the open message, from its toolbar, shortcut
 * and palette command. Pressed while the detail is still loading they ask for it
 * themselves, and when that failed nothing changed and nothing was said.
 */
describe('toggleMessageFlag, toggleMessageSeen - the open message', () => {
	const setFlagMock = setMessageFlag as Mock;
	const getDetailMock = getMessageDetail as Mock;
	const announceMock = announcePolite as Mock;
	const errorToastMock = pushErrorToast as Mock;

	beforeEach(() => {
		for (const mock of [setFlagMock, getDetailMock, announceMock, errorToastMock]) mock.mockReset();
		setFlagMock.mockResolvedValue(undefined);
	});

	afterEach(() => selectedStore.set(null));

	it('sets the opposite of what the open message shows, without asking for it again', async () => {
		selectedStore.set(openMessage('m-1', { folderName: 'INBOX', seen: true, flagged: false }));

		await toggleMessageFlag('m-1');
		await toggleMessageSeen('m-1');

		expect(getDetailMock).not.toHaveBeenCalled();
		expect(setFlagMock.mock.calls).toEqual([
			['m-1', 'flagged', true],
			['m-1', 'seen', false]
		]);
		expect(announceMock.mock.calls).toEqual([
			['messages.flaggedAnnounce'],
			['messages.markedUnreadAnnounce']
		]);
	});

	it('asks for a message that is still loading', async () => {
		getDetailMock.mockResolvedValue({ seen: false, flagged: true });

		await toggleMessageFlag('m-1');
		await toggleMessageSeen('m-1');

		expect(setFlagMock.mock.calls).toEqual([
			['m-1', 'flagged', false],
			['m-1', 'seen', true]
		]);
	});

	it.each([
		['the star', toggleMessageFlag],
		['the read state', toggleMessageSeen]
	])('says why %s did not change when the message cannot be loaded', async (_name, toggle) => {
		const failure = new Error('offline');
		getDetailMock.mockRejectedValue(failure);

		await toggle('m-1');

		expect(errorToastMock.mock.calls).toEqual([[failure]]);
		expect(setFlagMock).not.toHaveBeenCalled();
		expect(announceMock).not.toHaveBeenCalled();
	});

	it('says why when the change itself is refused', async () => {
		const failure = new Error('refused');
		selectedStore.set(openMessage('m-1', { folderName: 'INBOX', seen: true, flagged: false }));
		setFlagMock.mockRejectedValue(failure);

		await toggleMessageFlag('m-1');

		expect(errorToastMock.mock.calls).toEqual([[failure]]);
		expect(announceMock).not.toHaveBeenCalled();
	});
});

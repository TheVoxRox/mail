import { beforeEach, describe, expect, it, vi } from 'vitest';
import type { Writable } from 'svelte/store';

const goto = vi.hoisted(() => vi.fn(() => Promise.resolve()));
const loadPage = vi.hoisted(() => vi.fn());
const loadConversationsPage = vi.hoisted(() => vi.fn());
const pushToast = vi.hoisted(() => vi.fn());
const pushErrorToast = vi.hoisted(() => vi.fn());

vi.mock('$app/navigation', () => ({ goto }));
vi.mock('#lib/mail/messageHref.js', () => ({
	messageHref: (accountId: number, folderName: string, stableId: string) =>
		`/mail/${accountId}/${folderName}/${stableId}`
}));
vi.mock('#lib/api/errors.js', () => ({ pushErrorToast }));
vi.mock('#lib/i18n/index.js', async () => {
	const { readable } = await import('svelte/store');
	return { _: readable((key: string) => key) };
});
vi.mock('#lib/stores/toasts.js', () => ({ pushToast }));
vi.mock('#lib/stores/messages.js', async () => {
	const { writable } = await import('svelte/store');
	return { messagesState: writable({ status: 'idle' }), loadPage };
});
vi.mock('#lib/stores/conversations.js', async () => {
	const { writable } = await import('svelte/store');
	return { conversationsState: writable({ status: 'idle' }), loadConversationsPage };
});
vi.mock('#lib/stores/selectedMessage.js', async () => {
	const { writable } = await import('svelte/store');
	return { selectedMessage: writable(null) };
});

import { get } from 'svelte/store';
import { takeLandingClaim } from '#lib/landingFocus.js';
import { bodyFocusIntent } from '#lib/mail/bodyFocus.js';
import { conversationsState } from '#lib/stores/conversations.js';
import { messagesState } from '#lib/stores/messages.js';
import { selectedMessage } from '#lib/stores/selectedMessage.js';
import { messageGrouping } from '#lib/stores/uiLayout.js';
import type { MailSummaryResponse } from '#lib/types.js';
import { noteExpandedMembers, openAdjacentMessage } from './adjacentMessage.js';

const flat = messagesState as unknown as Writable<unknown>;
const grouped = conversationsState as unknown as Writable<unknown>;
const selected = selectedMessage as unknown as Writable<unknown>;

function message(stableId: string, folderName = 'INBOX'): MailSummaryResponse {
	return { stableId, folderName, subject: `Subject ${stableId}` } as MailSummaryResponse;
}

function ready(content: unknown[], page = 0, totalPages = 1) {
	return {
		status: 'ready',
		context: { accountId: 1, folderName: 'INBOX', page, size: 25 },
		page: { content, page, totalPages, first: page === 0, last: page === totalPages - 1 }
	};
}

function conversation(threadId: string | null, latest: string) {
	return {
		threadId,
		latest: message(latest),
		messageCount: 1,
		unreadCount: 0,
		folderMessageIds: [latest]
	};
}

const open = (stableId: string) => selected.set({ stableId });
const toastKeys = () => pushToast.mock.calls.map(([text]) => text);

beforeEach(() => {
	vi.clearAllMocks();
	messageGrouping.set('flat');
	flat.set({ status: 'idle' });
	grouped.set({ status: 'idle' });
	noteExpandedMembers([]);
	takeLandingClaim();
});

describe('openAdjacentMessage in the flat list', () => {
	beforeEach(() => flat.set(ready([message('a'), message('b'), message('c')])));

	it.each([
		['next', 'c'],
		['previous', 'a']
	] as const)('opens the %s message with the cursor in its body', async (direction, target) => {
		open('b');
		await openAdjacentMessage(direction);

		expect(goto).toHaveBeenCalledExactlyOnceWith(`/mail/1/INBOX/${target}`, { reset: false });
		expect(get(bodyFocusIntent)).toEqual({
			stableId: target,
			mode: 'open',
			announce: `Subject ${target}`
		});
		expect(takeLandingClaim()).toBe(true);
	});

	it('names a message without a subject', async () => {
		flat.set(ready([message('a'), { ...message('b'), subject: '' }]));
		open('a');
		await openAdjacentMessage('next');
		expect(get(bodyFocusIntent)?.announce).toBe('messages.noSubject');
	});

	it('says there is nothing further at either end, and stays', async () => {
		open('c');
		await openAdjacentMessage('next');
		open('a');
		await openAdjacentMessage('previous');

		expect(toastKeys()).toEqual(['detail.adjacent.noNext', 'detail.adjacent.noPrevious']);
		expect(goto).not.toHaveBeenCalled();
		expect(loadPage).not.toHaveBeenCalled();
	});

	it('says so when the open message is not on the page', async () => {
		open('elsewhere');
		await openAdjacentMessage('next');
		expect(toastKeys()).toEqual(['detail.adjacent.notInList']);
		expect(goto).not.toHaveBeenCalled();
	});

	it('says there is nothing further when the next page is gone, and does not start this one over', async () => {
		const page = { content: [message('a'), message('b')], first: true, last: false };
		const context = { accountId: 1, folderName: 'INBOX', page: 0, size: 2 };
		flat.set({ status: 'ready', context, page });
		// The store answers a page past the end with the last one there is.
		loadPage.mockImplementationOnce(() => {
			flat.set({ status: 'ready', context, page: { ...page, last: true } });
			return Promise.resolve();
		});
		open('b');
		await openAdjacentMessage('next');

		expect(toastKeys()).toEqual(['detail.adjacent.noNext']);
		expect(goto).not.toHaveBeenCalled();
	});

	it('drops a press while the one before it is being answered', async () => {
		open('a');
		await Promise.all([openAdjacentMessage('next'), openAdjacentMessage('next')]);
		expect(goto).toHaveBeenCalledOnce();
	});
});

describe('openAdjacentMessage across pages', () => {
	it('turns to the next page and opens its first message', async () => {
		flat.set(ready([message('a'), message('b')], 0, 2));
		loadPage.mockImplementation(() => flat.set(ready([message('c'), message('d')], 1, 2)));
		open('b');
		await openAdjacentMessage('next');

		expect(loadPage).toHaveBeenCalledExactlyOnceWith(1, 'INBOX', 1, 25);
		expect(goto).toHaveBeenCalledExactlyOnceWith('/mail/1/INBOX/c', { reset: false });
	});

	it('turns back and opens the last message of the previous page', async () => {
		flat.set(ready([message('c'), message('d')], 1, 2));
		loadPage.mockImplementation(() => flat.set(ready([message('a'), message('b')], 0, 2)));
		open('c');
		await openAdjacentMessage('previous');

		expect(loadPage).toHaveBeenCalledExactlyOnceWith(1, 'INBOX', 0, 25);
		expect(goto).toHaveBeenCalledExactlyOnceWith('/mail/1/INBOX/b', { reset: false });
	});

	it('reports a page that fails to load instead of calling it the end', async () => {
		const error = new Error('offline');
		flat.set(ready([message('a')], 0, 2));
		loadPage.mockImplementation(() => flat.set({ status: 'error', error }));
		open('a');
		await openAdjacentMessage('next');

		expect(pushErrorToast).toHaveBeenCalledExactlyOnceWith(error);
		expect(pushToast).not.toHaveBeenCalled();
		expect(goto).not.toHaveBeenCalled();
	});

	it('leaves the user alone when they closed the message meanwhile', async () => {
		flat.set(ready([message('a')], 0, 2));
		loadPage.mockImplementation(() => {
			selected.set(null);
			flat.set(ready([message('b')], 1, 2));
		});
		open('a');
		await openAdjacentMessage('next');
		expect(goto).not.toHaveBeenCalled();
	});
});

describe('openAdjacentMessage in the grouped list', () => {
	const walk = async (from: string, direction: 'next' | 'previous') => {
		goto.mockClear();
		open(from);
		await openAdjacentMessage(direction);
		return (goto.mock.calls as unknown as [string][])[0]?.[0].split('/').at(-1);
	};

	beforeEach(() => {
		messageGrouping.set('grouped');
		// Left over from before the preference was switched; not on screen.
		flat.set(ready([message('t3'), message('stale')]));
		grouped.set(ready([conversation(null, 'x'), conversation('T', 't3'), conversation('Y', 'y')]));
	});

	it('takes a collapsed conversation as its newest message', async () => {
		expect(await walk('x', 'next')).toBe('t3');
		expect(await walk('t3', 'next')).toBe('y');
	});

	it('walks an expanded thread message by message, each one once', async () => {
		noteExpandedMembers(['t1', 't2', 't3'].map((id) => ({ threadId: 'T', message: message(id) })));
		expect(await walk('x', 'next')).toBe('t1');
		expect(await walk('t1', 'next')).toBe('t2');
		expect(await walk('t2', 'next')).toBe('t3');
		expect(await walk('t3', 'next')).toBe('y');
		expect(await walk('y', 'previous')).toBe('t3');
	});

	it('skips members in other folders and keeps a newest message that arrived since', async () => {
		noteExpandedMembers([
			{ threadId: 'T', message: message('archived', 'Archive') },
			{ threadId: 'T', message: message('t2') }
		]);
		expect(await walk('x', 'next')).toBe('t2');
		expect(await walk('t2', 'next')).toBe('t3');
	});
});

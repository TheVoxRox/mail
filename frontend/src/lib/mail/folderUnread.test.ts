import { get } from 'svelte/store';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import type { AccountResponse, FolderResponse, MailDetailResponse } from '#lib/types.js';

/*
 * The count on screen, through the stores and both pipelines, with only the
 * backend and the surroundings replaced: what goes wrong here is two actions
 * that do not know of each other.
 */
vi.mock('#lib/api/mailAction.js', () => ({
	deleteMessage: vi.fn(),
	moveMessage: vi.fn(),
	setMessageFlag: vi.fn()
}));
vi.mock('#lib/api/folders.js', () => ({ listFolders: vi.fn() }));
vi.mock('#lib/mail/detailHost.js', () => ({ closeOpenDetail: vi.fn().mockResolvedValue(true) }));
vi.mock('#lib/stores/toasts.js', () => ({
	announcePolite: vi.fn(),
	pushErrorToast: vi.fn(),
	pushToast: vi.fn()
}));
const reload = vi.hoisted(() => vi.fn());
vi.mock('#lib/stores/conversations.js', async (original) => ({
	...(await original<object>()),
	reloadCurrentConversationsPage: reload
}));
const listing = vi.hoisted(() => ({ grouped: false }));
vi.mock('#lib/mail/currentListing.js', async (original) => ({
	...(await original<object>()),
	currentListingContext: () => ({ accountId: 1, folderName: 'INBOX' }),
	groupedListingIsShowing: () => listing.grouped
}));

import { deleteMessage, setMessageFlag } from '#lib/api/mailAction.js';
import { listFolders } from '#lib/api/folders.js';
import { accountsState, activeAccountId } from '#lib/stores/accounts.js';
import { folders, refreshFolders } from '#lib/stores/folders.js';
import { selectedMessage } from '#lib/stores/selectedMessage.js';
import { deleteConversationMembers, markConversationMembersSeen } from './conversationBulk.js';
import { CHANGE_ANSWER_MS } from './folderUnread.js';
import { deleteMessages, markMessagesSeen } from './mailbox.js';
import { registerMemberRows } from './memberRows.js';
import { markMessageSeen } from './message-seen.js';

const MEMBERS = {
	accountId: 1,
	folderName: 'INBOX',
	folderRole: 'INBOX',
	unreadMemberIds: ['m1']
};

/** Requests that are answered, or refused, when the test says so. */
function held(api: typeof setMessageFlag | typeof deleteMessage) {
	const answers: { answer: () => void; refuse: () => void }[] = [];
	vi.mocked(api as () => Promise<void>).mockImplementation(
		() =>
			new Promise<void>((resolve, reject) => {
				answers.push({ answer: resolve, refuse: () => reject(new Error('refused')) });
			})
	);
	return answers;
}

/** Lets everything that is already answered run through. */
const flush = () => new Promise((resolve) => setTimeout(resolve));

const count = () => get(folders).find((folder) => folder.folderRef === 'INBOX')?.unreadCount;

describe('the unread count with two changes of one message at once', () => {
	beforeEach(async () => {
		listing.grouped = false;
		reload.mockResolvedValue(undefined);
		accountsState.set({
			status: 'ready',
			accounts: [{ id: 1, active: true } as unknown as AccountResponse]
		});
		activeAccountId.set(1);
		vi.mocked(listFolders).mockResolvedValue([
			{ folderRef: 'INBOX', displayName: 'INBOX', unreadCount: 10 } as FolderResponse
		]);
		await refreshFolders(1);
		selectedMessage.set({
			stableId: 'm1',
			status: 'ready',
			detail: { stableId: 'm1', folderName: 'INBOX', seen: false } as unknown as MailDetailResponse
		} as never);
		expect(count()).toBe(10);
	});

	it.each(['opening first', 'deletion first'])(
		'loses one for a message deleted while opening it marks it read, %s',
		async (order) => {
			const marks = held(setMessageFlag);
			const deletions = held(deleteMessage);
			const opening = markMessageSeen('m1');
			const deletion = deleteMessages(['m1']);

			const answers = [
				async () => (marks[0].answer(), await opening),
				async () => (deletions[0].answer(), await deletion)
			];
			if (order === 'deletion first') answers.reverse();
			for (const answer of answers) await answer();

			expect(count()).toBe(9);
		}
	);

	it('loses one for two presses of Ctrl+Q', async () => {
		const marks = held(setMessageFlag);
		const both = [markMessagesSeen(['m1'], true), markMessagesSeen(['m1'], true)];
		for (const mark of marks) mark.answer();
		await Promise.all(both);

		expect(count()).toBe(9);
	});

	it('loses one for Ctrl+Q while opening marks it read', async () => {
		const marks = held(setMessageFlag);
		const both = [markMessageSeen('m1'), markMessagesSeen(['m1'], true)];
		for (const mark of marks) mark.answer();
		await Promise.all(both);

		expect(count()).toBe(9);
	});

	it('stays for a message marked read and unread again', async () => {
		const marks = held(setMessageFlag);
		const both = [markMessagesSeen(['m1'], true), markMessagesSeen(['m1'], false)];
		for (const mark of marks) mark.answer();
		await Promise.all(both);

		expect(get(selectedMessage)?.detail?.seen).toBe(false);
		expect(count()).toBe(10);
	});

	it('loses one when the first of the two is refused', async () => {
		const marks = held(setMessageFlag);
		const both = [markMessagesSeen(['m1'], true), markMessagesSeen(['m1'], true)];
		marks[0].refuse();
		await both[0];
		expect(count()).toBe(10);
		marks[1].answer();
		await both[1];

		expect(count()).toBe(9);
	});

	it('counts the next change afresh', async () => {
		vi.mocked(setMessageFlag).mockResolvedValue(undefined);
		await markMessagesSeen(['m1'], true);
		await markMessagesSeen(['m1'], false);
		expect(count()).toBe(10);
		await markMessagesSeen(['m1'], true);

		expect(count()).toBe(9);
	});

	it('loses one for a conversation’s member deleted from its row while it opens', async () => {
		listing.grouped = true;
		const marks = held(setMessageFlag);
		const deletions = held(deleteMessage);
		const opening = markMessageSeen('m1');
		const deletion = deleteConversationMembers(['m1'], MEMBERS);
		marks[0].answer();
		await opening;
		deletions[0].answer();
		await deletion;

		expect(count()).toBe(9);
	});

	it('a deletion is final, whatever is answered after it', async () => {
		const marks = held(setMessageFlag);
		vi.mocked(deleteMessage).mockResolvedValue(undefined);
		const unread = markMessagesSeen(['m1'], false);
		await deleteMessages(['m1']);
		expect(count()).toBe(9);
		marks[0].answer();
		await unread;

		expect(count()).toBe(9);
	});

	/*
	 * A row of a conversation says unread until the conversations are loaded again,
	 * and the row of a message under it until those are, whatever marked it read.
	 */
	const MARKS = [
		['on its row', () => markConversationMembersSeen(['m1'], true, MEMBERS)],
		['in the open message', () => markMessagesSeen(['m1'], true)],
		['by opening it', () => markMessageSeen('m1')]
	] as const;

	it.each(MARKS)('loses one for a second Ctrl+Q while the first loads, %s', async (_, mark) => {
		listing.grouped = true;
		vi.mocked(setMessageFlag).mockResolvedValue(undefined);
		const page = Promise.withResolvers<void>();
		const members = Promise.withResolvers<void>();
		const unregister = registerMemberRows(() => members.promise);
		reload.mockReturnValueOnce(page.promise);
		const first = mark();
		await vi.waitFor(() => expect(count()).toBe(9));
		await markConversationMembersSeen(['m1'], true, MEMBERS);
		expect(count()).toBe(9);

		page.resolve();
		await first;
		await flush();
		await deleteConversationMembers(['m1'], MEMBERS);
		expect(count()).toBe(9);
		members.resolve();
		unregister();
		await flush();
	});

	it.each(MARKS)('counts afresh once the rows are loaded, %s', async (_, mark) => {
		listing.grouped = true;
		vi.mocked(setMessageFlag).mockResolvedValue(undefined);
		await mark();
		await flush();
		expect(count()).toBe(9);

		// Another client marked it unread meanwhile, and the row says so.
		await markConversationMembersSeen(['m1'], true, MEMBERS);
		expect(count()).toBe(8);
	});

	it('a change that ends does not end the other one that runs', async () => {
		listing.grouped = true;
		const marks = held(setMessageFlag);
		const first = markMessageSeen('m1');
		const second = markMessagesSeen(['m1'], true);
		marks[0].answer();
		await first;
		await flush();
		const third = markConversationMembersSeen(['m1'], true, MEMBERS);
		marks[1].answer();
		marks[2].answer();
		await Promise.all([second, third]);

		expect(count()).toBe(9);
	});

	describe('when a request is not answered in time', () => {
		beforeEach(() => vi.useFakeTimers({ toFake: ['Date'] }));
		afterEach(() => vi.useRealTimers());

		it.each(['before the newer one', 'after it', 'after it was let go'])(
			'loses one when the answer comes late, %s',
			async (when) => {
				listing.grouped = true;
				const marks = held(setMessageFlag);
				const late = markConversationMembersSeen(['m1'], true, MEMBERS);
				vi.setSystemTime(Date.now() + CHANGE_ANSWER_MS + 1);
				const newer = markConversationMembersSeen(['m1'], true, MEMBERS);

				const order = when === 'before the newer one' ? [0, 1] : [1, 0];
				for (const index of order) {
					marks[index].answer();
					await [late, newer][index];
					if (when === 'after it was let go') await flush();
				}

				expect(count()).toBe(9);
			}
		);

		it('the late one does not end the newer one', async () => {
			listing.grouped = true;
			const marks = held(setMessageFlag);
			const late = markConversationMembersSeen(['m1'], true, MEMBERS);
			vi.setSystemTime(Date.now() + CHANGE_ANSWER_MS + 1);
			const newer = markConversationMembersSeen(['m1'], true, MEMBERS);
			marks[0].answer();
			await late;
			await flush();
			const third = markConversationMembersSeen(['m1'], true, MEMBERS);
			marks[1].answer();
			marks[2].answer();
			await Promise.all([newer, third]);

			expect(count()).toBe(9);
		});
	});
});

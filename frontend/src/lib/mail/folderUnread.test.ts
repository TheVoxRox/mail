import { get } from 'svelte/store';
import { beforeEach, describe, expect, it, vi } from 'vitest';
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
import { deleteMessages, markMessagesSeen } from './mailbox.js';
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

	it('loses one for a second Ctrl+Q on a row that is still loading the first', async () => {
		// The row says unread until the conversations are loaded again.
		listing.grouped = true;
		vi.mocked(setMessageFlag).mockResolvedValue(undefined);
		let loaded = () => {};
		reload.mockReturnValueOnce(new Promise<void>((resolve) => (loaded = resolve)));
		const first = markConversationMembersSeen(['m1'], true, MEMBERS);
		await vi.waitFor(() => expect(count()).toBe(9));
		await markConversationMembersSeen(['m1'], true, MEMBERS);
		loaded();
		await first;

		expect(count()).toBe(9);
	});
});

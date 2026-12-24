import { beforeEach, describe, expect, it, vi } from 'vitest';

vi.mock('$app/navigation', () => ({
	goto: vi.fn().mockResolvedValue(undefined)
}));

vi.mock('$app/paths', () => ({
	resolve: vi.fn((path: string) => path)
}));

vi.mock('#lib/api/folders.js', () => ({
	previewEmptyFolder: vi.fn(),
	emptyFolder: vi.fn()
}));

vi.mock('#lib/stores/folders.js', async () => {
	const { writable } = await import('svelte/store');
	return {
		folders: writable([]),
		adjustFolderUnread: vi.fn(),
		refreshFolders: vi.fn().mockResolvedValue([])
	};
});

vi.mock('#lib/stores/confirmDialog.js', () => ({
	confirmAction: vi.fn()
}));

vi.mock('#lib/stores/selectedMessage.js', async () => {
	const { writable } = await import('svelte/store');
	return {
		selectedMessage: writable(null),
		clearSelection: vi.fn(),
		requestEmptyListFocus: vi.fn(),
		requestListFocusRestore: vi.fn()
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
		reloadCurrentPage: vi.fn()
	};
});

vi.mock('#lib/stores/messageSelection.js', () => ({
	clearMessageSelection: vi.fn()
}));

vi.mock('#lib/mail/detailHost.js', () => ({
	closeOpenDetail: vi.fn().mockResolvedValue(true)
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
	pushErrorToast: vi.fn()
}));

vi.mock('#lib/stores/toasts.js', () => ({
	pushToast: vi.fn(),
	dismissToast: vi.fn()
}));

import { emptyFolder, emptyFolderAction } from './emptyFolder.js';
import { emptyFolder as emptyFolderOnServer, previewEmptyFolder } from '#lib/api/folders.js';
import { pushErrorToast } from '#lib/api/errors.js';
import { closeOpenDetail } from '#lib/mail/detailHost.js';
import { confirmAction } from '#lib/stores/confirmDialog.js';
import { adjustFolderUnread, folders, refreshFolders } from '#lib/stores/folders.js';
import { messagesState, reloadCurrentPage } from '#lib/stores/messages.js';
import {
	requestEmptyListFocus,
	requestListFocusRestore,
	selectedMessage
} from '#lib/stores/selectedMessage.js';
import { dismissToast, pushToast } from '#lib/stores/toasts.js';
import type { FolderResponse } from '#lib/types.js';
import type { Writable } from 'svelte/store';

const TRASH: FolderResponse = {
	displayName: 'Trash',
	folderRef: '[Gmail]/Trash',
	unreadCount: 0,
	role: 'TRASH',
	parentRef: null
};
const JUNK: FolderResponse = {
	displayName: 'Spam',
	folderRef: '[Gmail]/Spam',
	unreadCount: 0,
	role: 'JUNK',
	parentRef: null
};
const PREVIEW = { messageCount: 42, uidValidity: 7, uidNext: 120 };

/** The listing the reload brings back: these rows, or none. */
function listingAfterReload(stableIds: string[]): void {
	vi.mocked(reloadCurrentPage).mockImplementation(() => {
		(messagesState as unknown as Writable<unknown>).set({
			status: 'ready',
			context: { accountId: 1, folderName: TRASH.folderRef, page: 0, size: 50 },
			page: { content: stableIds.map((stableId) => ({ stableId })) }
		});
	});
}

describe('emptyFolder', () => {
	beforeEach(() => {
		vi.clearAllMocks();
		(selectedMessage as unknown as Writable<unknown>).set(null);
		(messagesState as unknown as Writable<unknown>).set({ status: 'idle' });
		vi.mocked(previewEmptyFolder).mockResolvedValue(PREVIEW);
		vi.mocked(emptyFolderOnServer).mockResolvedValue({
			removed: 42,
			unreadCount: 0,
			refusedLeft: 0
		});
		vi.mocked(confirmAction).mockResolvedValue(true);
		listingAfterReload([]);
	});

	it('confirms with the server’s count and sends the preview’s bounds back', async () => {
		await emptyFolder(1, TRASH);

		expect(confirmAction).toHaveBeenCalledWith(
			expect.objectContaining({
				title: 'messages.emptyTrash',
				description: 'messages.permanentDeleteConfirm {"count":42}',
				tone: 'destructive'
			})
		);
		expect(emptyFolderOnServer).toHaveBeenCalledWith(1, {
			folderRef: '[Gmail]/Trash',
			uidValidity: 7,
			uidNext: 120
		});
		expect(pushToast).toHaveBeenCalledWith('messages.emptyFolderDone {"count":42}', {
			tone: 'success'
		});
	});

	it('says how many messages the server would not let go and where, until the folder is emptied again', async () => {
		vi.mocked(pushToast).mockReturnValueOnce(71).mockReturnValueOnce(72);
		vi.mocked(emptyFolderOnServer).mockResolvedValue({
			removed: 40,
			unreadCount: 0,
			refusedLeft: 2
		});
		await emptyFolder(1, TRASH);
		expect(vi.mocked(pushToast).mock.calls).toEqual([
			[
				'messages.emptyFolderDone {"count":40} messages.emptyFolderRefusedLeft {"count":2,"folder":"folders.role.trash"}',
				{ tone: 'error', ttl: 0 }
			]
		]);

		// Nothing went, so the count of the deleted is left out.
		vi.mocked(emptyFolderOnServer).mockResolvedValue({
			removed: 0,
			unreadCount: 0,
			refusedLeft: 2
		});
		await emptyFolder(1, TRASH);
		expect(dismissToast).toHaveBeenLastCalledWith(71);
		expect(pushToast).toHaveBeenLastCalledWith(
			'messages.emptyFolderRefusedLeft {"count":2,"folder":"folders.role.trash"}',
			{ tone: 'error', ttl: 0 }
		);

		// The junk folder is another one: what was said of the trash stays.
		vi.mocked(emptyFolderOnServer).mockResolvedValue({
			removed: 2,
			unreadCount: 0,
			refusedLeft: 0
		});
		await emptyFolder(1, JUNK);
		expect(dismissToast).toHaveBeenCalledTimes(1);
		await emptyFolder(1, TRASH);
		expect(dismissToast).toHaveBeenLastCalledWith(72);
	});

	it('sets the folder’s unread badge from the emptying’s own count, without asking the folder list again', async () => {
		(folders as unknown as Writable<FolderResponse[]>).set([{ ...TRASH, unreadCount: 7 }]);
		vi.mocked(emptyFolderOnServer).mockResolvedValue({
			removed: 42,
			unreadCount: 1,
			refusedLeft: 0
		});

		await emptyFolder(1, TRASH);

		// On Gmail the list asked again still said 7 for an emptied folder.
		expect(adjustFolderUnread).toHaveBeenCalledWith(1, '[Gmail]/Trash', -6);
		expect(refreshFolders).not.toHaveBeenCalled();
	});

	it('says of the junk folder that nothing goes to the trash', async () => {
		await emptyFolder(1, JUNK);

		expect(confirmAction).toHaveBeenCalledWith(
			expect.objectContaining({
				title: 'messages.emptyJunk',
				description: 'messages.emptyJunkConfirm {"count":42}'
			})
		);
	});

	it('sends nothing when the user cancels', async () => {
		vi.mocked(confirmAction).mockResolvedValue(false);

		await emptyFolder(1, TRASH);

		expect(emptyFolderOnServer).not.toHaveBeenCalled();
		expect(reloadCurrentPage).not.toHaveBeenCalled();
	});

	it('opens no dialog for a folder the server counts empty', async () => {
		vi.mocked(previewEmptyFolder).mockResolvedValue({ ...PREVIEW, messageCount: 0 });

		await emptyFolder(1, TRASH);

		expect(confirmAction).not.toHaveBeenCalled();
		expect(emptyFolderOnServer).not.toHaveBeenCalled();
		expect(pushToast).toHaveBeenCalledWith('messages.empty', { tone: 'info' });
	});

	it('shows the server’s refusal, and redraws the list, which may have lost part of the folder', async () => {
		const conflict = new Error('409');
		vi.mocked(emptyFolderOnServer).mockRejectedValue(conflict);

		await emptyFolder(1, TRASH);

		expect(pushErrorToast).toHaveBeenCalledWith(conflict);
		expect(reloadCurrentPage).toHaveBeenCalled();
		// No count came back, so the folder list is the only source left.
		expect(refreshFolders).toHaveBeenCalledWith(1);
		expect(adjustFolderUnread).not.toHaveBeenCalled();
		expect(pushToast).not.toHaveBeenCalled();
	});

	it('does nothing for a folder that is neither the trash nor the junk folder', async () => {
		await emptyFolder(1, { ...TRASH, role: 'NEWSLETTERS' });

		expect(previewEmptyFolder).not.toHaveBeenCalled();
	});

	it('puts focus on the empty list, or on the first row when mail arrived meanwhile', async () => {
		await emptyFolder(1, TRASH);
		expect(requestEmptyListFocus).toHaveBeenCalledOnce();

		listingAfterReload(['arrived-since']);
		await emptyFolder(1, TRASH);
		expect(requestListFocusRestore).toHaveBeenCalledWith('arrived-since');
	});

	it('closes an open message of the folder', async () => {
		(selectedMessage as unknown as Writable<unknown>).set({
			stableId: 'msg-01',
			detail: { folderName: TRASH.folderRef }
		});

		await emptyFolder(1, TRASH);

		expect(closeOpenDetail).toHaveBeenCalledWith({ removedStableId: 'msg-01' });
	});

	it('is busy from the confirmation on, not while it only counts or the user decides', async () => {
		let busyNow = false;
		let busyDuringPreview: boolean | null = null;
		let busyDuringDialog: boolean | null = null;
		const changes: boolean[] = [];
		vi.mocked(previewEmptyFolder).mockImplementation(async () => {
			busyDuringPreview = busyNow;
			return PREVIEW;
		});
		vi.mocked(confirmAction).mockImplementation(async () => {
			busyDuringDialog = busyNow;
			return true;
		});

		await emptyFolder(1, TRASH, {
			onBusy: (on) => {
				busyNow = on;
				changes.push(on);
			}
		});

		// A screen reader heard "Emptying…" on the press, before the dialog.
		expect(busyDuringPreview).toBe(false);
		expect(busyDuringDialog).toBe(false);
		expect(changes).toEqual([true, false]);
	});

	it('ignores a second press while the first one still asks', async () => {
		let answer: (confirmed: boolean) => void = () => {};
		vi.mocked(confirmAction).mockImplementation(
			() => new Promise<boolean>((resolve) => (answer = resolve))
		);

		const first = emptyFolder(1, TRASH);
		await vi.waitFor(() => expect(confirmAction).toHaveBeenCalledOnce());
		await emptyFolder(1, TRASH);
		answer(false);
		await first;

		expect(previewEmptyFolder).toHaveBeenCalledOnce();
		expect(confirmAction).toHaveBeenCalledOnce();

		// And once the first is over, a press works again.
		vi.mocked(confirmAction).mockResolvedValue(false);
		await emptyFolder(1, TRASH);
		expect(previewEmptyFolder).toHaveBeenCalledTimes(2);
	});
});

describe('emptyFolderAction', () => {
	const label = (key: string) => key;
	const idle = { isBusy: () => false, set: vi.fn() };

	beforeEach(() => {
		vi.clearAllMocks();
		vi.mocked(previewEmptyFolder).mockResolvedValue({ ...PREVIEW, messageCount: 0 });
	});

	it('is offered in the trash and the junk folder only, named by the role', () => {
		expect(emptyFolderAction(1, TRASH, label, idle)?.label).toBe('messages.emptyTrash');
		expect(emptyFolderAction(1, JUNK, label, idle)?.label).toBe('messages.emptyJunk');
		expect(emptyFolderAction(1, { ...TRASH, role: 'INBOX' }, label, idle)).toBeNull();
		expect(emptyFolderAction(1, undefined, label, idle)).toBeNull();
	});

	it('does nothing while another action of the bar runs', () => {
		emptyFolderAction(1, TRASH, label, { isBusy: () => true, set: vi.fn() })?.onEmpty();

		expect(previewEmptyFolder).not.toHaveBeenCalled();
	});

	it('empties the folder it was made for, and reports its own busy state to the list', async () => {
		vi.mocked(previewEmptyFolder).mockResolvedValue(PREVIEW);
		vi.mocked(confirmAction).mockResolvedValue(true);
		vi.mocked(emptyFolderOnServer).mockResolvedValue({
			removed: 42,
			unreadCount: 0,
			refusedLeft: 0
		});
		const set = vi.fn();
		emptyFolderAction(1, TRASH, label, { isBusy: () => false, set })?.onEmpty();

		await vi.waitFor(() => expect(set).toHaveBeenLastCalledWith(false));
		expect(previewEmptyFolder).toHaveBeenCalledWith(1, '[Gmail]/Trash');
		expect(set).toHaveBeenCalledWith(true);
	});
});

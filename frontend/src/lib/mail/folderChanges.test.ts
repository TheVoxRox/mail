import { beforeEach, describe, expect, it, vi } from 'vitest';

vi.mock('#lib/api/folders.js', () => ({
	createFolder: vi.fn(),
	renameFolder: vi.fn(),
	previewDeleteFolder: vi.fn(),
	deleteFolder: vi.fn()
}));
vi.mock('#lib/api/errors.js', () => ({
	pushErrorToast: vi.fn(),
	toErrorMessage: (err: Error) => err.message
}));
vi.mock('#lib/mail/actions.js', () => ({ goToFolder: vi.fn(), goToInbox: vi.fn() }));
vi.mock('#lib/stores/confirmDialog.js', () => ({ confirmAction: vi.fn() }));
vi.mock('#lib/stores/folders.js', () => ({ refreshFolders: vi.fn() }));
vi.mock('#lib/stores/toasts.js', () => ({ pushToast: vi.fn(), dismissToast: vi.fn() }));
vi.mock('#lib/i18n/index.js', async () => {
	const { readable } = await import('svelte/store');
	return {
		_: readable((key: string, options?: { values?: Record<string, unknown> }) =>
			options?.values ? `${key} ${JSON.stringify(options.values)}` : key
		)
	};
});

import { get } from 'svelte/store';
import { ApiError } from '#lib/api/client.js';
import * as api from '#lib/api/folders.js';
import { pushErrorToast } from '#lib/api/errors.js';
import { goToFolder, goToInbox } from '#lib/mail/actions.js';
import {
	canChangeFolder,
	canHoldNewFolder,
	createFolder,
	deleteFolder,
	deletingFolder,
	renameFolder
} from '#lib/mail/folderChanges.js';
import { confirmAction } from '#lib/stores/confirmDialog.js';
import { folderNameDialog } from '#lib/stores/folderNameDialog.js';
import { refreshFolders } from '#lib/stores/folders.js';
import { dismissToast, pushToast } from '#lib/stores/toasts.js';
import type { FolderResponse } from '#lib/types.js';

const WORK: FolderResponse = {
	displayName: 'Work',
	folderRef: 'Work',
	unreadCount: 0,
	role: 'USER',
	parentRef: null
};
const BELOW: FolderResponse = {
	displayName: '2026',
	folderRef: 'Work/2026',
	unreadCount: 0,
	role: 'USER',
	parentRef: 'Work'
};
const INBOX: FolderResponse = { ...WORK, displayName: 'INBOX', folderRef: 'INBOX', role: 'INBOX' };
const PREVIEW = { messageCount: 3, uidValidity: 7, uidNext: 12, messagesKept: false };

function showing(folderRef: string): void {
	vi.stubGlobal('window', {
		location: { pathname: `/mail/1/${encodeURIComponent(folderRef)}` }
	});
}

beforeEach(() => {
	vi.clearAllMocks();
	folderNameDialog.set(null);
	showing('INBOX');
	vi.mocked(refreshFolders).mockResolvedValue([]);
	vi.mocked(api.previewDeleteFolder).mockResolvedValue(PREVIEW);
	vi.mocked(api.deleteFolder).mockResolvedValue(undefined);
	vi.mocked(confirmAction).mockResolvedValue(true);
});

describe('which folders can be changed', () => {
	it('renames and deletes the user’s own only, and puts nothing inside the trash or junk', () => {
		expect(canChangeFolder(WORK)).toBe(true);
		expect(canChangeFolder(INBOX)).toBe(false);
		expect(canChangeFolder(undefined)).toBe(false);
		expect(canHoldNewFolder(INBOX)).toBe(true);
		expect(canHoldNewFolder({ ...INBOX, role: 'TRASH' })).toBe(false);
		expect(canHoldNewFolder({ ...INBOX, role: 'JUNK' })).toBe(false);
		expect(canHoldNewFolder(undefined)).toBe(false);
	});
});

describe('createFolder', () => {
	it('creates it where it was asked for and stays on the open folder', async () => {
		vi.mocked(api.createFolder).mockResolvedValue(BELOW);
		createFolder(1, WORK);
		await get(folderNameDialog)?.submit('2026');

		expect(api.createFolder).toHaveBeenCalledWith(1, { name: '2026', parentRef: 'Work' });
		expect(refreshFolders).toHaveBeenCalledWith(1);
		expect(goToFolder).not.toHaveBeenCalled();

		createFolder(1, null);
		await get(folderNameDialog)?.submit('Job');
		expect(api.createFolder).toHaveBeenLastCalledWith(1, { name: 'Job', parentRef: null });
	});

	it('hands a refusal to the dialog, and reports nothing as done', async () => {
		vi.mocked(api.createFolder).mockRejectedValue(new Error('taken'));
		createFolder(1, null);

		await expect(get(folderNameDialog)?.submit('Work')).rejects.toThrow('taken');
		expect(pushToast).not.toHaveBeenCalled();
	});
});

describe('renameFolder', () => {
	it('goes to the new name when the folder is on screen, and only then', async () => {
		vi.mocked(api.renameFolder).mockResolvedValue({
			...WORK,
			displayName: 'Job',
			folderRef: 'Job'
		});
		renameFolder(1, WORK);
		expect(get(folderNameDialog)?.initialName).toBe('Work');
		await get(folderNameDialog)?.submit('Job');
		expect(goToFolder).not.toHaveBeenCalled();

		showing('Work');
		await get(folderNameDialog)?.submit('Job');
		expect(goToFolder).toHaveBeenCalledWith(1, 'Job', { replace: true });
	});
});

describe('deleteFolder', () => {
	it('sends back what the preview counted and leaves for the parent folder or the Inbox', async () => {
		showing('Work/2026');
		await deleteFolder(1, BELOW);

		expect(confirmAction).toHaveBeenCalledWith(
			expect.objectContaining({
				description: 'folders.deleteConfirm {"folder":"2026","count":3}',
				tone: 'destructive'
			})
		);
		expect(api.deleteFolder).toHaveBeenCalledWith(1, {
			folderRef: 'Work/2026',
			messageCount: 3,
			uidValidity: 7,
			uidNext: 12
		});
		expect(goToFolder).toHaveBeenCalledWith(1, 'Work', { replace: true });

		showing('Work');
		await deleteFolder(1, WORK);
		expect(goToInbox).toHaveBeenCalledExactlyOnceWith({ replace: true });
	});

	it('says when the messages outlive the folder, and when there are none', async () => {
		vi.mocked(api.previewDeleteFolder).mockResolvedValue({ ...PREVIEW, messagesKept: true });
		await deleteFolder(1, WORK);
		vi.mocked(api.previewDeleteFolder).mockResolvedValue({ ...PREVIEW, messageCount: 0 });
		await deleteFolder(1, WORK);

		const said = vi.mocked(confirmAction).mock.calls.map(([options]) => options.description);
		expect(said[0]).toContain('folders.deleteLabelConfirm');
		expect(said[1]).toContain('folders.deleteEmptyConfirm');
	});

	it('deletes nothing when the user cancels, nor a folder with a role', async () => {
		vi.mocked(confirmAction).mockResolvedValue(false);
		await deleteFolder(1, WORK);
		await deleteFolder(1, INBOX);

		expect(api.previewDeleteFolder).toHaveBeenCalledOnce();
		expect(api.deleteFolder).not.toHaveBeenCalled();
	});

	it('names the folder that still holds messages the server refused to move, until it is deleted', async () => {
		vi.mocked(pushToast).mockReturnValueOnce(71);
		vi.mocked(api.deleteFolder).mockRejectedValueOnce(
			new ApiError(409, 'Conflict', null, {
				status: 409,
				detail: 'Three are still in it.',
				errorCode: 'FOLDER_HOLDS_REFUSED_MOVES'
			})
		);
		await deleteFolder(1, WORK);

		expect(vi.mocked(pushToast).mock.calls).toEqual([
			['folders.notDeleted {"folder":"Work"} Three are still in it.', { tone: 'error', ttl: 0 }]
		]);
		expect(pushErrorToast).not.toHaveBeenCalled();

		await deleteFolder(1, BELOW);
		expect(dismissToast).not.toHaveBeenCalled();
		await deleteFolder(1, WORK);
		expect(dismissToast).toHaveBeenCalledExactlyOnceWith(71);
	});

	it('shows a refusal, stays where it is, and can be tried again', async () => {
		showing('Work');
		const conflict = new Error('409');
		vi.mocked(api.deleteFolder).mockRejectedValueOnce(conflict);
		await deleteFolder(1, WORK);

		expect(pushErrorToast).toHaveBeenCalledWith(conflict);
		expect(goToInbox).not.toHaveBeenCalled();
		expect(get(deletingFolder)).toBe(false);

		await deleteFolder(1, WORK);
		expect(goToInbox).toHaveBeenCalledOnce();
	});
});

import { describe, expect, it, vi } from 'vitest';

vi.mock('#lib/mail/actions.js', () => ({
	forwardMessage: vi.fn(),
	goToCompose: vi.fn(),
	goToFolder: vi.fn(),
	goToInbox: vi.fn(),
	goToSearch: vi.fn(),
	replyToMessage: vi.fn(),
	syncCurrentAccount: vi.fn()
}));
vi.mock('#lib/mail/printMessages.js', () => ({ printOpenMessage: vi.fn() }));
vi.mock('#lib/mail/emptyFolder.js', async (importOriginal) => ({
	...(await importOriginal<typeof import('#lib/mail/emptyFolder.js')>()),
	emptyFolder: vi.fn()
}));
vi.mock('#lib/mail/folderChanges.js', async (importOriginal) => ({
	...(await importOriginal<typeof import('#lib/mail/folderChanges.js')>()),
	createFolder: vi.fn(),
	renameFolder: vi.fn(),
	deleteFolder: vi.fn()
}));
vi.mock('#lib/mail/mailbox.js', () => ({
	deleteMessages: vi.fn(),
	moveMessages: vi.fn(),
	toggleMessageFlag: vi.fn(),
	toggleMessageSeen: vi.fn()
}));

import { createMailCommands } from './mailCommands.js';
import { emptyFolder } from '#lib/mail/emptyFolder.js';
import { createFolder, deleteFolder, renameFolder } from '#lib/mail/folderChanges.js';
import type { PrintableSelection } from '#lib/mail/printMessages.js';
import type { FolderResponse } from '#lib/types.js';

function commands(
	overrides: Partial<Parameters<typeof createMailCommands>[0]> = {}
): ReturnType<typeof createMailCommands> {
	return createMailCommands({
		activeAccountId: 1,
		folders: [],
		pathname: '/mail/1/INBOX',
		selectedDetail: null,
		stableId: null,
		printableSelection: null,
		remoteImageOffer: null,
		...overrides
	});
}

describe('createMailCommands — blocked remote images', () => {
	const open = { pathname: '/mail/1/INBOX/msg-02', stableId: 'msg-02' };

	it('offers to load the images only while the open message has some blocked', () => {
		expect(commands(open).some((command) => command.id === 'mail.loadRemoteImages')).toBe(false);

		const offer = { stableId: 'msg-02', load: vi.fn(), focus: vi.fn() };
		const entry = commands({ ...open, remoteImageOffer: offer }).find(
			(command) => command.id === 'mail.loadRemoteImages'
		);
		void entry?.run();
		expect(offer.load).toHaveBeenCalledOnce();
		// It moves focus to the body itself, so it runs once the palette is gone.
		expect(entry?.focusAfter).toBe('command');
		// Ctrl+Shift+W goes to the banner; it does not load.
		expect(entry?.shortcut).toBeUndefined();
	});

	it('does not offer another message’s images for the one that is open', () => {
		const stale = { stableId: 'msg-01', load: vi.fn(), focus: vi.fn() };
		expect(
			commands({ ...open, remoteImageOffer: stale }).some(
				(command) => command.id === 'mail.loadRemoteImages'
			)
		).toBe(false);
	});
});

describe('createMailCommands — printing', () => {
	it('offers "print selection" only while rows are ticked, titled with the bar summary', () => {
		expect(commands().some((command) => command.id === 'mail.printSelection')).toBe(false);

		const selection: PrintableSelection = {
			summary: '3 selected messages',
			print: vi.fn(() => Promise.resolve())
		};
		const entry = commands({ printableSelection: selection }).find(
			(command) => command.id === 'mail.printSelection'
		);
		expect(entry?.titleValues).toEqual({ summary: '3 selected messages' });
		void entry?.run();
		expect(selection.print).toHaveBeenCalledOnce();
	});

	it('keeps "print message" and "print selection" apart when both apply', () => {
		const ids = commands({
			pathname: '/mail/1/INBOX/msg-01',
			stableId: 'msg-01',
			printableSelection: { summary: '1', print: () => Promise.resolve() }
		}).map((command) => command.id);
		expect(ids).toContain('mail.print');
		expect(ids).toContain('mail.printSelection');
	});
});

describe('createMailCommands — moving', () => {
	it('labels the move to the Archive folder with Backspace, and no other move', () => {
		const moves = commands({
			pathname: '/mail/1/INBOX/msg-01',
			stableId: 'msg-01',
			folders: [
				{
					displayName: 'Inbox',
					folderRef: 'INBOX',
					unreadCount: 0,
					role: 'INBOX',
					parentRef: null
				},
				{
					displayName: 'Archiv',
					folderRef: 'Archive',
					unreadCount: 0,
					role: 'ARCHIVE',
					parentRef: null
				},
				{
					displayName: 'Projekty',
					folderRef: 'Projects',
					unreadCount: 0,
					role: 'USER',
					parentRef: null
				}
			]
		}).filter((command) => command.id.startsWith('mail.move.'));
		expect(moves.map((command) => [command.id, command.shortcut])).toEqual([
			['mail.move.Archive', 'Backspace'],
			['mail.move.Projects', undefined]
		]);
	});
});

describe('createMailCommands — emptying a folder', () => {
	const folders: FolderResponse[] = [
		{ displayName: 'Inbox', folderRef: 'INBOX', unreadCount: 0, role: 'INBOX', parentRef: null },
		{
			displayName: 'Trash',
			folderRef: '[Gmail]/Trash',
			unreadCount: 0,
			role: 'TRASH',
			parentRef: null
		},
		{
			displayName: 'Spam',
			folderRef: '[Gmail]/Spam',
			unreadCount: 0,
			role: 'JUNK',
			parentRef: null
		},
		{
			displayName: 'newsletters',
			folderRef: 'newsletters',
			unreadCount: 0,
			role: 'NEWSLETTERS',
			parentRef: null
		}
	];
	const emptyEntry = (pathname: string, stableId: string | null = null) =>
		commands({ folders, pathname, stableId }).find((command) => command.id === 'mail.emptyFolder');

	it('offers to empty the trash and the junk folder, each by its own name', () => {
		expect(emptyEntry('/mail/1/' + encodeURIComponent('[Gmail]/Trash'))?.titleKey).toBe(
			'command.emptyTrash'
		);
		expect(emptyEntry('/mail/1/' + encodeURIComponent('[Gmail]/Spam'))?.titleKey).toBe(
			'command.emptyJunk'
		);
	});

	it('offers it with one of the folder’s messages open too, and runs it on that folder', () => {
		const entry = emptyEntry(
			'/mail/1/' + encodeURIComponent('[Gmail]/Trash') + '/msg-01',
			'msg-01'
		);
		void entry?.run();
		expect(emptyFolder).toHaveBeenCalledWith(1, folders[1]);
		// No shortcut, as in Outlook.
		expect(entry?.shortcut).toBeUndefined();
	});

	it('does not offer it in any other folder, the newsletters folder included', () => {
		expect(emptyEntry('/mail/1/INBOX')).toBeUndefined();
		expect(emptyEntry('/mail/1/newsletters')).toBeUndefined();
	});
});

describe('createMailCommands — the account’s folders', () => {
	const own: FolderResponse = {
		displayName: 'Work',
		folderRef: 'Work',
		unreadCount: 0,
		role: 'USER',
		parentRef: null
	};
	const inbox: FolderResponse = { ...own, displayName: 'INBOX', folderRef: 'INBOX', role: 'INBOX' };
	const folderEntries = (pathname: string) =>
		commands({ folders: [inbox, own], pathname }).filter((command) =>
			/Folder(Inside)?$/.test(command.id)
		);

	it('offers what the folder menu offers: a system folder can only get a new one', () => {
		expect(folderEntries('/mail/1/INBOX').map((command) => command.id)).toEqual([
			'mail.createFolder',
			'mail.createFolderInside'
		]);
		expect(folderEntries('/mail/1/Work').map((command) => command.id)).toEqual([
			'mail.createFolder',
			'mail.createFolderInside',
			'mail.renameFolder',
			'mail.deleteFolder'
		]);
	});

	it('runs on the open folder, and once the palette has closed, since each opens a dialog', () => {
		const entries = folderEntries('/mail/1/Work');
		for (const entry of entries) void entry.run();

		expect(createFolder).toHaveBeenNthCalledWith(1, 1, null);
		expect(createFolder).toHaveBeenNthCalledWith(2, 1, own);
		expect(renameFolder).toHaveBeenCalledWith(1, own);
		expect(deleteFolder).toHaveBeenCalledWith(1, own);
		expect(entries.every((entry) => entry.focusAfter === 'command')).toBe(true);
		expect(entries[2].titleValues).toEqual({ folder: 'Work' });
	});
});

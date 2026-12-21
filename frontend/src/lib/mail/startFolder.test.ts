import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { navigating, page } from '$app/state';
import type { FolderResponse } from '#lib/types.js';
import { openStartFolder } from './startFolder.js';

/*
 * The boot's half of `/` (#1162): it opens the folder before the shell is up,
 * and it gives the decision back to `/` whenever it cannot make it.
 */
const { gotoMock, loadFoldersMock, setActiveAccountMock, accounts } = vi.hoisted(() => ({
	gotoMock:
		vi.fn<(href: string, options?: { replace?: boolean; reset?: boolean }) => Promise<void>>(),
	loadFoldersMock: vi.fn<(accountId: number) => Promise<FolderResponse[]>>(),
	setActiveAccountMock: vi.fn(),
	accounts: { list: [{ id: 1 }, { id: 2 }] as { id: number }[], active: 2 as number | null }
}));

vi.mock('$app/navigation', () => ({ goto: gotoMock }));
vi.mock('$app/paths', () => ({
	resolve: (path: string, params: Record<string, string>) =>
		path.replace('[accountId]', params.accountId).replace('[folderName]', params.folderName)
}));
vi.mock('#lib/stores/accounts.js', async () => {
	const { readable } = await import('svelte/store');
	return {
		accountsState: readable({ status: 'ready', accounts: accounts.list }, (set) => {
			set({ status: 'ready', accounts: accounts.list });
		}),
		resolvedActiveAccountId: readable<number | null>(null, (set) => set(accounts.active)),
		setActiveAccount: setActiveAccountMock
	};
});
vi.mock('#lib/stores/folders.js', () => ({ loadFolders: loadFoldersMock }));

/* `$app/state` is the plain-object stub vitest.config.ts aliases in. */
const route = page.route as { id: string | null };
const pending = navigating as unknown as { to: unknown };

function folder(folderRef: string, role: FolderResponse['role'] = 'USER'): FolderResponse {
	return { folderRef, displayName: folderRef, role, unreadCount: 0, parentRef: null };
}

const onWait = vi.fn();

beforeEach(() => {
	route.id = '/';
	pending.to = null;
	accounts.list = [{ id: 1 }, { id: 2 }];
	accounts.active = 2;
	gotoMock.mockResolvedValue(undefined);
	loadFoldersMock.mockResolvedValue([folder('Archive'), folder('INBOX', 'INBOX')]);
});

afterEach(() => {
	vi.clearAllMocks();
});

describe('openStartFolder', () => {
	it('opens the active account’s Inbox, leaving focus to the layout', async () => {
		await openStartFolder({ onWait, signal: new AbortController().signal });

		expect(setActiveAccountMock).toHaveBeenCalledWith(2);
		expect(loadFoldersMock).toHaveBeenCalledWith(2);
		expect(onWait).toHaveBeenCalledOnce();
		// No focus reset: before the shell is up there is nothing to land on,
		// and the reset's brief focus on <body> is heard as the page again.
		expect(gotoMock).toHaveBeenCalledWith('/mail/2/INBOX', { replace: true, reset: false });
	});

	it('takes the first account when no active one resolves', async () => {
		accounts.active = null;

		await openStartFolder({ onWait, signal: new AbortController().signal });

		expect(gotoMock).toHaveBeenCalledWith('/mail/1/INBOX', { replace: true, reset: false });
	});

	it('leaves a start at another address alone, without saying it waits', async () => {
		route.id = '/settings/appearance';

		await openStartFolder({ onWait, signal: new AbortController().signal });

		expect(loadFoldersMock).not.toHaveBeenCalled();
		expect(onWait).not.toHaveBeenCalled();
		expect(gotoMock).not.toHaveBeenCalled();
	});

	it('leaves the start without an account to `/`, which offers to add one', async () => {
		accounts.list = [];

		await openStartFolder({ onWait, signal: new AbortController().signal });

		expect(onWait).not.toHaveBeenCalled();
		expect(gotoMock).not.toHaveBeenCalled();
	});

	it('leaves an account with no folder to `/`, which says so', async () => {
		loadFoldersMock.mockResolvedValue([]);

		await openStartFolder({ onWait, signal: new AbortController().signal });

		expect(gotoMock).not.toHaveBeenCalled();
	});

	it('leaves a folder list that fails to `/`, which shows the failure', async () => {
		loadFoldersMock.mockRejectedValue(new Error('IMAP login failed'));

		await expect(
			openStartFolder({ onWait, signal: new AbortController().signal })
		).resolves.toBeUndefined();

		expect(gotoMock).not.toHaveBeenCalled();
	});

	it('stays where the user went while the list was on its way', async () => {
		let deliver: (folders: FolderResponse[]) => void = () => {};
		loadFoldersMock.mockReturnValue(new Promise((resolve) => (deliver = resolve)));

		const opening = openStartFolder({ onWait, signal: new AbortController().signal });
		await vi.waitFor(() => expect(loadFoldersMock).toHaveBeenCalled());
		route.id = '/settings/appearance';
		deliver([folder('INBOX', 'INBOX')]);
		await opening;

		expect(gotoMock).not.toHaveBeenCalled();
	});

	it('leaves alone a page the user asked for that is still on its way', async () => {
		let deliver: (folders: FolderResponse[]) => void = () => {};
		loadFoldersMock.mockReturnValue(new Promise((resolve) => (deliver = resolve)));

		const opening = openStartFolder({ onWait, signal: new AbortController().signal });
		await vi.waitFor(() => expect(loadFoldersMock).toHaveBeenCalled());
		// A palette command has called goto: the route is still `/` until its
		// page has loaded, and only `navigating` says where it is going.
		pending.to = { route: { id: '/settings/appearance' } };
		deliver([folder('INBOX', 'INBOX')]);
		await opening;

		expect(gotoMock).not.toHaveBeenCalled();
	});

	it('stops waiting when the boot gives up, and a late failure stays quiet', async () => {
		let fail: (error: Error) => void = () => {};
		loadFoldersMock.mockReturnValue(new Promise((_, reject) => (fail = reject)));
		const controller = new AbortController();
		const unhandled = vi.fn();
		process.on('unhandledRejection', unhandled);

		try {
			const opening = openStartFolder({ onWait, signal: controller.signal });
			await vi.waitFor(() => expect(loadFoldersMock).toHaveBeenCalled());
			controller.abort(new Error('boot timed out'));
			await opening;
			fail(new Error('too late'));
			await new Promise((resolve) => setTimeout(resolve, 0));
		} finally {
			process.off('unhandledRejection', unhandled);
		}

		expect(gotoMock).not.toHaveBeenCalled();
		expect(unhandled).not.toHaveBeenCalled();
	});
});

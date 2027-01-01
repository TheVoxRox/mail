import { get } from 'svelte/store';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { listAccounts } from '#lib/api/accounts.js';
import { setLocale } from '#lib/i18n/index.js';
import { accountsState, activeAccountId, loadAccounts, refreshAccounts } from './accounts.js';
import type { AccountResponse } from '#lib/types.js';

vi.mock('#lib/api/accounts.js', () => ({ listAccounts: vi.fn() }));

const ACCOUNT = {
	...({} as AccountResponse),
	id: 3,
	accountName: 'Work',
	email: 'work@example.com'
};

describe('loadAccounts with the boot signal', () => {
	beforeEach(() => {
		vi.mocked(listAccounts).mockReset();
		accountsState.set({ status: 'idle' });
	});

	it('hands the signal to the request, so an abort cancels it', async () => {
		vi.mocked(listAccounts).mockResolvedValue([ACCOUNT]);
		const controller = new AbortController();

		await loadAccounts({ signal: controller.signal });

		expect(listAccounts).toHaveBeenCalledWith({ signal: controller.signal });
		expect(get(accountsState)).toEqual({ status: 'ready', accounts: [ACCOUNT] });
	});

	it('gives up on a list that never comes when the signal aborts, and leaves the store idle', async () => {
		vi.mocked(listAccounts).mockReturnValue(new Promise(() => {}));
		const controller = new AbortController();
		const reason = new Error('boot timed out');

		const loading = loadAccounts({ signal: controller.signal });
		expect(get(accountsState).status).toBe('loading');
		controller.abort(reason);

		await expect(loading).rejects.toBe(reason);
		// Not `error`: the root layout puts the boot error view up for that,
		// also over the next attempt until it reaches its own account list.
		expect(get(accountsState)).toEqual({ status: 'idle' });
	});

	it('still reports a request that fails as an error', async () => {
		vi.mocked(listAccounts).mockRejectedValue(new Error('HTTP 500'));
		const controller = new AbortController();

		await expect(loadAccounts({ signal: controller.signal })).rejects.toThrow('HTTP 500');

		expect(get(accountsState)).toMatchObject({ status: 'error' });
	});
});

describe('the order of the accounts', () => {
	const named = (id: number, accountName: string): AccountResponse => ({
		...ACCOUNT,
		id,
		accountName,
		email: `user${id}@example.com`
	});
	// As added: the order the backend returns them in.
	const ADDED = [named(1, 'Hudba'), named(2, 'Domov'), named(3, 'Chata')];
	const order = () => {
		const state = get(accountsState);
		return state.status === 'ready' ? state.accounts.map(({ id }) => id) : [];
	};

	beforeEach(() => {
		vi.mocked(listAccounts).mockReset().mockResolvedValue(ADDED);
		accountsState.set({ status: 'idle' });
		activeAccountId.set(null);
		setLocale('en');
	});

	it('is by name after a load, and the first one becomes the active account', async () => {
		const returned = await loadAccounts();

		expect(order()).toEqual([3, 2, 1]);
		expect(returned.map(({ id }) => id)).toEqual([3, 2, 1]);
		expect(get(activeAccountId)).toBe(3);
	});

	it('leaves the stored active account alone', async () => {
		activeAccountId.set(1);

		await loadAccounts();

		expect(get(activeAccountId)).toBe(1);
	});

	it('is by name after a refresh too', async () => {
		await refreshAccounts();

		expect(order()).toEqual([3, 2, 1]);
	});

	it('follows a switch of the language, and writes nothing when it stays', async () => {
		await loadAccounts();
		const states: unknown[] = [];
		const unsubscribe = accountsState.subscribe((state) => states.push(state));

		setLocale('cs');
		expect(order()).toEqual([2, 1, 3]);
		expect(states).toHaveLength(2);

		accountsState.set({ status: 'ready', accounts: [ADDED[1]] });
		setLocale('en');
		expect(states).toHaveLength(3);
		unsubscribe();
	});
});

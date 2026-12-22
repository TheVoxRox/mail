import { get } from 'svelte/store';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { listAccounts } from '#lib/api/accounts.js';
import { accountsState, loadAccounts } from './accounts.js';
import type { AccountResponse } from '#lib/types.js';

vi.mock('#lib/api/accounts.js', () => ({ listAccounts: vi.fn() }));

const ACCOUNT = { ...({} as AccountResponse), id: 3 };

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

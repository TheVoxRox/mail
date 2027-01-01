/**
 * Mail account store.
 *
 * The account list is loaded from `/accounts`. The active account is
 * persisted in localStorage (just the ID; details are derived from the
 * list).
 *
 * The backend returns the accounts in no stated order, in practice the one they
 * were added in. They are sorted here, by name, so that every list built from
 * the store has the same order, and the first account, which is the default
 * active one, is the one at the top of those lists.
 */

import { derived, get, writable } from 'svelte/store';
import { sortAccounts } from '#lib/accounts/accountLabel.js';
import { listAccounts } from '#lib/api/accounts.js';
import { toError } from '#lib/api/errors.js';
import { unlessAborted } from '#lib/delay.js';
import { appLocale } from '#lib/i18n/index.js';
import type { AccountResponse } from '#lib/types.js';

const ACTIVE_ACCOUNT_KEY = 'mail.activeAccountId';

export type AccountsState =
	| { status: 'idle' }
	| { status: 'loading' }
	| { status: 'ready'; accounts: AccountResponse[] }
	| { status: 'error'; error: Error };

export const accountsState = writable<AccountsState>({ status: 'idle' });

/*
 * The alphabet belongs to the language, so a switch of it in Settings sorts the
 * loaded list again. Only a changed order is written: a write makes everything
 * built on the accounts run again.
 */
appLocale.subscribe((locale) => {
	const state = get(accountsState);
	if (state.status !== 'ready') return;
	const accounts = sortAccounts(state.accounts, locale);
	if (accounts.some((account, index) => account !== state.accounts[index])) {
		accountsState.set({ status: 'ready', accounts });
	}
});

function readStoredActiveId(): number | null {
	if (typeof localStorage === 'undefined') return null;
	const raw = localStorage.getItem(ACTIVE_ACCOUNT_KEY);
	if (!raw) return null;
	const parsed = Number(raw);
	return Number.isInteger(parsed) && parsed > 0 ? parsed : null;
}

export const activeAccountId = writable<number | null>(readStoredActiveId());

activeAccountId.subscribe((id) => {
	if (typeof localStorage === 'undefined') return;
	if (id == null) {
		localStorage.removeItem(ACTIVE_ACCOUNT_KEY);
	} else {
		localStorage.setItem(ACTIVE_ACCOUNT_KEY, String(id));
	}
});

export const activeAccount = derived(
	[accountsState, activeAccountId],
	([$accountsState, $activeAccountId]): AccountResponse | null => {
		if ($accountsState.status !== 'ready' || $activeAccountId == null) return null;
		return $accountsState.accounts.find((a) => a.id === $activeAccountId) ?? null;
	}
);

export const resolvedActiveAccountId = derived(
	[accountsState, activeAccountId],
	([$accountsState, $activeAccountId]): number | null => {
		if ($accountsState.status !== 'ready') return null;
		const stored = $accountsState.accounts.find((account) => account.id === $activeAccountId);
		return stored?.id ?? $accountsState.accounts[0]?.id ?? null;
	}
);

/**
 * Loads accounts from the API, stores them and picks the default active account.
 *
 * With a `signal` (the boot's), an abort ends the wait whether or not the
 * request has answered, rejects with the signal's reason and leaves the store
 * `idle`. The load was given up on, not failed: `error` would bring the boot
 * error view back over the next attempt until it reached its own account list,
 * and the reason for giving up is the boot's to report.
 */
export async function loadAccounts({ signal }: { signal?: AbortSignal } = {}): Promise<
	AccountResponse[]
> {
	accountsState.set({ status: 'loading' });
	try {
		const loaded = await unlessAborted(listAccounts({ signal }), signal);
		const accounts = sortAccounts(loaded, get(appLocale));
		accountsState.set({ status: 'ready', accounts });

		const current = get(activeAccountId);
		const stillValid = current != null && accounts.some((a) => a.id === current);
		if (!stillValid) {
			activeAccountId.set(accounts[0]?.id ?? null);
		}

		return accounts;
	} catch (err) {
		if (signal?.aborted) {
			accountsState.set({ status: 'idle' });
			throw toError(signal.reason);
		}
		const error = toError(err);
		accountsState.set({ status: 'error', error });
		throw error;
	}
}

/**
 * Reloads accounts in place, without the `loading` state {@link loadAccounts}
 * goes through. Used by background refreshes (a `sync_failed` / `sync_recovered`
 * notification): the list is already on screen and must not blank out, and the
 * active account must not be re-picked underneath the user. A failed refresh
 * keeps the previous list rather than replacing it with an error state — a
 * transient fetch failure is not a reason to tear down a working view.
 */
export async function refreshAccounts(): Promise<AccountResponse[]> {
	try {
		const accounts = sortAccounts(await listAccounts(), get(appLocale));
		accountsState.set({ status: 'ready', accounts });
		return accounts;
	} catch {
		const state = get(accountsState);
		return state.status === 'ready' ? state.accounts : [];
	}
}

export function setActiveAccount(id: number | null): void {
	if (id != null) {
		const state = get(accountsState);
		if (state.status === 'ready' && !state.accounts.some((account) => account.id === id)) {
			activeAccountId.set(state.accounts[0]?.id ?? null);
			return;
		}
	}
	activeAccountId.set(id);
}

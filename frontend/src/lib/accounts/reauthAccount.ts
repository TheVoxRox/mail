/**
 * Signing an account in again, from the button the account list offers for an
 * account whose sign-in the provider stopped accepting.
 *
 * The sign-in happens in the user's browser and its callback lands on the
 * backend, which clears the account's flag and its standing error there
 * (ExternalProviderLoginService). Nothing tells the app that it happened, so
 * the list kept the state it had loaded before the sign-in — the warning badge,
 * the button and the failure under it — until the app was restarted, after a
 * sign-in that had succeeded. The add-account wizard has the same blind spot
 * and polls through it; this does too.
 *
 * The wait lives here rather than in the page, so a user who leaves Settings
 * while signing in still comes back to a list that has caught up.
 */
import { get } from 'svelte/store';
import { listAccounts } from '#lib/api/accounts.js';
import { triggerAccountSync } from '#lib/api/mailAction.js';
import { startOAuthLogin } from '#lib/api/googleAuth.js';
import { delayWithAbort } from '#lib/delay.js';
import { _ } from '#lib/i18n/index.js';
import { refreshAccounts } from '#lib/stores/accounts.js';
import { markSyncRecovered } from '#lib/stores/syncHealth.js';
import { pushToastOnReturn } from '#lib/stores/toasts.js';
import type { AccountResponse } from '#lib/types.js';
import { pollForReauth } from './oauthPoll.js';

/** The wait of the latest sign-in; a newer one replaces it. */
let pending: AbortController | null = null;

/**
 * Opens the provider's sign-in in the browser and, in the background, waits for
 * it to renew the account.
 *
 * Resolves once the browser is open. A failure to open it is thrown, for the
 * caller to show where it shows its other errors; the wait has nothing to
 * report but its success, since a sign-in the user abandoned leaves the account
 * as the list already shows it.
 */
export async function reauthAccount(account: AccountResponse): Promise<void> {
	const provider = account.oauth2Provider;
	if (!provider) return;
	pending?.abort();
	const controller = new AbortController();
	pending = controller;
	try {
		await startOAuthLogin(provider);
	} catch (err) {
		if (pending === controller) pending = null;
		throw err;
	}
	void waitForReauth(account.id, controller);
}

async function waitForReauth(accountId: number, controller: AbortController): Promise<void> {
	const renewed = await pollForReauth({
		accountId,
		listAccounts,
		sleep: (ms) => delayWithAbort(ms, controller.signal),
		shouldContinue: () => !controller.signal.aborted
	});
	if (controller.signal.aborted) return;
	pending = null;
	/*
	 * Also after the budget ran out: the browser lets the user sign in as anyone,
	 * and a sign-in under another identity adds or renews that account instead,
	 * which the list should show as well.
	 */
	await refreshAccounts();
	if (!renewed) return;
	/*
	 * The backend cleared the standing error without a sync pass, so no pass will
	 * report the recovery: the next one starts from no error and ends with none,
	 * which is not a transition. An indicator a failure lit would stay lit.
	 */
	markSyncRecovered(accountId);
	// Now rather than at the next scheduled pass, up to five minutes away.
	void triggerAccountSync(accountId).catch((err) => {
		console.warn('Sync after a new sign-in could not be started.', err);
	});
	pushToastOnReturn(get(_)('accounts.reauthDoneToast', { values: { account: renewed.email } }), {
		tone: 'success'
	});
}

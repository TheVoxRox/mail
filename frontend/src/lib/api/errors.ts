import { resolve } from '$app/paths';
import { get } from 'svelte/store';
import { _ } from '#lib/i18n/index.js';
import { pushToast, type ToastAction } from '#lib/stores/toasts.js';
import { ApiError } from './client.js';
import { reportClientError } from './clientErrors.js';

/**
 * Normalizes anything thrown (Error | string | other) into an Error
 * instance. Use this when storing in a `error: Error | null` store.
 */
export function toError(err: unknown): Error {
	return err instanceof Error ? err : new Error(String(err));
}

/**
 * The error's own text, untranslated: what a log line or a technical message
 * built around it wants. Never what the interface shows — see
 * {@link toErrorMessage}.
 */
export function technicalMessage(err: unknown): string {
	return err instanceof Error ? err.message : String(err);
}

/**
 * The error's own text when that text is already in the interface's language,
 * else null.
 *
 * Only the backend's `problem.detail` is: it is localized via
 * `Accept-Language` (see the `error.*` keys in `messages_cs/en.properties`).
 * Everything else that reaches the interface — `ApiError`'s "API error 503:
 * Service Unavailable" fallback, a network failure, a message the frontend
 * wrote itself — is English, because code and its messages are English here.
 */
export function localizedErrorMessage(err: unknown): string | null {
	if (!(err instanceof ApiError)) return null;
	const detail = err.problem?.detail;
	return typeof detail === 'string' && detail.trim().length > 0 ? err.message : null;
}

/**
 * For the places that show an error as a diagnosis rather than as news — the
 * session line in About and the update failure dialog — where the technical
 * text is the point and "unexpected error" would hide it: the localized text
 * when there is one, else the error's own text marked as the English it is,
 * for the element that shows it to carry as `lang`. The boot failure screen
 * left this for a sentence per cause, its English kept behind a disclosure
 * (components/boot/bootFailureText.ts).
 */
export function diagnosticErrorText(err: unknown): { text: string; lang: 'en' | undefined } {
	const localized = localizedErrorMessage(err);
	return localized !== null
		? { text: localized, lang: undefined }
		: { text: technicalMessage(err), lang: 'en' };
}

/** Each error object goes to the log once, however often its message is shown. */
const reportedErrors = new WeakSet<object>();

/**
 * A human-readable message for the UI, always in the interface's language.
 *
 * English text inside a Czech interface was read with the Czech voice, and
 * none of the forty-odd places that show this message could mark it as
 * English (WCAG 3.1.2). So an error the backend did not localize is not shown
 * as written: an `ApiError` keeps its status code, which says something on its
 * own, and anything else becomes "unexpected error", its own text sent to the
 * backend log through `reportClientError` so it is not lost.
 */
export function toErrorMessage(err: unknown): string {
	const localized = localizedErrorMessage(err);
	if (localized !== null) return localized;

	const translate = get(_);
	if (err instanceof ApiError) {
		return translate('common.errorHttpStatus', { values: { status: err.status } });
	}

	if (typeof err !== 'object' || err === null || !reportedErrors.has(err)) {
		if (typeof err === 'object' && err !== null) reportedErrors.add(err);
		void reportClientError({
			kind: 'manual',
			error: err,
			context: { source: 'toErrorMessage' }
		});
	}
	return translate('common.errorUnexpected');
}

/**
 * The errors whose text sends the user to Settings, Accounts to sign in again:
 * an account the backend has stopped connecting for until then, and the
 * provider refusing IMAP access on the attempt that sets that state.
 */
const REAUTH_ERROR_CODES = new Set([
	'MAIL_ACCOUNT_REQUIRES_REAUTH',
	'MAIL_OAUTH2_IMAP_ACCESS_DENIED'
]);

/** A link to the account list, where an account needing a new sign-in has its button. */
export function reauthRemedy(): ToastAction {
	return { label: get(_)('accounts.goToAccounts'), href: resolve('/settings/accounts') };
}

/**
 * A link to the place an error's own text tells the user to go, for showing
 * beside that text, or null when it names none.
 *
 * The sign-in-again message says to open Settings, Accounts and press the
 * button there, and that was all it did: the user had to find the way
 * through the panes themselves, which for a screen reader user is a walk
 * through the rail, the settings pane and its list.
 */
export function errorRemedy(err: unknown): ToastAction | null {
	if (!(err instanceof ApiError)) return null;
	const code = err.problem?.errorCode;
	return typeof code === 'string' && REAUTH_ERROR_CODES.has(code) ? reauthRemedy() : null;
}

/**
 * The errors that say something the user is told once and has to act on: messages
 * they moved out of a folder are still in it, and the next delete of the folder
 * takes them along.
 */
const STAYING_ERROR_CODES = new Set(['FOLDER_HOLDS_REFUSED_MOVES']);

/**
 * An error as a toast, carrying the link {@link errorRemedy} finds for it. It
 * stays until it is closed when it has one, or when it will not be said again.
 */
export function pushErrorToast(err: unknown): number {
	const action = errorRemedy(err);
	if (action) return pushToast(toErrorMessage(err), { tone: 'error', action });
	const code = err instanceof ApiError ? err.problem?.errorCode : undefined;
	const stays = typeof code === 'string' && STAYING_ERROR_CODES.has(code);
	return pushToast(toErrorMessage(err), stays ? { tone: 'error', ttl: 0 } : { tone: 'error' });
}

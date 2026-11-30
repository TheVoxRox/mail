/**
 * Pure account-form validation — extracted from `AccountForm.svelte`. Returns
 * i18n keys, not translated text, so the logic is not tied to the Svelte
 * store from `#lib/i18n/index.js` and can be unit-tested.
 *
 * Every field the user can get wrong is checked here, before anything goes to
 * the backend. The backend checks the same fields, but its answer is one line
 * of messages that name no field, with no field marked invalid and focus left
 * on the button (WCAG 3.3.1).
 */
import { isValidEmailAddress } from '#lib/compose/addresses.js';

export type CustomFieldKey = 'imapHost' | 'imapPort' | 'smtpHost' | 'smtpPort';

/** Every field the form can mark invalid, custom server fields included. */
export type AccountFieldKey =
	| 'email'
	| 'displayName'
	| 'accountName'
	| 'provider'
	| CustomFieldKey
	| 'username'
	| 'password'
	| 'signature';

export interface CustomServerInput {
	imapHost: string;
	imapPort: number | null;
	smtpHost: string;
	smtpPort: number | null;
}

export interface AccountFieldError {
	field: AccountFieldKey;
	/** Key for `$_()` — the component still has to translate it. */
	messageKey: string;
}

export interface AccountFormInput extends CustomServerInput {
	/** Saving checks every field; a connection test what it sends, so not the account name. */
	purpose: 'save' | 'test';
	/** The wizard's compact form shows the password and nothing else to fill in. */
	compact: boolean;
	/**
	 * What the password field is for: a new account's password, the replacement
	 * for a stored one (an edit after "Change password"), or nothing — an edit
	 * that did not open the field keeps the stored password, so there is nothing
	 * to check.
	 */
	passwordField: 'new' | 'change' | 'stored';
	serverMode: 'provider' | 'custom';
	providerId: number | null;
	email: string;
	displayName: string;
	accountName: string;
	username: string;
	password: string;
	signature: string;
}

/*
 * The backend's `@Size` limits, checked here like everything else rather than
 * enforced with maxlength: that stopped typing and cut a pasted value short
 * without a word. A limit this generous is not stated in advance; only the
 * message says it, if a value ever gets there.
 */
const MAX_HOST_LENGTH = 255;
const MAX_NAME_LENGTH = 100;
const MAX_USERNAME_LENGTH = 255;
const MAX_SIGNATURE_LENGTH = 10000;
const MIN_PORT = 1;
const MAX_PORT = 65535;

function invalidPort(port: number | null): boolean {
	return port == null || !Number.isInteger(port) || port < MIN_PORT || port > MAX_PORT;
}

function hostError(host: string, requiredKey: string): string | null {
	if (!host.trim()) return requiredKey;
	if (host.length > MAX_HOST_LENGTH) return 'accounts.form.errorHostTooLong';
	return null;
}

/** One error per custom server field at most, in the order the fields appear. */
export function validateCustomServer(input: CustomServerInput): AccountFieldError[] {
	const checks: [CustomFieldKey, string | null][] = [
		['imapHost', hostError(input.imapHost, 'accounts.form.errorImapHostRequired')],
		['imapPort', invalidPort(input.imapPort) ? 'accounts.form.errorPortRange' : null],
		['smtpHost', hostError(input.smtpHost, 'accounts.form.errorSmtpHostRequired')],
		['smtpPort', invalidPort(input.smtpPort) ? 'accounts.form.errorPortRange' : null]
	];
	return checks.flatMap(([field, messageKey]) => (messageKey ? [{ field, messageKey }] : []));
}

/**
 * Every error the form can tell the user about now, at most one per field, in
 * the order the fields appear, so the first is the one to focus. The compact
 * form leaves out what it does not show: the wizard has already checked the
 * address and the provider comes with the detected preset.
 */
export function validateAccountForm(input: AccountFormInput): AccountFieldError[] {
	const errors: AccountFieldError[] = [];
	const add = (field: AccountFieldKey, messageKey: string) => errors.push({ field, messageKey });

	if (!input.compact) {
		if (!input.email.trim()) add('email', 'accounts.form.errorEmailRequired');
		else if (!isValidEmailAddress(input.email)) add('email', 'accounts.form.errorEmailInvalid');
		if (input.purpose === 'save') {
			if (input.displayName.length > MAX_NAME_LENGTH) {
				add('displayName', 'accounts.form.errorDisplayNameTooLong');
			}
			if (!input.accountName.trim()) {
				add('accountName', 'accounts.form.errorAccountNameRequired');
			} else if (input.accountName.length > MAX_NAME_LENGTH) {
				add('accountName', 'accounts.form.errorAccountNameTooLong');
			}
		}
	}
	if (input.serverMode === 'provider') {
		if (input.providerId == null) add('provider', 'accounts.form.errorSelectProvider');
	} else {
		errors.push(...validateCustomServer(input));
	}
	if (!input.compact && !input.username.trim()) {
		add('username', 'accounts.form.errorUsernameRequired');
	} else if (!input.compact && input.username.length > MAX_USERNAME_LENGTH) {
		add('username', 'accounts.form.errorUsernameTooLong');
	}
	if (input.passwordField !== 'stored' && !input.password) {
		add(
			'password',
			input.purpose === 'test' && input.passwordField === 'new'
				? 'accounts.form.errorPasswordRequiredForTest'
				: 'accounts.form.errorPasswordRequired'
		);
	}
	if (input.purpose === 'save' && input.signature.length > MAX_SIGNATURE_LENGTH) {
		add('signature', 'accounts.form.errorSignatureTooLong');
	}
	return errors;
}

/** The id of the control each field key marks, for focus and for its error. */
export const FIELD_INPUT_IDS: Record<AccountFieldKey, string> = {
	email: 'acc-email',
	displayName: 'acc-displayName',
	accountName: 'acc-accountName',
	provider: 'acc-provider',
	imapHost: 'acc-imap-host',
	imapPort: 'acc-imap-port',
	smtpHost: 'acc-smtp-host',
	smtpPort: 'acc-smtp-port',
	username: 'acc-username',
	password: 'acc-password',
	signature: 'acc-signature'
};

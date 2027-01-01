<script lang="ts">
	import { listProviders } from '#lib/api/providers.js';
	import { testAccountConnection } from '#lib/api/accounts.js';
	import {
		passwordForPreset,
		presetForProvider,
		type ProviderPreset
	} from '#lib/accounts/providerPresets.js';
	import { createProviderResolver, type ProviderResolver } from '#lib/accounts/providerResolver.js';
	import { shouldVerifyOnSave } from '#lib/accounts/verifyOnSave.js';
	import { stripAccountText } from '#lib/accounts/accountText.js';
	import { strip } from '#lib/storedText.js';
	import {
		FIELD_INPUT_IDS,
		validateAccountForm,
		type AccountFieldError,
		type AccountFieldKey
	} from '#lib/accounts/accountFormValidation.js';
	import CustomServerFields from '#lib/components/account-form/CustomServerFields.svelte';
	import { badgeVariants } from '#lib/components/ui/badge/index.js';
	import { Button } from '#lib/components/ui/button/index.js';
	import { Field, RequiredFieldsNote } from '#lib/components/ui/field/index.js';
	import { focusRingWithin } from '#lib/components/ui/focus-ring/index.js';
	import { Input } from '#lib/components/ui/input/index.js';
	import { Textarea } from '#lib/components/ui/textarea/index.js';
	import ProviderLogo from '#lib/components/ProviderLogo.svelte';
	import { Select } from '#lib/components/ui/select/index.js';
	import { Surface } from '#lib/components/ui/surface/index.js';
	import {
		nativeChoiceClass,
		nativeChoiceControlClass
	} from '#lib/components/ui/native-control/index.js';
	import { ApiError } from '#lib/api/client.js';
	import { toErrorMessage } from '#lib/api/errors.js';
	import { _ } from '#lib/i18n/index.js';
	import { announcePolite } from '#lib/stores/toasts.js';
	import { cn } from '#lib/utils.js';
	import type {
		AccountCreateRequest,
		AccountConnectionTestRequest,
		AccountResponse,
		AccountUpdateRequest,
		MailProviderResponse,
		MailServerSettings
	} from '#lib/types.js';
	import { onDestroy, onMount, tick } from 'svelte';

	type Mode = 'create' | 'edit';
	type ServerMode = 'provider' | 'custom';

	interface Props {
		mode: Mode;
		initial?: AccountResponse | null;
		/**
		 * Wizard preset drives the preselected provider and any app-password
		 * warning. A concrete preset also hides the provider dropdown until
		 * the user expands the advanced section.
		 */
		preset?: ProviderPreset | null;
		/** E-mail from the previous wizard step (prefills the field). Used when `mode='create'`. */
		prefillEmail?: string;
		/**
		 * Optional override of the default server mode; without it the mode
		 * is derived from the edited account or wizard presets.
		 */
		initialServerMode?: ServerMode;
		/**
		 * Compact mode for the wizard: hides accountName/displayName/
		 * server-mode/server-fields/username and leaves just email +
		 * password + (optionally) the "Advanced settings" link.
		 */
		compact?: boolean;
		/** When in compact mode and the parent wants to offer switching to full mode. */
		onSwitchToAdvanced?: () => void;
		/**
		 * Create-mode only: invoked when the user picks an OAuth-capable provider
		 * in the form and chooses to sign in instead of entering a password. The
		 * parent wizard then switches to its dedicated OAuth step. Without this
		 * callback the OAuth prompt is hidden (e.g. the edit page).
		 */
		onUseOAuth?: (preset: ProviderPreset, email: string) => void;
		onSubmit: (payload: AccountCreateRequest | AccountUpdateRequest) => Promise<void>;
		submitLabel?: string;
	}

	let {
		mode,
		initial = null,
		preset = null,
		prefillEmail = '',
		initialServerMode,
		compact = false,
		onSwitchToAdvanced,
		onUseOAuth,
		onSubmit,
		submitLabel
	}: Props = $props();

	function deriveInitialServerMode(): ServerMode {
		if (initialServerMode) return initialServerMode;
		if (mode === 'edit' && initial && initial.providerId == null) return 'custom';
		if (mode === 'create' && preset != null && preset.backendName == null) return 'custom';
		return 'provider';
	}

	/**
	 * Default value of the "account name" field, derived from the e-mail domain:
	 * the label between "@" and the first dot, with the first letter capitalised.
	 * E.g. info@post.cz → "Post", jan@seznam.cz → "Seznam". Returns "" until a
	 * domain is present (e.g. while the user is still typing the address).
	 */
	function defaultAccountName(value: string): string {
		const trimmed = value.trim();
		const at = trimmed.indexOf('@');
		if (at === -1) return '';
		const label = trimmed.slice(at + 1).split('.')[0];
		if (!label) return '';
		return label.charAt(0).toUpperCase() + label.slice(1);
	}

	let providers = $state<MailProviderResponse[]>([]);
	let serverMode = $state<ServerMode>(deriveInitialServerMode());
	/* svelte-ignore state_referenced_locally */
	let accountName = $state(initial?.accountName ?? defaultAccountName(prefillEmail));
	/* svelte-ignore state_referenced_locally */
	let accountNameTouched = $state(mode === 'edit');
	/* svelte-ignore state_referenced_locally */
	let email = $state(initial?.email ?? prefillEmail);
	let emailInputEl = $state<HTMLInputElement | null>(null);
	let passwordInputEl = $state<HTMLInputElement | null>(null);
	/* svelte-ignore state_referenced_locally */
	let displayName = $state(initial?.displayName ?? '');
	/* svelte-ignore state_referenced_locally */
	let signature = $state(initial?.signature ?? '');
	/* svelte-ignore state_referenced_locally */
	let signatureAutoInsert = $state(initial?.signatureAutoInsert ?? true);
	/* svelte-ignore state_referenced_locally */
	let providerId = $state<number | null>(initial?.providerId ?? null);
	/* svelte-ignore state_referenced_locally */
	let username = $state(initial?.username ?? prefillEmail);
	let password = $state('');
	/* svelte-ignore state_referenced_locally */
	let active = $state(initial?.active ?? true);

	/* svelte-ignore state_referenced_locally */
	let imapHost = $state(initial?.imapHost ?? '');
	/* svelte-ignore state_referenced_locally */
	let imapPort = $state<number | null>(initial?.imapPort ?? 993);
	/* svelte-ignore state_referenced_locally */
	let imapUseSsl = $state(initial?.imapUseSsl ?? true);
	/* svelte-ignore state_referenced_locally */
	let smtpHost = $state(initial?.smtpHost ?? '');
	/* svelte-ignore state_referenced_locally */
	let smtpPort = $state<number | null>(initial?.smtpPort ?? 465);
	/* svelte-ignore state_referenced_locally */
	let smtpUseSsl = $state(initial?.smtpUseSsl ?? true);

	let busy = $state(false);
	let testingConnection = $state(false);
	let verifyingCredentials = $state(false);
	let errorMessage = $state('');
	let fieldErrors = $state<Partial<Record<AccountFieldKey, string>>>({});
	/** The one field whose error is announced as it appears (see showFieldErrors). */
	let announcedField = $state<AccountFieldKey | null>(null);
	let connectionTestMessage = $state('');
	let providerResolvedFromEmail = $state(false);
	/** The address is valid and the catalogue has no provider for its domain. */
	let providerUnmatched = $state(false);
	let showAdvancedProvider = $state(false);

	/*
	 * An edit offers "Change password" where a new account shows the field. The
	 * field used to be there on an edit too, empty, with a note under it saying
	 * that empty keeps the stored password: an account that has a password read
	 * as one missing it until the note was reached, and the note was an
	 * instruction for leaving the field alone. Opening the field makes it
	 * required; "Keep the stored password" closes it and drops what was typed.
	 */
	let changingPassword = $state(false);
	let passwordField = $derived<'new' | 'change' | 'stored'>(
		mode === 'create' ? 'new' : changingPassword ? 'change' : 'stored'
	);
	const PASSWORD_CHANGE_ID = 'acc-password-change';

	/*
	 * An account a provider sign-in owns has no credentials to edit here: the
	 * backend refuses a password (validation.account.oauth2CredentialsReadOnly),
	 * and the username is the address the provider vouched for, written again by
	 * every sign-in. Both fields were offered anyway, the password with a note
	 * about keeping one it never had. Neither is shown now, and nothing stands in
	 * their place: the E-mail field above already gives the address, and a
	 * sentence that named the sign-in (#863) said only that, plus a "not changed
	 * here" that implied somewhere else. The form still sends the stored username
	 * back unchanged.
	 */
	let isOAuthAccount = $derived(mode === 'edit' && initial?.authType === 'OAUTH2');

	function clearFieldErrors(): void {
		fieldErrors = {};
		announcedField = null;
	}

	function focusFieldById(id: string): void {
		void tick().then(() => {
			const el = document.getElementById(id);
			if (el && 'focus' in el && typeof (el as HTMLElement).focus === 'function') {
				(el as HTMLElement).focus();
			}
		});
	}

	let selectedProvider = $derived(
		providerId == null ? null : (providers.find((p) => p.id === providerId) ?? null)
	);

	const PROVIDER_SERVERS_ID = 'acc-provider-servers';

	/** The selected provider's servers first, then whatever Field links (the error). */
	function providerDescribedBy(fieldIds: string | undefined): string | undefined {
		const ids = [selectedProvider ? PROVIDER_SERVERS_ID : undefined, fieldIds].filter(Boolean);
		return ids.length > 0 ? ids.join(' ') : undefined;
	}

	/*
	 * The selected provider's preset, and the wizard's until there is one (the
	 * list is still loading). The wizard's used to win whenever it named a
	 * provider, so picking another from the list kept the first one's password
	 * description and sign-in offer: a form opened for Seznam and switched to
	 * Microsoft asked for a password Microsoft refuses, and offered no sign-in.
	 */
	let activePreset = $derived(presetForProvider(selectedProvider) ?? preset);
	/**
	 * An OAuth-capable provider was selected in create mode: offer sign-in
	 * (handled by the parent wizard's OAuth step) instead of forcing an IMAP
	 * password. Null when OAuth is not applicable or the parent opted out.
	 */
	let oauthCtaPreset = $derived(
		mode === 'create' &&
			serverMode === 'provider' &&
			onUseOAuth != null &&
			activePreset?.flow === 'oauth' &&
			activePreset.oauth2RegistrationId != null
			? activePreset
			: null
	);
	/*
	 * A provider that takes no password at all (Microsoft, see imapPassword)
	 * leaves the sign-in as the form's only way on. The username and password
	 * fields go, and so do Create and Test connection: both log in with the
	 * password, which the server refuses every time. What is left to tab to
	 * after the provider is the sign-in, its note read as its description.
	 */
	let signInOnly = $derived(oauthCtaPreset?.imapPassword === 'none');

	/*
	 * Whether the form shows a field marked required, and so needs the note
	 * that explains the mark (#1054). The full form always does (the account
	 * name at least); the compact one only when it asks for a password.
	 */
	const requiredFieldShown = $derived(
		!compact || (!isOAuthAccount && !signInOnly && passwordField !== 'stored')
	);
	const OAUTH_SIGN_IN_ID = 'acc-oauth-sign-in';
	let oauthNote = $derived.by(() => {
		if (!oauthCtaPreset) return null;
		const provider = $_(`accounts.wizard.presets.${oauthCtaPreset.key}`);
		return $_(signInOnly ? 'accounts.form.oauthRequired' : 'accounts.form.oauthAvailable', {
			values: { provider }
		});
	});
	/*
	 * The offer appears when a provider is picked or detected, and for
	 * Microsoft it takes the password fields and the buttons with it, out of
	 * sight of focus on the provider select. It is said through the persistent
	 * live region. The note used to be a role="status" inserted with its text
	 * already in it, which a screen reader does not reliably announce. Only a
	 * change is said: an offer the form opens with is met by tabbing to it.
	 */
	let offeredOauth: string | null | undefined;
	$effect(() => {
		const offered = oauthCtaPreset?.key ?? null;
		if (offeredOauth !== undefined && offered !== offeredOauth && oauthNote) {
			announcePolite(oauthNote);
		}
		offeredOauth = offered;
	});
	/*
	 * The provider whose password field needs a word on what to type: an app
	 * password always for Google over IMAP, one only with two-factor
	 * authentication on Seznam. Microsoft takes no password at all, so there is
	 * no app password to point to either. The word is the password field's
	 * description, heard on entering the field and shown only while there is a
	 * field. It used to be a box of its own above the field, linked to nothing:
	 * tabbing met only its "Open guide" link, and on an edit it spoke of a field
	 * "Change password" had not opened.
	 *
	 * An edit of a Google account no longer has to be left out: one that signs
	 * in through the provider shows no password field at all, so the field an
	 * edit opens belongs to an IMAP account, which takes an app password.
	 */
	let appPasswordPreset = $derived(
		activePreset != null &&
			(activePreset.imapPassword === 'app' || activePreset.imapPassword === 'appWithTwoFactor') &&
			serverMode === 'provider'
			? activePreset
			: null
	);
	/*
	 * Where the app password is only for accounts with two-factor
	 * authentication, the description leads with the case that needs nothing and
	 * is not a warning: it used to tell every Seznam user their account password
	 * would not work, and for most of them it does.
	 */
	let appPasswordHint = $derived.by(() => {
		if (!appPasswordPreset) return null;
		const provider = $_(`accounts.wizard.presets.${appPasswordPreset.key}`);
		const twoFactorOnly = appPasswordPreset.imapPassword === 'appWithTwoFactor';
		return {
			text: $_(
				twoFactorOnly
					? 'accounts.form.appPasswordTwoFactorNote'
					: 'accounts.form.appPasswordWarning',
				{ values: { provider } }
			),
			warning: !twoFactorOnly,
			helpUrl: appPasswordPreset.appPasswordHelpUrl ?? null,
			helpLabel: $_('accounts.form.appPasswordHelp', { values: { provider } })
		};
	});
	/*
	 * The password as it is checked and sent: Google's app password without the
	 * spaces it is shown with (see passwordForPreset). The field keeps what was
	 * typed, so nothing changes under the user's cursor. Keyed on the provider
	 * the request names, not on activePreset, which falls back to the wizard's
	 * preset and does not look at the server mode: a form opened for Gmail and
	 * switched to custom servers sends the password as typed.
	 */
	let sentPassword = $derived(
		passwordForPreset(
			serverMode === 'provider' ? presetForProvider(selectedProvider) : null,
			password
		)
	);
	let providerDropdownHidden = $derived(
		preset != null && preset.backendName != null && !showAdvancedProvider
	);
	let isCustomAccount = $derived(initial?.providerId == null && initial?.providerName != null);

	onMount(async () => {
		if (mode === 'create') {
			await tick();
			if (compact) {
				passwordInputEl?.focus();
			} else {
				emailInputEl?.focus();
			}
		}
		try {
			providers = await listProviders();
			if (preset?.backendName != null && providerId == null) {
				// Pair the wizard preset to a concrete provider by the stable OAuth
				// registration id; password-only presets fall back to the name.
				const regId = preset.oauth2RegistrationId?.toLowerCase();
				const target = preset.backendName.toLowerCase();
				const match = providers.find((p) =>
					regId
						? p.oauth2RegistrationId?.toLowerCase() === regId
						: p.name.trim().toLowerCase() === target
				);
				if (match) providerId = match.id;
			}
		} catch (err) {
			errorMessage = toErrorMessage(err);
		}
	});

	/*
	 * What auto-detection found is said once, through the persistent live region,
	 * and only when it changes. The chip used to carry role="status" itself, and
	 * a live region inserted already holding its text is not reliably announced;
	 * a domain that stays unknown while the user fixes a typo in it must not
	 * repeat the sentence either. The chip and the note stay on screen, so the
	 * outcome can still be read in browse mode.
	 *
	 * There is no "looking up" state to show. The lookup is the sidecar matching
	 * the domain against its own catalogue, over in milliseconds; as the field's
	 * hint it only flickered, and a screen reader could never catch it.
	 */
	let announcedOutcome: string | null = null;
	function announceOutcome(outcome: string, message: string): void {
		if (announcedOutcome === outcome) return;
		announcedOutcome = outcome;
		announcePolite(message);
	}

	const resolver: ProviderResolver = createProviderResolver({
		onResolved: (provider) => {
			providerId = provider.id;
			providerResolvedFromEmail = true;
			providerUnmatched = false;
			if (!username) username = strip(email);
			announceOutcome(
				`provider:${provider.id}`,
				$_('accounts.form.providerDetected', { values: { name: provider.name } })
			);
		},
		onCleared: () => {
			providerId = null;
			providerResolvedFromEmail = false;
			providerUnmatched = false;
			announcedOutcome = null;
		},
		onFailed: (error) => {
			// Only a 404 says the domain is unknown; a failed request says nothing about it.
			if (!(error instanceof ApiError && error.status === 404)) return;
			providerUnmatched = true;
			announceOutcome('unmatched', $_('accounts.form.providerNotDetected'));
		}
	});

	function scheduleResolve() {
		if (mode !== 'create') return;
		if (!accountNameTouched) {
			accountName = defaultAccountName(email);
		}
		if (serverMode !== 'provider') return;
		if (preset != null && preset.backendName != null) return;
		// User picked a provider manually — don't override until we explicitly reset.
		if (providerId != null && !providerResolvedFromEmail) return;
		resolver.schedule(email);
	}

	function handleProviderChange() {
		providerResolvedFromEmail = false;
		providerUnmatched = false;
		announcedOutcome = null;
		resolver.reset();
	}

	/*
	 * The sign-in step is for the address typed here, so the address is checked
	 * first, as Create checks it. For Microsoft the sign-in is the only action
	 * left, and an empty field used to reach a step headed "Sign in to" with no
	 * address after it.
	 */
	function handleUseOAuth() {
		if (!oauthCtaPreset) return;
		errorMessage = '';
		clearFieldErrors();
		const emailErrors = formErrors('test').filter((error) => error.field === 'email');
		if (emailErrors.length > 0) {
			showFieldErrors(emailErrors);
			return;
		}
		onUseOAuth?.(oauthCtaPreset, strip(email));
	}

	function startPasswordChange(): void {
		changingPassword = true;
		focusFieldById(FIELD_INPUT_IDS.password);
	}

	function keepStoredPassword(): void {
		changingPassword = false;
		password = '';
		fieldErrors = { ...fieldErrors, password: undefined };
		if (announcedField === 'password') announcedField = null;
		focusFieldById(PASSWORD_CHANGE_ID);
	}

	function switchServerMode(next: ServerMode) {
		if (next === serverMode) return;
		errorMessage = '';
		resolver.cancel();
		providerUnmatched = false;
		announcedOutcome = null;
		if (next === 'custom') {
			// Switching to custom keeps manual input; empty fields are filled from the current provider.
			if (selectedProvider) {
				if (!imapHost) imapHost = selectedProvider.imapHost;
				imapPort = selectedProvider.imapPort;
				if (!smtpHost) smtpHost = selectedProvider.smtpHost;
				smtpPort = selectedProvider.smtpPort;
			}
		} else {
			// Provider mode re-enables auto-resolve from the e-mail.
			providerResolvedFromEmail = false;
		}
		serverMode = next;
	}

	function handleAccountNameInput() {
		accountNameTouched = true;
	}

	onDestroy(() => {
		resolver.cancel();
	});

	function formErrors(purpose: 'save' | 'test'): AccountFieldError[] {
		return validateAccountForm({
			purpose,
			compact,
			passwordField,
			serverMode,
			providerId,
			email,
			displayName,
			accountName,
			username,
			password: sentPassword,
			signature,
			imapHost,
			imapPort,
			smtpHost,
			smtpPort
		});
	}

	/**
	 * Marks every invalid field and moves focus to the first. An error whose
	 * field this form does not show goes to the message above the buttons
	 * instead: the compact wizard form has no provider select, and a provider
	 * list that has not loaded yet still has to be told.
	 *
	 * Only the first error is announced (`announcedField`). It is the one focus
	 * goes to, and the announcement is what speaks it when focus is already
	 * there (Enter in that field); the rest are read with their fields.
	 */
	function showFieldErrors(errors: AccountFieldError[]): void {
		const shown = errors.filter((error) => document.getElementById(FIELD_INPUT_IDS[error.field]));
		const unshown = errors.filter((error) => !shown.includes(error));
		fieldErrors = Object.fromEntries(shown.map((error) => [error.field, $_(error.messageKey)]));
		announcedField = shown[0]?.field ?? null;
		errorMessage = unshown.map((error) => $_(error.messageKey)).join(' ');
		if (shown.length > 0) focusFieldById(FIELD_INPUT_IDS[shown[0].field]);
	}

	/** The id of a field's error message, which the field's description points at. */
	const errorIdOf = (field: AccountFieldKey) => `${FIELD_INPUT_IDS[field]}-error`;

	function buildServerPayload(): {
		providerId?: number | null;
		imap?: MailServerSettings;
		smtp?: MailServerSettings;
	} {
		if (serverMode === 'provider') {
			return { providerId: providerId ?? undefined };
		}
		return {
			imap: { host: strip(imapHost), port: imapPort as number, useSsl: imapUseSsl },
			smtp: { host: strip(smtpHost), port: smtpPort as number, useSsl: smtpUseSsl }
		};
	}

	/*
	 * Drops the whitespace around the free-text fields in place, before anything
	 * is validated, verified or sent, so the save, the credential check and the
	 * connection test all see one value and the user sees the one that is stored.
	 * A pasted address with a trailing space passed the form's own check (which
	 * trims) and was then refused by the server's. The password is left as typed:
	 * a space in it is part of it.
	 */
	function stripTextFields(): void {
		const stripped = stripAccountText({
			accountName,
			email,
			displayName,
			username,
			signature,
			imapHost,
			smtpHost
		});
		accountName = stripped.accountName;
		email = stripped.email;
		displayName = stripped.displayName;
		username = stripped.username;
		signature = stripped.signature;
		imapHost = stripped.imapHost;
		smtpHost = stripped.smtpHost;
	}

	async function handleSubmit(event: SubmitEvent) {
		event.preventDefault();
		if (busy || testingConnection) return;
		errorMessage = '';
		connectionTestMessage = '';
		clearFieldErrors();
		stripTextFields();

		const errors = formErrors('save');
		if (errors.length > 0) {
			showFieldErrors(errors);
			return;
		}

		busy = true;
		try {
			const server = buildServerPayload();
			if (mode === 'create') {
				await verifyCredentials(server, null);
				const payload: AccountCreateRequest = {
					accountName,
					email,
					displayName: displayName || null,
					username,
					password: sentPassword,
					...server
				};
				await onSubmit(payload);
			} else {
				if (
					shouldVerifyOnSave(initial, {
						active,
						password: sentPassword,
						email,
						username,
						serverMode,
						providerId,
						imapHost,
						imapPort,
						imapUseSsl,
						smtpHost,
						smtpPort,
						smtpUseSsl
					})
				) {
					await verifyCredentials(server, initial?.id ?? null);
				}
				const payload: AccountUpdateRequest = {
					accountName,
					email,
					displayName: displayName || null,
					signature: signature || null,
					signatureAutoInsert,
					username,
					password: sentPassword || null,
					active,
					...server
				};
				await onSubmit(payload);
			}
		} catch (err) {
			errorMessage = toErrorMessage(err);
			focusFieldForError(err);
		} finally {
			busy = false;
		}
	}

	/**
	 * Live IMAP + SMTP login, run before the change is stored. Until this
	 * existed, a wrong password produced a green "account added" toast and an
	 * "Active" badge in Settings; the first sign of trouble was the mail view
	 * failing minutes later, once the background sync had tried the same
	 * credentials. Throws on failure — the caller renders the (already
	 * localized) message and nothing is written.
	 *
	 * An edit passes the account id and may leave the password empty; the
	 * backend then probes with the stored secret (`AccountConnectionTestService`
	 * #resolveCredentials), which is what verifies a changed host or username.
	 */
	async function verifyCredentials(
		server: ReturnType<typeof buildServerPayload>,
		accountId: number | null
	): Promise<void> {
		verifyingCredentials = true;
		try {
			await testAccountConnection({
				accountId,
				email,
				username,
				password: sentPassword || null,
				...server
			});
		} finally {
			verifyingCredentials = false;
		}
	}

	/**
	 * Sends focus where the fix is. A rejected login means the password (the
	 * error text alone leaves a keyboard or screen-reader user to hunt for the
	 * field); anything else — an unreachable host, a refused port — is about the
	 * server config, so focus stays put and the alert does the talking.
	 *
	 * When the stored password was the one rejected (an edit that changed the
	 * username or the server), the field is still closed, and focus goes to
	 * "Change password" rather than opening it: the fix may as well be the
	 * username, and an opened field would demand a password either way.
	 */
	function focusFieldForError(err: unknown): void {
		const code = err instanceof ApiError ? err.problem?.errorCode : undefined;
		if (code === 'MAIL_AUTHENTICATION_FAILED') {
			focusFieldById(passwordField === 'stored' ? PASSWORD_CHANGE_ID : FIELD_INPUT_IDS.password);
		}
	}

	async function handleTestConnection() {
		if (busy || testingConnection) return;
		errorMessage = '';
		connectionTestMessage = '';
		clearFieldErrors();
		stripTextFields();
		const errors = formErrors('test');
		if (errors.length > 0) {
			showFieldErrors(errors);
			return;
		}

		testingConnection = true;
		try {
			const payload: AccountConnectionTestRequest = {
				accountId: mode === 'edit' ? initial?.id : null,
				email,
				username,
				password: sentPassword || null,
				...buildServerPayload()
			};
			const result = await testAccountConnection(payload);
			connectionTestMessage = result.message || $_('accounts.form.testConnectionSuccess');
		} catch (err) {
			errorMessage = toErrorMessage(err);
			focusFieldForError(err);
		} finally {
			testingConnection = false;
		}
	}

	const segmentedClasses = (selected: boolean) =>
		cn(
			'flex-1 cursor-pointer rounded-md border px-3 py-1.5 text-center text-sm transition-colors',
			focusRingWithin,
			selected
				? 'border-primary bg-primary/10 text-primary'
				: 'border-border bg-background text-muted-foreground hover:text-foreground hover:bg-muted/40'
		);
	const hiddenRadioClass = 'size-px appearance-none align-middle opacity-0';
	const checkboxCardClass =
		'block rounded-md border border-border bg-background/70 p-3 text-sm transition-colors hover:bg-muted/60';
</script>

<form
	novalidate
	onsubmit={handleSubmit}
	class="max-w-2xl space-y-4"
	aria-label={$_('accounts.form.label')}
>
	{#if requiredFieldShown}
		<RequiredFieldsNote />
	{/if}
	{#if !compact}
		<Field
			for="acc-email"
			required
			label={$_('accounts.form.email')}
			hint={$_('accounts.form.emailHint')}
			error={fieldErrors.email}
			errorId={errorIdOf('email')}
			announce={announcedField === 'email'}
		>
			{#snippet children(control)}
				<Input
					id="acc-email"
					type="email"
					autocomplete="email"
					bind:value={email}
					bind:ref={emailInputEl}
					oninput={scheduleResolve}
					{...control}
				/>
			{/snippet}
		</Field>
	{:else if email && selectedProvider}
		<!--
			A group, so the name holds: on a <div> with no role the browser drops an
			aria-label, as it did the custom-server badge's on a <p> (#680).
		-->
		<div
			class="flex flex-wrap items-center justify-between gap-2 rounded-md border border-border bg-muted/40 px-3 py-2 text-xs"
			role="group"
			aria-label={$_('accounts.form.providerDetailsLabel')}
		>
			<div class="flex min-w-0 items-center gap-2">
				<ProviderLogo keyName={activePreset?.key} size="sm" />
				<div class="min-w-0">
					<span class="text-muted-foreground">{$_('accounts.form.email')}:</span>
					<span class="ml-1 font-medium text-foreground">{email}</span>
				</div>
			</div>
			<span class="text-muted-foreground">
				{selectedProvider.name}, IMAP {selectedProvider.imapHost}:{selectedProvider.imapPort}
			</span>
		</div>
	{/if}

	{#if !compact && serverMode === 'provider' && providerResolvedFromEmail && selectedProvider}
		<p class={badgeVariants({ class: '-mt-2 gap-1.5' })}>
			<ProviderLogo keyName={activePreset?.key} size="sm" />
			{$_('accounts.form.providerDetected', { values: { name: selectedProvider.name } })}
		</p>
	{:else if !compact && serverMode === 'provider' && providerUnmatched}
		<p class="-mt-2 text-xs text-muted-foreground">
			{$_('accounts.form.providerNotDetected')}
		</p>
	{/if}

	{#if !compact}
		<Field
			for="acc-displayName"
			label={$_('accounts.form.displayName')}
			hint={$_('accounts.form.displayNameHint')}
			error={fieldErrors.displayName}
			errorId={errorIdOf('displayName')}
			announce={announcedField === 'displayName'}
		>
			{#snippet children(control)}
				<Input
					id="acc-displayName"
					type="text"
					autocomplete="name"
					bind:value={displayName}
					{...control}
				/>
			{/snippet}
		</Field>

		<Field
			for="acc-accountName"
			required
			label={$_('accounts.form.accountName')}
			hint={$_('accounts.form.accountNameHint')}
			error={fieldErrors.accountName}
			errorId={errorIdOf('accountName')}
			announce={announcedField === 'accountName'}
		>
			{#snippet children(control)}
				<Input
					id="acc-accountName"
					type="text"
					bind:value={accountName}
					oninput={handleAccountNameInput}
					{...control}
				/>
			{/snippet}
		</Field>
	{/if}

	{#if !compact}
		<fieldset class="space-y-1">
			<legend class="block text-sm font-medium text-foreground">
				{$_('accounts.form.serverModeLabel')}
			</legend>
			<!--
				Wraps: side by side, the two choices ran past the window at 320 CSS px
				and the large text size, and the fieldset will not shrink below them
				(WCAG 1.4.10).

				Each radio hides on the line of its text rather than over the button:
				an absolutely positioned box is a block, which NVDA reads as a line of
				its own before the text (see nativeChoiceClass). The label takes the
				click and draws the focus.
			-->
			<div class="flex flex-wrap gap-2">
				<label for="acc-serverMode-provider" class={segmentedClasses(serverMode === 'provider')}>
					<input
						id="acc-serverMode-provider"
						type="radio"
						name="server-mode"
						value="provider"
						checked={serverMode === 'provider'}
						class={hiddenRadioClass}
						onchange={() => switchServerMode('provider')}
					/>
					{$_('accounts.form.serverModeProvider')}
				</label>
				<label for="acc-serverMode-custom" class={segmentedClasses(serverMode === 'custom')}>
					<input
						id="acc-serverMode-custom"
						type="radio"
						name="server-mode"
						value="custom"
						checked={serverMode === 'custom'}
						class={hiddenRadioClass}
						onchange={() => switchServerMode('custom')}
					/>
					{$_('accounts.form.serverModeCustom')}
				</label>
			</div>
			{#if mode === 'edit' && isCustomAccount && serverMode === 'provider'}
				<p class="text-xs text-warning-foreground" role="note">
					{$_('accounts.form.serverModeSwitchToProviderWarning')}
				</p>
			{:else if mode === 'edit' && !isCustomAccount && serverMode === 'custom'}
				<p class="text-xs text-warning-foreground" role="note">
					{$_('accounts.form.serverModeSwitchToCustomWarning')}
				</p>
			{/if}
		</fieldset>

		{#if serverMode === 'provider'}
			{#if providerDropdownHidden && selectedProvider}
				<!-- A group for the name to hold, as above. -->
				<div
					class="flex flex-wrap items-center justify-between gap-2 rounded-md border border-border bg-muted/40 px-3 py-2 text-xs"
					role="group"
					aria-label={$_('accounts.form.providerDetailsLabel')}
				>
					<div class="flex min-w-0 items-center gap-2">
						<ProviderLogo keyName={activePreset?.key} size="sm" />
						<div class="min-w-0">
							<span class="font-medium text-foreground">{selectedProvider.name}</span>
							<span class="ml-2 text-muted-foreground">
								IMAP {selectedProvider.imapHost}:{selectedProvider.imapPort}, SMTP
								{selectedProvider.smtpHost}:{selectedProvider.smtpPort}
							</span>
						</div>
					</div>
					<Button
						type="button"
						variant="link"
						size="xs"
						onclick={() => (showAdvancedProvider = true)}
					>
						{$_('accounts.form.provider')}…
					</Button>
				</div>
			{:else}
				<Field
					for="acc-provider"
					required
					label={$_('accounts.form.provider')}
					error={fieldErrors.provider}
					errorId={errorIdOf('provider')}
					announce={announcedField === 'provider'}
				>
					{#snippet children(control)}
						<Select
							id="acc-provider"
							bind:value={providerId}
							width="full"
							onchange={handleProviderChange}
							{...control}
							aria-describedby={providerDescribedBy(control['aria-describedby'])}
						>
							<option value={null} disabled>{$_('accounts.form.providerPlaceholder')}</option>
							{#each providers as p (p.id)}
								<option value={p.id}>{p.name}</option>
							{/each}
						</Select>
						<!--
							The servers line describes the select and is hidden where it
							stands, as a Field hint is. Left in the tree it ran into the next
							field's label: Chromium drops the wrapping divs, so browse mode
							read "IMAP …, SMTP … Username" as one line.
						-->
						{#if selectedProvider}
							<div class="flex items-center gap-2 text-xs text-muted-foreground" aria-hidden="true">
								<ProviderLogo keyName={activePreset?.key} size="sm" />
								<span id={PROVIDER_SERVERS_ID}>
									IMAP {selectedProvider.imapHost}:{selectedProvider.imapPort}, SMTP
									{selectedProvider.smtpHost}:{selectedProvider.smtpPort}
								</span>
							</div>
						{/if}
					{/snippet}
				</Field>
			{/if}
			{#if oauthCtaPreset}
				<Surface variant="success" padding="sm">
					<!--
						The note is the button's hint, as "Change password" has one: read
						with the button rather than as a line of its own before it, which
						tabbing passed by. It is also announced as the offer appears (see
						offeredOauth).
					-->
					<Field for={OAUTH_SIGN_IN_ID} hint={oauthNote} hintClass="text-sm text-foreground">
						{#snippet children(control)}
							<!--
								Wraps, unlike a Button's usual single line: two cards deep, the
								label ran out of its card at 320 CSS px and the large text size
								(WCAG 1.4.10).
							-->
							<Button
								id={OAUTH_SIGN_IN_ID}
								type="button"
								variant="outline"
								size="sm"
								class="h-auto min-h-7 whitespace-normal text-left"
								onclick={handleUseOAuth}
								{...control}
							>
								{$_(`accounts.wizard.${oauthCtaPreset.key}.loginButton`)}
							</Button>
						{/snippet}
					</Field>
				</Surface>
			{/if}
		{:else}
			<CustomServerFields
				bind:imapHost
				bind:imapPort
				bind:imapUseSsl
				bind:smtpHost
				bind:smtpPort
				bind:smtpUseSsl
				{fieldErrors}
				{announcedField}
			/>
		{/if}
	{/if}

	{#if !compact && !isOAuthAccount && !signInOnly}
		<Field
			for="acc-username"
			required
			label={$_('accounts.form.username')}
			hint={$_('accounts.form.usernameHint')}
			error={fieldErrors.username}
			errorId={errorIdOf('username')}
			announce={announcedField === 'username'}
		>
			{#snippet children(control)}
				<Input
					id="acc-username"
					type="text"
					autocomplete="username"
					bind:value={username}
					{...control}
				/>
			{/snippet}
		</Field>
	{/if}

	{#if isOAuthAccount}
		<!-- No password to change: see isOAuthAccount. -->
	{:else if signInOnly}
		<!-- No password the provider would take: see signInOnly. -->
	{:else if passwordField === 'stored'}
		<!--
			No label of its own: the button says what it does, and the hint, which
			describes it, says what happens without it.
		-->
		<Field for={PASSWORD_CHANGE_ID} hint={$_('accounts.form.passwordStoredHint')}>
			{#snippet children(control)}
				<Button
					id={PASSWORD_CHANGE_ID}
					type="button"
					variant="outline"
					size="sm"
					onclick={startPasswordChange}
					{...control}
				>
					{$_('accounts.form.changePassword')}
				</Button>
			{/snippet}
		</Field>
	{:else}
		<div class="space-y-1">
			<Field
				for="acc-password"
				required
				label={$_('accounts.form.password')}
				hint={appPasswordHint?.text ?? null}
				hintClass={appPasswordHint?.warning ? 'text-warning-foreground' : undefined}
				error={fieldErrors.password}
				errorId={errorIdOf('password')}
				announce={announcedField === 'password'}
			>
				{#snippet children(control)}
					<!--
						The mail account's existing password, not a new one: WCAG 1.3.5 asks
						the field to say which, as the e-mail, name and username fields above
						do. That holds after "Change password" too: it replaces what the app
						stores with what the mail server already accepts.
					-->
					<Input
						id="acc-password"
						type="password"
						bind:value={password}
						bind:ref={passwordInputEl}
						autocomplete="current-password"
						{...control}
					/>
				{/snippet}
			</Field>
			{#if appPasswordHint?.helpUrl}
				<!--
					After the field, not inside its description: the description is hidden
					where it stands (it is read with the field), and a link in it would be
					a tab stop a screen reader cannot see. Its name says which guide, since
					a links list shows it without the sentence it used to end.
				-->
				<Button
					variant="link"
					size="sm"
					class="flex w-fit px-0"
					href={appPasswordHint.helpUrl}
					target="_blank"
					rel="noopener noreferrer"
				>
					{appPasswordHint.helpLabel}
					<span class="sr-only whitespace-pre">{` ${$_('common.opensInNewWindow')}`}</span>
				</Button>
			{/if}
			{#if passwordField === 'change'}
				<Button type="button" variant="link" size="sm" class="px-0" onclick={keepStoredPassword}>
					{$_('accounts.form.keepStoredPassword')}
				</Button>
			{/if}
		</div>
	{/if}

	{#if mode === 'edit'}
		<label for="acc-active" class={checkboxCardClass}>
			<span class={nativeChoiceClass}>
				<input
					id="acc-active"
					type="checkbox"
					bind:checked={active}
					class={nativeChoiceControlClass}
				/>
				<span class="text-foreground">{$_('accounts.form.activeCheckbox')}</span>
			</span>
		</label>
	{/if}

	{#if mode === 'edit' && !compact}
		<!--
			The signature is about the messages the account writes, not about
			reaching the server, so it stands apart from the account's settings: a
			rule above it and a group of its own, which the legend names. "Account is
			active" used to follow it and read as part of it.

			The text box is "Signature text" rather than "Signature" a second time:
			entering a group already called that, a screen reader said the one word
			twice and nothing else.
		-->
		<div class="border-t border-border pt-4">
			<fieldset class="space-y-4">
				<legend class="text-sm font-semibold text-foreground">
					{$_('accounts.form.signature')}
				</legend>
				<Field
					for="acc-signature"
					label={$_('accounts.form.signatureText')}
					hint={$_('accounts.form.signatureHint')}
					error={fieldErrors.signature}
					errorId={errorIdOf('signature')}
					announce={announcedField === 'signature'}
				>
					{#snippet children(control)}
						<Textarea
							id="acc-signature"
							bind:value={signature}
							rows={4}
							readonly={busy}
							placeholder={$_('accounts.form.signaturePlaceholder')}
							{...control}
						/>
					{/snippet}
				</Field>

				<label for="acc-signatureAutoInsert" class={checkboxCardClass}>
					<span class={nativeChoiceClass}>
						<input
							id="acc-signatureAutoInsert"
							type="checkbox"
							bind:checked={signatureAutoInsert}
							class={nativeChoiceControlClass}
						/>
						<span class="text-foreground">{$_('accounts.form.signatureAutoInsert')}</span>
					</span>
				</label>
			</fieldset>
		</div>
	{/if}

	{#if errorMessage}
		<Surface variant="danger" padding="sm">
			<p role="alert" class="text-sm">{errorMessage}</p>
		</Surface>
	{/if}

	{#if connectionTestMessage}
		<Surface variant="success" padding="sm" role="status">
			<p class="text-sm">{connectionTestMessage}</p>
		</Surface>
	{/if}

	<!--
		None of the three where the sign-in is the only way: see signInOnly. The
		compact form never gets there, since it offers no other provider than
		the wizard's, and the wizard signs a Microsoft address in directly.
	-->
	{#if !signInOnly}
		<div class="flex flex-wrap items-center gap-2">
			<Button type="submit" size="sm" aria-disabled={busy || testingConnection}>
				{#if verifyingCredentials}
					{$_('accounts.form.verifyingCredentials')}
				{:else}
					{submitLabel ??
						(mode === 'create' ? $_('accounts.form.submitCreate') : $_('accounts.form.submitSave'))}
				{/if}
			</Button>
			<Button
				type="button"
				variant="outline"
				size="sm"
				aria-disabled={busy || testingConnection}
				onclick={handleTestConnection}
			>
				{testingConnection
					? $_('accounts.form.testingConnection')
					: $_('accounts.form.testConnection')}
			</Button>
			{#if compact && onSwitchToAdvanced}
				<Button type="button" variant="link" size="sm" onclick={onSwitchToAdvanced}>
					{$_('accounts.wizard.quick.showAdvanced')}
				</Button>
			{/if}
		</div>
	{/if}
</form>

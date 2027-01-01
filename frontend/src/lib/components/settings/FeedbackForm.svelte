<script lang="ts">
	import { get } from 'svelte/store';
	import { tick } from 'svelte';
	import { downloadDiagnosticDump } from '#lib/api/diagnostics.js';
	import { toErrorMessage } from '#lib/api/errors.js';
	import { sendMail } from '#lib/api/mailWrite.js';
	import { blobToBase64 } from '#lib/base64.js';
	import {
		fromAccountLabel,
		resolveComposeFromAccount
	} from '#lib/components/compose/controller.js';
	import { saveBlobAsFile } from '#lib/download.js';
	import { formatSize } from '#lib/formatters.js';
	import { _, appLocale, LOCALE_LABELS } from '#lib/i18n/index.js';
	import { accountsState, activeAccountId } from '#lib/stores/accounts.js';
	import { clientConfig } from '#lib/stores/clientConfig.js';
	import { refreshFolders } from '#lib/stores/folders.js';
	import { registerPendingSend } from '#lib/stores/notifications.js';
	import { sessionState } from '#lib/stores/session.js';
	import { updateChannel } from '#lib/stores/updateChannel.js';
	import { CLIENT_VERSION } from '#lib/version.js';
	import { emptyFeedbackForm, feedbackForm } from '#lib/feedback/form.js';
	import {
		buildFeedbackMessage,
		FEEDBACK_ADDRESS,
		FEEDBACK_CATEGORIES,
		FEEDBACK_SUMMARY_MAX_LENGTH,
		feedbackErrors,
		feedbackMailRequest,
		feedbackMessageAsText,
		feedbackTechnicalLines,
		type FeedbackCategory,
		type FeedbackField,
		type FeedbackMessage,
		type FeedbackTechnicalInfo
	} from '#lib/feedback/message.js';
	import type { AccountResponse, AttachmentRequest } from '#lib/types.js';
	import { Button } from '#lib/components/ui/button/index.js';
	import { Field, RequiredFieldsNote, RequiredMark } from '#lib/components/ui/field/index.js';
	import { Input } from '#lib/components/ui/input/index.js';
	import { Select } from '#lib/components/ui/select/index.js';
	import { Surface } from '#lib/components/ui/surface/index.js';
	import { Textarea } from '#lib/components/ui/textarea/index.js';
	import {
		nativeChoiceClass,
		nativeChoiceControlClass
	} from '#lib/components/ui/native-control/index.js';
	import { cn } from '#lib/utils.js';

	const ISSUES_URL = 'https://github.com/TheVoxRox/mail/issues/new/choose';
	const IDEAS_URL = 'https://github.com/TheVoxRox/mail/discussions/categories/ideas';

	/** Where focus goes for each field's error: the control itself, or a group's first radio. */
	const FIELD_INPUT_IDS: Record<FeedbackField, string> = {
		category: `feedback-category-${FEEDBACK_CATEGORIES[0]}`,
		summary: 'feedback-summary',
		description: 'feedback-description'
	};
	const errorIdOf = (field: FeedbackField) => `feedback-${field}-error`;

	const initial = get(feedbackForm);
	let category = $state<FeedbackCategory | null>(initial.category);
	let summary = $state(initial.summary);
	let description = $state(initial.description);
	let includeDiagnostics = $state(initial.includeDiagnostics);

	let fieldErrors = $state<Partial<Record<FeedbackField, string>>>({});
	let announcedField = $state<FeedbackField | null>(null);
	let formError = $state('');
	let sending = $state(false);
	let copyStatus = $state('');
	let copyFailed = $state(false);
	let saveBusy = $state(false);
	let saveError = $state('');

	$effect(() => {
		feedbackForm.set({ category, summary, description, includeDiagnostics });
	});

	const sessionReady = $derived($sessionState.status === 'ready');
	const accounts = $derived<AccountResponse[]>(
		$accountsState.status === 'ready' ? $accountsState.accounts : []
	);
	// Nothing to send from: the copy and the file below are the way, so the form
	// does not offer a send it could not make. While accounts load the button
	// stays, and says so if it is pressed before they arrive.
	const noAccount = $derived($accountsState.status === 'ready' && accounts.length === 0);

	/**
	 * The account the report goes from, chosen as the composer chooses its From
	 * account: the user's pick while it exists, else the account they were
	 * viewing, else the first.
	 */
	let chosenAccountId = $state<number | null>(null);
	const fromAccountId = $derived(
		resolveComposeFromAccount(chosenAccountId, accounts, $activeAccountId)
	);
	const fromAccount = $derived(accounts.find((account) => account.id === fromAccountId) ?? null);

	const technical = $derived<FeedbackTechnicalInfo>({
		clientVersion: CLIENT_VERSION,
		backendVersion: $sessionState.status === 'ready' ? $sessionState.session.appVersion : null,
		channel: $updateChannel,
		languageLabel: LOCALE_LABELS[$appLocale ?? 'cs']
	});
	const technicalLines = $derived(feedbackTechnicalLines(technical, $_));
	const descriptionHintKey = $derived(`settings.feedback.description.hints.${category ?? 'none'}`);

	function clearFieldError(field: FeedbackField): void {
		if (!fieldErrors[field]) return;
		const { [field]: _cleared, ...rest } = fieldErrors;
		fieldErrors = rest;
		if (announcedField === field) announcedField = null;
	}

	/**
	 * Marks every invalid field and moves focus to the first. Only that one is
	 * announced (`announcedField`), as in AccountForm: the others are read with
	 * their fields, and a screen reader handed all of them at once loses them to
	 * the focus move.
	 */
	function validate(): boolean {
		const errors = feedbackErrors({ category, summary, description });
		fieldErrors = Object.fromEntries(
			errors.map((error) => [error.field, $_(error.messageKey, { values: error.values })])
		);
		announcedField = errors[0]?.field ?? null;
		if (errors.length === 0) return true;
		const firstId = FIELD_INPUT_IDS[errors[0].field];
		void tick().then(() => document.getElementById(firstId)?.focus());
		return false;
	}

	function currentMessage(): FeedbackMessage {
		return buildFeedbackMessage(
			{ category: category ?? 'other', summary, description },
			technical,
			$_
		);
	}

	/** The diagnostic ZIP as an attachment, or the error that keeps it out. */
	async function diagnosticsAttachment(): Promise<AttachmentRequest | string> {
		const dump = await downloadDiagnosticDump();
		const limit = $clientConfig.attachmentMaxBytes;
		if (dump.blob.size > limit) {
			return $_('settings.feedback.errors.diagnosticsTooLarge', {
				values: {
					size: formatSize(dump.blob.size, $appLocale),
					limit: formatSize(limit, $appLocale)
				}
			});
		}
		return {
			fileName: dump.filename,
			contentType: dump.blob.type || 'application/zip',
			base64Data: await blobToBase64(dump.blob)
		};
	}

	function clearForm(): void {
		const empty = emptyFeedbackForm();
		category = empty.category;
		summary = empty.summary;
		description = empty.description;
		includeDiagnostics = empty.includeDiagnostics;
		fieldErrors = {};
		announcedField = null;
		copyStatus = '';
	}

	/*
	 * The button stays enabled while the report goes out: a disabled button
	 * drops its focus onto <body>, and a failure would then leave the user
	 * nowhere. A second press is ignored instead.
	 *
	 * The backend accepts the report and delivers it on its own, as it does for
	 * the composer: the outcome arrives as a notification, the copy lands in
	 * Sent, and a failed delivery keeps the report in Drafts. So the form
	 * empties as soon as the report is accepted, and keeps it when it is not.
	 */
	async function handleSubmit(event: SubmitEvent) {
		event.preventDefault();
		if (sending || noAccount) return;
		formError = '';
		if (!validate()) return;
		const accountId = fromAccountId;
		if (accountId == null) {
			formError = $_('settings.feedback.errors.accountsNotLoaded');
			return;
		}
		sending = true;
		try {
			let diagnostics: AttachmentRequest | null = null;
			// A checkbox ticked before the backend went away stays ticked but disabled.
			if (includeDiagnostics && sessionReady) {
				const attachment = await diagnosticsAttachment();
				if (typeof attachment === 'string') {
					formError = attachment;
					return;
				}
				diagnostics = attachment;
			}
			const accepted = await sendMail(
				accountId,
				feedbackMailRequest(currentMessage(), diagnostics)
			);
			registerPendingSend(accepted.sendId, FEEDBACK_ADDRESS);
			void refreshFolders(accountId);
			clearForm();
		} catch (err) {
			formError = toErrorMessage(err);
		} finally {
			sending = false;
		}
	}

	async function handleCopy() {
		copyStatus = '';
		if (!validate()) return;
		try {
			await navigator.clipboard.writeText(feedbackMessageAsText(currentMessage(), $_));
			copyFailed = false;
			copyStatus = $_('settings.feedback.fallback.copied');
		} catch {
			copyFailed = true;
			copyStatus = $_('settings.feedback.fallback.copyFailed');
		}
	}

	async function handleSaveDiagnostics() {
		if (saveBusy) return;
		saveBusy = true;
		saveError = '';
		try {
			const { blob, filename } = await downloadDiagnosticDump();
			saveBlobAsFile(blob, filename);
		} catch (err) {
			saveError = toErrorMessage(err);
		} finally {
			saveBusy = false;
		}
	}
</script>

<div class="max-w-2xl space-y-4">
	<Surface as="section" class="space-y-4">
		<h2 class="text-sm font-semibold">{$_('settings.feedback.form.heading')}</h2>

		<form novalidate onsubmit={handleSubmit} class="space-y-4">
			<RequiredFieldsNote />
			<fieldset class="space-y-1">
				<legend class="mb-1 block text-sm font-medium text-foreground">
					{$_('settings.feedback.category.legend')}<RequiredMark />
				</legend>
				{#each FEEDBACK_CATEGORIES as option (option)}
					<label for={`feedback-category-${option}`} class={cn(nativeChoiceClass, 'text-sm')}>
						<!-- svelte-ignore a11y_role_supports_aria_props_implicit (ARIA 1.2 leaves aria-invalid off a radio, but Chromium marks a required radio with nothing checked invalid by itself, so NVDA read every option as invalid on a form nobody had sent yet, and this is the override Chromium honours; required stays on each option, where docs/DECISIONS.md "A required field carries an asterisk" puts it, so the group cannot carry the state instead) -->
						<input
							id={`feedback-category-${option}`}
							type="radio"
							name="feedback-category"
							value={option}
							bind:group={category}
							required
							onchange={() => clearFieldError('category')}
							aria-describedby={fieldErrors.category ? errorIdOf('category') : undefined}
							aria-invalid={fieldErrors.category ? 'true' : 'false'}
							class={nativeChoiceControlClass}
						/>
						<span class="text-foreground">
							{$_(`settings.feedback.category.options.${option}`)}
						</span>
					</label>
				{/each}
				{#if fieldErrors.category}
					<p
						id={errorIdOf('category')}
						class="text-xs text-destructive-foreground"
						role={announcedField === 'category' ? 'alert' : undefined}
					>
						{fieldErrors.category}
					</p>
				{/if}
			</fieldset>

			<Field
				for={FIELD_INPUT_IDS.summary}
				required
				label={$_('settings.feedback.summary.label')}
				hint={$_('settings.feedback.summary.hint', {
					values: { max: FEEDBACK_SUMMARY_MAX_LENGTH }
				})}
				error={fieldErrors.summary}
				errorId={errorIdOf('summary')}
				announce={announcedField === 'summary'}
			>
				{#snippet children(control)}
					<Input
						id={FIELD_INPUT_IDS.summary}
						bind:value={summary}
						oninput={() => clearFieldError('summary')}
						autocomplete="off"
						{...control}
					/>
				{/snippet}
			</Field>

			<Field
				for={FIELD_INPUT_IDS.description}
				required
				label={$_('settings.feedback.description.label')}
				hint={$_(descriptionHintKey)}
				error={fieldErrors.description}
				errorId={errorIdOf('description')}
				announce={announcedField === 'description'}
			>
				{#snippet children(control)}
					<Textarea
						id={FIELD_INPUT_IDS.description}
						bind:value={description}
						oninput={() => clearFieldError('description')}
						rows={8}
						{...control}
					/>
				{/snippet}
			</Field>

			{#if noAccount}
				<p class="text-sm text-foreground">{$_('settings.feedback.form.noAccount')}</p>
			{:else}
				<div class="space-y-1">
					<label for="feedback-diagnostics" class={cn(nativeChoiceClass, 'text-sm')}>
						<input
							id="feedback-diagnostics"
							type="checkbox"
							bind:checked={includeDiagnostics}
							disabled={!sessionReady}
							aria-describedby="feedback-diagnostics-hint"
							class={nativeChoiceControlClass}
						/>
						<span class="text-foreground">{$_('settings.feedback.diagnostics.label')}</span>
					</label>
					<!-- Read with the checkbox through aria-describedby, so hidden from the
					     tree: as a line of its own it repeated the checkbox (see Field). -->
					<p
						id="feedback-diagnostics-hint"
						aria-hidden="true"
						class="text-xs text-muted-foreground"
					>
						{$_('settings.feedback.diagnostics.hint')}
					</p>
				</div>

				{#if accounts.length > 1}
					<Field for="feedback-from" label={$_('settings.feedback.form.fromLabel')}>
						{#snippet children(control)}
							<Select
								id="feedback-from"
								value={fromAccountId}
								onchange={(event) => (chosenAccountId = Number(event.currentTarget.value))}
								width="full"
								{...control}
							>
								{#each accounts as account (account.id)}
									<option value={account.id}>{fromAccountLabel(account)}</option>
								{/each}
							</Select>
						{/snippet}
					</Field>
				{:else if fromAccount}
					<p class="text-sm text-foreground">
						{$_('settings.feedback.form.fromSingle', {
							values: { account: fromAccountLabel(fromAccount) }
						})}
					</p>
				{/if}

				<div class="space-y-1">
					<p id="feedback-technical-heading" class="text-sm text-foreground">
						{$_('settings.feedback.form.technical')}
					</p>
					<ul
						aria-labelledby="feedback-technical-heading"
						class="list-disc space-y-0.5 pl-5 text-sm text-muted-foreground"
					>
						{#each technicalLines as line (line)}
							<li>{line}</li>
						{/each}
					</ul>
				</div>

				<Button type="submit">
					{sending ? $_('settings.feedback.form.sending') : $_('settings.feedback.form.send')}
				</Button>
			{/if}

			{#if formError}
				<Surface variant="danger" padding="sm">
					<p class="text-sm" role="alert">{formError}</p>
				</Surface>
			{/if}
		</form>
	</Surface>

	<Surface as="section" class="space-y-3">
		<h2 class="text-sm font-semibold">{$_('settings.feedback.fallback.heading')}</h2>
		<p class="text-sm text-foreground">
			{$_('settings.feedback.fallback.description', { values: { address: FEEDBACK_ADDRESS } })}
		</p>
		<div class="flex flex-wrap items-center gap-2">
			<Button type="button" onclick={handleCopy} variant="outline" size="xs">
				{$_('settings.feedback.fallback.copy')}
			</Button>
			<Button
				type="button"
				onclick={handleSaveDiagnostics}
				aria-disabled={saveBusy || !sessionReady}
				variant="outline"
				size="xs"
			>
				{saveBusy
					? $_('settings.feedback.fallback.savingDiagnostics')
					: $_('settings.feedback.fallback.saveDiagnostics')}
			</Button>
		</div>
		<!--
			Rendered unconditionally: a live region inserted into the DOM together
			with its text is not reliably announced, so it must exist before the
			outcome of the copy lands.
		-->
		<p
			role="status"
			class={cn('text-xs', copyFailed ? 'text-warning-foreground' : 'text-muted-foreground')}
		>
			{copyStatus}
		</p>
		{#if saveError}
			<Surface variant="danger" padding="sm">
				<p class="text-sm" role="alert">{saveError}</p>
			</Surface>
		{/if}
	</Surface>

	<Surface as="section" class="space-y-3">
		<h2 class="text-sm font-semibold">{$_('settings.feedback.github.heading')}</h2>
		<p class="text-sm text-muted-foreground">{$_('settings.feedback.github.description')}</p>
		<ul class="space-y-1">
			<li>
				<Button
					variant="link"
					size="sm"
					class="px-0"
					href={ISSUES_URL}
					target="_blank"
					rel="noopener noreferrer"
				>
					{$_('settings.feedback.github.issues')}
					<span class="sr-only whitespace-pre">{` ${$_('common.opensInNewWindow')}`}</span>
				</Button>
			</li>
			<li>
				<Button
					variant="link"
					size="sm"
					class="px-0"
					href={IDEAS_URL}
					target="_blank"
					rel="noopener noreferrer"
				>
					{$_('settings.feedback.github.ideas')}
					<span class="sr-only whitespace-pre">{` ${$_('common.opensInNewWindow')}`}</span>
				</Button>
			</li>
		</ul>
	</Surface>
</div>

<script lang="ts">
	import {
		createContactLabel,
		deleteContactLabel,
		renameContactLabel
	} from '#lib/api/contactLabels.js';
	import { toErrorMessage } from '#lib/api/errors.js';
	import { _ } from '#lib/i18n/index.js';
	import { strip } from '#lib/storedText.js';
	import { contactCounts, refreshContactCounts } from '#lib/stores/contactCounts.js';
	import { pushToast } from '#lib/stores/toasts.js';
	import { Button } from '#lib/components/ui/button/index.js';
	import { DialogDescription, DialogShell, DialogTitle } from '#lib/components/ui/dialog/index.js';
	import { RequiredFieldsNote, RequiredMark } from '#lib/components/ui/field/index.js';
	import { fieldControlProps, fieldHintId } from '#lib/components/ui/field/field.js';
	import { Input } from '#lib/components/ui/input/index.js';
	import { StateMessage } from '#lib/components/ui/state-message/index.js';
	import { tick } from 'svelte';

	interface Props {
		open: boolean;
		onOpenChange: (open: boolean) => void;
		/** Fired after any change, so the caller can reload a list filtered by a label. */
		onChanged?: () => void | Promise<void>;
	}

	let { open, onOpenChange, onChanged }: Props = $props();

	/*
	 * The backend's `@Size` on a label name. Said in a hint and checked on
	 * submit, never stopped by maxlength: that cut a pasted name short and
	 * stopped typing at the limit without a word, and nothing ever said there
	 * was one.
	 */
	const MAX_LABEL_NAME_LENGTH = 60;
	const NEW_NAME_ID = 'contact-label-new';
	const renameId = (labelId: number) => `contact-label-rename-${labelId}`;
	const nameHint = $derived($_('common.lengthHint', { values: { max: MAX_LABEL_NAME_LENGTH } }));

	/** Why a stripped name cannot be saved, or null when it can. */
	function nameProblem(name: string): string | null {
		if (name.length === 0) return $_('contacts.labelNameRequired');
		if (name.length > MAX_LABEL_NAME_LENGTH) {
			return $_('contacts.labelNameTooLong', {
				values: { length: name.length, max: MAX_LABEL_NAME_LENGTH }
			});
		}
		return null;
	}

	/*
	 * The counts store is the single source for labels: it is loaded per account,
	 * refreshed on every contact-list load, and already carries the usage counts
	 * this dialog needs for the delete confirmation. A second fetch here would
	 * only add a way for the two to disagree.
	 */
	const labels = $derived($contactCounts?.labels ?? []);

	let newName = $state('');
	let creating = $state(false);
	let createError = $state<string | null>(null);
	let newNameInput = $state<HTMLInputElement | null>(null);

	/** Id of the label whose inline rename field is open, if any. */
	let renamingId = $state<number | null>(null);
	let renameValue = $state('');
	let renameBusy = $state(false);
	let renameError = $state<string | null>(null);

	let deletingId = $state<number | null>(null);
	/** Label whose inline delete confirmation is showing; see confirmDelete below. */
	let pendingDeleteId = $state<number | null>(null);

	$effect(() => {
		if (!open) return;
		newName = '';
		createError = null;
		renamingId = null;
		renameError = null;
		// Including the delete prompt: it is destructive, and leaving it armed
		// across a close/reopen puts a live "Smazat" in front of a user who never
		// asked for it this time round.
		pendingDeleteId = null;
	});

	function close(): void {
		if (creating || renameBusy || deletingId != null) return;
		onOpenChange(false);
	}

	async function notifyChanged(): Promise<void> {
		await refreshContactCounts();
		await onChanged?.();
	}

	async function handleCreate(event: SubmitEvent): Promise<void> {
		event.preventDefault();
		const name = strip(newName);
		if (creating) return;
		// Said rather than prevented: a disabled Add is not a tab stop, and Enter
		// in the empty field did nothing at all (WCAG 3.3.1).
		const problem = nameProblem(name);
		if (problem) {
			createError = problem;
			newNameInput?.focus();
			return;
		}
		creating = true;
		createError = null;
		try {
			await createContactLabel({ name });
			newName = '';
			await notifyChanged();
			// Focus stays in the field for a run of additions, so the result is
			// heard rather than found: the toast speaks it through the live region
			// itself. A second announcePolite beside it was read twice.
			pushToast($_('contacts.labelCreated'), { tone: 'success' });
			newNameInput?.focus();
		} catch (err) {
			createError = toErrorMessage(err);
		} finally {
			creating = false;
		}
	}

	function startRename(labelId: number, currentName: string): void {
		renamingId = labelId;
		renameValue = currentName;
		renameError = null;
		void tick().then(() => document.getElementById(`contact-label-rename-${labelId}`)?.focus());
	}

	function cancelRename(): void {
		const previous = renamingId;
		renamingId = null;
		renameError = null;
		// The field is about to leave the DOM — hand focus back to the control
		// that opened it instead of letting it drop to <body>.
		void tick().then(() =>
			document.getElementById(`contact-label-rename-action-${previous}`)?.focus()
		);
	}

	async function submitRename(event: SubmitEvent, labelId: number): Promise<void> {
		event.preventDefault();
		const name = strip(renameValue);
		if (renameBusy) return;
		const problem = nameProblem(name);
		if (problem) {
			renameError = problem;
			document.getElementById(renameId(labelId))?.focus();
			return;
		}
		renameBusy = true;
		renameError = null;
		try {
			await renameContactLabel(labelId, { name });
			renamingId = null;
			await notifyChanged();
			pushToast($_('contacts.labelRenamed'), { tone: 'success' });
			void tick().then(() =>
				document.getElementById(`contact-label-rename-action-${labelId}`)?.focus()
			);
		} catch (err) {
			renameError = toErrorMessage(err);
		} finally {
			renameBusy = false;
		}
	}

	/*
	 * The delete confirmation is inline rather than the app-wide confirmAction
	 * dialog: this component is itself a modal, and stacking a second modal on
	 * top means two aria-modal subtrees fighting over the same focus trap. In
	 * place, the prompt stays in the reading order right after the button that
	 * raised it and focus never leaves the dialog.
	 */
	function askDelete(labelId: number): void {
		pendingDeleteId = labelId;
	}

	function cancelDelete(): void {
		const previous = pendingDeleteId;
		pendingDeleteId = null;
		void tick().then(() =>
			document.getElementById(`contact-label-delete-action-${previous}`)?.focus()
		);
	}

	/*
	 * The prompt stays until the label is gone. Closing it first took the
	 * focused confirm button with it, so the focus fell to <body> on every
	 * delete and a failed one left it there (#1055). Now the focus moves to the
	 * name field before the prompt goes, and on a failure the prompt stays
	 * open with the focus where it was, for another try or Cancel.
	 */
	async function confirmDelete(labelId: number): Promise<void> {
		if (deletingId != null) return;
		deletingId = labelId;
		try {
			await deleteContactLabel(labelId);
			newNameInput?.focus();
			pendingDeleteId = null;
			await notifyChanged();
			pushToast($_('contacts.labelDeleted'), { tone: 'success' });
		} catch (err) {
			pushToast(toErrorMessage(err), { tone: 'error' });
		} finally {
			deletingId = null;
		}
	}
</script>

<DialogShell {open} onOpenChange={(next) => (next ? onOpenChange(true) : close())} size="lg" scroll>
	<DialogTitle>
		{$_('contacts.labelsDialogTitle')}
	</DialogTitle>
	<DialogDescription>
		{$_('contacts.labelsDialogIntro')}
	</DialogDescription>

	<RequiredFieldsNote class="mt-2" />
	<form novalidate onsubmit={handleCreate} class="mt-4 flex flex-wrap items-end gap-2">
		<div class="min-w-0 flex-1">
			<div class="mb-1 flex items-baseline">
				<label for="contact-label-new" class="block text-sm font-medium text-foreground">
					{$_('contacts.labelNameField')}
				</label>
				<RequiredMark class="text-sm font-medium text-foreground" />
			</div>
			<Input
				id={NEW_NAME_ID}
				type="text"
				bind:value={newName}
				bind:ref={newNameInput}
				placeholder={$_('contacts.labelNamePlaceholder')}
				readonly={creating}
				{...fieldControlProps({
					for: NEW_NAME_ID,
					hint: nameHint,
					error: createError,
					errorId: `${NEW_NAME_ID}-error`,
					required: true
				})}
			/>
		</div>
		<Button type="submit" aria-disabled={creating}>
			{$_('contacts.addLabel')}
		</Button>
	</form>
	<!-- Below the row, not under the field, so Add stays level with the field. Read with the field. -->
	<p id={fieldHintId(NEW_NAME_ID)} aria-hidden="true" class="mt-1 text-xs text-muted-foreground">
		{nameHint}
	</p>
	{#if createError}
		<StateMessage
			variant="error"
			padding="none"
			role="alert"
			class="mt-2"
			id="contact-label-new-error"
		>
			{createError}
		</StateMessage>
	{/if}

	{#if labels.length === 0}
		<p class="mt-4 text-sm text-muted-foreground">{$_('contacts.noLabelsYet')}</p>
	{:else}
		<ul class="mt-4 space-y-1.5">
			{#each labels as label (label.id)}
				<li class="rounded-md border border-border bg-background px-3 py-2">
					{#if renamingId === label.id}
						<form
							novalidate
							onsubmit={(event) => submitRename(event, label.id)}
							class="flex flex-wrap items-end gap-2"
						>
							<div class="min-w-0 flex-1">
								<div class="mb-1 flex items-baseline">
									<label
										for={`contact-label-rename-${label.id}`}
										class="block text-xs text-muted-foreground"
									>
										{$_('contacts.renameLabelField', { values: { label: label.name } })}
									</label>
									<RequiredMark class="text-xs text-muted-foreground" />
								</div>
								<Input
									id={renameId(label.id)}
									type="text"
									bind:value={renameValue}
									size="sm"
									readonly={renameBusy}
									{...fieldControlProps({
										for: renameId(label.id),
										hint: nameHint,
										error: renameError,
										errorId: `${renameId(label.id)}-error`,
										required: true
									})}
								/>
							</div>
							<Button type="submit" size="xs" aria-disabled={renameBusy}>
								{$_('contacts.save')}
							</Button>
							<Button
								type="button"
								variant="ghost"
								size="xs"
								onclick={cancelRename}
								aria-disabled={renameBusy}
							>
								{$_('common.cancel')}
							</Button>
						</form>
						<p
							id={fieldHintId(renameId(label.id))}
							aria-hidden="true"
							class="mt-1 text-xs text-muted-foreground"
						>
							{nameHint}
						</p>
						{#if renameError}
							<StateMessage
								variant="error"
								padding="none"
								role="alert"
								class="mt-2"
								id={`contact-label-rename-${label.id}-error`}
							>
								{renameError}
							</StateMessage>
						{/if}
					{:else}
						<div class="flex flex-wrap items-center gap-2">
							<span class="min-w-0 flex-1">
								<span class="block truncate text-sm font-medium text-foreground">
									{label.name}
								</span>
								<span class="block text-xs text-muted-foreground">
									{$_('contacts.labelCount', { values: { count: label.contacts } })}
								</span>
							</span>
							<Button
								id={`contact-label-rename-action-${label.id}`}
								type="button"
								variant="outline"
								size="xs"
								onclick={() => startRename(label.id, label.name)}
								aria-disabled={deletingId != null}
								aria-label={$_('contacts.renameLabelAction', { values: { label: label.name } })}
							>
								{$_('contacts.edit')}
							</Button>
							<Button
								id={`contact-label-delete-action-${label.id}`}
								type="button"
								variant="destructive"
								size="xs"
								onclick={() => askDelete(label.id)}
								aria-disabled={deletingId != null}
								aria-label={$_('contacts.deleteLabelAction', { values: { label: label.name } })}
							>
								{$_('contacts.delete')}
							</Button>
						</div>
						{#if pendingDeleteId === label.id}
							<!--
								role="alert" so the prompt reaches a screen reader the moment it
								appears — it replaces a modal confirmation, and a silent inline
								strip would be missed entirely in focus mode.
							-->
							<div
								class="mt-2 rounded-md border border-destructive/30 bg-destructive/10 p-2"
								role="alert"
							>
								<p class="text-xs text-destructive-foreground">
									{$_('contacts.deleteLabelConfirm', {
										values: { label: label.name, count: label.contacts }
									})}
								</p>
								<div class="mt-2 flex flex-wrap gap-2">
									<Button
										type="button"
										variant="destructive"
										size="xs"
										onclick={() => confirmDelete(label.id)}
										aria-disabled={deletingId != null}
									>
										{$_('common.delete')}
									</Button>
									<Button
										type="button"
										variant="ghost"
										size="xs"
										onclick={cancelDelete}
										aria-disabled={deletingId != null}
									>
										{$_('common.cancel')}
									</Button>
								</div>
							</div>
						{/if}
					{/if}
				</li>
			{/each}
		</ul>
	{/if}

	<div class="mt-5 flex justify-end">
		<Button variant="outline" onclick={close} aria-disabled={creating || renameBusy}>
			{$_('common.close')}
		</Button>
	</div>
</DialogShell>

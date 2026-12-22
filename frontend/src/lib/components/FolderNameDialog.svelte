<script lang="ts">
	/**
	 * Asks for the name of a folder (#973), new or renamed. What the name is for
	 * comes with the request (see `mail/folderChanges.ts`); here is the field,
	 * the wait for the mail server and the refusal, which stays in the dialog so
	 * the name can be corrected.
	 */
	import { toErrorMessage } from '#lib/api/errors.js';
	import { Button } from '#lib/components/ui/button/index.js';
	import { DialogDescription, DialogShell, DialogTitle } from '#lib/components/ui/dialog/index.js';
	import { Field, RequiredFieldsNote } from '#lib/components/ui/field/index.js';
	import { Input } from '#lib/components/ui/input/index.js';
	import { _ } from '#lib/i18n/index.js';
	import { folderNameDialog } from '#lib/stores/folderNameDialog.js';
	import { strip } from '#lib/storedText.js';

	const NAME_ID = 'folder-name';
	const ERROR_ID = 'folder-name-error';

	let name = $state('');
	let error = $state<string | null>(null);
	let saving = $state(false);
	let input = $state<HTMLInputElement | null>(null);

	$effect(() => {
		if (!$folderNameDialog) return;
		name = $folderNameDialog.initialName;
		error = null;
		saving = false;
	});

	// A name being renamed is selected, so typing replaces it and an arrow edits it.
	$effect(() => {
		input?.focus();
		input?.select();
	});

	// The server is already at work: closing now would hide what it answers.
	function close(): void {
		if (!saving) folderNameDialog.set(null);
	}

	async function handleSubmit(event: SubmitEvent): Promise<void> {
		event.preventDefault();
		const request = $folderNameDialog;
		if (!request || saving) return;
		const stripped = strip(name);
		if (stripped.length === 0) {
			error = $_('folders.nameRequired');
			input?.focus();
			return;
		}
		saving = true;
		error = null;
		try {
			await request.submit(stripped);
			folderNameDialog.set(null);
		} catch (err) {
			error = toErrorMessage(err);
			input?.focus();
		} finally {
			saving = false;
		}
	}
</script>

<DialogShell open={$folderNameDialog !== null} onOpenChange={(open) => !open && close()}>
	{#if $folderNameDialog}
		<DialogTitle>{$folderNameDialog.title}</DialogTitle>
		{#if $folderNameDialog.description}
			<DialogDescription>{$folderNameDialog.description}</DialogDescription>
		{/if}

		<form novalidate onsubmit={handleSubmit} class="mt-4">
			<RequiredFieldsNote class="mb-3" />
			<Field for={NAME_ID} label={$_('folders.nameField')} {error} errorId={ERROR_ID} required>
				{#snippet children(control)}
					<Input
						id={NAME_ID}
						type="text"
						autocomplete="off"
						bind:value={name}
						bind:ref={input}
						readonly={saving}
						{...control}
					/>
				{/snippet}
			</Field>
			<div class="mt-5 flex flex-wrap justify-end gap-2">
				<Button
					type="button"
					variant="outline"
					onclick={close}
					aria-disabled={saving ? 'true' : undefined}
				>
					{$_('common.cancel')}
				</Button>
				<Button
					type="submit"
					aria-disabled={saving ? 'true' : undefined}
					aria-busy={saving ? 'true' : undefined}
				>
					{saving ? $_('folders.saving') : $folderNameDialog.submitLabel}
				</Button>
			</div>
		</form>
	{/if}
</DialogShell>

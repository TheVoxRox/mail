<script lang="ts">
	import { _ } from '#lib/i18n/index.js';
	import { Button } from '#lib/components/ui/button/index.js';
	import AutosaveStatus from '#lib/components/compose/AutosaveStatus.svelte';

	type BusyAction = 'send' | 'save' | null;

	type Props = {
		autosaving: boolean;
		autoSavedAt: Date | null;
		autosaveError: string;
		/** Why the draft is not being autosaved now, or '' while it is. */
		autosaveBlocked: string;
		busy: boolean;
		prefillDone: boolean;
		busyAction: BusyAction;
		canInsertSignature: boolean;
		onInsertSignature: () => void;
		onDiscard: () => void;
		onSaveDraft: () => void;
	};

	let {
		autosaving,
		autoSavedAt,
		autosaveError,
		autosaveBlocked,
		busy,
		prefillDone,
		busyAction,
		canInsertSignature,
		onInsertSignature,
		onDiscard,
		onSaveDraft
	}: Props = $props();
</script>

<div class="flex flex-wrap items-center justify-between gap-2 border-b border-border p-4">
	<h1 class="text-lg font-semibold">{$_('compose.heading')}</h1>
	<div class="flex flex-wrap items-center gap-2">
		<AutosaveStatus
			{autosaving}
			{autoSavedAt}
			{autosaveError}
			{autosaveBlocked}
			manualSave={busyAction === 'save'}
		/>
		{#if canInsertSignature}
			<Button
				variant="ghost"
				size="sm"
				onclick={onInsertSignature}
				aria-disabled={!prefillDone || busy}
			>
				{$_('compose.insertSignature')}
			</Button>
		{/if}
		<Button
			variant="ghost"
			size="sm"
			onclick={onDiscard}
			aria-disabled={!prefillDone || busy}
			aria-keyshortcuts="Control+Shift+D"
		>
			{$_('compose.discard')}
		</Button>
		<Button
			variant="outline"
			size="sm"
			onclick={onSaveDraft}
			aria-disabled={busy || !prefillDone}
			aria-keyshortcuts="Control+S"
		>
			{busyAction === 'save' ? $_('compose.savingDraft') : $_('compose.saveDraft')}
		</Button>
		<Button type="submit" aria-disabled={busy || !prefillDone} aria-keyshortcuts="Control+Enter">
			{busyAction === 'send' ? $_('compose.sending') : $_('compose.send')}
		</Button>
	</div>
</div>

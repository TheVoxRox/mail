<script lang="ts">
	import { untrack } from 'svelte';
	import { _, appLocale } from '#lib/i18n/index.js';
	import { formatTime } from '#lib/formatters.js';
	import { announcePolite } from '#lib/stores/toasts.js';

	interface Props {
		autosaving: boolean;
		autoSavedAt: Date | null;
		autosaveError?: string;
		/**
		 * Why autosave is holding off, such as a subject over the backend's limit.
		 * Said in place of the last save's time, which would read as if the
		 * current text were saved.
		 */
		autosaveBlocked?: string;
		/** A save the user asked for is running. It tells its own result. */
		manualSave?: boolean;
	}

	let {
		autosaving,
		autoSavedAt,
		autosaveError = '',
		autosaveBlocked = '',
		manualSave = false
	}: Props = $props();

	const savedText = $derived(
		autoSavedAt
			? $_('compose.autosavedAt', {
					values: { time: formatTime(autoSavedAt, $appLocale ?? 'cs', true) }
				})
			: ''
	);

	/*
	 * Said through the app's standing live region, and only when saving starts to
	 * work or stops working. The texts below used to carry role="status" each and
	 * to be inserted with their words already in them, which a screen reader may
	 * miss, a failed save as well as a good one. Reading every one of them would
	 * be worse: a draft is saved at each pause in typing, so it would speak into
	 * the writing every few seconds.
	 */
	let said: 'blocked' | 'failed' | 'saved' | '' = '';
	/**
	 * The save already on screen. An edit after a failed save clears the error and
	 * the older save's time shows again, which is not news and not a save.
	 */
	let knownSave = untrack(() => autoSavedAt);
	$effect(() => {
		if (manualSave) {
			knownSave = autoSavedAt;
			return;
		}
		if (autosaving) return;
		if (autosaveBlocked) {
			say('blocked', autosaveBlocked);
		} else if (autosaveError) {
			say('failed', $_('compose.autosaveFailed'));
		} else if (autoSavedAt !== knownSave) {
			knownSave = autoSavedAt;
			if (autoSavedAt) say('saved', savedText);
		}
	});

	function say(outcome: typeof said, text: string): void {
		if (outcome === said) return;
		said = outcome;
		announcePolite(text);
	}
</script>

{#if autosaving}
	<span class="text-xs text-muted-foreground">{$_('compose.autosaving')}</span>
{:else if autosaveBlocked}
	<span class="text-xs text-destructive-foreground">{autosaveBlocked}</span>
{:else if autosaveError}
	<span class="text-xs text-destructive-foreground">{$_('compose.autosaveFailed')}</span>
{:else if savedText}
	<span class="text-xs text-muted-foreground">{savedText}</span>
{/if}

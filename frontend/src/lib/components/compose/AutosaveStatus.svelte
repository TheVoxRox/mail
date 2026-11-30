<script lang="ts">
	import { _, appLocale } from '#lib/i18n/index.js';
	import { formatTime } from '#lib/formatters.js';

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
	}

	let { autosaving, autoSavedAt, autosaveError = '', autosaveBlocked = '' }: Props = $props();
</script>

{#if autosaving}
	<span class="text-xs text-muted-foreground" role="status" aria-live="polite">
		{$_('compose.autosaving')}
	</span>
{:else if autosaveBlocked}
	<span class="text-xs text-destructive-foreground" role="status" aria-live="polite">
		{autosaveBlocked}
	</span>
{:else if autosaveError}
	<span class="text-xs text-destructive-foreground" role="status" aria-live="polite">
		{$_('compose.autosaveFailed')}
	</span>
{:else if autoSavedAt}
	<span class="text-xs text-muted-foreground" role="status" aria-live="polite">
		{$_('compose.autosavedAt', {
			values: { time: formatTime(autoSavedAt, $appLocale ?? 'cs', true) }
		})}
	</span>
{/if}

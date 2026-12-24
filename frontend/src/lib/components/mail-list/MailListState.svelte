<script lang="ts" generics="TItem">
	/**
	 * The idle/loading, error and empty presentations a mail list shows instead
	 * of its rows; the ready page is handed straight to the caller's `ready`
	 * snippet, so the branch that renders rows keeps its own markup.
	 *
	 * Shared by MessageList and ConversationList — the three non-ready states
	 * were identical in both down to the wording, and the empty one is a focus
	 * target: when the last row goes with a delete or a move, the control that
	 * removed it is gone too, and focus has to land on something that says so
	 * rather than falling to `<body>`. That is what the callers' focus-restore
	 * effects aim `emptyRef` at.
	 */
	import { untrack, type Snippet } from 'svelte';
	import { toErrorMessage } from '#lib/api/errors.js';
	import ErrorRemedyLink from '#lib/components/ErrorRemedyLink.svelte';
	import { StateMessage } from '#lib/components/ui/state-message/index.js';
	import { Surface } from '#lib/components/ui/surface/index.js';
	import { _ } from '#lib/i18n/index.js';
	import type { PagedListState } from '#lib/stores/createPagedListStore.js';
	import type { PagedResponse } from '#lib/types.js';

	interface Props {
		/** The list store's state. The context type is irrelevant here. */
		state: PagedListState<unknown, TItem>;
		/** The empty-state message element — see the note above. */
		emptyRef?: HTMLParagraphElement | null;
		ready: Snippet<[PagedResponse<TItem>]>;
		/**
		 * Rows have replaced the empty-state message while it had focus, and the
		 * caller takes focus to the first of them. See the note at the effects.
		 */
		onFilled?: () => void;
	}

	let { state, emptyRef = $bindable(null), ready, onFilled }: Props = $props();

	/*
	 * The way back from the empty state. After the last row is deleted focus is
	 * on the message that says the folder is empty, and new mail replaces it with
	 * the list, which left focus on <body>: a screen reader hears nothing of the
	 * row, and the list's keys do nothing. Asked for in the same flush, before a
	 * frame is drawn, as the grouped list does for its rows (#1104).
	 *
	 * Only a reload goes from empty to rows directly. Another folder passes
	 * through `loading`, where focus is the navigation's to place.
	 */
	let emptyHeldFocus = false;

	$effect.pre(() => {
		void state;
		const element = untrack(() => emptyRef);
		emptyHeldFocus = element !== null && document.activeElement === element;
	});

	$effect(() => {
		const filled = state.status === 'ready' && state.page.content.length > 0;
		if (!emptyHeldFocus || !filled) return;
		emptyHeldFocus = false;
		onFilled?.();
	});
</script>

{#if state.status === 'idle' || state.status === 'loading'}
	<div class="flex flex-1 items-center justify-center bg-background p-6">
		<Surface variant="subtle" padding="lg" class="max-w-sm text-center">
			<StateMessage padding="none" role="status">{$_('messages.loading')}</StateMessage>
		</Surface>
	</div>
{:else if state.status === 'error'}
	<div class="flex flex-1 items-center justify-center bg-background p-6">
		<Surface variant="danger" padding="sm" class="max-w-md">
			<!--
				status, not alert: this follows a navigation the user just made, so it
				is worth announcing — but it is one of several surfaces that render the
				same backend failure, and as an alert it interrupted the announcement
				that names the account. Polite lets it queue behind that one instead of
				cutting it off (NVDA session 2026-09-03).
			-->
			<StateMessage variant="error" padding="none" role="status">
				{$_('messages.errorPrefix', { values: { message: toErrorMessage(state.error) } })}
			</StateMessage>
			<ErrorRemedyLink error={state.error} class="mt-2" />
		</Surface>
	</div>
{:else if state.page.content.length === 0}
	<div class="flex flex-1 items-center justify-center bg-background p-6">
		<Surface variant="subtle" padding="lg" class="max-w-sm text-center">
			<StateMessage bind:ref={emptyRef} padding="none" role="status" tabindex={-1}>
				{$_('messages.empty')}
			</StateMessage>
		</Surface>
	</div>
{:else}
	{@render ready(state.page)}
{/if}

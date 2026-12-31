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
	import { Button } from '#lib/components/ui/button/index.js';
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
		/** Loads the page that failed once more. */
		onRetry: () => void;
		/**
		 * Rows have replaced the empty-state message or the retry button while it
		 * had focus, and the caller takes focus to the first of them. See the note
		 * at the effects.
		 */
		onFilled?: () => void;
	}

	let { state: listState, emptyRef = $bindable(null), ready, onRetry, onFilled }: Props = $props();

	/*
	 * The way back from the empty state. After the last row is deleted focus is
	 * on the message that says the folder is empty, and new mail replaces it with
	 * the list, which left focus on <body>: a screen reader hears nothing of the
	 * row, and the list's keys do nothing. Asked for in the same flush, before a
	 * frame is drawn, as the grouped list does for its rows (#1104).
	 *
	 * Only a reload goes from empty to rows directly. Another folder passes
	 * through `loading`, where focus is the navigation's to place. The same
	 * holds for the retry button, whose error stays on screen while the page is
	 * loaded again: it goes only once there is something else to show.
	 *
	 * A reload that fails takes the rows away, and the row with focus among them.
	 * Focus goes to the button then, the one thing left to do here. One that
	 * brings an empty folder takes the pager too, and focus goes to the message.
	 */
	let retryRef: HTMLElement | null = $state.raw(null);
	let held: Element | null = null;

	$effect.pre(() => {
		void listState;
		held = document.activeElement;
	});

	$effect(() => {
		if (listState.status !== 'ready' && listState.status !== 'error') return;
		const lost = held;
		held = null;
		if (!lost || lost.isConnected || document.activeElement !== document.body) return;
		if (listState.status === 'error') untrack(() => retryRef)?.focus();
		else if (listState.page.content.length === 0) untrack(() => emptyRef)?.focus();
		else if (lost.matches('[data-list-state]')) onFilled?.();
	});

	/*
	 * The page that failed, by its context, which a retry keeps. The error stays
	 * while that page loads again, or the button would go from under the focus.
	 */
	let failed = $state.raw<{ context: unknown; error: unknown } | null>(null);

	$effect.pre(() => {
		if (listState.status === 'error')
			failed = { context: listState.context, error: listState.error };
	});

	const isRetrying = $derived(
		listState.status === 'loading' && failed?.context === listState.context
	);
	const shownError = $derived(listState.status === 'error' ? listState.error : failed?.error);
</script>

{#if listState.status === 'idle' || (listState.status === 'loading' && !isRetrying)}
	<div class="flex flex-1 items-center justify-center bg-background p-6">
		<Surface variant="subtle" padding="lg" class="max-w-sm text-center">
			<StateMessage padding="none" role="status">{$_('messages.loading')}</StateMessage>
		</Surface>
	</div>
{:else if listState.status === 'error' || listState.status === 'loading'}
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
				<!-- The other text in between is what has the same error read out again. -->
				{isRetrying
					? $_('messages.loading')
					: $_('messages.errorPrefix', { values: { message: toErrorMessage(shownError) } })}
			</StateMessage>
			<div class="mt-2 flex flex-wrap gap-2">
				<Button
					bind:ref={retryRef}
					data-list-state
					variant="outline"
					size="xs"
					aria-disabled={isRetrying}
					onclick={() => onRetry()}
				>
					{$_('app.retry')}
				</Button>
				<ErrorRemedyLink error={shownError} />
			</div>
		</Surface>
	</div>
{:else if listState.page.content.length === 0}
	<div class="flex flex-1 items-center justify-center bg-background p-6">
		<Surface variant="subtle" padding="lg" class="max-w-sm text-center">
			<!--
				Focus lands on the text, not on the status region around it: a status
				takes no name from what it holds, so a screen reader in focus mode said
				only its role.
			-->
			<div role="status">
				<StateMessage bind:ref={emptyRef} data-list-state padding="none" tabindex={-1}>
					{$_('messages.empty')}
				</StateMessage>
			</div>
		</Surface>
	</div>
{:else}
	{@render ready(listState.page)}
{/if}

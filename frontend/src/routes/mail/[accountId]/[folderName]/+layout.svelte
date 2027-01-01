<script lang="ts">
	import { page } from '$app/state';
	import { goto } from '$app/navigation';
	import { resolve } from '$app/paths';
	import { setContext } from 'svelte';
	import { get } from 'svelte/store';
	import MessageList from '#lib/components/MessageList.svelte';
	import ConversationList from '#lib/components/ConversationList.svelte';
	import SplitPane from '#lib/components/SplitPane.svelte';
	import { LIST_SIZE_PERCENT, SPLIT_SIZE_KEYS } from '#lib/stores/listSize.js';
	import { accountsState, setActiveAccount } from '#lib/stores/accounts.js';
	import { folders } from '#lib/stores/folders.js';
	import { loadPage, messagesState } from '#lib/stores/messages.js';
	import { conversationsState, loadConversationsPage } from '#lib/stores/conversations.js';
	import { closeCurrentMessageDetail } from '#lib/mail/actions.js';
	import { clearSelection } from '#lib/stores/selectedMessage.js';
	import { announcePolite } from '#lib/stores/toasts.js';
	import { messageGrouping, readingPane } from '#lib/stores/uiLayout.js';
	import { _ } from '#lib/i18n/index.js';
	import { folderLabel as toFolderLabel } from '#lib/mail/folderLabel.js';
	import { rememberFolder } from '#lib/mail/entryFolder.js';
	import { messagesPageInfo } from '#lib/mail/pageInfoAnnouncement.js';
	import {
		MESSAGE_HEADING_CONTEXT_KEY,
		type MessageHeadingContext
	} from '#lib/components/message-detail/messageHeadingContext.js';
	import {
		EFFECTIVE_READING_PANE_CONTEXT_KEY,
		type EffectiveReadingPaneContext
	} from '#lib/mail/readingPaneContext.js';
	import { cn } from '#lib/utils.js';
	import { badgeVariants } from '#lib/components/ui/badge/index.js';
	import { buttonVariants } from '#lib/components/ui/button/index.js';

	let { children } = $props();

	let innerWidth = $state(1200);

	const accountId = $derived(Number(page.params.accountId ?? '0'));
	const folderName = $derived(decodeURIComponent(page.params.folderName ?? ''));
	const stableId = $derived(page.params.stableId ? decodeURIComponent(page.params.stableId) : null);

	const grouped = $derived($messageGrouping === 'grouped');

	// One-shot bookkeeping for the folder-switch announcement, not reactive state.
	let lastLoadedContext = '';

	$effect(() => {
		if (!Number.isInteger(accountId) || accountId <= 0 || !folderName) return;
		if ($accountsState.status !== 'ready') return;
		if (!$accountsState.accounts.some((account) => account.id === accountId)) {
			void goto(resolve('/'), { replace: true });
			return;
		}

		setActiveAccount(accountId);
		// So Ctrl+1, Esc out of the composer and the account switch come back here.
		rememberFolder(accountId, folderName);

		/*
		 * Switching folder/account (or the grouping mode) keeps focus on the
		 * sidebar item while the list swaps underneath, so the reload is
		 * otherwise silent for a screen reader — announce the loaded page once.
		 * The initial load stays quiet (route entry is already announced via
		 * focus handling). The grouping flag is part of the context key so
		 * toggling it reloads the now-active store.
		 */
		const contextKey = `${accountId}:${folderName}:${grouped ? 'grouped' : 'flat'}`;
		const isContextSwitch = lastLoadedContext !== '' && lastLoadedContext !== contextKey;
		lastLoadedContext = contextKey;

		// The loader discards stale results; only announce (once) when the loaded
		// page really belongs to the folder this effect run asked for.
		if (grouped) {
			const state = get(conversationsState);
			if (
				state.status === 'ready' &&
				state.context.accountId === accountId &&
				state.context.folderName === folderName
			) {
				return;
			}
			void loadConversationsPage(accountId, folderName).then(() => {
				const snapshot = get(conversationsState);
				if (snapshot.status !== 'ready') return;
				if (snapshot.context.accountId !== accountId || snapshot.context.folderName !== folderName)
					return;
				if (isContextSwitch) announcePolite(messagesPageInfo(get(_), snapshot.page));
			});
		} else {
			const state = get(messagesState);
			if (
				state.status === 'ready' &&
				state.context.accountId === accountId &&
				state.context.folderName === folderName
			) {
				return;
			}
			void loadPage(accountId, folderName).then(() => {
				const snapshot = get(messagesState);
				if (snapshot.status !== 'ready') return;
				if (snapshot.context.accountId !== accountId || snapshot.context.folderName !== folderName)
					return;
				if (isContextSwitch) announcePolite(messagesPageInfo(get(_), snapshot.page));
			});
		}
	});

	$effect(() => {
		if (!stableId) {
			clearSelection();
		}
	});

	const folderLabel = $derived.by(() => {
		const folder = $folders.find((f) => f.folderRef === folderName);
		return folder ? toFolderLabel(folder, $_) : folderName;
	});

	const effectiveReadingPane = $derived.by(() => {
		if ($readingPane === 'right' && innerWidth < 900) return 'off';
		if ($readingPane === 'bottom' && innerWidth < 600) return 'off';
		return $readingPane;
	});

	// MessageList adjusts its keyboard model to the effective pane mode (see
	// readingPaneContext.ts) — same pattern as the message heading below.
	const readingPaneContext = $state<EffectiveReadingPaneContext>({ pane: 'off' });
	setContext<EffectiveReadingPaneContext>(EFFECTIVE_READING_PANE_CONTEXT_KEY, readingPaneContext);

	$effect(() => {
		readingPaneContext.pane = effectiveReadingPane;
	});

	const hasDetailRoute = $derived(Boolean(stableId));
	const folderEntry = $derived($folders.find((folder) => folder.folderRef === folderName));
	const unreadCount = $derived(folderEntry?.unreadCount ?? 0);
	const unreadText = $derived($_('nav.unreadBadge', { values: { count: unreadCount } }));

	/*
	 * Off mode with an open message: the detail is the dominant page
	 * content, so we promote the message subject to `<h1>` and demote the
	 * folder in the top bar to a breadcrumb-style back link. In split
	 * modes the folder stays `<h1>`.
	 */
	const detailIsOffMode = $derived(hasDetailRoute && effectiveReadingPane === 'off');

	const messageHeading = $state<MessageHeadingContext>({
		level: 2,
		showBackButton: true
	});
	setContext<MessageHeadingContext>(MESSAGE_HEADING_CONTEXT_KEY, messageHeading);

	$effect(() => {
		messageHeading.level = detailIsOffMode ? 1 : 2;
		messageHeading.showBackButton = !detailIsOffMode;
	});

	const folderHref = $derived(
		resolve('/mail/[accountId]/[folderName]', {
			accountId: String(accountId),
			folderName: encodeURIComponent(folderName)
		})
	);

	function handleBackToFolder(event: MouseEvent) {
		// A modified click is not the plain "go back" gesture this handler is
		// for; leave those to the default link handling.
		if (event.defaultPrevented || event.ctrlKey || event.metaKey || event.shiftKey || event.altKey)
			return;
		event.preventDefault();
		void closeCurrentMessageDetail({ restoreFocus: true });
	}

	function panePlaceholderClass() {
		return cn(
			'flex items-center justify-center p-8 text-sm text-muted-foreground',
			effectiveReadingPane === 'bottom' ? 'border-t border-border' : ''
		);
	}
</script>

<svelte:head>
	<title>
		{hasDetailRoute
			? $_('detail.pageTitle')
			: $_('detail.folderPageTitle', { values: { folder: folderLabel } })}
	</title>
</svelte:head>

<svelte:window bind:innerWidth />

<!--
	The list is chrome only while a message is open: with no detail route it is
	the content, and printing it is the reasonable thing to do. `contents` keeps
	the wrapper out of the pane's layout.
-->
{#snippet folderList()}
	<div class="contents" data-print={hasDetailRoute ? 'chrome' : null}>
		{#if grouped}
			<ConversationList />
		{:else}
			<MessageList />
		{/if}
	</div>
{/snippet}

<div class="flex flex-1 flex-col overflow-hidden bg-background">
	<!-- `bg-muted/20`, the same bar fill as every other strip above a list. -->
	<div
		data-print="chrome"
		class="flex items-center gap-3 border-b border-border bg-muted/20 px-3 py-2"
	>
		<div class="flex min-w-0 shrink-0 items-center pr-1">
			{#if detailIsOffMode}
				<!--
					Same closing path as Esc and the split-mode Back button, so the
					visible way back restores focus to the row the message was
					opened from instead of dropping the user on <main>. The href
					stays real (semantics, SSR, middle-click safety) — the handler
					only takes over the in-app case.

					Outlined and in the foreground colour, with the whole phrase on
					screen: as a muted ghost button reading only the folder name,
					testers did not see it as the way back.
				-->
				<a
					href={folderHref}
					onclick={handleBackToFolder}
					class={cn(
						buttonVariants({ variant: 'outline', size: 'sm' }),
						'min-w-0 truncate font-medium text-foreground'
					)}
				>
					<span aria-hidden="true">←</span>
					<span class="truncate">
						{$_('detail.backToFolder', { values: { folder: folderLabel } })}
					</span>
				</a>
			{:else}
				<!--
					Two things keep a reader's cursor on this heading when focus
					lands on it, both heard with JAWS on 2026-09-22, which parked
					its cursor on the start of <main> without either (NVDA did
					not). The name is the heading's own text, not an aria-label
					over hidden content: JAWS puts its cursor on the text of the
					focused element, and a heading whose text is all aria-hidden
					has none. And the heading is keyed by account and folder:
					SvelteKit reuses this layout for every folder, and a heading
					focused again after its text changed, as a folder switch from
					the palette did, left JAWS on <main> too. The count is read
					from the sr-only text; the badge only shows it. That text brings
					its own space: markup drops the one between the two, and browse
					mode read "Inbox3 unread".
				-->
				{#key `${accountId}:${folderName}`}
					<h1 class="flex min-w-0 items-baseline gap-2 px-2 text-lg font-semibold text-foreground">
						<span class="truncate">{folderLabel}</span>
						{#if unreadCount > 0}
							<span class="sr-only whitespace-pre">{` ${unreadText}`}</span>
							<span class={badgeVariants({ kind: 'count' })} aria-hidden="true">
								{unreadCount}
							</span>
						{/if}
					</h1>
				{/key}
			{/if}
		</div>
	</div>

	{#if effectiveReadingPane === 'right'}
		<SplitPane
			orientation="vertical"
			storageKey={SPLIT_SIZE_KEYS.right}
			initialPercent={LIST_SIZE_PERCENT.default.right}
			ariaLabel={$_('settings.appearance.splitPane.vertical')}
		>
			{#snippet first()}
				{@render folderList()}
			{/snippet}

			{#snippet second()}
				{#if hasDetailRoute}
					{@render children()}
				{:else}
					<div class={panePlaceholderClass()}>{$_('settings.appearance.readingPane.empty')}</div>
				{/if}
			{/snippet}
		</SplitPane>
	{:else if effectiveReadingPane === 'bottom'}
		<SplitPane
			orientation="horizontal"
			storageKey={SPLIT_SIZE_KEYS.bottom}
			initialPercent={LIST_SIZE_PERCENT.default.bottom}
			ariaLabel={$_('settings.appearance.splitPane.horizontal')}
		>
			{#snippet first()}
				{@render folderList()}
			{/snippet}

			{#snippet second()}
				{#if hasDetailRoute}
					{@render children()}
				{:else}
					<div class={panePlaceholderClass()}>{$_('settings.appearance.readingPane.empty')}</div>
				{/if}
			{/snippet}
		</SplitPane>
	{:else if hasDetailRoute}
		{@render children()}
	{:else}
		{@render folderList()}
	{/if}
</div>

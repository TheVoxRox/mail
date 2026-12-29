<script lang="ts">
	import { page } from '$app/state';
	import { resolve } from '$app/paths';
	import { goto } from '$app/navigation';
	import { get } from 'svelte/store';
	import { accountsState, activeAccount } from '#lib/stores/accounts.js';
	import { folders, foldersState } from '#lib/stores/folders.js';
	import { failingSyncAccounts } from '#lib/stores/syncHealth.js';
	import { syncingAccountIds } from '#lib/stores/manualSync.js';
	import { toErrorMessage } from '#lib/api/errors.js';
	import { syncCurrentAccount } from '#lib/mail/actions.js';
	import ErrorRemedyLink from '#lib/components/ErrorRemedyLink.svelte';
	import SearchBar from '#lib/components/SearchBar.svelte';
	import AccountSwitcher from '#lib/components/AccountSwitcher.svelte';
	import FolderActionsMenu from '#lib/components/sidebar/FolderActionsMenu.svelte';
	import Icon from '#lib/components/Icon.svelte';
	import { Button } from '#lib/components/ui/button/index.js';
	import { SidebarNavItem, sidebarNavBadge } from '#lib/components/ui/sidebar-nav-item/index.js';
	import { SidebarSection } from '#lib/components/ui/sidebar-section/index.js';
	import { SidebarShell } from '#lib/components/ui/sidebar-shell/index.js';
	import { Surface } from '#lib/components/ui/surface/index.js';
	import { _ } from '#lib/i18n/index.js';
	import { folderLabel } from '#lib/mail/folderLabel.js';
	import { folderTree, type FolderNode } from '#lib/mail/folderTree.js';
	import type { FolderResponse } from '#lib/types.js';

	function folderHref(folder: FolderResponse): string {
		const acc = get(activeAccount);
		if (!acc) return resolve('/');
		return resolve('/mail/[accountId]/[folderName]', {
			accountId: String(acc.id),
			folderName: encodeURIComponent(folder.folderRef)
		});
	}

	/*
	 * The folder's own segment, or a page below it (a message), and nothing
	 * longer: a subfolder's encoded ref starts with its parent's ("Projekty" and
	 * "Projekty%2F2024"), and a bare prefix test marked the parent current too.
	 */
	function isActive(folder: FolderResponse): boolean {
		const acc = get(activeAccount);
		if (!acc) return false;
		const pathname = page.url.pathname;
		const folderPath = resolve('/mail/[accountId]/[folderName]', {
			accountId: String(acc.id),
			folderName: encodeURIComponent(folder.folderRef)
		});
		return pathname === folderPath || pathname.startsWith(`${folderPath}/`);
	}

	/*
	 * "Is a sync running" is not this component's to decide: the endpoint
	 * returns 202 and the pass finishes minutes later, so the answer arrives on
	 * the notification stream as `sync_cycle_completed`. The store holds it;
	 * the button only reads it.
	 */
	const syncing = $derived(
		$activeAccount != null && $syncingAccountIds.includes($activeAccount.id)
	);

	/*
	 * The same path as Ctrl+M and the palette command. A press while the pass
	 * runs stays silent here: the button already says "Synchronising…" and is
	 * aria-disabled, so it is not the press the shared refusal speaks for.
	 */
	function handleSync() {
		if (!get(activeAccount) || syncing) return;
		void syncCurrentAccount();
	}

	function openCompose() {
		void goto(resolve('compose'));
	}

	const accountSettingsHref = resolve('settings/accounts');

	const folderNodes = $derived(folderTree($folders));
</script>

<!--
	A subfolder sits in a list nested in its parent's item. The nesting is the
	hierarchy for a screen reader: entering the inner list is announced, and in
	browse mode with its nesting level, while each folder stays a link in the
	tab order as before. The indent is the same fact for the eye. Chosen with the
	maintainer over a tree (one tab stop, arrow keys, and expand/collapse it
	would call for) and over a flat list naming the parent in a description.
-->
{#snippet folderItems(nodes: FolderNode[])}
	{#each nodes as { folder, subfolders } (folder.folderRef)}
		{const active = $derived(isActive(folder))}
		<li>
			<!-- Folders are navigation targets, so render real links (href),
			     consistent with the app rail — not buttons inside a <nav>. -->
			<SidebarNavItem href={folderHref(folder)} {active}>
				{folderLabel(folder, $_)}

				{#snippet badge()}
					{#if folder.unreadCount > 0}
						<span
							class={sidebarNavBadge}
							aria-label={$_('nav.unreadBadge', { values: { count: folder.unreadCount } })}
						>
							{folder.unreadCount}
						</span>
					{/if}
				{/snippet}
			</SidebarNavItem>
			{#if subfolders.length > 0}
				<ul role="list" class="mt-1 space-y-1 ps-4">
					{@render folderItems(subfolders)}
				</ul>
			{/if}
		</li>
	{/each}
{/snippet}

{#snippet header()}
	<h2 class="text-base font-semibold">{$_('workspace.mail')}</h2>

	{#if $accountsState.status === 'ready' && $accountsState.accounts.length > 0}
		<div class="mt-3">
			<AccountSwitcher />
		</div>
	{/if}

	<Button size="lg" class="mt-3 w-full justify-start shadow-sm" onclick={openCompose}>
		<Icon name="pencil-square" />
		<span class="flex-1 text-left">{$_('nav.compose')}</span>
		<kbd class="text-caption font-medium text-primary-foreground/80"> Ctrl+N </kbd>
	</Button>

	{#if $activeAccount}
		<div class="mt-3">
			<SearchBar />
		</div>
	{/if}
{/snippet}

{#snippet footer()}
	<!--
		After the folders, and outside their <nav>, which holds links to folders
		only: the maintainer's choice, so that Tab goes from the search straight
		to them. A heading and a list as in the contacts pane: H jumps to the
		group, and a screen reader in browse mode reads each control on a line of
		its own, where it used to run them together. Unlike there, the group stays
		in the footer, so a long folder list does not scroll Sync out of sight.

		In a low window, which is also what zooming in makes of a tall one, the
		heading is hidden from the eye alone: at 640 × 400 it took one of the
		three folders the list had room for.
	-->
	<SidebarSection
		id="mail-sidebar-actions"
		label={$_('nav.actionsSection')}
		class="relative"
		labelClass="[@media(max-height:32rem)]:sr-only"
	>
		<ul role="list" class="space-y-1">
			{#if $activeAccount}
				<li>
					<FolderActionsMenu accountId={$activeAccount.id} current={$folders.find(isActive)} />
				</li>
			{/if}

			<!--
				A standing sync failure has to be visible where the user notices the
				symptom — mail not arriving — not only in Settings → Accounts. It sits
				next to the Sync button because that is the control it is about. A real
				control, never a decorative icon: the same mouse-only trap the expand
				toggle fell into (#221).

				Amber, not red: a sync that stopped working is a degraded state the user
				can act on, not a destructive one. (The red text token exists too —
				--destructive-foreground — this is a semantic choice, not a contrast
				workaround.)
			-->
			{#if $failingSyncAccounts.length > 0}
				<li>
					<!--
						A link: it takes the user to the accounts page, which exists whether or
						not a sync is failing. That it also reports a state does not make it an
						action — nothing happens here but the navigation.
					-->
					<Button
						variant="ghost"
						size="lg"
						href={accountSettingsHref}
						class="w-full justify-start text-warning-foreground hover:text-warning-foreground"
					>
						<Icon name="exclamation-triangle" />
						<span class="flex-1 truncate text-left">
							{$failingSyncAccounts.length === 1
								? $_('nav.syncProblem', { values: { account: $failingSyncAccounts[0].email } })
								: $_('nav.syncProblemMultiple', {
										values: { count: $failingSyncAccounts.length }
									})}
						</span>
					</Button>
				</li>
			{/if}

			<li>
				<!--
					aria-disabled, never disabled: this button disables *itself* on activation,
					and disabling the focused element drops focus to <body> without firing a
					focus event — the user presses Sync and is nowhere, with the button gone
					from the tab order for the whole pass (up to the three-minute cap). Staying
					focusable is also what makes aria-busy worth setting. `handleSync` already
					refuses a press while syncing, so the attribute is the only guard needed;
					`buttonVariants` styles aria-disabled like disabled, same as the contact
					list's Compose button.
				-->
				<Button
					variant="ghost"
					size="lg"
					onclick={handleSync}
					aria-disabled={syncing || !$activeAccount ? 'true' : undefined}
					aria-busy={syncing ? 'true' : 'false'}
					class="w-full justify-start"
				>
					<Icon name="arrow-path" />
					<span>{syncing ? $_('nav.syncing') : $_('nav.sync')}</span>
				</Button>
			</li>
		</ul>
	</SidebarSection>
{/snippet}

<!--
	region root + inner nav: the header hosts a search landmark, which must not
	nest inside <nav>. The folder list is the actual navigation, so it gets its
	own <nav> (contentNavLabel) as a sibling of the search; the SidebarSection
	below must not double it with a region landmark of the same name.
-->
<SidebarShell
	label={$_('workspace.mailSidebarLabel')}
	contentNavLabel={$_('nav.foldersSection')}
	{header}
	{footer}
	headerClass="px-4 py-4"
	contentClass="p-2.5"
>
	<SidebarSection id="mail-sidebar-folders" label={$_('nav.foldersSection')}>
		{#if !$activeAccount}
			<Surface variant="subtle" padding="sm" class="border-sidebar-border bg-background/80">
				<p class="text-sm text-muted-foreground">{$_('nav.noActiveAccount')}</p>
			</Surface>
		{:else}
			<ul role="list" class="space-y-1">
				{#if $foldersState.status === 'loading'}
					<li class="px-3 py-2 text-xs text-muted-foreground">{$_('nav.foldersLoading')}</li>
				{:else if $foldersState.status === 'error'}
					<li>
						<!--
							Not a live region. This is ambient panel state, not an event: the
							thing that just happened is already announced by the sync failure
							toast, which names the account and is the one place the failure is
							reported once. As role="alert" it was assertive, so every failed
							pass interrupted whatever was being read to repeat the same backend
							sentence — measured during an NVDA session on 2026-09-03, where it
							was read out in full down to the port number. Same call as the
							blocked-remote-images banner: dropping the announcement costs
							nothing, because reachability is what the panel state is for.
						-->
						<Surface variant="danger" padding="sm">
							<p class="text-sm">{toErrorMessage($foldersState.error)}</p>
							<ErrorRemedyLink error={$foldersState.error} class="mt-2" />
						</Surface>
					</li>
				{:else}
					{@render folderItems(folderNodes)}
				{/if}
			</ul>
		{/if}
	</SidebarSection>
</SidebarShell>

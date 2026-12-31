<script lang="ts">
	import { resolve } from '$app/paths';
	import { goto } from '$app/navigation';
	import { accountsState } from '#lib/stores/accounts.js';
	import { confirmAndDeleteAccount } from '#lib/accounts/deleteAccount.js';
	import { reauthAccount } from '#lib/accounts/reauthAccount.js';
	import { toErrorMessage } from '#lib/api/errors.js';
	import Icon from '#lib/components/Icon.svelte';
	import { badgeVariants } from '#lib/components/ui/badge/index.js';
	import { ListRow } from '#lib/components/ui/list-row/index.js';
	import { PageShell } from '#lib/components/ui/page-shell/index.js';
	import { StateMessage } from '#lib/components/ui/state-message/index.js';
	import { Surface } from '#lib/components/ui/surface/index.js';
	import { Button } from '#lib/components/ui/button/index.js';
	import { _ } from '#lib/i18n/index.js';
	import type { AccountResponse } from '#lib/types.js';

	let deletingId = $state<number | null>(null);
	let reauthingId = $state<number | null>(null);
	let errorMessage = $state('');

	function cleanAccountName(account: AccountResponse): string {
		const stripped = account.accountName
			.replace(/\S+@\S+\.\S+/g, '')
			.replace(/[\s:,\-–—]+$/u, '')
			.replace(/^[\s:,\-–—]+/u, '')
			.trim();
		const normalized = stripped.toLowerCase();
		const email = account.email.toLowerCase();
		const localPart = email.split('@')[0] ?? '';
		return !stripped || normalized === email || normalized === localPart ? '' : stripped;
	}

	function accountTitle(account: AccountResponse): string {
		return cleanAccountName(account) || account.displayName?.trim() || account.email;
	}

	function shouldShowEmail(account: AccountResponse): boolean {
		return accountTitle(account).toLowerCase() !== account.email.toLowerCase();
	}

	function shouldShowProvider(account: AccountResponse): boolean {
		const provider = account.providerName?.trim();
		if (!provider) return true;
		return provider.toLowerCase() !== accountTitle(account).toLowerCase();
	}

	/*
	 * `active` is the administrative "synchronize this account" checkbox from the
	 * edit form, not a health state, and `requiresReauth` is only ever written for
	 * OAuth2 accounts (ImapConnectionManager#persistentAuthenticationFailure). A
	 * password account whose login the server rejects therefore used to sit here
	 * badged green "Active" with the failure relegated to the small print below —
	 * the standing error has to reach the badge too.
	 */
	function accountStatusLabel(account: AccountResponse): string {
		if (account.requiresReauth) return $_('accounts.statusRequiresReauth');
		if (account.lastErrorCode) return $_('accounts.statusError');
		return account.active ? $_('accounts.statusActive') : $_('accounts.statusInactive');
	}

	function accountStatusClass(account: AccountResponse): string {
		if (account.requiresReauth) return badgeVariants({ tone: 'warning' });
		if (account.lastErrorCode) return badgeVariants({ tone: 'danger' });
		if (!account.active) return badgeVariants({ tone: 'neutral' });
		return badgeVariants({ tone: 'success' });
	}

	/*
	 * A sign-in that succeeded takes the button that started it away, and focus
	 * with it, while the user is still in the browser. They came back to a page
	 * with focus on <body>: a screen reader read out a blank document, and Tab
	 * began at the top. Focus goes to the row's next control instead. The list is
	 * refreshed in place, so the row is the same one.
	 */
	let held: Element | null = null;

	$effect.pre(() => {
		void $accountsState;
		held = document.activeElement;
	});

	$effect(() => {
		void $accountsState;
		const lost = held;
		held = null;
		if (!lost || lost.isConnected || document.activeElement !== document.body) return;
		const accountId = lost.getAttribute('data-reauth-account');
		if (accountId) document.getElementById(`account-edit-${accountId}`)?.focus();
	});

	async function handleReauth(account: AccountResponse) {
		if (!account.oauth2Provider) return;
		reauthingId = account.id;
		errorMessage = '';
		try {
			await reauthAccount(account);
		} catch (err) {
			errorMessage = toErrorMessage(err);
		} finally {
			reauthingId = null;
		}
	}

	async function handleDelete(id: number, label: string) {
		deletingId = id;
		errorMessage = '';
		try {
			await confirmAndDeleteAccount(id, label);
		} catch (err) {
			errorMessage = toErrorMessage(err);
		} finally {
			deletingId = null;
		}
	}
</script>

<svelte:head>
	<title>{$_('accounts.listPageTitle')}</title>
</svelte:head>

<!--
	No page description, here or on the edit page. It promised "management of
	synchronisation" where the page offers one checkbox that turns it on or off,
	and the heading says what the page is for.
-->
<PageShell title={$_('accounts.heading')} contentClass="max-w-4xl space-y-4">
	{#snippet actions()}
		<Button size="sm" onclick={() => goto(resolve('settings/accounts/new'))}>
			<Icon name="plus" />{$_('accounts.addAccount')}
		</Button>
	{/snippet}

	{#if errorMessage}
		<Surface variant="danger" padding="sm">
			<p class="text-sm" role="alert">{errorMessage}</p>
		</Surface>
	{/if}

	<Surface as="section" variant="list" padding="none">
		{#if $accountsState.status === 'loading'}
			<StateMessage>{$_('settings.accounts.loading')}</StateMessage>
		{:else if $accountsState.status === 'error'}
			<StateMessage variant="error">{toErrorMessage($accountsState.error)}</StateMessage>
		{:else if $accountsState.status === 'ready'}
			{#if $accountsState.accounts.length === 0}
				<div class="space-y-3 p-6">
					<div class="space-y-1">
						<h2 class="text-sm font-semibold text-foreground">{$_('accounts.emptyHeading')}</h2>
						<p class="max-w-xl text-sm text-muted-foreground">{$_('accounts.emptyDescription')}</p>
					</div>

					<Button size="sm" onclick={() => goto(resolve('settings/accounts/new'))}>
						<Icon name="plus" />
						{$_('accounts.addFirstAccount')}
					</Button>
				</div>
			{:else}
				<ul class="divide-y divide-border">
					{#each $accountsState.accounts as account (account.id)}
						<ListRow align="center" class="gap-4">
							<div class="flex min-w-0 items-start gap-3">
								<div
									class="mt-0.5 flex size-9 shrink-0 items-center justify-center rounded-md border border-border bg-muted/40 text-muted-foreground"
								>
									<Icon name="user-circle" size={20} />
								</div>
								<div class="min-w-0 flex-1">
									<div class="flex min-w-0 flex-wrap items-center gap-2">
										<p class="min-w-0 truncate font-medium text-foreground">
											{accountTitle(account)}
										</p>
										<span class={accountStatusClass(account)}>
											{accountStatusLabel(account)}
										</span>
									</div>
									{#if shouldShowEmail(account)}
										<p class="mt-0.5 truncate text-xs text-muted-foreground">{account.email}</p>
									{/if}
									{#if shouldShowProvider(account)}
										<p class="mt-1 truncate text-xs text-muted-foreground">
											{account.providerName ?? $_('accounts.noProvider')}
										</p>
									{/if}
								</div>
							</div>
							{#if account.lastError}
								<p class="mt-1 text-xs text-destructive-foreground">{account.lastError}</p>
							{/if}

							{#snippet actions()}
								{#if account.requiresReauth && account.oauth2Provider}
									<Button
										variant="default"
										size="xs"
										onclick={() => handleReauth(account)}
										aria-disabled={reauthingId === account.id}
										data-reauth-account={account.id}
									>
										{reauthingId === account.id
											? $_('accounts.reauthStarting')
											: $_('accounts.reauth')}
									</Button>
								{/if}
								<!--
									A link: it opens an account that exists, at its own route.
									The add-account control above stays a button — it makes one.
									Same line the contacts row and the search results draw.
								-->
								<Button
									id={`account-edit-${account.id}`}
									variant="outline"
									size="xs"
									href={resolve('/settings/accounts/[id]', { id: String(account.id) })}
								>
									{$_('accounts.edit')}
								</Button>
								<Button
									variant="destructive"
									size="xs"
									onclick={() => handleDelete(account.id, account.accountName)}
									aria-disabled={deletingId === account.id}
								>
									{deletingId === account.id ? $_('accounts.deleting') : $_('accounts.delete')}
								</Button>
							{/snippet}
						</ListRow>
					{/each}
				</ul>
			{/if}
		{/if}
	</Surface>
</PageShell>

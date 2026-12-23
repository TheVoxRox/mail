<script lang="ts">
	/**
	 * What can be done with the folders of the account (#973): a new one, and
	 * for the folder on screen a new one inside it, another name, and deleting
	 * it. One menu for the whole pane, ahead of the folders, rather than one per
	 * folder, which would double the pane's Tab stops. It is here and not in the
	 * list's toolbar because an empty folder has no list, and a new folder is
	 * empty.
	 *
	 * Each item names its folder, so the menu says what it acts on without the
	 * user having to know which folder is open.
	 */
	import { DropdownMenu } from 'bits-ui';
	import Icon from '#lib/components/Icon.svelte';
	import { Button } from '#lib/components/ui/button/index.js';
	import { MenuContent, menuItemVariants } from '#lib/components/ui/menu/index.js';
	import { _ } from '#lib/i18n/index.js';
	import {
		canChangeFolder,
		canHoldNewFolder,
		createFolder,
		deleteFolder,
		deletingFolder,
		renameFolder
	} from '#lib/mail/folderChanges.js';
	import { folderLabel } from '#lib/mail/folderLabel.js';
	import type { FolderResponse } from '#lib/types.js';

	interface Props {
		accountId: number;
		/** The folder on screen, when one is. */
		current: FolderResponse | undefined;
	}

	let { accountId, current }: Props = $props();

	let open = $state(false);
	const values = $derived({ folder: current ? folderLabel(current, $_) : '' });
</script>

<!--
	aria-disabled, never disabled, while a folder is being deleted: focus is on
	this button then, and disabling it would drop focus to <body>.
-->
<DropdownMenu.Root bind:open={() => open, (next) => (open = next && !$deletingFolder)}>
	<DropdownMenu.Trigger>
		{#snippet child({ props })}
			<Button
				{...props}
				variant="ghost"
				size="sm"
				class="w-full justify-start data-[state=open]:bg-muted"
				aria-disabled={$deletingFolder ? 'true' : undefined}
				aria-busy={$deletingFolder ? 'true' : undefined}
			>
				<Icon name="folder" />
				<span class="flex-1 text-left">
					{$deletingFolder ? $_('folders.deleting') : $_('folders.menu')}
				</span>
				<Icon name="chevron-down" size={14} />
			</Button>
		{/snippet}
	</DropdownMenu.Trigger>
	<!-- The items name the folder, whose name can take 255 characters. -->
	<MenuContent label={$_('folders.menu')} width="md" class="max-w-96 wrap-anywhere">
		<DropdownMenu.Item class={menuItemVariants()} onSelect={() => createFolder(accountId, null)}>
			{$_('folders.menuCreate')}
		</DropdownMenu.Item>
		{#if canHoldNewFolder(current)}
			<DropdownMenu.Item
				class={menuItemVariants()}
				onSelect={() => createFolder(accountId, current)}
			>
				{$_('folders.menuCreateInside', { values })}
			</DropdownMenu.Item>
		{/if}
		{#if canChangeFolder(current)}
			<DropdownMenu.Item
				class={menuItemVariants()}
				onSelect={() => renameFolder(accountId, current)}
			>
				{$_('folders.menuRename', { values })}
			</DropdownMenu.Item>
			<DropdownMenu.Item
				class={menuItemVariants()}
				onSelect={() => void deleteFolder(accountId, current)}
			>
				{$_('folders.menuDelete', { values })}
			</DropdownMenu.Item>
		{/if}
	</MenuContent>
</DropdownMenu.Root>

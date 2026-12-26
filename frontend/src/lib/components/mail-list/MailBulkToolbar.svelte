<script lang="ts" module>
	/** The action currently running; the whole bar is unavailable while one is. */
	export type BulkAction = 'read' | 'unread' | 'delete' | 'move' | 'print' | 'empty';
</script>

<script lang="ts">
	/**
	 * The bulk-action bar above a mail list: the select-all box, what is
	 * selected, and the Delete / Mark read / Move / Print actions.
	 *
	 * Shared by the flat list (MessageList) and the conversation-grouped one
	 * (ConversationList). The two disagree only on how a selection is counted —
	 * messages there, conversations plus individually ticked members here —
	 * which is why the summary arrives as ready text instead of a number.
	 * Everything they do agree on lives here: the toolbar role, the labels, the
	 * tri-state checkbox and the rule that an action in flight makes the rest
	 * unavailable. A change to the bar can no longer land in one list and miss
	 * the other.
	 *
	 * The menus' open state and the select-all element are internal — nothing
	 * outside reads them.
	 *
	 * In the trash and the junk folder the bar also empties the folder (#1078),
	 * at its right end, with or without a selection, as Outlook on the web
	 * offers it above the list. It acts on the whole folder rather than on
	 * what is ticked, so it does not wait for a selection like the others.
	 */
	import { tick } from 'svelte';
	import { DropdownMenu, Toolbar } from 'bits-ui';
	import { MenuContent, menuItemVariants } from '#lib/components/ui/menu/index.js';
	import Icon from '#lib/components/Icon.svelte';
	import MoveTargetMenuItems from '#lib/components/MoveTargetMenuItems.svelte';
	import { Button, buttonVariants } from '#lib/components/ui/button/index.js';
	import {
		nativeChoiceClass,
		nativeChoiceControlClass
	} from '#lib/components/ui/native-control/index.js';
	import { _ } from '#lib/i18n/index.js';
	import { cn } from '#lib/utils.js';
	import type { EmptyFolderAction } from '#lib/mail/emptyFolder.js';
	import type { FolderResponse } from '#lib/types.js';

	interface Props {
		/** Every row of the page is selected. */
		allSelected: boolean;
		/** Some but not all — the native tri-state box, which reads as "mixed". */
		someSelected: boolean;
		/** Whether there is anything to act on; the actions render only then. */
		hasSelection: boolean;
		/** What the bar reports as selected, already formatted by the caller. */
		summary: string;
		busy: BulkAction | null;
		/** Usually `moveTargetsFor($folders, <current folder>)`; empty disables Move. */
		moveTargets: readonly FolderResponse[];
		/** Failure of the last action, rendered as an alert on its own row. */
		error?: string | null;
		/** Set in the trash and the junk folder only. */
		emptyAction?: EmptyFolderAction | null;
		onSelectAll: (checked: boolean) => void;
		onClear: () => void;
		onDelete: () => void;
		onMarkSeen: (seen: boolean) => void;
		onMoveTo: (folderRef: string) => void;
		onPrint: () => void;
	}

	let {
		allSelected,
		someSelected,
		hasSelection,
		summary,
		busy,
		moveTargets,
		error = null,
		emptyAction = null,
		onSelectAll,
		onClear,
		onDelete,
		onMarkSeen,
		onMoveTo,
		onPrint
	}: Props = $props();

	const uid = $props.id();
	const selectAllId = `${uid}-select-all`;

	let seenMenuOpen = $state(false);
	let moveMenuOpen = $state(false);
	let selectAllInput = $state<HTMLInputElement | null>(null);

	/*
	 * An action in flight makes the bar unavailable with aria-disabled, never
	 * with disabled. The control that started the action is the one holding
	 * focus, and disabling a focused element drops focus to <body> without an
	 * event: the user pressed Print selected and was nowhere, through the fetch,
	 * the print dialog and after it, with nothing to bring focus back because no
	 * navigation happened. Same reasoning as the Sync button in MailSidebar.
	 * aria-disabled keeps the control in the focus order and still tells a
	 * screen reader it is unavailable, so the bar itself refuses a press while
	 * busy — the lists behind it do not all check, and a print in progress is
	 * not their own action to know about.
	 */
	const idle = $derived(busy === null);

	/** With nothing on the page to select, the box must not stay ticked. */
	async function selectAllFrom(box: HTMLInputElement): Promise<void> {
		onSelectAll(box.checked);
		await tick();
		box.checked = allSelected;
	}
	const noMoveTarget = $derived(moveTargets.length === 0);

	function whenIdle<A extends unknown[]>(action: (...args: A) => void): (...args: A) => void {
		return (...args) => {
			if (busy === null) action(...args);
		};
	}

	// A menu cannot open while the bar is busy; closing it always goes through.
	function menuOpenSetter(set: (open: boolean) => void): (open: boolean) => void {
		return (open) => set(open && busy === null);
	}
	const setSeenMenuOpen = menuOpenSetter((open) => (seenMenuOpen = open));
	const setMoveMenuOpen = menuOpenSetter((open) => (moveMenuOpen = open));

	// The native tri-state, which a screen reader hears as "mixed". Never as
	// `aria-checked` beside it: ARIA in HTML forbids that attribute on a native
	// checkbox, whose state is the input's own.
	$effect(() => {
		if (selectAllInput) selectAllInput.indeterminate = someSelected;
	});
</script>

<!--
	bits-ui's Toolbar gives the WAI-ARIA toolbar keyboard: one Tab stop, the
	left and right arrows between the controls (wrapping), Home and End. Every
	control is a Toolbar.Button, the menu triggers through their child snippet.
-->
<Toolbar.Root
	aria-label={$_('messages.bulkToolbarLabel')}
	class="flex min-h-11 flex-wrap items-center gap-2 border-b border-border/80 bg-muted/20 px-3 py-2"
>
	<label for={selectAllId} class={cn(nativeChoiceClass, 'text-xs text-muted-foreground')}>
		<Toolbar.Button id={selectAllId}>
			{#snippet child({ props })}
				<!--
					Toolbar.Button calls anything but a <button> role="button", which
					would hide the box from a screen reader; the native checkbox keeps
					its own role, and with it the checked and mixed states.
				-->
				<input
					{...props}
					bind:this={selectAllInput}
					type="checkbox"
					role={undefined}
					class={nativeChoiceControlClass}
					checked={allSelected}
					onchange={(event) => void selectAllFrom(event.currentTarget as HTMLInputElement)}
				/>
			{/snippet}
		</Toolbar.Button>
		<span>{$_('messages.selectAll')}</span>
	</label>

	{#if hasSelection}
		<span class="text-xs text-muted-foreground" role="status">
			{summary}
		</span>
		<Toolbar.Button>
			{#snippet child({ props })}
				<Button
					{...props}
					variant="ghost"
					size="xs"
					onclick={whenIdle(onClear)}
					aria-disabled={idle ? undefined : 'true'}
				>
					{$_('messages.clearSelection')}
				</Button>
			{/snippet}
		</Toolbar.Button>
		<Toolbar.Button>
			{#snippet child({ props })}
				<Button
					{...props}
					variant="destructive"
					size="xs"
					onclick={whenIdle(onDelete)}
					aria-disabled={idle ? undefined : 'true'}
					aria-busy={busy === 'delete' ? 'true' : undefined}
				>
					<Icon name="trash" />
					<span>{busy === 'delete' ? $_('messages.bulkDeleting') : $_('messages.bulkDelete')}</span>
				</Button>
			{/snippet}
		</Toolbar.Button>
		<DropdownMenu.Root bind:open={() => seenMenuOpen, setSeenMenuOpen}>
			<DropdownMenu.Trigger>
				{#snippet child({ props })}
					<Toolbar.Button
						{...props}
						class={cn(
							buttonVariants({ variant: 'outline', size: 'xs' }),
							'data-[state=open]:bg-muted'
						)}
						aria-disabled={idle ? undefined : 'true'}
						aria-busy={busy === 'read' || busy === 'unread' ? 'true' : undefined}
					>
						<Icon name="envelope" />
						<span>
							{busy === 'read' || busy === 'unread'
								? $_('messages.bulkMarkingRead')
								: $_('messages.bulkSeenMenu')}
						</span>
						<Icon name="chevron-down" size={16} />
					</Toolbar.Button>
				{/snippet}
			</DropdownMenu.Trigger>
			<MenuContent label={$_('messages.bulkSeenMenu')}>
				<DropdownMenu.Item class={menuItemVariants()} onSelect={whenIdle(() => onMarkSeen(true))}>
					{$_('messages.bulkMarkRead')}
				</DropdownMenu.Item>
				<DropdownMenu.Item class={menuItemVariants()} onSelect={whenIdle(() => onMarkSeen(false))}>
					{$_('messages.bulkMarkUnread')}
				</DropdownMenu.Item>
			</MenuContent>
		</DropdownMenu.Root>
		<DropdownMenu.Root bind:open={() => moveMenuOpen, setMoveMenuOpen}>
			<!--
				No move target is a lasting state, not an action in flight: that one
				stays disabled, and then without aria-disabled beside it while busy.
				ARIA in HTML (4.2) says not to put aria-disabled="true" on an element
				that already has `disabled`, which says the same thing natively.
			-->
			<DropdownMenu.Trigger disabled={noMoveTarget}>
				{#snippet child({ props })}
					<Toolbar.Button
						{...props}
						class={cn(
							buttonVariants({ variant: 'outline', size: 'xs' }),
							'data-[state=open]:bg-muted'
						)}
						aria-disabled={idle || noMoveTarget ? undefined : 'true'}
						aria-busy={busy === 'move' ? 'true' : undefined}
					>
						<Icon name="folder" />
						<span>{busy === 'move' ? $_('toolbar.moving') : $_('messages.bulkMove')}</span>
						<Icon name="chevron-down" size={16} />
					</Toolbar.Button>
				{/snippet}
			</DropdownMenu.Trigger>
			<MenuContent label={$_('messages.bulkMove')} scroll>
				<MoveTargetMenuItems targets={moveTargets} onMoveTo={whenIdle(onMoveTo)} />
			</MenuContent>
		</DropdownMenu.Root>
		<Toolbar.Button>
			{#snippet child({ props })}
				<Button
					{...props}
					variant="outline"
					size="xs"
					onclick={whenIdle(onPrint)}
					aria-disabled={idle ? undefined : 'true'}
					aria-busy={busy === 'print' ? 'true' : undefined}
				>
					<Icon name="printer" />
					<span>{busy === 'print' ? $_('messages.bulkPrinting') : $_('messages.bulkPrint')}</span>
				</Button>
			{/snippet}
		</Toolbar.Button>
	{/if}
	{#if emptyAction}
		<Toolbar.Button>
			{#snippet child({ props })}
				<Button
					{...props}
					variant="outline"
					size="xs"
					class="ml-auto"
					onclick={whenIdle(emptyAction.onEmpty)}
					aria-disabled={idle ? undefined : 'true'}
					aria-busy={busy === 'empty' ? 'true' : undefined}
				>
					<Icon name="trash" />
					<span>{busy === 'empty' ? $_('messages.emptyingFolder') : emptyAction.label}</span>
				</Button>
			{/snippet}
		</Toolbar.Button>
	{/if}
	{#if error}
		<p class="basis-full text-xs text-destructive-foreground" role="alert">{error}</p>
	{/if}
</Toolbar.Root>

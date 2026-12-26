<script lang="ts">
	import { folders } from '#lib/stores/folders.js';
	import { selectedMessage } from '#lib/stores/selectedMessage.js';
	import { moveMessages } from '#lib/mail/mailbox.js';
	import { moveTargetsFor } from '#lib/mail/moveTargets.js';
	import { toErrorMessage } from '#lib/api/errors.js';
	import { _ } from '#lib/i18n/index.js';
	import { buttonVariants } from '#lib/components/ui/button/index.js';
	import { DropdownMenu, Toolbar } from 'bits-ui';
	import { MenuContent } from '#lib/components/ui/menu/index.js';
	import Icon from '#lib/components/Icon.svelte';
	import MoveTargetMenuItems from '#lib/components/MoveTargetMenuItems.svelte';
	import { cn } from '#lib/utils.js';

	interface Props {
		stableId: string | null;
		size?: 'xs' | 'sm';
		compact?: boolean;
	}

	let { stableId, size = 'sm', compact = false }: Props = $props();

	let moving = $state(false);
	let moveError = $state<string | null>(null);
	let menuOpen = $state(false);

	/*
	 * The message's own folder, not the one a list shows: it is opened from the
	 * grouped view, where a conversation spans folders, and from search results.
	 */
	const openMessage = $derived($selectedMessage?.stableId === stableId ? $selectedMessage : null);
	const currentFolderRef = $derived(openMessage?.detail?.folderName ?? null);

	/*
	 * A move in flight makes the trigger aria-disabled, not disabled (#1055):
	 * the menu hands the focus back to the trigger as it closes on the chosen
	 * folder, and a trigger that then turned disabled dropped it to <body>,
	 * where a failed move left it. The menu refuses to open meanwhile, which
	 * aria-disabled alone would not do. No target and no message are lasting
	 * states and stay disabled, as on the bulk bar. The moment before the
	 * message's detail says which folder it is in is aria-disabled too: Ctrl+.
	 * changes the message with focus on this trigger. Only while that detail is
	 * on its way: once it has failed nothing more comes, and the message can be
	 * moved like it can be deleted. Its folder is unknown then, so every folder is
	 * offered, and the backend refuses the one it is in.
	 */
	const waiting = $derived(moving || (currentFolderRef === null && !openMessage?.error));

	function setMenuOpen(open: boolean): void {
		menuOpen = open && !waiting;
	}

	const moveTargets = $derived(moveTargetsFor($folders, currentFolderRef ?? ''));

	async function handleMoveTo(folderRef: string) {
		if (!stableId || waiting) return;
		moving = true;
		moveError = null;
		try {
			await moveMessages([stableId], folderRef);
		} catch (err) {
			moveError = toErrorMessage(err);
		} finally {
			moving = false;
		}
	}
</script>

<!--
	Rendered only inside MailToolbar's Toolbar.Root: the trigger is one of the
	toolbar's buttons, so the arrow keys reach it and it is no Tab stop of its
	own. Toolbar.Button needs that root around it.
-->
<div class="flex min-w-0 flex-wrap items-center gap-1.5">
	<DropdownMenu.Root bind:open={() => menuOpen, setMenuOpen}>
		<DropdownMenu.Trigger disabled={!stableId || moveTargets.length === 0}>
			{#snippet child({ props })}
				<Toolbar.Button
					{...props}
					class={cn(buttonVariants({ variant: 'outline', size }), 'data-[state=open]:bg-muted')}
					title={$_('toolbar.move')}
					aria-disabled={waiting && stableId && moveTargets.length > 0 ? 'true' : undefined}
					aria-busy={moving ? 'true' : undefined}
				>
					<Icon name="folder" />
					{#if compact}
						<span class="sr-only">{$_('toolbar.move')}</span>
					{:else}
						<span>{moving ? $_('toolbar.moving') : $_('toolbar.move')}</span>
						<Icon name="chevron-down" size={16} />
					{/if}
				</Toolbar.Button>
			{/snippet}
		</DropdownMenu.Trigger>
		<MenuContent label={$_('toolbar.move')} scroll>
			<MoveTargetMenuItems targets={moveTargets} onMoveTo={handleMoveTo} />
		</MenuContent>
	</DropdownMenu.Root>
	{#if moveError}
		<p class="basis-full text-xs text-destructive-foreground" role="alert">{moveError}</p>
	{/if}
</div>

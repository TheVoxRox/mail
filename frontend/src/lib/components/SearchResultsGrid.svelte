<script lang="ts">
	import { untrack } from 'svelte';
	import { _, appLocale } from '#lib/i18n/index.js';
	import { folders } from '#lib/stores/folders.js';
	import { folderLabelByRef } from '#lib/mail/folderLabel.js';
	import { isFocusElsewhere } from '#lib/mail/focusOrigin.js';
	import { messageStatusLabel } from '#lib/mail/messageStatus.js';
	import { archiveMessage, deleteMessages, markMessagesSeen } from '#lib/mail/mailbox.js';
	import { readStateShortcut } from '#lib/shortcuts/globalShortcuts.js';
	import { markSearchResultSeenLocally } from '#lib/stores/search.js';
	import MessageRowActionsMenu from '#lib/components/MessageRowActionsMenu.svelte';
	import MailActionsCell from '#lib/components/mail-list/MailActionsCell.svelte';
	import MailDateCell from '#lib/components/mail-list/MailDateCell.svelte';
	import MailRow from '#lib/components/mail-list/MailRow.svelte';
	import MailSenderCell from '#lib/components/mail-list/MailSenderCell.svelte';
	import MailStatusCell from '#lib/components/mail-list/MailStatusCell.svelte';
	import MailSubjectCell from '#lib/components/mail-list/MailSubjectCell.svelte';
	import { createRovingGrid } from '#lib/components/grid/rovingGrid.svelte.js';
	import { isRowBackgroundClick } from '#lib/components/grid/rowActivation.js';
	import { cn } from '#lib/utils.js';
	import { formatNumericDate } from '#lib/formatters.js';
	import type { MailSummaryResponse, PagedResponse } from '#lib/types.js';
	import { focusRingInset } from '#lib/components/ui/focus-ring/index.js';

	interface Props {
		results: PagedResponse<MailSummaryResponse>;
		/**
		 * Where a result's subject link points — its address inside the search
		 * context, built by the screen that owns the URL. The grid does not
		 * assemble it itself: the query and page it would have to carry are the
		 * route's state, not the grid's.
		 */
		hrefFor: (message: MailSummaryResponse) => string;
		/**
		 * Opens a result. The link above navigates on its own; this keeps the
		 * navigation client-side and records the body-focus intent, which a
		 * native follow of the href could not.
		 */
		onSelect: (message: MailSummaryResponse) => void;
		/**
		 * Re-run the search after a row action mutated a result
		 * (move/delete/flag/seen, from the row menu or Delete/Backspace). Carries
		 * the row it was invoked on so the caller can hand focus back to it, or
		 * to a neighbour if that row is now gone.
		 */
		onAfterAction: (message: MailSummaryResponse) => void;
		/**
		 * Row to put focus back on once the grid renders — the result whose
		 * detail was just closed, the row an action left in place, or the
		 * neighbour of a row an action removed.
		 * The grid unmounts while the detail shows, so a roving position cannot
		 * survive inside it. A search again keeps it mounted, and `heldFocus`
		 * below has usually put focus on that row already.
		 */
		restoreFocusStableId?: string | null;
		/** Fired once the restore above was attempted, so the caller can clear it. */
		onFocusRestored?: () => void;
		/**
		 * The row focus starts on when another page replaces the rows, the first
		 * without it. The caller knows of a page that came because the one after it
		 * was emptied, where focus goes to the end; by way of the first row, a
		 * screen reader began to read that one.
		 */
		landingRow?: () => number;
		/**
		 * The search is running again and these are the results from before it.
		 * A row action waits for the new ones: a result the last action took away
		 * is still listed until then.
		 */
		refreshing?: boolean;
	}

	let {
		results,
		hrefFor,
		onSelect,
		onAfterAction,
		restoreFocusStableId = null,
		onFocusRestored,
		landingRow,
		refreshing = false
	}: Props = $props();

	/*
	 * Search results reuse the same ARIA grid + roving cell navigation as the
	 * inbox (MessageList) so a screen-reader user can review each field
	 * (status, subject, sender, date, folder, actions) separately instead of
	 * hearing one flattened aria-label per row. The trailing actions column
	 * mirrors the inbox; there is no select column (search has no bulk mode).
	 */
	const COL_STATUS = 0;
	const COL_SUBJECT = 1;
	const COL_SENDER = 2;
	const COL_DATE = 3;
	const COL_FOLDER = 4;
	const COL_ACTIONS = 5;
	const MAX_COL = COL_ACTIONS;
	const COL_COUNT = 6;

	let gridElement = $state<HTMLDivElement | null>(null);
	const grid = createRovingGrid({
		element: () => gridElement,
		initialCol: COL_SUBJECT,
		maxCol: MAX_COL
	});

	function handleKeydown(
		event: KeyboardEvent,
		message: MailSummaryResponse,
		rowIndex: number
	): void {
		if (event.key === 'Enter' || event.key === ' ') {
			// The actions cell owns Enter/Space to open its menu.
			if (grid.col === COL_ACTIONS) return;
			event.preventDefault();
			onSelect(message);
			return;
		}
		// Ctrl+Q / Ctrl+U mark the result read or unread, as in the message list.
		// The row takes its new state in place rather than through a search again,
		// since it is still a match. Repeat dropped: one held key, one request.
		const seen = readStateShortcut(event);
		if (seen !== null) {
			event.preventDefault();
			if (!event.repeat && !rowActionsHeld()) void markResultSeen(message.stableId, seen);
			return;
		}
		// Plain Delete and Backspace, as in the message list: Delete takes what the
		// row menu's delete takes, Backspace moves the result to the Archive
		// folder. A modified one falls through to the navigation below, which has
		// no use for it. Repeat dropped: each searches again, and a held key would
		// act on whichever result the cursor lands on next.
		const unmodified = !event.ctrlKey && !event.metaKey && !event.altKey && !event.shiftKey;
		if (event.key === 'Delete' && unmodified) {
			event.preventDefault();
			if (!event.repeat && !rowActionsHeld()) {
				void actOnResult(message, () => deleteMessages([message.stableId]));
			}
			return;
		}
		if (event.key === 'Backspace' && unmodified) {
			event.preventDefault();
			if (!event.repeat && !rowActionsHeld()) {
				void actOnResult(message, () => archiveMessage(message.stableId, message.folderName));
			}
			return;
		}
		grid.navigate(event, rowIndex, results.content.length);
	}

	async function markResultSeen(stableId: string, seen: boolean): Promise<void> {
		const result = await markMessagesSeen([stableId], seen);
		if (result.succeeded > 0) markSearchResultSeenLocally(stableId, seen);
	}

	/*
	 * While a key's action runs, and while the search after it runs again, a
	 * second key is dropped (#1104). The results on screen are the ones from
	 * before the action until the new ones arrive, so a second Delete found the
	 * deleted result still focused and sent its delete again. The key was lost
	 * the same way before, when the grid left the page for the search.
	 */
	let acting = false;

	function rowActionsHeld(): boolean {
		return acting || refreshing;
	}

	/**
	 * Delete or Backspace on a result, then the search again, as after the row
	 * menu's delete and move: the screen shows the result gone and puts focus on
	 * its neighbour. Gone after Backspace too, though the Archive may still
	 * match: the backend's stableId is per folder, so the message lists there
	 * again only once that folder has synced, and under a new id. Not when
	 * nothing moved — a cancelled trash confirmation, nowhere to archive to, a
	 * failed request — since there is nothing new to show.
	 */
	async function actOnResult(
		message: MailSummaryResponse,
		action: () => Promise<{ succeeded: number } | undefined>
	): Promise<void> {
		acting = true;
		try {
			const result = await action();
			if (result && result.succeeded > 0) onAfterAction(message);
		} finally {
			acting = false;
		}
	}

	/**
	 * The subject link's own click. Mirrors MessageList: `preventDefault` so the
	 * browser does not follow the href, then the screen's opener runs — it
	 * navigates client-side *and* records the body-focus intent the href alone
	 * cannot carry.
	 */
	function handleSubjectClick(event: MouseEvent, message: MailSummaryResponse): void {
		event.preventDefault();
		onSelect(message);
	}

	function handleRowClick(event: MouseEvent, message: MailSummaryResponse): void {
		if (isRowBackgroundClick(event)) onSelect(message);
	}

	// Keep the roving focus index inside the page when results shrink.
	$effect(() => {
		grid.clampRow(results.content.length);
	});

	// Another page of the results, which now replaces the rows in place.
	let shownPage: number | null = null;
	$effect(() => {
		const landed = results.page;
		if (shownPage !== null && shownPage !== landed) grid.startPage(untrack(() => landingRow?.()));
		shownPage = landed;
	});

	/**
	 * Moves the roving focus onto `stableId`'s subject cell. Reports back
	 * whether it happened — the row may not be on this page (a stale request
	 * after the query changed), and the caller must only retire a request that
	 * was actually honoured.
	 */
	function focusRowSubject(stableId: string): boolean {
		const idx = results.content.findIndex((message) => message.stableId === stableId);
		if (idx < 0) return false;
		return grid.focusNow(idx, COL_SUBJECT);
	}

	/*
	 * Coming back from a result's detail, the grid mounts fresh, so focus would
	 * start over at the first row (or fall to <body>); after a row action and the
	 * search after it, focus goes to the row the page names. Deferred a frame so
	 * the move lands after the page finished swapping the detail out.
	 */
	$effect(() => {
		const stableId = restoreFocusStableId;
		if (!stableId) return;
		requestAnimationFrame(() => {
			// The search can take a while, and the user may be typing another by then.
			if (isFocusElsewhere(gridElement) || focusRowSubject(stableId)) onFocusRestored?.();
		});
	});

	/*
	 * Focus that the search again takes out of the grid goes back in the same
	 * flush, before a frame is drawn (#1104). A result that moved to another
	 * place in the order is detached and put back, which costs it focus, and a
	 * result that is no longer a match takes focus with it. Focus then sat on
	 * <body> until the restore above, and a screen reader told of it read the
	 * page, the main region and the grid again before the row. It goes where
	 * that restore puts it, so the restore then moves nothing: the same result,
	 * or the one after it that is still listed, else the one before, on its
	 * subject.
	 */
	let heldFocus: { stableId: string; order: string[] } | null = null;

	$effect.pre(() => {
		void results;
		heldFocus = null;
		const active = document.activeElement;
		if (!gridElement || !(active instanceof HTMLElement) || !gridElement.contains(active)) return;
		const stableId = active.closest('[role="row"]')?.getAttribute('data-stable-id');
		if (!stableId) return;
		const order = [...gridElement.querySelectorAll('[role="row"][data-stable-id]')].map(
			(row) => row.getAttribute('data-stable-id') ?? ''
		);
		heldFocus = { stableId, order };
	});

	$effect(() => {
		const listed = results.content.map((message) => message.stableId);
		const held = heldFocus;
		heldFocus = null;
		if (!held || !gridElement || gridElement.contains(document.activeElement)) return;
		const at = held.order.indexOf(held.stableId);
		const target = [
			held.stableId,
			...held.order.slice(at + 1),
			...held.order.slice(0, Math.max(0, at)).reverse()
		].find((stableId) => listed.includes(stableId));
		if (target) focusRowSubject(target);
	});
</script>

<!--
	Shared column tracks, same as MessageList and ConversationList — this grid
	has the same fault and one of its own. The status cell is `auto` around
	`MessageFlags`, so a result with a flag measures 30px there and one
	without 16px, and the subject starts at 366px against 352px. On top of
	that the third track carries the date and the folder name stacked, so its
	width is whichever of the two is wider in that row — folder names differ
	per result by construction here, which a search result list makes routine
	rather than incidental.

	Four tracks against the six of `aria-colcount`: subject and sender share
	the second, date and folder the third. `content-start` keeps a short
	result list from stretching its rows over the viewport.
-->
<div
	bind:this={gridElement}
	role="grid"
	aria-label={$_('search.resultsLandmark')}
	aria-rowcount={results.totalElements + 1}
	aria-colcount={COL_COUNT}
	class="grid flex-1 grid-cols-[auto_minmax(0,1fr)_auto_auto] content-start overflow-y-auto bg-background"
>
	<div role="row" aria-rowindex={1} class="sr-only">
		<span role="columnheader" aria-colindex={1}>{$_('messages.columnHeaderStatus')}</span>
		<span role="columnheader" aria-colindex={2}>{$_('messages.columnHeaderSubject')}</span>
		<span role="columnheader" aria-colindex={3}>{$_('messages.columnHeaderSender')}</span>
		<span role="columnheader" aria-colindex={4}>{$_('messages.columnHeaderDate')}</span>
		<span role="columnheader" aria-colindex={5}>{$_('search.columnHeaderFolder')}</span>
		<span role="columnheader" aria-colindex={6}>{$_('messages.columnHeaderActions')}</span>
	</div>
	{#each results.content as message, rowIndex (message.stableId)}
		{const unread = $derived(!message.seen)}
		<MailRow
			{rowIndex}
			stableId={message.stableId}
			ariaRowIndex={results.page * results.size + rowIndex + 2}
			{unread}
			onclick={(e) => handleRowClick(e, message)}
			onkeydown={(e) => handleKeydown(e, message, rowIndex)}
		>
			<MailStatusCell
				{message}
				colIndex={COL_STATUS + 1}
				cell={grid.cell(rowIndex, COL_STATUS)}
				label={messageStatusLabel(message, $_)}
				placement="row-span-2"
			/>
			<MailSubjectCell
				subject={message.subject}
				{unread}
				href={hrefFor(message)}
				onclick={(event) => handleSubjectClick(event, message)}
				colIndex={COL_SUBJECT + 1}
				cell={grid.cell(rowIndex, COL_SUBJECT)}
				placement="col-start-2 row-start-1"
			/>
			<MailSenderCell
				text={message.sender}
				{unread}
				colIndex={COL_SENDER + 1}
				cell={grid.cell(rowIndex, COL_SENDER)}
				placement="col-start-2 row-start-2"
			/>
			<MailDateCell
				receivedAt={message.receivedAt}
				formatted={formatNumericDate(message.receivedAt, $appLocale ?? 'cs')}
				colIndex={COL_DATE + 1}
				cell={grid.cell(rowIndex, COL_DATE)}
				placement="col-start-3 row-start-1 justify-end pt-3"
			/>
			<!--
				The folder name is this grid's own column: results span folders, which
				is the one thing a search row says that a folder listing never has to.
			-->
			<div
				role="gridcell"
				aria-colindex={COL_FOLDER + 1}
				{...grid.cell(rowIndex, COL_FOLDER)}
				class={cn(
					'col-start-3 row-start-2 flex items-center justify-end truncate rounded-sm px-3 pb-3 text-caption text-muted-foreground',
					focusRingInset
				)}
			>
				{folderLabelByRef($folders, message.folderName, $_)}
			</div>
			<MailActionsCell colIndex={COL_ACTIONS + 1} placement="col-start-4 row-span-2">
				<MessageRowActionsMenu
					{message}
					cell={grid.cell(rowIndex, COL_ACTIONS)}
					currentFolderRef={message.folderName}
					onAfterAction={() => onAfterAction(message)}
				/>
			</MailActionsCell>
		</MailRow>
	{/each}
</div>

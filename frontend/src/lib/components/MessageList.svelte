<script lang="ts">
	import { goto } from '$app/navigation';
	import { messagesState, reloadCurrentPage, turnToPage } from '#lib/stores/messages.js';
	import { isLeaving } from '#lib/stores/createPagedListStore.js';
	import { folders } from '#lib/stores/folders.js';
	import {
		clearMessageSelection,
		pruneMessageSelection,
		selectedMessageIds,
		selectedMessageIdSet,
		setMessageSelection,
		toggleMessageSelection
	} from '#lib/stores/messageSelection.js';
	import {
		clearListFocusRestore,
		listFocusRestore,
		requestListFocusRestore,
		selectedMessage
	} from '#lib/stores/selectedMessage.js';
	import { _, appLocale } from '#lib/i18n/index.js';
	import { toErrorMessage } from '#lib/api/errors.js';
	import Pagination from '#lib/components/Pagination.svelte';
	import MailBulkToolbar, {
		type BulkAction
	} from '#lib/components/mail-list/MailBulkToolbar.svelte';
	import { emptyFolderAction } from '#lib/mail/emptyFolder.js';
	import MailListState from '#lib/components/mail-list/MailListState.svelte';
	import { createRovingGrid } from '#lib/components/grid/rovingGrid.svelte.js';
	import { createBulkAnnouncer } from '#lib/components/grid/bulkAnnouncer.js';
	import { isRowBackgroundClick } from '#lib/components/grid/rowActivation.js';
	import { formatMessageListDate } from '#lib/formatters.js';
	import { draftHref, messageHref } from '#lib/mail/messageHref.js';
	import { moveTargetsFor } from '#lib/mail/moveTargets.js';
	import { messageStatusLabel } from '#lib/mail/messageStatus.js';
	import type { FolderResponse, MailSummaryResponse } from '#lib/types.js';
	import { requestBodyFocus, suppressBodyFocus } from '#lib/mail/bodyFocus.js';
	import {
		archiveMessage,
		deleteMessages,
		markMessagesSeen,
		moveMessages,
		rowAfterRemoving
	} from '#lib/mail/mailbox.js';
	import {
		focusRestoreScope,
		isAnotherListing,
		isFocusUnclaimed,
		userHasMovedOn
	} from '#lib/mail/focusOrigin.js';
	import { rowAfterEmptiedPage } from '#lib/paging.js';
	import { messagesPageInfo, olderMailOnServerOnly } from '#lib/mail/pageInfoAnnouncement.js';
	import { printableSelection, printInProgress, printMessages } from '#lib/mail/printMessages.js';
	import {
		EFFECTIVE_READING_PANE_CONTEXT_KEY,
		type EffectiveReadingPaneContext
	} from '#lib/mail/readingPaneContext.js';
	import MessageRowActionsMenu from '#lib/components/MessageRowActionsMenu.svelte';
	import MailActionsCell from '#lib/components/mail-list/MailActionsCell.svelte';
	import MailDateCell from '#lib/components/mail-list/MailDateCell.svelte';
	import MailRow from '#lib/components/mail-list/MailRow.svelte';
	import MailSenderCell from '#lib/components/mail-list/MailSenderCell.svelte';
	import MailStatusCell from '#lib/components/mail-list/MailStatusCell.svelte';
	import MailSubjectCell from '#lib/components/mail-list/MailSubjectCell.svelte';
	import { announcePolite } from '#lib/stores/toasts.js';
	import { readStateShortcut } from '#lib/shortcuts/globalShortcuts.js';
	import { nativeControlClass } from '#lib/components/ui/native-control/index.js';
	import { getContext, onDestroy, tick, untrack } from 'svelte';
	import { get } from 'svelte/store';

	const COL_SELECT = 0;
	const COL_STATUS = 1;
	const COL_SUBJECT = 2;
	const COL_SENDER = 3;
	const COL_DATE = 4;
	const COL_ACTIONS = 5;
	const MAX_COL = COL_ACTIONS;

	let gridElement = $state<HTMLDivElement | null>(null);
	let emptyStateElement = $state<HTMLParagraphElement | null>(null);
	let bulkAction = $state<BulkAction | null>(null);
	let bulkError = $state<string | null>(null);
	const grid = createRovingGrid({
		element: () => gridElement,
		initialCol: COL_SUBJECT,
		maxCol: MAX_COL
	});

	const selectedCount = $derived($selectedMessageIds.length);
	// What can be ticked: not a deleted message whose row stays for the reload.
	const pageStableIds = $derived(
		$messagesState.status === 'ready'
			? $messagesState.page.content
					.map((message) => message.stableId)
					.filter((stableId) => !isLeaving($messagesState, stableId))
			: []
	);
	const allPageMessagesSelected = $derived(
		pageStableIds.length > 0 &&
			pageStableIds.every((stableId) => $selectedMessageIdSet.has(stableId))
	);
	const someSelectedOnPage = $derived(
		pageStableIds.some((stableId) => $selectedMessageIdSet.has(stableId)) &&
			!allPageMessagesSelected
	);
	const currentFolderName = $derived(
		$messagesState.status === 'idle' ? '' : $messagesState.context.folderName
	);
	const moveTargets = $derived(moveTargetsFor($folders, currentFolderName));
	// In Drafts/Sent the sender is always the account owner, so show the recipient (To) instead.
	const currentFolderRole = $derived(
		$folders.find((folder: FolderResponse) => folder.folderRef === currentFolderName)?.role
	);
	const showRecipients = $derived(currentFolderRole === 'DRAFTS' || currentFolderRole === 'SENT');
	/*
	 * The trash and the junk folder can be emptied from the bar (#1078). The
	 * bar's own busy rule covers it like the other actions: one at a time.
	 */
	const emptyAction = $derived(
		$messagesState.status === 'idle'
			? null
			: emptyFolderAction(
					$messagesState.context.accountId,
					$folders.find((folder: FolderResponse) => folder.folderRef === currentFolderName),
					$_,
					{
						isBusy: () => bulkAction !== null,
						set: (busy) => (bulkAction = busy ? 'empty' : null)
					}
				)
	);

	// Effective pane mode from the mail layout; the `off` fallback keeps arrow
	// keys from navigating if the list ever renders outside that layout.
	const readingPaneCtx =
		getContext<EffectiveReadingPaneContext>(EFFECTIVE_READING_PANE_CONTEXT_KEY) ??
		({ pane: 'off' } satisfies EffectiveReadingPaneContext);

	/**
	 * Where the row's subject link points. Mirrors handleSelect — including the
	 * Drafts detour into the composer — so an assistive technology that follows
	 * the link natively instead of firing a click lands in the same place.
	 */
	function rowHref(message: MailSummaryResponse): string {
		if ($messagesState.status !== 'ready') return '';
		const { accountId, folderName } = $messagesState.context;
		return currentFolderRole === 'DRAFTS'
			? draftHref(message.stableId)
			: messageHref(accountId, folderName, message.stableId);
	}

	/**
	 * Opens `message`. `focusBody` marks a deliberate open (Enter/Space, click)
	 * — only then does the reading cursor move into the message body. A row
	 * change that follows the roving focus in a split pane opens the message
	 * with the opposite intent, so focus stays on the grid cell and the next
	 * Arrow key keeps navigating the list (see mail/bodyFocus.ts).
	 */
	async function handleSelect(
		message: MailSummaryResponse,
		options: { focusBody?: boolean } = {}
	): Promise<void> {
		if ($messagesState.status !== 'ready' || isLeaving($messagesState, message.stableId)) return;
		const { accountId, folderName } = $messagesState.context;
		// Drafts open in the composer (with a Send button), not the read-only viewer.
		const folder = $folders.find((f: FolderResponse) => f.folderRef === folderName);
		if (folder?.role === 'DRAFTS') {
			await goto(draftHref(message.stableId));
			return;
		}
		if (options.focusBody) requestBodyFocus(message.stableId);
		else suppressBodyFocus(message.stableId);
		/*
		 * `reset: false` because focus here is ours to place, not SvelteKit's.
		 * Without it the post-navigation reset drops focus to <body> and the row
		 * has to be focused a second time — and a screen reader reads it again, so
		 * a single Arrow press announced the subject twice (measured 2026-09-01,
		 * 1 ms between the drop and the restore). Opening deliberately still moves
		 * the reading cursor into the body: that is `requestBodyFocus`, not the
		 * reset. SvelteKit 3 folded keepFocus and noScroll into this one flag, so
		 * the window keeps its scroll too; it has none to keep here, the list
		 * scrolls in its own container.
		 */
		await goto(messageHref(accountId, folderName, message.stableId), { reset: false });
	}

	function handleKeydown(event: KeyboardEvent, message: MailSummaryResponse, rowIndex: number) {
		// The last message of a page keeps its row until the next page is in. The
		// keys that act on a message are claimed there and dropped, like a repeat:
		// a second Delete reported a message that could not be found.
		const gone = isLeaving($messagesState, message.stableId);
		if (event.key === 'Enter' || event.key === ' ') {
			if (grid.col === COL_SELECT || grid.col === COL_ACTIONS) return;
			event.preventDefault();
			// A held key stops here: its repeats come to a row that has just got focus,
			// as from the Clear button above the list, and would open it.
			if (!event.repeat) void handleSelect(message, { focusBody: true });
			return;
		}
		// Plain Delete only — matches the open-message handler in globalShortcuts.ts
		// so a modifier combo (Shift/Ctrl+Delete) behaves the same whether focus is
		// on a list row or in the reading pane. Modified Delete falls through to the
		// navigation branch, where nextCell returns null for 'Delete' → no-op.
		// An auto-repeat is claimed and dropped: the row's neighbour takes focus, so
		// a held key would walk down the folder deleting one row per repeat.
		const unmodified = !event.ctrlKey && !event.metaKey && !event.altKey && !event.shiftKey;
		if (event.key === 'Delete' && unmodified) {
			event.preventDefault();
			if (!event.repeat && !gone) void deleteMessages([message.stableId]);
			return;
		}
		// Plain Backspace archives the row, as in Outlook's list — claimed here so
		// the open-message handler does not archive the open message instead. An
		// auto-repeat is claimed and dropped, as for Delete.
		if (event.key === 'Backspace' && unmodified) {
			event.preventDefault();
			if (!event.repeat && !gone) void archiveMessage(message.stableId, message.folderName);
			return;
		}
		// Ctrl+Q / Ctrl+U mark the row read or unread, as in Outlook's list. Claimed
		// here like Delete: the open-message handler reaches only an open message,
		// and the row in focus often is not one. An auto-repeat is claimed and
		// dropped, so a held key sends one request, not one per repeat.
		const seen = readStateShortcut(event);
		if (seen !== null) {
			event.preventDefault();
			if (!event.repeat && !gone) void markMessagesSeen([message.stableId], seen);
			return;
		}
		if ($messagesState.status !== 'ready') return;
		const items = $messagesState.page.content;
		const next = grid.nextCell(event, rowIndex, items.length);
		if (!next) return;
		event.preventDefault();
		// A row change moves the reading-pane selection with focus; a column-only
		// move just shifts the roving cell within the current row.
		if (next.row !== rowIndex) {
			/*
			 * Selection may follow focus only while a reading pane is showing next
			 * to the list. In effective `off` mode the detail route replaces the
			 * list, and Drafts open the composer — there, navigating on a row
			 * change would tear the user out of the list, so arrows only move
			 * focus and the message opens on Enter/Space.
			 */
			if (readingPaneCtx.pane === 'off' || currentFolderRole === 'DRAFTS') {
				grid.moveTo(next.row, next.col);
			} else {
				selectAndFocus(next.row, next.col, items[next.row]);
			}
		} else {
			grid.moveTo(next.row, next.col);
		}
	}

	// A click on the row opens the message; the checkbox alone selects. Which
	// clicks count as the row's own, and why that distinction is load-bearing for
	// a screen reader, is in grid/rowActivation.ts.
	function handleRowClick(event: MouseEvent, message: MailSummaryResponse): void {
		if (isRowBackgroundClick(event)) openDeliberately(message);
	}

	/**
	 * The subject is a real link, the one affordance every screen reader can
	 * activate in browse mode regardless of how it chooses to do it (a synthetic
	 * click, a simulated mouse click, or following the href). Its own handler
	 * keeps the navigation client-side and records the body-focus intent, which a
	 * native follow of the href could not.
	 */
	function handleSubjectClick(event: MouseEvent, message: MailSummaryResponse): void {
		event.preventDefault();
		openDeliberately(message);
	}

	function openDeliberately(message: MailSummaryResponse): void {
		// No refocus to retire any more: selectAndFocus queues none, so the body
		// wins by being the only thing asking for focus.
		void handleSelect(message, { focusBody: true });
	}

	function handleSelectAll(checked: boolean): void {
		setMessageSelection(checked ? pageStableIds : []);
	}

	/**
	 * The bar's Clear button goes with the selection, and focus would go with it to
	 * `<body>`. It moves back to the row the user left the list from first, on its
	 * reading anchor: the checkbox there would only say what was just cleared.
	 */
	function clearSelection(): void {
		grid.focusNow(grid.row, COL_SUBJECT);
		clearMessageSelection();
	}

	function selectionLabel(message: MailSummaryResponse): string {
		return $_('messages.selectMessage', {
			values: { subject: message.subject || $_('messages.noSubject') }
		});
	}

	/** Where focus goes once the running delete or move has taken its rows. */
	let rowAfterBulk: string | null = null;

	async function runBulkAction(
		action: BulkAction,
		run: (stableIds: readonly string[]) => Promise<unknown>
	): Promise<void> {
		const ids = $selectedMessageIds;
		if (ids.length === 0 || bulkAction) return;
		bulkAction = action;
		bulkError = null;
		if (action === 'delete' || action === 'move') rowAfterBulk = rowAfterRemoving(ids);
		try {
			await run(ids);
		} catch (err) {
			bulkError = toErrorMessage(err);
		} finally {
			bulkAction = null;
			rowAfterBulk = null;
		}
	}

	/**
	 * The rows stay, but the bar's buttons go when the action clears the
	 * selection, and focus with them. It goes back to the row the user left the
	 * list from. An action that kept a selection (a single message, or one the
	 * backend refused) kept the button focus is on.
	 */
	function handleBulkMarkSeen(seen: boolean): void {
		void runBulkAction(seen ? 'read' : 'unread', async (stableIds) => {
			const listing = $messagesState.status === 'ready' ? $messagesState.context : null;
			const scope = focusRestoreScope(listing);
			await markMessagesSeen(stableIds, seen);
			if (selectedCount > 0 || $messagesState.status !== 'ready') return;
			const left = $messagesState.page.content[grid.row];
			if (left) requestListFocusRestore(left.stableId, scope);
		});
	}

	function handleBulkDelete(): void {
		void runBulkAction('delete', deleteMessages);
	}

	function handleBulkMoveTo(folderRef: string): void {
		void runBulkAction('move', (stableIds) => moveMessages(stableIds, folderRef));
	}

	/**
	 * The ticked rows in the order the list shows them, which is the order on
	 * paper. Not while a bulk action runs: Ctrl+P and the palette reach this past
	 * the bar, and a delete or move in flight would take messages out from under
	 * the fetch and fail the whole print.
	 */
	async function printSelected(): Promise<void> {
		if (bulkAction) return;
		await printMessages(pageStableIds.filter((stableId) => $selectedMessageIdSet.has(stableId)));
	}

	/*
	 * Offered to Ctrl+P and the palette for as long as something is ticked. The
	 * bar prints the same way; the selection stays, as it does after Outlook
	 * prints.
	 */
	$effect(() => {
		if (selectedCount === 0) return;
		printableSelection.set({
			summary: $_('messages.selectedCount', { values: { count: selectedCount } }),
			print: printSelected
		});
		return () => printableSelection.set(null);
	});

	/*
	 * One focus move, not two: `handleSelect` navigates with `reset: false`, so
	 * nothing takes focus off the cell and there is no reset to undo afterwards.
	 * The `.finally` refocus that used to sit here — and the stale-refocus token
	 * it needed (see grid/rowActivation.ts) — were both compensating for that
	 * reset, and each announced the row a second time.
	 */
	function selectAndFocus(rowIndex: number, col: number, message: MailSummaryResponse): void {
		grid.moveTo(rowIndex, col);
		void handleSelect(message);
	}

	$effect(() => {
		const restore = $listFocusRestore;
		if (!restore || $messagesState.status !== 'ready') return;
		/*
		 * Not during a reload either: the previous page stays up for it, and the
		 * row this would land on may be about to go. A row deleted while a page
		 * turns is gone at once, though, and the page can be long in coming: focus
		 * that is nowhere waits on the neighbour, and the restore stands.
		 */
		if ($messagesState.refreshing) {
			if (restore.kind === 'row' && document.activeElement === document.body) {
				const beside = $messagesState.page.content.findIndex(
					(message) => message.stableId === restore.stableId
				);
				if (beside >= 0) grid.focusNow(beside, COL_SUBJECT);
			}
			return;
		}
		const { scope } = restore;
		if (isAnotherListing(scope, $messagesState.context)) {
			clearListFocusRestore();
			return;
		}

		/*
		 * The mutation took the last row with it: the grid is gone and the
		 * empty-state message is the only thing left to receive focus. Without
		 * this focus falls to <body> — the deletion would be silent and the
		 * reading cursor would be nowhere. A folder with more mail shows another
		 * page instead, and focus goes to a row of it below.
		 */
		if (restore.kind === 'emptied' && emptyStateElement) {
			const target = emptyStateElement;
			const frame = requestAnimationFrame(() => {
				if (!userHasMovedOn(scope, target)) target.focus();
				clearListFocusRestore();
			});
			return () => cancelAnimationFrame(frame);
		}

		/*
		 * The grouped list's shape, which only it can resolve (a thread rather
		 * than a message). Reaching this list means the grouped one is not
		 * mounted and will not be until the preference is toggled, by which time
		 * the request is stale — so it is dropped here rather than left to answer
		 * itself later.
		 */
		if (restore.kind === 'conversation') {
			clearListFocusRestore();
			return;
		}

		if (!gridElement) return;
		const idx =
			restore.kind === 'emptied'
				? rowAfterEmptiedPage($messagesState.page, restore.fromPage)
				: $messagesState.page.content.findIndex((m) => m.stableId === restore.stableId);
		/*
		 * The row is not on the page: a sync has moved it on, say. Dropped, or the
		 * request would answer itself on whichever later page holds the row and
		 * take focus from what the user is doing by then. Focus that is nowhere
		 * goes to the row the grid is on. In a frame, so that a reload about to
		 * start still gets its say.
		 */
		if (idx < 0) {
			const lastRow = $messagesState.page.content.length - 1;
			const frame = requestAnimationFrame(() => {
				if (lastRow >= 0 && isFocusUnclaimed(scope, gridElement)) {
					grid.moveTo(Math.min(grid.row, lastRow), COL_SUBJECT);
				}
				clearListFocusRestore();
			});
			return () => cancelAnimationFrame(frame);
		}

		const frame = requestAnimationFrame(() => {
			/*
			 * Restored focus always lands on a content cell: the actions column
			 * would announce a *different* message's menu trigger, and the select
			 * column its checkbox ("Select message X") — after a delete the
			 * selection is gone and the checkbox says nothing about where focus
			 * moved. The subject cell is the row's reading anchor.
			 */
			const anchorCol =
				grid.col === COL_ACTIONS || grid.col === COL_SELECT ? COL_SUBJECT : grid.col;
			if (!userHasMovedOn(scope, gridElement)) grid.moveTo(idx, anchorCol);
			clearListFocusRestore();
		});

		return () => cancelAnimationFrame(frame);
	});

	$effect(() => {
		if ($messagesState.status !== 'ready') return;
		const items = $messagesState.page.content;
		grid.followRenderedRow(items.map((message) => message.stableId));
		grid.clampRow(items.length);
	});

	// A reload keeps the grid on the page (#1104), so new mail above the focused
	// row moves it without taking focus; the roving position follows it.
	$effect(() => {
		if ($messagesState.status !== 'ready') return;
		void $messagesState.page.content;
		grid.followFocus();
	});

	/*
	 * Focus on a button of the bulk bar goes with the selection. It goes into the
	 * list in the same flush, before a frame is drawn: a screen reader told that
	 * focus is on `<body>` reads the page and the grid again before the row
	 * (#1104). The row is the one the restore above will ask for, which comes only
	 * once the action is done, else the one the user left the list from.
	 *
	 * Only when the bar was there: a list that mounts replaces a page whose focus
	 * goes with it too, and after a navigation focus belongs on the heading.
	 */
	let focusOfEmptiedBar: Element | null = null;
	let bulkBarShown = false;

	$effect.pre(() => {
		const shown = selectedCount > 0;
		focusOfEmptiedBar = bulkBarShown && !shown ? document.activeElement : null;
		bulkBarShown = shown;
	});

	$effect(() => {
		if (selectedCount > 0) return;
		const lost = focusOfEmptiedBar;
		focusOfEmptiedBar = null;
		if (!lost || lost.isConnected || document.activeElement !== document.body) return;
		untrack(() => {
			if ($messagesState.status !== 'ready') return;
			const items = $messagesState.page.content;
			const index = items.findIndex((message) => message.stableId === rowAfterBulk);
			grid.focusNow(index >= 0 ? index : grid.row, COL_SUBJECT);
		});
	});

	// Ctrl+. in the reading pane changes the open message with focus out there.
	// Once for as long as the list shows it: a reload with the same message open
	// leaves the position on the row the user left the list from.
	let followedOpenId: string | null = null;
	$effect(() => {
		const openId = $selectedMessage?.stableId;
		const items = $messagesState.status === 'ready' ? $messagesState.page.content : [];
		const index = items.findIndex((message) => message.stableId === openId);
		if (!openId || index < 0) {
			followedOpenId = null;
			return;
		}
		if (openId === followedOpenId) return;
		followedOpenId = openId;
		grid.followRow(index);
	});

	$effect(() => {
		if ($messagesState.status !== 'ready') {
			clearMessageSelection();
			return;
		}
		pruneMessageSelection(pageStableIds);
	});

	/*
	 * The action buttons render only once something is selected and the focus
	 * stays on the row, so without this a screen-reader user ticks a checkbox
	 * and has no signal that Mark read / Move / Delete just appeared.
	 */
	const announceBulkActions = createBulkAnnouncer(() =>
		announcePolite($_('messages.bulkActionsAvailable'))
	);
	$effect(() => {
		announceBulkActions(selectedCount > 0);
	});

	let isGone = false;
	onDestroy(() => (isGone = true));

	async function navigateToPage(target: number) {
		if ($messagesState.status !== 'ready') return;
		// Left meanwhile: another screen has no page of this folder to hear about.
		if (!(await turnToPage(target)) || isGone) return;
		const landed = get(messagesState);
		if (landed.status !== 'ready') return;
		announcePolite(messagesPageInfo($_, landed.page));
		await tick();
		const open = landed.page.content.findIndex(
			(message) => message.stableId === $selectedMessage?.stableId
		);
		grid.startPage(Math.max(0, open));
	}
</script>

<MailListState
	state={$messagesState}
	bind:emptyRef={emptyStateElement}
	onRetry={() => void reloadCurrentPage()}
	onFilled={() => grid.focusNow(0, COL_SUBJECT)}
>
	{#snippet ready(pageData)}
		<div class="flex min-h-0 flex-1 flex-col bg-background">
			<MailBulkToolbar
				allSelected={allPageMessagesSelected}
				someSelected={someSelectedOnPage}
				hasSelection={selectedCount > 0}
				summary={$_('messages.selectedCount', { values: { count: selectedCount } })}
				busy={bulkAction ?? ($printInProgress ? 'print' : null)}
				{moveTargets}
				error={bulkError}
				{emptyAction}
				onSelectAll={handleSelectAll}
				onClear={clearSelection}
				onDelete={handleBulkDelete}
				onMarkSeen={handleBulkMarkSeen}
				onMoveTo={handleBulkMoveTo}
				onPrint={() => void printSelected()}
			/>

			<!--
				The column widths live here, on the list, not on each row — the same
				arrangement the grouped list uses (see ConversationList) and for the same
				reason. A track sized to one row's own content agrees with the row above
				it only by coincidence: the status cell is `auto` around `MessageFlags`,
				whose three icons are each conditional, so a row carrying one measures
				30px there and a row carrying none 16px — and the subject column behind
				it starts 14px further right. Measured in the browser, not reasoned
				about.

				What kept it out of sight is the `minmax(0,1fr)` on the subject: it
				absorbs the difference, so the date and actions columns stay put and only
				the left edge of the subject moves. The date column has the same fault
				and shows it whenever the formats differ: with the three shapes
				`formatMessageListDate` can return substituted into one list — a clock,
				a weekday name and a full date — that column measured 1167 / 1154.7 /
				1120.3px from the left. Those three came from substituting the strings
				by hand, because the e2e fixture dates all land on one day and render
				one shape; the 30/16px status figures above are what it renders as
				shipped. Rows are `subgrid`, so every one of them now resolves against
				this one set of tracks and the columns line up by construction rather
				than by coincidence of content width.

				Five tracks, not the six `aria-colcount` reports: subject and sender
				share the third one across the two rows. The ARIA count describes the
				reading order, not the layout, and writing it here would not break the
				grid visibly — it would just shift every cell one column right.

				`content-start` because the implicit rows are `auto`: without it a short
				list stretches its rows to fill the viewport.
			-->
			<div
				bind:this={gridElement}
				role="grid"
				aria-label={$_('messages.listLabel')}
				aria-rowcount={pageData.totalElements + 1}
				aria-colcount={6}
				class="grid flex-1 grid-cols-[2.5rem_auto_minmax(0,1fr)_auto_auto] content-start overflow-y-auto bg-background"
			>
				<div role="row" aria-rowindex={1} class="sr-only">
					<span role="columnheader" aria-colindex={1}>{$_('messages.columnHeaderSelect')}</span>
					<span role="columnheader" aria-colindex={2}>{$_('messages.columnHeaderStatus')}</span>
					<span role="columnheader" aria-colindex={3}>{$_('messages.columnHeaderSubject')}</span>
					<span role="columnheader" aria-colindex={4}>
						{showRecipients
							? $_('messages.columnHeaderRecipient')
							: $_('messages.columnHeaderSender')}
					</span>
					<span role="columnheader" aria-colindex={5}>{$_('messages.columnHeaderDate')}</span>
					<span role="columnheader" aria-colindex={6}>{$_('messages.columnHeaderActions')}</span>
				</div>
				{#each pageData.content as message, rowIndex (message.stableId)}
					{const selected = $derived($selectedMessage?.stableId === message.stableId)}
					{const unread = $derived(!message.seen)}
					{const multiSelected = $derived($selectedMessageIdSet.has(message.stableId))}
					{const leaving = $derived(isLeaving($messagesState, message.stableId))}
					<MailRow
						{rowIndex}
						stableId={message.stableId}
						ariaRowIndex={pageData.page * pageData.size + rowIndex + 2}
						{unread}
						current={selected}
						ticked={multiSelected}
						{leaving}
						onclick={(e) => handleRowClick(e, message)}
						onkeydown={(e) => handleKeydown(e, message, rowIndex)}
					>
						<!-- svelte-ignore a11y_click_events_have_key_events (the handler only keeps a click in this cell from reaching the row, which opens the message; the control inside the cell takes the keys) -->
						<div
							role="gridcell"
							aria-colindex={COL_SELECT + 1}
							tabindex="-1"
							class="row-span-2 flex items-start justify-center py-3"
							onclick={(e) => e.stopPropagation()}
						>
							<!--
								The box stays 16px; the label around it is the pointer target and
								carries the 24px minimum (WCAG 2.5.8). Size is the only way to
								satisfy it here — the status cell sits flush against this one, so
								there is no spacing to fall back on. Centring inside the 24px label
								reproduces the old `mt-1` offset, so nothing moves.
							-->
							<label class="flex size-6 cursor-pointer items-center justify-center">
								<input
									id={`message-select-${message.stableId}`}
									type="checkbox"
									{...grid.cell(rowIndex, COL_SELECT)}
									class={nativeControlClass}
									checked={multiSelected}
									aria-label={selectionLabel(message)}
									onclick={(event) => {
										if (leaving) event.preventDefault();
									}}
									onchange={(event) =>
										toggleMessageSelection(
											message.stableId,
											(event.currentTarget as HTMLInputElement).checked
										)}
								/>
							</label>
						</div>
						<MailStatusCell
							{message}
							colIndex={COL_STATUS + 1}
							cell={grid.cell(rowIndex, COL_STATUS)}
							label={messageStatusLabel(message, $_)}
							placement="col-start-2 row-span-2"
						/>
						<MailSubjectCell
							subject={message.subject}
							{unread}
							href={rowHref(message)}
							onclick={(event) => handleSubjectClick(event, message)}
							colIndex={COL_SUBJECT + 1}
							cell={grid.cell(rowIndex, COL_SUBJECT)}
							placement="col-start-3 row-start-1"
						/>
						<MailSenderCell
							text={showRecipients ? (message.recipientsTo ?? '') : message.sender}
							{unread}
							colIndex={COL_SENDER + 1}
							cell={grid.cell(rowIndex, COL_SENDER)}
							placement="col-start-3 row-start-2"
						/>
						<MailDateCell
							receivedAt={message.receivedAt}
							formatted={formatMessageListDate(message.receivedAt, $appLocale ?? 'cs')}
							colIndex={COL_DATE + 1}
							cell={grid.cell(rowIndex, COL_DATE)}
							placement="col-start-4 row-span-2"
						/>

						<MailActionsCell colIndex={COL_ACTIONS + 1} placement="col-start-5 row-span-2">
							<MessageRowActionsMenu {message} cell={grid.cell(rowIndex, COL_ACTIONS)} {leaving} />
						</MailActionsCell>
					</MailRow>
				{/each}
			</div>
		</div>

		<!--
			The pager ends where the local mirror does; the count keeps the
			folder's real size. Without this the last page would read as the
			folder's oldest mail (B1-9). The page announcement says it as well.
		-->
		{#if olderMailOnServerOnly(pageData)}
			<p class="border-t border-border px-4 py-2 text-xs text-muted-foreground">
				{$_('messages.olderOnServer')}
			</p>
		{/if}
		<Pagination
			page={pageData.page}
			totalPages={pageData.totalPages}
			totalElements={pageData.totalElements}
			first={pageData.first}
			last={pageData.last}
			onNavigate={navigateToPage}
			landmarkLabel={$_('messages.paginationLandmark')}
		/>
	{/snippet}
</MailListState>

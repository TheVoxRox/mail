<script lang="ts">
	import { goto } from '$app/navigation';
	import {
		conversationsState,
		turnToConversationsPage,
		reloadCurrentConversationsPage
	} from '#lib/stores/conversations.js';
	import { isLeaving } from '#lib/stores/createPagedListStore.js';
	import { folders } from '#lib/stores/folders.js';
	import { _, appLocale } from '#lib/i18n/index.js';
	import { toErrorMessage } from '#lib/api/errors.js';
	import { getThread } from '#lib/api/mailRead.js';
	import Pagination from '#lib/components/Pagination.svelte';
	import MailBulkToolbar, {
		type BulkAction
	} from '#lib/components/mail-list/MailBulkToolbar.svelte';
	import { emptyFolderAction } from '#lib/mail/emptyFolder.js';
	import MailListState from '#lib/components/mail-list/MailListState.svelte';
	import { createRovingGrid } from '#lib/components/grid/rovingGrid.svelte.js';
	import { createBulkAnnouncer } from '#lib/components/grid/bulkAnnouncer.js';
	import { isRowBackgroundClick } from '#lib/components/grid/rowActivation.js';

	import { cn } from '#lib/utils.js';
	import { formatMessageListDate, formatThreadMemberDate } from '#lib/formatters.js';
	import { folderLabelByRef } from '#lib/mail/folderLabel.js';
	import { draftHref, messageHref } from '#lib/mail/messageHref.js';
	import { moveTargetsFor } from '#lib/mail/moveTargets.js';
	import { rowAfterEmptiedPage } from '#lib/paging.js';
	import { messageStatusLabel } from '#lib/mail/messageStatus.js';
	import { messagesPageInfo } from '#lib/mail/pageInfoAnnouncement.js';
	import { noteExpandedMembers } from '#lib/mail/adjacentMessage.js';
	import { registerMemberRows } from '#lib/mail/memberRows.js';
	import { requestBodyFocus, suppressBodyFocus } from '#lib/mail/bodyFocus.js';
	import {
		EFFECTIVE_READING_PANE_CONTEXT_KEY,
		type EffectiveReadingPaneContext
	} from '#lib/mail/readingPaneContext.js';
	import {
		announceBulkActionsAvailable,
		deleteConversationMembers,
		flagConversationMembers,
		markConversationMembersSeen,
		moveConversationMembers,
		type ConversationBulkContext
	} from '#lib/mail/conversationBulk.js';
	import { archiveTargetFor } from '#lib/mail/mailbox.js';
	import {
		printableSelection,
		printInProgress,
		printMessages,
		refusePrintWhileBusy
	} from '#lib/mail/printMessages.js';
	import { forwardMessage, replyToMessage } from '#lib/mail/actions.js';
	import {
		isExpandable,
		printOrder,
		resolveConversationMembers,
		resolveSelectedConversations,
		selectableMessagesOf,
		toBulkTargets,
		type BulkTargets,
		type ConversationScope,
		type ResolvedConversation
	} from '#lib/mail/conversationResolve.js';
	import {
		createConversationSelection,
		type SelectableConversation
	} from '#lib/mail/conversationSelection.js';
	import { createThreadMemberCache } from '#lib/mail/threadMembers.js';
	import {
		focusRestoreScope,
		isAnotherListing,
		isFocusUnclaimed,
		userHasMovedOn,
		type FocusRestoreScope
	} from '#lib/mail/focusOrigin.js';
	import type { ListingContext } from '#lib/mail/currentListing.js';
	import type { RowActions } from '#lib/mail/rowActions.js';
	import Icon from '#lib/components/Icon.svelte';
	import MessageFlags from '#lib/components/MessageFlags.svelte';
	import MessageRowActionsMenu from '#lib/components/MessageRowActionsMenu.svelte';
	import {
		clearListFocusRestore,
		listFocusRestore,
		selectedMessage,
		type ListFocusRestore
	} from '#lib/stores/selectedMessage.js';
	import { announcePolite } from '#lib/stores/toasts.js';
	import { readStateShortcut } from '#lib/shortcuts/globalShortcuts.js';
	import { nativeControlClass } from '#lib/components/ui/native-control/index.js';
	import { focusRingInset } from '#lib/components/ui/focus-ring/index.js';
	import { badgeVariants } from '#lib/components/ui/badge/index.js';
	import type {
		ConversationSummaryResponse,
		FolderResponse,
		MailSummaryResponse
	} from '#lib/types.js';
	import { getContext, onDestroy, tick, untrack } from 'svelte';
	import { SvelteSet } from 'svelte/reactivity';
	import { get } from 'svelte/store';

	// Conversation treegrid — one top-level row per thread (its newest message in
	// the folder + count badge). An expanded thread lists every message it holds
	// as a level-2 child row, the newest one included: the parent row shows that
	// message but stands for the conversation, so leaving it out of the children
	// made it the one message that could not be ticked by itself. Singletons are
	// leaves. Cross-folder scope: in a regular folder the children span the whole
	// thread minus trash, junk, drafts and sent (a copy that lives elsewhere — an
	// archived reply inside an inbox thread — shows inline, tagged with its
	// folder), while Trash, Junk, Drafts and Sent views stay folder-scoped: a
	// received conversation is about the mail that arrived, and the user's own
	// replies are a folder of their own. That scope is decided by the server and
	// asked for by folderRef — the thread endpoint hands back exactly the messages
	// the row's badge counted, so the child rows always match the badge instead of
	// depending on this component re-deriving the same rule from IMAP roles. Same
	// roving-cell model as MessageList (Enter/click opens), plus treegrid
	// expand/collapse and a select column driving conversation bulk actions:
	// selecting a conversation targets its members in the folder in view only
	// (resolved at action time) — a delete from the inbox must never reach the
	// archived copies. Expanded member rows carry a checkbox of their own, so a
	// single message of a thread can be acted on; a partly ticked thread announces
	// itself as `mixed`. Rows open under their own folder, not the folder in view.
	// The expand toggle owns a column of its own, like the flat list's row-actions
	// menu: a screen reader has to be able to reach and operate it as a button.
	// aria-expanded on the row plus ArrowRight/ArrowLeft is the WAI-ARIA treegrid
	// contract, but it is not reachable in a screen reader's browse mode, which
	// swallows unmodified arrow keys for its own navigation -- the caret used to be
	// an aria-hidden span, so the only way to expand a thread was the mouse.
	const COL_SELECT = 0;
	const COL_EXPAND = 1;
	const COL_STATUS = 2;
	const COL_SUBJECT = 3;
	const COL_SENDER = 4;
	const COL_DATE = 5;
	const COL_ACTIONS = 6;
	const MAX_COL = COL_ACTIONS;

	let gridElement = $state<HTMLDivElement | null>(null);
	let emptyStateElement = $state<HTMLParagraphElement | null>(null);
	const grid = createRovingGrid({
		element: () => gridElement,
		initialCol: COL_SUBJECT,
		maxCol: MAX_COL
	});

	/*
	 * Expansion and selection are both per-view state machines, and both live in
	 * modules of their own (mail/threadMembers.ts, mail/conversationSelection.ts)
	 * so they can be unit tested — inside a component they were reachable only by
	 * clicking. What stays here is what the view knows and they do not: which
	 * folder is open, and which of a thread's messages this view may act on.
	 */
	const memberCache = createThreadMemberCache({
		context: () =>
			$conversationsState.status === 'ready'
				? {
						accountId: $conversationsState.context.accountId,
						folderName: $conversationsState.context.folderName
					}
				: null,
		/*
		 * Folder-scoped on purpose (see api/mailRead.ts): the server returns
		 * exactly the messages the row's badge counted — the excluded folders
		 * filtered and the copies of one mail (Gmail's INBOX + All Mail) collapsed
		 * — so the child rows always add up to the badge instead of this component
		 * re-deriving the same rule from IMAP roles.
		 */
		fetchMembers: async ({ accountId, folderName }, threadId) =>
			(await getThread(accountId, threadId, folderName)).messages,
		onLoadError: (error) =>
			announcePolite(`${$_('messages.grouping.loadError')} ${toErrorMessage(error)}`)
	});
	/*
	 * The threads the user asked to expand whose members are still on the way:
	 * the rows that read as busy. Not every load of members: a row action (Ctrl+Q,
	 * Ctrl+U, the row menu) loads them too, to know what it acts on, and a busy
	 * row then had NVDA read "busy, collapsed" on the focused row before the
	 * action's own announcement, for rows that were never about to change (#1105).
	 */
	const expanding = new SvelteSet<string>();
	const selection = createConversationSelection();
	let bulkAction = $state<BulkAction | null>(null);
	let bulkError = $state<string | null>(null);

	const currentFolderName = $derived(
		$conversationsState.status === 'idle' ? '' : $conversationsState.context.folderName
	);
	const currentFolderRole = $derived(
		$folders.find((folder: FolderResponse) => folder.folderRef === currentFolderName)?.role
	);
	/*
	 * The trash and the junk folder can be emptied from the bar (#1078). The
	 * bar's own busy rule covers it like the other actions: one at a time.
	 */
	const emptyAction = $derived(
		$conversationsState.status === 'idle'
			? null
			: emptyFolderAction(
					$conversationsState.context.accountId,
					$folders.find((folder: FolderResponse) => folder.folderRef === currentFolderName),
					$_,
					{
						isBusy: () => bulkAction !== null,
						set: (busy) => (bulkAction = busy ? 'empty' : null)
					}
				)
	);
	const folderRoleByRef = $derived(
		new Map($folders.map((folder: FolderResponse) => [folder.folderRef, folder.role]))
	);
	// In Drafts/Sent the sender is always the account owner, so the column shows
	// the recipient. The header follows the view, but each cell follows its own
	// message: those two views are folder-scoped today, yet a cell that read the
	// view instead of its own row would label a foreign member with the account's
	// own address the moment the scope changes again.
	const viewShowsRecipients = $derived(
		currentFolderRole === 'DRAFTS' || currentFolderRole === 'SENT'
	);

	const moveTargets = $derived(moveTargetsFor($folders, currentFolderName));
	const pageConversations = $derived(
		$conversationsState.status === 'ready' ? $conversationsState.page.content : []
	);
	// What can be ticked: not a deleted message whose row stays for the reload.
	const pageRepIds = $derived(
		pageConversations
			.map((conversation) => conversation.latest.stableId)
			.filter((stableId) => !isLeaving($conversationsState, stableId))
	);
	const conversationByThread = $derived(
		new Map(
			pageConversations
				.filter((conversation) => conversation.threadId != null)
				.map((conversation) => [conversation.threadId as string, conversation])
		)
	);
	const hasSelection = $derived(!selection.isEmpty);
	const allSelected = $derived(
		pageRepIds.length > 0 && pageRepIds.every((id) => selection.isConversationSelected(id))
	);
	const someSelected = $derived(
		!allSelected &&
			(pageRepIds.some((id) => selection.isConversationSelected(id)) || selection.memberCount > 0)
	);
	/*
	 * What the toolbar reports. Whole conversations and individually ticked
	 * messages are counted separately rather than summed: a selected conversation
	 * stands for a number of messages this component does not know until it
	 * resolves the thread, and rounding that off to "3 selected messages" would
	 * announce a number the action then contradicts.
	 */
	const selectionSummary = $derived.by(() => {
		const { conversationCount, memberCount } = selection;
		const conversations =
			conversationCount > 0
				? $_('messages.grouping.selectedConversations', { values: { count: conversationCount } })
				: '';
		const messages =
			memberCount > 0 ? $_('messages.selectedCount', { values: { count: memberCount } }) : '';
		if (conversations && messages) return `${conversations}, ${messages}`;
		return conversations || messages;
	});

	// Effective pane mode from the mail layout; the `off` fallback keeps arrow
	// keys from navigating if the list ever renders outside that layout.
	const readingPaneCtx =
		getContext<EffectiveReadingPaneContext>(EFFECTIVE_READING_PANE_CONTEXT_KEY) ??
		({ pane: 'off' } satisfies EffectiveReadingPaneContext);

	type MemberRow = {
		kind: 'member';
		threadId: string;
		message: MailSummaryResponse;
	};

	type VisibleRow =
		| {
				kind: 'conversation';
				conversation: ConversationSummaryResponse;
		  }
		| MemberRow;

	/*
	 * Flattened parent + expanded-children list the roving grid navigates over.
	 *
	 * The children are the fetched member list as it came, in thread order — the
	 * representative among them, listed again under the parent row it also fills
	 * (Outlook expands a conversation the same way). Two reasons it is not
	 * dropped: it is a message of the thread like any other, and dropping it left
	 * the newest message as the only one that could not be ticked on its own —
	 * the parent's checkbox stands for the whole conversation, not for that one
	 * message.
	 */
	const visibleRows = $derived.by<VisibleRow[]>(() => {
		if ($conversationsState.status !== 'ready') return [];
		const rows: VisibleRow[] = [];
		for (const conversation of $conversationsState.page.content) {
			rows.push({ kind: 'conversation', conversation });
			const id = conversation.threadId;
			if (id && memberCache.isExpanded(id)) {
				for (const message of memberCache.membersOf(id)) {
					rows.push({ kind: 'member', threadId: id, message });
				}
			}
		}
		return rows;
	});

	// Ctrl+. steps through an expanded thread message by message, and only this
	// list knows which threads are expanded.
	$effect(() => {
		if ($conversationsState.status !== 'ready') return;
		noteExpandedMembers(visibleRows.filter((row) => row.kind === 'member'));
	});

	// Before the effect below, which moves the position by the new rows.
	$effect(() => {
		// A conversation goes by its thread: a new message in it brings a new
		// representative, and usually a new place.
		grid.followRenderedRow(
			visibleRows.map((row) =>
				row.kind === 'conversation' && row.conversation.threadId != null
					? `thread:${row.conversation.threadId}`
					: rowKey(row)
			)
		);
	});

	// Ctrl+. in the reading pane changes the open message with focus out there.
	// An expanded thread shows its newest message on two rows; the position stays
	// on whichever of them it is already on. Once for as long as the list
	// shows it: a reload with the same message open leaves the position on the row
	// the user left the list from.
	let followedOpenId: string | null = null;
	$effect(() => {
		const openId = $selectedMessage?.stableId;
		const shows = (row: VisibleRow | undefined) =>
			row !== undefined && rowMessage(row).stableId === openId;
		const index = visibleRows.findIndex(shows);
		if (!openId || index < 0) {
			followedOpenId = null;
			return;
		}
		if (openId === followedOpenId) return;
		followedOpenId = openId;
		if (!shows(visibleRows[untrack(() => grid.row)])) grid.followRow(index);
	});

	/**
	 * The count the row shows. Once the members are loaded it is their number
	 * rather than the listing's, because the two come from separate calls to the
	 * same server-side scope: if the role resolution degraded between them (IMAP
	 * went down, so the second call fell back to folder-scoped) the listing's count
	 * would contradict the rows rendered underneath it. Collapsed rows have nothing
	 * to contradict and keep the listing's count.
	 */
	function displayedCount(conversation: ConversationSummaryResponse): number {
		const loaded = memberCache.loaded(conversation.threadId);
		return loaded ? loaded.length : conversation.messageCount;
	}

	/**
	 * Opens a message that lives in `folderName` (a drafts folder opens the
	 * composer instead). `focusBody` marks a deliberate open (Enter/Space, double
	 * click) — only then does the reading cursor move into the message body. A row
	 * change that follows the roving focus in a split pane opens with the opposite
	 * intent, so focus stays on the grid cell and the next Arrow key keeps
	 * navigating (mail/bodyFocus.ts).
	 *
	 * The folder comes from the message, never from the view: an expanded thread
	 * shows members of other folders, and routing those through the folder in view
	 * would open a draft read-only instead of in the composer and hand the message
	 * route a folder the message is not in — which is what the layout header, the
	 * back link and the move control all read.
	 */
	async function openMessage(
		stableId: string,
		folderName: string,
		options: { focusBody?: boolean } = {}
	): Promise<void> {
		if ($conversationsState.status !== 'ready' || isLeaving($conversationsState, stableId)) return;
		const { accountId } = $conversationsState.context;
		if (folderRoleByRef.get(folderName) === 'DRAFTS') {
			await goto(rowHref(stableId, folderName));
			return;
		}
		if (options.focusBody) requestBodyFocus(stableId);
		else suppressBodyFocus(stableId);
		/*
		 * `reset: false` because focus here is ours to place, not SvelteKit's —
		 * the flat list's reason (see handleSelect in MessageList.svelte). Without
		 * it the post-navigation reset dropped focus to <body> and a queued
		 * refocus put it back on the row, so one Arrow press announced the row
		 * twice. A deliberate open still moves the reading cursor into the body
		 * through `requestBodyFocus`, not through the reset.
		 */
		await goto(messageHref(accountId, folderName, stableId), { reset: false });
	}

	/**
	 * Where a row's subject link points. Mirrors openMessage — the message's own
	 * folder, the Drafts detour into the composer — so an assistive technology
	 * that follows the link natively lands in the same place as activating it.
	 */
	function rowHref(stableId: string, folderName: string): string {
		if ($conversationsState.status !== 'ready') return '';
		if (folderRoleByRef.get(folderName) === 'DRAFTS') return draftHref(stableId);
		return messageHref($conversationsState.context.accountId, folderName, stableId);
	}

	/** Opens a conversation by its representative (newest in-folder) message. */
	function openConversation(
		row: ConversationSummaryResponse,
		options: { focusBody?: boolean } = {}
	): Promise<void> {
		return openMessage(row.latest.stableId, row.latest.folderName, options);
	}

	function conversationLabel(row: ConversationSummaryResponse): string {
		const size = $_('messages.grouping.threadSize', { values: { count: displayedCount(row) } });
		if (row.unreadCount > 0) {
			return `${size}, ${$_('messages.grouping.threadUnread', { values: { count: row.unreadCount } })}`;
		}
		return size;
	}

	/**
	 * Whether a top-level row really stands for a thread. A row holding a single
	 * message is a message, not a conversation — calling it one promises a thread
	 * the row does not have and tells a screen-reader user that an action will
	 * reach more than the one mail it actually touches. Same threshold as the
	 * count badge, so what is announced matches what is rendered; every label
	 * that has to choose a word for the row goes through here so the checkbox and
	 * the actions menu cannot drift apart.
	 */
	function isThread(conversation: ConversationSummaryResponse): boolean {
		return displayedCount(conversation) > 1;
	}

	/** The checkbox label — see {@link isThread}. */
	function selectionLabel(conversation: ConversationSummaryResponse): string {
		const values = { subject: conversation.latest.subject || $_('messages.noSubject') };
		return isThread(conversation)
			? $_('messages.grouping.selectConversation', { values })
			: $_('messages.selectMessage', { values });
	}

	/**
	 * What identifies one message *inside* a thread: who it is with and when.
	 * Not the subject — that belongs to the conversation and every member shares
	 * it, so naming members by it repeats one string per message. The timestamp
	 * is the one the row renders, clock included (formatThreadMemberDate), which
	 * is what tells two replies from the same person on the same day apart;
	 * announcing what is rendered rather than a figure of its own also means the
	 * label needs no separate explanation.
	 *
	 * One source for every label that names a member — the checkbox, the row's
	 * link and the actions menu. Three copies of this reasoning would drift the
	 * way any three copies do.
	 */
	interface MemberIdentity {
		values: { counterpart: string; date: string };
		toRecipient: boolean;
	}

	function memberIdentity(message: MailSummaryResponse): MemberIdentity {
		const toRecipient = showRecipientsFor(message);
		/*
		 * The fallback lives here rather than at each call site because the
		 * counterpart really can be missing — `recipientsTo` is nullable, which a
		 * draft saved without a To header produces — and every label built from it
		 * needs a word there. Until now the checkbox rendered its "select the
		 * message from {counterpart}" string with the slot empty — a stray comma
		 * ahead of the date — and the row's link below would have had no
		 * accessible name at all.
		 */
		const counterpart = (toRecipient ? message.recipientsTo : message.sender) || '';
		return {
			toRecipient,
			values: {
				counterpart:
					counterpart || (toRecipient ? $_('messages.noRecipient') : $_('messages.unknownSender')),
				date: formatThreadMemberDate(message.receivedAt, $appLocale ?? 'cs')
			}
		};
	}

	/**
	 * The checkbox label of a member row — see {@link memberIdentity}. Takes the
	 * resolved identity rather than the message, like its sibling below: the row
	 * template resolves it once and hands it to every label, so the timestamp is
	 * formatted once per row instead of once per label.
	 */
	function memberSelectionLabel({ values, toRecipient }: MemberIdentity): string {
		return toRecipient
			? $_('messages.grouping.selectMemberTo', { values })
			: $_('messages.grouping.selectMemberFrom', { values });
	}

	/** The actions-menu trigger of a member row — see {@link memberIdentity}. */
	function memberActionsLabel({ values, toRecipient }: MemberIdentity): string {
		return toRecipient
			? $_('messages.rowActions.memberTriggerTo', { values })
			: $_('messages.rowActions.memberTriggerFrom', { values });
	}

	/** Whether this row's counterpart is its recipient — see viewShowsRecipients. */
	function showRecipientsFor(message: MailSummaryResponse): boolean {
		const role = folderRoleByRef.get(message.folderName);
		return role === 'DRAFTS' || role === 'SENT';
	}

	/**
	 * Toggles a thread's expansion. Expansion is committed only after members
	 * load, so a failed fetch leaves the row collapsed with an announced error.
	 *
	 * `focus` is where the reading cursor goes once the rows are in, and the two
	 * callers deliberately ask for different things. ArrowRight says `parent`:
	 * that is the WAI-ARIA treegrid contract, where expanding a node leaves focus
	 * on it and a second ArrowRight steps into the children. The toggle button
	 * says `firstMember`, because it is the browse-mode path — a screen reader
	 * never delivers ArrowRight here and sends Enter as a click — and there the
	 * cost is not one keystroke but reading: the cursor would otherwise walk the
	 * rest of the parent row (status, sender, date, the actions trigger, each
	 * naming the same subject) before reaching the message the user expanded the
	 * thread to get to. The oldest message is where a conversation is read from.
	 *
	 * What that costs is the button relabelling itself under a focus that stayed
	 * put ("Sbalit konverzaci …"), which used to be how the keypress confirmed
	 * itself. The polite announcement covers it — it says how many messages
	 * appeared, which is the more useful half — and ArrowLeft on a member returns
	 * to the parent, so the collapse toggle is one key away.
	 *
	 * Collapsing keeps focus exactly where it was for both callers: the button
	 * that collapsed the thread is still under the cursor, and moving off it
	 * would take the user away from the control they just used.
	 */
	async function toggleExpand(
		conversation: ConversationSummaryResponse,
		focus: 'parent' | 'firstMember'
	): Promise<void> {
		const id = conversation.threadId;
		if (id == null || !isExpandable(conversation)) return;
		if (memberCache.isExpanded(id)) {
			memberCache.collapse(id);
			announcePolite($_('messages.grouping.collapsed'));
			if (focus === 'parent') {
				await tick();
				focusRowOfThread(id, 'conversation');
			}
			return;
		}
		expanding.add(id);
		let members: MailSummaryResponse[] | null;
		try {
			members = await memberCache.load(id);
		} finally {
			expanding.delete(id);
		}
		if (!members) return;
		// Silent when the cache refuses: the view moved on while the fetch ran, so
		// the members never reached it. Announcing a count here would name rows the
		// grid is not about to render.
		if (!memberCache.expand(id)) return;
		announcePolite(
			$_('messages.grouping.revealed', {
				values: { count: memberCache.membersOf(id).length }
			})
		);
		await tick();
		// A thread with no member row to land on falls back to its parent rather
		// than leaving focus on a control that has just changed meaning.
		if (focus === 'firstMember' && focusRowOfThread(id, 'member')) return;
		focusRowOfThread(id, 'conversation');
	}

	/**
	 * The cell a row is approached through — whatever carries its identity, so a
	 * cursor arriving there hears which row it is on. That is the subject for a
	 * conversation and the counterpart for a member: a member's subject cell is
	 * deliberately empty, because the subject belongs to the thread, so landing
	 * there would announce nothing at all.
	 */
	function readingAnchorCol(kind: VisibleRow['kind']): number {
		return kind === 'conversation' ? COL_SUBJECT : COL_SENDER;
	}

	/**
	 * Whether a row's cell in this column says nothing: no text and no name, as a
	 * member's subject cell, or an expanded conversation row's sender and date
	 * (the template says why each stays empty). Read from the cell as rendered,
	 * so the answer cannot drift from the template.
	 */
	function cellSaysNothing(rowIndex: number, col: number): boolean {
		const cell = gridElement?.querySelector(
			`[data-row-index="${rowIndex}"] [data-cell-target][data-col="${col}"]`
		);
		if (!cell) return false;
		return !cell.getAttribute('aria-label')?.trim() && !cell.textContent?.trim();
	}

	/**
	 * The columns whose cell states a property of the message and nothing about
	 * the row it is in. The select, expand and actions cells name their row (a
	 * checkbox selects "the conversation …" or "the message from …"), and the
	 * subject cell is a conversation's anchor.
	 */
	const PROPERTY_COLS: ReadonlySet<number> = new Set([COL_STATUS, COL_SENDER, COL_DATE]);

	/**
	 * Where Arrow Up or Arrow Down from `fromRow` lands in `toRow`. The column
	 * stays, which in an expanded thread read too little (#1106), so the move
	 * lands on the target row's reading anchor instead:
	 *
	 * - when the cell in that column says nothing, as a member's subject does:
	 *   NVDA read just the row number;
	 * - when it crosses between a conversation row and a thread message from a
	 *   column that states only a property: leaving a thread in the sender
	 *   column, where expanding puts the cursor, read the next conversation's
	 *   sender, and nothing told that the thread was behind (heard with NVDA in
	 *   the listen of #1106).
	 *
	 * A cell that names its row keeps the column, so ticking messages one under
	 * another stays in the select column.
	 */
	function verticalTargetCol(fromRow: number, fromCol: number, toRow: number): number {
		const target = visibleRows[toRow];
		const crossing = visibleRows[fromRow]?.kind !== target.kind;
		return (crossing && PROPERTY_COLS.has(fromCol)) || cellSaysNothing(toRow, fromCol)
			? readingAnchorCol(target.kind)
			: fromCol;
	}

	/**
	 * Moves the roving cursor to this thread's parent row, or to the first of its
	 * member rows, on that row's reading anchor. Returns whether such a row was
	 * there to move to.
	 */
	function focusRowOfThread(threadId: string, kind: VisibleRow['kind']): boolean {
		const index = visibleRows.findIndex((row) =>
			row.kind === 'conversation'
				? kind === 'conversation' && row.conversation.threadId === threadId
				: kind === 'member' && row.threadId === threadId
		);
		if (index < 0) return false;
		grid.moveTo(index, readingAnchorCol(kind));
		return true;
	}

	/** Moves focus from a child row up to its parent conversation row. */
	function focusParentRow(rowIndex: number): void {
		for (let index = rowIndex - 1; index >= 0; index -= 1) {
			if (visibleRows[index].kind === 'conversation') {
				grid.moveTo(index, COL_SUBJECT);
				return;
			}
		}
	}

	/*
	 * The selection state machine itself is in mail/conversationSelection.ts; what
	 * follows only maps a conversation to the ids it works in — the representative
	 * stableId a whole-thread tick is stored under, the thread id its members hang
	 * off, and (for a member tick) the folder-scoped set selectableMessagesOf
	 * builds (mail/conversationResolve.ts).
	 */
	function conversationChecked(conversation: ConversationSummaryResponse): boolean {
		return selection.isConversationSelected(conversation.latest.stableId);
	}

	function conversationMixed(conversation: ConversationSummaryResponse): boolean {
		return selection.isMixed(conversation.latest.stableId, conversation.threadId);
	}

	function toggleConversation(
		conversation: ConversationSummaryResponse,
		isSelected: boolean
	): void {
		selection.toggleConversation(selectableConversation(conversation), isSelected);
	}

	/** The ids of `selectableMessagesOf` but for a deleted message whose row stays for the reload. */
	function actionableIdsOf(
		conversation: ConversationSummaryResponse,
		members: readonly MailSummaryResponse[]
	): string[] {
		return selectableMessagesOf(conversation, members, currentFolderName)
			.map((own) => own.stableId)
			.filter((stableId) => !isLeaving($conversationsState, stableId));
	}

	/**
	 * The conversation with every message its row stands for: those the listing
	 * named, and those of the thread once it is loaded, which is newer.
	 */
	function selectableConversation(
		conversation: ConversationSummaryResponse
	): SelectableConversation {
		const { latest, threadId, folderMessageIds } = conversation;
		const loaded = memberCache.isExpanded(threadId) ? memberCache.loaded(threadId) : undefined;
		return {
			repId: latest.stableId,
			threadId,
			messageIds: [
				...folderMessageIds.filter((stableId) => !isLeaving($conversationsState, stableId)),
				...(loaded ? actionableIdsOf(conversation, loaded) : [])
			]
		};
	}

	function toggleMember(
		conversation: ConversationSummaryResponse,
		message: MailSummaryResponse,
		isSelected: boolean
	): void {
		const threadId = conversation.threadId;
		if (threadId == null) return;
		const selectable = selectableConversation(conversation);
		const actionableIds = actionableIdsOf(conversation, memberCache.membersOf(threadId));
		selection.toggleMember({
			...selectable,
			threadId,
			// While the thread is fetched again, the listing can name a message the
			// open thread does not show yet: the last tick must not select that too.
			messageIds: memberCache.loaded(threadId) ? selectable.messageIds : actionableIds,
			actionableIds,
			memberId: message.stableId,
			isSelected
		});
	}

	function handleSelectAll(checked: boolean): void {
		if (checked) selection.selectAll(pageConversations.map(selectableConversation));
		else selection.clear();
	}

	/**
	 * The bar's Clear button goes with the selection, and focus would go with it to
	 * `<body>`. It moves back to the row the user left the list from first, on its
	 * reading anchor: the checkbox there would only say what was just cleared.
	 */
	function clearSelection(): void {
		const row = visibleRows[grid.row];
		if (row) grid.focusNow(grid.row, readingAnchorCol(row.kind));
		selection.clear();
	}

	/**
	 * What a resolution reads from this view: the folder in view and a fresh
	 * load of a thread through the member cache. The rules themselves — folder
	 * scope, a fresh thread, all or nothing — are in mail/conversationResolve.ts.
	 */
	function resolveScope(): ConversationScope | null {
		if ($conversationsState.status !== 'ready') return null;
		return {
			folderName: $conversationsState.context.folderName,
			loadMembers: (threadId) => memberCache.load(threadId)
		};
	}

	/** The selection resolved per conversation, in the order the list shows it. */
	async function resolveSelected(): Promise<ResolvedConversation[] | null> {
		const scope = resolveScope();
		return scope ? resolveSelectedConversations(pageConversations, selection, scope) : null;
	}

	/** The selection as the bulk actions take it. */
	async function resolveSelection(): Promise<BulkTargets | null> {
		const resolvedAll = await resolveSelected();
		return resolvedAll ? toBulkTargets(resolvedAll) : null;
	}

	/**
	 * The selection as it goes on paper: conversations in the order the list
	 * shows them, and each one's messages oldest first, the way a thread reads.
	 */
	async function resolvePrintSelection(): Promise<string[] | null> {
		const resolvedAll = await resolveSelected();
		return resolvedAll ? resolvedAll.flatMap((resolved) => printOrder(resolved.messages)) : null;
	}

	/**
	 * Every member of one conversation in the folder in view — what its row's
	 * menu acts on, the same set the bulk bar takes for a ticked conversation: the
	 * messages the row stands for, not one that came since.
	 */
	async function resolveWholeConversation(
		conversation: ConversationSummaryResponse
	): Promise<ResolvedConversation | null> {
		const scope = resolveScope();
		if (!scope) return null;
		const { messageIds } = selectableConversation(conversation);
		return resolveConversationMembers(
			conversation,
			(stableId) => messageIds.includes(stableId),
			scope
		);
	}

	async function printSelected(): Promise<void> {
		if (!hasSelection || bulkAction || $conversationsState.status !== 'ready') return;
		// Before resolving: that loads thread members, for a job that cannot start.
		if (refusePrintWhileBusy()) return;
		bulkAction = 'print';
		bulkError = null;
		try {
			const ids = await resolvePrintSelection();
			if (!ids) {
				bulkError = $_('messages.grouping.bulkResolveFailed');
				return;
			}
			await printMessages(ids);
		} finally {
			bulkAction = null;
		}
	}

	/*
	 * Offered to Ctrl+P and the palette for as long as something is ticked. The
	 * bar prints the same way; the selection stays, as it does after Outlook
	 * prints.
	 */
	$effect(() => {
		if (!hasSelection) return;
		printableSelection.set({ summary: selectionSummary, print: printSelected });
		return () => printableSelection.set(null);
	});

	/** Counts the folders and pages shown, each of which starts with nothing selected. */
	let viewsShown = 0;

	async function runBulk(
		action: BulkAction,
		run: (memberIds: string[], ctx: ConversationBulkContext) => Promise<boolean>
	): Promise<void> {
		if (!hasSelection || bulkAction || $conversationsState.status !== 'ready') return;
		bulkAction = action;
		bulkError = null;
		const anchor = bulkFocusAnchor(action);
		runningActionAnchor = anchor;
		const view = viewsShown;
		const taken = selection.heldMessages();
		try {
			const resolved = await resolveSelection();
			if (!resolved) {
				// The member cache already announced the fetch failure; surface it in
				// the toolbar too and leave the selection untouched so a retry is one
				// click away.
				bulkError = $_('messages.grouping.bulkResolveFailed');
				return;
			}
			const { memberIds, unreadMemberIds, named } = resolved;
			const { accountId, folderName } = $conversationsState.context;
			const ctx: ConversationBulkContext = {
				accountId,
				folderName,
				folderRole: currentFolderRole,
				unreadMemberIds,
				named
			};
			const done = await run(memberIds, ctx);
			if (done) {
				// The bar's buttons go with the selection, and focus with them. When
				// nothing was done both stay, for another try.
				pendingRowFocus = anchor;
				// Only what the action took: the user may have ticked more while it ran.
				// Another folder shown by now began with nothing selected.
				if (view === viewsShown) selection.release(taken);
			}
		} catch (err) {
			bulkError = toErrorMessage(err);
		} finally {
			runningActionAnchor = null;
			bulkAction = null;
		}
	}

	function handleBulkDelete(): void {
		void runBulk('delete', (ids, ctx) => deleteConversationMembers(ids, ctx));
	}

	function handleBulkMoveTo(folderRef: string): void {
		void runBulk('move', (ids, ctx) => moveConversationMembers(ids, folderRef, ctx));
	}

	function handleBulkMarkSeen(seen: boolean): void {
		void runBulk(seen ? 'read' : 'unread', (ids, ctx) =>
			markConversationMembersSeen(ids, seen, ctx)
		);
	}

	/** Read state the row displays: a conversation is unread while any member is. */
	function rowSeen(row: VisibleRow): boolean {
		return row.kind === 'conversation' ? row.conversation.unreadCount === 0 : row.message.seen;
	}

	/**
	 * Whether this row can be selected and acted on from here. Actions in this
	 * view are folder-scoped by design, so a member living elsewhere (an archived
	 * reply inside an inbox thread) is off limits — and its parent has to be on
	 * the page, because every action resolves through that conversation. The
	 * selection cell and the actions cell both ask this one question: two cells
	 * that disagreed would offer a destructive menu on a row whose own checkbox
	 * says it is not actionable.
	 */
	function isRowActionableHere(row: VisibleRow): boolean {
		if (row.kind === 'conversation') return true;
		return row.message.folderName === currentFolderName && conversationByThread.has(row.threadId);
	}

	/*
	 * Row actions menu. Same pipeline as the bulk bar above — including the
	 * permanent-delete confirmation in the trash, which is why this cannot go
	 * through `mailbox.ts` like the flat list does — but scoped to one row
	 * instead of the selection. Failures land in the same toolbar error slot.
	 */
	let rowActionBusy = $state(false);

	/**
	 * Where focus goes once a row action or a bulk one settles, captured before
	 * it runs.
	 *
	 * A delete or move takes the acted-on row away, and the cell or menu trigger
	 * focus was on goes with it — the same hole the flat list closes with
	 * `listFocusRestore` (see the restore effect in MessageList.svelte). A star
	 * or read toggle keeps the row, and the restore lands back on it. Where the
	 * re-render itself takes focus, `heldFocus` below has already put it where
	 * this restore lands, so the restore then moves nothing.
	 *
	 * Rows are addressed by `rowKey`, not by stableId: the representative fills
	 * both a parent row and a child row of its expanded thread, so a stableId
	 * alone would be ambiguous here. `fallbacks` are tried in order for a row
	 * that does not come back, and `index` is the last resort.
	 */
	type RowFocusAnchor = {
		preferred: string;
		fallbacks: string[];
		index: number;
		col: number;
		/** The page the action ran on; see `rowAfterEmptiedPage`. */
		page: number;
		/** Where the user was when the action began. */
		scope: FocusRestoreScope;
		/** The row `heldFocus` put focus on meanwhile. */
		placed?: string;
	};
	let pendingRowFocus = $state<RowFocusAnchor | null>(null);
	// The anchor of the row action still running, for `heldFocus`: the restore
	// above is asked for only once the action is done, and the re-render that
	// removes the row comes before that.
	let runningActionAnchor: RowFocusAnchor | null = null;

	/**
	 * Whether the rows on screen are the ones the last reload brought. The
	 * restores land only then: during a reload the previous page stays up, and
	 * the row they would pick may be about to go.
	 */
	function settledPage(): boolean {
		return $conversationsState.status === 'ready' && !$conversationsState.refreshing;
	}

	/** The folder on screen. */
	function shownListing(): ListingContext | null {
		return $conversationsState.status === 'idle' ? null : $conversationsState.context;
	}

	/** The index of the page on screen. */
	function shownPage(): number {
		return $conversationsState.status === 'ready' ? $conversationsState.page.page : 0;
	}

	function rowThreadId(row: VisibleRow): string | null {
		return row.kind === 'conversation' ? row.conversation.threadId : row.threadId;
	}

	/**
	 * The acted-on row first — a toggle keeps it — and the rows to fall back on
	 * for the actions that remove it, nearest first.
	 *
	 * A conversation row's delete or move takes its member rows with it, so its
	 * fallbacks skip the rest of the thread: the row right below is usually just
	 * as gone. A member row's takes that one message, and the rest of the thread
	 * stays, so focus goes on in the thread first, as the flat list goes on to
	 * the next row: the next message, else the one before. Each of them is also
	 * looked for as a conversation row of its own, the row it gets when the
	 * thread is left with one message and is no longer expandable. Only then the
	 * rows around the thread. Skipping the thread for a member too sent focus
	 * past the messages left in it, heard with NVDA in the listen of #1104.
	 *
	 * Every row around the thread is listed, not the nearest two alone, because a
	 * bulk action can take those as well.
	 */
	function focusAnchorFor(row: VisibleRow): RowFocusAnchor {
		const rows = visibleRows;
		const key = rowKey(row);
		const index = rows.findIndex((candidate) => rowKey(candidate) === key);
		const threadId = rowThreadId(row);
		const after = rows.slice(index + 1);
		const before = rows.slice(0, Math.max(0, index)).reverse();
		const fallbacks: string[] = [];
		if (row.kind === 'member') {
			const siblings = [...after, ...before].filter(
				(candidate): candidate is MemberRow =>
					candidate.kind === 'member' && candidate.threadId === row.threadId
			);
			fallbacks.push(
				...siblings.map(rowKey),
				...siblings.map((sibling) => conversationRowKey(sibling.message.stableId))
			);
		}
		// A row without a thread is on its own, so no other row goes with it.
		const outsideThread = (candidate: VisibleRow): boolean =>
			threadId === null || rowThreadId(candidate) !== threadId;
		fallbacks.push(
			...threadKeys(row),
			...[...after, ...before]
				.filter(outsideThread)
				.flatMap((neighbour) => [rowKey(neighbour), ...threadKeys(neighbour)])
		);
		return {
			preferred: key,
			fallbacks,
			index: Math.max(0, index),
			col: grid.col,
			page: shownPage(),
			scope: focusRestoreScope(shownListing())
		};
	}

	/**
	 * What a conversation row is found by when an action took the message that
	 * represented it and left others, whether by the user's choice or because the
	 * server refused them: another one represents it then, under another `rowKey`.
	 * The thread is the same, also where it is closed and names no other message.
	 */
	function threadKeys(row: VisibleRow): string[] {
		if (row.kind === 'member' || row.conversation.threadId == null) return [];
		return [`thread:${row.conversation.threadId}`];
	}

	/**
	 * Where focus goes after a bulk action. A delete or a move is anchored to the
	 * first row it takes something from, so focus lands on the next row that
	 * stays; a change of read state keeps the rows, and focus goes back to the
	 * one the user left the list from. A thread collapsed with messages ticked in
	 * it is represented by its conversation row. Always the reading anchor: the
	 * checkbox the user ticked last says nothing about what happened.
	 */
	function bulkFocusAnchor(action: BulkAction): RowFocusAnchor | null {
		const row =
			action === 'delete' || action === 'move'
				? visibleRows.find((candidate) =>
						candidate.kind === 'member'
							? selection.isMemberTicked(candidate.message.stableId)
							: conversationChecked(candidate.conversation) ||
								(conversationMixed(candidate.conversation) &&
									!memberCache.isExpanded(candidate.conversation.threadId))
					)
				: visibleRows[grid.row];
		return row ? { ...focusAnchorFor(row), col: readingAnchorCol(row.kind) } : null;
	}

	$effect(() => {
		const anchor = pendingRowFocus;
		if (!anchor || !settledPage() || !gridElement) return;
		const rows = visibleRows;
		if (rows.length === 0) {
			// The grid itself is gone; the empty state takes focus instead (below).
			pendingRowFocus = null;
			return;
		}
		/*
		 * The reload behind every row action refetches the expanded threads, and
		 * until that lands the rows under them are the ones from before the
		 * action: a member the action took away is still listed. Looking now
		 * found it, or took the fallback while the member rows were not there at
		 * all, and the next key acted on another message (#1107). Wait, as the
		 * store-driven restore below does, so the row is taken from rows that no
		 * longer move.
		 */
		if (memberCache.loadingCount > 0) return;

		const { index, col } = rowFocusTarget(anchor, rows);
		const frame = requestAnimationFrame(() => {
			if (
				!isAnotherListing(anchor.scope, shownListing()) &&
				!userHasMovedOn(anchor.scope, gridElement, (row) => {
					const key = row.getAttribute('data-row-key');
					return key === anchor.preferred || key === anchor.placed;
				})
			) {
				grid.moveTo(index, col);
			}
			pendingRowFocus = null;
		});
		return () => cancelAnimationFrame(frame);
	});

	/**
	 * The row an anchor lands on among `rows`, and in which column.
	 *
	 * Landing back on the same row keeps the column the user was in — it is the
	 * same message, so the menu trigger still names it. Any other row is
	 * approached through its reading anchor: the actions column would announce a
	 * *different* message's menu and the select column a checkbox that says
	 * nothing about what just happened. Same rule as the flat list's restore
	 * effect. The column is resolved from the row actually landed on, not from
	 * the row that was asked for: which column is the anchor depends on the kind
	 * of row, and a fallback can be a conversation where the lost row was a
	 * member. A row that waits for the reload to go is passed over, as it is about
	 * to take focus with it, unless every row goes.
	 */
	function rowFocusTarget(
		anchor: RowFocusAnchor,
		rows: VisibleRow[]
	): { index: number; col: number } {
		const indexOf = (key: string): number =>
			rows.findIndex(
				(row) =>
					(rowKey(row) === key || threadKeys(row).includes(key)) &&
					!isLeaving($conversationsState, rowMessage(row).stableId)
			);
		let index = indexOf(anchor.preferred);
		if (index >= 0) return { index, col: anchor.col };
		for (const fallback of anchor.fallbacks) {
			index = indexOf(fallback);
			if (index >= 0) break;
		}
		if (index < 0) {
			// Back on the page before, the row next to the lost one is the last.
			index = shownPage() < anchor.page ? rows.length - 1 : Math.min(anchor.index, rows.length - 1);
		}
		return { index, col: readingAnchorCol(rows[index].kind) };
	}

	/*
	 * Focus that a re-render of the rows takes out of the grid goes back in the
	 * same flush, before a frame is drawn (#1104). Two things take it: a row that
	 * moves is detached and put back, which costs it focus, and a row that goes
	 * takes focus with it. Focus then sits on <body> until a restore, and a
	 * screen reader told of it reads the page, the main region and the grid
	 * again before the row, on every row action. A moved row is focused again
	 * as it was. A removed row is the acted-on row of a running or settling row
	 * action, and focus goes where that action's restore will put it, so the
	 * restore then finds it there and moves nothing; a row that went for any
	 * other reason, such as a sync, is left to the existing restores. Focus
	 * that stayed has the roving position follow it, for rows that moved under
	 * it without taking it (`followFocus`).
	 */
	let heldFocus: { key: string; index: number; col: number } | null = null;

	$effect.pre(() => {
		void visibleRows;
		heldFocus = null;
		const active = document.activeElement;
		if (!gridElement || !(active instanceof HTMLElement) || !gridElement.contains(active)) return;
		const key = active.closest('[role="row"]')?.getAttribute('data-row-key');
		if (key) heldFocus = untrack(() => ({ key, index: grid.row, col: grid.col }));
	});

	$effect(() => {
		const rows = visibleRows;
		const held = heldFocus;
		heldFocus = null;
		if (!held || !gridElement) return;
		if (gridElement.contains(document.activeElement)) {
			grid.followFocus();
			return;
		}
		const index = rows.findIndex((row) => rowKey(row) === held.key);
		if (index >= 0) {
			grid.focusNow(index, held.col);
			return;
		}
		if (rows.length === 0) return;
		const early = placedEarly;
		if (early?.key === held.key && early.restore === untrack(() => $listFocusRestore)) {
			// The row changed its key: another message represents the thread now.
			const found = early.anchor
				? rowFocusTarget(early.anchor, rows).index
				: restoreRowIndex(early.restore, rows);
			const at = found >= 0 ? found : Math.min(held.index, rows.length - 1);
			early.key = rowKey(rows[at]);
			grid.focusNow(at, held.col);
			return;
		}
		const anchor = untrack(() => runningActionAnchor ?? pendingRowFocus);
		if (!anchor || anchor.preferred !== held.key) return;
		const target = rowFocusTarget(anchor, rows);
		anchor.placed = rowKey(rows[target.index]);
		grid.focusNow(target.index, target.col);
	});

	/*
	 * The same for focus on a button of the bulk bar, which goes with the
	 * selection: at once for a delete or a move, whose rows wait for the reload.
	 * It goes where the restore of the running action will put it, else to the row
	 * the user left the list from.
	 *
	 * Only when the bar was there: a list that mounts replaces a page whose focus
	 * goes with it too, and after a navigation focus belongs on the heading.
	 */
	let focusOfEmptiedBar: Element | null = null;
	let bulkBarShown = false;

	$effect.pre(() => {
		const shown = hasSelection;
		focusOfEmptiedBar = bulkBarShown && !shown ? document.activeElement : null;
		bulkBarShown = shown;
	});

	$effect(() => {
		if (hasSelection) return;
		const lost = focusOfEmptiedBar;
		focusOfEmptiedBar = null;
		if (!lost || lost.isConnected || document.activeElement !== document.body) return;
		untrack(() => {
			const rows = visibleRows;
			if (rows.length === 0) return;
			const anchor = runningActionAnchor ?? pendingRowFocus;
			if (!anchor) {
				const row = rows[grid.row];
				if (row) grid.focusNow(grid.row, readingAnchorCol(row.kind));
				return;
			}
			const target = rowFocusTarget(anchor, rows);
			anchor.placed = rowKey(rows[target.index]);
			grid.focusNow(target.index, target.col);
		});
	});

	/**
	 * The row a restore request from the message pipeline points at.
	 *
	 * A conversation is named by its thread, because a delete that leaves other
	 * messages of it in the folder keeps the row while changing which message
	 * represents it; the fallback is the neighbouring row, for when the thread
	 * goes with the message. A plain row request names a message, which is a
	 * conversation here whenever it is the one that represents it.
	 */
	function restoreRowIndex(restore: ListFocusRestore, rows: VisibleRow[]): number {
		const rowOf = (stableId: string) =>
			rows.findIndex((row) =>
				row.kind === 'conversation'
					? row.conversation.latest.stableId === stableId
					: row.message.stableId === stableId
			);
		// Every row went, so none of these is one the request could name.
		const ofNextPage = (fromPage: number) =>
			rowAfterEmptiedPage({ content: rows, page: shownPage() }, fromPage);
		if (restore.kind === 'emptied') return ofNextPage(restore.fromPage);
		if (restore.kind === 'row') return rowOf(restore.stableId);
		const own = rows.findIndex(
			(row) => row.kind === 'conversation' && row.conversation.threadId === restore.threadId
		);
		if (own >= 0) return own;
		return restore.fallbackStableId === null
			? ofNextPage(restore.fromPage)
			: rowOf(restore.fallbackStableId);
	}

	/**
	 * The row `placeBeforeReload` put focus on, and the restore it did it for.
	 * `anchor` is the row that goes, where the restore names that one alone.
	 */
	let placedEarly: {
		restore: ListFocusRestore;
		key: string;
		anchor?: RowFocusAnchor;
	} | null = null;

	/**
	 * Puts focus where the restore will want it without waiting for the reload.
	 *
	 * The open message closes at once and takes its toolbar with it, so until the
	 * reload landed focus was nowhere, and the layout parked it on the folder
	 * heading: a screen reader read that before the row. The row is taken from
	 * those still shown, passing over a conversation that goes with the message,
	 * and over the row of the message itself in an expanded thread: its neighbour
	 * is the one the list's own delete of that row goes to.
	 * When every row of the page goes there is none, and the restore waits.
	 *
	 * Not out of a dialog or a menu, which hands focus back as it closes.
	 */
	function placeBeforeReload(restore: ListFocusRestore, rows: VisibleRow[]): void {
		const { scope } = restore;
		if (!scope || placedEarly?.restore === restore || restore.kind === 'emptied') return;
		if (isAnotherListing(scope, shownListing()) || userHasMovedOn(scope, gridElement)) return;
		if (document.activeElement?.closest('[role="dialog"], [role="alertdialog"], [role="menu"]')) {
			return;
		}
		let index: number;
		let anchor: RowFocusAnchor | undefined;
		if (restore.kind === 'conversation') {
			index = rows.findIndex(
				(row) =>
					row.kind === 'conversation' &&
					row.conversation.threadId === restore.threadId &&
					row.conversation.folderMessageIds.some((id) => !isLeaving($conversationsState, id))
			);
			if (index < 0) {
				const { fallbackStableId } = restore;
				if (fallbackStableId === null) return;
				index = restoreRowIndex({ kind: 'row', stableId: fallbackStableId }, rows);
			}
		} else {
			index = restoreRowIndex(restore, rows);
			// Deleted beside another page of the list, which keeps its place. Not its
			// first row: that one moves to the page before when the message was there.
			if (index < 0) {
				const firstToStay = shownPage() > 0 ? 1 : 0;
				index = Math.min(Math.max(firstToStay, grid.row), rows.length - 1);
			} else if (isLeaving($conversationsState, rowMessage(rows[index]).stableId)) {
				anchor = focusAnchorFor(rows[index]);
				index = rowFocusTarget(anchor, rows).index;
			}
		}
		if (index < 0 || !grid.focusNow(index, readingAnchorCol(rows[index].kind))) return;
		placedEarly = { restore, key: rowKey(rows[index]), anchor };
	}

	/*
	 * The other restore, and the reason it is not `pendingRowFocus`: an action on
	 * the OPEN message goes through the flat pipeline (mail/mailbox.ts) even
	 * here, and with the reading pane off this list is not mounted while that
	 * happens — so the request travels in a store and is answered after the
	 * refetched page lands. Without it the reading cursor fell to `<body>` on
	 * every close of a message the grouped view had opened.
	 */
	$effect(() => {
		const restore = $listFocusRestore;
		if (!restore || !gridElement) return;
		if (!settledPage()) {
			const shown = visibleRows;
			if (shown.length > 0) untrack(() => placeBeforeReload(restore, shown));
			return;
		}
		const { scope } = restore;
		if (isAnotherListing(scope, shownListing())) {
			clearListFocusRestore();
			return;
		}
		const rows = visibleRows;
		if (rows.length === 0) return; // The empty-state effect below answers instead.
		// An expanded thread's members are still refetching; landing now would
		// put the cursor on a row that is about to move.
		if (memberCache.loadingCount > 0) return;
		const index = restoreRowIndex(restore, rows);
		if (index < 0) {
			// The message is on another page, or a sync has moved it on. Dropped
			// rather than kept, so it cannot answer itself on some later page; focus
			// that is nowhere goes to the row the grid is on, as in the flat list.
			const frame = requestAnimationFrame(() => {
				if (isFocusUnclaimed(scope, gridElement)) {
					const at = Math.min(grid.row, rows.length - 1);
					grid.moveTo(at, readingAnchorCol(rows[at].kind));
				}
				clearListFocusRestore();
			});
			return () => cancelAnimationFrame(frame);
		}
		const frame = requestAnimationFrame(() => {
			const placedKey = placedEarly?.restore === restore ? placedEarly.key : null;
			const isPlaced = (row: Element) => row.getAttribute('data-row-key') === placedKey;
			if (!userHasMovedOn(scope, gridElement, isPlaced)) {
				grid.moveTo(index, readingAnchorCol(rows[index].kind));
			}
			clearListFocusRestore();
		});
		return () => cancelAnimationFrame(frame);
	});

	/** The same, once the folder has no rows left at all. */
	$effect(() => {
		if (!$listFocusRestore || !emptyStateElement) return;
		const { scope } = $listFocusRestore;
		const target = emptyStateElement;
		const frame = requestAnimationFrame(() => {
			if (!isAnotherListing(scope, shownListing()) && !userHasMovedOn(scope, target))
				target.focus();
			clearListFocusRestore();
		});
		return () => cancelAnimationFrame(frame);
	});

	/** The last row went with the mutation — only the empty state is left. */
	$effect(() => {
		if (!pendingRowFocus || !emptyStateElement) return;
		const { scope } = pendingRowFocus;
		const target = emptyStateElement;
		const frame = requestAnimationFrame(() => {
			if (!isAnotherListing(scope, shownListing()) && !userHasMovedOn(scope, target))
				target.focus();
			pendingRowFocus = null;
		});
		return () => cancelAnimationFrame(frame);
	});

	async function runRowAction(
		row: VisibleRow,
		action: (memberIds: string[], ctx: ConversationBulkContext) => Promise<boolean>
	): Promise<void> {
		if (rowActionBusy || bulkAction || $conversationsState.status !== 'ready') return;
		// Deleted from the open message, and here only until the reload ends.
		if (isLeaving($conversationsState, rowMessage(row).stableId)) return;
		/*
		 * Nor before the previous action's list has settled. Until its expanded
		 * threads are fetched again they show the messages from before it, a
		 * deleted one included, with focus on it: a second Delete sent the same
		 * delete again and reported a failure (#1104). The key is dropped, as it
		 * was when the list went away for the reload.
		 */
		if (pendingRowFocus) return;
		rowActionBusy = true;
		bulkError = null;
		const anchor = focusAnchorFor(row);
		runningActionAnchor = anchor;
		try {
			/*
			 * A conversation row stands for every member in this folder — the set its
			 * badge counts and the bulk bar would act on — so the menu acts on that
			 * same set. A member row is one message. Cross-folder members get no menu
			 * at all (see the actions cell), so nothing here reaches outside the
			 * folder in view.
			 */
			const resolved =
				row.kind === 'conversation'
					? await resolveWholeConversation(row.conversation)
					: {
							memberIds: [row.message.stableId],
							unreadMemberIds: row.message.seen ? [] : [row.message.stableId],
							subject: row.message.subject
						};
			if (!resolved) {
				bulkError = $_('messages.grouping.bulkResolveFailed');
				return;
			}
			const { accountId, folderName } = $conversationsState.context;
			await action(resolved.memberIds, {
				accountId,
				folderName,
				folderRole: currentFolderRole,
				unreadMemberIds: resolved.unreadMemberIds,
				named: { subject: resolved.subject }
			});
			/*
			 * Only now: the action has awaited its own reload, so the rows the
			 * restore looks through are the post-mutation ones. Requested even when
			 * the action reported nothing done (a cancelled trash confirmation, a
			 * failed request) — the menu closed and took focus with it either way.
			 */
			pendingRowFocus = anchor;
		} catch (err) {
			bulkError = toErrorMessage(err);
			pendingRowFocus = anchor;
		} finally {
			runningActionAnchor = null;
			rowActionBusy = false;
		}
	}

	/**
	 * Reply, forward and the star act on a single message even on a conversation
	 * row: replying to "a thread" means replying to its newest message, and the
	 * star the row shows is the representative's. Read/move/delete take the whole
	 * row, matching what the row displays.
	 */
	function rowActions(row: VisibleRow): RowActions {
		const message = rowMessage(row);
		return {
			reply: (all) => void replyToMessage(message.stableId, all),
			forward: () => void forwardMessage(message.stableId),
			toggleFlag: () =>
				void runRowAction(row, (_ids, ctx) =>
					flagConversationMembers([message.stableId], !message.flagged, ctx)
				),
			toggleSeen: () =>
				void runRowAction(row, (ids, ctx) => markConversationMembersSeen(ids, !rowSeen(row), ctx)),
			print: () => void printRow(row),
			moveTo: (folderRef) =>
				void runRowAction(row, (ids, ctx) => moveConversationMembers(ids, folderRef, ctx)),
			remove: () => void runRowAction(row, (ids, ctx) => deleteConversationMembers(ids, ctx))
		};
	}

	/**
	 * Print from the row menu: the same set the row's read, move and delete
	 * take — every member in this folder for a conversation, the one message for
	 * a member row — in the order a ticked conversation prints. Not through
	 * runRowAction: nothing reloads, so the trigger the menu hands focus back to
	 * survives and there is no focus to restore.
	 */
	async function printRow(row: VisibleRow): Promise<void> {
		// Before resolving: that loads thread members, for a job that cannot start.
		if (refusePrintWhileBusy()) return;
		bulkError = null;
		if (row.kind === 'member') {
			await printMessages([row.message.stableId]);
			return;
		}
		const resolved = await resolveWholeConversation(row.conversation);
		if (!resolved) {
			bulkError = $_('messages.grouping.bulkResolveFailed');
			return;
		}
		await printMessages(printOrder(resolved.messages));
	}

	/**
	 * Delete on a row. It takes what the row menu's delete takes — the whole
	 * conversation in this folder, or the one member — through the same path, so
	 * the trash confirmation, the announcement and the focus afterwards are the
	 * menu's. Claimed from the open-message handler, which would delete the open
	 * message instead of the row in focus (#1093). A member from another folder
	 * has no menu, but deleting it reaches nothing beyond that one message, so it
	 * goes too, as archiveRow takes it — under its own folder's role rather than
	 * the view's, so the trash confirmation answers for the folder the message
	 * is in (the actions cell explains why that matters). Auto-repeat is dropped
	 * by the caller, as for Backspace.
	 */
	function deleteRow(row: VisibleRow): void {
		const folderName = row.kind === 'conversation' ? currentFolderName : row.message.folderName;
		void runRowAction(row, (ids, ctx) =>
			deleteConversationMembers(ids, {
				...ctx,
				folderName,
				folderRole: folderRoleByRef.get(folderName)
			})
		);
	}

	/**
	 * Backspace on a row, Outlook's archive. It takes what the row menu's move
	 * takes — the whole conversation in this folder, or the one member — and
	 * claims the key from the open-message handler, which would archive only the
	 * open message. A member from another folder has no menu, but archiving it
	 * reaches nothing outside that one message, so it goes too; its unread badge
	 * adjustment then belongs to its own folder, not the one in view. The usual
	 * such member is an archived reply, which archiveTargetFor refuses aloud.
	 * Auto-repeat is dropped by the caller, as in the flat list.
	 */
	function archiveRow(row: VisibleRow): void {
		const sourceFolder = row.kind === 'conversation' ? currentFolderName : row.message.folderName;
		const target = archiveTargetFor(sourceFolder);
		if (!target) return;
		void runRowAction(row, (ids, ctx) =>
			moveConversationMembers(ids, target, { ...ctx, folderName: sourceFolder })
		);
	}

	/**
	 * Ctrl+Q / Ctrl+U on a row: the set the row menu's read toggle takes — the
	 * whole conversation in this folder, or the one member — in the direction the
	 * key names rather than the opposite of what the row shows. A member from
	 * another folder has no menu, but marking it reaches nothing beyond that one
	 * message, so it is marked too, with the unread badge of its own folder
	 * adjusted, as archiveRow does.
	 */
	function markRowSeen(row: VisibleRow, seen: boolean): void {
		const folderName = row.kind === 'conversation' ? currentFolderName : row.message.folderName;
		void runRowAction(row, (ids, ctx) =>
			markConversationMembersSeen(ids, seen, { ...ctx, folderName })
		);
	}

	/** The message a row stands for — its own folder included, see openMessage. */
	function rowMessage(row: VisibleRow): MailSummaryResponse {
		return row.kind === 'conversation' ? row.conversation.latest : row.message;
	}

	/**
	 * The `{#each}` key. Not the stableId: the representative fills both its
	 * parent row and a child row of the expanded thread, so the id alone repeats
	 * and a keyed each with a duplicate key is a runtime error.
	 */
	function rowKey(row: VisibleRow): string {
		return row.kind === 'conversation'
			? conversationRowKey(row.conversation.latest.stableId)
			: `member:${row.threadId}:${row.message.stableId}`;
	}

	/** The key of the conversation row `stableId` represents. */
	function conversationRowKey(stableId: string): string {
		return `conversation:${stableId}`;
	}

	/** Deliberate open of the row — a conversation opens on its representative. */
	function openRow(row: VisibleRow): void {
		if (row.kind === 'conversation') void openConversation(row.conversation, { focusBody: true });
		else void openMessage(row.message.stableId, row.message.folderName, { focusBody: true });
	}

	function handleKeydown(event: KeyboardEvent, row: VisibleRow, rowIndex: number): void {
		if (event.key === 'Enter' || event.key === ' ') {
			// These cells hold a native control (checkbox, expand button, menu
			// trigger) — let the key reach it instead of opening the row, which would
			// otherwise toggle AND navigate on a single Enter.
			if (grid.col === COL_SELECT || grid.col === COL_EXPAND || grid.col === COL_ACTIONS) return;
			event.preventDefault();
			// A held key stops here: its repeats come to a row that has just got focus,
			// as from the Clear button above the list, and would open it.
			if (!event.repeat) openRow(row);
			return;
		}
		// Plain Delete and Backspace only, as in the flat list: a modified one falls
		// through to the navigation below, which has no use for it.
		const unmodified = !event.ctrlKey && !event.metaKey && !event.altKey && !event.shiftKey;
		if (event.key === 'Delete' && unmodified) {
			event.preventDefault();
			if (!event.repeat) deleteRow(row);
			return;
		}
		if (event.key === 'Backspace' && unmodified) {
			event.preventDefault();
			if (!event.repeat) archiveRow(row);
			return;
		}
		// Ctrl+Q / Ctrl+U, as in the flat list: claimed on the row, repeat dropped.
		const seen = readStateShortcut(event);
		if (seen !== null) {
			event.preventDefault();
			if (!event.repeat) markRowSeen(row, seen);
			return;
		}
		if ($conversationsState.status !== 'ready') return;

		// WAI-ARIA treegrid expand/collapse, on the subject cell and on the toggle
		// button's own cell. This is the sighted-keyboard path; a screen reader in
		// browse mode never delivers these keys, which is why the toggle also exists
		// as a real button.
		/*
		 * The anchor column differs by row kind (see readingAnchorCol), so the
		 * treegrid keys have to answer on whichever one the cursor actually lands
		 * on. A member's is the sender cell — that is where expanding a thread
		 * leaves the cursor, and ArrowLeft has to walk back up to the parent from
		 * exactly there or the contract breaks where the user is standing.
		 */
		if (
			grid.col === COL_SUBJECT ||
			grid.col === COL_EXPAND ||
			(row.kind === 'member' && grid.col === COL_SENDER)
		) {
			if (row.kind === 'conversation' && isExpandable(row.conversation)) {
				const id = row.conversation.threadId as string;
				if (event.key === 'ArrowRight' && !memberCache.isExpanded(id)) {
					event.preventDefault();
					void toggleExpand(row.conversation, 'parent');
					return;
				}
				if (event.key === 'ArrowLeft' && memberCache.isExpanded(id)) {
					event.preventDefault();
					void toggleExpand(row.conversation, 'parent');
					return;
				}
			}
			if (row.kind === 'member' && event.key === 'ArrowLeft') {
				event.preventDefault();
				focusParentRow(rowIndex);
				return;
			}
		}

		const step = grid.nextCell(event, rowIndex, visibleRows.length);
		if (!step) return;
		event.preventDefault();
		const vertical = step.row !== rowIndex && step.col === grid.col;
		const next = vertical
			? { row: step.row, col: verticalTargetCol(rowIndex, grid.col, step.row) }
			: step;
		// A row change moves the reading-pane selection with focus; a column-only
		// move just shifts the roving cell within the current row. Same rule as the
		// flat list: selection follows focus only while a reading pane is showing.
		if (next.row !== rowIndex && readingPaneCtx.pane !== 'off' && currentFolderRole !== 'DRAFTS') {
			selectAndFocus(next.row, next.col, visibleRows[next.row]);
		} else {
			grid.moveTo(next.row, next.col);
		}
	}

	// Same mouse model as the flat list: a click on the row opens it, the
	// checkbox alone selects, and the expand toggle and the row's link are real
	// controls that own their clicks. The reasoning is in grid/rowActivation.ts.
	function handleRowClick(event: MouseEvent, row: VisibleRow): void {
		if (isRowBackgroundClick(event)) openDeliberately(row);
	}

	/**
	 * The row's own link — the subject on a conversation row, the counterpart on
	 * a member row, whichever cell carries that row's identity. It is the one
	 * affordance a screen reader can activate in browse mode however it chooses
	 * to do it; handling the click here keeps the navigation client-side and
	 * records the body-focus intent, which a native follow of the href could not.
	 */
	function handleRowLinkClick(event: MouseEvent, row: VisibleRow): void {
		event.preventDefault();
		openDeliberately(row);
	}

	function openDeliberately(row: VisibleRow): void {
		// No refocus to retire: selectAndFocus queues none, so the body wins by
		// being the only thing asking for focus.
		openRow(row);
	}

	// The bulk actions render only once something is selected, so their arrival
	// is a screen-reader signal of its own.
	const announceBulkActions = createBulkAnnouncer(announceBulkActionsAvailable);
	$effect(() => {
		// Not again for a selection that only waits out a reload.
		announceBulkActions(hasSelection || selection.awaitsReload);
	});

	/*
	 * One focus move, not two: `openMessage` navigates with `reset: false`, so
	 * nothing takes focus off the cell and there is no reset to undo afterwards.
	 */
	function selectAndFocus(rowIndex: number, col: number, row: VisibleRow): void {
		grid.moveTo(rowIndex, col);
		const message = rowMessage(row);
		void openMessage(message.stableId, message.folderName);
	}

	/*
	 * Expansion state is per-view. A folder/page switch drops it entirely. A
	 * reload of the *same* view — sync_completed, a bulk action refetch — keeps
	 * the rows expanded but invalidates the cached members: the thread may have
	 * grown a message, so a stale list would no longer match the row's count
	 * badge. The still-expanded threads are refetched right away. Selection is
	 * per-view too and goes with the folder/page switch.
	 *
	 * The page is read from the store rather than from `pageConversations`: this
	 * is the effect that decides the cache is stale, so it has to compare against
	 * the very object the store just handed out, not a derived view of it.
	 */
	$effect(() => {
		if ($conversationsState.status !== 'ready') return;
		const ctx = $conversationsState.context;
		const page = $conversationsState.page;
		const transition = memberCache.syncToView(
			`${ctx.accountId}:${ctx.folderName}:${ctx.page}`,
			page
		);
		if (transition === 'switched') {
			viewsShown += 1;
			selection.clear();
			return;
		}
		if (transition !== 'reloaded') return;
		/*
		 * Individual ticks outlive the reload only for the threads refetched right
		 * away — the expanded ones. A collapsed thread's members are gone from the
		 * cache, so its ticks could no longer be shown anywhere (not even as a
		 * mixed parent), and a selection nothing on screen represents must not
		 * still act.
		 */
		selection.dropTicksOfCollapsed((threadId) => memberCache.isExpanded(threadId));
		const byThreadId = new Map(
			page.content
				.filter((conversation) => conversation.threadId != null)
				.map((conversation) => [conversation.threadId as string, conversation])
		);
		memberRefetch = memberCache.refreshExpanded((threadId) => {
			const conversation = byThreadId.get(threadId);
			return conversation != null && isExpandable(conversation);
		});
	});

	let memberRefetch = Promise.resolve();
	$effect(() =>
		registerMemberRows(async () => {
			let awaited: Promise<void>;
			do {
				awaited = memberRefetch;
				await awaited;
			} while (awaited !== memberRefetch);
		})
	);

	// Prune selection to still-visible conversations after a same-view reload
	// (e.g. sync_completed or a bulk action refetch), and once a representative
	// is deleted.
	$effect(() => {
		const dropped = selection.pruneToPage(
			pageConversations.map((conversation) => {
				const { latest, threadId } = conversation;
				const expanded = memberCache.isExpanded(threadId);
				const loaded = expanded ? memberCache.loaded(threadId) : undefined;
				return {
					...selectableConversation(conversation),
					leaving: isLeaving($conversationsState, latest.stableId),
					expandable: isExpandable(conversation),
					expanded,
					actionableIds: loaded && actionableIdsOf(conversation, loaded)
				};
			})
		);
		const lost: string[] = [];
		if (dropped.changed > 0) {
			lost.push($_('messages.grouping.selectionDropped', { values: { count: dropped.changed } }));
		}
		// A page that loads or failed shows no row, and rows a bulk action takes away
		// go because the user asked for it: neither is news.
		if (dropped.gone > 0 && $conversationsState.status === 'ready' && !untrack(() => bulkAction)) {
			lost.push($_('messages.grouping.selectionGone', { values: { count: dropped.gone } }));
		}
		if (lost.length > 0) announcePolite(lost.join(' '));
	});

	// A refetched thread may have lost a ticked message (moved, deleted, synced
	// away). Drop the tick once the fresh member list says so; while the cache is
	// empty the tick stands, and resolveSelection re-checks it against the thread
	// it loads then.
	$effect(() => {
		selection.dropTicksMissingFrom((threadId, stableId) => {
			if (isLeaving($conversationsState, stableId)) return false;
			const loaded = memberCache.loaded(threadId);
			if (!loaded) return undefined;
			return loaded.some((message) => message.stableId === stableId);
		});
	});

	$effect(() => {
		grid.clampRow(visibleRows.length);
	});

	let isGone = false;
	onDestroy(() => (isGone = true));

	async function navigateToPage(target: number): Promise<void> {
		if ($conversationsState.status !== 'ready') return;
		// Left meanwhile: another screen has no page of this folder to hear about.
		if (!(await turnToConversationsPage(target)) || isGone) return;
		const landed = get(conversationsState);
		if (landed.status !== 'ready') return;
		announcePolite(messagesPageInfo($_, landed.page));
		await tick();
		const open = visibleRows.findIndex(
			(row) => rowMessage(row).stableId === $selectedMessage?.stableId
		);
		grid.startPage(Math.max(0, open));
	}
</script>

<MailListState
	state={$conversationsState}
	bind:emptyRef={emptyStateElement}
	onRetry={() => void reloadCurrentConversationsPage()}
	onFilled={() => grid.focusNow(0, readingAnchorCol('conversation'))}
>
	{#snippet ready(pageData)}
		<div class="flex min-h-0 flex-1 flex-col bg-background">
			<MailBulkToolbar
				{allSelected}
				{someSelected}
				{hasSelection}
				summary={selectionSummary}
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
				The column widths live here, on the list, not on each row. They used to
				live on the row, and a track sized to one row's own content lines up
				with the row above it only by accident: the date column measured 1164px
				from the left for `14:32`, 1148px for a weekday name and 1118px for a
				full date, and an expanded parent — whose date cell is deliberately
				empty — collapsed to the padding, 80px away from the very children it
				heads. Rows are `subgrid`, so every one of them resolves against this
				one set of tracks and the columns line up by construction rather than by
				coincidence of string width. A floor on the row's own track was tried
				first and is not enough: it aligns only while every date fits under it,
				which is a property of the font. It held on Windows by 0.45px and lost
				on CI's Linux fonts, where the same date measures 108.5px against a
				104px floor.

				`content-start` because the implicit rows are `auto`: without it a short
				list stretches its rows to fill the viewport.
			-->
			<div
				bind:this={gridElement}
				role="treegrid"
				aria-label={$_('messages.grouping.listLabel')}
				aria-rowcount={visibleRows.length + 1}
				aria-colcount={7}
				class="grid flex-1 grid-cols-[2.5rem_1.75rem_auto_minmax(0,1fr)_auto_2.5rem] content-start overflow-y-auto bg-background"
			>
				<div role="row" aria-rowindex={1} class="sr-only">
					<span role="columnheader" aria-colindex={1}>{$_('messages.columnHeaderSelect')}</span>
					<span role="columnheader" aria-colindex={2}>
						{$_('messages.grouping.columnHeaderExpand')}
					</span>
					<span role="columnheader" aria-colindex={3}>{$_('messages.columnHeaderStatus')}</span>
					<span role="columnheader" aria-colindex={4}>{$_('messages.columnHeaderSubject')}</span>
					<span role="columnheader" aria-colindex={5}>
						{viewShowsRecipients
							? $_('messages.columnHeaderRecipient')
							: $_('messages.columnHeaderSender')}
					</span>
					<span role="columnheader" aria-colindex={6}>{$_('messages.columnHeaderDate')}</span>
					<span role="columnheader" aria-colindex={7}>{$_('messages.columnHeaderActions')}</span>
				</div>
				{#each visibleRows as row, rowIndex (rowKey(row))}
					{const message = $derived(
						row.kind === 'conversation' ? row.conversation.latest : row.message
					)}
					{const displaySubject = $derived(message.subject || $_('messages.noSubject'))}
					{const expandable = $derived(
						row.kind === 'conversation' && isExpandable(row.conversation)
					)}
					{const threadId = $derived(
						row.kind === 'conversation' ? row.conversation.threadId : row.threadId
					)}
					{const isOpen = $derived(memberCache.isExpanded(threadId))}
					{const isExpanding = $derived(threadId != null && expanding.has(threadId))}
					{const unread = $derived(
						row.kind === 'conversation' ? row.conversation.unreadCount > 0 : !row.message.seen
					)}
					<!--
						An expanded conversation row is a header, not a message. Sender and
						date describe the newest message, which is now listed underneath as
						a child row of its own — rendering them here says the same thing
						twice, and a screen reader reads the row cell by cell, so the second
						time costs speech on the way to the conversation it just opened.
						Collapsed rows keep both: there the row is all there is, and who
						wrote last and when is what the folder is triaged on. The cells
						themselves stay — they are grid columns, and dropping them would
						renumber the roving navigation — but they stay genuinely empty. An
						aria-label would spend the saving on announcing the emptiness, which
						is why the named empty cells further down are named only where a
						control was expected and is missing.
					-->
					{const conversationHeader = $derived(row.kind === 'conversation' && isOpen)}
					{const statusLabel = $derived(messageStatusLabel(message, $_))}
					{const leaving = $derived(isLeaving($conversationsState, message.stableId))}
					<!--
						A member row carries the clock as well: inside one thread the list
						format collapses a day's replies to a single string (a weekday name, a
						bare date), so several rows would read alike and nothing would tell
						them apart. Parent rows keep the compact list format the flat list
						uses.
					-->
					{const formattedDate = $derived(
						row.kind === 'conversation'
							? formatMessageListDate(message.receivedAt, $appLocale ?? 'cs')
							: formatThreadMemberDate(message.receivedAt, $appLocale ?? 'cs')
					)}
					<!--
						Resolved once per row: the counterpart below and the actions trigger
						further down both need it, and each call formats the timestamp through
						`Intl`. Conversation rows never read it, so the branch keeps the work
						off them entirely.
					-->
					{const identity = $derived(row.kind === 'conversation' ? null : memberIdentity(message))}
					<!--
						Columns come from the list (see the `subgrid` note above); only the two
						row tracks are the row's own. The second of them still needs a floor:
						an expanded parent empties its sender cell, and an empty cell would
						collapse that track from 32px to 14px and leave the conversation header
						the one row in the list shorter than every other. The number is the
						member rows' own — their line height plus the padding they already
						carry.
					-->
					<div
						role="row"
						tabindex="-1"
						data-row-index={rowIndex}
						data-row-key={rowKey(row)}
						data-stable-id={message.stableId}
						data-row-kind={row.kind}
						aria-level={row.kind === 'conversation' ? 1 : 2}
						aria-rowindex={rowIndex + 2}
						aria-expanded={expandable ? (isOpen ? 'true' : 'false') : undefined}
						aria-busy={isExpanding ? 'true' : undefined}
						aria-disabled={leaving ? 'true' : undefined}
						class={cn(
							'col-span-full grid cursor-pointer grid-cols-subgrid grid-rows-[auto_auto] border-b border-border/80 transition-colors hover:bg-muted/40 focus-within:relative focus-within:z-10',
							row.kind === 'member' && 'bg-muted/20',
							row.kind === 'conversation' &&
								conversationChecked(row.conversation) &&
								'bg-primary/10',
							unread && 'font-semibold'
						)}
						onclick={(e) => handleRowClick(e, row)}
						onkeydown={(e) => handleKeydown(e, row, rowIndex)}
					>
						{#if row.kind === 'conversation'}
							{const mixed = $derived(conversationMixed(row.conversation))}
							<!-- svelte-ignore a11y_click_events_have_key_events (the handler only keeps a click in this cell from reaching the row, which opens the message; the control inside the cell takes the keys) -->
							<div
								role="gridcell"
								aria-colindex={COL_SELECT + 1}
								tabindex="-1"
								class="row-span-2 flex items-start justify-center py-3"
								onclick={(e) => e.stopPropagation()}
							>
								<!-- 24px pointer target around the 16px box, see MessageList. -->
								<label class="flex size-6 cursor-pointer items-center justify-center">
									<input
										type="checkbox"
										{...grid.cell(rowIndex, COL_SELECT)}
										class={nativeControlClass}
										checked={conversationChecked(row.conversation)}
										{@attach (node: HTMLInputElement) => {
											// Part of the thread ticked: the native tri-state, read as
											// "mixed" (no `aria-checked`, see MailBulkToolbar).
											node.indeterminate = mixed;
										}}
										aria-label={selectionLabel(row.conversation)}
										onclick={(event) => {
											if (leaving) event.preventDefault();
										}}
										onchange={(event) =>
											toggleConversation(
												row.conversation,
												(event.currentTarget as HTMLInputElement).checked
											)}
									/>
								</label>
							</div>
						{:else if isRowActionableHere(row)}
							{const parentConversation = $derived(conversationByThread.get(row.threadId)!)}
							<!-- svelte-ignore a11y_click_events_have_key_events (the handler only keeps a click in this cell from reaching the row, which opens the message; the control inside the cell takes the keys) -->
							<div
								role="gridcell"
								aria-colindex={COL_SELECT + 1}
								tabindex="-1"
								class="row-span-2 flex items-start justify-center py-3"
								onclick={(e) => e.stopPropagation()}
							>
								<label class="flex size-6 cursor-pointer items-center justify-center">
									<input
										type="checkbox"
										{...grid.cell(rowIndex, COL_SELECT)}
										class={nativeControlClass}
										checked={conversationChecked(parentConversation) ||
											selection.isMemberTicked(row.message.stableId)}
										aria-label={memberSelectionLabel(memberIdentity(row.message))}
										onclick={(event) => {
											if (leaving) event.preventDefault();
										}}
										onchange={(event) =>
											toggleMember(
												parentConversation,
												row.message,
												(event.currentTarget as HTMLInputElement).checked
											)}
									/>
								</label>
							</div>
						{:else}
							<!--
								A member living in another folder (an archived reply inside an
								inbox thread). Bulk actions here are folder-scoped by design, so
								there is nothing to tick — and an unnamed empty cell would read to
								a screen reader as a checkbox that went missing.
							-->
							<div
								role="gridcell"
								aria-colindex={COL_SELECT + 1}
								{...grid.cell(rowIndex, COL_SELECT)}
								aria-label={$_('messages.grouping.memberNotSelectable', {
									values: { folder: folderLabelByRef($folders, row.message.folderName, $_) }
								})}
								class={cn('row-span-2 rounded-sm', focusRingInset)}
							></div>
						{/if}
						{#if row.kind === 'conversation' && expandable}
							<!-- svelte-ignore a11y_click_events_have_key_events (the handler only keeps a click in this cell from reaching the row, which opens the message; the control inside the cell takes the keys) -->
							<div
								role="gridcell"
								aria-colindex={COL_EXPAND + 1}
								tabindex="-1"
								class="col-start-2 row-span-2 flex items-start justify-center pt-3"
								onclick={(e) => e.stopPropagation()}
							>
								<!-- 24px, the WCAG 2.5.8 minimum, so the target meets it by size. -->
								<button
									type="button"
									{...grid.cell(rowIndex, COL_EXPAND)}
									data-expand-toggle
									aria-expanded={isOpen}
									aria-label={isExpanding
										? $_('messages.grouping.loading')
										: isOpen
											? $_('messages.grouping.collapseNamed', {
													values: { subject: displaySubject }
												})
											: $_('messages.grouping.expandNamed', {
													values: { subject: displaySubject }
												})}
									onclick={() => void toggleExpand(row.conversation, 'firstMember')}
									class={cn(
										'flex size-6 items-center justify-center rounded-sm text-muted-foreground hover:bg-muted',
										focusRingInset
									)}
								>
									<Icon
										name="chevron-right"
										size={14}
										class={cn('transition-transform', isOpen && 'rotate-90')}
									/>
								</button>
							</div>
						{:else}
							<div
								role="gridcell"
								aria-colindex={COL_EXPAND + 1}
								{...grid.cell(rowIndex, COL_EXPAND)}
								class={cn('col-start-2 row-span-2 rounded-sm', focusRingInset)}
							></div>
						{/if}
						<div
							role="gridcell"
							aria-colindex={COL_STATUS + 1}
							{...grid.cell(rowIndex, COL_STATUS)}
							aria-label={statusLabel}
							class={cn(
								'col-start-3 row-span-2 flex items-center gap-1 rounded-sm px-2 text-caption text-muted-foreground',
								focusRingInset
							)}
						>
							<MessageFlags {message} />
						</div>

						<!--
							The subject track, and the two things that make a member row differ
							from a conversation row.

							**Only a conversation renders the subject.** It belongs to the thread,
							so a member repeating it said the one string in every child cell and
							again inside the name of every child's actions menu — eight times
							across four rows for a three-mail thread, six of them on members.
							Reading a thread top to bottom should say who wrote; the parent
							already said what it is about.

							The cell stays, empty, for the reason the expanded parent's sender and
							date cells do: it is a grid column, and `focusGridCell` resolves a
							roving move by `[data-cell-target][data-col]` inside the target row, so
							a row missing one would swallow an ArrowDown from the column above it.
							Silent, without an `aria-label` — naming it would spend the saving on
							announcing the emptiness. It spans both row tracks so that the focus
							ring has the row's height to draw around: sized to its own (empty)
							content it collapsed to an 8px sliver, measured, and `pointer-events-none`
							keeps the layer off the counterpart link it now sits over.

							**The indent lives on the cells, not the row.** It used to be `pl-5` on
							the row, which worked only while each row was its own grid; under
							`subgrid` a padding there shifts every one of the row's columns,
							actions included, and pushes the last one past the list's right edge.
							`pr-2` with an explicit `pl-*` rather than `px-2` and an override, so
							neither value depends on which utility Tailwind emits last.
						-->
						<div
							role="gridcell"
							aria-colindex={COL_SUBJECT + 1}
							{...grid.cell(rowIndex, COL_SUBJECT)}
							class={cn(
								'col-start-4 min-w-0 rounded-sm pr-2',
								row.kind === 'conversation'
									? 'row-start-1 pt-3 pl-2'
									: 'pointer-events-none row-span-2 row-start-1 pl-7',
								focusRingInset
							)}
						>
							{#if row.kind === 'conversation'}
								<!--
									A real link, like the flat list: browse mode never delivers Enter
									to the treegrid, and a link is the one thing every screen reader
									activates there.

									The roving tabindex sits on the CELL, not on this link, and the
									difference is audible. This is the only cell in the row holding
									both text and a focusable element carrying that same text, so with
									focus on the link a reader announced the cell it had entered and
									then the link inside it, and every arrow key read the subject
									twice. The flat list carried the identical fault until its subject
									cell took focus; heard here in grouped mode with NVDA before it
									was changed, not inferred from the flat list.

									Earlier revisions put the tabindex on the link on the grounds that
									browse mode could otherwise not activate it. Listening disproved
									that in the treegrid too, not only in the flat list: with
									`tabindex="-1"` the anchor keeps its href and its link role, the
									virtual cursor still finds it, and Enter still opens the message.
									Both halves were heard here — the doubling before the change, the
									activation and the single announcement after it.
								-->
								<a
									href={rowHref(message.stableId, message.folderName)}
									tabindex="-1"
									onclick={(event) => handleRowLinkClick(event, row)}
									class={cn(
										'flex items-center gap-2 text-sm no-underline hover:underline',
										unread ? 'text-foreground' : 'text-muted-foreground'
									)}
								>
									{#if unread}
										<span class="sr-only whitespace-pre">
											{`${$_('messages.unreadIndicatorLabel')}. `}
										</span>
									{/if}
									<span class="truncate">{displaySubject}</span>
									{#if displayedCount(row.conversation) > 1}
										<span class={badgeVariants({ kind: 'count' })} aria-hidden="true">
											{displayedCount(row.conversation)}
										</span>
										<span class="sr-only whitespace-pre">
											{` ${conversationLabel(row.conversation)}.`}
										</span>
									{/if}
								</a>
							{/if}
						</div>
						<div
							role="gridcell"
							aria-colindex={COL_SENDER + 1}
							{...grid.cell(rowIndex, COL_SENDER)}
							class={cn(
								'col-start-4 row-start-2 min-h-8 truncate rounded-sm pr-2 pb-3 text-sm',
								row.kind === 'conversation' ? 'pl-2' : 'pl-7',
								unread ? 'text-foreground' : 'text-muted-foreground',
								focusRingInset
							)}
						>
							{#if row.kind === 'conversation'}
								{#if !conversationHeader}
									{showRecipientsFor(message) ? (message.recipientsTo ?? '') : message.sender}
								{/if}
							{:else}
								<!--
									A member's own label, and the row's link. It sits in the sender
									cell rather than where a conversation puts its subject, so the
									column headers keep telling the truth: moving across the row
									announces the sender header over a person's name, rather than
									the subject header over one. Reading the thread downwards then
									goes subject, then the people — which is how a conversation
									reads.

									The roving tabindex sits on the CELL, not on this link — the
									same structure the subject column above holds, and for the same
									reason: `readingAnchorCol` sends a member's cursor to this
									column, so this is the one cell a member row is read through,
									and it is the only cell in that row holding both text and a
									focusable element carrying that same text. The two subject
									columns were fixed twice before this one was noticed.

									Unlike those two, the doubling was NOT heard here — the flat
									list and the conversation header both were, and this is the
									third instance of a structure whose fix they settled. What is
									covered by a test is the structure and the activation; what a
									listening session still owes is the announcement itself.
								-->
								<a
									href={rowHref(message.stableId, message.folderName)}
									tabindex="-1"
									onclick={(event) => handleRowLinkClick(event, row)}
									class="flex items-center gap-2 no-underline hover:underline"
								>
									{#if unread}
										<span class="sr-only whitespace-pre">
											{`${$_('messages.unreadIndicatorLabel')}. `}
										</span>
									{/if}
									<span class="truncate">{identity?.values.counterpart}</span>
									<!--
										When it arrived, for a screen reader only: the date column shows
										it, but this is the cell a member is read through, and a thread
										from one sender read the same name on every row. After Delete on
										one, the next took its row number, so nothing said that focus had
										moved. Heard with NVDA in the listen of #1111 (#1106).
									-->
									<span class="sr-only">, {identity?.values.date}</span>
									{#if row.message.folderName !== currentFolderName}
										{const memberFolderName = $derived(
											folderLabelByRef($folders, row.message.folderName, $_)
										)}
										<!-- Cross-folder member (e.g. an archived reply inside the inbox
									     conversation): tag it with its home folder so the row is
									     unambiguous both visually and for a screen reader. -->
										<span class={badgeVariants({ tone: 'muted' })} aria-hidden="true">
											{memberFolderName}
										</span>
										<span class="sr-only whitespace-pre">
											{` ${$_('messages.grouping.memberFolder', {
												values: { folder: memberFolderName }
											})}.`}
										</span>
									{/if}
								</a>
							{/if}
						</div>
						<div
							role="gridcell"
							aria-colindex={COL_DATE + 1}
							{...grid.cell(rowIndex, COL_DATE)}
							class={cn(
								'col-start-5 row-span-2 flex items-center rounded-sm px-3 text-caption text-muted-foreground',
								focusRingInset
							)}
						>
							{#if !conversationHeader}
								<time datetime={message.receivedAt}>{formattedDate}</time>
							{/if}
						</div>
						{#if row.kind === 'member' && !isRowActionableHere(row)}
							<!--
								A member living in another folder, same case as its empty selection
								cell: every action here is folder-scoped, and a delete that read the
								*view's* folder role would skip the permanent-delete prompt for a
								member already in the trash. Name the cell instead of leaving a
								silent gap where a screen reader expects the actions column. This
								branch comes first so the member narrowing survives into it.
							-->
							<div
								role="gridcell"
								aria-colindex={COL_ACTIONS + 1}
								{...grid.cell(rowIndex, COL_ACTIONS)}
								aria-label={$_('messages.rowActions.memberNotActionable', {
									values: { folder: folderLabelByRef($folders, row.message.folderName, $_) }
								})}
								class={cn('col-start-6 row-span-2 rounded-sm', focusRingInset)}
							></div>
						{:else}
							<!-- svelte-ignore a11y_click_events_have_key_events (the handler only keeps a click in this cell from reaching the row, which opens the message; the control inside the cell takes the keys) -->
							<div
								role="gridcell"
								aria-colindex={COL_ACTIONS + 1}
								tabindex="-1"
								class="col-start-6 row-span-2 flex items-center justify-center pr-2"
								onclick={(e) => e.stopPropagation()}
							>
								<MessageRowActionsMenu
									{message}
									cell={grid.cell(rowIndex, COL_ACTIONS)}
									currentFolderRef={currentFolderName}
									actions={rowActions(row)}
									{leaving}
									seen={rowSeen(row)}
									triggerLabel={row.kind === 'conversation'
										? isThread(row.conversation)
											? $_('messages.rowActions.conversationTrigger', {
													values: { subject: displaySubject }
												})
											: undefined
										: memberActionsLabel(identity!)}
								/>
							</div>
						{/if}
					</div>
				{/each}
			</div>
		</div>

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

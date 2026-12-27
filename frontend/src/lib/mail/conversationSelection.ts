/**
 * The conversation grid's two-level selection: whole conversations and the
 * individually ticked messages of a thread, mutually exclusive per conversation.
 *
 * Whole conversations are held by representative stableId — resolved to the
 * folder's members only when an action runs, so a collapsed thread can be
 * selected without fetching it. Ticked messages are held as stableId -> thread
 * id: the tick lives on the message, but resolving it later must not depend on
 * the member cache still being warm, and the thread id is what re-fetches it.
 *
 * Ticking a parent collapses its member entries into the conversation-level
 * selection; unticking one message of a selected conversation expands that
 * selection into per-message entries, so the rest of the thread stays selected
 * and the parent can announce `mixed`. A conversation is never in both.
 *
 * Kept out of ConversationList.svelte because that is a state machine, not
 * markup: the invariant above and the collapse/expand transitions below are
 * exactly what a unit test can pin down and an e2e run can only sample by
 * clicking. Nothing here knows about messages, folders or stores — the caller
 * decides which messages of a thread this view may act on and passes their ids.
 */
import { SvelteMap, SvelteSet } from 'svelte/reactivity';

export interface ToggleMemberOptions {
	/** Representative stableId — what a whole-conversation tick is stored under. */
	repId: string;
	threadId: string;
	/**
	 * The thread's messages this view can act on, in the order the caller wants
	 * them ticked: the representative among them, unless it is being deleted. This is what "the whole conversation is
	 * ticked" is measured against, so it must be the same folder-scoped set the
	 * action will later resolve to.
	 */
	actionableIds: readonly string[];
	/** The message being ticked or unticked. */
	memberId: string;
	isSelected: boolean;
}

/** A conversation as the page on screen shows it; what `pruneToPage` goes by. */
export interface ShownConversation {
	repId: string;
	threadId: string | null;
	/** When the representative arrived. */
	latestAt: number;
	/** How many messages the row says the conversation has. */
	messageCount: number;
	/** The representative is deleted, and its row stays only until the reload lands. */
	leaving: boolean;
	/** The row stands for more than one message. */
	expandable: boolean;
	/** The thread is open, also while its messages are being fetched again. */
	expanded: boolean;
	/**
	 * The messages of an expanded thread this view can act on, as
	 * `toggleMember` takes them; undefined while they are not loaded.
	 */
	actionableIds: readonly string[] | undefined;
}

export interface ConversationSelection {
	/** How many whole conversations are selected. */
	readonly conversationCount: number;
	/** How many individual messages are ticked. */
	readonly memberCount: number;
	readonly isEmpty: boolean;
	/** A selected conversation waits for the reload to say which message represents it now. */
	readonly awaitsReload: boolean;
	isConversationSelected(repId: string): boolean;
	isMemberTicked(stableId: string): boolean;
	/** The stableIds of one conversation's individually ticked messages. */
	pickedMembersOf(threadId: string | null): string[];
	/** Some but not all of the conversation's messages are ticked. */
	isMixed(repId: string, threadId: string | null): boolean;
	toggleConversation(repId: string, threadId: string | null, isSelected: boolean): void;
	toggleMember(options: ToggleMemberOptions): void;
	/** Select-all over the page: whole conversations, no leftover ticks. */
	selectAll(repIds: readonly string[]): void;
	clear(): void;
	/**
	 * Drops what the page in view no longer shows, after a same-view reload
	 * (sync_completed, a bulk action refetch). A selection nothing on screen
	 * represents must not still act.
	 *
	 * A conversation whose representative was deleted stays selected with the
	 * messages it has left: as their ticks where they are on screen, else once
	 * the reload says which message represents it now. Not when that one is
	 * newer, or when the row counts as many messages as before: one came
	 * meanwhile, and an action must not take a message the user has not seen. A
	 * representative moved to another folder can leave the count as it was too,
	 * and the selection then goes as well: the two cannot be told apart here.
	 * The count spans folders, so one moved in from a folder it already counts
	 * is not noticed.
	 *
	 * A selected conversation that is expanded keeps to the messages it showed: when
	 * another one comes, or represents it now, they become ticks. Ticks that turn
	 * out to cover the whole conversation become the selection of it.
	 */
	pruneToPage(shown: readonly ShownConversation[]): void;
	/**
	 * Drops the ticks of threads that are not expanded. Their members are gone
	 * from the cache, so the ticks could no longer be shown anywhere — not even
	 * as a mixed parent.
	 */
	dropTicksOfCollapsed(isExpanded: (threadId: string) => boolean): void;
	/**
	 * Drops a tick the freshly loaded thread no longer holds (the message was
	 * moved, deleted or synced away). `holdsMember` answers `undefined` for a
	 * thread whose members are not loaded: there the tick stands, and the caller
	 * re-checks it against the thread it loads when the action runs.
	 */
	dropTicksMissingFrom(
		holdsMember: (threadId: string, stableId: string) => boolean | undefined
	): void;
}

export function createConversationSelection(): ConversationSelection {
	const wholeConversations = new SvelteSet<string>();
	const tickedMembers = new SvelteMap<string, string>();
	// Thread id -> the row of a selected conversation whose representative was deleted.
	const awaitingReload = new SvelteMap<string, ShownConversation>();
	// Thread id -> the messages an expanded thread last showed, kept while they
	// are fetched again. A plain Map: nothing renders from it.
	const lastShownIds = new Map<string, readonly string[]>();

	function pickedMembersOf(threadId: string | null): string[] {
		if (threadId == null) return [];
		const picked: string[] = [];
		for (const [stableId, id] of tickedMembers) {
			if (id === threadId) picked.push(stableId);
		}
		return picked;
	}

	function hasPickedMembers(threadId: string | null): boolean {
		if (threadId == null) return false;
		for (const id of tickedMembers.values()) {
			if (id === threadId) return true;
		}
		return false;
	}

	/**
	 * Ticking the last missing message collapses the ticks back into the
	 * conversation-level selection, which is the state a collapsed row can still
	 * represent. A thread with one message to act on has no whole-conversation
	 * form to collapse into — its single tick is the conversation. Nor has one
	 * whose representative is not actionable, as while its delete waits for the
	 * reload: the selection would hang on that id and go with it.
	 */
	function collapseComplete(repId: string, actionableIds: readonly string[]): void {
		if (!actionableIds.includes(repId) || !actionableIds.every((id) => tickedMembers.has(id))) {
			return;
		}
		for (const stableId of actionableIds) tickedMembers.delete(stableId);
		wholeConversations.add(repId);
	}

	/** Takes a selected conversation off a representative that is being deleted. */
	function releaseLeaving(conversation: ShownConversation): void {
		const { repId, threadId, expandable } = conversation;
		wholeConversations.delete(repId);
		if (threadId == null || !expandable) return;
		const left = lastShownIds.get(threadId)?.filter((stableId) => stableId !== repId);
		if (!left) {
			awaitingReload.set(threadId, conversation);
			return;
		}
		for (const stableId of left) tickedMembers.set(stableId, threadId);
	}

	/** Ticks need rows to show them, so a collapsed thread has no messages to keep. */
	function forgetCollapsed(byThreadId: ReadonlyMap<string | null, ShownConversation>): void {
		for (const threadId of [...lastShownIds.keys()]) {
			if (!byThreadId.get(threadId)?.expanded) lastShownIds.delete(threadId);
		}
	}

	/**
	 * Rewrites a selected conversation as ticks of the messages it showed, when
	 * the open thread now holds another one or is represented by another one.
	 */
	function keepToShownIds(byRepId: ReadonlyMap<string, ShownConversation>): void {
		for (const [threadId, stableIds] of lastShownIds) {
			const repId = stableIds.find((stableId) => wholeConversations.has(stableId));
			if (repId === undefined) continue;
			const conversation = byRepId.get(repId);
			const isSame =
				conversation?.actionableIds?.every((stableId) => stableIds.includes(stableId)) ?? true;
			if (conversation && isSame) continue;
			wholeConversations.delete(repId);
			for (const stableId of stableIds) tickedMembers.set(stableId, threadId);
		}
	}

	return {
		get conversationCount() {
			return wholeConversations.size;
		},
		get memberCount() {
			return tickedMembers.size;
		},
		get isEmpty() {
			return wholeConversations.size === 0 && tickedMembers.size === 0;
		},
		get awaitsReload() {
			return awaitingReload.size > 0;
		},
		isConversationSelected: (repId) => wholeConversations.has(repId),
		isMemberTicked: (stableId) => tickedMembers.has(stableId),
		pickedMembersOf,
		isMixed(repId, threadId) {
			if (wholeConversations.has(repId)) return false;
			return hasPickedMembers(threadId);
		},
		toggleConversation(repId, threadId, isSelected) {
			if (threadId != null) awaitingReload.delete(threadId);
			for (const stableId of pickedMembersOf(threadId)) tickedMembers.delete(stableId);
			if (isSelected) wholeConversations.add(repId);
			else wholeConversations.delete(repId);
		},
		toggleMember({ repId, threadId, actionableIds, memberId, isSelected }) {
			awaitingReload.delete(threadId);
			// Unticking a message of a conversation selected as a whole rewrites that
			// selection as explicit per-message ticks first, so the rest of the thread
			// survives.
			if (wholeConversations.has(repId)) {
				wholeConversations.delete(repId);
				for (const stableId of actionableIds) tickedMembers.set(stableId, threadId);
			}
			if (isSelected) tickedMembers.set(memberId, threadId);
			else tickedMembers.delete(memberId);
			if (actionableIds.length > 1) collapseComplete(repId, actionableIds);
		},
		selectAll(repIds) {
			tickedMembers.clear();
			awaitingReload.clear();
			for (const repId of repIds) wholeConversations.add(repId);
		},
		clear() {
			wholeConversations.clear();
			tickedMembers.clear();
			awaitingReload.clear();
		},
		pruneToPage(shown) {
			const byRepId = new Map(shown.map((conversation) => [conversation.repId, conversation]));
			const byThreadId = new Map(
				shown.map((conversation) => [conversation.threadId, conversation])
			);
			forgetCollapsed(byThreadId);
			keepToShownIds(byRepId);
			for (const { threadId, actionableIds } of shown) {
				if (threadId != null && actionableIds) lastShownIds.set(threadId, actionableIds);
			}
			for (const repId of [...wholeConversations]) {
				const conversation = byRepId.get(repId);
				if (!conversation) wholeConversations.delete(repId);
				else if (conversation.leaving) releaseLeaving(conversation);
			}
			for (const [threadId, before] of [...awaitingReload]) {
				const now = byThreadId.get(threadId);
				if (now?.leaving) continue;
				awaitingReload.delete(threadId);
				if (now && now.latestAt <= before.latestAt && now.messageCount < before.messageCount) {
					wholeConversations.add(now.repId);
				}
			}
			for (const [stableId, threadId] of [...tickedMembers]) {
				if (!byThreadId.has(threadId)) tickedMembers.delete(stableId);
			}
			for (const { repId, threadId, leaving, expandable, actionableIds } of shown) {
				if (leaving || !hasPickedMembers(threadId)) continue;
				if (!expandable) {
					// One message is left. The ticks of the others went with them, and
					// a tick beside the selected conversation would count it twice.
					const isTicked = tickedMembers.has(repId) || wholeConversations.has(repId);
					for (const stableId of pickedMembersOf(threadId)) tickedMembers.delete(stableId);
					if (isTicked) wholeConversations.add(repId);
				} else if (actionableIds && actionableIds.length > 1)
					collapseComplete(repId, actionableIds);
			}
		},
		dropTicksOfCollapsed(isExpanded) {
			for (const [stableId, threadId] of tickedMembers) {
				if (!isExpanded(threadId)) tickedMembers.delete(stableId);
			}
		},
		dropTicksMissingFrom(holdsMember) {
			for (const [stableId, threadId] of tickedMembers) {
				if (holdsMember(threadId, stableId) === false) tickedMembers.delete(stableId);
			}
		}
	};
}

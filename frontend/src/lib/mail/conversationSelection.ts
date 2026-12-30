/**
 * The conversation grid's two-level selection: whole conversations and the
 * individually ticked messages of a thread, mutually exclusive per conversation.
 *
 * Whole conversations are held by representative stableId, each with the ids of
 * the messages its row stood for — resolved to the folder's members only when an
 * action runs, so a collapsed thread can be selected without fetching it, and
 * never to a message that came after it was selected. Ticked messages are held
 * as stableId -> thread id: the tick lives on the message, but resolving it later
 * must not depend on the member cache still being warm, and the thread id is what
 * re-fetches it.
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
import { SvelteMap } from 'svelte/reactivity';

/** A conversation as the view offers it for selection. */
export interface SelectableConversation {
	/** Representative stableId — what a whole-conversation tick is stored under. */
	repId: string;
	threadId: string | null;
	/**
	 * Every message of the folder in view the row stands for right now: those the
	 * listing named, and those of the thread where it is loaded. Selecting the
	 * conversation selects these and none that come later.
	 */
	messageIds: readonly string[];
}

export interface ToggleMemberOptions extends SelectableConversation {
	threadId: string;
	/**
	 * The thread's messages this view can act on, in the order the caller wants
	 * them ticked: the representative among them, unless it is being deleted. This
	 * is what "the whole conversation is ticked" is measured against, so it must be
	 * the same folder-scoped set the action will later resolve to.
	 */
	actionableIds: readonly string[];
	/** The message being ticked or unticked. */
	memberId: string;
	isSelected: boolean;
}

/** A conversation as the page on screen shows it; what `pruneToPage` goes by. */
export interface ShownConversation extends SelectableConversation {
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

/** The conversations a reload took the selection from. */
export interface DroppedSelections {
	/** The row stays, and its messages are not those that were selected. */
	changed: number;
	/** The page has no row of it any more, and nobody has asked for that here. */
	gone: number;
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
	/**
	 * The messages of the conversation an action on the selection takes: those a
	 * selected conversation is held to, else the ticked ones.
	 */
	selectedMessagesOf(repId: string, threadId: string | null): readonly string[];
	/** The stableIds of one conversation's individually ticked messages. */
	pickedMembersOf(threadId: string | null): string[];
	/** Some but not all of the conversation's messages are ticked. */
	isMixed(repId: string, threadId: string | null): boolean;
	toggleConversation(conversation: SelectableConversation, isSelected: boolean): void;
	toggleMember(options: ToggleMemberOptions): void;
	/** Select-all over the page: whole conversations, no leftover ticks. */
	selectAll(conversations: readonly SelectableConversation[]): void;
	clear(): void;
	/** Every message the selection holds now, for `release` once an action has taken them. */
	heldMessages(): ReadonlySet<string>;
	/**
	 * Takes the messages of a finished action out of the selection and leaves what
	 * the user ticked while it ran. A conversation selected meanwhile with other
	 * messages beside the taken ones keeps those as ticks.
	 */
	release(taken: ReadonlySet<string>): void;
	/**
	 * Drops what the page in view no longer shows, after a same-view reload
	 * (sync_completed, a bulk action refetch). A selection nothing on screen
	 * represents must not still act.
	 *
	 * A selected conversation is held to the messages it had when it was selected.
	 * While the row has no other, it stays selected, whichever message represents
	 * it now. Once another one comes, by whatever way and whatever its date, an
	 * action must not take it with the ones the user saw: the messages become
	 * ticks where the thread is open to show them, else the selection goes.
	 *
	 * A conversation whose representative is being deleted has no id to be
	 * selected under until the reload names the next one: its other messages are
	 * ticked meanwhile where the thread is open, else the selection waits
	 * (`awaitsReload`). Ticks that turn out to cover the whole conversation become
	 * the selection of it.
	 *
	 * Answers how many conversations lost their selection, with nothing ticked
	 * instead. The caller says so, since only the bar with the actions is gone.
	 */
	pruneToPage(shown: readonly ShownConversation[]): DroppedSelections;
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

/** What a selected conversation is held to. */
interface HeldConversation {
	threadId: string | null;
	/** The messages it had when it was selected. */
	messageIds: ReadonlySet<string>;
}

/** The messages an action could take from the row now: the thread is newer than the listing. */
function messagesNow({ actionableIds, messageIds }: ShownConversation): readonly string[] {
	return actionableIds ?? messageIds;
}

export function createConversationSelection(): ConversationSelection {
	// By representative id.
	const wholeConversations = new SvelteMap<string, HeldConversation>();
	const tickedMembers = new SvelteMap<string, string>();
	// Thread id -> the messages left of a selected conversation whose
	// representative is being deleted.
	const awaitingReload = new SvelteMap<string, ReadonlySet<string>>();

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
	function collapseComplete(
		{ repId, threadId, messageIds }: SelectableConversation,
		actionableIds: readonly string[]
	): void {
		if (!actionableIds.includes(repId) || !actionableIds.every((id) => tickedMembers.has(id))) {
			return;
		}
		for (const stableId of actionableIds) tickedMembers.delete(stableId);
		select({ repId, threadId, messageIds: [...messageIds, ...actionableIds] });
	}

	function select({ repId, threadId, messageIds }: SelectableConversation): void {
		wholeConversations.set(repId, { threadId, messageIds: new Set(messageIds) });
	}

	/** Ticks those of the conversation's messages that the selection held. */
	function tickHeld(conversation: ShownConversation, held: ReadonlySet<string>): void {
		const { threadId, expanded } = conversation;
		// Only an open thread can show the ticks.
		if (threadId == null || !expanded) return;
		for (const stableId of messagesNow(conversation)) {
			if (held.has(stableId)) tickedMembers.set(stableId, threadId);
		}
	}

	/** Takes a selected conversation off a representative that is being deleted. */
	function releaseLeaving(conversation: ShownConversation, held: ReadonlySet<string>): void {
		const { repId, threadId, expandable, expanded } = conversation;
		wholeConversations.delete(repId);
		if (threadId == null || !expandable) return;
		if (expanded) tickHeld(conversation, held);
		else awaitingReload.set(threadId, new Set([...held].filter((id) => id !== repId)));
	}

	/**
	 * Selects the conversation for the messages in `held`, under whichever one
	 * represents it now. When it has another message by now, only those are
	 * ticked, or nothing while the thread is closed. Answers whether any of the
	 * selection is left.
	 */
	function holdTo(conversation: ShownConversation, held: ReadonlySet<string>): boolean {
		const { repId, threadId } = conversation;
		if (messagesNow(conversation).every((stableId) => held.has(stableId))) {
			wholeConversations.set(repId, { threadId, messageIds: held });
			return true;
		}
		tickHeld(conversation, held);
		return hasPickedMembers(threadId);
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
		selectedMessagesOf(repId, threadId) {
			const held = wholeConversations.get(repId);
			return held ? [...held.messageIds] : pickedMembersOf(threadId);
		},
		pickedMembersOf,
		isMixed(repId, threadId) {
			if (wholeConversations.has(repId)) return false;
			return hasPickedMembers(threadId);
		},
		toggleConversation({ repId, threadId, messageIds }, isSelected) {
			if (threadId != null) awaitingReload.delete(threadId);
			for (const stableId of pickedMembersOf(threadId)) tickedMembers.delete(stableId);
			if (isSelected) select({ repId, threadId, messageIds });
			else wholeConversations.delete(repId);
		},
		toggleMember({ repId, threadId, messageIds, actionableIds, memberId, isSelected }) {
			awaitingReload.delete(threadId);
			// Unticking a message of a conversation selected as a whole rewrites that
			// selection as explicit per-message ticks first, so the rest of the thread
			// survives.
			const held = wholeConversations.get(repId)?.messageIds;
			if (held) {
				wholeConversations.delete(repId);
				for (const stableId of actionableIds) {
					if (held.has(stableId)) tickedMembers.set(stableId, threadId);
				}
			}
			if (isSelected) tickedMembers.set(memberId, threadId);
			else tickedMembers.delete(memberId);
			if (actionableIds.length > 1) {
				collapseComplete({ repId, threadId, messageIds }, actionableIds);
			}
		},
		selectAll(conversations) {
			tickedMembers.clear();
			awaitingReload.clear();
			for (const conversation of conversations) select(conversation);
		},
		clear() {
			wholeConversations.clear();
			tickedMembers.clear();
			awaitingReload.clear();
		},
		heldMessages() {
			const held = new Set(tickedMembers.keys());
			for (const { messageIds } of wholeConversations.values()) {
				for (const stableId of messageIds) held.add(stableId);
			}
			for (const messageIds of awaitingReload.values()) {
				for (const stableId of messageIds) held.add(stableId);
			}
			return held;
		},
		release(taken) {
			for (const stableId of [...tickedMembers.keys()]) {
				if (taken.has(stableId)) tickedMembers.delete(stableId);
			}
			for (const [repId, { threadId, messageIds }] of [...wholeConversations]) {
				const left = [...messageIds].filter((stableId) => !taken.has(stableId));
				if (left.length === messageIds.size) continue;
				wholeConversations.delete(repId);
				if (threadId == null) continue;
				for (const stableId of left) tickedMembers.set(stableId, threadId);
			}
			for (const [threadId, messageIds] of [...awaitingReload]) {
				const left = [...messageIds].filter((stableId) => !taken.has(stableId));
				if (left.length === messageIds.size) continue;
				if (left.length === 0) awaitingReload.delete(threadId);
				else awaitingReload.set(threadId, new Set(left));
			}
		},
		pruneToPage(shown) {
			let changed = 0;
			// By thread, so that several ticks of one conversation count once.
			const gone = new Set<string>();
			const byRepId = new Map(shown.map((conversation) => [conversation.repId, conversation]));
			const byThreadId = new Map(
				shown.map((conversation) => [conversation.threadId, conversation])
			);
			for (const [repId, { threadId, messageIds: held }] of [...wholeConversations]) {
				const sameRow = byRepId.get(repId);
				if (sameRow?.leaving) {
					releaseLeaving(sameRow, held);
					continue;
				}
				// Nothing is written for a row that has not changed: the effect that
				// calls this reads the selection too, and would run for ever.
				if (sameRow && messagesNow(sameRow).every((stableId) => held.has(stableId))) continue;
				wholeConversations.delete(repId);
				const conversation = sameRow ?? (threadId == null ? undefined : byThreadId.get(threadId));
				if (!conversation) gone.add(threadId ?? repId);
				else if (!holdTo(conversation, held)) changed += 1;
			}
			for (const [threadId, held] of [...awaitingReload]) {
				const now = byThreadId.get(threadId);
				if (now?.leaving) continue;
				awaitingReload.delete(threadId);
				if (now && !holdTo(now, held)) changed += 1;
			}
			for (const [stableId, threadId] of [...tickedMembers]) {
				if (byThreadId.has(threadId)) continue;
				tickedMembers.delete(stableId);
				gone.add(threadId);
			}
			for (const conversation of shown) {
				const { repId, threadId, leaving, expandable, actionableIds } = conversation;
				if (leaving || !hasPickedMembers(threadId)) continue;
				if (wholeConversations.has(repId)) {
					// Two conversations became one, the one selected and the other with
					// ticks. The selection has them all, and a tick would count twice.
					for (const stableId of pickedMembersOf(threadId)) tickedMembers.delete(stableId);
					continue;
				}
				if (!expandable) {
					// One message is left. The ticks of the others went with them, and
					// a tick beside the selected conversation would count it twice.
					const isTicked = tickedMembers.has(repId);
					for (const stableId of pickedMembersOf(threadId)) tickedMembers.delete(stableId);
					if (isTicked) select(conversation);
				} else if (actionableIds && actionableIds.length > 1) {
					collapseComplete(conversation, actionableIds);
				}
			}
			return { changed, gone: gone.size };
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

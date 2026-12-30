import { describe, expect, it } from 'vitest';
import {
	createConversationSelection,
	type SelectableConversation,
	type ShownConversation
} from './conversationSelection.js';

/*
 * The transition table of the two-level selection. Reachable inside the
 * component only by clicking, which is how "a conversation is never in both
 * levels" stayed an invariant asserted by a comment.
 *
 * Naming throughout: `rep` is the conversation's representative stableId, `m1`
 * and up are its other messages, and `actionable` is the folder-scoped set the
 * grid would act on — representative first, as selectableMessagesOf builds it.
 */
const REP = 'rep';
const THREAD = 'thread-1';
const ACTIONABLE = [REP, 'm1', 'm2'];

/** The conversation as the user selects it, with its three messages. */
const CONVERSATION: SelectableConversation = {
	repId: REP,
	threadId: THREAD,
	messageIds: ACTIONABLE
};

const OTHER: SelectableConversation = {
	repId: 'rep-2',
	threadId: 'thread-2',
	messageIds: ['rep-2', 'other']
};

/**
 * The conversation as a collapsed row of the page, unless its thread is given or
 * said otherwise. The messages the listing names are those of the thread, less
 * the representative when it is on its way out.
 */
const shown = (overrides: Partial<ShownConversation> = {}): ShownConversation => ({
	...CONVERSATION,
	messageIds: overrides.actionableIds ?? (overrides.leaving ? ['m1', 'm2'] : ACTIONABLE),
	leaving: false,
	expandable: true,
	expanded: overrides.actionableIds !== undefined,
	actionableIds: undefined,
	...overrides
});

describe('createConversationSelection', () => {
	it('starts empty', () => {
		const selection = createConversationSelection();
		expect(selection.isEmpty).toBe(true);
		expect(selection.conversationCount).toBe(0);
		expect(selection.memberCount).toBe(0);
	});

	describe('whole conversations', () => {
		it('ticks and unticks by representative id', () => {
			const selection = createConversationSelection();
			selection.toggleConversation(CONVERSATION, true);
			expect(selection.isConversationSelected(REP)).toBe(true);
			expect(selection.conversationCount).toBe(1);
			selection.toggleConversation(CONVERSATION, false);
			expect(selection.isConversationSelected(REP)).toBe(false);
			expect(selection.isEmpty).toBe(true);
		});

		it('swallows the individual ticks of the thread when the parent is ticked', () => {
			const selection = createConversationSelection();
			selection.toggleMember({
				...CONVERSATION,
				threadId: THREAD,
				actionableIds: ACTIONABLE,
				memberId: 'm1',
				isSelected: true
			});
			expect(selection.memberCount).toBe(1);
			selection.toggleConversation(CONVERSATION, true);
			expect(selection.memberCount).toBe(0);
			expect(selection.isConversationSelected(REP)).toBe(true);
		});

		it('leaves the ticks of another thread alone', () => {
			const selection = createConversationSelection();
			selection.toggleMember({
				repId: 'rep-2',
				threadId: 'thread-2',
				messageIds: ['rep-2', 'other'],
				actionableIds: ['rep-2', 'other'],
				memberId: 'other',
				isSelected: true
			});
			selection.toggleConversation(CONVERSATION, true);
			expect(selection.pickedMembersOf('thread-2')).toEqual(['other']);
		});

		it('handles a row with no thread id (a message the backfill has not reached)', () => {
			const selection = createConversationSelection();
			selection.toggleConversation({ repId: REP, threadId: null, messageIds: [REP] }, true);
			expect(selection.isConversationSelected(REP)).toBe(true);
			expect(selection.isMixed(REP, null)).toBe(false);
			expect(selection.pickedMembersOf(null)).toEqual([]);
		});
	});

	describe('individual messages', () => {
		it('ticks one message without selecting the conversation', () => {
			const selection = createConversationSelection();
			selection.toggleMember({
				...CONVERSATION,
				threadId: THREAD,
				actionableIds: ACTIONABLE,
				memberId: 'm1',
				isSelected: true
			});
			expect(selection.isMemberTicked('m1')).toBe(true);
			expect(selection.isConversationSelected(REP)).toBe(false);
			expect(selection.isMixed(REP, THREAD)).toBe(true);
		});

		it('rewrites a whole-conversation tick as per-message ticks when one is removed', () => {
			const selection = createConversationSelection();
			selection.toggleConversation(CONVERSATION, true);
			selection.toggleMember({
				...CONVERSATION,
				threadId: THREAD,
				actionableIds: ACTIONABLE,
				memberId: 'm1',
				isSelected: false
			});
			// The rest of the thread survives, and the parent can say so.
			expect(selection.isConversationSelected(REP)).toBe(false);
			expect(selection.pickedMembersOf(THREAD)).toEqual([REP, 'm2']);
			expect(selection.isMixed(REP, THREAD)).toBe(true);
		});

		it('collapses back into the conversation once the last message is ticked', () => {
			const selection = createConversationSelection();
			for (const memberId of ACTIONABLE) {
				selection.toggleMember({
					...CONVERSATION,
					threadId: THREAD,
					actionableIds: ACTIONABLE,
					memberId,
					isSelected: true
				});
			}
			expect(selection.isConversationSelected(REP)).toBe(true);
			expect(selection.memberCount).toBe(0);
			expect(selection.isMixed(REP, THREAD)).toBe(false);
		});

		it('does not collapse a thread whose only actionable message is the representative', () => {
			// A conversation whose other messages all live in another folder: ticking
			// the one message this view can act on must not read as "the whole
			// conversation", which would act on more than the row offers.
			const selection = createConversationSelection();
			selection.toggleMember({
				...CONVERSATION,
				threadId: THREAD,
				actionableIds: [REP],
				memberId: REP,
				isSelected: true
			});
			expect(selection.isConversationSelected(REP)).toBe(false);
			expect(selection.pickedMembersOf(THREAD)).toEqual([REP]);
		});

		it('keeps the ticks while the representative is on its way out', () => {
			// A deleted representative is left out of the actionable set while its
			// row waits for the reload. A whole-conversation tick would hang on its
			// id and go with it.
			const selection = createConversationSelection();
			for (const memberId of ['m1', 'm2']) {
				selection.toggleMember({
					...CONVERSATION,
					threadId: THREAD,
					actionableIds: ['m1', 'm2'],
					memberId,
					isSelected: true
				});
			}
			selection.pruneToPage([shown({ leaving: true, actionableIds: ['m1', 'm2'] })]);
			expect(selection.isConversationSelected(REP)).toBe(false);
			expect(selection.pickedMembersOf(THREAD)).toEqual(['m1', 'm2']);
		});

		it('never holds a conversation at both levels', () => {
			const selection = createConversationSelection();
			const bothLevels = (): boolean =>
				selection.isConversationSelected(REP) && selection.pickedMembersOf(THREAD).length > 0;
			// Every step names itself, so a break points at the transition that did it.
			const violations: string[] = [];
			for (const memberId of [...ACTIONABLE, 'm1', 'm2', REP, 'm2']) {
				selection.toggleMember({
					...CONVERSATION,
					threadId: THREAD,
					actionableIds: ACTIONABLE,
					memberId,
					isSelected: !selection.isMemberTicked(memberId)
				});
				if (bothLevels()) violations.push(`toggleMember(${memberId})`);
			}
			// Land on a mixed thread before ticking the parent: absorbing per-message
			// ticks is the transition that can leave a conversation at both levels,
			// and a sequence that happens to end whole-selected never reaches it.
			selection.toggleMember({
				...CONVERSATION,
				threadId: THREAD,
				actionableIds: ACTIONABLE,
				memberId: 'm1',
				isSelected: false
			});
			if (bothLevels()) violations.push('untick m1');
			selection.toggleConversation(CONVERSATION, true);
			if (bothLevels()) violations.push('toggleConversation');
			expect(violations).toEqual([]);
		});

		it('reports mixed only while the conversation itself is not ticked', () => {
			const selection = createConversationSelection();
			selection.toggleMember({
				...CONVERSATION,
				threadId: THREAD,
				actionableIds: ACTIONABLE,
				memberId: 'm1',
				isSelected: true
			});
			expect(selection.isMixed(REP, THREAD)).toBe(true);
			selection.toggleConversation(CONVERSATION, true);
			expect(selection.isMixed(REP, THREAD)).toBe(false);
		});
	});

	describe('page-level commands', () => {
		it('select-all takes whole conversations and drops leftover ticks', () => {
			const selection = createConversationSelection();
			selection.toggleMember({
				...CONVERSATION,
				threadId: THREAD,
				actionableIds: ACTIONABLE,
				memberId: 'm1',
				isSelected: true
			});
			selection.selectAll([CONVERSATION, OTHER]);
			expect(selection.conversationCount).toBe(2);
			expect(selection.memberCount).toBe(0);
		});

		it('clear empties both levels', () => {
			const selection = createConversationSelection();
			selection.selectAll([CONVERSATION]);
			selection.toggleMember({
				repId: 'rep-2',
				threadId: 'thread-2',
				messageIds: ['rep-2', 'other'],
				actionableIds: ['rep-2', 'other'],
				memberId: 'other',
				isSelected: true
			});
			selection.clear();
			expect(selection.isEmpty).toBe(true);
		});
	});

	/*
	 * A whole-conversation tick is stored under the newest message, so deleting
	 * that one message used to take the selection of all the others with it.
	 */
	describe('the end of an action', () => {
		it('leaves what was ticked while it ran, at both levels', () => {
			const selection = createConversationSelection();
			selection.toggleConversation(CONVERSATION, true);
			const taken = selection.heldMessages();
			expect([...taken]).toEqual(ACTIONABLE);
			selection.toggleConversation(OTHER, true);
			selection.toggleMember({
				...CONVERSATION,
				repId: 'rep-3',
				threadId: 'thread-3',
				messageIds: ['rep-3', 'n1'],
				actionableIds: ['rep-3', 'n1'],
				memberId: 'n1',
				isSelected: true
			});

			selection.release(taken);

			expect(selection.isConversationSelected(REP)).toBe(false);
			expect(selection.isConversationSelected('rep-2')).toBe(true);
			expect(selection.isMemberTicked('n1')).toBe(true);
		});

		it('keeps the ticks of the messages it did not take from a conversation completed meanwhile', () => {
			const selection = createConversationSelection();
			const toggle = (memberId: string) =>
				selection.toggleMember({
					...CONVERSATION,
					threadId: THREAD,
					actionableIds: ACTIONABLE,
					memberId,
					isSelected: true
				});
			toggle('m1');
			const taken = selection.heldMessages();
			toggle('m2');
			toggle(REP);
			expect(selection.isConversationSelected(REP)).toBe(true);

			selection.release(taken);

			expect(selection.isConversationSelected(REP)).toBe(false);
			expect(selection.pickedMembersOf(THREAD).sort()).toEqual(['m2', REP].sort());
		});

		it('takes along a conversation that waits for the reload', () => {
			const selection = createConversationSelection();
			selection.toggleConversation(CONVERSATION, true);
			const taken = selection.heldMessages();
			selection.pruneToPage([shown({ leaving: true })]);
			expect(selection.awaitsReload).toBe(true);
			expect([...selection.heldMessages()]).toEqual(['m1', 'm2']);

			selection.release(taken);

			expect(selection.awaitsReload).toBe(false);
			expect(selection.isEmpty).toBe(true);
		});
	});

	describe('a selected conversation whose representative is deleted', () => {
		const selected = () => {
			const selection = createConversationSelection();
			selection.toggleConversation(CONVERSATION, true);
			return selection;
		};

		it('ticks the messages left where they are on screen, and selects it again after the reload', () => {
			const selection = selected();
			selection.pruneToPage([shown({ leaving: true, actionableIds: ['m1', 'm2'] })]);
			expect(selection.isConversationSelected(REP)).toBe(false);
			expect(selection.pickedMembersOf(THREAD)).toEqual(['m1', 'm2']);
			expect(selection.awaitsReload).toBe(false);

			// The page is in, the thread is still being fetched.
			selection.pruneToPage([shown({ repId: 'm1', messageIds: ['m1', 'm2'], expanded: true })]);
			expect(selection.pickedMembersOf(THREAD)).toEqual(['m1', 'm2']);
			selection.pruneToPage([shown({ repId: 'm1', actionableIds: ['m1', 'm2'] })]);
			expect(selection.isConversationSelected('m1')).toBe(true);
			expect(selection.memberCount).toBe(0);
		});

		it('leaves a message that came meanwhile out of the ticks', () => {
			const selection = selected();
			selection.pruneToPage([shown({ leaving: true, actionableIds: ['m1', 'm2'] })]);
			selection.pruneToPage([shown({ repId: 'new', actionableIds: ['new', 'm1', 'm2'] })]);
			expect(selection.isMixed('new', THREAD)).toBe(true);
			expect(selection.pickedMembersOf(THREAD)).toEqual(['m1', 'm2']);
		});

		it('waits for the reload while the thread is collapsed', () => {
			const selection = selected();
			selection.pruneToPage([shown({ leaving: true })]);
			selection.pruneToPage([shown({ leaving: true })]);
			// Nothing to act on meanwhile: the one known message is the deleted one.
			expect(selection.isEmpty).toBe(true);
			expect(selection.awaitsReload).toBe(true);

			selection.pruneToPage([shown({ repId: 'm1', messageIds: ['m1', 'm2'] })]);
			expect(selection.isConversationSelected('m1')).toBe(true);
			expect(selection.awaitsReload).toBe(false);
		});

		it('is not selected again with a message that came meanwhile, whichever represents it', () => {
			for (const [repId, messageIds] of [
				['new', ['new', 'm1', 'm2']],
				// As many messages as before, and as one fewer: a count cannot tell.
				['m1', ['m1', 'm2', 'new']],
				['m1', ['m1', 'new']]
			] as const) {
				const selection = selected();
				selection.pruneToPage([shown({ leaving: true })]);
				selection.pruneToPage([shown({ repId, messageIds })]);
				expect(selection.isEmpty).toBe(true);
				expect(selection.awaitsReload).toBe(false);
			}
		});

		it('is not selected again under the deleted message when the server kept it', () => {
			const selection = selected();
			selection.pruneToPage([shown({ leaving: true })]);
			selection.pruneToPage([shown()]);
			expect(selection.isEmpty).toBe(true);
		});

		it('ticks the messages it had when it is deleted while the thread is refetched', () => {
			const selection = selected();
			selection.pruneToPage([shown({ actionableIds: ACTIONABLE })]);
			selection.pruneToPage([shown({ expanded: true })]);
			selection.pruneToPage([shown({ expanded: true, leaving: true })]);
			expect(selection.pickedMembersOf(THREAD)).toEqual(['m1', 'm2']);
			expect(selection.awaitsReload).toBe(false);
		});

		it('says how many selections went because of other messages, and how many with their row', () => {
			const selection = selected();
			selection.toggleConversation(OTHER, true);
			const other = shown({ ...OTHER, messageIds: OTHER.messageIds });
			expect(selection.pruneToPage([shown(), other])).toEqual({ changed: 0, gone: 0 });
			expect(selection.pruneToPage([shown({ messageIds: ['new', ...ACTIONABLE] }), other])).toEqual(
				{ changed: 1, gone: 0 }
			);
			expect(selection.pruneToPage([shown()])).toEqual({ changed: 0, gone: 1 });
			expect(selection.isEmpty).toBe(true);

			selection.toggleConversation(CONVERSATION, true);
			// Ticks stay where the thread is open to show them.
			expect(selection.pruneToPage([shown({ actionableIds: ['new', ...ACTIONABLE] })])).toEqual({
				changed: 0,
				gone: 0
			});
			expect(selection.memberCount).toBe(ACTIONABLE.length);
			// They are one conversation, however many of them there are.
			expect(selection.pruneToPage([])).toEqual({ changed: 0, gone: 1 });
		});

		it('says nothing of a conversation the user deleted, but of one that came back with another message', () => {
			const deleted = selected();
			expect(deleted.pruneToPage([shown({ leaving: true })])).toEqual({ changed: 0, gone: 0 });
			expect(deleted.pruneToPage([])).toEqual({ changed: 0, gone: 0 });

			const changed = selected();
			changed.pruneToPage([shown({ leaving: true })]);
			expect(changed.pruneToPage([shown({ repId: 'new', messageIds: ['new', 'm1'] })])).toEqual({
				changed: 1,
				gone: 0
			});
			expect(changed.isEmpty).toBe(true);
		});

		it('counts a message once when a ticked conversation joins a selected one', () => {
			const selection = createConversationSelection();
			const joined = { ...CONVERSATION, messageIds: [...ACTIONABLE, 'other'] };
			selection.toggleMember({
				...joined,
				threadId: THREAD,
				actionableIds: joined.messageIds,
				memberId: 'other',
				isSelected: true
			});
			selection.toggleConversation({ ...OTHER, messageIds: joined.messageIds }, true);

			selection.pruneToPage([
				shown({ actionableIds: joined.messageIds }),
				shown({ ...OTHER, messageIds: joined.messageIds })
			]);
			expect(selection.pickedMembersOf(THREAD)).toEqual(['other']);
			expect(selection.isConversationSelected(OTHER.repId)).toBe(true);

			// The selected row is now this thread's, whichever message stands for it.
			selection.pruneToPage([
				shown({ repId: OTHER.repId, threadId: THREAD, actionableIds: joined.messageIds })
			]);
			expect(selection.conversationCount).toBe(1);
			expect(selection.memberCount).toBe(0);
		});

		it('is dropped when its row is gone after the reload', () => {
			const selection = selected();
			selection.pruneToPage([shown({ leaving: true })]);
			selection.pruneToPage([]);
			expect(selection.isEmpty).toBe(true);
			expect(selection.awaitsReload).toBe(false);
		});

		it('selects the one message left as a conversation, not as part of one', () => {
			const selection = selected();
			selection.pruneToPage([shown({ leaving: true, actionableIds: ['m1'] })]);
			selection.pruneToPage([shown({ repId: 'm1', messageIds: ['m1'], expandable: false })]);
			expect(selection.isConversationSelected('m1')).toBe(true);
			expect(selection.memberCount).toBe(0);
		});

		it('counts the one message left once when the others went with the reload', () => {
			const selection = selected();
			selection.pruneToPage([shown({ leaving: true, actionableIds: ['m1', 'm2'] })]);
			selection.pruneToPage([shown({ repId: 'm1', messageIds: ['m1'], expandable: false })]);
			expect(selection.isConversationSelected('m1')).toBe(true);
			expect(selection.memberCount).toBe(0);
		});

		it('drops the ticks when the one message left was not ticked', () => {
			const selection = createConversationSelection();
			selection.toggleMember({
				...CONVERSATION,
				threadId: THREAD,
				actionableIds: ACTIONABLE,
				memberId: 'm2',
				isSelected: true
			});
			selection.pruneToPage([shown({ repId: 'm1', messageIds: ['m1'], expandable: false })]);
			expect(selection.isEmpty).toBe(true);
		});

		it('drops a message on its own at once', () => {
			const selection = selected();
			selection.pruneToPage([shown({ leaving: true, expandable: false })]);
			expect(selection.isEmpty).toBe(true);
			expect(selection.awaitsReload).toBe(false);
		});

		it('forgets the wait when the user changes or clears the selection', () => {
			const changes: Array<(selection: ReturnType<typeof selected>) => void> = [
				(selection) => selection.clear(),
				(selection) => selection.toggleConversation(CONVERSATION, false),
				(selection) => selection.selectAll([])
			];
			for (const change of changes) {
				const selection = selected();
				selection.pruneToPage([shown({ leaving: true })]);
				change(selection);
				selection.pruneToPage([shown({ repId: 'm1', messageIds: ['m1', 'm2'] })]);
				expect(selection.isEmpty).toBe(true);
			}
		});
	});

	/*
	 * A bulk delete acts on the selection. The message the user has not seen must
	 * not be in it, whatever its date and however many the row counts.
	 */
	describe('a selected conversation that another message comes to', () => {
		const selected = (whileShown: Partial<ShownConversation> = {}) => {
			const selection = createConversationSelection();
			selection.toggleConversation(CONVERSATION, true);
			selection.pruneToPage([shown(whileShown)]);
			expect(selection.isConversationSelected(REP)).toBe(true);
			return selection;
		};
		const expanded = { actionableIds: ACTIONABLE };

		it('is held to the messages it had', () => {
			const selection = selected();
			expect(selection.selectedMessagesOf(REP, THREAD)).toEqual(ACTIONABLE);
		});

		it('goes while the thread is closed, which cannot show the ticks', () => {
			const arrivals: Array<Partial<ShownConversation>> = [
				{ repId: 'new', messageIds: ['new', ...ACTIONABLE] },
				// Older than the newest one, so the row keeps its representative.
				{ messageIds: [...ACTIONABLE, 'old'] },
				// Another went at the same time, so the row counts as many as before.
				{ messageIds: [REP, 'm1', 'old'] }
			];
			for (const arrival of arrivals) {
				const selection = selected();
				selection.pruneToPage([shown(arrival)]);
				expect(selection.isEmpty).toBe(true);
			}
		});

		it('keeps its messages ticked while the thread is open, and leaves the new one out', () => {
			const selection = selected(expanded);
			// The page is in, the thread is still being fetched.
			const messageIds = ['new', ...ACTIONABLE];
			selection.pruneToPage([shown({ repId: 'new', messageIds, expanded: true })]);
			expect(selection.pickedMembersOf(THREAD)).toEqual(ACTIONABLE);
			selection.pruneToPage([shown({ repId: 'new', actionableIds: messageIds })]);
			expect(selection.pickedMembersOf(THREAD)).toEqual(ACTIONABLE);
			expect(selection.isMixed('new', THREAD)).toBe(true);
			expect(selection.isConversationSelected('new')).toBe(false);
		});

		it('leaves out an older message too, which leaves the conversation its representative', () => {
			const selection = selected(expanded);
			selection.pruneToPage([shown({ messageIds: [...ACTIONABLE, 'old'], expanded: true })]);
			expect(selection.pickedMembersOf(THREAD)).toEqual(ACTIONABLE);
			expect(selection.isMixed(REP, THREAD)).toBe(true);
		});

		it('ticks only the messages it still has', () => {
			const selection = selected(expanded);
			selection.pruneToPage([
				shown({ repId: 'new', messageIds: ['new', 'm1', 'm2'], expanded: true })
			]);
			expect(selection.pickedMembersOf(THREAD)).toEqual(['m1', 'm2']);
		});

		it('leaves out a message that only the thread knows of, once it is opened', () => {
			const selection = selected();
			selection.pruneToPage([
				shown({ messageIds: ACTIONABLE, actionableIds: [...ACTIONABLE, 'new'] })
			]);
			expect(selection.pickedMembersOf(THREAD)).toEqual(ACTIONABLE);
		});

		it('stays selected when a message went without the app deleting it', () => {
			for (const isExpanded of [false, true]) {
				const selection = selected(isExpanded ? expanded : {});
				selection.pruneToPage([
					shown({ repId: 'm1', messageIds: ['m1', 'm2'], expanded: isExpanded })
				]);
				expect(selection.isConversationSelected('m1')).toBe(true);
				expect(selection.conversationCount).toBe(1);
				expect(selection.memberCount).toBe(0);
			}
		});

		it('stays selected when the listing names a copy the thread leaves out', () => {
			// Two copies of one mail in one folder are one message of the thread.
			const messageIds = [...ACTIONABLE, 'copy'];
			const selection = createConversationSelection();
			selection.toggleMember({
				...CONVERSATION,
				threadId: THREAD,
				actionableIds: ACTIONABLE,
				memberId: REP,
				isSelected: true
			});
			for (const memberId of ['m1', 'm2']) {
				selection.toggleMember({
					repId: REP,
					threadId: THREAD,
					messageIds,
					actionableIds: ACTIONABLE,
					memberId,
					isSelected: true
				});
			}
			selection.pruneToPage([shown({ messageIds, expanded: true })]);
			expect(selection.isConversationSelected(REP)).toBe(true);
			expect(selection.memberCount).toBe(0);
		});

		it('is held to the messages it had after another conversation joined its thread', () => {
			const selection = selected();
			selection.pruneToPage([shown({ threadId: 'merged', messageIds: [...ACTIONABLE, 'other'] })]);
			expect(selection.isEmpty).toBe(true);
		});
	});

	describe('pruning after a reload', () => {
		it('drops conversations the page no longer shows', () => {
			const selection = createConversationSelection();
			selection.selectAll([CONVERSATION, OTHER]);
			selection.pruneToPage([shown()]);
			expect(selection.isConversationSelected(REP)).toBe(true);
			expect(selection.isConversationSelected('rep-2')).toBe(false);
		});

		it('drops ticks whose thread left the page', () => {
			const selection = createConversationSelection();
			selection.toggleMember({
				...CONVERSATION,
				threadId: THREAD,
				actionableIds: ACTIONABLE,
				memberId: 'm1',
				isSelected: true
			});
			selection.pruneToPage([shown({ repId: 'rep-2', threadId: 'thread-2' })]);
			expect(selection.memberCount).toBe(0);
		});

		it('drops ticks of threads that are no longer expanded', () => {
			const selection = createConversationSelection();
			selection.toggleMember({
				...CONVERSATION,
				threadId: THREAD,
				actionableIds: ACTIONABLE,
				memberId: 'm1',
				isSelected: true
			});
			selection.toggleMember({
				repId: 'rep-2',
				threadId: 'thread-2',
				messageIds: ['rep-2', 'other'],
				actionableIds: ['rep-2', 'other'],
				memberId: 'other',
				isSelected: true
			});
			selection.dropTicksOfCollapsed((threadId) => threadId === THREAD);
			expect(selection.pickedMembersOf(THREAD)).toEqual(['m1']);
			expect(selection.pickedMembersOf('thread-2')).toEqual([]);
		});

		it('drops a tick the refetched thread no longer holds', () => {
			const selection = createConversationSelection();
			selection.toggleMember({
				...CONVERSATION,
				threadId: THREAD,
				actionableIds: ACTIONABLE,
				memberId: 'm1',
				isSelected: true
			});
			selection.dropTicksMissingFrom((_threadId, stableId) => stableId !== 'm1');
			expect(selection.memberCount).toBe(0);
		});

		it('keeps a tick whose thread has no members loaded', () => {
			// "Not loaded" is not "gone": resolveSelection re-checks the tick against
			// the thread it loads when the action runs.
			const selection = createConversationSelection();
			selection.toggleMember({
				...CONVERSATION,
				threadId: THREAD,
				actionableIds: ACTIONABLE,
				memberId: 'm1',
				isSelected: true
			});
			selection.dropTicksMissingFrom(() => undefined);
			expect(selection.isMemberTicked('m1')).toBe(true);
		});
	});
});

import { describe, expect, it } from 'vitest';
import { createConversationSelection, type ShownConversation } from './conversationSelection.js';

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

/** The conversation as a collapsed row of the page, unless its messages are given or said otherwise. */
const shown = (overrides: Partial<ShownConversation> = {}): ShownConversation => ({
	repId: REP,
	threadId: THREAD,
	latestAt: 100,
	messageCount: 3,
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
			selection.toggleConversation(REP, THREAD, true);
			expect(selection.isConversationSelected(REP)).toBe(true);
			expect(selection.conversationCount).toBe(1);
			selection.toggleConversation(REP, THREAD, false);
			expect(selection.isConversationSelected(REP)).toBe(false);
			expect(selection.isEmpty).toBe(true);
		});

		it('swallows the individual ticks of the thread when the parent is ticked', () => {
			const selection = createConversationSelection();
			selection.toggleMember({
				repId: REP,
				threadId: THREAD,
				actionableIds: ACTIONABLE,
				memberId: 'm1',
				isSelected: true
			});
			expect(selection.memberCount).toBe(1);
			selection.toggleConversation(REP, THREAD, true);
			expect(selection.memberCount).toBe(0);
			expect(selection.isConversationSelected(REP)).toBe(true);
		});

		it('leaves the ticks of another thread alone', () => {
			const selection = createConversationSelection();
			selection.toggleMember({
				repId: 'rep-2',
				threadId: 'thread-2',
				actionableIds: ['rep-2', 'other'],
				memberId: 'other',
				isSelected: true
			});
			selection.toggleConversation(REP, THREAD, true);
			expect(selection.pickedMembersOf('thread-2')).toEqual(['other']);
		});

		it('handles a row with no thread id (a message the backfill has not reached)', () => {
			const selection = createConversationSelection();
			selection.toggleConversation(REP, null, true);
			expect(selection.isConversationSelected(REP)).toBe(true);
			expect(selection.isMixed(REP, null)).toBe(false);
			expect(selection.pickedMembersOf(null)).toEqual([]);
		});
	});

	describe('individual messages', () => {
		it('ticks one message without selecting the conversation', () => {
			const selection = createConversationSelection();
			selection.toggleMember({
				repId: REP,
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
			selection.toggleConversation(REP, THREAD, true);
			selection.toggleMember({
				repId: REP,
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
					repId: REP,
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
				repId: REP,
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
					repId: REP,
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
					repId: REP,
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
				repId: REP,
				threadId: THREAD,
				actionableIds: ACTIONABLE,
				memberId: 'm1',
				isSelected: false
			});
			if (bothLevels()) violations.push('untick m1');
			selection.toggleConversation(REP, THREAD, true);
			if (bothLevels()) violations.push('toggleConversation');
			expect(violations).toEqual([]);
		});

		it('reports mixed only while the conversation itself is not ticked', () => {
			const selection = createConversationSelection();
			selection.toggleMember({
				repId: REP,
				threadId: THREAD,
				actionableIds: ACTIONABLE,
				memberId: 'm1',
				isSelected: true
			});
			expect(selection.isMixed(REP, THREAD)).toBe(true);
			selection.toggleConversation(REP, THREAD, true);
			expect(selection.isMixed(REP, THREAD)).toBe(false);
		});
	});

	describe('page-level commands', () => {
		it('select-all takes whole conversations and drops leftover ticks', () => {
			const selection = createConversationSelection();
			selection.toggleMember({
				repId: REP,
				threadId: THREAD,
				actionableIds: ACTIONABLE,
				memberId: 'm1',
				isSelected: true
			});
			selection.selectAll([REP, 'rep-2']);
			expect(selection.conversationCount).toBe(2);
			expect(selection.memberCount).toBe(0);
		});

		it('clear empties both levels', () => {
			const selection = createConversationSelection();
			selection.selectAll([REP]);
			selection.toggleMember({
				repId: 'rep-2',
				threadId: 'thread-2',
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
	describe('a selected conversation whose representative is deleted', () => {
		const selected = () => {
			const selection = createConversationSelection();
			selection.toggleConversation(REP, THREAD, true);
			return selection;
		};

		it('ticks the messages left where they are on screen, and selects it again after the reload', () => {
			const selection = selected();
			selection.pruneToPage([shown({ leaving: true, actionableIds: ['m1', 'm2'] })]);
			expect(selection.isConversationSelected(REP)).toBe(false);
			expect(selection.pickedMembersOf(THREAD)).toEqual(['m1', 'm2']);
			expect(selection.awaitsReload).toBe(false);

			// The page is in, the thread is still being fetched.
			selection.pruneToPage([shown({ repId: 'm1', latestAt: 90 })]);
			expect(selection.pickedMembersOf(THREAD)).toEqual(['m1', 'm2']);
			selection.pruneToPage([shown({ repId: 'm1', latestAt: 90, actionableIds: ['m1', 'm2'] })]);
			expect(selection.isConversationSelected('m1')).toBe(true);
			expect(selection.memberCount).toBe(0);
		});

		it('leaves a message that came meanwhile out of the ticks', () => {
			const selection = selected();
			selection.pruneToPage([shown({ leaving: true, actionableIds: ['m1', 'm2'] })]);
			selection.pruneToPage([
				shown({ repId: 'new', latestAt: 110, actionableIds: ['new', 'm1', 'm2'] })
			]);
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

			selection.pruneToPage([shown({ repId: 'm1', latestAt: 90, messageCount: 2 })]);
			expect(selection.isConversationSelected('m1')).toBe(true);
			expect(selection.awaitsReload).toBe(false);
		});

		it('is not selected again when a message no newer than the deleted one came meanwhile', () => {
			// Moved in from Trash, or in the same second: its date says nothing, but
			// the conversation did not get smaller.
			for (const latestAt of [100, 90]) {
				const selection = selected();
				selection.pruneToPage([shown({ leaving: true })]);
				selection.pruneToPage([shown({ repId: 'other', latestAt, messageCount: 3 })]);
				expect(selection.isEmpty).toBe(true);
				expect(selection.awaitsReload).toBe(false);
			}
		});

		it('ticks the messages it last showed when it is deleted while the thread is refetched', () => {
			const selection = selected();
			selection.pruneToPage([shown({ actionableIds: ACTIONABLE })]);
			selection.pruneToPage([shown({ expanded: true })]);
			selection.pruneToPage([shown({ expanded: true, leaving: true })]);
			expect(selection.pickedMembersOf(THREAD)).toEqual(['m1', 'm2']);
			expect(selection.awaitsReload).toBe(false);
		});

		it('is not selected again under a message that came meanwhile, nor once it is gone', () => {
			// Smaller than before, as when another message went with the deleted one.
			for (const page of [[shown({ repId: 'new', latestAt: 110, messageCount: 2 })], []]) {
				const selection = selected();
				selection.pruneToPage([shown({ leaving: true })]);
				selection.pruneToPage(page);
				expect(selection.isEmpty).toBe(true);
				expect(selection.awaitsReload).toBe(false);
			}
		});

		it('selects the one message left as a conversation, not as part of one', () => {
			const selection = selected();
			selection.pruneToPage([shown({ leaving: true, actionableIds: ['m1'] })]);
			selection.pruneToPage([shown({ repId: 'm1', latestAt: 90, expandable: false })]);
			expect(selection.isConversationSelected('m1')).toBe(true);
			expect(selection.memberCount).toBe(0);
		});

		it('counts the one message left once when the others went with the reload', () => {
			const selection = selected();
			selection.pruneToPage([shown({ leaving: true, actionableIds: ['m1', 'm2'] })]);
			selection.pruneToPage([
				shown({ repId: 'm1', latestAt: 90, messageCount: 1, expandable: false })
			]);
			expect(selection.isConversationSelected('m1')).toBe(true);
			expect(selection.memberCount).toBe(0);
		});

		it('drops the ticks when the one message left was not ticked', () => {
			const selection = createConversationSelection();
			selection.toggleMember({
				repId: REP,
				threadId: THREAD,
				actionableIds: ACTIONABLE,
				memberId: 'm2',
				isSelected: true
			});
			selection.pruneToPage([
				shown({ repId: 'm1', latestAt: 90, messageCount: 1, expandable: false })
			]);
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
				(selection) => selection.toggleConversation(REP, THREAD, false),
				(selection) => selection.selectAll([])
			];
			for (const change of changes) {
				const selection = selected();
				selection.pruneToPage([shown({ leaving: true })]);
				change(selection);
				selection.pruneToPage([shown({ repId: 'm1', latestAt: 90 })]);
				expect(selection.isEmpty).toBe(true);
			}
		});
	});

	describe('a selected conversation that another message comes to', () => {
		const selectedAndExpanded = () => {
			const selection = createConversationSelection();
			for (const memberId of ACTIONABLE) {
				selection.toggleMember({
					repId: REP,
					threadId: THREAD,
					actionableIds: ACTIONABLE,
					memberId,
					isSelected: true
				});
			}
			expect(selection.isConversationSelected(REP)).toBe(true);
			selection.pruneToPage([shown({ actionableIds: ACTIONABLE })]);
			return selection;
		};

		it('keeps its messages ticked and leaves the new one out', () => {
			const selection = selectedAndExpanded();
			// The page is in, the thread is still being fetched.
			const reloaded = { repId: 'new', latestAt: 110, messageCount: 4, expanded: true };
			selection.pruneToPage([shown(reloaded)]);
			expect(selection.pickedMembersOf(THREAD)).toEqual(ACTIONABLE);
			selection.pruneToPage([shown({ ...reloaded, actionableIds: ['new', ...ACTIONABLE] })]);
			expect(selection.pickedMembersOf(THREAD)).toEqual(ACTIONABLE);
			expect(selection.isMixed('new', THREAD)).toBe(true);
			expect(selection.isConversationSelected('new')).toBe(false);
		});

		it('leaves out an older message too, which leaves the conversation its representative', () => {
			const selection = selectedAndExpanded();
			selection.pruneToPage([shown({ messageCount: 4, expanded: true })]);
			expect(selection.isConversationSelected(REP)).toBe(true);
			selection.pruneToPage([shown({ messageCount: 4, actionableIds: [...ACTIONABLE, 'old'] })]);
			expect(selection.pickedMembersOf(THREAD)).toEqual(ACTIONABLE);
			expect(selection.isMixed(REP, THREAD)).toBe(true);
		});

		it('stays selected when its newest message went without the app deleting it', () => {
			const selection = selectedAndExpanded();
			const reloaded = { repId: 'm1', latestAt: 90, messageCount: 2, expanded: true };
			selection.pruneToPage([shown(reloaded)]);
			selection.dropTicksMissingFrom((_threadId, stableId) => stableId !== REP);
			selection.pruneToPage([shown({ ...reloaded, actionableIds: ['m1', 'm2'] })]);
			expect(selection.isConversationSelected('m1')).toBe(true);
			expect(selection.memberCount).toBe(0);
		});

		it('is dropped when the thread was collapsed, which cannot show the ticks', () => {
			const selection = selectedAndExpanded();
			selection.pruneToPage([shown()]);
			selection.pruneToPage([shown({ repId: 'new', latestAt: 110, messageCount: 4 })]);
			expect(selection.isEmpty).toBe(true);
		});
	});

	describe('pruning after a reload', () => {
		it('drops conversations the page no longer shows', () => {
			const selection = createConversationSelection();
			selection.selectAll([REP, 'gone']);
			selection.pruneToPage([shown()]);
			expect(selection.isConversationSelected(REP)).toBe(true);
			expect(selection.isConversationSelected('gone')).toBe(false);
		});

		it('drops ticks whose thread left the page', () => {
			const selection = createConversationSelection();
			selection.toggleMember({
				repId: REP,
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
				repId: REP,
				threadId: THREAD,
				actionableIds: ACTIONABLE,
				memberId: 'm1',
				isSelected: true
			});
			selection.toggleMember({
				repId: 'rep-2',
				threadId: 'thread-2',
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
				repId: REP,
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
				repId: REP,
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

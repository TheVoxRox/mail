// @vitest-environment jsdom
import { describe, expect, it, vi, type Mock } from 'vitest';
import {
	handleGlobalKeydown,
	isEditableTarget,
	readStateShortcut,
	type GlobalShortcutHandlers
} from './globalShortcuts.js';

function makeHandlers(overrides: Partial<GlobalShortcutHandlers> = {}): GlobalShortcutHandlers {
	return {
		openPalette: vi.fn(),
		isPaletteOpen: () => false,
		goToPrimaryNewAction: vi.fn(),
		goToWorkspace: vi.fn(),
		goToInbox: vi.fn(),
		goToPane: vi.fn(),
		syncMail: vi.fn(),
		// No open message by default — message-action tests opt in via overrides.
		isMessageOpen: () => false,
		reply: vi.fn(),
		replyAll: vi.fn(),
		forward: vi.fn(),
		toggleFlag: vi.fn(),
		setSeen: vi.fn(),
		deleteMessage: vi.fn(),
		archiveMessage: vi.fn(),
		openAdjacentMessage: vi.fn(),
		printOpenMessage: vi.fn(),
		announceNothingToPrint: vi.fn(),
		goToRemoteImageOffer: vi.fn(),
		isFocusInOpenMessage: () => false,
		hasPrintableSelection: () => false,
		printSelection: vi.fn(),
		...overrides
	};
}

function makeEvent(init: KeyboardEventInit & { code?: string }): KeyboardEvent {
	// Real keydown events are cancelable; without this jsdom leaves
	// defaultPrevented false even after preventDefault().
	const ev = new KeyboardEvent('keydown', { cancelable: true, ...init });
	// jsdom's KeyboardEvent ignores code in init in some versions — set explicitly:
	if (init.code !== undefined) Object.defineProperty(ev, 'code', { value: init.code });
	return ev;
}

describe('isEditableTarget', () => {
	it('null → false', () => {
		expect(isEditableTarget(null)).toBe(false);
	});

	it('plain div → false', () => {
		expect(isEditableTarget(document.createElement('div'))).toBe(false);
	});

	it('input / textarea / select → true', () => {
		expect(isEditableTarget(document.createElement('input'))).toBe(true);
		expect(isEditableTarget(document.createElement('textarea'))).toBe(true);
		expect(isEditableTarget(document.createElement('select'))).toBe(true);
	});

	it('contenteditable element → true', () => {
		const el = document.createElement('div');
		// `el.contentEditable = 'true'` in jsdom does not update isContentEditable
		// the same way the browser does — we test via attribute + closest.
		el.setAttribute('contenteditable', 'true');
		expect(isEditableTarget(el)).toBe(true);
	});

	it('descendant of contenteditable → true', () => {
		const parent = document.createElement('div');
		parent.setAttribute('contenteditable', 'true');
		const child = document.createElement('span');
		parent.appendChild(child);
		document.body.appendChild(parent);
		expect(isEditableTarget(child)).toBe(true);
		document.body.removeChild(parent);
	});
});

describe('readStateShortcut', () => {
	it('Ctrl+Q asks for read, Ctrl+U for unread', () => {
		expect(readStateShortcut(makeEvent({ key: 'q', ctrlKey: true }))).toBe(true);
		expect(readStateShortcut(makeEvent({ key: 'u', ctrlKey: true }))).toBe(false);
	});

	it('takes Meta for Ctrl and either letter case', () => {
		expect(readStateShortcut(makeEvent({ key: 'u', metaKey: true }))).toBe(false);
		expect(readStateShortcut(makeEvent({ key: 'Q', ctrlKey: true }))).toBe(true);
	});

	it('answers nothing without Ctrl, or with Shift or Alt on top of it', () => {
		// The grids ask this before their own navigation and prevent what it
		// claims, so a key claimed by mistake would be swallowed on every row.
		expect(readStateShortcut(makeEvent({ key: 'u' }))).toBeNull();
		expect(readStateShortcut(makeEvent({ key: 'U', ctrlKey: true, shiftKey: true }))).toBeNull();
		expect(readStateShortcut(makeEvent({ key: 'q', ctrlKey: true, altKey: true }))).toBeNull();
		expect(readStateShortcut(makeEvent({ key: 'r', ctrlKey: true }))).toBeNull();
	});
});

describe('Ctrl+. and Ctrl+, in an open message', () => {
	const open = { isMessageOpen: () => true };

	it.each([
		['.', 'next'],
		[',', 'previous']
	])('Ctrl+%s asks for the %s message and claims the key', (key, direction) => {
		const h = makeHandlers(open);
		const ev = makeEvent({ key, ctrlKey: true });
		handleGlobalKeydown(ev, h);
		expect(h.openAdjacentMessage).toHaveBeenCalledExactlyOnceWith(direction);
		expect(ev.defaultPrevented).toBe(true);
	});

	it('claims an auto-repeat without acting on it', () => {
		const h = makeHandlers(open);
		const ev = makeEvent({ key: '.', ctrlKey: true, repeat: true });
		handleGlobalKeydown(ev, h);
		expect(h.openAdjacentMessage).not.toHaveBeenCalled();
		expect(ev.defaultPrevented).toBe(true);
	});

	it.each([
		{ name: 'a bare period', init: { key: '.' } },
		{ name: 'Ctrl+Shift+.', init: { key: '.', ctrlKey: true, shiftKey: true } },
		{ name: 'Ctrl+Alt+,', init: { key: ',', ctrlKey: true, altKey: true } }
	])('leaves $name alone', ({ init }) => {
		const h = makeHandlers(open);
		const ev = makeEvent(init);
		handleGlobalKeydown(ev, h);
		expect(h.openAdjacentMessage).not.toHaveBeenCalled();
		expect(ev.defaultPrevented).toBe(false);
	});

	it('does nothing with no message open', () => {
		const h = makeHandlers();
		handleGlobalKeydown(makeEvent({ key: '.', ctrlKey: true }), h);
		expect(h.openAdjacentMessage).not.toHaveBeenCalled();
	});
});

describe('handleGlobalKeydown', () => {
	it('Ctrl+K opens palette and preventDefault', () => {
		const h = makeHandlers();
		const ev = makeEvent({ key: 'k', ctrlKey: true });
		const prevent = vi.spyOn(ev, 'preventDefault');
		handleGlobalKeydown(ev, h);
		expect(h.openPalette).toHaveBeenCalledOnce();
		expect(prevent).toHaveBeenCalled();
	});

	it('Cmd+K (metaKey) also opens palette', () => {
		const h = makeHandlers();
		handleGlobalKeydown(makeEvent({ key: 'K', metaKey: true }), h);
		expect(h.openPalette).toHaveBeenCalledOnce();
	});

	it('Ctrl+K is intercepted even when target is an input', () => {
		const h = makeHandlers();
		const input = document.createElement('input');
		document.body.appendChild(input);
		const ev = makeEvent({ key: 'k', ctrlKey: true });
		Object.defineProperty(ev, 'target', { value: input });
		handleGlobalKeydown(ev, h);
		expect(h.openPalette).toHaveBeenCalled();
		document.body.removeChild(input);
	});

	it('palette open: handler exits before workspace shortcuts', () => {
		const h = makeHandlers({ isPaletteOpen: () => true });
		handleGlobalKeydown(makeEvent({ key: '1', ctrlKey: true, code: 'Digit1' }), h);
		expect(h.goToWorkspace).not.toHaveBeenCalled();
	});

	it('editable target: Ctrl+1/2/3 still switches the workspace', () => {
		const h = makeHandlers();
		const input = document.createElement('textarea');
		document.body.appendChild(input);
		const ev = makeEvent({ key: '1', ctrlKey: true, code: 'Digit1' });
		Object.defineProperty(ev, 'target', { value: input });
		const prevent = vi.spyOn(ev, 'preventDefault');
		handleGlobalKeydown(ev, h);
		expect(h.goToWorkspace).toHaveBeenCalledWith('mail');
		expect(prevent).toHaveBeenCalled();
		document.body.removeChild(input);
	});

	it('editable target: Ctrl+N still triggers the primary new action', () => {
		const h = makeHandlers();
		const input = document.createElement('input');
		document.body.appendChild(input);
		const ev = makeEvent({ key: 'n', ctrlKey: true, code: 'KeyN' });
		Object.defineProperty(ev, 'target', { value: input });
		handleGlobalKeydown(ev, h);
		expect(h.goToPrimaryNewAction).toHaveBeenCalledOnce();
		document.body.removeChild(input);
	});

	it('Ctrl+N triggers primary new action', () => {
		const h = makeHandlers();
		handleGlobalKeydown(makeEvent({ key: 'n', ctrlKey: true, code: 'KeyN' }), h);
		expect(h.goToPrimaryNewAction).toHaveBeenCalledOnce();
	});

	it('Ctrl+1/2/3 switches workspace mode', () => {
		const h = makeHandlers();
		handleGlobalKeydown(makeEvent({ key: '1', ctrlKey: true, code: 'Digit1' }), h);
		handleGlobalKeydown(makeEvent({ key: '2', ctrlKey: true, code: 'Digit2' }), h);
		handleGlobalKeydown(makeEvent({ key: '3', ctrlKey: true, code: 'Digit3' }), h);
		expect(h.goToWorkspace).toHaveBeenCalledWith('mail');
		expect(h.goToWorkspace).toHaveBeenCalledWith('contacts');
		expect(h.goToWorkspace).toHaveBeenCalledWith('settings');
	});

	it('Ctrl+Shift+1 is ignored (modifier mismatch)', () => {
		const h = makeHandlers();
		handleGlobalKeydown(makeEvent({ key: '1', ctrlKey: true, shiftKey: true, code: 'Digit1' }), h);
		expect(h.goToWorkspace).not.toHaveBeenCalled();
	});

	it('plain key without modifiers does nothing', () => {
		const h = makeHandlers();
		handleGlobalKeydown(makeEvent({ key: 'a' }), h);
		expect(h.openPalette).not.toHaveBeenCalled();
		expect(h.goToPrimaryNewAction).not.toHaveBeenCalled();
		expect(h.goToWorkspace).not.toHaveBeenCalled();
	});

	it.each([
		{ name: 'Ctrl+K', init: { key: 'k', ctrlKey: true }, handler: 'openPalette' },
		{ name: 'Ctrl+P', init: { key: 'p', ctrlKey: true }, handler: 'printOpenMessage' },
		{ name: 'Ctrl+M', init: { key: 'm', ctrlKey: true }, handler: 'syncMail' },
		{
			name: 'Ctrl+N',
			init: { key: 'n', ctrlKey: true, code: 'KeyN' },
			handler: 'goToPrimaryNewAction'
		},
		{ name: 'Ctrl+1', init: { key: '1', ctrlKey: true, code: 'Digit1' }, handler: 'goToWorkspace' },
		{
			name: 'Ctrl+Shift+I',
			init: { key: 'I', ctrlKey: true, shiftKey: true },
			handler: 'goToInbox'
		}
	] as const)(
		'$name defers to a closer handler that already claimed the key',
		({ init, handler }) => {
			// A message is open, so Ctrl+P would otherwise print.
			const h = makeHandlers({ isMessageOpen: () => true });
			const ev = makeEvent(init);
			ev.preventDefault(); // e.g. a future compose editor binding Ctrl+K to "insert link"
			handleGlobalKeydown(ev, h);
			expect(h[handler]).not.toHaveBeenCalled();
		}
	);

	it('Ctrl+Shift+I goes to the Inbox and consumes the key', () => {
		const h = makeHandlers();
		// Shift makes the key the capital letter.
		const ev = makeEvent({ key: 'I', ctrlKey: true, shiftKey: true, code: 'KeyI' });
		handleGlobalKeydown(ev, h);
		expect(h.goToInbox).toHaveBeenCalledOnce();
		expect(ev.defaultPrevented).toBe(true);
	});

	it('editable target: Ctrl+Shift+I still goes to the Inbox', () => {
		const h = makeHandlers();
		const input = document.createElement('input');
		document.body.appendChild(input);
		const ev = makeEvent({ key: 'I', ctrlKey: true, shiftKey: true, code: 'KeyI' });
		Object.defineProperty(ev, 'target', { value: input });
		handleGlobalKeydown(ev, h);
		document.body.removeChild(input);
		expect(h.goToInbox).toHaveBeenCalledOnce();
	});

	it.each([
		{ name: 'Ctrl+I', init: { key: 'i', ctrlKey: true, code: 'KeyI' } },
		{ name: 'Ctrl+Alt+Shift+I', init: { key: 'I', ctrlKey: true, altKey: true, shiftKey: true } }
	])('$name is not the Inbox shortcut', ({ init }) => {
		const h = makeHandlers();
		const ev = makeEvent(init);
		handleGlobalKeydown(ev, h);
		expect(h.goToInbox).not.toHaveBeenCalled();
		expect(ev.defaultPrevented).toBe(false);
	});

	it('Ctrl+Y goes to the workspace pane and consumes the key', () => {
		const h = makeHandlers();
		const ev = makeEvent({ key: 'y', ctrlKey: true, code: 'KeyY' });
		handleGlobalKeydown(ev, h);
		expect(h.goToPane).toHaveBeenCalledOnce();
		expect(ev.defaultPrevented).toBe(true);
	});

	it('Ctrl+Y follows the letter, not the key position, so the Czech layout works', () => {
		// On QWERTZ the key that types y sits where QWERTY has z.
		const h = makeHandlers();
		handleGlobalKeydown(makeEvent({ key: 'y', ctrlKey: true, code: 'KeyZ' }), h);
		expect(h.goToPane).toHaveBeenCalledOnce();
	});

	it('Ctrl+Y in a text field stays Redo', () => {
		const h = makeHandlers();
		const input = document.createElement('input');
		document.body.appendChild(input);
		const ev = makeEvent({ key: 'y', ctrlKey: true, code: 'KeyY' });
		Object.defineProperty(ev, 'target', { value: input });
		handleGlobalKeydown(ev, h);
		document.body.removeChild(input);
		expect(h.goToPane).not.toHaveBeenCalled();
		expect(ev.defaultPrevented).toBe(false);
	});

	it('Ctrl+M synchronises and consumes the key, with or without a message open', () => {
		for (const isMessageOpen of [() => false, () => true]) {
			const h = makeHandlers({ isMessageOpen });
			const ev = makeEvent({ key: 'm', ctrlKey: true, code: 'KeyM' });
			handleGlobalKeydown(ev, h);
			expect(h.syncMail).toHaveBeenCalledOnce();
			expect(ev.defaultPrevented).toBe(true);
		}
	});

	it('Ctrl+M synchronises from a text field too, as a window-level command', () => {
		// Nothing in the app types or edits with Ctrl+M, and a cursor left in the
		// search box should not swallow Outlook's Send/Receive.
		const h = makeHandlers();
		const input = document.createElement('textarea');
		document.body.appendChild(input);
		const ev = makeEvent({ key: 'm', ctrlKey: true, code: 'KeyM' });
		Object.defineProperty(ev, 'target', { value: input });
		handleGlobalKeydown(ev, h);
		document.body.removeChild(input);
		expect(h.syncMail).toHaveBeenCalledOnce();
		expect(ev.defaultPrevented).toBe(true);
	});

	it('Ctrl+M leaves the key to the open palette', () => {
		const h = makeHandlers({ isPaletteOpen: () => true });
		handleGlobalKeydown(makeEvent({ key: 'm', ctrlKey: true, code: 'KeyM' }), h);
		expect(h.syncMail).not.toHaveBeenCalled();
	});

	it.each([
		{ name: 'M alone', init: { key: 'm', code: 'KeyM' } },
		{ name: 'Ctrl+Shift+M', init: { key: 'M', ctrlKey: true, shiftKey: true, code: 'KeyM' } },
		{ name: 'Ctrl+Alt+M', init: { key: 'm', ctrlKey: true, altKey: true, code: 'KeyM' } }
	])('$name is not the sync shortcut', ({ init }) => {
		const h = makeHandlers();
		const ev = makeEvent(init);
		handleGlobalKeydown(ev, h);
		expect(h.syncMail).not.toHaveBeenCalled();
		expect(ev.defaultPrevented).toBe(false);
	});
});

describe('handleGlobalKeydown — message actions', () => {
	function openMessageHandlers(
		overrides: Partial<GlobalShortcutHandlers> = {}
	): GlobalShortcutHandlers {
		return makeHandlers({ isMessageOpen: () => true, ...overrides });
	}

	it('Ctrl+R replies and prevents the default (reload)', () => {
		const h = openMessageHandlers();
		const ev = makeEvent({ key: 'r', ctrlKey: true });
		const prevent = vi.spyOn(ev, 'preventDefault');
		handleGlobalKeydown(ev, h);
		expect(h.reply).toHaveBeenCalledOnce();
		expect(h.replyAll).not.toHaveBeenCalled();
		expect(prevent).toHaveBeenCalled();
	});

	it('Ctrl+Shift+R replies to all', () => {
		const h = openMessageHandlers();
		handleGlobalKeydown(makeEvent({ key: 'r', ctrlKey: true, shiftKey: true }), h);
		expect(h.replyAll).toHaveBeenCalledOnce();
		expect(h.reply).not.toHaveBeenCalled();
	});

	it('Ctrl+F forwards and prevents the default (find)', () => {
		const h = openMessageHandlers();
		const ev = makeEvent({ key: 'f', ctrlKey: true });
		const prevent = vi.spyOn(ev, 'preventDefault');
		handleGlobalKeydown(ev, h);
		expect(h.forward).toHaveBeenCalledOnce();
		expect(prevent).toHaveBeenCalled();
	});

	it('Ctrl+P prints and prevents the default (the webview print dialog)', () => {
		const h = openMessageHandlers();
		const ev = makeEvent({ key: 'p', ctrlKey: true });
		const prevent = vi.spyOn(ev, 'preventDefault');
		handleGlobalKeydown(ev, h);
		expect(h.printOpenMessage).toHaveBeenCalledOnce();
		expect(prevent).toHaveBeenCalled();
	});

	it('Ctrl+P with no message open and nothing ticked prints nothing and says so', () => {
		// Printing is an action on a message. Printing the screen instead put a
		// folder list, a contact list or a settings page on paper, and a silent
		// no-op would leave a screen-reader user wondering whether the key landed.
		const h = makeHandlers();
		const ev = makeEvent({ key: 'p', ctrlKey: true });
		const prevent = vi.spyOn(ev, 'preventDefault');
		handleGlobalKeydown(ev, h);
		expect(h.printOpenMessage).not.toHaveBeenCalled();
		expect(h.announceNothingToPrint).toHaveBeenCalledOnce();
		expect(prevent).toHaveBeenCalled();
	});

	it('Ctrl+P prints the open message when focus is in it, even with rows ticked', () => {
		const h = openMessageHandlers({
			isFocusInOpenMessage: () => true,
			hasPrintableSelection: () => true
		});
		handleGlobalKeydown(makeEvent({ key: 'p', ctrlKey: true }), h);
		expect(h.printOpenMessage).toHaveBeenCalledOnce();
		expect(h.printSelection).not.toHaveBeenCalled();
	});

	it('Ctrl+P prints the ticked rows when focus is outside the open message', () => {
		// Focus in the list: the ticked rows are what the reader is working with.
		const h = openMessageHandlers({ hasPrintableSelection: () => true });
		handleGlobalKeydown(makeEvent({ key: 'p', ctrlKey: true }), h);
		expect(h.printSelection).toHaveBeenCalledOnce();
		expect(h.printOpenMessage).not.toHaveBeenCalled();
	});

	it('Ctrl+P prints the ticked rows with no message open', () => {
		const h = makeHandlers({ hasPrintableSelection: () => true });
		handleGlobalKeydown(makeEvent({ key: 'p', ctrlKey: true }), h);
		expect(h.printSelection).toHaveBeenCalledOnce();
		expect(h.announceNothingToPrint).not.toHaveBeenCalled();
	});

	it('Ctrl+P falls back to the open message when nothing is ticked, wherever focus is', () => {
		const h = openMessageHandlers();
		handleGlobalKeydown(makeEvent({ key: 'p', ctrlKey: true }), h);
		expect(h.printOpenMessage).toHaveBeenCalledOnce();
	});

	it('Ctrl+P prints from a text field too, as a window-level command', () => {
		// Same reasoning as Ctrl+N and the workspace digits: printing is not
		// typing, so a cursor left in the search box while a message is open
		// must not swallow it.
		const h = openMessageHandlers();
		const field = document.createElement('input');
		document.body.append(field);
		const ev = makeEvent({ key: 'p', ctrlKey: true });
		Object.defineProperty(ev, 'target', { value: field });
		handleGlobalKeydown(ev, h);
		expect(h.printOpenMessage).toHaveBeenCalledOnce();
		field.remove();
	});

	it('Ctrl+Shift+G toggles the flag', () => {
		const h = openMessageHandlers();
		handleGlobalKeydown(makeEvent({ key: 'g', ctrlKey: true, shiftKey: true }), h);
		expect(h.toggleFlag).toHaveBeenCalledOnce();
	});

	it('Ctrl+Shift+W goes to the blocked-images offer and consumes the key', () => {
		const h = openMessageHandlers();
		const ev = makeEvent({ key: 'W', ctrlKey: true, shiftKey: true });
		const prevent = vi.spyOn(ev, 'preventDefault');
		handleGlobalKeydown(ev, h);
		expect(h.goToRemoteImageOffer).toHaveBeenCalledOnce();
		expect(prevent).toHaveBeenCalled();
	});

	it('Ctrl+W without Shift is not the blocked-images key', () => {
		const h = openMessageHandlers();
		const ev = makeEvent({ key: 'w', ctrlKey: true });
		handleGlobalKeydown(ev, h);
		expect(h.goToRemoteImageOffer).not.toHaveBeenCalled();
		expect(ev.defaultPrevented).toBe(false);
	});

	it('Ctrl+Shift+W does nothing with no message open', () => {
		const h = makeHandlers();
		const ev = makeEvent({ key: 'W', ctrlKey: true, shiftKey: true });
		handleGlobalKeydown(ev, h);
		expect(h.goToRemoteImageOffer).not.toHaveBeenCalled();
		expect(ev.defaultPrevented).toBe(false);
	});

	it('Ctrl+Q asks for read and consumes the key', () => {
		const h = openMessageHandlers();
		const ev = makeEvent({ key: 'q', ctrlKey: true });
		const prevent = vi.spyOn(ev, 'preventDefault');
		handleGlobalKeydown(ev, h);
		expect(h.setSeen).toHaveBeenCalledWith(true);
		expect(prevent).toHaveBeenCalled();
	});

	it('Ctrl+U asks for unread and prevents the default (view-source)', () => {
		const h = openMessageHandlers();
		const ev = makeEvent({ key: 'u', ctrlKey: true });
		const prevent = vi.spyOn(ev, 'preventDefault');
		handleGlobalKeydown(ev, h);
		expect(h.setSeen).toHaveBeenCalledWith(false);
		expect(prevent).toHaveBeenCalled();
	});

	it('asks for the state the key names without consulting the message', () => {
		/*
		 * The handler has no way to look at the message's flag any more, which is
		 * the point: it used to, and opening a message marks it read through a
		 * request that sets that flag only once it returns — so Ctrl+U pressed in
		 * that window read "already unread" and was dropped without a sound.
		 */
		const h = openMessageHandlers();
		handleGlobalKeydown(makeEvent({ key: 'u', ctrlKey: true }), h);
		handleGlobalKeydown(makeEvent({ key: 'u', ctrlKey: true }), h);
		expect((h.setSeen as Mock).mock.calls).toEqual([[false], [false]]);
	});

	it('Delete deletes the open message', () => {
		const h = openMessageHandlers();
		handleGlobalKeydown(makeEvent({ key: 'Delete' }), h);
		expect(h.deleteMessage).toHaveBeenCalledOnce();
	});

	it('a held Delete deletes once and swallows the repeats', () => {
		// As with Backspace below: a repeat must not take the message after this one.
		const h = openMessageHandlers();
		handleGlobalKeydown(makeEvent({ key: 'Delete' }), h);
		const repeat = makeEvent({ key: 'Delete', repeat: true });
		handleGlobalKeydown(repeat, h);
		expect(h.deleteMessage).toHaveBeenCalledOnce();
		expect(repeat.defaultPrevented).toBe(true);
	});

	it('Backspace archives the open message and consumes the key', () => {
		const h = openMessageHandlers();
		const ev = makeEvent({ key: 'Backspace' });
		handleGlobalKeydown(ev, h);
		expect(h.archiveMessage).toHaveBeenCalledOnce();
		expect(h.deleteMessage).not.toHaveBeenCalled();
		expect(ev.defaultPrevented).toBe(true);
	});

	it.each([
		{ name: 'Shift+Backspace', init: { key: 'Backspace', shiftKey: true } },
		{ name: 'Ctrl+Backspace', init: { key: 'Backspace', ctrlKey: true } },
		{ name: 'Alt+Backspace', init: { key: 'Backspace', altKey: true } }
	])('$name does not archive', ({ init }) => {
		const h = openMessageHandlers();
		const ev = makeEvent(init);
		handleGlobalKeydown(ev, h);
		expect(h.archiveMessage).not.toHaveBeenCalled();
		expect(ev.defaultPrevented).toBe(false);
	});

	it('a held Backspace archives once and swallows the repeats', () => {
		// The neighbour opens after the first archive; a repeat must not take it too.
		const h = openMessageHandlers();
		handleGlobalKeydown(makeEvent({ key: 'Backspace' }), h);
		const repeat = makeEvent({ key: 'Backspace', repeat: true });
		handleGlobalKeydown(repeat, h);
		expect(h.archiveMessage).toHaveBeenCalledOnce();
		expect(repeat.defaultPrevented).toBe(true);
	});

	it('Backspace in a text field deletes a character, not the message', () => {
		// The search box stays focusable while a message is open.
		const h = openMessageHandlers();
		const input = document.createElement('input');
		document.body.appendChild(input);
		const ev = makeEvent({ key: 'Backspace' });
		Object.defineProperty(ev, 'target', { value: input });
		handleGlobalKeydown(ev, h);
		document.body.removeChild(input);
		expect(h.archiveMessage).not.toHaveBeenCalled();
		expect(ev.defaultPrevented).toBe(false);
	});

	it('does nothing when no message is open', () => {
		const h = makeHandlers(); // getMessageShortcutContext → null
		handleGlobalKeydown(makeEvent({ key: 'r', ctrlKey: true }), h);
		handleGlobalKeydown(makeEvent({ key: 'Delete' }), h);
		handleGlobalKeydown(makeEvent({ key: 'Backspace' }), h);
		expect(h.reply).not.toHaveBeenCalled();
		expect(h.deleteMessage).not.toHaveBeenCalled();
		expect(h.archiveMessage).not.toHaveBeenCalled();
	});

	it('defers to a closer handler that already called preventDefault', () => {
		const h = openMessageHandlers();
		const ev = makeEvent({ key: 'Delete' });
		ev.preventDefault(); // e.g. the message-list grid handled the focused row
		handleGlobalKeydown(ev, h);
		expect(h.deleteMessage).not.toHaveBeenCalled();
	});

	it('stays out of editable targets', () => {
		const h = openMessageHandlers();
		const input = document.createElement('input');
		document.body.appendChild(input);
		const ev = makeEvent({ key: 'r', ctrlKey: true });
		Object.defineProperty(ev, 'target', { value: input });
		handleGlobalKeydown(ev, h);
		expect(h.reply).not.toHaveBeenCalled();
		document.body.removeChild(input);
	});
});

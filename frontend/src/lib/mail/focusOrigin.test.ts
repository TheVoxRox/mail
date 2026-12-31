// @vitest-environment jsdom
import { beforeEach, describe, expect, it } from 'vitest';
import {
	focusRestoreScope,
	isAnotherListing,
	isFocusElsewhere,
	isFocusUnclaimed,
	userHasMovedOn
} from './focusOrigin.js';

const INBOX = { accountId: 1, folderName: 'INBOX' };

function focus(selector: string): HTMLElement {
	const element = document.querySelector<HTMLElement>(selector);
	if (!element) throw new Error(`No ${selector}`);
	element.focus();
	expect(document.activeElement).toBe(element);
	return element;
}

const list = () => document.querySelector('#list');

beforeEach(() => {
	document.body.innerHTML = `
		<h1 tabindex="-1">INBOX</h1>
		<input id="search" type="search" />
		<a id="folder" href="/">Sent</a>
		<button id="delete">Delete</button>
		<div id="list">
			<div role="row" id="row" tabindex="0"></div>
			<div role="row" id="other-row" tabindex="-1"></div>
		</div>
		<div role="menu"><button id="menu-item">Delete</button></div>
		<div role="alertdialog"><button id="confirm">Delete</button></div>
		<div role="dialog"><input id="palette" /></div>
	`;
});

describe('userHasMovedOn', () => {
	it.each(['#search', '#folder', '#delete', '#palette'])('is true once focus is on %s', (to) => {
		focus('#row');
		const scope = focusRestoreScope(INBOX);
		focus(to);
		expect(userHasMovedOn(scope, list())).toBe(true);
	});

	it('is false while focus is nowhere, where the removed row left it', () => {
		const row = focus('#row');
		const scope = focusRestoreScope(INBOX);
		row.remove();
		expect(document.activeElement).toBe(document.body);
		expect(userHasMovedOn(scope, list())).toBe(false);
	});

	it('is false on what had focus when the action began', () => {
		focus('#delete');
		const scope = focusRestoreScope(INBOX);
		expect(userHasMovedOn(scope, list())).toBe(false);
	});

	it('is true on another row of the list, unless the list put focus there', () => {
		for (const from of ['#row', '#delete', '#menu-item']) {
			focus(from);
			const scope = focusRestoreScope(INBOX);
			focus('#other-row');
			expect(userHasMovedOn(scope, list())).toBe(true);
			expect(userHasMovedOn(scope, list(), (row) => row.id === 'other-row')).toBe(false);
		}
	});

	it('is true in a menu or a dialog opened since, also after an action from another one', () => {
		for (const from of ['#row', '#menu-item']) {
			focus(from);
			const scope = focusRestoreScope(INBOX);
			const inside = focus('#confirm');
			expect(userHasMovedOn(scope, list())).toBe(true);
			// Closing, it is about to hand focus back.
			inside.parentElement?.setAttribute('data-state', 'closed');
			expect(userHasMovedOn(scope, list())).toBe(false);
			inside.parentElement?.removeAttribute('data-state');
		}
	});

	it('is false in the menu the action was taken from, while it closes', () => {
		focus('#menu-item');
		const scope = focusRestoreScope(INBOX);
		expect(userHasMovedOn(scope, list())).toBe(false);
	});

	it('is false on the heading the app focuses after a navigation', () => {
		focus('#delete');
		const scope = focusRestoreScope(INBOX);
		focus('h1');
		expect(userHasMovedOn(scope, list())).toBe(false);
	});

	it('is false on the control a closing menu or dialog hands focus back to', () => {
		for (const from of ['#menu-item', '#confirm']) {
			focus(from);
			const scope = focusRestoreScope(INBOX);
			focus('#delete');
			expect(userHasMovedOn(scope, list())).toBe(false);
		}
	});

	it('is true in a text field even after a menu, where typing would be lost', () => {
		focus('#menu-item');
		const scope = focusRestoreScope(INBOX);
		focus('#search');
		expect(userHasMovedOn(scope, list())).toBe(true);
	});

	it('is false for a request without a scope', () => {
		focus('#search');
		expect(userHasMovedOn(undefined, list())).toBe(false);
	});
});

describe('isAnotherListing', () => {
	it('compares the account and the folder', () => {
		const scope = focusRestoreScope(INBOX);
		expect(isAnotherListing(scope, { ...INBOX })).toBe(false);
		expect(isAnotherListing(scope, { ...INBOX, folderName: 'Sent' })).toBe(true);
		expect(isAnotherListing(scope, { ...INBOX, accountId: 2 })).toBe(true);
	});

	it('is false when either side is unknown', () => {
		expect(isAnotherListing(focusRestoreScope(null), INBOX)).toBe(false);
		expect(isAnotherListing(focusRestoreScope(INBOX), null)).toBe(false);
		expect(isAnotherListing(undefined, INBOX)).toBe(false);
	});
});

describe('isFocusElsewhere', () => {
	it.each(['#search', '#folder', '#delete', '#palette'])('is true on %s', (at) => {
		focus(at);
		expect(isFocusElsewhere(list())).toBe(true);
	});

	it.each(['#row', '#other-row', 'h1'])('is false on %s, where the app puts it', (at) => {
		focus(at);
		expect(isFocusElsewhere(list())).toBe(false);
	});

	it('is false while focus is nowhere', () => {
		focus('#row').remove();
		expect(isFocusElsewhere(list())).toBe(false);
	});
});

describe('isFocusUnclaimed', () => {
	it('is true while focus is nowhere, with a scope and without', () => {
		const scope = focusRestoreScope(INBOX);
		expect(isFocusUnclaimed(scope, list())).toBe(true);
		expect(isFocusUnclaimed(undefined, list())).toBe(true);
	});

	it('is true on the heading a navigation parks focus on, when the scope tells it apart', () => {
		const button = focus('#delete');
		const scope = focusRestoreScope(INBOX);
		button.remove();
		focus('h1');
		expect(isFocusUnclaimed(scope, list())).toBe(true);
		expect(isFocusUnclaimed(undefined, list())).toBe(false);
	});

	it('is false on the control the action began at, while that is still there', () => {
		focus('#delete');
		expect(isFocusUnclaimed(focusRestoreScope(INBOX), list())).toBe(false);
	});

	it.each(['#search', '#folder', '#other-row'])('is false once the user is on %s', (to) => {
		focus('#row');
		const scope = focusRestoreScope(INBOX);
		focus(to);
		expect(isFocusUnclaimed(scope, list())).toBe(false);
	});
});

// @vitest-environment jsdom
import { afterEach, beforeAll, describe, expect, it } from 'vitest';
import {
	claimLandingFocus,
	landingClaimed,
	landingTarget,
	takeLandingClaim
} from './landingFocus.js';

describe('landing focus claim', () => {
	it('is unclaimed until a page claims it', () => {
		takeLandingClaim();
		expect(takeLandingClaim()).toBe(false);
	});

	it('answers a claim once, so the next navigation lands as usual', () => {
		takeLandingClaim();
		claimLandingFocus();
		expect(takeLandingClaim()).toBe(true);
		expect(takeLandingClaim()).toBe(false);
	});

	it('can be looked at without being taken, as the command palette does', () => {
		takeLandingClaim();
		claimLandingFocus();
		expect(landingClaimed()).toBe(true);
		expect(takeLandingClaim()).toBe(true);
		expect(landingClaimed()).toBe(false);
	});
});

describe('landing target', () => {
	beforeAll(() => {
		// jsdom lays nothing out and has no checkVisibility: an element counts as
		// rendered unless it, or an ancestor, is display: none.
		Element.prototype.checkVisibility = function (this: Element) {
			return !this.closest('[style*="display: none"]');
		};
	});

	afterEach(() => {
		document.body.innerHTML = '';
	});

	function renderMain(html: string): HTMLElement {
		document.body.innerHTML = `<nav><h1>Not the page</h1><button autofocus>Rail</button></nav><main id="main-content" tabindex="-1">${html}</main>`;
		return document.getElementById('main-content')!;
	}

	it("is the page's heading, made focusable", () => {
		const main = renderMain('<h1>Contacts</h1><p>text</p>');
		const target = landingTarget();
		expect(target).toBe(main.querySelector('h1'));
		expect(target?.tabIndex).toBe(-1);
	});

	it("is the page's autofocus control ahead of its heading", () => {
		const main = renderMain('<h1>Mail</h1><button autofocus>Add account</button>');
		expect(landingTarget()).toBe(main.querySelector('button'));
	});

	it('is <main> when the page renders no heading', () => {
		const main = renderMain('<h1 style="display: none">Hidden</h1><p>text</p>');
		expect(landingTarget()).toBe(main);
	});

	it('is nothing outside a page with no <main>', () => {
		document.body.innerHTML = '<h1>Boot</h1>';
		expect(landingTarget()).toBeNull();
	});
});

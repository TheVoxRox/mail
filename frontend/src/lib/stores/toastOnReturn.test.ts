// @vitest-environment jsdom
import { get } from 'svelte/store';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { dismissToast, pushToastOnReturn, toasts } from './toasts.js';
import { setToastDismissal } from './uiLayout.js';

const messages = () => get(toasts).map((toast) => toast.message);

describe('a toast that waits for the return to the window', () => {
	beforeEach(() => {
		vi.useFakeTimers();
		setToastDismissal('auto');
	});

	afterEach(() => {
		for (const toast of get(toasts)) dismissToast(toast.id);
		vi.restoreAllMocks();
		vi.useRealTimers();
	});

	it('comes at once when the window has the focus', () => {
		vi.spyOn(document, 'hasFocus').mockReturnValue(true);
		pushToastOnReturn('Account added');
		expect(messages()).toEqual(['Account added']);
	});

	it.each(['focus', 'keydown', 'pointerdown'])(
		'comes once after a %s, with its full time',
		(name) => {
			vi.spyOn(document, 'hasFocus').mockReturnValue(false);
			pushToastOnReturn('Account added', { ttl: 5000 });
			vi.advanceTimersByTime(60_000);
			expect(messages()).toEqual([]);

			window.dispatchEvent(new Event(name));
			window.dispatchEvent(new Event('focus'));
			vi.advanceTimersByTime(1000);
			expect(messages()).toEqual(['Account added']);
			vi.advanceTimersByTime(4999);
			expect(messages()).toEqual(['Account added']);
			vi.advanceTimersByTime(1);
			expect(messages()).toEqual([]);
		}
	);
});

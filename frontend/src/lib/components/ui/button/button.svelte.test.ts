import { afterEach, describe, expect, it, vi } from 'vitest';
import { createRawSnippet, flushSync, mount, unmount } from 'svelte';
import { Button } from './index.js';

/*
 * A busy or unavailable button is aria-disabled, never disabled (#1055): a
 * focused element that turns disabled drops its focus to <body>. Button is
 * what refuses the press then, so a call site needs no guard of its own.
 */

let component: ReturnType<typeof mount> | null = null;

afterEach(() => {
	if (component) void unmount(component);
	component = null;
	document.body.innerHTML = '';
});

const label = createRawSnippet(() => ({ render: () => '<span>Save</span>' }));

function render(target: HTMLElement, props: Record<string, unknown>): HTMLButtonElement {
	component = mount(Button, { target, props: { children: label, ...props } });
	flushSync();
	return target.querySelector('button')!;
}

describe('Button', () => {
	it('refuses a press while aria-disabled, and stays enabled and focusable', () => {
		const onclick = vi.fn();
		const target = document.createElement('div');
		document.body.append(target);
		const button = render(target, { onclick, 'aria-disabled': true });

		button.focus();
		button.click();

		expect(onclick).not.toHaveBeenCalled();
		expect(button.getAttribute('aria-disabled')).toBe('true');
		expect(button.disabled).toBe(false);
		expect(document.activeElement).toBe(button);
	});

	it('passes a press through when aria-disabled is false, and drops the attribute', () => {
		const onclick = vi.fn();
		const target = document.createElement('div');
		document.body.append(target);
		const button = render(target, { onclick, 'aria-disabled': false });

		button.click();

		expect(onclick).toHaveBeenCalledOnce();
		expect(button.hasAttribute('aria-disabled')).toBe(false);
	});

	it('takes the string form of aria-disabled as well', () => {
		const onclick = vi.fn();
		const target = document.createElement('div');
		document.body.append(target);
		const button = render(target, { onclick, 'aria-disabled': 'true' });

		button.click();

		expect(onclick).not.toHaveBeenCalled();
	});

	it('keeps an aria-disabled submit button from submitting its form', () => {
		const form = document.createElement('form');
		const onsubmit = vi.fn((event: Event) => event.preventDefault());
		form.addEventListener('submit', onsubmit);
		document.body.append(form);
		const button = render(form, { type: 'submit', 'aria-disabled': true });

		button.click();

		expect(onsubmit).not.toHaveBeenCalled();
	});

	it('submits its form when available', () => {
		const form = document.createElement('form');
		const onsubmit = vi.fn((event: Event) => event.preventDefault());
		form.addEventListener('submit', onsubmit);
		document.body.append(form);
		const button = render(form, { type: 'submit' });

		button.click();

		expect(onsubmit).toHaveBeenCalledOnce();
	});
});

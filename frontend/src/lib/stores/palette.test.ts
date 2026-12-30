// @vitest-environment jsdom
import { afterEach, describe, expect, it, vi } from 'vitest';
import { get } from 'svelte/store';
import {
	closePalette,
	closePaletteOnto,
	openPalette,
	paletteCloseAutoFocus,
	paletteOpen
} from './palette.js';

vi.mock('$app/env', () => ({
	browser: true,
	dev: false,
	building: false,
	version: 'test'
}));

function mountButton(): HTMLButtonElement {
	const button = document.createElement('button');
	document.body.appendChild(button);
	return button;
}

async function flushFocusRestore(): Promise<void> {
	// closePalette restores focus in a queueMicrotask; one awaited microtask
	// later the restore has run.
	await Promise.resolve();
}

afterEach(async () => {
	// Closed without moving focus, and with nothing left for the next test.
	closePaletteOnto(() => null);
	paletteCloseAutoFocus(new Event('focusScope.onCloseAutoFocus', { cancelable: true }));
	await flushFocusRestore();
	document.body.innerHTML = '';
});

describe('palette store', () => {
	it('open/close toggles the store', () => {
		expect(get(paletteOpen)).toBe(false);
		openPalette();
		expect(get(paletteOpen)).toBe(true);
		closePalette();
		expect(get(paletteOpen)).toBe(false);
	});

	it('closePalette restores focus to the element focused before opening', async () => {
		const button = mountButton();
		button.focus();

		openPalette();
		closePalette();
		await flushFocusRestore();

		expect(document.activeElement).toBe(button);
	});

	it('re-invoking openPalette while open keeps the original focus target', async () => {
		const button = mountButton();
		const paletteInput = document.createElement('input');
		document.body.appendChild(paletteInput);

		button.focus();
		openPalette();
		// The palette autofocuses its input; a second Ctrl+K arrives now.
		paletteInput.focus();
		openPalette();

		closePalette();
		await flushFocusRestore();

		expect(document.activeElement).toBe(button);
	});

	it('onUnmount leaves focus alone at once and clears the memory', async () => {
		const button = mountButton();
		const other = mountButton();

		button.focus();
		openPalette();
		other.focus();
		closePalette({ returnFocus: 'onUnmount' });
		await flushFocusRestore();

		expect(document.activeElement).toBe(other);

		// The stale target must not leak into a later close cycle.
		closePalette();
		await flushFocusRestore();
		expect(document.activeElement).toBe(other);
	});

	it('skips the restore when the remembered element left the DOM', async () => {
		const button = mountButton();
		button.focus();

		openPalette();
		button.remove();
		closePalette();
		await flushFocusRestore();

		expect(document.activeElement).not.toBe(button);
	});

	describe('the dialog close', () => {
		const closeEvent = () => new Event('focusScope.onCloseAutoFocus', { cancelable: true });

		it('hands focus to the element closePalette chose, in place of bits-ui', async () => {
			const button = mountButton();
			const paletteInput = document.createElement('input');
			document.body.appendChild(paletteInput);
			button.focus();
			openPalette();
			paletteInput.focus();
			closePalette();
			await flushFocusRestore();
			// bits-ui's own move would have gone to the input it saw focused first.
			paletteInput.focus();

			const event = closeEvent();
			paletteCloseAutoFocus(event);

			expect(event.defaultPrevented).toBe(true);
			expect(document.activeElement).toBe(button);
		});

		it('still returns focus for a command that runs after the close', async () => {
			// onUnmount skips the immediate restore only. The command
			// runs once the dialog is gone and starts from where the palette was
			// opened, as it did when bits-ui made this move: printing relies on it.
			const button = mountButton();
			const paletteInput = document.createElement('input');
			document.body.appendChild(paletteInput);
			button.focus();
			openPalette();
			paletteInput.focus();
			closePalette({ returnFocus: 'onUnmount' });
			await flushFocusRestore();
			expect(document.activeElement).toBe(paletteInput);

			const event = closeEvent();
			paletteCloseAutoFocus(event);

			expect(event.defaultPrevented).toBe(true);
			expect(document.activeElement).toBe(button);
		});

		it('gives focus to the landing of a page a command opened, asked as it unmounts', async () => {
			// The new page's choice is asked for only now: until the dialog's
			// focus trap is gone, focus the page gives is taken back (#1153).
			const button = mountButton();
			const paletteInput = document.createElement('input');
			const heading = document.createElement('h1');
			heading.tabIndex = -1;
			document.body.append(paletteInput, heading);
			button.focus();
			openPalette();
			paletteInput.focus();
			const landing = vi.fn(() => heading);
			closePaletteOnto(landing);
			await flushFocusRestore();
			expect(get(paletteOpen)).toBe(false);
			expect(landing).not.toHaveBeenCalled();
			expect(document.activeElement).toBe(paletteInput);

			const event = closeEvent();
			paletteCloseAutoFocus(event);

			expect(event.defaultPrevented).toBe(true);
			expect(landing).toHaveBeenCalledTimes(1);
			expect(document.activeElement).toBe(heading);
		});

		it('gives nothing back to the element Ctrl+K was pressed on after a page command', async () => {
			// The element left with the old page, and focus given to it while it
			// was about to go was announced as a heading with no name (#1150). A
			// page that places focus itself has the landing give none.
			const button = mountButton();
			const paletteInput = document.createElement('input');
			document.body.appendChild(paletteInput);
			button.focus();
			openPalette();
			paletteInput.focus();
			closePaletteOnto(() => null);
			await flushFocusRestore();
			expect(document.activeElement).toBe(paletteInput);

			const event = closeEvent();
			paletteCloseAutoFocus(event);

			expect(event.defaultPrevented).toBe(true);
			expect(document.activeElement).toBe(paletteInput);

			// Nor does a later close: the palette has forgotten the element.
			closePalette();
			await flushFocusRestore();
			paletteCloseAutoFocus(closeEvent());
			expect(document.activeElement).toBe(paletteInput);
		});

		it('offers the landing the element Ctrl+K was pressed on, for a command that opened no page', async () => {
			const button = mountButton();
			const paletteInput = document.createElement('input');
			document.body.appendChild(paletteInput);
			button.focus();
			openPalette();
			paletteInput.focus();
			closePaletteOnto((opener) => opener);
			await flushFocusRestore();
			expect(document.activeElement).toBe(paletteInput);

			paletteCloseAutoFocus(closeEvent());

			expect(document.activeElement).toBe(button);
		});

		it('a later close does not reuse the landing of a page command', async () => {
			const button = mountButton();
			const heading = document.createElement('h1');
			heading.tabIndex = -1;
			document.body.appendChild(heading);
			openPalette();
			closePaletteOnto(() => heading);

			button.focus();
			openPalette();
			closePalette();
			await flushFocusRestore();
			paletteCloseAutoFocus(closeEvent());

			expect(document.activeElement).toBe(button);
		});

		it('goes to the row the list is on when the element left the DOM, else to the heading', async () => {
			document.body.innerHTML = `
				<main id="main-content">
					<h1>Inbox</h1>
					<div role="grid">
						<div role="row"><a data-cell-target tabindex="-1">deleted</a></div>
						<div role="row"><a data-cell-target tabindex="0">next</a></div>
					</div>
				</main>
				<div role="dialog"><input /></div>`;
			const [deleted, next] = document.querySelectorAll<HTMLElement>('a');
			const heading = document.querySelector('h1');
			if (heading) heading.checkVisibility = () => true;
			for (const [grid, landing] of [
				[true, next],
				[false, heading]
			] as const) {
				if (!grid) document.querySelector('main')?.append(deleted);
				deleted.focus();
				openPalette();
				document.querySelector('input')?.focus();
				deleted.remove();
				if (!grid) document.querySelector('[role="grid"]')?.remove();
				closePalette();
				await flushFocusRestore();
				paletteCloseAutoFocus(closeEvent());

				expect(document.activeElement).toBe(landing);
			}
		});

		it('leaves focus where a command put it when the element left the DOM before the close', async () => {
			document.body.innerHTML = `
				<main id="main-content">
					<div role="grid"><a data-cell-target tabindex="0">next</a></div>
				</main>`;
			const button = mountButton();
			const other = mountButton();
			document.querySelector('main')?.append(button);
			button.focus();
			openPalette();
			button.remove();
			closePalette();
			await flushFocusRestore();
			other.focus();

			paletteCloseAutoFocus(closeEvent());

			expect(document.activeElement).toBe(other);
		});

		it('moves nothing when the element left the DOM and focus has a place', async () => {
			const button = mountButton();
			const other = mountButton();
			button.focus();
			openPalette();
			closePalette();
			await flushFocusRestore();
			button.remove();
			other.focus();

			paletteCloseAutoFocus(closeEvent());

			expect(document.activeElement).toBe(other);
		});
	});
});

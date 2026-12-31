// @vitest-environment jsdom
import { afterEach, describe, expect, it, vi } from 'vitest';
import { installFileDialogFocus } from './fileDialogFocus.js';

const removers: Array<() => void> = [];

afterEach(() => {
	removers.splice(0).forEach((remove) => remove());
	document.body.replaceChildren();
	vi.restoreAllMocks();
});

function install(options: { shell?: boolean; setFocus?: () => Promise<void> } = {}) {
	const setFocus = vi.fn(options.setFocus ?? (() => Promise.resolve()));
	const remove = installFileDialogFocus(window, {
		hasNativeShell: () => options.shell ?? true,
		getCurrentWebview: () => ({ setFocus })
	});
	removers.push(remove);
	return { setFocus, remove };
}

function input(type: string): HTMLInputElement {
	const element = document.createElement('input');
	element.type = type;
	document.body.append(element);
	return element;
}

describe('installFileDialogFocus', () => {
	it.each(['change', 'cancel'])('takes focus back once a file dialog ends in %s', (type) => {
		const { setFocus } = install();

		input('file').dispatchEvent(new Event(type, { bubbles: true }));

		expect(setFocus).toHaveBeenCalledTimes(1);
	});

	it('hears a hidden input whose event stops on the way', () => {
		const { setFocus } = install();
		const file = input('file');
		file.hidden = true;
		file.addEventListener('change', (event) => event.stopPropagation());

		file.dispatchEvent(new Event('change', { bubbles: true }));

		expect(setFocus).toHaveBeenCalledTimes(1);
	});

	it('leaves the events of everything else alone', () => {
		const { setFocus } = install();

		input('checkbox').dispatchEvent(new Event('change', { bubbles: true }));
		const dialog = document.createElement('dialog');
		document.body.append(dialog);
		dialog.dispatchEvent(new Event('cancel'));

		expect(setFocus).not.toHaveBeenCalled();
	});

	it('does nothing in a browser, which returns the focus itself', () => {
		const { setFocus } = install({ shell: false });

		input('file').dispatchEvent(new Event('change', { bubbles: true }));

		expect(setFocus).not.toHaveBeenCalled();
	});

	it('says in the console that the shell refused', async () => {
		const warn = vi.spyOn(console, 'warn').mockImplementation(() => {});
		install({ setFocus: () => Promise.reject(new Error('denied')) });

		input('file').dispatchEvent(new Event('change', { bubbles: true }));

		await vi.waitFor(() => expect(warn).toHaveBeenCalledTimes(1));
	});

	it('stops listening once removed', () => {
		const { setFocus, remove } = install();
		remove();

		input('file').dispatchEvent(new Event('change', { bubbles: true }));

		expect(setFocus).not.toHaveBeenCalled();
	});
});

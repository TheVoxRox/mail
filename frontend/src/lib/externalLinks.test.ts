// @vitest-environment jsdom
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

const { openUrl, native, pushToast } = vi.hoisted(() => ({
	openUrl: vi.fn<(url: string) => Promise<void>>(),
	native: vi.fn(() => true),
	pushToast: vi.fn()
}));
vi.mock('@tauri-apps/plugin-opener', () => ({ openUrl }));
vi.mock('#lib/nativeShell.js', () => ({ hasNativeShell: native }));
vi.mock('#lib/stores/toasts.js', () => ({ pushToast }));

import { installExternalLinkHandler } from './externalLinks.js';

let remove: () => void;
/** Stands for the listener tauri-plugin-shell injects on the body. */
const shellListener = vi.fn();

beforeEach(() => {
	openUrl.mockReset().mockResolvedValue();
	native.mockReturnValue(true);
	pushToast.mockReset();
	shellListener.mockReset();
	document.body.addEventListener('click', shellListener);
	remove = installExternalLinkHandler();
});

afterEach(() => {
	remove();
	document.body.removeEventListener('click', shellListener);
	document.body.replaceChildren();
});

function click(href: string, target = '_blank'): MouseEvent {
	const anchor = document.createElement('a');
	anchor.href = href;
	if (target) anchor.target = target;
	const label = document.createElement('span');
	anchor.append(label);
	document.body.append(anchor);
	const event = new MouseEvent('click', { bubbles: true, cancelable: true });
	label.dispatchEvent(event);
	return event;
}

describe('installExternalLinkHandler', () => {
	it('opens a link meant for another window, ahead of the shell plugin', async () => {
		const event = click('https://example.com/releases');

		expect(event.defaultPrevented).toBe(true);
		expect(shellListener).not.toHaveBeenCalled();
		await vi.waitFor(() => expect(openUrl).toHaveBeenCalledWith('https://example.com/releases'));
		expect(pushToast).not.toHaveBeenCalled();
	});

	it('says so when the link could not be opened', async () => {
		vi.spyOn(console, 'warn').mockImplementation(() => {});
		openUrl.mockRejectedValue(new Error('denied'));

		click('https://example.com/releases');

		await vi.waitFor(() =>
			expect(pushToast).toHaveBeenCalledWith(expect.any(String), { tone: 'error' })
		);
	});

	it.each([
		['a link inside the app', '/mail', ''],
		['a scheme nothing else is given', 'file:///C:/Windows', '_blank']
	])('leaves %s alone', (_label, href, target) => {
		// jsdom would try to follow the link once nothing cancels the click.
		document.body.addEventListener('click', (event) => event.preventDefault(), { once: true });

		click(href, target);

		expect(shellListener).toHaveBeenCalled();
		expect(openUrl).not.toHaveBeenCalled();
	});

	it('leaves the link to the browser when no shell stands behind the page', () => {
		native.mockReturnValue(false);

		expect(click('https://example.com/releases').defaultPrevented).toBe(false);
	});
});

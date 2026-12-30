import { get } from 'svelte/store';
import { _ } from '#lib/i18n/index.js';
import { hasNativeShell } from '#lib/nativeShell.js';
import { pushToast } from '#lib/stores/toasts.js';

/** Every scheme handed to another application. capabilities/default.json grants the same four. */
export const EXTERNAL_LINK_PROTOCOLS: ReadonlySet<string> = new Set([
	'http:',
	'https:',
	'mailto:',
	'tel:'
]);

/** Opens an address in the application Windows has for it, the browser for a web page. */
export async function openExternalUrl(url: string): Promise<void> {
	const { openUrl } = await import('@tauri-apps/plugin-opener');
	await openUrl(url);
}

/**
 * Opens the app's own `target="_blank"` links in the browser.
 *
 * tauri-plugin-shell, kept for the sidecar, puts a click listener on `<body>`
 * that takes every such link, cancels the click and calls the plugin's `open`.
 * That command is deprecated and no longer granted, so left to it the links do
 * nothing, and the listener cannot be switched off. This one runs before it, in
 * the capture phase on the window, and stops the event there. The opener plugin
 * has a listener of its own, but it stands down on a click already cancelled,
 * so lib.rs leaves it out.
 *
 * A link in a message body never comes here: it is in a frame, and
 * MessageContent opens what the frame's forwarder relays.
 */
export function installExternalLinkHandler(target: Window = window): () => void {
	const handler = (event: MouseEvent) => {
		const anchor = (event.target as Element | null)?.closest?.('a[href][target="_blank"]');
		if (!(anchor instanceof HTMLAnchorElement)) return;
		if (!EXTERNAL_LINK_PROTOCOLS.has(anchor.protocol) || !hasNativeShell()) return;
		event.preventDefault();
		event.stopPropagation();
		openExternalUrl(anchor.href).catch((error: unknown) => {
			console.warn('[shell] failed to open a link', error);
			pushToast(get(_)('detail.linkOpenError'), { tone: 'error' });
		});
	};
	target.addEventListener('click', handler, { capture: true });
	return () => target.removeEventListener('click', handler, { capture: true });
}

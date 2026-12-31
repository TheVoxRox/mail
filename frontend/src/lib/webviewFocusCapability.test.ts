import { readFileSync } from 'node:fs';
import { expect, it } from 'vitest';

/*
 * The same shape as eventCapability.test.ts. fileDialogFocus.ts calls the
 * webview's setFocus, which Tauri gates on this permission. Its own suite mocks
 * the call and so passes without the grant, while the shell would deny it and
 * leave the keyboard dead after every file dialog. A file of its own because
 * that suite runs in jsdom, where import.meta.url is no file URL.
 */
it('grants the webview its own focus', () => {
	const capability = JSON.parse(
		readFileSync(new URL('../../src-tauri/capabilities/default.json', import.meta.url), 'utf8')
	) as { permissions: unknown[] };

	expect(capability.permissions).toContain('core:webview:allow-set-webview-focus');
});

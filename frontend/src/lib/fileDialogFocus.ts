import { getCurrentWebview } from '@tauri-apps/api/webview';
import { hasNativeShell } from '#lib/nativeShell.js';

/**
 * Gives the keyboard back to the page when the dialog of an
 * `<input type="file">` closes.
 *
 * The dialog belongs to the native window around the webview, and Windows hands
 * focus back to that window. wry passes it on to WebView2 at that moment, and it
 * does not get there: measured in the shell, the native window keeps the focus
 * and `document.hasFocus()` stays false, after a file was chosen and after
 * Escape alike. The page still has its active element, but no key reaches it
 * until the user switches to another window and back, and a screen reader reads
 * nothing but the title of the window. Asked again once the page hears that the
 * dialog is gone, WebView2 takes the focus and puts it where it was.
 *
 * `change` is a choice, `cancel` is Escape or the same file again; one of them
 * follows every dialog. Listened to on `window` in the capture phase, so every
 * file input is covered, a hidden one opened by a button included, and no
 * handler on the way can keep the event from here.
 *
 * No-op outside the shell: a browser returns the focus itself.
 */
export interface FileDialogFocusDeps {
	hasNativeShell: () => boolean;
	getCurrentWebview: () => { setFocus: () => Promise<void> };
}

const defaultDeps: FileDialogFocusDeps = { hasNativeShell, getCurrentWebview };

export function installFileDialogFocus(
	target: Window = window,
	deps: FileDialogFocusDeps = defaultDeps
): () => void {
	if (!deps.hasNativeShell()) return () => {};

	const takeFocusBack = (event: Event) => {
		if (!(event.target instanceof HTMLInputElement) || event.target.type !== 'file') return;
		deps
			.getCurrentWebview()
			.setFocus()
			.catch((err: unknown) => {
				console.warn('Focus was not returned to the page after a file dialog.', err);
			});
	};
	target.addEventListener('change', takeFocusBack, true);
	target.addEventListener('cancel', takeFocusBack, true);
	return () => {
		target.removeEventListener('change', takeFocusBack, true);
		target.removeEventListener('cancel', takeFocusBack, true);
	};
}

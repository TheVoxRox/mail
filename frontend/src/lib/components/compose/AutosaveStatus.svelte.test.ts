import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';
import { flushSync, mount, unmount } from 'svelte';
import { setLocale } from '#lib/i18n/index.js';
import AutosaveStatus from './AutosaveStatus.svelte';

const { announceMock } = vi.hoisted(() => ({ announceMock: vi.fn<(message: string) => void>() }));
vi.mock('#lib/stores/toasts.js', () => ({ announcePolite: announceMock }));

const FAILED = 'Could not save the draft.';

let component: ReturnType<typeof mount> | null = null;
let status = $state({
	autosaving: false,
	autoSavedAt: null as Date | null,
	autosaveError: '',
	autosaveBlocked: '',
	manualSave: false
});

beforeAll(() => {
	setLocale('en');
});

beforeEach(() => {
	announceMock.mockReset();
	status = {
		autosaving: false,
		autoSavedAt: null,
		autosaveError: '',
		autosaveBlocked: '',
		manualSave: false
	};
});

afterEach(() => {
	if (component) void unmount(component);
	component = null;
	document.body.innerHTML = '';
});

function render(): void {
	component = mount(AutosaveStatus, {
		target: document.body,
		props: {
			get autosaving() {
				return status.autosaving;
			},
			get autoSavedAt() {
				return status.autoSavedAt;
			},
			get autosaveError() {
				return status.autosaveError;
			},
			get autosaveBlocked() {
				return status.autosaveBlocked;
			},
			get manualSave() {
				return status.manualSave;
			}
		}
	});
	flushSync();
}

/** One turn of the autosave queue: it runs, then ends in a save or an error. */
function save(result: Date | string): void {
	status.autosaving = true;
	flushSync();
	if (typeof result === 'string') status.autosaveError = result;
	else {
		status.autoSavedAt = result;
		status.autosaveError = '';
	}
	status.autosaving = false;
	flushSync();
}

const at = (minute: number) => new Date(2026, 11, 1, 8, minute);
const said = () => announceMock.mock.calls.map(([message]) => message);

describe('AutosaveStatus', () => {
	it('says the first save and shows the later ones in silence', () => {
		render();
		expect(said()).toEqual([]);

		save(at(1));
		const first = document.body.textContent.trim();
		save(at(2));

		expect(said()).toEqual([first]);
		expect(document.body.textContent.trim()).not.toBe(first);
	});

	it('says that saving failed once, and that it works again', () => {
		render();
		save(at(1));
		save('refused');
		// The next edit clears the error, and the older save's time shows again.
		status.autosaveError = '';
		flushSync();
		expect(said()).toHaveLength(2);
		save('refused');
		expect(said()).toHaveLength(2);
		expect(said()[1]).toBe(FAILED);

		save(at(5));
		expect(said()).toHaveLength(3);
		expect(said()[2]).toBe(document.body.textContent.trim());
	});

	it('says why it holds off, and not that an older save happened', () => {
		render();
		save(at(1));
		status.autosaveBlocked = 'The subject is too long.';
		flushSync();
		status.autosaveBlocked = '';
		flushSync();

		expect(said().slice(1)).toEqual(['The subject is too long.']);
	});

	it('leaves a save the user asked for to say its own result', () => {
		render();
		status.manualSave = true;
		flushSync();
		status.autoSavedAt = at(1);
		flushSync();
		status.manualSave = false;
		flushSync();
		expect(said()).toEqual([]);
	});

	it('says nothing about a save older than the form', () => {
		status.autoSavedAt = at(1);
		render();
		expect(document.body.textContent).not.toBe('');
		expect(said()).toEqual([]);
	});
});

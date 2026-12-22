// @vitest-environment jsdom
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { get } from 'svelte/store';

/*
 * bootstrap() against mocked phases. What is under test is the sequence, not
 * the phases: every module the boot calls into is a stub, and the boot store
 * is the real one so a test can read what the error view would show. Each test
 * imports a fresh copy, because bootstrap.ts keeps the running attempt in
 * module state.
 */
const {
	ensureSidecarMock,
	initSessionMock,
	readinessMock,
	loadAccountsMock,
	loadClientConfigMock,
	updateCheckMock,
	openStartFolderMock,
	announcePoliteMock
} = vi.hoisted(() => ({
	ensureSidecarMock: vi.fn<() => Promise<void>>(),
	initSessionMock: vi.fn<(options: { signal: AbortSignal }) => Promise<unknown>>(),
	readinessMock: vi.fn<(session: unknown, options?: { signal?: AbortSignal }) => Promise<void>>(
		async () => {}
	),
	loadAccountsMock: vi.fn<(options?: { signal?: AbortSignal }) => Promise<void>>(async () => {}),
	loadClientConfigMock: vi.fn<(options?: { signal?: AbortSignal }) => Promise<void>>(
		async () => {}
	),
	updateCheckMock: vi.fn(async () => {}),
	openStartFolderMock: vi.fn<
		(options: { onWait: () => void; signal: AbortSignal }) => Promise<void>
	>(async () => {}),
	announcePoliteMock: vi.fn()
}));

vi.mock('#lib/backend/sidecar.js', () => ({
	ensureBackendSidecar: ensureSidecarMock,
	restartBackendSidecar: vi.fn(async () => {}),
	usesBackendSidecar: () => true
}));
vi.mock('#lib/stores/session.js', async () => {
	const { writable } = await import('svelte/store');
	return {
		sessionState: writable({ status: 'idle' }),
		initSession: initSessionMock,
		invalidateSession: vi.fn()
	};
});
vi.mock('#lib/stores/accounts.js', async () => {
	const { writable } = await import('svelte/store');
	return { accountsState: writable({ status: 'idle' }), loadAccounts: loadAccountsMock };
});
vi.mock('#lib/stores/clientConfig.js', () => ({ loadClientConfig: loadClientConfigMock }));
vi.mock('#lib/api/readiness.js', () => ({ waitForBackendReadiness: readinessMock }));
vi.mock('#lib/api/clientBootDiagnostics.js', () => ({
	reportClientBootDiagnostics: vi.fn(async () => {})
}));
vi.mock('#lib/stores/commands.js', () => ({ registerDefaultCommands: vi.fn() }));
vi.mock('#lib/stores/notifications.js', () => ({ startNotifications: vi.fn() }));
vi.mock('#lib/tray.js', () => ({ startTray: vi.fn() }));
vi.mock('#lib/updates.js', () => ({ checkForUpdateAndPrompt: updateCheckMock }));
vi.mock('#lib/mail/startFolder.js', () => ({ openStartFolder: openStartFolderMock }));
vi.mock('#lib/stores/toasts.js', () => ({ announcePolite: announcePoliteMock }));
vi.mock('#lib/i18n/index.js', async () => {
	const { readable } = await import('svelte/store');
	return { _: readable((key: string) => key) };
});

async function freshModules() {
	vi.resetModules();
	const bootstrapModule = await import('./bootstrap.js');
	const bootModule = await import('#lib/stores/boot.js');
	return { bootstrap: bootstrapModule.bootstrap, bootState: bootModule.bootState };
}

function installLocalStorageStub(entries: Record<string, string> = {}): void {
	// Same idiom as updates.test.ts: jsdom-via-directive does not always
	// install localStorage on Node 22+, and the boot reads its e2e overrides
	// from there.
	const store = new Map(Object.entries(entries));
	Object.defineProperty(globalThis, 'localStorage', {
		value: {
			getItem: (key: string) => store.get(key) ?? null,
			setItem: (key: string, value: string) => store.set(key, value),
			removeItem: (key: string) => store.delete(key),
			clear: () => store.clear(),
			key: (index: number) => Array.from(store.keys())[index] ?? null,
			get length() {
				return store.size;
			}
		},
		writable: true,
		configurable: true
	});
}

beforeEach(() => {
	installLocalStorageStub();
	ensureSidecarMock.mockReset().mockResolvedValue(undefined);
	initSessionMock.mockReset().mockResolvedValue({ baseUrl: 'http://127.0.0.1:1/api' });
	readinessMock.mockReset().mockResolvedValue(undefined);
	loadAccountsMock.mockReset().mockResolvedValue(undefined);
	loadClientConfigMock.mockReset().mockResolvedValue(undefined);
	updateCheckMock.mockClear();
	openStartFolderMock.mockReset().mockResolvedValue(undefined);
	announcePoliteMock.mockClear();
});

describe('bootstrap — what a screen reader is told (#1162)', () => {
	it('announces nothing of its own on the first start, which the page load already reads', async () => {
		const { bootstrap } = await freshModules();

		await bootstrap();

		expect(announcePoliteMock).not.toHaveBeenCalled();
	});

	it('announces a retry, which swaps the loading view in with no page load to read it', async () => {
		const { bootstrap } = await freshModules();
		await bootstrap();

		await bootstrap({ force: true });

		expect(announcePoliteMock).toHaveBeenCalledExactlyOnceWith('app.loadingApp');
	});

	it('opens the start folder before it is ready, naming the wait only when there is one', async () => {
		const seen: string[] = [];
		const { bootstrap, bootState } = await freshModules();
		openStartFolderMock.mockImplementation(async ({ onWait }) => {
			seen.push(get(bootState).phase);
			onWait();
			seen.push(get(bootState).phase);
		});

		await bootstrap();

		expect(seen).toEqual(['loading-accounts', 'loading-mail']);
		expect(get(bootState).phase).toBe('ready');
	});

	it('hands the start folder the signal it gives up by', async () => {
		installLocalStorageStub({ 'mail.e2e': '1', 'mail.e2e.bootTimeoutMs': '20' });
		let signal: AbortSignal | undefined;
		openStartFolderMock.mockImplementation(async (options) => {
			signal = options.signal;
			// Given up on, it returns: the start is then left on `/`.
			await new Promise((resolve) => options.signal.addEventListener('abort', resolve));
		});
		const { bootstrap, bootState } = await freshModules();

		await bootstrap();

		expect(signal?.aborted).toBe(true);
		expect(get(bootState).phase).toBe('ready');
	});
});

describe('bootstrap — the startup update check', () => {
	it('runs after a boot that succeeds', async () => {
		const { bootstrap, bootState } = await freshModules();

		await bootstrap();

		expect(get(bootState).phase).toBe('ready');
		expect(updateCheckMock).toHaveBeenCalledOnce();
	});

	it('runs after a boot that fails, so a build whose backend does not start can still be replaced', async () => {
		ensureSidecarMock.mockRejectedValue(new Error('sidecar exited with code 70'));
		const { bootstrap, bootState } = await freshModules();

		await expect(bootstrap()).rejects.toThrow('sidecar exited with code 70');

		expect(get(bootState).phase).toBe('failed');
		expect(get(bootState).error?.message).toBe('sidecar exited with code 70');
		expect(updateCheckMock).toHaveBeenCalledOnce();
	});

	it('runs after a boot that times out, which still reports the timeout', async () => {
		installLocalStorageStub({ 'mail.e2e': '1', 'mail.e2e.bootTimeoutMs': '20' });
		// The way a real phase ends when the boot gives up on it: its own error,
		// raised by the abort.
		initSessionMock.mockImplementation(
			({ signal }) =>
				new Promise((_resolve, reject) => {
					signal.addEventListener('abort', () => reject(new Error('session load aborted')));
				})
		);
		const { bootstrap, bootState } = await freshModules();

		await expect(bootstrap()).rejects.toThrow('did not start within');

		expect(get(bootState).error?.name).toBe('BootTimeoutError');
		expect(updateCheckMock).toHaveBeenCalledOnce();
	});

	it('runs after a boot that times out waiting for the readiness check', async () => {
		installLocalStorageStub({ 'mail.e2e': '1', 'mail.e2e.bootTimeoutMs': '20' });
		// Its request has no timeout of its own, so without the boot's signal
		// this wait would not end.
		readinessMock.mockImplementation(
			(_session, { signal } = {}) =>
				new Promise((_resolve, reject) => {
					signal?.addEventListener('abort', () => reject(new Error('readiness aborted')));
				})
		);
		const { bootstrap, bootState } = await freshModules();

		await expect(bootstrap()).rejects.toThrow('did not start within');

		expect(get(bootState).error?.name).toBe('BootTimeoutError');
		expect(updateCheckMock).toHaveBeenCalledOnce();
	});

	/*
	 * A backend that passed the readiness check and then never answered one of
	 * the two requests after it: neither has a timeout of its own, so only the
	 * boot's signal ends the wait (UPDATER_AUDIT §5, the 1.29 observation).
	 */
	it.each([
		['account list', loadAccountsMock],
		['client config', loadClientConfigMock]
	])('runs after a boot that times out waiting for the %s', async (_request, loadMock) => {
		installLocalStorageStub({ 'mail.e2e': '1', 'mail.e2e.bootTimeoutMs': '20' });
		// What the store does with the boot's signal: the request never
		// answers, and the store gives up with the signal's reason.
		loadMock.mockImplementation(
			({ signal } = {}) =>
				new Promise((_resolve, reject) => {
					signal?.addEventListener('abort', () => reject(signal.reason as Error));
				})
		);
		const { bootstrap, bootState } = await freshModules();

		await expect(bootstrap()).rejects.toThrow('did not start within');

		expect(get(bootState).error?.name).toBe('BootTimeoutError');
		expect(updateCheckMock).toHaveBeenCalledOnce();
	});

	it('is left to the newer attempt when a forced retry supersedes a failing one', async () => {
		let failFirst: (err: Error) => void = () => {};
		ensureSidecarMock
			.mockImplementationOnce(
				() =>
					new Promise<void>((_resolve, reject) => {
						failFirst = reject;
					})
			)
			.mockResolvedValue(undefined);
		const { bootstrap } = await freshModules();

		const first = bootstrap();
		await bootstrap({ force: true });
		failFirst(new Error('stale attempt'));
		await expect(first).rejects.toThrow('stale attempt');

		// One call, from the attempt that won; the stale one throws past it.
		expect(updateCheckMock).toHaveBeenCalledOnce();
	});

	it('is left to the newer attempt when a forced retry supersedes one waiting for the start folder', async () => {
		let firstWaiting = false;
		openStartFolderMock.mockImplementationOnce(async ({ signal }) => {
			firstWaiting = true;
			// Superseded, it returns as on any abort, without opening a folder.
			await new Promise((resolve) => signal.addEventListener('abort', resolve));
		});
		const { bootstrap, bootState } = await freshModules();

		const first = bootstrap();
		await vi.waitFor(() => expect(firstWaiting).toBe(true));
		await bootstrap({ force: true });
		await first;

		expect(get(bootState).phase).toBe('ready');
		// One call, from the attempt that won; the stale one stops at the wait.
		expect(updateCheckMock).toHaveBeenCalledOnce();
	});
});

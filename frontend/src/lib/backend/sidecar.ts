import { invoke, isTauri } from '@tauri-apps/api/core';
import { join } from '@tauri-apps/api/path';
import { Command, type Child } from '@tauri-apps/plugin-shell';
import { exists, remove } from '@tauri-apps/plugin-fs';
import { writable } from 'svelte/store';
import { toError } from '#lib/api/errors.js';
import { delayWithAbort } from '#lib/delay.js';
import { mailDataDir } from './data-dir';

const SIDECAR_PROGRAM = 'binaries/voxrox-mail-backend';
const MAX_RESTARTS = 3;
const RESTART_WINDOW_MS = 60_000;
const RESTART_DELAY_MS = 1_000;
const E2E_SIDECAR_FAILURE_KEY = 'mail.e2e.sidecarFailure';

/*
 * Mirrors the file names from backend StorageContextInitializer and
 * frontend/src/lib/api/session.ts. Kept locally so we can wipe stale handshake
 * state independently — without this, the frontend reads the previous run's
 * files BEFORE the backend JVM finishes starting (Spring takes 2–5 s, but
 * frontend polling runs every 200 ms — a race condition where the client
 * connects to the port of a dead backend from the previous run).
 */
const SESSION_FILE_NAME = 'session.json';
const READY_FILE_NAME = '.ready';

export interface HandshakeFilesFs {
	exists: (path: string) => Promise<boolean>;
	remove: (path: string) => Promise<void>;
	join: (...segments: string[]) => Promise<string>;
}

const defaultHandshakeFs: HandshakeFilesFs = { exists, remove, join };

/**
 * Removes stale `.ready` and `session.json` from dataDir before spawning the
 * backend.
 *
 * The backend wipes only `.ready` at boot (`StorageContextInitializer`
 * deletes it; `session.json` stays and is overwritten later by
 * `HandshakeService` — harmless, because the readiness gate is `.ready`),
 * and even that runs only after the JVM has started (~2–5 s). Meanwhile the
 * frontend (200 ms polling in `loadSession`) would find the previous run's
 * files and start talking to a port nobody is listening on — the result is a
 * `BootTimeoutError` after 60 s.
 *
 * FS dependencies are injected only for unit tests; production code uses the
 * default via `@tauri-apps/plugin-fs`.
 *
 * Tauri capabilities (src-tauri/capabilities/default.json) must allow
 * `fs:allow-exists`, `fs:allow-read-text-file` (for loadSession), and
 * `fs:allow-remove` (for this cleanup). `fs:scope` whitelists the specific
 * paths to `.ready` + `session.json`, so remove() cannot delete anything else.
 */
export async function clearStaleHandshakeFiles(
	dataDir: string,
	fs: HandshakeFilesFs = defaultHandshakeFs
): Promise<void> {
	await Promise.all(
		[READY_FILE_NAME, SESSION_FILE_NAME].map(async (name) => {
			const filePath = await fs.join(dataDir, name);
			if (await fs.exists(filePath)) {
				await fs.remove(filePath);
			}
		})
	);
}

type BackendSidecarState =
	| { status: 'idle' }
	| { status: 'disabled' }
	| { status: 'starting' }
	| { status: 'running'; pid: number }
	| { status: 'restarting'; attempt: number }
	| { status: 'stopped' }
	| { status: 'error'; error: Error };

export const backendSidecarState = writable<BackendSidecarState>({ status: 'idle' });

interface BackendSidecarRuntime {
	child: Child | null;
	startPromise: Promise<void> | null;
	stopRequested: boolean;
	restartTimestamps: number[];
	shutdownHookRegistered: boolean;
	/**
	 * Monotonic spawn counter. Each spawn bumps it and bakes the new value into
	 * that process's close/error handler closures, so a late event from an
	 * already-replaced process can be recognized and ignored — see
	 * `handleUnexpectedExit`.
	 */
	generation: number;
	/**
	 * How the last process ended when nobody asked it to, as its exit code, until
	 * the next spawn hands it to the backend as `MAIL_SIDECAR_PREVIOUS_EXIT`. The
	 * backend's crash guard (SyncCrashGuard.java) counts a sync the previous
	 * process died in only when this is set: the shell kills the backend on every
	 * quit and reload too, and those must not read as crashes. Neither must the
	 * kill an `error` event makes, which is the shell's own; and a start the
	 * backend refused ran no sync, so what it was handed goes on to the next one.
	 */
	previousExit: string | null;
}

type BackendSidecarGlobal = typeof globalThis & {
	__MAIL_BACKEND_SIDECAR__?: BackendSidecarRuntime;
	/** Removes the unload hook of whichever module instance installed it. */
	__MAIL_BACKEND_SIDECAR_UNLOAD__?: () => void;
};

const runtime = resolveRuntime();

function resolveRuntime(): BackendSidecarRuntime {
	const global = globalThis as BackendSidecarGlobal;
	global.__MAIL_BACKEND_SIDECAR__ ??= {
		child: null,
		startPromise: null,
		stopRequested: false,
		restartTimestamps: [],
		shutdownHookRegistered: false,
		generation: 0,
		previousExit: null
	};
	// A runtime created before the generation field existed can survive an HMR
	// reload on the global — backfill so `++` never produces NaN.
	global.__MAIL_BACKEND_SIDECAR__.generation ??= 0;
	global.__MAIL_BACKEND_SIDECAR__.previousExit ??= null;
	return global.__MAIL_BACKEND_SIDECAR__;
}

/*
 * The webview's console is kept nowhere in a release build, so what the sidecar
 * writes to stderr and how it exits also go to the shell's own log
 * (src-tauri/src/logs.rs), mail-frontend.log, which the logs ZIP and the
 * diagnostic dump both carry. A JVM that dies before its own log is open leaves
 * its reason only there. Fire and forget: a line the log cannot take must not
 * get in the way of supervising the backend.
 */
function recordInShellLog(command: string, args: Record<string, unknown>): void {
	try {
		void invoke(command, args).catch(() => {});
	} catch {
		// invoke itself unavailable: there is no shell to log to.
	}
}

export function usesBackendSidecar(): boolean {
	return (
		isTauri() &&
		import.meta.env.VITE_E2E_MOCK !== '1' &&
		import.meta.env.VITE_BACKEND_SIDECAR !== '0'
	);
}

export async function ensureBackendSidecar(): Promise<void> {
	const e2eFailure = consumeE2ESidecarFailure();
	if (e2eFailure) {
		backendSidecarState.set({ status: 'error', error: e2eFailure });
		throw e2eFailure;
	}

	if (!usesBackendSidecar()) {
		backendSidecarState.set({ status: 'disabled' });
		return;
	}

	/*
	 * Lifted before either early return below, not only for a new spawn. A stop
	 * that arrives while a spawn is under way finds no child to kill and only
	 * sets the flag: a Restart pressed during the automatic restart, or a second
	 * Restart before the first one's spawn is through. The Restart's own call
	 * here then joins that spawn, and with the flag left set the backend it
	 * starts read as stopped on its next exit: not restarted, and its exit not
	 * handed on. Whoever calls this wants a backend running.
	 */
	runtime.stopRequested = false;
	if (runtime.child) {
		backendSidecarState.set({ status: 'running', pid: runtime.child.pid });
		return;
	}
	if (runtime.startPromise) return runtime.startPromise;

	runtime.startPromise = spawnBackendSidecar().finally(() => {
		runtime.startPromise = null;
	});
	return runtime.startPromise;
}

export async function restartBackendSidecar(): Promise<void> {
	runtime.restartTimestamps = [];
	// Not stopBackendSidecar: a spawn under way is joined, not waited for and
	// killed. The backend it starts is as fresh as the one a Restart wants, and
	// it already carries the exit it was handed.
	await stopChild();
	await ensureBackendSidecar();
}

/**
 * Kills the sidecar and marks the stop as intentional, so `handleUnexpectedExit`
 * reports `stopped` instead of restarting it.
 *
 * A spawn under way has no child to kill yet, and the backend it starts would
 * run on with nobody to stop it, so this waits for that spawn and kills what it
 * started; it returns once nothing is left running. The update path depends on
 * that: the installer it runs next has to overwrite `runtime/` and `app/`,
 * which a live backend holds open. Unless something wanted a backend again in
 * the meantime: `ensureBackendSidecar` lifts the stop, and then the backend
 * stays.
 *
 * Exported for the update path, which has to free the install directory before
 * the installer runs (see installPromptedUpdate in lib/updates.ts). Everywhere
 * else it is reached through the unload hook (`registerSidecarShutdownHook`).
 */
export async function stopBackendSidecar(): Promise<void> {
	await stopChild();
	const spawning = runtime.startPromise;
	if (!spawning) return;
	// Its failure is the caller of ensureBackendSidecar's to handle; a spawn
	// that failed has left nothing running.
	await spawning.catch(() => {});
	if (runtime.stopRequested) await stopChild();
}

/** Kills the child there is, if any, and marks the stop as intentional. */
async function stopChild(): Promise<void> {
	runtime.stopRequested = true;
	const runningChild = runtime.child;
	runtime.child = null;

	if (!runningChild) {
		backendSidecarState.set({ status: 'stopped' });
		return;
	}

	try {
		await runningChild.kill();
	} finally {
		backendSidecarState.set({ status: 'stopped' });
	}
}

/**
 * Stops the sidecar when the page really goes away — a reload, or a quit that
 * unloads the webview — and not when leaving is merely attempted.
 *
 * `pagehide` is the whole hook, and `beforeunload` is deliberately not part of
 * it. Stopping on `beforeunload` was too early: that is the same event in which
 * a leave guard (`installLeaveGuard`, used by the compose and contact forms)
 * cancels the unload, and the webview then asks whether to leave. Choosing to
 * stay kept the page and the unsaved form with the backend already killed and
 * `stopRequested` set, so nothing restarted it and every later request failed
 * without a word.
 *
 * Reading `defaultPrevented` on that event repairs the case but not the design:
 * it holds only while SvelteKit's own `beforeunload` listener — the one that
 * runs the leave guard and cancels — keeps being registered before this one,
 * which is true today by an accident of bootstrap timing and which no gate and
 * no test can pin, since a unit test can only hand-register the order it wants
 * to see. `pagehide` needs no order at all: it fires on every real unload,
 * after the prompt has been answered, and never on a leave that was cancelled.
 *
 * `persisted` is the one case it fires on a page that can still come back: a
 * document frozen into the back/forward cache, which Alt+Left and the browser
 * back key — both deliberately still live, see src-tauri/src/webview_defaults.rs
 * — can restore. Killing the backend there is the same bug by another route.
 *
 * The remover is parked on the global rather than the module so that a module
 * instance being replaced takes its listener with it. `runtime` cannot guard
 * that: it lives on the global too, and both HMR and the unit tests
 * (`vi.resetModules()` plus a wipe of `__MAIL_BACKEND_SIDECAR__`) hand the next
 * instance a fresh one, leaving the old listener bound to a runtime nobody owns.
 */
function registerSidecarShutdownHook(): void {
	if (typeof window === 'undefined') return;
	const global = globalThis as BackendSidecarGlobal;
	global.__MAIL_BACKEND_SIDECAR_UNLOAD__?.();

	const onPageHide = (event: PageTransitionEvent) => {
		if (event.persisted) return;
		void stopBackendSidecar();
	};
	window.addEventListener('pagehide', onPageHide);
	global.__MAIL_BACKEND_SIDECAR_UNLOAD__ = () => {
		window.removeEventListener('pagehide', onPageHide);
	};
}

async function spawnBackendSidecar(): Promise<void> {
	/*
	 * Captured by the close/error handlers below, and taken before the first
	 * await. After restartBackendSidecar() kills the old child, the OLD child's
	 * `close` can arrive at any point of this spawn. Once the new child runs,
	 * without the generation check it would null out the NEW `runtime.child` and
	 * spawn a second backend (exit 78 "already running" plus an
	 * orphaned-but-working process). Before the spawn, while the handshake files
	 * are still being cleared and with `stopRequested` already lifted, it would be
	 * taken for an exit nobody asked for and handed to the new backend as a crash
	 * (B1-23): the kill returns once the process has exited, so that is where the
	 * `close` of a Restart's kill lands. Nothing may await between
	 * `ensureBackendSidecar` lifting `stopRequested` and this line.
	 */
	const generation = ++runtime.generation;
	backendSidecarState.set({ status: 'starting' });

	/*
	 * APP_DATA_DIR aligns the backend storage with the frontend handshake
	 * path. The backend reads it via the Spring property `app.data-dir` in
	 * application.properties.
	 */
	const dataDir = await mailDataDir();

	/*
	 * Stale handshake file cleanup MUST run before spawn — see docstring on
	 * `clearStaleHandshakeFiles`. Without it the frontend reads
	 * `.ready`/`session.json` from the previous run and hangs on a dead port.
	 */
	await clearStaleHandshakeFiles(dataDir);

	/*
	 * Set when the `error` handler below has already taken this process's end,
	 * so the `close` its kill produces is logged but not handled a second time.
	 */
	let endedByError = false;

	const command = Command.sidecar(SIDECAR_PROGRAM, [], {
		/*
		 * Named rather than left to the default, which is the same UTF-8 decoded
		 * strictly: the plugin then turns a line that is not UTF-8 into an `error`
		 * event instead of a `data` one (`get_event_buffer` in the crate's
		 * commands.rs). A label goes through encoding_rs, which replaces a bad
		 * sequence with U+FFFD and keeps the line. The JVM writes some lines
		 * itself, in the system code page — an AOT cache warning carrying the
		 * install path is one — so a Windows profile named with diacritics made
		 * every start look like a crash.
		 */
		encoding: 'utf-8',
		env: {
			APP_DATA_DIR: dataDir,
			/*
			 * Arms the backend's parent-death watchdog. When this frontend process
			 * goes away — including a force-kill (Task Manager, kill -9, a crash)
			 * that skips stopBackendSidecar() and the unload hook — the OS closes the
			 * sidecar's stdin pipe and the backend self-terminates instead of
			 * lingering as an orphaned JVM holding the ephemeral port and the DB.
			 * See backend core/lifecycle/ParentProcessWatchdog.java.
			 */
			MAIL_SIDECAR_WATCH_PARENT: '1',
			...(runtime.previousExit === null ? {} : { MAIL_SIDECAR_PREVIOUS_EXIT: runtime.previousExit })
		}
	});
	// Handed over once: it describes the predecessor of the process spawned now.
	const handedExit = runtime.previousExit;
	runtime.previousExit = null;
	command.stdout.on('data', (line) => console.info(`[mail] ${line}`));
	command.stderr.on('data', (line) => {
		console.warn(`[mail] ${line}`);
		recordInShellLog('log_sidecar_stderr', { line });
	});
	command.on('close', (payload) => {
		// Asked for: a stop, a restart that has already spawned the next child, or
		// the kill the `error` handler below made.
		const requested = runtime.stopRequested || generation !== runtime.generation || endedByError;
		recordInShellLog('log_sidecar_exit', { code: payload.code, signal: payload.signal, requested });
		if (endedByError) return;
		void handleUnexpectedExit(
			generation,
			describeSidecarExit(payload.code, payload.signal),
			// A start the backend refused ran no sync and counted nothing, so what
			// it was handed is what the next backend still has to hear about.
			refusedStart(payload.code) ? handedExit : String(payload.code ?? payload.signal ?? 'unknown')
		);
	});
	/*
	 * The plugin sends `error` when it fails to read the process's output or to
	 * wait for it — not when the process ends, and not for a failed spawn, which
	 * rejects `spawn()` instead. The process may well be running still, so it is
	 * killed before the restart replaces it: dropping the handle without that
	 * left a backend on the same database that nothing would ever stop.
	 */
	command.on('error', (message) => {
		recordInShellLog('log_sidecar_stderr', { line: `Shell plugin error: ${message}` });
		const orphan = generation === runtime.generation ? runtime.child : null;
		if (orphan) {
			endedByError = true;
			void orphan.kill().catch(() => {});
		}
		void handleUnexpectedExit(
			generation,
			// The plugin's message is English and says nothing a user can act on, so
			// the sentence goes without it; it is in the shell log above.
			new SidecarExitError(
				`The shell lost track of the backend sidecar: ${message}`,
				'app.backendExit.spawnFailed'
			),
			// The process ends by the kill above, which the shell asked for.
			null
		);
	});

	try {
		runtime.child = await command.spawn();
	} catch (err) {
		const error = toError(err);
		backendSidecarState.set({ status: 'error', error });
		throw error;
	}

	if (!runtime.shutdownHookRegistered) {
		registerSidecarShutdownHook();
		runtime.shutdownHookRegistered = true;
	}

	backendSidecarState.set({ status: 'running', pid: runtime.child.pid });
}

/**
 * @param exit what the next backend's crash guard is to be handed: how the
 *   process ended, what it was handed itself when it refused to start, or
 *   `null` for an end the shell made itself
 */
async function handleUnexpectedExit(
	generation: number,
	error: Error,
	exit: string | null
): Promise<void> {
	if (generation !== runtime.generation) {
		// Stale event from a previous process generation — the child it belongs
		// to was already replaced, so there is nothing to clean up or restart.
		return;
	}

	runtime.child = null;

	if (runtime.stopRequested) {
		backendSidecarState.set({ status: 'stopped' });
		return;
	}

	// Kept for whichever spawn comes next: the automatic restart below, or a
	// Retry from the boot error view once the restart budget is spent.
	runtime.previousExit = exit;

	// By name, not `instanceof`, for the reason isSidecarExitError carries: a
	// class identity does not survive HMR or vi.resetModules(), and getting this
	// wrong spends the restart budget on an exit no restart can fix.
	if (isSidecarExitError(error) && error.permanent) {
		backendSidecarState.set({ status: 'error', error });
		return;
	}

	const now = Date.now();
	runtime.restartTimestamps = runtime.restartTimestamps.filter(
		(timestamp) => now - timestamp < RESTART_WINDOW_MS
	);

	if (runtime.restartTimestamps.length >= MAX_RESTARTS) {
		backendSidecarState.set({ status: 'error', error });
		return;
	}

	runtime.restartTimestamps.push(now);
	backendSidecarState.set({ status: 'restarting', attempt: runtime.restartTimestamps.length });
	await delayWithAbort(RESTART_DELAY_MS);
	// A stop during the delay found nothing to kill and nothing spawning, so
	// this is the only place it can still be heeded. The ensure below lifts it,
	// as a Restart's ensure has already done if one came in the meantime.
	if (runtime.stopRequested) return;

	try {
		await ensureBackendSidecar();
	} catch (err) {
		backendSidecarState.set({
			status: 'error',
			error: toError(err)
		});
	}
}

function consumeE2ESidecarFailure(): Error | null {
	if (import.meta.env.VITE_E2E_MOCK !== '1' || typeof localStorage === 'undefined') {
		return null;
	}

	const mode = localStorage.getItem(E2E_SIDECAR_FAILURE_KEY);
	if (mode === 'once') {
		localStorage.removeItem(E2E_SIDECAR_FAILURE_KEY);
		return new Error('E2E sidecar failed to start');
	}
	if (mode === 'always') {
		return new Error('E2E sidecar failed to start');
	}
	// `exit:65` fails once as a backend exiting with that code would, so the
	// boot error view can be checked with the text the user would read.
	const exit = /^exit:(\d+)$/.exec(mode ?? '');
	if (exit) {
		localStorage.removeItem(E2E_SIDECAR_FAILURE_KEY);
		return describeSidecarExit(Number(exit[1]), null);
	}
	return null;
}

/*
 * Exit codes of a start the backend refused for a reason it can name:
 * EXIT_CONFIG in MailBackendApplication, and the reasons of
 * core/lifecycle/StartupFailure, whose test pins the same values. They are
 * sysexits.h codes.
 */
const EXIT_DATABASE_DAMAGED = 65;
const EXIT_SCHEMA_MISMATCH = 70;
const EXIT_STORAGE_UNAVAILABLE = 74;
const EXIT_KEY_UNREADABLE = 77;
const EXIT_ALREADY_RUNNING = 78;

/*
 * All of them end a start before the backend's crash guard
 * (SyncCrashGuard.java) runs: 78 in MailBackendApplication.main, before Spring
 * starts, 77 in StorageContextInitializer.java, before there is a context, and
 * 65, 70 and 74 in the migration strategy of DatabaseConfig.java, before any
 * bean that syncs exists. Whether a restart is worth trying is another question, which
 * `permanent` answers (B1-23).
 */
const REFUSED_START_EXITS: ReadonlySet<number> = new Set([
	EXIT_DATABASE_DAMAGED,
	EXIT_SCHEMA_MISMATCH,
	EXIT_STORAGE_UNAVAILABLE,
	EXIT_KEY_UNREADABLE,
	EXIT_ALREADY_RUNNING
]);

function refusedStart(code: number | null): boolean {
	return code !== null && REFUSED_START_EXITS.has(code);
}

/*
 * Not a sysexits.h code and not one the backend chooses: HotSpot exits 3 from
 * report_java_out_of_memory when the packaged launcher's
 * -XX:+ExitOnOutOfMemoryError is set (backend/scripts/package-sidecar-windows.ps1,
 * where a step verifies the flag reached the .cfg). Nothing on our side exits 3
 * — the backend's own codes are the ones above and 1 — so in this process the
 * code means only that, and the generic "failed to start" wording would be
 * doubly wrong: the backend had started, and starting it again is exactly the
 * right advice.
 */
const EXIT_OUT_OF_MEMORY = 3;

/*
 * The code a Windows process ends with when something outside ends it through
 * TerminateProcess with -1, which is what PowerShell's Stop-Process and .NET's
 * Process.Kill pass. Measured 2026-10-18 on the packaged sidecar: -1 whether
 * the launcher or the JVM it starts was killed, since the launcher passes the
 * JVM's code on. The shell plugin hands the process's own code through
 * unchanged (ExitStatus::code), and its own kill ends with 1, so -1 cannot come
 * from our side. A failed start does not end this way either: a JVM that
 * cannot be created exits 1, as does a backend that refuses to start for a
 * reason it cannot name. `taskkill /F` also leaves 1, so that kill stays
 * indistinguishable from a failure and keeps the failure wording. HotSpot
 * exits -1 on its own only from os::die(), after a crash whose error report
 * failed in turn: a backend that was running, where starting it again is the
 * right advice too.
 */
const EXIT_WINDOWS_TERMINATED = -1;

type MessageValues = Record<string, string | number>;

/**
 * A backend exit the boot error view can explain. `message` stays English, for
 * the console and the log; `messageKey` and `values` are what the view shows,
 * in the user's language — i18n is initialised at module import, before any
 * boot view renders. `permanent` marks an exit a restart cannot fix, so the
 * restart budget is not spent on it and the user reads the reason at once.
 */
export class SidecarExitError extends Error {
	readonly messageKey: string;
	readonly values: MessageValues;
	readonly permanent: boolean;

	constructor(message: string, messageKey: string, values: MessageValues = {}, permanent = false) {
		super(message);
		this.name = 'SidecarExitError';
		this.messageKey = messageKey;
		this.values = values;
		this.permanent = permanent;
	}
}

/**
 * Whether an error carries a message key. By name rather than `instanceof`:
 * HMR and `vi.resetModules()` hand a reader a different copy of the class than
 * the module instance that created the error.
 */
export function isSidecarExitError(error: Error): error is SidecarExitError {
	return error.name === 'SidecarExitError' && 'messageKey' in error;
}

/**
 * Maps a backend exit to what the user is told. Deliberately does not show the
 * raw `code=X, signal=Y` pair on its own — that belongs in the dev console
 * (stdout/stderr handlers above) — but keeps the code in the generic cases,
 * where it is what support will ask for.
 */
function describeSidecarExit(code: number | null, signal: number | null): SidecarExitError {
	switch (code) {
		case EXIT_DATABASE_DAMAGED:
			return new SidecarExitError(
				'The backend database is damaged (exit 65); it has to be restored from a backup.',
				'app.backendExit.databaseDamaged',
				{},
				true
			);
		case EXIT_SCHEMA_MISMATCH:
			return new SidecarExitError(
				'This build cannot open the installed database schema (exit 70).',
				'app.backendExit.schemaMismatch',
				{},
				true
			);
		case EXIT_STORAGE_UNAVAILABLE:
			return new SidecarExitError(
				'The backend cannot open its data directory (exit 74).',
				'app.backendExit.storageUnavailable'
			);
		case EXIT_KEY_UNREADABLE:
			return new SidecarExitError(
				'The key of the stored credentials cannot be read (exit 77).',
				'app.backendExit.keyUnreadable',
				{},
				true
			);
		case EXIT_ALREADY_RUNNING:
			return new SidecarExitError(
				'The application is already running in the background (exit 78).',
				'app.backendExit.alreadyRunning'
			);
		case EXIT_OUT_OF_MEMORY:
			return new SidecarExitError(
				'The backend ran out of memory and stopped itself (exit 3).',
				'app.backendExit.outOfMemory'
			);
		case EXIT_WINDOWS_TERMINATED:
			return new SidecarExitError(
				`Backend was terminated from outside (code ${code}).`,
				'app.backendExit.terminated',
				{ code }
			);
		case 130:
		case 143:
			return new SidecarExitError(
				`Backend was terminated by an external signal (code ${code}).`,
				'app.backendExit.terminated',
				{ code }
			);
	}
	if (code === null && signal !== null) {
		return new SidecarExitError(
			`Backend was terminated by signal #${signal}.`,
			'app.backendExit.signal',
			{ signal }
		);
	}
	const codeText = code === null ? 'unknown' : String(code);
	return new SidecarExitError(
		`Backend failed to start (code ${codeText}).`,
		'app.backendExit.failed',
		{ code: codeText }
	);
}

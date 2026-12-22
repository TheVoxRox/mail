/**
 * Frontend startup sequence: handshake via session.json → account list → the
 * folder a start on `/` opens → automatic SSE notifications start. Called from
 * the root `+layout.svelte`.
 */

import { get } from 'svelte/store';
import { initSession, invalidateSession, sessionState } from '#lib/stores/session.js';
import { accountsState, loadAccounts } from '#lib/stores/accounts.js';
import { loadClientConfig } from '#lib/stores/clientConfig.js';
import {
	ensureBackendSidecar,
	restartBackendSidecar,
	usesBackendSidecar
} from '#lib/backend/sidecar.js';
import { registerDefaultCommands } from '#lib/stores/commands.js';
import { startNotifications } from '#lib/stores/notifications.js';
import { startTray } from '#lib/tray.js';
import { openStartFolder } from '#lib/mail/startFolder.js';
import { checkForUpdateAndPrompt } from '#lib/updates.js';
import { waitForBackendReadiness } from '#lib/api/readiness.js';
import { reportClientBootDiagnostics } from '#lib/api/clientBootDiagnostics.js';
import { toError } from '#lib/api/errors.js';
import { announcePolite } from '#lib/stores/toasts.js';
import { _ } from '#lib/i18n/index.js';
import {
	beginBoot,
	bootState,
	completeBoot,
	failBoot,
	markBootTiming,
	setBootPhase
} from '#lib/stores/boot.js';

let started = false;
let starting: Promise<void> | null = null;
let bootAbortController: AbortController | null = null;
let bootGeneration = 0;

/*
 * Hard ceiling for the entire bootstrap. Individual phases have their own
 * polling (loadSession ~30 s with fs watch wake, readiness ~1 s = 5 × 200 ms
 * fail-fast) — on a full sidecar failure the loadSession step dominates the
 * wait. 60 s is longer than the verySlow escalation (25 s, see boot.ts), so
 * Retry/Restart buttons have time to surface and the user has time to click,
 * but not long enough for a stuck app to hang forever.
 */
const BOOT_TIMEOUT_MS = 60_000;
const E2E_BOOT_TIMEOUT_MS_KEY = 'mail.e2e.bootTimeoutMs';

export class BootTimeoutError extends Error {
	constructor(timeoutMs: number) {
		super(`Application did not start within ${Math.round(timeoutMs / 1000)} s.`);
		this.name = 'BootTimeoutError';
	}
}

function resolveBootTimeoutMs(): number {
	if (typeof localStorage === 'undefined' || localStorage.getItem('mail.e2e') !== '1') {
		return BOOT_TIMEOUT_MS;
	}
	const value = Number(localStorage.getItem(E2E_BOOT_TIMEOUT_MS_KEY));
	return Number.isFinite(value) && value > 0 ? value : BOOT_TIMEOUT_MS;
}

interface BootstrapOptions {
	force?: boolean;
	restartSidecar?: boolean;
}

export async function bootstrap(options: BootstrapOptions = {}): Promise<void> {
	const forceNewAttempt = options.force === true || options.restartSidecar === true;
	if (started && !forceNewAttempt) return;
	if (starting && !forceNewAttempt) return starting;

	if (forceNewAttempt) {
		bootAbortController?.abort();
		started = false;
		starting = null;
	}

	const generation = ++bootGeneration;
	const abortController = new AbortController();
	bootAbortController = abortController;

	const timeoutMs = resolveBootTimeoutMs();
	const timeoutError = new BootTimeoutError(timeoutMs);
	const timeoutId = setTimeout(() => {
		/*
		 * abort(reason) propagates the BootTimeoutError into every polling loop
		 * that reads signal.reason. The catch in bootstrap then converts
		 * signal.aborted into failBoot() with this error, so the UI shows a
		 * readable message.
		 */
		abortController.abort(timeoutError);
	}, timeoutMs);

	const attempt = runBootstrap({
		generation,
		announce: forceNewAttempt,
		restartSidecar: options.restartSidecar === true,
		signal: abortController.signal,
		timeoutError
	})
		.then(() => {
			if (generation === bootGeneration) {
				started = true;
			}
		})
		.finally(() => {
			clearTimeout(timeoutId);
			if (starting === attempt) {
				starting = null;
			}
			if (bootAbortController === abortController) {
				bootAbortController = null;
			}
		});

	starting = attempt;
	return attempt;
}

async function runBootstrap({
	generation,
	announce,
	restartSidecar,
	signal,
	timeoutError
}: {
	generation: number;
	announce: boolean;
	restartSidecar: boolean;
	signal: AbortSignal;
	timeoutError: BootTimeoutError;
}): Promise<void> {
	beginBoot();
	/*
	 * A retry, a restart or a recovery after the backend stopped says that the
	 * app is loading again. Each of those swaps the loading view in under the
	 * user, and its status region only announces changes, never the text it
	 * comes with, so without this the new attempt would be silent until its
	 * next phase.
	 *
	 * Not on the first start. That one is a page load, and a screen reader
	 * reads a new page by itself: NVDA names the document and reads the line at
	 * the top, which is the boot's status (the layout leaves focus there, see
	 * focusLandingIfUnclaimed in routes/+layout.svelte). An announcement pushed
	 * in the same instant was never heard: NVDA's Speech Viewer held no trace of
	 * it on any of four starts of the installed build on 2026-12-21 (#1162). It
	 * also sits in the live region as text for its 1.5 s, at the top of the
	 * page, where it would be the line read instead of the status.
	 */
	if (announce) announcePolite(get(_)('app.loadingApp'));
	try {
		const shouldRestartSidecar = restartSidecar && usesBackendSidecar();
		registerDefaultCommands();

		setBootPhase('starting-sidecar');
		markBootTiming('sidecarSpawnRequested');
		if (shouldRestartSidecar) {
			invalidateSession();
			await restartBackendSidecar();
		} else {
			await ensureBackendSidecar();
		}
		markBootTiming('sidecarRunning');

		setBootPhase('waiting-for-session');
		if (import.meta.env.VITE_E2E_MOCK === '1') {
			const { installE2EBypass } = await import('../test-fixtures/msw/worker.js');
			await installE2EBypass();
		}
		const currentSession = get(sessionState);
		const session =
			currentSession.status === 'ready' && !shouldRestartSidecar
				? currentSession.session
				: await initSession({ signal });
		markBootTiming('sessionFound');
		markBootTiming('handshakeOk');

		setBootPhase('checking-readiness');
		await waitForBackendReadiness(session, { signal });
		markBootTiming('readinessOk');

		/*
		 * loadClientConfig and loadAccounts are independent (different
		 * endpoint, different store), so we fetch them in parallel. The UI
		 * phase flips to 'loading-accounts' the moment the second fetch
		 * starts so the user sees progress; in reality both run at the same
		 * time and total wait shrinks by ~1 roundtrip.
		 *
		 * Both take the boot's signal, like every wait before the startup
		 * update check. Neither request has a timeout of its own (the app sets
		 * none, and tauri-plugin-http applies only a connect timeout, on
		 * request), so a backend that passed the readiness check and then
		 * never answered one of them kept the boot loading for good, and the
		 * check below never ran (UPDATER_AUDIT §5).
		 */
		setBootPhase('loading-client-config');
		const accountsAlreadyReady = get(accountsState).status === 'ready';
		const clientConfigPromise = loadClientConfig({ signal }).then(() => {
			markBootTiming('clientConfigOk');
		});
		const accountsPromise = accountsAlreadyReady
			? Promise.resolve()
			: (async () => {
					setBootPhase('loading-accounts');
					await loadAccounts({ signal });
				})();
		await Promise.all([clientConfigPromise, accountsPromise]);
		markBootTiming('accountsLoaded');

		/*
		 * A start on `/` opens its folder before the shell comes up, so the
		 * shell's first page is the mailbox and not `/` on its way there
		 * (#1162, lib/mail/startFolder.ts). The wait for the folder list is a
		 * phase of its own only when there is one.
		 */
		await openStartFolder({ signal, onWait: () => setBootPhase('loading-mail') });
		/*
		 * The start folder gives up quietly when this attempt is aborted, so a
		 * retry that took over during the wait would otherwise find this one
		 * carrying on below: notifications, the tray and the startup update
		 * check belong to the attempt that won (UPDATER_AUDIT §5). A timeout
		 * aborts the same attempt and carries on, leaving the folder to `/`.
		 */
		if (generation !== bootGeneration) return;

		startNotifications();
		/*
		 * After the accounts and folders exist, so the first tooltip the tray
		 * shows already carries a real unread count instead of zero.
		 */
		startTray();
		void checkForUpdateAndPrompt();
		if (generation !== bootGeneration) return;
		completeBoot();
		void reportClientBootDiagnostics(get(bootState));
	} catch (err) {
		if (generation !== bootGeneration) {
			throw toError(err);
		}
		/*
		 * If the abort was caused by the bootstrap timeout (60s), polling
		 * loops surface it as their domain error (SessionLoadError /
		 * Backend*Error) with an "aborted" message. For the UI the original
		 * BootTimeoutError is more informative, so we prefer it when
		 * signal.reason === timeoutError.
		 */
		const failure =
			signal.aborted && signal.reason === timeoutError ? failBoot(timeoutError) : failBoot(err);
		/*
		 * The startup update check runs on this path too, not only after a boot
		 * that succeeded. The updater lives in the shell and needs nothing from
		 * the backend, while a release whose backend does not start on some
		 * machine is exactly the one that needs the next release — checking
		 * only after a good boot left that installation with no way to receive
		 * the fix but a manual download. Once per process, as on success (the
		 * guard is inside the function), so a retry from the error view does
		 * not ask GitHub again.
		 */
		void checkForUpdateAndPrompt();
		throw failure;
	}
}

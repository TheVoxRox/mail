import { browser } from '$app/env';
import { setupWorker } from 'msw/browser';
import { sessionState } from '#lib/stores/session.js';
import {
	failNextHistoryForgetOnce,
	failNextVCardExportOnce,
	handlers,
	setConnectionTestAuthFailure,
	setContactsBrokenRow,
	setContactsLegacyShape,
	setDataFailure,
	holdFlagResponses,
	holdMergeResponses,
	releaseFlagResponses,
	releaseMergeResponses,
	setFolderAuthFailure,
	setMailListingDepth,
	setMailPageSize,
	setReadinessDelayMs,
	setReadinessFailures,
	setReauthRequired,
	setVCardExportDelayMs
} from './handlers.js';
import {
	closeSyncStreams,
	pushSendCompleted,
	pushSendFailed,
	pushSyncCompleted,
	pushSyncCompletedCrLf,
	pushSyncCycleCompleted,
	pushSyncFailed,
	pushSyncRecovered,
	syncStreamConnected
} from './sse-bridge.js';
import {
	clearAccounts,
	completeReauth,
	requireOAuthAccountReauth,
	resetFixtures,
	seedCustomAccount,
	seedInboxThreadMember,
	seedOAuthAccount,
	seedSeznamAccount,
	seedTrashThreadMembers,
	seedWithheldDraft,
	seedIncompleteBody
} from './fixtures.js';
import type { SessionPayload } from '#lib/api/session.js';

const worker = setupWorker(...handlers);
let started = false;

function e2eSession(): SessionPayload {
	const origin = window.location.origin;
	return {
		appName: 'mail',
		appVersion: '0.0.1-SNAPSHOT',
		apiVersion: '1.0.0',
		minClientVersion: '0.0.1',
		dbSchemaVersion: '1',
		port: Number(window.location.port || 4173),
		apiKey: 'e2e-test-key',
		baseUrl: `${origin}/api`
	};
}

/**
 * Applies the localStorage fixture flags on top of the freshly reset state.
 * Called from both the initial install and `__MAIL_MSW__.reset()` — a reset that
 * only ran `resetFixtures()` would silently drop the opt-in seeds while their
 * flags still read as enabled, so a test resetting mid-run would lose rows it
 * had asked for.
 */
function applyFixtureFlags(): void {
	if (window.localStorage.getItem('mail.e2e.noAccounts') === '1') {
		clearAccounts();
	}
	if (window.localStorage.getItem('mail.e2e.trashThreadMember') === '1') {
		seedTrashThreadMembers();
	}
	if (window.localStorage.getItem('mail.e2e.inboxThreadMember') === '1') {
		seedInboxThreadMember();
	}
	if (window.localStorage.getItem('mail.e2e.withheldDraft') === '1') {
		seedWithheldDraft();
	}
	if (window.localStorage.getItem('mail.e2e.incompleteBody') === '1') {
		seedIncompleteBody();
	}
	const oauthAccountRequiresReauth =
		window.localStorage.getItem('mail.e2e.oauthAccountRequiresReauth') === '1';
	if (window.localStorage.getItem('mail.e2e.oauthAccount') === '1' || oauthAccountRequiresReauth) {
		seedOAuthAccount();
	}
	if (oauthAccountRequiresReauth) {
		requireOAuthAccountReauth();
	}
	if (window.localStorage.getItem('mail.e2e.customAccount') === '1') {
		seedCustomAccount();
	}
	if (window.localStorage.getItem('mail.e2e.seznamAccount') === '1') {
		seedSeznamAccount();
	}
	/*
	 * Response-shape flags, unlike the failure switches above, are read here
	 * rather than only at install: the contact tests seed through `reset()`, and
	 * a flag that install alone applied would be switched off by the very call
	 * that seeds the rows it is supposed to reshape.
	 */
	setContactsLegacyShape(window.localStorage.getItem('mail.e2e.contactsLegacyShape') === '1');
	setContactsBrokenRow(window.localStorage.getItem('mail.e2e.contactsBrokenRow') === '1');
}

export async function installE2EBypass(): Promise<void> {
	if (!browser) return;

	if (!started) {
		resetFixtures();
		applyFixtureFlags();
		setReadinessDelayMs(Number(window.localStorage.getItem('mail.e2e.readinessDelayMs') ?? 0));
		setReadinessFailures(Number(window.localStorage.getItem('mail.e2e.readinessFailures') ?? 0));
		setFolderAuthFailure(window.localStorage.getItem('mail.e2e.folderAuthFailure') === '1');
		const dataFailure = window.localStorage.getItem('mail.e2e.dataFailure');
		setDataFailure(dataFailure === 'bare' || dataFailure === 'network' ? dataFailure : null);
		setConnectionTestAuthFailure(
			window.localStorage.getItem('mail.e2e.connectionTestAuthFailure') === '1'
		);
		setMailPageSize(Number(window.localStorage.getItem('mail.e2e.mailPageSize') ?? 0) || null);
		setMailListingDepth(
			Number(window.localStorage.getItem('mail.e2e.mailListingDepth') ?? 0) || null
		);
		await worker.start({
			quiet: true,
			onUnhandledFrame: 'bypass',
			serviceWorker: {
				url: '/mockServiceWorker.js'
			}
		});
		started = true;
	}

	const sessionDelayMs = Math.max(
		0,
		Number(window.localStorage.getItem('mail.e2e.sessionDelayMs') ?? 0)
	);
	if (sessionDelayMs > 0) {
		await new Promise((resolve) => setTimeout(resolve, sessionDelayMs));
	}

	sessionState.set({ status: 'ready', session: e2eSession() });
	window.__MAIL_MSW__ = {
		worker,
		reset: () => {
			closeSyncStreams();
			releaseFlagResponses();
			releaseMergeResponses();
			setReadinessDelayMs(0);
			setReadinessFailures(0);
			setFolderAuthFailure(false);
			setReauthRequired(false);
			setConnectionTestAuthFailure(false);
			setVCardExportDelayMs(0);
			setMailPageSize(null);
			setMailListingDepth(null);
			resetFixtures();
			applyFixtureFlags();
			worker.resetHandlers(...handlers);
		},
		pushSyncCompleted,
		pushSyncCompletedCrLf,
		pushSyncCycleCompleted,
		pushSyncFailed,
		pushSyncRecovered,
		syncStreamConnected,
		pushSendCompleted,
		pushSendFailed,
		holdFlagResponses,
		releaseFlagResponses,
		holdMergeResponses,
		releaseMergeResponses,
		setReadinessDelayMs,
		setReadinessFailures,
		setFolderAuthFailure,
		setReauthRequired,
		completeReauth,
		setConnectionTestAuthFailure,
		setVCardExportDelayMs,
		failNextVCardExport: failNextVCardExportOnce,
		failNextHistoryForget: failNextHistoryForgetOnce
	};
}

export {
	failNextVCardExportOnce,
	handlers,
	pushSendCompleted,
	pushSendFailed,
	pushSyncCompleted,
	pushSyncCompletedCrLf,
	pushSyncCycleCompleted,
	pushSyncFailed,
	pushSyncRecovered,
	resetFixtures,
	syncStreamConnected,
	setConnectionTestAuthFailure,
	setFolderAuthFailure,
	setMailPageSize,
	setReadinessDelayMs,
	setReadinessFailures,
	setVCardExportDelayMs,
	worker
};

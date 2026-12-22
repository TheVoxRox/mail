// See https://svelte.dev/docs/kit/types#app.d.ts
// for information about these interfaces
declare global {
	namespace App {
		// interface Error {}
		// interface Locals {}
		// interface PageData {}
		// interface PageState {}
		// interface Platform {}
	}

	interface Window {
		__MAIL_E2E__?: {
			openPalette: () => void;
			reportClientError: (input: {
				kind: 'window_error' | 'unhandled_rejection' | 'manual';
				error?: unknown;
				message?: string;
				source?: string;
				line?: number;
				column?: number;
				context?: Record<string, unknown>;
			}) => Promise<'sent' | 'disabled' | 'repeated' | 'failed'>;
			resetClientErrorReportingForTests: () => void;
			showMockUpdateForTests: (
				version?: string,
				options?: {
					failInstall?: boolean;
					holdDownloadAt?: { downloaded: number; total: number | null };
				}
			) => void;
			resetUpdateStateForTests: () => void;
		};
		__MAIL_MSW__?: {
			worker: unknown;
			reset: () => void;
			pushSyncCompleted: (event: {
				accountId: number;
				folderName: string;
				newMessagesCount?: number;
				arrivedMessagesCount?: number;
				timestamp?: string;
				type?: string;
			}) => void;
			pushSyncCompletedCrLf: (event: {
				accountId: number;
				folderName: string;
				newMessagesCount?: number;
				arrivedMessagesCount?: number;
				timestamp?: string;
				type?: string;
			}) => void;
			pushSyncCycleCompleted: (
				accountId?: number,
				newMessagesCount?: number,
				allFoldersSynced?: boolean
			) => void;
			pushSyncFailed: (accountId?: number, errorCode?: string, detail?: string) => void;
			pushSyncRecovered: (accountId?: number) => void;
			/** True once a client subscribed — a push before that is dropped. */
			syncStreamConnected: () => boolean;
			/** Holds every answer to a flag change, so a test can act inside that window. */
			holdFlagResponses: () => void;
			releaseFlagResponses: () => void;
			/** Holds every answer to a contact merge, so a test can act while the dialog is busy. */
			holdMergeResponses: () => void;
			releaseMergeResponses: () => void;
			pushSendCompleted: () => void;
			pushSendFailed: (errorCode?: string) => void;
			setReadinessDelayMs: (delayMs: number) => void;
			setReadinessFailures: (count: number) => void;
			setFolderAuthFailure: (enabled: boolean) => void;
			/** Folder list and sync answer MAIL_ACCOUNT_REQUIRES_REAUTH, as for an account to sign in again. */
			setReauthRequired: (enabled: boolean) => void;
			/** Stands in for the callback of a sign-in again: clears the flag and the standing error. */
			completeReauth: (accountId: number) => void;
			setConnectionTestAuthFailure: (enabled: boolean) => void;
			setVCardExportDelayMs: (delayMs: number) => void;
			failNextVCardExport: () => void;
			/** The next forgotten history suggestion answers 500, once. */
			failNextHistoryForget: () => void;
		};
		__MAIL_CAPTURED_ERROR_REPORTS__?: Array<{
			url: string;
			body: string | null;
			headers: string[][];
		}>;
		__MAIL_LAST_CLIENT_ERROR_REPORT_FAILURE__?: string;
		__MAIL_TEST_SESSION__?: {
			appName: string;
			appVersion: string;
			apiVersion: string;
			minClientVersion: string;
			dbSchemaVersion: string;
			port: number;
			apiKey: string;
			baseUrl: string;
		};
	}
}

declare module 'svelte/elements' {
	interface HTMLIframeAttributes {
		// Svelte's types do not know the attribute yet (MessageContent.svelte).
		credentialless?: boolean | undefined | null;
	}
}

export {};

/**
 * Compose lifecycle state that must outlive the composer component
 * (docs/COMPOSE_DRAFT_LIFECYCLE.md, F1+F2): the draft identity, a
 * single-flight save queue with a dirty-check, and two fingerprints.
 *
 * Two baselines, because "safe to lose" and "already persisted" differ:
 *  - **baseline** — the post-prefill content. Editing back to it is a no-op
 *    (avoids the signature-swap / prefill zombie draft, finding 1), and the
 *    leave guard treats it as safe (a reply's quoted text is regenerable).
 *  - **saved** — content actually written to the Drafts folder ('' until the
 *    first save). Skipping a save only when the content equals *this* means a
 *    manual "Save draft" on an untouched reply still persists it, while a
 *    re-save of unchanged already-saved content is a cheap no-op.
 *
 * Saves are debounced (~1 s until the compose is persisted, 3 s steady; a draft
 * with large attachments at most once a minute once saved), serialized and
 * coalesced to one trailing save of the latest content; the
 * `replaces` chain always uses the stableId the previous save returned (minted
 * at save time by the backend, B1). Because the module — not the component —
 * owns the queue, an in-flight save finishes and keeps its identity even after
 * the composer unmounts.
 *
 * It also keeps what the newest save carried and which revisions the session's
 * saves replaced, so a replaced revision opened again opens that content
 * instead (`newestSaveOf`). The Drafts list gets a save's row only once the
 * backend has stored it, which waits for the account's sync, so for a while
 * after the user leaves the composer the list still shows the revision before;
 * opening it showed the old text, and its save lost the newer one, or, since
 * the backend keeps both, leaves two drafts (IMAP/SMTP audit B1-26).
 */

import { writable, type Readable } from 'svelte/store';
import { saveDraft as apiSaveDraft } from '#lib/api/drafts.js';
import { deleteMessage } from '#lib/api/mailAction.js';
import { toErrorMessage } from '#lib/api/errors.js';
import { getClientConfigSnapshot } from '#lib/stores/clientConfig.js';
import {
	buildDraftRequest,
	draftFingerprint,
	subjectOverLimit,
	type ComposeDraft
} from './request.js';

export type ComposeFlushOutcome = 'saved' | 'skipped' | 'blocked' | 'failed';

export interface ComposeSessionState {
	/** Identity of the draft chain; set by prefill (`?draft=`) or the first save. */
	draftStableId: string | null;
	/** Post-prefill content fingerprint — "safe to lose" for the leave guard. */
	baselineFingerprint: string;
	/** Fingerprint of the last successfully saved content ('' = nothing saved). */
	savedFingerprint: string;
	saving: boolean;
	savedAt: Date | null;
	/** Message of the most recent failed save; cleared by the next change or success. */
	saveError: string | null;
}

export interface ComposeSessionBeginOptions {
	/** May be null while accounts are not ready yet; see the fingerprint rebase below. */
	accountId: number | null;
	draft: ComposeDraft;
	/** stableId of an opened `?draft=`, or null for a fresh compose. */
	draftStableId: string | null;
	/** Debounced autosaves are deferred while true (an explicit flush is not). */
	isSuspended?: () => boolean;
	/**
	 * The compose continues the draft this session saved last, reopened through
	 * `newestSaveOf`: the revisions its saves replaced stay replaced, so opening
	 * one of them again still finds this session's content.
	 */
	continuesNewestSave?: boolean;
}

/** What `newestSaveOf` hands a reopened compose. */
export interface NewestDraftSave {
	/** The newest save's stableId, which the reopened compose's first save replaces. */
	draftStableId: string;
	/**
	 * The account that save went to, which the reopened compose saves under
	 * again: under another, the backend finds no chain to continue and cannot
	 * replace a draft of another account, so the save left a second draft. Null
	 * only while the session has not learned it yet.
	 */
	accountId: number | null;
	/** The content that save carried. */
	draft: ComposeDraft;
}

const FIRST_SAVE_DEBOUNCE_MS = 1000;
const STEADY_SAVE_DEBOUNCE_MS = 3000;
/**
 * Once saved, a draft whose attachments reach the large-attachment size saves
 * at most once in this interval while it is edited, and further edits do not
 * push a pending save back. Every stored revision uploads the whole message to
 * the provider and holds the account's sync lane while it does (IMAP/SMTP audit
 * B1-25), so a save after every pause kept an upload going for as long as the
 * user typed. Leaving, Ctrl+S and sending still save at once; a crash loses at
 * most this much typing. Outlook's own default is three minutes.
 */
const LARGE_DRAFT_SAVE_INTERVAL_MS = 60_000;
/** One retry for the discard delete: the async append may not have landed yet. */
const DISCARD_RETRY_DELAY_MS = 1500;

function hasLargeAttachments(draft: ComposeDraft): boolean {
	const total = draft.attachments.reduce((sum, attachment) => sum + attachment.size, 0);
	return total >= getClientConfigSnapshot().largeAttachmentWarningBytes;
}

/** The "never create an empty draft" floor (an existing draft may be emptied). */
function hasComposeContent(draft: ComposeDraft): boolean {
	return Boolean(
		draft.to || draft.cc || draft.bcc || draft.subject || draft.body || draft.attachments.length > 0
	);
}

function fingerprintOf(accountId: number | null, draftFp: string): string {
	return JSON.stringify({ accountId, draft: draftFp });
}

/**
 * Fingerprint of what a save would persist and where. Exported so the
 * component derives its unsaved-changes flag with the same function.
 */
export function composeSnapshotFingerprint(accountId: number | null, draft: ComposeDraft): string {
	return fingerprintOf(accountId, draftFingerprint(draft));
}

interface DraftSnapshot {
	accountId: number;
	draft: ComposeDraft;
}

function delay(ms: number): Promise<void> {
	return new Promise((resolve) => setTimeout(resolve, ms));
}

/** A copy the composer's later edits cannot reach; attachment data is shared. */
function copyDraft(draft: ComposeDraft): ComposeDraft {
	return { ...draft, attachments: draft.attachments.map((attachment) => ({ ...attachment })) };
}

export interface ComposeSession extends Readable<ComposeSessionState> {
	begin(options: ComposeSessionBeginOptions): void;
	/** Mirror of the latest form state; schedules a debounced autosave when dirty. */
	noteChange(accountId: number | null, draft: ComposeDraft): void;
	/** Autosaves are held while an attachment read is in flight; settling retries. */
	setAttachmentReading(reading: boolean): void;
	/** Save now (manual save / save-before-leave). Coalesces with an in-flight save. */
	flush(): Promise<ComposeFlushOutcome>;
	/**
	 * Cancels any pending autosave, waits for an in-flight save to settle and
	 * returns the final draft identity — the send's `supersedesDraftId`.
	 * Deliberately no trailing save: a failed send of a never-saved compose is
	 * covered by the backend recovery draft (B2), and for an autosaved compose
	 * the last revision is at most one debounce stale.
	 */
	prepareForSend(): Promise<string | null>;
	/**
	 * Discard, as decided: deletes the persisted draft entirely (an autosaved
	 * new compose and an opened `?draft=` alike) and ends the session. Runs in
	 * the background — safe to navigate away immediately. Resolves with the
	 * deleted stableId, or null when nothing was persisted.
	 */
	discard(): Promise<string | null>;
	/** Ends the session (after a send 202): in-flight results are dropped. */
	end(): void;
	/**
	 * The newest save of this session's draft, when `stableId` is a revision one
	 * of its saves replaced; null otherwise. Waits for a save in flight first, so
	 * a composer left a moment ago counts its last save. Kept until the next
	 * compose begins, a send ends the session or a discard deletes the draft.
	 */
	newestSaveOf(stableId: string): Promise<NewestDraftSave | null>;
	/** Component unmount: stop future autosaves but let an in-flight save finish. */
	detach(): void;
}

export function createComposeSession(): ComposeSession {
	const store = writable<ComposeSessionState>({
		draftStableId: null,
		baselineFingerprint: '',
		savedFingerprint: '',
		saving: false,
		savedAt: null,
		saveError: null
	});

	let generation = 0;
	let isSuspended: () => boolean = () => false;

	let draftStableId: string | null = null;
	/**
	 * Post-prefill baseline. A null accountId means it was captured before
	 * accounts were ready; the first snapshot with a matching draft part rebases
	 * it instead of treating the account becoming known as an edit.
	 */
	let baselineAccountId: number | null = null;
	let baselineDraftFp = '';
	/** Persisted content; null draftFp means nothing has been saved yet. */
	let savedAccountId: number | null = null;
	let savedDraftFp: string | null = null;
	let savedAt: Date | null = null;
	let saveError: string | null = null;
	let saving = false;
	/** The content of `draftStableId`'s save, or of the draft the compose opened. */
	let savedDraft: ComposeDraft | null = null;
	/** Revisions of this draft that its saves have replaced. */
	let replacedStableIds = new Set<string>();

	let latest: DraftSnapshot | null = null;
	let attachmentReading = false;
	let dirty = false;
	let detached = false;
	let timer: ReturnType<typeof setTimeout> | null = null;
	/** The pending autosave is a large draft's, which a further edit does not push back. */
	let timerThrottled = false;
	/** When the last save of this compose started (Date.now()), null before the first. */
	let lastSaveStartedAt: number | null = null;
	/** Serializes queue runs; each run coalesces everything requested before it. */
	let tail: Promise<unknown> = Promise.resolve();

	function baselineFingerprint(): string {
		return fingerprintOf(baselineAccountId, baselineDraftFp);
	}

	function savedFingerprint(): string {
		return savedDraftFp == null ? '' : fingerprintOf(savedAccountId, savedDraftFp);
	}

	function publish(): void {
		store.set({
			draftStableId,
			baselineFingerprint: baselineFingerprint(),
			savedFingerprint: savedFingerprint(),
			saving,
			savedAt,
			saveError
		});
	}

	function cancelTimer(): void {
		if (timer == null) return;
		clearTimeout(timer);
		timer = null;
	}

	/** Draft part equal, tolerating a not-yet-known (null) stored account. */
	function matchesDraftPart(
		storedAccountId: number | null,
		storedDraftFp: string | null,
		snapshot: DraftSnapshot
	): boolean {
		if (storedDraftFp == null || storedDraftFp !== draftFingerprint(snapshot.draft)) return false;
		return storedAccountId === null || storedAccountId === snapshot.accountId;
	}

	function equalsBaseline(snapshot: DraftSnapshot): boolean {
		return matchesDraftPart(baselineAccountId, baselineDraftFp, snapshot);
	}

	function equalsSaved(snapshot: DraftSnapshot): boolean {
		return matchesDraftPart(savedAccountId, savedDraftFp, snapshot);
	}

	function scheduleAutosave(): void {
		const debounceMs = draftStableId == null ? FIRST_SAVE_DEBOUNCE_MS : STEADY_SAVE_DEBOUNCE_MS;
		const throttledSince =
			lastSaveStartedAt != null && latest != null && hasLargeAttachments(latest.draft)
				? lastSaveStartedAt
				: null;
		if (throttledSince != null && timer != null && timerThrottled) return;
		cancelTimer();
		timerThrottled = throttledSince != null;
		const delayMs =
			throttledSince == null
				? debounceMs
				: Math.max(debounceMs, throttledSince + LARGE_DRAFT_SAVE_INTERVAL_MS - Date.now());
		timer = setTimeout(() => {
			timer = null;
			if (isSuspended()) {
				// Busy with a send/manual save — retry instead of dropping the edit.
				scheduleAutosave();
				return;
			}
			dirty = true;
			void enqueueRun();
		}, delayMs);
	}

	/** One serialized queue turn: saves the latest snapshot if still dirty. */
	function enqueueRun(): Promise<ComposeFlushOutcome> {
		const run = tail.then(() => runLatest());
		tail = run.catch(() => undefined);
		return run;
	}

	async function runLatest(): Promise<ComposeFlushOutcome> {
		if (!dirty) return 'skipped';
		if (attachmentReading) return 'blocked'; // dirty stays set; settling retries
		// A subject the backend refuses is not sent: every autosave of it failed
		// with a message that named no limit. The composer says why in its status
		// and at the field; dirty stays set, so the edit that shortens it saves.
		if (latest && subjectOverLimit(latest.draft.subject) != null) return 'blocked';
		dirty = false;
		const snapshot = latest;
		if (!snapshot) return 'skipped';
		// Skip only against *saved* content: an untouched reply (baseline set,
		// nothing saved) must still persist on an explicit flush.
		if (equalsSaved(snapshot)) return 'skipped';
		if (!hasComposeContent(snapshot.draft) && draftStableId == null) return 'skipped';
		return saveOnce(snapshot);
	}

	async function saveOnce(snapshot: DraftSnapshot): Promise<ComposeFlushOutcome> {
		const gen = generation;
		lastSaveStartedAt = Date.now();
		saving = true;
		publish();
		try {
			const request = buildDraftRequest(snapshot.draft);
			const sent = copyDraft(snapshot.draft);
			const replaces = draftStableId;
			const response = await apiSaveDraft(snapshot.accountId, request, replaces ?? undefined);
			if (gen !== generation) return 'skipped';
			draftStableId = response.stableId ?? draftStableId;
			if (replaces != null && replaces !== draftStableId) replacedStableIds.add(replaces);
			savedDraft = sent;
			savedAccountId = snapshot.accountId;
			savedDraftFp = draftFingerprint(snapshot.draft);
			savedAt = new Date();
			saveError = null;
			return 'saved';
		} catch (err) {
			if (gen !== generation) return 'skipped';
			// No dirty re-arm: the next change, flush or attachment settle retries.
			saveError = toErrorMessage(err);
			return 'failed';
		} finally {
			if (gen === generation) {
				saving = false;
				publish();
			}
		}
	}

	function reset(): void {
		generation += 1;
		cancelTimer();
		isSuspended = () => false;
		draftStableId = null;
		baselineAccountId = null;
		baselineDraftFp = '';
		savedAccountId = null;
		savedDraftFp = null;
		savedAt = null;
		saveError = null;
		saving = false;
		savedDraft = null;
		replacedStableIds = new Set();
		latest = null;
		lastSaveStartedAt = null;
		attachmentReading = false;
		dirty = false;
		detached = false;
		publish();
	}

	return {
		subscribe: store.subscribe,

		begin(options) {
			const replaced = options.continuesNewestSave ? replacedStableIds : new Set<string>();
			reset();
			isSuspended = options.isSuspended ?? (() => false);
			draftStableId = options.draftStableId;
			baselineAccountId = options.accountId;
			baselineDraftFp = draftFingerprint(options.draft);
			if (options.draftStableId != null) {
				// An opened draft is already persisted: its baseline IS the saved state.
				savedAccountId = options.accountId;
				savedDraftFp = baselineDraftFp;
				savedDraft = copyDraft(options.draft);
				replacedStableIds = replaced;
			}
			publish();
		},

		noteChange(accountId, draft) {
			if (detached) return;
			if (saveError != null) {
				saveError = null;
				publish();
			}
			// A save needs a target account; the change is picked up once ready.
			if (accountId == null) return;
			const snapshot: DraftSnapshot = { accountId, draft };
			latest = snapshot;
			const atBaseline = equalsBaseline(snapshot);
			const atSaved = equalsSaved(snapshot);
			// Rebase a pre-ready baseline: the account becoming known is not an edit.
			if (atBaseline && baselineAccountId === null) {
				baselineAccountId = accountId;
				publish();
			}
			if (atSaved && savedAccountId === null) {
				savedAccountId = accountId;
				publish();
			}
			if (atBaseline || atSaved) {
				// Unchanged versus a safe state → no autosave (kills zombie drafts).
				cancelTimer();
				return;
			}
			scheduleAutosave();
		},

		setAttachmentReading(reading) {
			attachmentReading = reading;
			if (!reading && dirty && !detached) void enqueueRun();
		},

		async flush() {
			cancelTimer();
			dirty = true;
			// Leave dirty set: once the attachment read settles, the queue retries.
			if (attachmentReading) return 'blocked';
			return enqueueRun();
		},

		async prepareForSend() {
			cancelTimer();
			dirty = false;
			await tail.catch(() => undefined);
			return draftStableId;
		},

		async discard() {
			const gen = generation;
			cancelTimer();
			dirty = false;
			await tail.catch(() => undefined);
			if (gen !== generation) return null;
			const stableId = draftStableId;
			reset();
			if (stableId == null) return null;
			try {
				await deleteMessage(stableId);
			} catch {
				// The async append may not have landed yet — retry once, then give
				// up silently (the next sync surfaces the draft for manual cleanup).
				await delay(DISCARD_RETRY_DELAY_MS);
				try {
					await deleteMessage(stableId);
				} catch {
					return null;
				}
			}
			return stableId;
		},

		end() {
			reset();
		},

		async newestSaveOf(stableId) {
			await tail.catch(() => undefined);
			if (draftStableId == null || savedDraft == null || !replacedStableIds.has(stableId)) {
				return null;
			}
			return { draftStableId, accountId: savedAccountId, draft: copyDraft(savedDraft) };
		},

		detach() {
			detached = true;
			cancelTimer();
			dirty = false;
		}
	};
}

/** The app-wide compose session (one composer at a time). */
export const composeSession = createComposeSession();

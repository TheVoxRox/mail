import { get } from 'svelte/store';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import type { Mock } from 'vitest';
import { composeSnapshotFingerprint, createComposeSession } from './session.js';
import type { ComposeAttachment, ComposeDraft } from './request.js';

vi.mock('#lib/api/drafts.js', () => ({
	saveDraft: vi.fn()
}));
vi.mock('#lib/api/mailAction.js', () => ({
	deleteMessage: vi.fn()
}));

import { saveDraft } from '#lib/api/drafts.js';
import { deleteMessage } from '#lib/api/mailAction.js';

const saveDraftMock = saveDraft as Mock;
const deleteMessageMock = deleteMessage as Mock;

function makeDraft(overrides: Partial<ComposeDraft> = {}): ComposeDraft {
	return {
		to: 'jana@example.com',
		cc: '',
		bcc: '',
		subject: 'Subject',
		body: 'text',
		attachments: [],
		inReplyTo: null,
		references: null,
		...overrides
	};
}

const emptyDraft: ComposeDraft = makeDraft({ to: '', subject: '', body: '' });

function deferred<T>() {
	let resolve!: (value: T) => void;
	let reject!: (reason?: unknown) => void;
	const promise = new Promise<T>((res, rej) => {
		resolve = res;
		reject = rej;
	});
	return { promise, resolve, reject };
}

/** Lets promise chains queued behind resolved timers/mocks settle. */
function flushMicrotasks(): Promise<void> {
	return vi.advanceTimersByTimeAsync(0) as unknown as Promise<void>;
}

describe('composeSession', () => {
	beforeEach(() => {
		vi.useFakeTimers();
		saveDraftMock.mockReset();
		deleteMessageMock.mockReset();
	});

	afterEach(() => {
		vi.useRealTimers();
	});

	function beginNewCompose(session = createComposeSession()) {
		session.begin({
			accountId: 1,
			draft: emptyDraft,
			draftStableId: null
		});
		return session;
	}

	it('debounces the first save of an unpersisted compose at ~1 s, steady saves at 3 s', async () => {
		saveDraftMock.mockResolvedValue({ stableId: 'd1' });
		const session = beginNewCompose();

		session.noteChange(1, makeDraft());
		await vi.advanceTimersByTimeAsync(999);
		expect(saveDraftMock).not.toHaveBeenCalled();
		await vi.advanceTimersByTimeAsync(1);
		expect(saveDraftMock).toHaveBeenCalledTimes(1);
		expect(saveDraftMock).toHaveBeenLastCalledWith(1, expect.anything(), undefined);
		await flushMicrotasks();
		expect(get(session).draftStableId).toBe('d1');

		saveDraftMock.mockResolvedValue({ stableId: 'd2' });
		session.noteChange(1, makeDraft({ body: 'text v2' }));
		await vi.advanceTimersByTimeAsync(1000);
		expect(saveDraftMock).toHaveBeenCalledTimes(1);
		await vi.advanceTimersByTimeAsync(2000);
		expect(saveDraftMock).toHaveBeenCalledTimes(2);
		// The replaces chain uses the stableId returned by the previous save.
		expect(saveDraftMock).toHaveBeenLastCalledWith(1, expect.anything(), 'd1');
		await flushMicrotasks();
		expect(get(session).draftStableId).toBe('d2');
	});

	it('coalesces changes during an in-flight save into one trailing save of the latest content', async () => {
		const first = deferred<{ stableId: string }>();
		saveDraftMock.mockReturnValueOnce(first.promise).mockResolvedValue({ stableId: 'd2' });
		const session = beginNewCompose();

		session.noteChange(1, makeDraft({ body: 'v1' }));
		await vi.advanceTimersByTimeAsync(1000);
		expect(saveDraftMock).toHaveBeenCalledTimes(1);

		// Two edits while the save is in flight → exactly one trailing save.
		session.noteChange(1, makeDraft({ body: 'v2' }));
		session.noteChange(1, makeDraft({ body: 'v3' }));
		await vi.advanceTimersByTimeAsync(1000);
		expect(saveDraftMock).toHaveBeenCalledTimes(1);

		first.resolve({ stableId: 'd1' });
		await flushMicrotasks();
		expect(saveDraftMock).toHaveBeenCalledTimes(2);
		expect(saveDraftMock.mock.calls[1][1]).toMatchObject({ body: 'v3' });
		expect(saveDraftMock.mock.calls[1][2]).toBe('d1');
	});

	it('skips the save when the content matches the last saved fingerprint', async () => {
		saveDraftMock.mockResolvedValue({ stableId: 'd1' });
		const session = beginNewCompose();
		const draft = makeDraft();

		session.noteChange(1, draft);
		await vi.advanceTimersByTimeAsync(1000);
		await flushMicrotasks();
		expect(saveDraftMock).toHaveBeenCalledTimes(1);

		// Unchanged content → no zombie revision.
		session.noteChange(1, makeDraft());
		await vi.advanceTimersByTimeAsync(10_000);
		expect(saveDraftMock).toHaveBeenCalledTimes(1);
	});

	it('cancels a scheduled save when the content reverts to the saved state', async () => {
		saveDraftMock.mockResolvedValue({ stableId: 'd1' });
		const session = beginNewCompose();

		session.noteChange(1, makeDraft({ body: 'edit' }));
		await vi.advanceTimersByTimeAsync(500);
		session.noteChange(1, emptyDraft);
		await vi.advanceTimersByTimeAsync(10_000);
		expect(saveDraftMock).not.toHaveBeenCalled();
	});

	it('never creates a draft for an emptied unpersisted compose, but persists emptying an existing draft', async () => {
		const prefill = makeDraft({ body: 'reply citace' });
		const session = createComposeSession();
		session.begin({ accountId: 1, draft: prefill, draftStableId: null });

		// Prefilled content deleted before anything was saved → nothing to persist.
		session.noteChange(1, emptyDraft);
		await vi.advanceTimersByTimeAsync(10_000);
		expect(saveDraftMock).not.toHaveBeenCalled();

		// The same edit on an opened draft is a real revision (replaces chain).
		saveDraftMock.mockResolvedValue({ stableId: 'open-2' });
		session.begin({ accountId: 1, draft: prefill, draftStableId: 'open-1' });
		session.noteChange(1, emptyDraft);
		await vi.advanceTimersByTimeAsync(3000);
		expect(saveDraftMock).toHaveBeenCalledTimes(1);
		expect(saveDraftMock).toHaveBeenLastCalledWith(1, expect.anything(), 'open-1');
	});

	it('holds the save while an attachment is being read and retries once reading settles', async () => {
		saveDraftMock.mockResolvedValue({ stableId: 'd1' });
		const session = beginNewCompose();

		session.setAttachmentReading(true);
		session.noteChange(1, makeDraft());
		await vi.advanceTimersByTimeAsync(5000);
		expect(saveDraftMock).not.toHaveBeenCalled();

		session.setAttachmentReading(false);
		await flushMicrotasks();
		expect(saveDraftMock).toHaveBeenCalledTimes(1);
	});

	it('defers a debounced save while suspended and retries after', async () => {
		saveDraftMock.mockResolvedValue({ stableId: 'd1' });
		let busy = true;
		const session = createComposeSession();
		session.begin({
			accountId: 1,
			draft: emptyDraft,
			draftStableId: null,
			isSuspended: () => busy
		});

		session.noteChange(1, makeDraft());
		await vi.advanceTimersByTimeAsync(1000);
		expect(saveDraftMock).not.toHaveBeenCalled();

		busy = false;
		await vi.advanceTimersByTimeAsync(3000);
		expect(saveDraftMock).toHaveBeenCalledTimes(1);
	});

	it('surfaces a failed save and retries on the next change', async () => {
		saveDraftMock.mockRejectedValueOnce(new Error('IMAP down'));
		const session = beginNewCompose();

		session.noteChange(1, makeDraft());
		await vi.advanceTimersByTimeAsync(1000);
		await flushMicrotasks();
		expect(get(session).saveError).toBeTruthy();
		expect(get(session).draftStableId).toBeNull();

		saveDraftMock.mockResolvedValue({ stableId: 'd1' });
		session.noteChange(1, makeDraft({ body: 'second attempt' }));
		expect(get(session).saveError).toBeNull();
		await vi.advanceTimersByTimeAsync(1000);
		await flushMicrotasks();
		expect(get(session).draftStableId).toBe('d1');
	});

	it('flush saves immediately, reports failures and coalesces with an in-flight save', async () => {
		const first = deferred<{ stableId: string }>();
		saveDraftMock.mockReturnValueOnce(first.promise).mockResolvedValue({ stableId: 'd2' });
		const session = beginNewCompose();

		session.noteChange(1, makeDraft({ body: 'v1' }));
		await vi.advanceTimersByTimeAsync(1000);
		session.noteChange(1, makeDraft({ body: 'v2' }));

		const flushPromise = session.flush();
		first.resolve({ stableId: 'd1' });
		await flushMicrotasks();
		await expect(flushPromise).resolves.toBe('saved');
		expect(saveDraftMock).toHaveBeenCalledTimes(2);
		expect(saveDraftMock.mock.calls[1][1]).toMatchObject({ body: 'v2' });

		// Nothing changed since → flush is a clean no-op.
		await expect(session.flush()).resolves.toBe('skipped');
		expect(saveDraftMock).toHaveBeenCalledTimes(2);

		saveDraftMock.mockRejectedValueOnce(new Error('save failed'));
		session.noteChange(1, makeDraft({ body: 'v3' }));
		await expect(session.flush()).resolves.toBe('failed');
		expect(get(session).saveError).toBeTruthy();
	});

	it('flush reports blocked while an attachment is being read', async () => {
		const session = beginNewCompose();
		session.noteChange(1, makeDraft());
		session.setAttachmentReading(true);
		await expect(session.flush()).resolves.toBe('blocked');
		expect(saveDraftMock).not.toHaveBeenCalled();
	});

	/*
	 * Over the backend's subject limit every autosave failed. It is not sent
	 * now, and the edit that brings the subject back under the limit saves.
	 */
	it('does not autosave a subject over the limit, and saves once it is shortened', async () => {
		saveDraftMock.mockResolvedValue({ stableId: 'd1' });
		const session = beginNewCompose();

		session.noteChange(1, makeDraft({ subject: 'a'.repeat(501) }));
		await vi.advanceTimersByTimeAsync(10_000);
		expect(saveDraftMock).not.toHaveBeenCalled();
		await expect(session.flush()).resolves.toBe('blocked');
		expect(saveDraftMock).not.toHaveBeenCalled();

		session.noteChange(1, makeDraft({ subject: 'a'.repeat(500) }));
		await vi.advanceTimersByTimeAsync(10_000);
		expect(saveDraftMock).toHaveBeenCalledTimes(1);
	});

	it('prepareForSend cancels the pending autosave and returns the settled identity', async () => {
		const inFlight = deferred<{ stableId: string }>();
		saveDraftMock.mockReturnValueOnce(inFlight.promise);
		const session = beginNewCompose();

		// Pending debounce only → cancelled, nothing saved, no identity.
		session.noteChange(1, makeDraft());
		const idle = await session.prepareForSend();
		expect(idle).toBeNull();
		await vi.advanceTimersByTimeAsync(10_000);
		expect(saveDraftMock).not.toHaveBeenCalled();

		// In-flight save → prepareForSend waits for the final chain id.
		session.noteChange(1, makeDraft({ body: 'v2' }));
		await vi.advanceTimersByTimeAsync(1000);
		expect(saveDraftMock).toHaveBeenCalledTimes(1);
		const pending = session.prepareForSend();
		inFlight.resolve({ stableId: 'd1' });
		await flushMicrotasks();
		await expect(pending).resolves.toBe('d1');
	});

	it('discard deletes the settled draft, retrying once when the delete races the append', async () => {
		saveDraftMock.mockResolvedValue({ stableId: 'd1' });
		deleteMessageMock.mockRejectedValueOnce(new Error('404')).mockResolvedValueOnce(undefined);
		const session = beginNewCompose();

		session.noteChange(1, makeDraft());
		await vi.advanceTimersByTimeAsync(1000);
		await flushMicrotasks();

		const discardPromise = session.discard();
		await flushMicrotasks();
		expect(deleteMessageMock).toHaveBeenCalledTimes(1);
		await vi.advanceTimersByTimeAsync(1500);
		expect(deleteMessageMock).toHaveBeenCalledTimes(2);
		await expect(discardPromise).resolves.toBe('d1');
		expect(deleteMessageMock).toHaveBeenCalledWith('d1');
		expect(get(session).draftStableId).toBeNull();
	});

	it('discard of a never-persisted compose deletes nothing', async () => {
		const session = beginNewCompose();
		session.noteChange(1, makeDraft());
		await expect(session.discard()).resolves.toBeNull();
		expect(deleteMessageMock).not.toHaveBeenCalled();
		// The pending autosave died with the session.
		await vi.advanceTimersByTimeAsync(10_000);
		expect(saveDraftMock).not.toHaveBeenCalled();
	});

	it('rebases the pristine baseline when the account becomes known instead of autosaving', async () => {
		const prefill = makeDraft({ body: 'opened draft' });
		const session = createComposeSession();
		session.begin({ accountId: null, draft: prefill, draftStableId: 'open-1' });

		session.noteChange(2, makeDraft({ body: 'opened draft' }));
		await vi.advanceTimersByTimeAsync(10_000);
		expect(saveDraftMock).not.toHaveBeenCalled();
		expect(get(session).savedFingerprint).toBe(
			composeSnapshotFingerprint(2, makeDraft({ body: 'opened draft' }))
		);
	});

	it('detach stops future autosaves but an in-flight save still finishes the chain', async () => {
		const inFlight = deferred<{ stableId: string }>();
		saveDraftMock.mockReturnValueOnce(inFlight.promise);
		const session = beginNewCompose();

		session.noteChange(1, makeDraft());
		await vi.advanceTimersByTimeAsync(1000);
		expect(saveDraftMock).toHaveBeenCalledTimes(1);

		session.detach();
		inFlight.resolve({ stableId: 'd1' });
		await flushMicrotasks();
		expect(get(session).draftStableId).toBe('d1');

		session.noteChange(1, makeDraft({ body: 'po unmountu' }));
		await vi.advanceTimersByTimeAsync(10_000);
		expect(saveDraftMock).toHaveBeenCalledTimes(1);
	});

	/*
	 * IMAP/SMTP audit B1-26: the Drafts list shows a save's row only once the
	 * backend has stored it, so a revision the composer's saves replaced can be
	 * opened again in the meantime, and it showed the old text.
	 */
	describe('newestSaveOf, for a replaced revision opened again', () => {
		function beginOpenedDraft(session = createComposeSession()) {
			session.begin({
				accountId: 1,
				draft: makeDraft({ body: 'opened' }),
				draftStableId: 'open-1'
			});
			return session;
		}

		it('hands over the newest save of the draft after the composer is gone', async () => {
			saveDraftMock
				.mockResolvedValueOnce({ stableId: 'd1' })
				.mockResolvedValueOnce({ stableId: 'd2' });
			const session = beginOpenedDraft();

			session.noteChange(1, makeDraft({ body: 'first edit' }));
			await vi.advanceTimersByTimeAsync(3000);
			session.noteChange(1, makeDraft({ body: 'second edit' }));
			await vi.advanceTimersByTimeAsync(3000);
			session.detach();

			const expected = {
				draftStableId: 'd2',
				accountId: 1,
				draft: makeDraft({ body: 'second edit' })
			};
			await expect(session.newestSaveOf('open-1')).resolves.toEqual(expected);
			await expect(session.newestSaveOf('d1')).resolves.toEqual(expected);
			// The newest save is not replaced: its row opens it from the server.
			await expect(session.newestSaveOf('d2')).resolves.toBeNull();
			await expect(session.newestSaveOf('draft-of-another-compose')).resolves.toBeNull();
		});

		it('counts a save still in flight when the composer was left', async () => {
			const inFlight = deferred<{ stableId: string }>();
			saveDraftMock.mockReturnValueOnce(inFlight.promise);
			const session = beginOpenedDraft();

			session.noteChange(1, makeDraft({ body: 'edited' }));
			await vi.advanceTimersByTimeAsync(3000);
			session.detach();
			const newest = session.newestSaveOf('open-1');
			inFlight.resolve({ stableId: 'd1' });

			await expect(newest).resolves.toEqual({
				draftStableId: 'd1',
				accountId: 1,
				draft: makeDraft({ body: 'edited' })
			});
		});

		it('hands over what the last successful save carried, not a failed save or later edits', async () => {
			saveDraftMock
				.mockResolvedValueOnce({ stableId: 'd1' })
				.mockRejectedValueOnce(new Error('500'));
			const session = beginOpenedDraft();

			session.noteChange(1, makeDraft({ body: 'saved' }));
			await vi.advanceTimersByTimeAsync(3000);
			session.noteChange(1, makeDraft({ body: 'not saved' }));
			await vi.advanceTimersByTimeAsync(3000);
			session.noteChange(1, makeDraft({ body: 'left unsaved' }));
			session.detach();

			await expect(session.newestSaveOf('open-1')).resolves.toEqual({
				draftStableId: 'd1',
				accountId: 1,
				draft: makeDraft({ body: 'saved' })
			});
		});

		it('hands over the account the newest save went to, after a switch of the From account', async () => {
			saveDraftMock.mockResolvedValue({ stableId: 'd1' });
			const session = beginOpenedDraft();

			session.noteChange(2, makeDraft({ body: 'sent from the other account' }));
			await vi.advanceTimersByTimeAsync(3000);
			session.detach();

			expect(saveDraftMock).toHaveBeenLastCalledWith(2, expect.anything(), 'open-1');
			await expect(session.newestSaveOf('open-1')).resolves.toMatchObject({
				draftStableId: 'd1',
				accountId: 2
			});
		});

		it('forgets the draft once another compose begins, a send ends it or a discard deletes it', async () => {
			saveDraftMock.mockResolvedValue({ stableId: 'd1' });
			deleteMessageMock.mockResolvedValue(undefined);
			type Session = ReturnType<typeof createComposeSession>;
			const closes: ((session: Session) => Promise<unknown>)[] = [
				async (session) => beginNewCompose(session),
				async (session) => session.end(),
				(session) => session.discard()
			];
			for (const close of closes) {
				const session = beginOpenedDraft();
				session.noteChange(1, makeDraft({ body: 'edited' }));
				await vi.advanceTimersByTimeAsync(3000);

				await close(session);

				await expect(session.newestSaveOf('open-1')).resolves.toBeNull();
			}
		});

		it('a compose continuing the newest save keeps the revisions it replaced', async () => {
			saveDraftMock
				.mockResolvedValueOnce({ stableId: 'd1' })
				.mockResolvedValueOnce({ stableId: 'd2' });
			const session = beginOpenedDraft();
			session.noteChange(1, makeDraft({ body: 'first compose' }));
			await vi.advanceTimersByTimeAsync(3000);
			session.detach();

			const reopened = await session.newestSaveOf('open-1');
			if (!reopened) throw new Error('the first compose left no newest save');
			session.begin({
				accountId: 1,
				draft: reopened.draft,
				draftStableId: reopened.draftStableId,
				continuesNewestSave: true
			});
			// Nothing new yet: the reopened draft is the saved state, as an opened one is.
			await expect(session.newestSaveOf('open-1')).resolves.toEqual({
				draftStableId: 'd1',
				accountId: 1,
				draft: makeDraft({ body: 'first compose' })
			});
			session.noteChange(1, makeDraft({ body: 'second compose' }));
			await vi.advanceTimersByTimeAsync(3000);
			expect(saveDraftMock).toHaveBeenLastCalledWith(1, expect.anything(), 'd1');
			session.detach();

			const expected = {
				draftStableId: 'd2',
				accountId: 1,
				draft: makeDraft({ body: 'second compose' })
			};
			await expect(session.newestSaveOf('open-1')).resolves.toEqual(expected);
			await expect(session.newestSaveOf('d1')).resolves.toEqual(expected);
		});
	});

	it('end drops the result of a save still in flight', async () => {
		const inFlight = deferred<{ stableId: string }>();
		saveDraftMock.mockReturnValueOnce(inFlight.promise);
		const session = beginNewCompose();

		session.noteChange(1, makeDraft());
		await vi.advanceTimersByTimeAsync(1000);
		session.end();
		inFlight.resolve({ stableId: 'd1' });
		await flushMicrotasks();
		expect(get(session).draftStableId).toBeNull();
		expect(get(session).saving).toBe(false);
	});
	/*
	 * IMAP/SMTP audit B1-25: every stored revision uploads the whole message and
	 * holds the account's sync lane while it does, so a draft with large
	 * attachments saves at most once a minute once it has been saved.
	 */
	describe('a draft with large attachments', () => {
		const MB = 1024 * 1024;

		function attachment(localId: string, size: number): ComposeAttachment {
			return {
				localId,
				fileName: `${localId}.bin`,
				contentType: 'application/octet-stream',
				base64Data: 'QUJD',
				size
			};
		}

		function largeDraft(body: string): ComposeDraft {
			return makeDraft({ body, attachments: [attachment('a1', 6 * MB)] });
		}

		it('saves at most once a minute while it is edited, and edits do not push the save back', async () => {
			saveDraftMock.mockResolvedValue({ stableId: 'd1' });
			const session = beginNewCompose();

			session.noteChange(1, largeDraft('v0'));
			await vi.advanceTimersByTimeAsync(1000);
			expect(saveDraftMock).toHaveBeenCalledTimes(1);
			const firstSaveAt = Date.now();

			// An edit every 2 s for 70 s, never the 3 s pause the steady debounce waits
			// for, so only the interval brings the next save, and none after it.
			let secondSaveAt: number | null = null;
			for (let edit = 1; edit <= 35; edit++) {
				session.noteChange(1, largeDraft(`v${edit}`));
				await vi.advanceTimersByTimeAsync(2000);
				if (secondSaveAt == null && saveDraftMock.mock.calls.length === 2)
					secondSaveAt = Date.now();
			}

			expect(secondSaveAt).toBe(firstSaveAt + 60_000);
			expect(saveDraftMock).toHaveBeenCalledTimes(2);
			expect(saveDraftMock.mock.calls[1][1]).toMatchObject({ body: 'v30' });
		});

		it('saves 3 s after a pause again once its attachments fall below the large size', async () => {
			saveDraftMock.mockResolvedValue({ stableId: 'd1' });
			const session = beginNewCompose();

			session.noteChange(1, largeDraft('v0'));
			await vi.advanceTimersByTimeAsync(1000);
			expect(saveDraftMock).toHaveBeenCalledTimes(1);

			session.noteChange(1, makeDraft({ body: 'v1', attachments: [attachment('a2', MB)] }));
			await vi.advanceTimersByTimeAsync(3000);
			expect(saveDraftMock).toHaveBeenCalledTimes(2);
		});

		it('saves at once when flushed, whatever the interval', async () => {
			saveDraftMock.mockResolvedValue({ stableId: 'd1' });
			const session = beginNewCompose();

			session.noteChange(1, largeDraft('v0'));
			await vi.advanceTimersByTimeAsync(1000);
			session.noteChange(1, largeDraft('v1'));

			await expect(session.flush()).resolves.toBe('saved');
			expect(saveDraftMock).toHaveBeenCalledTimes(2);
		});
	});
});

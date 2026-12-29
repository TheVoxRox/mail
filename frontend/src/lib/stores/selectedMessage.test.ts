// @vitest-environment jsdom
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { get } from 'svelte/store';
import type { MailContentResponse, MailDetailResponse } from '#lib/types.js';

const { getMessageDetailMock, getMessageContentMock, reloadCurrentPageMock } = vi.hoisted(() => ({
	getMessageDetailMock: vi.fn(),
	getMessageContentMock: vi.fn(),
	reloadCurrentPageMock: vi.fn()
}));

vi.mock('#lib/api/mailRead.js', () => ({
	getMessageDetail: getMessageDetailMock,
	getMessageContent: getMessageContentMock
}));
vi.mock('#lib/stores/messages.js', () => ({
	reloadCurrentPage: reloadCurrentPageMock
}));

// Real ApiError so `err instanceof ApiError` in the store matches.
import { ApiError } from '#lib/api/client.js';
import {
	clearSelection,
	forgetContentFromSender,
	patchSelectedMessageDetail,
	refreshSelectedDetail,
	selectMessage,
	selectedMessage
} from './selectedMessage.js';

function detail(stableId: string, seen = true): MailDetailResponse {
	return { stableId, subject: 'Subject', seen } as unknown as MailDetailResponse;
}

/** Lets the requests the mocks answered at once settle. */
async function settle(): Promise<void> {
	await new Promise((resolve) => setTimeout(resolve, 0));
}
function content(): MailContentResponse {
	return { content: '<p>body</p>' } as unknown as MailContentResponse;
}

beforeEach(() => {
	getMessageDetailMock.mockReset();
	getMessageContentMock.mockReset();
	// The body is requested alongside the detail on every path, the failing
	// ones included, so it needs an answer even where a test is not about it.
	getMessageContentMock.mockResolvedValue(content());
	reloadCurrentPageMock.mockReset();
	selectedMessage.set(null);
});

afterEach(() => {
	vi.restoreAllMocks();
});

describe('selectMessage', () => {
	it('loads detail and content on success', async () => {
		getMessageDetailMock.mockResolvedValue(detail('ok-1'));
		getMessageContentMock.mockResolvedValue(content());

		await selectMessage('ok-1');

		const state = get(selectedMessage);
		expect(state?.detail).not.toBeNull();
		expect(state?.content).not.toBeNull();
		expect(state?.loading).toBe(false);
		expect(state?.notFound).toBe(false);
		expect(state?.error).toBeNull();
	});

	it('on a 404 flags notFound and reloads the list (ghost recovery)', async () => {
		getMessageDetailMock.mockRejectedValue(new ApiError(404, 'Not Found', null));

		await selectMessage('ghost-1');

		const state = get(selectedMessage);
		expect(state?.notFound).toBe(true);
		expect(state?.error).toBeNull();
		expect(state?.loading).toBe(false);
		expect(state?.detail).toBeNull();
		expect(reloadCurrentPageMock).toHaveBeenCalledOnce();
	});

	it('on a non-404 error surfaces the error and does not reload', async () => {
		getMessageDetailMock.mockRejectedValue(new ApiError(503, 'Service Unavailable', null));

		await selectMessage('err-1');

		const state = get(selectedMessage);
		expect(state?.error).not.toBeNull();
		expect(state?.notFound).toBe(false);
		expect(reloadCurrentPageMock).not.toHaveBeenCalled();
	});

	it('asks for the body without waiting for the detail', async () => {
		let resolveDetail!: (value: MailDetailResponse) => void;
		getMessageDetailMock.mockReturnValue(new Promise((resolve) => (resolveDetail = resolve)));
		getMessageContentMock.mockResolvedValue(content());

		const selecting = selectMessage('par-1');

		expect(getMessageContentMock).toHaveBeenCalledWith('par-1');
		resolveDetail(detail('par-1'));
		await selecting;
		expect(get(selectedMessage)?.content).not.toBeNull();
	});

	it('holds a body that arrives first until the detail is there', async () => {
		let resolveDetail!: (value: MailDetailResponse) => void;
		getMessageDetailMock.mockReturnValue(new Promise((resolve) => (resolveDetail = resolve)));
		getMessageContentMock.mockResolvedValue(content());

		const selecting = selectMessage('order-1');
		await Promise.resolve();

		expect(get(selectedMessage)?.content).toBeNull();
		resolveDetail(detail('order-1'));
		await selecting;
		const state = get(selectedMessage);
		expect(state?.detail).not.toBeNull();
		expect(state?.content).not.toBeNull();
	});

	it('keeps the header when only the body fails', async () => {
		getMessageDetailMock.mockResolvedValue(detail('body-err-1'));
		getMessageContentMock.mockRejectedValue(new ApiError(502, 'Bad Gateway', null));

		await selectMessage('body-err-1');

		const state = get(selectedMessage);
		expect(state?.detail).not.toBeNull();
		expect(state?.content).toBeNull();
		expect(state?.error).not.toBeNull();
		expect(state?.loading).toBe(false);
	});

	it('reports a detail failure once when the body fails with it', async () => {
		getMessageDetailMock.mockRejectedValue(new ApiError(404, 'Not Found', null));
		getMessageContentMock.mockRejectedValue(new ApiError(404, 'Not Found', null));

		await selectMessage('ghost-2');

		const state = get(selectedMessage);
		expect(state?.notFound).toBe(true);
		expect(state?.error).toBeNull();
		expect(reloadCurrentPageMock).toHaveBeenCalledOnce();
	});
});

/*
 * A message reopened from the cache is shown from it at once and asked for
 * again behind it: another client may have changed its flags, which the cache
 * never hears of, and opening a message decides from the detail whether to mark
 * it read (#1114).
 */
describe('selectMessage on a cached message', () => {
	async function openOnce(stableId: string): Promise<void> {
		getMessageDetailMock.mockResolvedValueOnce(detail(stableId, true));
		await selectMessage(stableId);
		getMessageDetailMock.mockReset();
	}

	it('replaces the cached detail with a changed one from the backend', async () => {
		await openOnce('reval-1');
		getMessageDetailMock.mockResolvedValue(detail('reval-1', false));

		await selectMessage('reval-1');
		await settle();

		expect(getMessageDetailMock).toHaveBeenCalledWith('reval-1');
		expect(get(selectedMessage)?.detail?.seen).toBe(false);
	});

	it('keeps the fresh copy for the next open as well', async () => {
		await openOnce('reval-2');
		getMessageDetailMock.mockResolvedValue(detail('reval-2', false));
		await selectMessage('reval-2');
		await settle();

		// The backend is slow this time: the pane shows the cache until it answers.
		getMessageDetailMock.mockReturnValue(new Promise(() => undefined));
		void selectMessage('reval-2');

		expect(get(selectedMessage)?.detail?.seen).toBe(false);
	});

	it('leaves the shown detail alone when nothing changed', async () => {
		await openOnce('reval-3');
		const shown = get(selectedMessage)?.detail;
		getMessageDetailMock.mockResolvedValue(detail('reval-3', true));

		await selectMessage('reval-3');
		await settle();

		expect(get(selectedMessage)?.detail).toBe(shown);
	});

	it('yields to a flag the app changed while the request was out', async () => {
		await openOnce('reval-4');
		let answer!: (value: MailDetailResponse) => void;
		getMessageDetailMock.mockReturnValue(new Promise((resolve) => (answer = resolve)));

		await selectMessage('reval-4');
		// The user marks it unread; the backend then answers with what it read
		// before that write landed, which also carries a flag another client set.
		patchSelectedMessageDetail('reval-4', { seen: false });
		answer({ ...detail('reval-4', true), flagged: true });
		await settle();

		expect(get(selectedMessage)?.detail?.seen).toBe(false);
		// Nor does the stale answer settle in the cache for the next open.
		getMessageDetailMock.mockReturnValue(new Promise(() => undefined));
		void selectMessage('reval-4');
		expect(get(selectedMessage)?.detail?.seen).toBe(false);
	});

	it('does not write into a message opened since', async () => {
		await openOnce('reval-5');
		let answer!: (value: MailDetailResponse) => void;
		getMessageDetailMock.mockReturnValue(new Promise((resolve) => (answer = resolve)));
		await selectMessage('reval-5');

		getMessageDetailMock.mockResolvedValue(detail('reval-6', true));
		await selectMessage('reval-6');
		answer(detail('reval-5', false));
		await settle();

		expect(get(selectedMessage)?.stableId).toBe('reval-6');
		expect(get(selectedMessage)?.detail?.stableId).toBe('reval-6');
	});

	it('keeps the cached detail when the request fails', async () => {
		await openOnce('reval-7');
		getMessageDetailMock.mockRejectedValue(new ApiError(503, 'Service Unavailable', null));

		await selectMessage('reval-7');
		await settle();

		const state = get(selectedMessage);
		expect(state?.detail?.seen).toBe(true);
		expect(state?.error).toBeNull();
		expect(state?.notFound).toBe(false);
	});

	// The open decides from the detail whether to mark the message read, and a
	// cached copy is not one to decide from until the backend has answered.
	it('says the cached copy is being asked for again until the backend answers', async () => {
		await openOnce('reval-8');
		expect(get(selectedMessage)?.revalidating).toBe(false);
		let answer!: (value: MailDetailResponse) => void;
		getMessageDetailMock.mockReturnValue(new Promise((resolve) => (answer = resolve)));

		await selectMessage('reval-8');
		expect(get(selectedMessage)?.revalidating).toBe(true);

		answer(detail('reval-8', false));
		await settle();
		const state = get(selectedMessage);
		expect(state?.revalidating).toBe(false);
		expect(state?.detail?.seen).toBe(false);
	});

	it('settles the open when the answer changes nothing or fails', async () => {
		await openOnce('reval-9');
		getMessageDetailMock.mockResolvedValue(detail('reval-9', true));
		await selectMessage('reval-9');
		await settle();
		expect(get(selectedMessage)?.revalidating).toBe(false);

		getMessageDetailMock.mockRejectedValue(new ApiError(503, 'Service Unavailable', null));
		await selectMessage('reval-9');
		await settle();
		expect(get(selectedMessage)?.revalidating).toBe(false);
	});

	it('lets an earlier open of the same message settle nothing of the one on show', async () => {
		await openOnce('reval-10');
		let first!: (value: MailDetailResponse) => void;
		getMessageDetailMock.mockReturnValueOnce(new Promise((resolve) => (first = resolve)));
		await selectMessage('reval-10');
		getMessageDetailMock.mockReturnValueOnce(new Promise(() => undefined));
		await selectMessage('reval-10');

		first(detail('reval-10', true));
		await settle();

		expect(get(selectedMessage)?.revalidating).toBe(true);
	});
});

describe('refreshSelectedDetail', () => {
	async function open(stableId: string, seen = true): Promise<void> {
		getMessageDetailMock.mockResolvedValueOnce(detail(stableId, seen));
		await selectMessage(stableId);
		getMessageDetailMock.mockReset();
	}

	it('shows what another client changed in the open message', async () => {
		await open('refresh-1');
		getMessageDetailMock.mockResolvedValue(detail('refresh-1', false));

		await refreshSelectedDetail();

		expect(getMessageDetailMock).toHaveBeenCalledWith('refresh-1');
		expect(get(selectedMessage)?.detail?.seen).toBe(false);
	});

	it('keeps the answer for the next open of the message', async () => {
		await open('refresh-2');
		getMessageDetailMock.mockResolvedValue(detail('refresh-2', false));
		await refreshSelectedDetail();

		clearSelection();
		getMessageDetailMock.mockReturnValue(new Promise(() => undefined));
		void selectMessage('refresh-2');

		expect(get(selectedMessage)?.detail?.seen).toBe(false);
	});

	it('leaves the shown detail alone when nothing changed', async () => {
		await open('refresh-3');
		const shown = get(selectedMessage)?.detail;
		getMessageDetailMock.mockResolvedValue(detail('refresh-3', true));

		await refreshSelectedDetail();

		expect(get(selectedMessage)?.detail).toBe(shown);
	});

	it('yields to a flag the app changed while the request was out', async () => {
		await open('refresh-4');
		let answer!: (value: MailDetailResponse) => void;
		getMessageDetailMock.mockReturnValue(new Promise((resolve) => (answer = resolve)));

		const refreshed = refreshSelectedDetail();
		// The user flags it; the backend then answers with what it read before.
		patchSelectedMessageDetail('refresh-4', { flagged: true });
		answer(detail('refresh-4', false));
		await refreshed;

		const shown = get(selectedMessage)?.detail;
		expect(shown?.flagged).toBe(true);
		expect(shown?.seen).toBe(true);
	});

	it('does not write into a message opened since', async () => {
		await open('refresh-5');
		let answer!: (value: MailDetailResponse) => void;
		getMessageDetailMock.mockReturnValueOnce(new Promise((resolve) => (answer = resolve)));
		const refreshed = refreshSelectedDetail();

		getMessageDetailMock.mockResolvedValue(detail('refresh-6', true));
		await selectMessage('refresh-6');
		answer(detail('refresh-5', false));
		await refreshed;

		expect(get(selectedMessage)?.detail?.stableId).toBe('refresh-6');
	});

	it('asks nothing when no message is open', async () => {
		clearSelection();

		await refreshSelectedDetail();

		expect(getMessageDetailMock).not.toHaveBeenCalled();
	});

	it('keeps the shown detail when the request fails', async () => {
		await open('refresh-7');
		getMessageDetailMock.mockRejectedValue(new ApiError(503, 'Service Unavailable', null));

		await refreshSelectedDetail();

		const state = get(selectedMessage);
		expect(state?.detail?.seen).toBe(true);
		expect(state?.error).toBeNull();
	});
});

describe('forgetContentFromSender', () => {
	const from = (senderEmail: string, allowed: boolean): MailContentResponse => ({
		content: '<p>body</p>',
		bodyWithheld: false,
		bodyIncomplete: false,
		senderEmail,
		remoteImagesAllowedForSender: allowed,
		remoteImageTrustOffered: true
	});

	/*
	 * The case the function exists for: the sender's trust was taken back in the
	 * account settings, and a message of theirs is reopened from the cache. The
	 * cached body still says the images may load by themselves.
	 */
	it('makes the next open ask again, so a changed trust is not answered from the cache', async () => {
		getMessageDetailMock.mockImplementation((id: string) => Promise.resolve(detail(id)));
		getMessageContentMock.mockResolvedValue(from('News@Example.com', true));
		await selectMessage('trust-1');
		expect(get(selectedMessage)?.content?.remoteImagesAllowedForSender).toBe(true);

		// Without the call, this second answer is never asked for.
		getMessageContentMock.mockResolvedValue(from('News@Example.com', false));
		await selectMessage('trust-1');
		expect(get(selectedMessage)?.content?.remoteImagesAllowedForSender).toBe(true);

		forgetContentFromSender(' news@example.com ');
		await selectMessage('trust-1');
		expect(get(selectedMessage)?.content?.remoteImagesAllowedForSender).toBe(false);
	});

	it('leaves other senders’ bodies in the cache', async () => {
		getMessageDetailMock.mockImplementation((id: string) => Promise.resolve(detail(id)));
		getMessageContentMock.mockResolvedValue(from('other@example.com', false));
		await selectMessage('trust-2');
		getMessageContentMock.mockClear();

		forgetContentFromSender('news@example.com');
		await selectMessage('trust-2');

		expect(getMessageContentMock).not.toHaveBeenCalled();
	});
});

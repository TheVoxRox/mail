/**
 * Store for the message list in the currently selected folder. Paginated
 * state built on `createPagedListStore`; local mutations for optimistic
 * content changes.
 */
import { get } from 'svelte/store';
import { listMessages } from '#lib/api/mailRead.js';
import { getClientConfigSnapshot } from '#lib/stores/clientConfig.js';
import { createPagedListStore, type PagedListState } from './createPagedListStore.js';
import type { MailSummaryResponse } from '#lib/types.js';

interface MessagesContext {
	accountId: number;
	folderName: string;
	page: number;
	size: number;
}

export type MessagesState = PagedListState<MessagesContext, MailSummaryResponse>;

const store = createPagedListStore<MessagesContext, MailSummaryResponse>(
	(ctx) => listMessages(ctx.accountId, ctx.folderName, { page: ctx.page, size: ctx.size }),
	{ atPage: (ctx, page) => ({ ...ctx, page }) }
);

export const messagesState = store.state;

/**
 * Loads a page of messages and stores it in `messagesState`. If another
 * `loadPage` with a different context starts before this one finishes, the
 * old result is discarded.
 */
export async function loadPage(
	accountId: number,
	folderName: string,
	page = 0,
	size?: number
): Promise<void> {
	const finalSize = size ?? getClientConfigSnapshot().mailDefaultPageSize;
	await store.load({ accountId, folderName, page, size: finalSize });
}

/**
 * Turns to another page of the folder on screen, which stays there until the
 * page is in. Answers whether this call brought the page now shown (`turnTo`).
 */
export async function turnToPage(page: number): Promise<boolean> {
	const shown = get(store.state);
	return shown.status === 'ready' && store.turnTo({ ...shown.context, page });
}

/** Reloads the current page (e.g. after sync_completed). */
export function reloadCurrentPage(): Promise<void> | void {
	return store.reload();
}

/**
 * Optimistic patch of flag-style fields on one row of the current list
 * (callback after a successful PATCH). The server state equals the patch at
 * that point, so no page reload is needed — a reload would re-hit the list
 * endpoint (which also dispatches a background folder sync) for data we
 * already have.
 */
export function patchMessageLocally(
	stableId: string,
	patch: Partial<Pick<MailSummaryResponse, 'seen' | 'flagged' | 'answered'>>
): void {
	store.mutateReadyPage((page) => ({
		...page,
		content: page.content.map((m) => (m.stableId === stableId ? { ...m, ...patch } : m))
	}));
}

/** Optimistic mutation of the `seen` flag in the current list (callback after PATCH). */
export function markSeenLocally(stableId: string, seen: boolean): void {
	patchMessageLocally(stableId, { seen });
}

/**
 * Removes a message from the current list (use after DELETE).
 *
 * The last row of a page is not taken away while the folder holds more: the
 * list would say the folder is empty and draw no pager to leave by. The page is
 * loaded again instead, and the row stays until the new one arrives, as every
 * row does through a reload, marked as leaving.
 */
export function removeMessageLocally(stableId: string): void {
	const shown = get(store.state);
	if (
		shown.status === 'ready' &&
		shown.page.totalElements > 1 &&
		shown.page.content.length === 1 &&
		shown.page.content[0].stableId === stableId
	) {
		void store.reload([stableId]);
		return;
	}
	store.mutateReadyPage((page) => {
		const content = page.content.filter((m) => m.stableId !== stableId);
		if (content.length === page.content.length) return page;
		return { ...page, content, totalElements: Math.max(0, page.totalElements - 1) };
	});
}

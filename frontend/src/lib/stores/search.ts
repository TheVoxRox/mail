/**
 * Store for full-text search results (`GET /messages/account/{id}/search`).
 * Parallel model to `messages.ts` built on the shared `createPagedListStore`.
 */
import { get } from 'svelte/store';
import { searchMessages } from '#lib/api/mailRead.js';
import { getClientConfigSnapshot } from '#lib/stores/clientConfig.js';
import { createPagedListStore } from './createPagedListStore.js';
import type { MailSummaryResponse } from '#lib/types.js';

interface SearchContext {
	accountId: number;
	query: string;
	page: number;
	size: number;
}

const store = createPagedListStore<SearchContext, MailSummaryResponse>(
	(ctx) => searchMessages(ctx.accountId, ctx.query, { page: ctx.page, size: ctx.size }),
	{ atPage: (ctx, page) => ({ ...ctx, page }) }
);

export const searchState = store.state;

/** Another page of the results on screen leaves them there until it is in. */
export async function runSearch(
	accountId: number,
	query: string,
	page = 0,
	size?: number
): Promise<void> {
	const finalSize = size ?? getClientConfigSnapshot().mailDefaultPageSize;
	const context = { accountId, query, page, size: finalSize };
	const shown = get(store.state);
	const isSameSearch =
		shown.status === 'ready' &&
		shown.context.accountId === accountId &&
		shown.context.query === query;
	await (isSameSearch ? store.turnTo(context) : store.load(context));
}

/** Re-runs the current search (e.g. after a row action mutates a result). */
export function reloadSearch(): Promise<void> | void {
	return store.reload();
}

/**
 * Sets one result's read state in place, without searching again: a row whose
 * read state changed is still a match, so nothing needs to be fetched, and the
 * row says its new state at once rather than a round trip later.
 */
export function markSearchResultSeenLocally(stableId: string, seen: boolean): void {
	store.mutateReadyPage((page) => {
		if (!page.content.some((m) => m.stableId === stableId && m.seen !== seen)) return page;
		return {
			...page,
			content: page.content.map((m) => (m.stableId === stableId ? { ...m, seen } : m))
		};
	});
}

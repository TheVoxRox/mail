/**
 * Generic store for a paginated list over a single context (typically
 * account+folder+page or account+query+page).
 *
 * Holds an `idle | loading | ready | error` state with a cancel token —
 * if another `load(ctx)` is invoked, the previous run's result is
 * discarded so the UI never shows "stale" data after a fast context
 * switch.
 *
 * A `reload` of a ready list keeps the page it has until the new one
 * arrives, instead of passing through `loading` (#1104). Every list renders
 * its rows only while `ready`, so `loading` takes the grid out of the page,
 * and the cell focus was in goes with it: a screen reader then hears focus
 * fall to the document and come back. Showing the previous page of the same
 * view for one round trip is not stale in the sense above, because nothing
 * else could be on screen for that view meanwhile. `refreshing` marks that
 * round trip, for whatever has to wait for the page the reload brings, as a
 * focus restore does: the rows it would land on may be about to change.
 */
import { writable, get, type Writable } from 'svelte/store';
import { toError } from '#lib/api/errors.js';
import { lastPageIfPastEnd } from '#lib/paging.js';
import type { PagedResponse } from '#lib/types.js';

export type PagedListState<TContext, TItem> =
	| { status: 'idle' }
	| { status: 'loading'; context: TContext }
	| { status: 'ready'; context: TContext; page: PagedResponse<TItem>; refreshing?: true }
	| { status: 'error'; context: TContext; error: Error };

interface PagedListStore<TContext, TItem> {
	state: Writable<PagedListState<TContext, TItem>>;
	load(context: TContext): Promise<void>;
	/**
	 * Reloads the current context (no-op in idle state). A ready list stays
	 * ready, on its current page and `refreshing`, until the new page replaces
	 * it.
	 */
	reload(): Promise<void> | void;
	/**
	 * Atomic mutation of the `ready` page — for optimistic content changes
	 * (e.g. flag, item deletion). No-op in other states.
	 */
	mutateReadyPage(mutator: (page: PagedResponse<TItem>) => PagedResponse<TItem>): void;
}

interface PagedListOptions<TContext> {
	/**
	 * `context` at another page. A store that has it answers a page past the end
	 * of the list with the last page there is, and stays on that page in later
	 * reloads (`lastPageIfPastEnd`). Left out by a list whose page is named
	 * elsewhere, as the search has it in the URL.
	 */
	atPage?: (context: TContext, page: number) => TContext;
}

export function createPagedListStore<TContext, TItem>(
	loader: (context: TContext) => Promise<PagedResponse<TItem>>,
	{ atPage }: PagedListOptions<TContext> = {}
): PagedListStore<TContext, TItem> {
	const state = writable<PagedListState<TContext, TItem>>({ status: 'idle' });
	let token = 0;

	async function load(context: TContext): Promise<void> {
		const current = ++token;
		state.set({ status: 'loading', context });
		await fetchInto(context, current);
	}

	/** Fetches `context` and stores what it answers, unless a newer fetch started since `current`. */
	async function fetchInto(asked: TContext, current: number): Promise<void> {
		let context = asked;
		try {
			let page = await loader(context);
			if (current !== token) return;
			for (let back = lastPageIfPastEnd(page); atPage && back !== null;) {
				context = atPage(context, back);
				page = await loader(context);
				if (current !== token) return;
				back = lastPageIfPastEnd(page);
			}
			state.set({ status: 'ready', context, page });
		} catch (err) {
			if (current !== token) return;
			const error = toError(err);
			state.set({ status: 'error', context, error });
		}
	}

	function reload(): Promise<void> | void {
		const snapshot = get(state);
		if (snapshot.status === 'idle') return;
		if (snapshot.status !== 'ready') return load(snapshot.context);
		const current = ++token;
		state.set({ ...snapshot, refreshing: true });
		return fetchInto(snapshot.context, current);
	}

	function mutateReadyPage(mutator: (page: PagedResponse<TItem>) => PagedResponse<TItem>): void {
		state.update((snapshot) => {
			if (snapshot.status !== 'ready') return snapshot;
			return { ...snapshot, page: mutator(snapshot.page) };
		});
	}

	return { state, load, reload, mutateReadyPage };
}

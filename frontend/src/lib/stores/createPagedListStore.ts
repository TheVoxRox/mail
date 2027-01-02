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
 * `leaving` names the items on that page which are already gone, so that a key
 * pressed on such a row meanwhile is not taken for one on a message still there.
 *
 * `turnTo` does the same for another page of the same list. The pager is part of
 * the `ready` view, so `loading` took the pressed button out of the page and
 * focus fell to the document at every turn. The page on screen keeps its own
 * context until the new one replaces both, so what is done to its rows
 * meanwhile is done to them.
 */
import { writable, get, type Writable } from 'svelte/store';
import { toError } from '#lib/api/errors.js';
import { lastPageIfPastEnd } from '#lib/paging.js';
import type { PagedResponse } from '#lib/types.js';

export type PagedListState<TContext, TItem> =
	| { status: 'idle' }
	| { status: 'loading'; context: TContext }
	| {
			status: 'ready';
			context: TContext;
			page: PagedResponse<TItem>;
			refreshing?: true;
			leaving?: readonly string[];
	  }
	| { status: 'error'; context: TContext; error: Error };

interface PagedListStore<TContext, TItem> {
	state: Writable<PagedListState<TContext, TItem>>;
	load(context: TContext): Promise<void>;
	/**
	 * Loads another page of the list on screen, which stays there, `refreshing`,
	 * until the new one arrives. A list that is not ready is loaded. A reload
	 * meanwhile asks for the new page too, and this resolves as the newest fetch
	 * does, whether or not an older one ever answers. The answer is whether this
	 * turn brought the page now on screen: false after a failure, and when a later
	 * turn or load took its place, whose caller is the one to say which page is
	 * there.
	 */
	turnTo(context: TContext): Promise<boolean>;
	/**
	 * Reloads the current context (no-op in idle state). A ready list stays
	 * ready, on its current page and `refreshing`, until the new page replaces
	 * it. `leaving` are the ids of items the caller has just removed, kept in the
	 * state until that page arrives. Resolves once the list is up to date: with the
	 * newest fetch, when another has replaced this one.
	 */
	reload(leaving?: readonly string[]): Promise<void> | void;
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
	 * reloads (`lastPageIfPastEnd`). Without it such a page is left as it came.
	 */
	atPage?: (context: TContext, page: number) => TContext;
}

export function createPagedListStore<TContext, TItem>(
	loader: (context: TContext) => Promise<PagedResponse<TItem>>,
	{ atPage }: PagedListOptions<TContext> = {}
): PagedListStore<TContext, TItem> {
	const state = writable<PagedListState<TContext, TItem>>({ status: 'idle' });
	let token = 0;
	/** What the newest fetch asked for: during a turn not the context on screen. */
	let asked: TContext | null = null;
	/** Resolves once the newest fetch, whichever that will be, has answered. */
	let arrival = Promise.withResolvers<void>();
	/** Counts loads and turns, not reloads, which ask for the same page again. */
	let moves = 0;

	function load(context: TContext): Promise<void> {
		moves += 1;
		state.set({ status: 'loading', context });
		return fetchNewest(context);
	}

	async function turnTo(context: TContext): Promise<boolean> {
		const snapshot = get(state);
		if (snapshot.status === 'ready') {
			moves += 1;
			state.set({ ...snapshot, refreshing: true });
			void fetchNewest(context);
		} else {
			void load(context);
		}
		const move = moves;
		await arrival.promise;
		return move === moves && get(state).status === 'ready';
	}

	function fetchNewest(context: TContext): Promise<void> {
		asked = context;
		return fetchInto(context, ++token);
	}

	function arrive(answer: PagedListState<TContext, TItem>): void {
		state.set(answer);
		arrival.resolve();
		arrival = Promise.withResolvers<void>();
	}

	/** Fetches `context` and stores what it answers, unless a newer fetch started since `current`. */
	async function fetchInto(wanted: TContext, current: number): Promise<void> {
		let context = wanted;
		try {
			let page = await loader(context);
			if (current !== token) return;
			for (let back = lastPageIfPastEnd(page); atPage && back !== null;) {
				context = atPage(context, back);
				page = await loader(context);
				if (current !== token) return;
				back = lastPageIfPastEnd(page);
			}
			asked = context;
			arrive({ status: 'ready', context, page });
		} catch (err) {
			if (current !== token) return;
			const error = toError(err);
			arrive({ status: 'error', context, error });
		}
	}

	function reload(leaving: readonly string[] = []): Promise<void> | void {
		const snapshot = get(state);
		if (snapshot.status === 'idle') return;
		const arrived = arrival.promise;
		if (snapshot.status !== 'ready') {
			void load(snapshot.context);
			return arrived;
		}
		// A reload that supersedes another shows the same page: what was leaving still is.
		const gone = [...(snapshot.leaving ?? []), ...leaving];
		state.set({ ...snapshot, refreshing: true, ...(gone.length > 0 ? { leaving: gone } : {}) });
		// During a turn that is the new page, or the reload would undo the turn.
		void fetchNewest(asked ?? snapshot.context);
		return arrived;
	}

	function mutateReadyPage(mutator: (page: PagedResponse<TItem>) => PagedResponse<TItem>): void {
		state.update((snapshot) => {
			if (snapshot.status !== 'ready') return snapshot;
			return { ...snapshot, page: mutator(snapshot.page) };
		});
	}

	return { state, load, turnTo, reload, mutateReadyPage };
}

/** Whether the item is gone and its row stays only until the running reload ends. */
export function isLeaving(state: PagedListState<unknown, unknown>, stableId: string): boolean {
	return state.status === 'ready' && (state.leaving?.includes(stableId) ?? false);
}

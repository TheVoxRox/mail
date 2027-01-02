import { describe, expect, it } from 'vitest';
import { get } from 'svelte/store';
import { createPagedListStore, isLeaving } from './createPagedListStore.js';
import type { PagedResponse } from '#lib/types.js';

interface Ctx {
	id: number;
}
interface Item {
	stableId: string;
	seen?: boolean;
}

function makePage(items: Item[], totalElements?: number): PagedResponse<Item> {
	return {
		content: items,
		page: 0,
		size: items.length,
		totalElements: totalElements ?? items.length,
		totalPages: 1
	} as PagedResponse<Item>;
}

function deferred<T>() {
	let resolve!: (v: T) => void;
	let reject!: (e: unknown) => void;
	const promise = new Promise<T>((res, rej) => {
		resolve = res;
		reject = rej;
	});
	return { promise, resolve, reject };
}

/** Lets everything that is already answered run through. */
const flush = () => new Promise((resolve) => setTimeout(resolve));

describe('createPagedListStore', () => {
	it('starts in idle state', () => {
		const store = createPagedListStore<Ctx, Item>(async () => makePage([]));
		expect(get(store.state)).toEqual({ status: 'idle' });
	});

	it('transitions idle → loading → ready on success', async () => {
		const d = deferred<PagedResponse<Item>>();
		const store = createPagedListStore<Ctx, Item>(() => d.promise);
		const pending = store.load({ id: 1 });
		expect(get(store.state)).toEqual({ status: 'loading', context: { id: 1 } });
		d.resolve(makePage([{ stableId: 'a' }]));
		await pending;
		const snap = get(store.state);
		expect(snap.status).toBe('ready');
		if (snap.status === 'ready') {
			expect(snap.context).toEqual({ id: 1 });
			expect(snap.page.content).toHaveLength(1);
		}
	});

	it('transitions to error when the loader rejects', async () => {
		const store = createPagedListStore<Ctx, Item>(async () => {
			throw new Error('boom');
		});
		await store.load({ id: 1 });
		const snap = get(store.state);
		expect(snap.status).toBe('error');
		if (snap.status === 'error') {
			expect(snap.error.message).toBe('boom');
			expect(snap.context).toEqual({ id: 1 });
		}
	});

	it('wraps non-Error thrown values', async () => {
		const store = createPagedListStore<Ctx, Item>(async () => {
			throw 'plain string';
		});
		await store.load({ id: 1 });
		const snap = get(store.state);
		expect(snap.status).toBe('error');
		if (snap.status === 'error') {
			expect(snap.error.message).toBe('plain string');
		}
	});

	it('cancellation: stale result from earlier load is dropped after a newer load wins', async () => {
		const first = deferred<PagedResponse<Item>>();
		const second = deferred<PagedResponse<Item>>();
		const calls: Ctx[] = [];
		const store = createPagedListStore<Ctx, Item>((ctx) => {
			calls.push(ctx);
			return calls.length === 1 ? first.promise : second.promise;
		});

		const p1 = store.load({ id: 1 });
		const p2 = store.load({ id: 2 });

		// Resolve newer first, older second — older must NOT overwrite ready state.
		second.resolve(makePage([{ stableId: 'B' }]));
		await p2;
		first.resolve(makePage([{ stableId: 'A' }]));
		await p1;

		const snap = get(store.state);
		expect(snap.status).toBe('ready');
		if (snap.status === 'ready') {
			expect(snap.context).toEqual({ id: 2 });
			expect(snap.page.content.map((i) => i.stableId)).toEqual(['B']);
		}
	});

	it('cancellation also drops stale errors', async () => {
		const firstErr = deferred<PagedResponse<Item>>();
		const second = deferred<PagedResponse<Item>>();
		let call = 0;
		const store = createPagedListStore<Ctx, Item>(() => {
			call++;
			return call === 1 ? firstErr.promise : second.promise;
		});
		const p1 = store.load({ id: 1 });
		const p2 = store.load({ id: 2 });
		second.resolve(makePage([{ stableId: 'X' }]));
		await p2;
		firstErr.reject(new Error('old'));
		await p1;
		const snap = get(store.state);
		expect(snap.status).toBe('ready'); // not 'error'
	});

	it('reload re-runs the loader with the most recent context', async () => {
		let counter = 0;
		const store = createPagedListStore<Ctx, Item>(async (ctx) => {
			counter++;
			return makePage([{ stableId: `${ctx.id}-${counter}` }]);
		});
		await store.load({ id: 7 });
		await store.reload();
		const snap = get(store.state);
		expect(snap.status).toBe('ready');
		if (snap.status === 'ready') {
			expect(snap.context).toEqual({ id: 7 });
			expect(snap.page.content[0].stableId).toBe('7-2');
		}
	});

	it('reload keeps a ready page on screen until the new one arrives', async () => {
		// #1104: `loading` takes every list's grid out of the page, and focus with it.
		const second = deferred<PagedResponse<Item>>();
		let call = 0;
		const store = createPagedListStore<Ctx, Item>(() => {
			call++;
			return call === 1 ? Promise.resolve(makePage([{ stableId: 'old' }])) : second.promise;
		});
		await store.load({ id: 1 });
		const before = get(store.state);
		if (before.status !== 'ready') throw new Error('not ready');

		const pending = store.reload();
		const during = get(store.state);
		expect(during).toEqual({ ...before, refreshing: true });
		if (during.status === 'ready') expect(during.page).toBe(before.page);

		second.resolve(makePage([{ stableId: 'new' }]));
		await pending;
		const snap = get(store.state);
		expect(snap.status).toBe('ready');
		if (snap.status === 'ready') {
			expect(snap.page.content[0].stableId).toBe('new');
			expect(snap.refreshing).toBeUndefined();
		}
	});

	it('keeps refreshing through an optimistic change made during a reload', async () => {
		const second = deferred<PagedResponse<Item>>();
		let call = 0;
		const store = createPagedListStore<Ctx, Item>(() => {
			call++;
			return call === 1
				? Promise.resolve(makePage([{ stableId: 'a', seen: false }]))
				: second.promise;
		});
		await store.load({ id: 1 });
		const pending = store.reload();
		store.mutateReadyPage((page) => ({
			...page,
			content: page.content.map((i) => ({ ...i, seen: true }))
		}));
		const snap = get(store.state);
		expect(snap.status === 'ready' && snap.refreshing).toBe(true);
		second.resolve(makePage([{ stableId: 'a', seen: true }]));
		await pending;
	});

	it('a second reload during the first answers with its own page', async () => {
		const answers = [deferred<PagedResponse<Item>>(), deferred<PagedResponse<Item>>()];
		let call = 0;
		const store = createPagedListStore<Ctx, Item>(() => {
			call++;
			return call === 1
				? Promise.resolve(makePage([{ stableId: 'old' }]))
				: answers[call - 2].promise;
		});
		await store.load({ id: 1 });
		const first = store.reload();
		const second = store.reload();
		let settled = false;
		void first?.then(() => (settled = true));
		answers[0].resolve(makePage([{ stableId: 'first' }]));
		await flush();
		// Nobody is told that the list is up to date while it still shows the old page.
		expect(settled).toBe(false);
		let snap = get(store.state);
		expect(snap.status === 'ready' && snap.refreshing).toBe(true);
		answers[1].resolve(makePage([{ stableId: 'second' }]));
		await Promise.all([first, second]);
		snap = get(store.state);
		expect(snap.status === 'ready' && snap.page.content[0].stableId).toBe('second');
		expect(snap.status === 'ready' && snap.refreshing).toBeUndefined();
	});

	it('a load started during a reload wins over it', async () => {
		const reloaded = deferred<PagedResponse<Item>>();
		let call = 0;
		const store = createPagedListStore<Ctx, Item>((ctx) => {
			call++;
			if (call === 2) return reloaded.promise;
			return Promise.resolve(makePage([{ stableId: `page-${ctx.id}` }]));
		});
		await store.load({ id: 1 });
		const pending = store.reload();
		await store.load({ id: 2 });

		reloaded.resolve(makePage([{ stableId: 'reloaded-1' }]));
		await pending;
		const snap = get(store.state);
		expect(snap.status).toBe('ready');
		if (snap.status === 'ready') {
			expect(snap.context).toEqual({ id: 2 });
			expect(snap.page.content[0].stableId).toBe('page-2');
		}
	});

	it('a reload that fails leaves the ready page for the error', async () => {
		let call = 0;
		const store = createPagedListStore<Ctx, Item>(async () => {
			call++;
			if (call === 2) throw new Error('offline');
			return makePage([{ stableId: 'a' }]);
		});
		await store.load({ id: 1 });
		await store.reload();
		const snap = get(store.state);
		expect(snap.status).toBe('error');
		if (snap.status === 'error') expect(snap.error.message).toBe('offline');
	});

	it('reload of a list that is not ready yet loads it again', async () => {
		let fail = true;
		const store = createPagedListStore<Ctx, Item>(async () => {
			if (fail) throw new Error('first');
			return makePage([{ stableId: 'a' }]);
		});
		await store.load({ id: 1 });
		fail = false;
		const states: string[] = [];
		const unsubscribe = store.state.subscribe((s) => states.push(s.status));
		await store.reload();
		unsubscribe();
		expect(states).toEqual(['error', 'loading', 'ready']);
	});

	describe('turning to another page', () => {
		/** A loader whose answers the test gives, by the order they were asked for. */
		function held() {
			const asked: { ctx: Ctx; answer: ReturnType<typeof deferred<PagedResponse<Item>>> }[] = [];
			const store = createPagedListStore<Ctx, Item>((ctx) => {
				const answer = deferred<PagedResponse<Item>>();
				asked.push({ ctx, answer });
				return answer.promise;
			});
			return { store, asked };
		}

		async function onFirstPage() {
			const { store, asked } = held();
			const loaded = store.load({ id: 1 });
			asked[0].answer.resolve(makePage([{ stableId: 'a' }]));
			await loaded;
			return { store, asked };
		}

		it('keeps the page on screen, under its own context, until the new one arrives', async () => {
			const { store, asked } = await onFirstPage();

			const turned = store.turnTo({ id: 2 });
			expect(get(store.state)).toMatchObject({
				status: 'ready',
				context: { id: 1 },
				refreshing: true,
				page: { content: [{ stableId: 'a' }] }
			});

			asked[1].answer.resolve(makePage([{ stableId: 'b' }]));
			await turned;
			const landed = get(store.state);
			expect(landed).toMatchObject({ status: 'ready', context: { id: 2 } });
			expect(landed).not.toHaveProperty('refreshing');
		});

		it('is not undone by a reload meanwhile, and resolves once that has answered', async () => {
			const { store, asked } = await onFirstPage();
			let isTurned = false;
			const turned = store.turnTo({ id: 2 }).then(() => (isTurned = true));

			const reloaded = store.reload(['a']);
			expect(asked[2].ctx).toEqual({ id: 2 });
			expect(isLeaving(get(store.state), 'a')).toBe(true);

			asked[1].answer.resolve(makePage([{ stableId: 'stale' }]));
			// Past every microtask: a turn that waits for its own fetch alone is done by now.
			await new Promise((resolve) => setTimeout(resolve, 0));
			expect(isTurned).toBe(false);

			asked[2].answer.resolve(makePage([{ stableId: 'b' }]));
			await reloaded;
			await turned;
			expect(get(store.state)).toMatchObject({
				status: 'ready',
				context: { id: 2 },
				page: { content: [{ stableId: 'b' }] }
			});
		});

		it('resolves with the page a reload brought, though its own fetch never answers', async () => {
			const { store, asked } = await onFirstPage();
			const turned = store.turnTo({ id: 2 });
			void store.reload();
			asked[2].answer.resolve(makePage([{ stableId: 'b' }]));
			expect(await turned).toBe(true);
			expect(get(store.state)).toMatchObject({ status: 'ready', context: { id: 2 } });
		});

		it('that fails leaves the page for the error, which a reload asks for again', async () => {
			const { store, asked } = await onFirstPage();
			const turned = store.turnTo({ id: 2 });
			asked[1].answer.reject(new Error('gone'));
			await turned;
			expect(get(store.state)).toMatchObject({ status: 'error', context: { id: 2 } });

			void store.reload();
			expect(asked[2].ctx).toEqual({ id: 2 });
		});

		it('says whether it brought the page on screen', async () => {
			const { store, asked } = await onFirstPage();

			const first = store.turnTo({ id: 2 });
			const second = store.turnTo({ id: 3 });
			asked[1].answer.resolve(makePage([{ stableId: 'b' }]));
			asked[2].answer.resolve(makePage([{ stableId: 'c' }]));
			expect(await first).toBe(false);
			expect(await second).toBe(true);

			// A load is another list, or this one again from its start.
			const left = store.turnTo({ id: 4 });
			const other = store.load({ id: 5 });
			asked[3].answer.resolve(makePage([{ stableId: 'd' }]));
			asked[4].answer.resolve(makePage([{ stableId: 'e' }]));
			await other;
			expect(await left).toBe(false);

			// A reload asks for the page of the turn, which is then the turn's still.
			const kept = store.turnTo({ id: 6 });
			void store.reload();
			asked[5].answer.resolve(makePage([{ stableId: 'f' }]));
			asked[6].answer.resolve(makePage([{ stableId: 'f' }]));
			expect(await kept).toBe(true);

			const failed = store.turnTo({ id: 7 });
			asked[7].answer.reject(new Error('gone'));
			expect(await failed).toBe(false);
		});

		it('loads a list that is not ready', () => {
			const { store } = held();
			void store.turnTo({ id: 2 });
			expect(get(store.state)).toEqual({ status: 'loading', context: { id: 2 } });
		});
	});

	describe('a page past the end of the list', () => {
		interface PageCtx {
			page: number;
		}
		/** A list of `total()` items in pages of two, answered the way the backend does. */
		const pagesOf = (total: () => number, asked: number[]) => (ctx: PageCtx) => {
			asked.push(ctx.page);
			const all = Array.from({ length: total() }, (_, i) => ({ stableId: `m${i}` }));
			return Promise.resolve({
				...makePage(all.slice(ctx.page * 2, ctx.page * 2 + 2), all.length),
				page: ctx.page,
				totalPages: Math.ceil(all.length / 2)
			});
		};
		const atPage = (ctx: PageCtx, page: number): PageCtx => ({ ...ctx, page });

		it('is answered with the last page there is, which later reloads stay on', async () => {
			let total = 5;
			const asked: number[] = [];
			const store = createPagedListStore<PageCtx, Item>(
				pagesOf(() => total, asked),
				{ atPage }
			);
			await store.load({ page: 2 });
			total = 4;
			await store.reload();
			let snap = get(store.state);
			if (snap.status !== 'ready') throw new Error('not ready');
			expect(snap.context).toEqual({ page: 1 });
			expect(snap.page.content.map((i) => i.stableId)).toEqual(['m2', 'm3']);

			// New mail makes the page exist again; the user is not on it any more.
			total = 5;
			await store.reload();
			snap = get(store.state);
			expect(snap.status === 'ready' && snap.context).toEqual({ page: 1 });
			expect(asked).toEqual([2, 2, 1, 1]);
		});

		it('stays an empty page when the whole list is empty', async () => {
			const asked: number[] = [];
			const store = createPagedListStore<PageCtx, Item>(
				pagesOf(() => 0, asked),
				{ atPage }
			);
			await store.load({ page: 0 });
			expect(asked).toEqual([0]);
		});

		it('is left as it came by a store that cannot name another page', async () => {
			const asked: number[] = [];
			const store = createPagedListStore<PageCtx, Item>(pagesOf(() => 4, asked));
			await store.load({ page: 2 });
			expect(asked).toEqual([2]);
		});
	});

	it('an item removed before a reload is leaving until its page arrives, through a second reload too', async () => {
		const pages = [deferred<PagedResponse<Item>>(), deferred<PagedResponse<Item>>()];
		let asked = 0;
		const store = createPagedListStore<Ctx, Item>(() =>
			asked++ === 0 ? Promise.resolve(makePage([{ stableId: 'a' }])) : pages[asked - 2].promise
		);
		await store.load({ id: 1 });
		expect(isLeaving(get(store.state), 'a')).toBe(false);

		const removal = store.reload(['a']);
		// A sync event reloads the list while the first reload is out.
		const sync = store.reload();
		pages[0].resolve(makePage([{ stableId: 'a' }]));
		await flush();
		expect(isLeaving(get(store.state), 'a')).toBe(true);
		expect(isLeaving(get(store.state), 'b')).toBe(false);

		// A move the server refused brings the message back: it is no longer leaving.
		pages[1].resolve(makePage([{ stableId: 'a' }]));
		await Promise.all([removal, sync]);
		expect(isLeaving(get(store.state), 'a')).toBe(false);
	});

	it('reload is a no-op in idle state', () => {
		const store = createPagedListStore<Ctx, Item>(async () => makePage([]));
		expect(store.reload()).toBeUndefined();
		expect(get(store.state)).toEqual({ status: 'idle' });
	});

	it('mutateReadyPage applies mutator only in ready state', async () => {
		const store = createPagedListStore<Ctx, Item>(async () =>
			makePage([{ stableId: 'a', seen: false }])
		);
		// In idle: no-op
		store.mutateReadyPage((page) => ({ ...page, content: [] }));
		expect(get(store.state)).toEqual({ status: 'idle' });

		await store.load({ id: 1 });
		store.mutateReadyPage((page) => ({
			...page,
			content: page.content.map((i) => ({ ...i, seen: true }))
		}));
		const snap = get(store.state);
		expect(snap.status).toBe('ready');
		if (snap.status === 'ready') {
			expect(snap.page.content[0].seen).toBe(true);
		}
	});

	it('mutateReadyPage does not run during loading', async () => {
		const d = deferred<PagedResponse<Item>>();
		const store = createPagedListStore<Ctx, Item>(() => d.promise);
		const pending = store.load({ id: 1 });
		expect(get(store.state).status).toBe('loading');
		store.mutateReadyPage((page) => ({ ...page, content: [] }));
		expect(get(store.state).status).toBe('loading'); // unchanged
		d.resolve(makePage([{ stableId: 'a' }]));
		await pending;
	});
});

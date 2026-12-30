<script lang="ts" module>
	/**
	 * The two label sets the pager is read with. They were eight optional key
	 * props before, which meant the contacts list restated all eight at its call
	 * site to say one thing: "this pager is over contacts, not messages". The
	 * keys stay written out as literals so `check:i18n` keeps seeing them used.
	 */
	const PAGINATION_LABELS = {
		messages: {
			loading: 'messages.loading',
			pageInfo: 'messages.pageInfo',
			totalCount: 'messages.totalCount',
			prev: 'messages.prevPage',
			next: 'messages.nextPage',
			first: 'messages.firstPage',
			last: 'messages.lastPage',
			jumpLabel: 'messages.jumpLabel',
			jumpButton: 'messages.jumpButton'
		},
		contacts: {
			loading: 'contacts.loading',
			pageInfo: 'contacts.pageInfo',
			totalCount: 'contacts.totalCount',
			prev: 'contacts.prev',
			next: 'contacts.next',
			first: 'contacts.firstPage',
			last: 'contacts.lastPage',
			jumpLabel: 'contacts.jumpLabel',
			jumpButton: 'contacts.jumpButton'
		}
	} as const;

	export type PaginationVariant = keyof typeof PAGINATION_LABELS;
</script>

<script lang="ts">
	import { onDestroy, untrack } from 'svelte';
	import { announcePolite } from '#lib/stores/toasts.js';
	import { Button } from '#lib/components/ui/button/index.js';
	import { Input } from '#lib/components/ui/input/index.js';
	import { _ } from '#lib/i18n/index.js';
	import { clampPageTarget } from '#lib/paging.js';
	import { cn } from '#lib/utils.js';
	import { focusRingInset } from '#lib/components/ui/focus-ring/index.js';

	interface Props {
		page: number;
		totalPages: number;
		totalElements: number;
		first: boolean;
		last: boolean;
		/**
		 * Where to go, as a 0-based page index. The pager resolves every one of
		 * its five controls — including the 1-based jump box — to this, clamps it
		 * to the range and calls back only for a real move, so the caller is left
		 * with the load and nothing to re-derive. See lib/paging.ts.
		 *
		 * The page on screen, and this pager with the focus on it, has to stay
		 * until the new one is in. A caller that returns the load gets a slow one
		 * said: nothing else on screen shows that the press did anything.
		 */
		onNavigate: (target: number) => void | Promise<void>;
		landmarkLabel: string;
		/** Which set of labels to read the pager with. */
		variant?: PaginationVariant;
	}

	let {
		page,
		totalPages,
		totalElements,
		first,
		last,
		onNavigate,
		landmarkLabel,
		variant = 'messages'
	}: Props = $props();

	const keys = $derived(PAGINATION_LABELS[variant]);
	const pageCount = $derived(Math.max(1, totalPages));
	const uid = $props.id();
	const jumpId = `${uid}-jump`;

	// Through a value of its own, which a reload of the same page leaves alone:
	// `page` comes from the page object, and a new one of those, as each sync
	// brings, put the number back while the user was typing another.
	const shownPage = $derived(page);
	let jumpValue = $derived(shownPage + 1);

	/** Long enough that a page from the local copy never shows it. */
	const SLOW_TURN_MS = 700;
	let isSlow = $state(false);
	let turn = 0;
	/** The page a running turn is bringing. */
	let awaited: number | null = null;
	/** The number the jump box was sent with, until the page it asked for is in. */
	let jumpedTo: number | null = null;

	async function turnTo(target: number): Promise<void> {
		// The pager stays while the page loads, so an impatient second press, or a
		// held Enter in the jump box, would ask for the same page again.
		if (target === awaited) return;
		awaited = target;
		const current = ++turn;
		const timer = setTimeout(() => {
			if (current !== turn) return;
			isSlow = true;
			announcePolite($_(keys.loading));
		}, SLOW_TURN_MS);
		try {
			await onNavigate(target);
		} finally {
			clearTimeout(timer);
			if (current === turn) {
				isSlow = false;
				awaited = null;
				// The list can end before the page asked for, or on the page it was on:
				// the box then says the page on screen, unless another is being typed.
				if (jumpedTo !== null && Number(jumpValue) === jumpedTo) jumpValue = page + 1;
				jumpedTo = null;
			}
		}
	}

	onDestroy(() => (turn += 1));

	/**
	 * A held Enter presses the button over and over. The button used to go with
	 * the first press; now that it stays, a long press would run through pages.
	 */
	function dropRepeat(event: KeyboardEvent): void {
		if (event.key === 'Enter' && event.repeat) event.preventDefault();
	}

	let firstButtonEl = $state<HTMLButtonElement | null>(null);
	let prevButtonEl = $state<HTMLButtonElement | null>(null);
	let nextButtonEl = $state<HTMLButtonElement | null>(null);
	let lastButtonEl = $state<HTMLButtonElement | null>(null);

	let navElement = $state<HTMLElement | null>(null);
	let countElement = $state<HTMLElement | null>(null);

	/*
	 * A button is disabled when its direction runs out, which drops the focus on
	 * it to the document body. That happens whenever the last page lands: after a
	 * press, after a jump the user tabbed on from, and when a sync or a shorter
	 * list makes the page on screen the last one. So it goes by where focus is as
	 * the new page is drawn, not by what was pressed: focus moves to the
	 * counterpart that still works, or to the count when one page is left and the
	 * controls go, and from the count to a button when they come back. Focus that
	 * has gone elsewhere, into the open message too, stays there.
	 */
	let held: Element | null = null;

	$effect.pre(() => {
		void [page, first, last, totalPages];
		const active = document.activeElement;
		// Untracked: the pager going would run this again, and forget what it held.
		held = untrack(() => navElement ?? countElement)?.contains(active) ? active : null;
	});

	$effect(() => {
		void [page, first, last, totalPages];
		const lost = held;
		held = null;
		if (!lost) return;
		if (!lost.isConnected) {
			untrack(() => countElement ?? (last ? prevButtonEl : nextButtonEl))?.focus();
		} else if (!lost.matches(':disabled')) return;
		else if (lost === nextButtonEl || lost === lastButtonEl) prevButtonEl?.focus();
		else nextButtonEl?.focus();
	});

	function navigate(target: number) {
		const next = clampPageTarget(target, totalPages, page);
		if (next === null) return;
		void turnTo(next);
	}

	/*
	 * The jump box is the one control that speaks 1-based page numbers, because that is
	 * what the field shows. `clampPageTarget` works in indices, so the
	 * conversion happens here — once, instead of at every call site.
	 */
	function handleJump(event: SubmitEvent) {
		event.preventDefault();
		const target = Math.trunc(Number(jumpValue));
		if (!Number.isFinite(target)) {
			jumpValue = page + 1;
			return;
		}
		const clamped = Math.min(Math.max(1, target), pageCount);
		jumpValue = clamped;
		const next = clampPageTarget(clamped - 1, totalPages, page);
		if (next === null) return;
		jumpedTo = clamped;
		void turnTo(next);
	}
</script>

<!--
	One page has nowhere to go, so it gets the count alone: no "page 1 of 1",
	four buttons that are all disabled and a jump box that can only say 1. Nor
	a navigation landmark, which would offer a screen reader user a stop with
	nothing to navigate in it.
-->
{#if pageCount === 1}
	<p
		bind:this={countElement}
		tabindex="-1"
		class={cn(
			'border-t border-border bg-muted px-4 py-2 text-xs text-muted-foreground outline-hidden',
			focusRingInset
		)}
	>
		{$_(keys.totalCount, { values: { count: totalElements } })}
	</p>
{:else}
	<nav
		aria-label={landmarkLabel}
		bind:this={navElement}
		class="flex flex-wrap items-center justify-between gap-2 border-t border-border bg-muted px-4 py-2 text-xs"
	>
		<span class="text-muted-foreground">
			{isSlow
				? $_(keys.loading)
				: $_(keys.pageInfo, {
						values: {
							current: page + 1,
							total: pageCount,
							totalCount: $_(keys.totalCount, { values: { count: totalElements } })
						}
					})}
		</span>
		<div class="flex flex-wrap items-center gap-1">
			<Button
				bind:ref={firstButtonEl}
				variant="outline"
				size="xs"
				onclick={() => navigate(0)}
				onkeydown={dropRepeat}
				disabled={first}
			>
				{$_(keys.first)}
			</Button>
			<Button
				bind:ref={prevButtonEl}
				variant="outline"
				size="xs"
				onclick={() => navigate(page - 1)}
				onkeydown={dropRepeat}
				disabled={first}
			>
				{$_(keys.prev)}
			</Button>
			<!--
				`novalidate`, with min/max kept: the two attributes are what tells a
				screen reader the spin button's range, but leaving the browser to
				enforce them meant it refused to submit an out-of-range page and
				`handleJump`'s clamping never ran — the entry was rejected with a
				transient native bubble and the field kept a value that contradicted
				the page on screen. Clamping in the handler lands the user on a real
				page and the pager's live region says which one.

				The label names the field through `for` as well as by wrapping it:
				the explicit association is the one the W3C forms tutorial prefers
				and the only one WCAG technique H44 describes. Its text stays
				visually hidden, as the tutorial allows where the purpose is clear
				from context: a number box between the page buttons and Go.
			-->
			<form class="flex items-center gap-1" novalidate onsubmit={handleJump}>
				<label for={jumpId} class="flex items-center">
					<span class="sr-only">{$_(keys.jumpLabel)}</span>
					<Input
						id={jumpId}
						type="number"
						inputmode="numeric"
						min="1"
						max={pageCount}
						bind:value={jumpValue}
						size="sm"
						class="h-6 w-14 px-1 text-center"
					/>
				</label>
				<Button type="submit" variant="outline" size="xs">
					{$_(keys.jumpButton)}
				</Button>
			</form>
			<Button
				bind:ref={nextButtonEl}
				variant="outline"
				size="xs"
				onclick={() => navigate(page + 1)}
				onkeydown={dropRepeat}
				disabled={last}
			>
				{$_(keys.next)}
			</Button>
			<Button
				bind:ref={lastButtonEl}
				variant="outline"
				size="xs"
				onclick={() => navigate(totalPages - 1)}
				onkeydown={dropRepeat}
				disabled={last}
			>
				{$_(keys.last)}
			</Button>
		</div>
	</nav>
{/if}

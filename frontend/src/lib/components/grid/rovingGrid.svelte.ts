/**
 * The component-side half of roving-cell grid navigation: where the roving
 * position currently is, the attributes a cell needs to take part in it, and
 * the moves a key handler asks for. The pure key math and the DOM lookup stay
 * in `rowNavigation.ts` — this is the state that sits on top of them.
 *
 * Every data grid in the app kept its own copy of that state together with a
 * `setFocus` / `handleCellFocus` pair, and every cell repeated the same five
 * attributes by hand. The copies had already drifted in naming, which is the
 * tell that behaviour drifts next — and in grids the maintainer reads with a
 * screen reader, drift means the reading cursor lands somewhere different
 * depending on which list you happen to be in.
 *
 * Deliberately left with the callers: `handleKeydown` itself, because
 * Enter/Space means something different in each grid (open the message, edit
 * the contact, expand the thread), and the trigger for `clampRow`, because
 * each list gates it on its own store state. Both look like duplication and
 * are not.
 */
import { tick, untrack } from 'svelte';
import { computeNextCell, focusGridCell, ROW_NAV_PAGE_STEP } from './rowNavigation.js';

/** What a cell must carry to be reachable by the roving position. */
export interface RovingCellProps {
	'data-cell-target': string;
	'data-col': number;
	tabindex: 0 | -1;
	/**
	 * `focusin`, not `focus`, because a cell is not always the thing that takes
	 * focus: the subject cell holds a `tabindex="-1"` link, and a mouse click
	 * lands on the link. `focus` does not bubble, so the cell never heard it and
	 * the roving position stayed on whatever row the arrows had last visited —
	 * silently, because every keyboard path also calls `track` on its own.
	 * `focusin` bubbles, and Svelte 5 delegates it (`focus` is not in its
	 * delegated list either), so one handler on the cell covers both.
	 */
	onfocusin: () => void;
}

export interface RovingGrid {
	/** Row index holding the roving position. */
	readonly row: number;
	/** Column holding the roving position. */
	readonly col: number;
	/** Whether the roving position is on this cell. */
	isAt(rowIndex: number, col: number): boolean;
	/** Spread onto a cell: `<td {...grid.cell(rowIndex, COL_NAME)}>`. */
	cell(rowIndex: number, col: number): RovingCellProps;
	/**
	 * Records where focus landed without moving it — for a cell that took focus
	 * on its own (a click, or Tab into the grid), or for a cell target that is
	 * not spread from `cell()` and wires its own listener.
	 */
	track(rowIndex: number, col: number): void;
	/** Moves the roving position, and the DOM focus after it once rendered. */
	moveTo(rowIndex: number, col: number): void;
	/**
	 * Focuses the cell right now and records the position if that worked.
	 * Returns false when the grid or the row is not in the DOM — the caller may
	 * be an instance about to be torn down, and a one-shot focus request has to
	 * survive that to be honoured by the instance replacing it.
	 */
	focusNow(rowIndex: number, col: number): boolean;
	/**
	 * Where an arrow / Home / End / PageUp / PageDown press would land, or null
	 * when the key is not one of those. Moves nothing — for grids that first
	 * need to know whether the move crosses a row (the inbox drags the reading
	 * pane's selection along with it, but only then).
	 */
	nextCell(
		event: KeyboardEvent,
		rowIndex: number,
		rowCount: number
	): { row: number; col: number } | null;
	/**
	 * `nextCell` plus the move and `preventDefault`. Returns whether the key was
	 * a navigation key, so the caller can fall through to keys of its own.
	 */
	navigate(event: KeyboardEvent, rowIndex: number, rowCount: number): boolean;
	/** Pulls the position back inside a page that shrank. */
	clampRow(rowCount: number): void;
	/**
	 * Records the position from the cell DOM focus is in, when that is in the
	 * grid. For a re-render that moved the focused row without taking focus
	 * from it, as new mail above it does: the keys already navigate from the
	 * row they are pressed on, but the one `tabindex="0"` stayed on the old
	 * index, so Tab out and back in landed on another message. Reads the
	 * position untracked, so an effect calling it does not rerun on its own
	 * write.
	 */
	followFocus(): void;
	/**
	 * Keeps the roving position on its row when a re-render moves that row while
	 * focus is elsewhere, as new mail does under the toolbar: Tab back in, or
	 * whatever returns focus to the position, landed on the message now at the
	 * old index. `keys` name the rendered rows in order; a row that is gone
	 * leaves the position where it was. Moves no focus and scrolls nothing. Call
	 * it before `clampRow`, which would lose the row. Untracked, as
	 * `followFocus` is.
	 */
	followRenderedRow(keys: readonly string[]): void;
	/**
	 * Moves the roving position to a row the app went to while focus was
	 * elsewhere, and scrolls it into view: Ctrl+. in the open message moves the
	 * selection without the list hearing a key, and Tab back into the list would
	 * land on the message before it. Moves no focus, and nothing at all while
	 * focus is in the grid, where the keys own the position.
	 */
	followRow(rowIndex: number): void;
	/**
	 * Another page of the list has replaced the rows: the position and the scroll
	 * go back to its first row, where Shift+Tab from the pager then lands, or to
	 * `rowIndex`, the row of the open message. Moves no focus but the one that
	 * went with the old rows, when the user walked into them while the page
	 * loaded; one that is in the grid stays where it is.
	 */
	startPage(rowIndex?: number): void;
}

interface RovingGridOptions {
	/** The `role="grid"` element. A thunk — it is bound after this runs. */
	element: () => HTMLElement | null;
	/** Column the position starts on. */
	initialCol: number;
	/** `colCount - 1`. */
	maxCol: number;
}

export function createRovingGrid({ element, initialCol, maxCol }: RovingGridOptions): RovingGrid {
	let row = $state(0);
	let col = $state(initialCol);
	let renderedKeys: readonly string[] = [];

	function track(rowIndex: number, nextCol: number): void {
		row = rowIndex;
		col = nextCol;
	}

	function moveTo(rowIndex: number, nextCol: number): void {
		track(rowIndex, nextCol);
		void tick().then(() => focusGridCell(element(), rowIndex, nextCol));
	}

	function nextCell(
		event: KeyboardEvent,
		rowIndex: number,
		rowCount: number
	): { row: number; col: number } | null {
		return computeNextCell(event.key, {
			row: rowIndex,
			col,
			maxRow: rowCount - 1,
			maxCol,
			ctrl: event.ctrlKey,
			pageStep: ROW_NAV_PAGE_STEP
		});
	}

	return {
		get row() {
			return row;
		},
		get col() {
			return col;
		},
		isAt: (rowIndex, targetCol) => row === rowIndex && col === targetCol,
		cell: (rowIndex, targetCol) => ({
			'data-cell-target': '',
			'data-col': targetCol,
			tabindex: row === rowIndex && col === targetCol ? 0 : -1,
			onfocusin: () => track(rowIndex, targetCol)
		}),
		track,
		moveTo,
		focusNow(rowIndex, nextCol) {
			if (!focusGridCell(element(), rowIndex, nextCol)) return false;
			track(rowIndex, nextCol);
			return true;
		},
		nextCell,
		navigate(event, rowIndex, rowCount) {
			const next = nextCell(event, rowIndex, rowCount);
			if (!next) return false;
			event.preventDefault();
			moveTo(next.row, next.col);
			return true;
		},
		clampRow(rowCount) {
			if (row >= rowCount) row = Math.max(0, rowCount - 1);
		},
		followFocus() {
			const root = element();
			const active = document.activeElement;
			if (!root || !active || !root.contains(active)) return;
			const cell = active.closest('[data-cell-target]');
			const rowElement = active.closest('[data-row-index]');
			if (!cell || !rowElement || !root.contains(rowElement)) return;
			const rowIndex = Number(rowElement.getAttribute('data-row-index'));
			const cellCol = Number(cell.getAttribute('data-col'));
			if (!Number.isInteger(rowIndex) || !Number.isInteger(cellCol)) return;
			if (untrack(() => row !== rowIndex || col !== cellCol)) track(rowIndex, cellCol);
		},
		followRenderedRow(keys) {
			const from = untrack(() => row);
			const key = renderedKeys[from];
			renderedKeys = keys;
			if (key === undefined || element()?.contains(document.activeElement)) return;
			const rowIndex = keys.indexOf(key);
			if (rowIndex >= 0 && rowIndex !== from) row = rowIndex;
		},
		followRow(rowIndex) {
			const root = element();
			if (!root || root.contains(document.activeElement)) return;
			if (untrack(() => row === rowIndex)) return;
			track(
				rowIndex,
				untrack(() => col)
			);
			root.querySelector(`[data-row-index="${rowIndex}"]`)?.scrollIntoView({ block: 'nearest' });
		},
		startPage(rowIndex = 0) {
			const root = element();
			const active = document.activeElement;
			if (!root || root.contains(active)) return;
			track(rowIndex, initialCol);
			root.scrollTop = 0;
			// Not for the first row: in a grid that scrolls with the whole screen it
			// would take the pager, which has the focus, out of view.
			if (rowIndex > 0) {
				root.querySelector(`[data-row-index="${rowIndex}"]`)?.scrollIntoView({ block: 'nearest' });
			}
			if (active === document.body) focusGridCell(root, rowIndex, initialCol);
		}
	};
}

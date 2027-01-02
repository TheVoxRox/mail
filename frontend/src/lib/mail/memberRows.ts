/**
 * When the messages shown under the expanded conversations are up to date.
 *
 * A reload of the conversations brings the rows of the conversations alone. The
 * list fetches the messages under each expanded one after it, and shows the old
 * ones until they come. Whoever has to wait for what those rows say, and knows
 * nothing of the list, asks here; the list answers for as long as it is mounted.
 */
import { tick } from 'svelte';

let arrival: (() => Promise<void>) | null = null;

/** Registers what waits for the running fetches of the list; returns the undo. */
export function registerMemberRows(arrived: () => Promise<void>): () => void {
	arrival = arrived;
	return () => {
		if (arrival === arrived) arrival = null;
	};
}

/** Resolves once the rows say what the page just loaded does. */
export async function memberRowsArrived(): Promise<void> {
	// The list starts its fetches in an effect of the new page.
	await tick();
	await arrival?.();
}

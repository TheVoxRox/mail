/*
 * After a navigation the layout lands focus on the page's heading, or on
 * <main> when there is none (`focusLandingIfUnclaimed` in routes/+layout.svelte).
 * A page whose heading comes only with its data, and which places focus itself
 * once the data is in, claims that landing instead. Landing early goes wrong
 * both ways: a heading focused before the data may be thrown away with what
 * the data replaces, which drops focus to the body, and <main> is read whole
 * by a screen reader that finds the data in it by the time it speaks.
 */

let claimed = false;

/** Called while the page renders: the page, not the layout, focuses after this navigation. */
export function claimLandingFocus(): void {
	claimed = true;
}

/** Whether a page claimed the landing since this was last asked. Asking clears the claim. */
export function takeLandingClaim(): boolean {
	const wasClaimed = claimed;
	claimed = false;
	return wasClaimed;
}

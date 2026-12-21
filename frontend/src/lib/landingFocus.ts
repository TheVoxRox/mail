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

/**
 * Whether a page has claimed the landing, leaving the claim for the layout to
 * take: the command palette asks, as it hands a new page focus (#1153).
 */
export function landingClaimed(): boolean {
	return claimed;
}

/**
 * Where a navigation lands focus: the page's own autofocus control, else its
 * <h1>, else <main> (why the heading: `focusLandingIfUnclaimed`). The heading
 * gets tabindex=-1 here rather than in each page, so a page only has to have
 * an <h1>. One that is not rendered refuses focus, and <main> stands in.
 *
 * The autofocus control is for the command palette, which opens a page with
 * focus still in its input: Svelte gives an `autofocus` element focus only
 * when nothing else has it, so after a palette command nothing else would.
 */
export function landingTarget(): HTMLElement | null {
	const main = document.getElementById('main-content');
	const autofocus = main?.querySelector<HTMLElement>('[autofocus]');
	if (autofocus?.checkVisibility({ visibilityProperty: true })) return autofocus;
	const heading = main?.querySelector<HTMLElement>('h1');
	if (heading?.checkVisibility({ visibilityProperty: true })) {
		heading.tabIndex = -1;
		return heading;
	}
	return main ?? null;
}

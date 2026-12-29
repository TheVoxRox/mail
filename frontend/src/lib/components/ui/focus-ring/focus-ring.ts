/**
 * The one focus indicator in the app.
 *
 * Class strings only, no component: the elements that need a focus ring are
 * native inputs, bits-ui triggers and ARIA grid cells that have to stay the
 * real element. Same arrangement as `menuItemVariants`.
 *
 * There were six spellings of "this element is focused" before this file —
 * `ring-3`/`ring-ring/50` on buttons, `ring-2`/`ring-ring/40` on inputs,
 * `ring-2 ring-inset ring-ring/50` on grid cells, `ring-2 ring-ring` on three
 * one-offs, an `outline-2 outline-offset-2 outline-ring` pair, and one control
 * still on plain `focus:` that drew a ring for mouse users too.
 *
 * The ring is drawn at full `--ring`, not at a tint, and that is the part not
 * to "tidy up" later: a focus indicator is a non-text contrast target (WCAG
 * 1.4.11, 3:1). Full `--ring` measures 4.10:1 against the light page and
 * 8.09:1 against the dark one, but composited at 50% over the light page it
 * falls to 1.61:1 — the tinted spellings this file replaces were failing.
 *
 * `outline-hidden` rather than `outline-none`: in Tailwind 4 those stopped
 * being synonyms. `outline-hidden` keeps a transparent outline under
 * `forced-colors`, where a box-shadow ring is not painted at all and the UA
 * outline is the only indicator left.
 */

/** Default: the ring sits outside the element's box. */
export const focusRing =
	'outline-hidden focus-visible:border-ring focus-visible:ring-2 focus-visible:ring-ring';

/**
 * For elements whose ring would be clipped or would overlap a neighbour —
 * grid cells packed edge to edge, and inputs that sit borderless inside
 * somebody else's bordered container.
 *
 * A text field that carries it needs horizontal padding of its own. The ring
 * is painted inside the box, so with none the caret at the start of the text
 * sits on the ring's left edge and disappears into it — the compose fields
 * shipped that way and testers could not see where they were typing.
 */
export const focusRingInset =
	'outline-hidden focus-visible:ring-2 focus-visible:ring-inset focus-visible:ring-ring';

/**
 * For a scroll container that is a tab stop of its own so the keyboard can
 * scroll it (`PageShell`). An outline drawn inside the edge rather than an
 * inset ring: an inset box-shadow is painted under the container's children,
 * so the page header's own background covered the top of it.
 */
export const focusRingScrollArea =
	'outline-hidden focus-visible:outline-2 focus-visible:outline-solid focus-visible:-outline-offset-2 focus-visible:outline-ring';

/**
 * For an item of a dropdown menu. bits-ui moves real DOM focus from item to
 * item, for the arrows and the pointer alike, so the ring follows
 * `:focus-visible` like every other one here: a menu opened with the keyboard
 * draws it from the first item on, and one opened with a click shows the
 * item's tint alone until a key is pressed. It sits inside the edge, where a
 * scrolling folder list does not clip it.
 *
 * Before it the highlighted item was that tint alone, 1.11:1 against the other
 * items on the light theme and 1.09:1 on the dark one, 1.20:1 and 1.14:1 for
 * Delete's red. Under forced colors every item kept `outline-hidden`'s
 * outline, and the focused one differed from the rest only in its system
 * colour, 1.44:1 in Chromium's emulation. The others drop it, as the
 * options below do.
 */
export const focusRingMenuItem =
	'outline-hidden forced-colors:outline-0 focus-visible:outline-2 focus-visible:outline-solid focus-visible:-outline-offset-2 focus-visible:outline-ring';

/**
 * For an option that holds the focus through `aria-activedescendant`, as the
 * command palette's results and the address field's suggestions do: DOM focus
 * stays in the text field, and the option it names is the one Enter takes.
 * The option itself is never focused, so the ring follows `data-selected`
 * rather than `:focus-visible` (bits-ui sets it in the palette, the address
 * field by hand), and sits inside the edge, where the scrolling list does not
 * clip it.
 *
 * Before it the selection was a background tint, 1.11:1 against the other
 * options on the light theme and 1.09:1 on the dark one. Under forced colors it
 * was nothing at all: `outline-hidden` keeps an outline there on every option,
 * so all of them were outlined alike. The others drop it, which leaves the
 * selected one the only option with an outline.
 */
export const focusRingActiveOption =
	'forced-colors:outline-0 data-[selected]:outline-2 data-[selected]:outline-solid data-[selected]:-outline-offset-2 data-[selected]:outline-ring';

/**
 * For a visible box whose focusable element is hidden inside it: the label
 * around the attachment picker's sr-only file input, a segmented choice around
 * its transparent radio. The box draws the ring while that element has
 * keyboard focus, and a click on the label does not. The transparent outline
 * stands in for `outline-hidden`, which the hidden element cannot show.
 */
export const focusRingWithin =
	'has-focus-visible:border-ring has-focus-visible:ring-2 has-focus-visible:ring-ring has-focus-visible:outline-2 has-focus-visible:outline-offset-2 has-focus-visible:outline-transparent';

/**
 * For the frame that shows a message body. No focus pseudo-class can draw it:
 * while the focus is in the frame's own document, Chromium matches neither
 * `:focus` nor `:focus-visible` on the element, and `:focus-within` around it
 * comes and goes with the way the focus got there. MessageContent marks the
 * element instead, with `data-holds-focus`, whatever brought the focus there, a
 * click too: the keys go to the body either way.
 *
 * An outline outside the edge, with a gap: the frame is white in both themes,
 * and in the dark one `--ring` is under 3:1 against white, so the ring is drawn
 * on the page, where it has its contrast. An outline rather than a box-shadow,
 * because forced colours paint no shadow. The print rules in app.css take it
 * off the paper.
 */
export const focusRingFrame =
	'data-holds-focus:outline-2 data-holds-focus:outline-solid data-holds-focus:outline-offset-2 data-holds-focus:outline-ring';

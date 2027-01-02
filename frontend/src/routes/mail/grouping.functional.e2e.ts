import { expect, test, type Locator, type Page } from '@playwright/test';
import {
	bodyFrame,
	conversationGrid,
	framesFocusWasOutside,
	holdNextFetch,
	messageGrid,
	openApp,
	pushSyncCompleted,
	recordSeenWrites,
	rowsFocusEntered,
	rowsOf,
	sampleFocusEveryFrame,
	setMockFlags,
	setPrefs,
	waitForFocus,
	watchFocusWithin
} from '../e2e-helpers';

const accountId = 1;
const folderName = 'INBOX';

test.beforeEach(async ({ page }) => {
	// Opt into the conversation-grouped folder view (Phase 2).
	await setPrefs(page, { locale: 'cs', messageGrouping: 'grouped' });
});

test.describe('Konverzační seskupení', () => {
	test('seskupený režim vykreslí seznam konverzací místo plochého seznamu', async ({ page }) => {
		await openApp(page, `/mail/${accountId}/${encodeURIComponent(folderName)}`);

		const grid = conversationGrid(page);
		await expect(grid).toBeVisible();
		// The flat message list must not be mounted at the same time.
		await expect(messageGrid(page)).toHaveCount(0);
		await expect(rowsOf(grid).first()).toBeVisible();
	});

	test('zaškrtávací políčko říká zpráva u samostatné zprávy a konverzace až u vlákna', async ({
		page
	}) => {
		// A one-message row is a message; calling it a conversation promises a
		// thread that is not there and misdescribes what a bulk action will reach.
		await openApp(page, `/mail/${accountId}/${encodeURIComponent(folderName)}`);

		await expect(
			page.getByRole('checkbox', { name: 'Vybrat zprávu Projektové podklady', exact: true })
		).toBeVisible();
		await expect(page.getByRole('checkbox', { name: /^Vybrat konverzaci/ })).toHaveCount(0);

		// The ARCHIVE row really is a 4-message conversation.
		await openApp(page, `/mail/${accountId}/ARCHIVE`);
		await expect(
			page.getByRole('checkbox', { name: 'Vybrat konverzaci Re: Plán vydání', exact: true })
		).toBeVisible();
	});

	test('jednoklik otevře konverzaci na reprezentativní zprávě', async ({ page }) => {
		await openApp(page, `/mail/${accountId}/${encodeURIComponent(folderName)}`);

		const grid = conversationGrid(page);
		const firstRow = rowsOf(grid).first();
		await expect(firstRow).toBeVisible();
		const stableId = await firstRow.getAttribute('data-stable-id');
		// The web-mail model: a click opens, the checkbox selects. Target the
		// subject rather than the row centre, which can land between cells.
		await firstRow.locator('[data-cell-target][data-col="3"]').click();

		await page.waitForURL(
			`**/mail/${accountId}/${encodeURIComponent(folderName)}/${encodeURIComponent(stableId ?? '')}`
		);
	});

	test('aktivace odečítačem otevře konverzaci jako Enter', async ({ page }) => {
		await setPrefs(page, { readingPane: 'off' });
		await openApp(page, `/mail/${accountId}/${encodeURIComponent(folderName)}`);

		const grid = conversationGrid(page);
		const firstRow = rowsOf(grid).first();
		await expect(firstRow).toBeVisible();
		const stableId = await firstRow.getAttribute('data-stable-id');
		// `a` inside the cell, not the cell: the roving target is the gridcell, and
		// the anchor is what browse mode activates.
		const subjectLink = firstRow.locator('[data-cell-target][data-col="3"] a');
		await expect(subjectLink).toHaveRole('link');
		await subjectLink.focus();

		// The reader keeps Enter for browse-mode navigation and activates the
		// subject link instead; the click it sends may carry no click count.
		await subjectLink.evaluate((el: HTMLElement) => el.click());

		await page.waitForURL(
			`**/mail/${accountId}/${encodeURIComponent(folderName)}/${encodeURIComponent(stableId ?? '')}`
		);
	});

	test('zaškrtávátko vybere konverzaci a neotevře ji', async ({ page }) => {
		await setPrefs(page, { readingPane: 'off' });
		await openApp(page, `/mail/${accountId}/${encodeURIComponent(folderName)}`);

		const grid = conversationGrid(page);
		const firstRow = rowsOf(grid).first();
		await expect(firstRow).toBeVisible();
		await firstRow.locator('input[type="checkbox"]').check();

		// Selection is the checkbox alone — it keeps its click to itself.
		await page.waitForTimeout(700);
		await expect(page).toHaveURL(new RegExp(`/mail/${accountId}/${folderName}$`));
		await expect(grid).toBeVisible();
	});
});

// The ARCHIVE fixture holds one thread: three ARCHIVE messages, arch-03 newest
// = the representative. Three further members of the same thread sit in the
// folders a conversation never spans and may be neither counted nor revealed:
// sent-plan-01 (SENT — the user's own reply), junk-plan-01 (JUNK) and
// draft-plan-01 (DRAFTS). No other test asserts ARCHIVE, so it is a free
// multi-message seam. The cross-folder member a conversation does span comes
// from the opt-in `mail.e2e.inboxThreadMember` seed.
//
// An expanded thread lists all its messages as child rows, the representative
// included, so arch-03 has both a parent row and a child row of its own and the
// two have to be addressed apart.
const archiveRow = (page: Page, stableId: string) =>
	conversationGrid(page).locator(
		`[role="row"][data-row-kind="conversation"][data-stable-id="${stableId}"]`
	);

const archiveMember = (page: Page, stableId: string) =>
	conversationGrid(page).locator(
		`[role="row"][data-row-kind="member"][data-stable-id="${stableId}"]`
	);

/** Either kind — for asserting a message has no row in the view at all. */
const anyArchiveRow = (page: Page, stableId: string) =>
	conversationGrid(page).locator(`[role="row"][data-stable-id="${stableId}"]`);

/** The ids of the messages a DELETE request goes out for, in the order sent. */
function recordDeletedMessages(page: Page): string[] {
	const ids: string[] = [];
	page.on('request', (request) => {
		const match = /\/api\/v1\/messages\/([^/?]+)$/.exec(request.url());
		if (request.method() === 'DELETE' && match) ids.push(decodeURIComponent(match[1]));
	});
	return ids;
}

test.describe('Rozbalení konverzace', () => {
	test('kliknutí na šipku rozbalí a sbalí členy vlákna', async ({ page }) => {
		await openApp(page, `/mail/${accountId}/ARCHIVE`);

		const parent = archiveRow(page, 'arch-03');
		await expect(parent).toBeVisible();
		await expect(parent).toHaveAttribute('aria-expanded', 'false');
		// The three ARCHIVE messages; the sent, junked and unsent members of the
		// same thread are out of every conversation's scope.
		await expect(parent.getByText('konverzace, 3 zprávy')).toBeAttached();
		// Members are hidden while collapsed.
		await expect(anyArchiveRow(page, 'arch-01')).toHaveCount(0);
		await expect(anyArchiveRow(page, 'arch-02')).toHaveCount(0);

		await parent.locator('[data-expand-toggle]').click();

		await expect(parent).toHaveAttribute('aria-expanded', 'true');
		const member = archiveMember(page, 'arch-02');
		await expect(member).toBeVisible();
		await expect(member).toHaveAttribute('aria-level', '2');
		await expect(archiveMember(page, 'arch-01')).toBeVisible();
		// The user's own reply, the junked and the still-unsent member all stay
		// out — the badge counts 3, and the three child rows (the representative
		// included) are it.
		await expect(anyArchiveRow(page, 'sent-plan-01')).toHaveCount(0);
		await expect(anyArchiveRow(page, 'junk-plan-01')).toHaveCount(0);
		await expect(anyArchiveRow(page, 'draft-plan-01')).toHaveCount(0);
		await expect(page.locator('[role="row"][data-row-kind="member"]')).toHaveCount(3);

		await parent.locator('[data-expand-toggle]').click();

		await expect(parent).toHaveAttribute('aria-expanded', 'false');
		await expect(anyArchiveRow(page, 'arch-02')).toHaveCount(0);
		await expect(page.locator('[role="row"][data-row-kind="member"]')).toHaveCount(0);
	});

	test('rozbalovací prvek je tlačítko s názvem a jde ovládat klávesnicí', async ({ page }) => {
		// The ARIA treegrid contract (aria-expanded on the row + ArrowRight/Left) is
		// not reachable in a screen reader's browse mode, which swallows unmodified
		// arrow keys — so the toggle must also exist as a real, named button.
		await openApp(page, `/mail/${accountId}/ARCHIVE`);

		const toggle = page.getByRole('button', { name: 'Rozbalit konverzaci Re: Plán vydání' });
		await expect(toggle).toBeVisible();
		await expect(toggle).toHaveAttribute('aria-expanded', 'false');

		await toggle.focus();
		await toggle.press('Enter');

		const parent = archiveRow(page, 'arch-03');
		await expect(parent).toHaveAttribute('aria-expanded', 'true');
		await expect(archiveMember(page, 'arch-02')).toBeVisible();
		// Enter on the toggle must not also open the message: the row's own
		// Enter handler has to yield to the button.
		await expect(page).toHaveURL(new RegExp(`/mail/${accountId}/ARCHIVE$`));
		// The label tracks the state, so the control still says what the key did.
		const collapse = page.getByRole('button', { name: 'Sbalit konverzaci Re: Plán vydání' });
		await expect(collapse).toBeVisible();
		// Focus does not stay on it, though. Activating the toggle is the browse-mode
		// path — a screen reader sends Enter as a click — and leaving the cursor here
		// would make it walk the rest of the parent row (status, sender, date, the
		// actions trigger, each naming the same subject) before reaching the message
		// the thread was expanded for. It lands on the oldest member instead.
		//
		// On the sender cell (col 4), not the subject cell: a member's subject cell
		// is deliberately empty, so landing there would announce nothing at all —
		// which would spend the whole point of moving the cursor here. The polite
		// announcement carries the state change.
		await expect(page.locator('[data-cell-target]:focus')).toHaveAttribute('data-col', '4');
		await expect(archiveMember(page, 'arch-01').locator('[data-cell-target]:focus')).toHaveCount(1);

		await collapse.press(' ');

		await expect(parent).toHaveAttribute('aria-expanded', 'false');
		await expect(anyArchiveRow(page, 'arch-02')).toHaveCount(0);
		await expect(page).toHaveURL(new RegExp(`/mail/${accountId}/ARCHIVE$`));
	});

	test('rozbalený rodič neopakuje odesílatele a datum nejnovější zprávy', async ({ page }) => {
		// Expanded, the parent is a conversation header: the newest message it used
		// to stand for now has a child row of its own carrying exactly these two
		// fields. A screen reader reads the row cell by cell, so repeating them here
		// is speech spent on the way into the thread the user just opened.
		await openApp(page, `/mail/${accountId}/ARCHIVE`);

		const parent = archiveRow(page, 'arch-03');
		const parentSender = parent.locator('[data-cell-target][data-col="4"]');
		const parentDate = parent.locator('[data-cell-target][data-col="5"]');
		// Collapsed, the row is all there is — who wrote last and when is what the
		// folder is triaged on, so both stay.
		await expect(parentSender).not.toHaveText('');
		await expect(parentDate).not.toHaveText('');

		await parent.locator('[data-expand-toggle]').click();
		await expect(parent).toHaveAttribute('aria-expanded', 'true');

		await expect(parentSender).toHaveText('');
		await expect(parentDate).toHaveText('');
		// Emptied, not removed and not renamed. The cells are grid columns, so
		// dropping them would renumber the roving navigation — and an aria-label
		// would spend the saving on announcing the emptiness, which is the whole
		// point of leaving them silent.
		await expect(parentSender).toHaveCount(1);
		await expect(parentDate).toHaveCount(1);
		await expect(parentSender).not.toHaveAttribute('aria-label', /./);
		await expect(parentDate).not.toHaveAttribute('aria-label', /./);

		// The same message, as a child row, still carries both.
		const own = archiveMember(page, 'arch-03');
		await expect(own.locator('[data-col="4"]')).not.toHaveText('');
		await expect(own.locator('[data-col="5"]')).not.toHaveText('');

		// Empty must not mean collapsed. The columns belong to the list and the rows
		// are `subgrid`, so an emptied cell cannot shrink its own column any more —
		// but that is exactly the property worth pinning, because the arrangement
		// that preceded it (each row its own grid, the date track carrying a floor)
		// passed here on Windows and failed on CI's Linux fonts by 4.5px: a floor
		// aligns only while every date fits under it, which is a property of the
		// font, not of the layout. Compared against a member rather than against a
		// number written down here, so the assertion says "the same as its
		// children", which is the actual requirement.
		const memberDate = own.locator('[data-col="5"]');
		const parentBox = await parentDate.boundingBox();
		const memberBox = await memberDate.boundingBox();
		expect(parentBox).not.toBeNull();
		expect(memberBox).not.toBeNull();
		expect(parentBox?.x).toBeCloseTo(memberBox?.x ?? 0, 0);
		expect(parentBox?.width).toBeCloseTo(memberBox?.width ?? 0, 0);

		/*
		 * Row heights deliberately differ. This used to assert they matched, back
		 * when a member row carried the thread's subject on its first line and the
		 * counterpart on its second. The subject is gone from member rows — it
		 * belongs to the conversation and repeating it read the same string once
		 * per message — so a member is a single line and stands visibly under the
		 * two-line header. Pinned as a relation, not as pixels: shorter than the
		 * parent, and not collapsed to nothing.
		 */
		const parentRowBox = await parent.boundingBox();
		const memberRowBox = await own.boundingBox();
		expect(memberRowBox?.height ?? 0).toBeLessThan(parentRowBox?.height ?? 0);
		// Not collapsed either, compared against what the row actually holds rather
		// than against the `min-h-8` value written down a second time here — moving
		// that floor should change the row, not fail this assertion by its number.
		const memberSenderBox = await own.locator('[data-col="4"]').boundingBox();
		expect(memberRowBox?.height ?? 0).toBeGreaterThanOrEqual(memberSenderBox?.height ?? 0);
		expect(memberSenderBox?.height ?? 0).toBeGreaterThan(0);

		await parent.locator('[data-expand-toggle]').click();
		await expect(parent).toHaveAttribute('aria-expanded', 'false');
		await expect(parentSender).not.toHaveText('');
		await expect(parentDate).not.toHaveText('');
	});

	test('rozbalené vlákno neopakuje předmět u každé zprávy', async ({ page }) => {
		/*
		 * The other half of the parent-row trim above. The subject belongs to the
		 * conversation, but every member repeated it twice — once in its subject
		 * cell and once inside the name of its actions menu — so a three-message
		 * thread said one string eight times across four rows.
		 *
		 * Counted rather than spot-checked: an assertion per known place would
		 * keep passing when a new one appears, and this defect is precisely "the
		 * same words in one more place than anybody counted".
		 */
		await openApp(page, `/mail/${accountId}/ARCHIVE`);
		await page.getByRole('button', { name: 'Rozbalit konverzaci Re: Plán vydání' }).click();
		await expect(archiveMember(page, 'arch-01')).toBeVisible();

		const grid = conversationGrid(page);
		const mentions = await grid.evaluate((el) => {
			const count = (text: string | null) => (text?.match(/Plán vydání/g) ?? []).length;
			const inRow = (row: Element) =>
				count((row as HTMLElement).innerText) +
				[...row.querySelectorAll('[aria-label]')].reduce(
					(sum, node) => sum + count(node.getAttribute('aria-label')),
					0
				);
			const rows = [...el.querySelectorAll('[role="row"][data-stable-id]')];
			return {
				conversation: rows
					.filter((r) => r.getAttribute('data-row-kind') === 'conversation')
					.reduce((s, r) => s + inRow(r), 0),
				members: rows
					.filter((r) => r.getAttribute('data-row-kind') === 'member')
					.reduce((s, r) => s + inRow(r), 0),
				memberRows: rows.filter((r) => r.getAttribute('data-row-kind') === 'member').length
			};
		});

		expect(mentions.memberRows).toBe(3);
		// Not one mention on any member row, however many members there are.
		expect(mentions.members).toBe(0);
		/*
		 * The conversation row still owns it, in all four places it belongs: the
		 * link text, the expand button, the checkbox and the actions trigger. The
		 * number rather than "more than zero" — dropping it from two of the four
		 * would make the row quieter about what the thread is, and a loose
		 * assertion would call that fine.
		 */
		expect(mentions.conversation).toBe(4);

		// What a member says instead: who, and when. Same shape as its checkbox
		// (selectMemberFrom), from one shared helper, so the two cannot drift.
		const member = archiveMember(page, 'arch-02');
		await expect(member.locator('[data-col="4"]')).toHaveText(/Jana Novak/);
		await expect(
			member.getByRole('button', { name: /^Akce pro zprávu od Jana Novak .*, 21\. 4\./ })
		).toBeVisible();
	});

	test('prázdná buňka předmětu nepolyká pohyb šipkami ani návrat na rodiče', async ({ page }) => {
		/*
		 * A member's subject cell is empty but must stay a cell: `focusGridCell`
		 * resolves a roving move through `[data-cell-target][data-col]` inside the
		 * target row, so a row missing one would swallow a move into that column
		 * and strand the cursor on the parent. ArrowDown from the parent's subject
		 * does not stop in it, since it says nothing (#1106): it goes on to the
		 * member's sender cell, the one that names the member.
		 */
		await openApp(page, `/mail/${accountId}/ARCHIVE`);
		await page.getByRole('button', { name: 'Rozbalit konverzaci Re: Plán vydání' }).click();
		await expect(archiveMember(page, 'arch-01')).toBeVisible();

		const parentSubject = archiveRow(page, 'arch-03').locator('[data-cell-target][data-col="3"]');
		await parentSubject.focus();
		await expect(parentSubject).toBeFocused();

		await parentSubject.press('ArrowDown');
		await expect(
			archiveMember(page, 'arch-01').locator('[data-cell-target][data-col="4"]:focus')
		).toHaveCount(1);
		await expect(
			archiveMember(page, 'arch-01').locator('[data-cell-target][data-col="3"]')
		).toHaveCount(1);

		/*
		 * And the treegrid contract answers on the member's own anchor. Expanding
		 * leaves the cursor on the sender cell, so ArrowLeft has to climb back to
		 * the parent from there — checking it only from the subject cell would test
		 * a column the user never lands on.
		 */
		const memberSender = archiveMember(page, 'arch-01').locator('[data-cell-target][data-col="4"]');
		await memberSender.focus();
		await memberSender.press('ArrowLeft');
		// On the parent's own anchor, its subject cell — not merely somewhere in
		// the parent row. Landing on its expand cell or its checkbox would still
		// satisfy a bare focus count while announcing "Rozbalení" or "Vybrat
		// konverzaci" instead of what the thread is.
		await expect(
			archiveRow(page, 'arch-03').locator('[data-cell-target][data-col="3"]:focus')
		).toHaveCount(1);
	});

	test('šipky na předmětu rozbalí a sbalí konverzaci', async ({ page }) => {
		await openApp(page, `/mail/${accountId}/ARCHIVE`);

		const parent = archiveRow(page, 'arch-03');
		await expect(parent).toBeVisible();
		const subjectCell = parent.locator('[data-cell-target][data-col="3"]');
		await subjectCell.focus();

		await subjectCell.press('ArrowRight');
		await expect(parent).toHaveAttribute('aria-expanded', 'true');
		await expect(archiveMember(page, 'arch-02')).toBeVisible();
		// Deliberately unlike the toggle button, which steps into the thread: this is
		// the WAI-ARIA treegrid contract, where expanding a node leaves focus on it
		// and a second ArrowRight is what walks into the children. The sighted
		// keyboard user gets the spec; browse mode, which never delivers this key,
		// gets the shortcut.
		await expect(subjectCell).toBeFocused();

		await parent.locator('[data-cell-target][data-col="3"]').press('ArrowLeft');
		await expect(parent).toHaveAttribute('aria-expanded', 'false');
		await expect(anyArchiveRow(page, 'arch-02')).toHaveCount(0);
	});

	test('šipka ve split režimu zaostří konverzaci jen jednou', async ({ page }) => {
		await setPrefs(page, { readingPane: 'right' });
		await openApp(page, `/mail/${accountId}/${encodeURIComponent(folderName)}`);

		const subjectOf = (stableId: string) =>
			conversationGrid(page).locator(
				`[role="row"][data-row-kind="conversation"][data-stable-id="${stableId}"] [data-cell-target][data-col="3"]`
			);
		const firstSubject = subjectOf('msg-01');
		await expect(firstSubject).toBeVisible();
		await firstSubject.focus();
		await waitForFocus(firstSubject);

		await page.evaluate(() => {
			const log: string[] = [];
			(window as unknown as { __focusLog: string[] }).__focusLog = log;
			document.addEventListener(
				'focusin',
				(event) => {
					const el = event.target as HTMLElement;
					log.push(
						el === document.body
							? 'BODY'
							: (el.closest('[data-stable-id]')?.getAttribute('data-stable-id') ?? 'other')
					);
				},
				true
			);
		});

		await page.keyboard.press('ArrowDown');
		await page.waitForURL(`**/mail/${accountId}/${encodeURIComponent(folderName)}/msg-02`);
		await expect(bodyFrame(page)).toBeVisible();

		/*
		 * One focus move for one key press — the flat list's test of the same
		 * name, for the grouped one. The navigation used to reset focus to <body>
		 * and a queued refocus put it back, so a screen reader announced the row
		 * twice. The flat list lost that in #363; this list kept it, because the
		 * grouped view had not been listened to then.
		 */
		await expect
			.poll(() => page.evaluate(() => (window as unknown as { __focusLog: string[] }).__focusLog))
			.toEqual(['msg-02']);
	});

	test('fokus nese buňka předmětu konverzace, ne odkaz uvnitř ní', async ({ page }) => {
		/*
		 * The same structural fault the flat list carried: the subject cell is the
		 * only one in the row holding both text and a focusable element with that
		 * same text, so a roving tabindex on the link made a screen reader
		 * announce the cell it had entered and then the link inside it — the
		 * subject twice per arrow key. Heard in grouped mode with NVDA. It is
		 * structural rather than timing, so counting focus events cannot catch
		 * it; the invariant that keeps it away is that the cell takes focus while
		 * the anchor stays out of the tab order with href and link role intact.
		 */
		await openApp(page, `/mail/${accountId}/ARCHIVE`);

		const parent = archiveRow(page, 'arch-03');
		await expect(parent).toBeVisible();

		/*
		 * Asserted through what the roving treegrid actually moves focus to. A
		 * locator naming the gridcell directly fails with "element not found"
		 * once the target moves back onto the link — true, but silent about why
		 * it matters.
		 */
		const rovingTarget = parent.locator('[data-cell-target][data-col="3"]');
		await expect(rovingTarget).toHaveAttribute('role', 'gridcell');
		await rovingTarget.focus();
		await expect(rovingTarget).toBeFocused();

		// The anchor keeps href and role so browse mode still activates it, but
		// stays out of the tab order so the cell is what gets announced.
		const link = rovingTarget.locator('a');
		await expect(link).toHaveAttribute('tabindex', '-1');
		await expect(link).toHaveRole('link');
	});

	test('buňky konverzace i člena kreslí focus ring se stejným zaoblením', async ({ page }) => {
		/*
		 * `focusRingInset` is an inset box-shadow, so the ring's corners are
		 * whatever `border-radius` sits on the element drawing it. The subject
		 * cell had lost that class to the link inside it when the roving tabindex
		 * moved out, so one cell per row flashed a square ring while its
		 * neighbours flashed rounded ones.
		 *
		 * The cross-folder member is the row that makes this worth asserting
		 * twice: select, expand and actions are empty divs there — nothing to
		 * tick, nothing to expand, nothing to act on — so those three draw the
		 * ring themselves instead of handing it to a native control.
		 */
		await setMockFlags(page, { inboxThreadMember: true });
		await openApp(page, `/mail/${accountId}/ARCHIVE`);

		const parent = archiveRow(page, 'arch-03');
		await expect(parent).toBeVisible();
		await parent.locator('[data-expand-toggle]').click();

		const member = archiveMember(page, 'inbox-plan-01');
		await expect(member).toBeVisible();

		const radiiOf = (row: Locator, cols: number[]) =>
			row.evaluate(
				(el, wanted) =>
					wanted.map((col) => {
						const cell = el.querySelector(`[data-cell-target][data-col="${col}"]`);
						return cell ? getComputedStyle(cell).borderRadius : null;
					}),
				cols
			);

		// A conversation row: status, subject, sender, date. Its select, expand
		// and actions columns hold a checkbox, a toggle and a menu trigger, each
		// carrying a radius of its own — those are not this rule's business.
		const parentRadii = await radiiOf(parent, [2, 3, 4, 5]);
		expect(parentRadii).not.toContain(null);
		expect(new Set(parentRadii).size).toBe(1);
		// Equality alone would also hold with every corner square, which is the
		// state this test exists to keep out.
		expect(parentRadii[0]).not.toBe('0px');

		// The cross-folder member: every one of its seven columns is a cell that
		// draws its own ring.
		const memberRadii = await radiiOf(member, [0, 1, 2, 3, 4, 5, 6]);
		expect(memberRadii).not.toContain(null);
		expect(new Set(memberRadii).size).toBe(1);
		expect(memberRadii[0]).not.toBe('0px');
	});

	test('fokus nese buňka odesílatele členské řádky, ne odkaz uvnitř ní', async ({ page }) => {
		/*
		 * The third row of the same structure the two subject columns already
		 * dropped, and the one that outlived both fixes. A member row is read
		 * through its SENDER cell — readingAnchorCol sends the cursor there,
		 * because a member's subject cell is deliberately empty — and that cell
		 * holds the counterpart's name together with a link carrying the same
		 * name, which is exactly the pair that made a screen reader announce the
		 * cell and then the element inside it.
		 *
		 * Unlike the two subject columns, this one was NOT heard: it is derived
		 * from a structure whose fix listening settled twice. So what is asserted
		 * here is the structure and the activation, never the announcement.
		 */
		await openApp(page, `/mail/${accountId}/ARCHIVE`);

		const parent = archiveRow(page, 'arch-03');
		await expect(parent).toBeVisible();
		await parent.locator('[data-expand-toggle]').click();

		const member = archiveMember(page, 'arch-02');
		await expect(member).toBeVisible();

		/*
		 * Through what the treegrid actually moves focus to, like the two tests
		 * above: naming the gridcell directly fails with "element not found" the
		 * moment the target slips back onto the link, which is true and silent
		 * about why it matters.
		 */
		const rovingTarget = member.locator('[data-cell-target][data-col="4"]');
		await expect(rovingTarget).toHaveAttribute('role', 'gridcell');
		await rovingTarget.focus();
		await expect(rovingTarget).toBeFocused();

		// The anchor keeps href and role so browse mode still activates it, and
		// stays out of the tab order so the cell is what gets announced.
		const link = rovingTarget.locator('a');
		await expect(link).toHaveAttribute('tabindex', '-1');
		await expect(link).toHaveRole('link');

		// And the cell that now holds focus still opens the member's message:
		// moving the tabindex must not cost the row its activation.
		await rovingTarget.press('Enter');
		await page.waitForURL(`**/mail/${accountId}/ARCHIVE/arch-02`);
	});

	test('otevření člena rozbaleného vlákna přejde na jeho zprávu', async ({ page }) => {
		await openApp(page, `/mail/${accountId}/ARCHIVE`);

		const parent = archiveRow(page, 'arch-03');
		await expect(parent).toBeVisible();
		await parent.locator('[data-expand-toggle]').click();

		const member = archiveMember(page, 'arch-02');
		await expect(member).toBeVisible();
		// Member rows follow the same click model as the parents: a click opens.
		await member.click();

		await page.waitForURL(`**/mail/${accountId}/ARCHIVE/arch-02`);
	});

	test('rozbalovací tlačítko vlákno jen rozbalí, konverzaci neotevře', async ({ page }) => {
		await openApp(page, `/mail/${accountId}/ARCHIVE`);

		// The one exemption from "a click opens": the toggle is a real control and
		// keeps its click to itself, or expanding a thread would navigate away.
		const parent = archiveRow(page, 'arch-03');
		await expect(parent).toBeVisible();
		await parent.locator('[data-expand-toggle]').click();

		await expect(parent).toHaveAttribute('aria-expanded', 'true');
		await expect(archiveMember(page, 'arch-02')).toBeVisible();
		await expect(page).toHaveURL(new RegExp(`/mail/${accountId}/ARCHIVE$`));
	});

	test('smazaný člen vlákna se nepočítá do odznaku ani se nezobrazí mezi členy', async ({
		page
	}) => {
		// The badge and the expanded rows come from one server-side scope, so a
		// trashed reply must be absent from both. Without the seed the trash
		// fixtures share no subject with a live thread and this stays untested.
		await setMockFlags(page, { trashThreadMember: true });
		await openApp(page, `/mail/${accountId}/ARCHIVE`);

		const parent = archiveRow(page, 'arch-03');
		await expect(parent).toBeVisible();
		// Still 3 — the two trashed replies do not raise the count.
		await expect(parent.getByText('konverzace, 3 zprávy')).toBeAttached();

		await parent.locator('[data-expand-toggle]').click();
		await expect(parent).toHaveAttribute('aria-expanded', 'true');

		await expect(archiveMember(page, 'arch-01')).toBeVisible();
		await expect(anyArchiveRow(page, 'trash-plan-01')).toHaveCount(0);
		await expect(anyArchiveRow(page, 'trash-plan-02')).toHaveCount(0);
	});

	test('vlastní odpověď z Odeslaných není součástí konverzace', async ({ page }) => {
		// Sent is one of the folders a conversation never spans: a thread in a
		// receiving folder is about the mail that arrived, and a folder-scoped bulk
		// action could not reach the sent copy anyway. sent-plan-01 belongs to this
		// very thread, so it is the seam that proves the rule.
		await openApp(page, `/mail/${accountId}/ARCHIVE`);

		const parent = archiveRow(page, 'arch-03');
		await expect(parent.getByText('konverzace, 3 zprávy')).toBeAttached();
		await parent.locator('[data-expand-toggle]').click();
		await expect(parent).toHaveAttribute('aria-expanded', 'true');

		await expect(anyArchiveRow(page, 'sent-plan-01')).toHaveCount(0);

		// And the Sent view itself stays folder-scoped, like Trash and Junk: the
		// reply groups with the sent messages, never with the archived thread.
		await openApp(page, `/mail/${accountId}/SENT`);

		const sentRow = conversationGrid(page).locator(
			'[role="row"][data-row-kind="conversation"][data-stable-id="sent-plan-01"]'
		);
		await expect(sentRow).toBeVisible();
		await expect(sentRow.getByText('konverzace,')).toHaveCount(0);
		await expect(page.locator('[role="row"][data-stable-id="arch-03"]')).toHaveCount(0);
	});

	test('konverzace v koši zůstane folder-scoped a neukáže členy z jiných složek', async ({
		page
	}) => {
		// The Trash view must only ever show what is actually in the trash —
		// expanding a conversation there must not pull the live members of the same
		// thread in behind it.
		await setMockFlags(page, { trashThreadMember: true });
		await openApp(page, `/mail/${accountId}/TRASH`);

		const grid = conversationGrid(page);
		const parent = grid.locator(
			'[role="row"][data-row-kind="conversation"][data-stable-id="trash-plan-02"]'
		);
		await expect(parent).toBeVisible();
		// Folder-scoped count: the two trashed replies, nothing else.
		await expect(parent.getByText('konverzace, 2 zprávy')).toBeAttached();

		await parent.locator('[data-expand-toggle]').click();
		await expect(parent).toHaveAttribute('aria-expanded', 'true');

		await expect(
			grid.locator('[role="row"][data-row-kind="member"][data-stable-id="trash-plan-01"]')
		).toBeVisible();
		await expect(grid.locator('[role="row"][data-stable-id="arch-01"]')).toHaveCount(0);
		await expect(grid.locator('[role="row"][data-stable-id="arch-02"]')).toHaveCount(0);
		await expect(grid.locator('[role="row"][data-stable-id="arch-03"]')).toHaveCount(0);
		await expect(grid.locator('[role="row"][data-stable-id="sent-plan-01"]')).toHaveCount(0);
	});

	test('člen z jiné složky se ukáže označený složkou a otevře se pod ní', async ({ page }) => {
		// The route folder is what the layout header, the back link and the move
		// control read. Opening the received reply as .../ARCHIVE/inbox-plan-01
		// would describe it as an archived message and offer moving Inbox -> Inbox.
		await setMockFlags(page, { inboxThreadMember: true });
		await openApp(page, `/mail/${accountId}/ARCHIVE`);

		const parent = archiveRow(page, 'arch-03');
		await expect(parent).toBeVisible();
		// The inbox copy is a member of the conversation, so it raises the badge.
		await expect(parent.getByText('konverzace, 4 zprávy')).toBeAttached();
		await parent.locator('[data-expand-toggle]').click();

		const inboxMember = archiveMember(page, 'inbox-plan-01');
		await expect(inboxMember).toBeVisible();
		await expect(inboxMember).toHaveAttribute('aria-level', '2');
		await expect(inboxMember.getByText('Ve složce Doručené')).toBeAttached();

		await inboxMember.click();

		await page.waitForURL(`**/mail/${accountId}/INBOX/inbox-plan-01`);
	});
});

test.describe('Výběr jednotlivých zpráv ve vlákně', () => {
	const memberBox = (page: Page, stableId: string) =>
		archiveMember(page, stableId).locator('input[type="checkbox"]');
	const parentBox = (page: Page, stableId: string) =>
		archiveRow(page, stableId).locator('input[type="checkbox"]');

	test('člen vlákna má vlastní políčko, kopie z jiné složky říká proč ne', async ({ page }) => {
		// Every message of a thread carries the same subject, so the member boxes
		// are named by counterpart and timestamp. arch-01 and arch-03 are both from
		// Petr Marek on one day, which the list date format collapses to a single
		// string — the clock is what keeps their labels apart, so the assertion is
		// that the three differ, not what any one of them says (the rendered time
		// follows the runner's timezone). The inbox copy is out of a folder-scoped
		// action's reach and says so instead of leaving a silent, empty cell where
		// a screen reader expects a checkbox.
		await setMockFlags(page, { inboxThreadMember: true });
		await openApp(page, `/mail/${accountId}/ARCHIVE`);

		const parent = archiveRow(page, 'arch-03');
		await parent.locator('[data-expand-toggle]').click();
		await expect(archiveMember(page, 'arch-02')).toBeVisible();

		await expect(
			page.getByRole('checkbox', { name: /^Vybrat zprávu od Jana Novak <jana@example\.com>, / })
		).toBeVisible();
		const memberLabels = await page
			.locator('[role="row"][data-row-kind="member"] input[type="checkbox"]')
			.evaluateAll((boxes) => boxes.map((box) => box.getAttribute('aria-label') ?? ''));
		expect(memberLabels).toHaveLength(3);
		expect(
			memberLabels.every((label) => /^Vybrat zprávu od .+, .*\d{1,2}:\d{2}$/.test(label))
		).toBe(true);
		expect(new Set(memberLabels).size).toBe(3);
		// The row shows the same timestamp the label announces.
		const memberDate = await archiveMember(page, 'arch-01').locator('[data-col="5"]').innerText();
		expect(memberLabels.some((label) => label.endsWith(memberDate.trim()))).toBe(true);
		await expect(memberBox(page, 'inbox-plan-01')).toHaveCount(0);
		await expect(
			archiveMember(page, 'inbox-plan-01').getByRole('gridcell', {
				name: 'Vybrat nelze, zpráva je ve složce Doručené'
			})
		).toBeVisible();
	});

	test('nejnovější zpráva má vlastní řádek pod konverzací', async ({ page }) => {
		// The parent row shows the newest message but stands for the conversation.
		// Without a child row of its own it was the one message that could not be
		// ticked alone, so an expanded thread lists it like the rest.
		await openApp(page, `/mail/${accountId}/ARCHIVE`);

		const parent = archiveRow(page, 'arch-03');
		await parent.locator('[data-expand-toggle]').click();

		const own = archiveMember(page, 'arch-03');
		await expect(own).toBeVisible();
		await expect(own).toHaveAttribute('aria-level', '2');
		// The badge counts three, and three child rows now account for it.
		await expect(parent.getByText('konverzace, 3 zprávy')).toBeAttached();

		await memberBox(page, 'arch-03').check();

		const toolbar = page.getByRole('toolbar', { name: 'Hromadné akce' });
		await expect(toolbar.getByText('1 vybraná zpráva')).toBeVisible();
		await expect(parentBox(page, 'arch-03')).toBeChecked({ indeterminate: true });

		await toolbar.getByRole('button', { name: 'Smazat vybrané' }).click();

		// Only the newest message goes; arch-02 becomes the row the thread shows.
		await expect(archiveRow(page, 'arch-02')).toBeVisible();
		await expect(archiveRow(page, 'arch-03')).toHaveCount(0);
	});

	test('zaškrtnutí jednoho člena vybere jen jeho a smaže jen jeho', async ({ page }) => {
		await openApp(page, `/mail/${accountId}/ARCHIVE`);

		const parent = archiveRow(page, 'arch-03');
		await parent.locator('[data-expand-toggle]').click();
		await expect(archiveMember(page, 'arch-02')).toBeVisible();
		await memberBox(page, 'arch-02').check();

		const toolbar = page.getByRole('toolbar', { name: 'Hromadné akce' });
		await expect(toolbar.getByText('1 vybraná zpráva')).toBeVisible();
		// Part of the thread ticked — the parent must not claim the whole of it.
		await expect(parentBox(page, 'arch-03')).toBeChecked({ indeterminate: true });

		await toolbar.getByRole('button', { name: 'Smazat vybrané' }).click();

		// Only the ticked reply leaves the folder; the thread stays, one shorter,
		// with its other members untouched.
		await expect(archiveMember(page, 'arch-02')).toHaveCount(0);
		await expect(archiveRow(page, 'arch-03')).toBeVisible();
		await expect(archiveRow(page, 'arch-03').getByText('konverzace, 2 zprávy')).toBeAttached();
		await expect(archiveMember(page, 'arch-01')).toBeVisible();
	});

	test('odškrtnutí člena vybrané konverzace nechá zbytek vlákna vybraný', async ({ page }) => {
		await openApp(page, `/mail/${accountId}/ARCHIVE`);

		const parent = archiveRow(page, 'arch-03');
		await parent.locator('[data-expand-toggle]').click();
		await expect(archiveMember(page, 'arch-01')).toBeVisible();
		await parentBox(page, 'arch-03').check();

		// Selecting the conversation ticks its members in the folder in view.
		await expect(memberBox(page, 'arch-01')).toBeChecked();
		await expect(memberBox(page, 'arch-02')).toBeChecked();
		await expect(memberBox(page, 'arch-03')).toBeChecked();

		await memberBox(page, 'arch-01').uncheck();

		const toolbar = page.getByRole('toolbar', { name: 'Hromadné akce' });
		// The newest message plus the reply that stayed ticked.
		await expect(toolbar.getByText('2 vybrané zprávy')).toBeVisible();
		await expect(parentBox(page, 'arch-03')).toBeChecked({ indeterminate: true });

		await toolbar.getByRole('button', { name: 'Smazat vybrané' }).click();

		// The unticked message is the one left behind, and it becomes the row.
		await expect(archiveRow(page, 'arch-01')).toBeVisible();
		await expect(archiveRow(page, 'arch-03')).toHaveCount(0);
		await expect(archiveMember(page, 'arch-02')).toHaveCount(0);
		// Part of one conversation is still one conversation to name.
		await expect(
			page.getByRole('status').filter({ hasText: 'Smazány 2 zprávy z konverzace: Re: Plán vydání' })
		).toBeVisible();
	});

	test('zaškrtnutí zbylých zpráv vydrží, i když se nejnovější právě maže', async ({ page }) => {
		// The deleted newest message represents the conversation until the reload,
		// and the ticks were kept under its id: they went with it, bar and all.
		await openApp(page, `/mail/${accountId}/ARCHIVE`);

		await archiveRow(page, 'arch-03').locator('[data-expand-toggle]').click();
		const newest = archiveMember(page, 'arch-03').locator('[data-cell-target][data-col="4"]');
		await newest.focus();
		await waitForFocus(newest);
		const reload = await holdNextFetch(page, '/messages/account/');
		await page.keyboard.press('Delete');
		await reload.started();

		await memberBox(page, 'arch-01').check();
		await memberBox(page, 'arch-02').check();
		const toolbar = page.getByRole('toolbar', { name: 'Hromadné akce' });
		await expect(toolbar.getByText('2 vybrané zprávy')).toBeVisible();

		await reload.release();
		await expect(anyArchiveRow(page, 'arch-03')).toHaveCount(0);
		await expect(memberBox(page, 'arch-01')).toBeChecked();
		await expect(memberBox(page, 'arch-02')).toBeChecked();
		// The two are all the conversation has left.
		await expect(toolbar.getByText('1 vybraná konverzace')).toBeVisible();

		await toolbar.getByRole('button', { name: 'Smazat vybrané' }).click();
		await expect(anyArchiveRow(page, 'arch-01')).toHaveCount(0);
		await expect(anyArchiveRow(page, 'arch-02')).toHaveCount(0);
	});

	test('vybraná rozbalená konverzace zůstane vybraná, když se smaže její nejnovější zpráva', async ({
		page
	}) => {
		// The tick of a conversation is kept under its newest message, and went
		// with it although the rest of the conversation stayed.
		await openApp(page, `/mail/${accountId}/ARCHIVE`);
		await archiveRow(page, 'arch-03').locator('[data-expand-toggle]').click();
		await expect(archiveMember(page, 'arch-01')).toBeVisible();
		await parentBox(page, 'arch-03').check();

		const newest = archiveMember(page, 'arch-03').locator('[data-cell-target][data-col="4"]');
		await newest.focus();
		await waitForFocus(newest);
		const reload = await holdNextFetch(page, '/messages/account/');
		await page.keyboard.press('Delete');
		await reload.started();
		const toolbar = page.getByRole('toolbar', { name: 'Hromadné akce' });
		await expect(toolbar.getByText('2 vybrané zprávy')).toBeVisible();
		await expect(memberBox(page, 'arch-01')).toBeChecked();
		await expect(memberBox(page, 'arch-02')).toBeChecked();

		await reload.release();
		await expect(anyArchiveRow(page, 'arch-03')).toHaveCount(0);
		await expect(toolbar.getByText('1 vybraná konverzace')).toBeVisible();
		await expect(parentBox(page, 'arch-02')).toBeChecked();
		await expect(parentBox(page, 'arch-02')).toHaveJSProperty('indeterminate', false);

		await toolbar.getByRole('button', { name: 'Smazat vybrané' }).click();
		await expect(anyArchiveRow(page, 'arch-01')).toHaveCount(0);
		await expect(anyArchiveRow(page, 'arch-02')).toHaveCount(0);
	});

	test('vybraná sbalená konverzace zůstane vybraná, když se smaže její otevřená zpráva', async ({
		page
	}) => {
		await setPrefs(page, { readingPane: 'right' });
		await openApp(page, `/mail/${accountId}/ARCHIVE`);
		await parentBox(page, 'arch-03').check();
		await archiveRow(page, 'arch-03').locator('[data-cell-target][data-col="3"]').click();
		await page.waitForURL(`**/mail/${accountId}/ARCHIVE/arch-03`);

		await page
			.getByRole('toolbar', { name: 'Akce se zprávami' })
			.getByRole('button', { name: 'Smazat', exact: true })
			.click();

		await expect(anyArchiveRow(page, 'arch-03')).toHaveCount(0);
		await expect(parentBox(page, 'arch-02')).toBeChecked();
		await expect(
			page.getByRole('toolbar', { name: 'Hromadné akce' }).getByText('1 vybraná konverzace')
		).toBeVisible();
	});

	test('poslední zbylá zpráva vybrané konverzace zůstane vybraná', async ({ page }) => {
		await openApp(page, `/mail/${accountId}/ARCHIVE`);
		await archiveRow(page, 'arch-03').locator('[data-expand-toggle]').click();
		await expect(archiveMember(page, 'arch-01')).toBeVisible();
		await archiveMember(page, 'arch-02')
			.locator('[data-cell-target][data-col="4"]')
			.press('Delete');
		await expect(anyArchiveRow(page, 'arch-02')).toHaveCount(0);
		await parentBox(page, 'arch-03').check();
		await archiveMember(page, 'arch-03')
			.locator('[data-cell-target][data-col="4"]')
			.press('Delete');

		await expect(anyArchiveRow(page, 'arch-03')).toHaveCount(0);
		await expect(parentBox(page, 'arch-01')).toBeChecked();
		await expect(parentBox(page, 'arch-01')).toHaveJSProperty('indeterminate', false);
	});

	/**
	 * Changes the ARCHIVE conversation in every answer from now on, as another
	 * client would; with `threadOnly` the listing has not caught up yet.
	 */
	const changeThread = (
		page: Page,
		change: { gone?: string; arrived?: 'newest' | 'oldest'; threadOnly?: boolean }
	): Promise<void> =>
		page.evaluate(({ gone, arrived, threadOnly }) => {
			const original = window.fetch;
			window.fetch = async (...args) => {
				const response = await original(...args);
				const url = String(args[0] instanceof Request ? args[0].url : args[0]);
				if (!/folder\/conversations|\/threads\//.test(url)) return response;
				const body = await response.json();
				const added = (message: object) => ({
					...message,
					stableId: 'arch-new',
					receivedAt: arrived === 'oldest' ? '2020-01-01T10:00:00' : '2030-01-01T10:00:00'
				});
				if (body.messages) {
					if (arrived) body.messages.push(added(body.messages[0]));
					body.messages = body.messages.filter((m: { stableId: string }) => m.stableId !== gone);
				}
				for (const row of threadOnly ? [] : (body.content ?? [])) {
					if (gone && row.folderMessageIds.includes(gone)) row.messageCount -= 1;
					row.folderMessageIds = row.folderMessageIds.filter((id: string) => id !== gone);
					if (!arrived) continue;
					row.messageCount += 1;
					row.folderMessageIds.push('arch-new');
					if (arrived === 'newest') row.latest = added(row.latest);
				}
				return new Response(JSON.stringify(body), {
					status: 200,
					headers: { 'content-type': 'application/json' }
				});
			};
		}, change);

	test('starší zpráva, která mezitím přibyla, se do vybrané sbalené konverzace nedostane', async ({
		page
	}) => {
		// Put back from Trash while the list reloads: older than the deleted
		// message, so its date does not tell. "Smazat vybrané" took it too.
		await setPrefs(page, { readingPane: 'right' });
		await openApp(page, `/mail/${accountId}/ARCHIVE`);
		await parentBox(page, 'arch-03').check();
		await archiveRow(page, 'arch-03').locator('[data-cell-target][data-col="3"]').click();
		await page.waitForURL(`**/mail/${accountId}/ARCHIVE/arch-03`);
		await changeThread(page, { arrived: 'oldest' });

		await page
			.getByRole('toolbar', { name: 'Akce se zprávami' })
			.getByRole('button', { name: 'Smazat', exact: true })
			.click();

		await expect(archiveRow(page, 'arch-02')).toBeVisible();
		await expect(parentBox(page, 'arch-02')).not.toBeChecked();
		await expect(
			page
				.getByRole('toolbar', { name: 'Hromadné akce' })
				.getByRole('button', { name: 'Smazat vybrané' })
		).toHaveCount(0);
	});

	test('starší zpráva, která přijde do vybrané zavřené konverzace, zruší její výběr', async ({
		page
	}) => {
		// The conversation keeps its newest message, and kept its selection too:
		// "Smazat vybrané" then took a message the user had not seen.
		await openApp(page, `/mail/${accountId}/ARCHIVE`);
		await parentBox(page, 'arch-03').check();
		await changeThread(page, { arrived: 'oldest' });

		await pushSyncCompleted(page, 'ARCHIVE');

		await expect(archiveRow(page, 'arch-03')).toBeVisible();
		await expect(parentBox(page, 'arch-03')).not.toBeChecked();
		await expect(page.getByRole('button', { name: 'Smazat vybrané' })).toHaveCount(0);
		await expect(
			page.getByText('Jedna konverzace už není vybraná, protože se změnily její zprávy.')
		).toBeAttached();
	});

	test('když vybraná konverzace zmizí ze stránky, seznam to řekne', async ({ page }) => {
		// Deleted in another program, or moved to the next page by new mail.
		await openApp(page, `/mail/${accountId}/ARCHIVE`);
		await parentBox(page, 'arch-03').check();
		await page.evaluate(() => {
			const original = window.fetch;
			window.fetch = async (...args) => {
				const response = await original(...args);
				const url = String(args[0] instanceof Request ? args[0].url : args[0]);
				if (!url.includes('/conversations')) return response;
				const body = await response.clone().json();
				if (!Array.isArray(body.content)) return response;
				body.content = body.content.filter(
					(row: { latest: { stableId: string } }) => row.latest.stableId !== 'arch-03'
				);
				return Response.json(body);
			};
		});
		const said = page.getByText(
			'Jedna konverzace už není vybraná, protože už není na této stránce.'
		);

		await pushSyncCompleted(page, 'ARCHIVE');
		await expect(archiveRow(page, 'arch-03')).toHaveCount(0);
		await expect(said).toBeAttached();
		await expect(page.getByRole('button', { name: 'Smazat vybrané' })).toHaveCount(0);
	});

	test('po hromadném smazání se o výběru smazané konverzace nic neříká', async ({ page }) => {
		await openApp(page, `/mail/${accountId}/ARCHIVE`);
		await parentBox(page, 'arch-03').check();
		await page.evaluate(() => {
			const heard: string[] = [];
			(window as { __heard?: string[] }).__heard = heard;
			new MutationObserver(() => {
				if (/už není vybraná/.test(document.body.textContent ?? '')) heard.push('gone');
			}).observe(document.body, { subtree: true, childList: true, characterData: true });
		});

		await page.getByRole('button', { name: 'Smazat vybrané' }).click();
		await expect(archiveRow(page, 'arch-03')).toHaveCount(0);
		await expect(page.getByRole('button', { name: 'Smazat vybrané' })).toHaveCount(0);
		expect(await page.evaluate(() => (window as { __heard?: string[] }).__heard)).toEqual([]);
	});

	test('o výběru, který ze stránky odejde během označení za přečtené, se nic neříká', async ({
		page
	}) => {
		// New mail pushes the conversation off the page by the time the action
		// reloads it. The user asked for the action and it was done.
		await openApp(page, `/mail/${accountId}/ARCHIVE`);
		await parentBox(page, 'arch-03').check();
		await page.evaluate(() => {
			const heard: string[] = [];
			(window as { __heard?: string[] }).__heard = heard;
			new MutationObserver(() => {
				if (/už není vybraná/.test(document.body.textContent ?? '')) heard.push('gone');
			}).observe(document.body, { subtree: true, childList: true, characterData: true });
			const original = window.fetch;
			window.fetch = async (...args) => {
				const response = await original(...args);
				const url = String(args[0] instanceof Request ? args[0].url : args[0]);
				if (!url.includes('/conversations')) return response;
				const body = await response.clone().json();
				if (!Array.isArray(body.content)) return response;
				body.content = body.content.filter(
					(row: { latest: { stableId: string } }) => row.latest.stableId !== 'arch-03'
				);
				return Response.json(body);
			};
		});

		await page
			.getByRole('toolbar', { name: 'Hromadné akce', exact: true })
			.getByRole('button', { name: 'Označit jako…', exact: true })
			.click();
		await page.getByRole('menuitem', { name: 'Nepřečtené', exact: true }).click();
		await expect(archiveRow(page, 'arch-03')).toHaveCount(0);
		await expect(page.getByRole('button', { name: 'Smazat vybrané' })).toHaveCount(0);
		await page.waitForTimeout(300);
		expect(await page.evaluate(() => (window as { __heard?: string[] }).__heard)).toEqual([]);
	});

	/** The messages the page asks the server to delete from now on. */
	const watchDeletes = async (page: Page): Promise<() => Promise<string[]>> => {
		await page.evaluate(() => {
			const deleted: string[] = [];
			(window as { __deleted?: string[] }).__deleted = deleted;
			const original = window.fetch;
			window.fetch = (...args) => {
				const [input, init] = args;
				const method = input instanceof Request ? input.method : init?.method;
				const url = input instanceof Request ? input.url : String(input);
				if (method === 'DELETE') deleted.push(new URL(url).pathname.split('/').at(-1) ?? '');
				return original(...args);
			};
		});
		return () =>
			page.evaluate(() => [...((window as { __deleted?: string[] }).__deleted ?? [])].sort());
	};

	test('hromadné smazání nevezme zprávu, kterou seznam ještě neukázal', async ({ page }) => {
		// It came after the list loaded, so only the thread fetched for the delete
		// knows of it.
		await openApp(page, `/mail/${accountId}/ARCHIVE`);
		await parentBox(page, 'arch-03').check();
		await changeThread(page, { arrived: 'oldest', threadOnly: true });
		const deletes = await watchDeletes(page);

		await page.getByRole('button', { name: 'Smazat vybrané' }).click();

		await expect.poll(deletes).toEqual(['arch-01', 'arch-02', 'arch-03']);
	});

	test('zaškrtnutí v jiné složce vydrží, i když až potom doběhne hromadné smazání', async ({
		page
	}) => {
		await openApp(page, `/mail/${accountId}/ARCHIVE`);
		await parentBox(page, 'arch-03').check();
		const deletes = await watchDeletes(page);
		const answer = await holdNextFetch(page, '/arch-0');
		await page.getByRole('button', { name: 'Smazat vybrané' }).click();
		await answer.started();

		await page.locator('#workspace-pane a[href$="/INBOX"]').click();
		await page.waitForURL(`**/mail/${accountId}/INBOX`);
		const box = page.getByRole('checkbox', { name: 'Vybrat zprávu Projektové podklady' });
		await box.check();
		await answer.release();

		await expect.poll(async () => (await deletes()).length).toBeGreaterThan(0);
		await expect(page.getByText(/^Smazán/).first()).toBeVisible();
		await expect(box).toBeChecked();
	});

	test('zaškrtnutí poslední zprávy nevybere tu, kterou otevřená konverzace ještě neukázala', async ({
		page
	}) => {
		// The list has the new message, the open thread is still being fetched.
		await openApp(page, `/mail/${accountId}/ARCHIVE`);
		await archiveRow(page, 'arch-03').locator('[data-expand-toggle]').click();
		await archiveMember(page, 'arch-01').getByRole('checkbox').check();
		await archiveMember(page, 'arch-02').getByRole('checkbox').check();
		await changeThread(page, { arrived: 'oldest' });
		await page.evaluate(() => {
			const original = window.fetch;
			const released = new Promise<void>((resolve) => {
				(window as { __releaseThread?: () => void }).__releaseThread = resolve;
			});
			window.fetch = async (...args) => {
				const url = String(args[0] instanceof Request ? args[0].url : args[0]);
				if (url.includes('/threads/')) await released;
				return original(...args);
			};
		});
		await pushSyncCompleted(page, 'ARCHIVE');
		await expect(
			archiveRow(page, 'arch-03').getByText('konverzace, 4 zprávy', { exact: false })
		).toBeAttached();

		await archiveMember(page, 'arch-03').getByRole('checkbox').check();
		await expect(parentBox(page, 'arch-03')).toHaveJSProperty('indeterminate', true);

		await page.evaluate(() => (window as { __releaseThread?: () => void }).__releaseThread?.());
		await expect(archiveMember(page, 'arch-new')).toBeVisible();
		await expect(archiveMember(page, 'arch-new').getByRole('checkbox')).not.toBeChecked();
		const deletes = await watchDeletes(page);
		await page.getByRole('button', { name: 'Smazat vybrané' }).click();
		await expect.poll(deletes).toEqual(['arch-01', 'arch-02', 'arch-03']);
	});

	test('smazání konverzace z řádku nevezme zprávu, kterou seznam ještě neukázal', async ({
		page
	}) => {
		await openApp(page, `/mail/${accountId}/ARCHIVE`);
		await expect(archiveRow(page, 'arch-03')).toBeVisible();
		await changeThread(page, { arrived: 'oldest', threadOnly: true });
		const deletes = await watchDeletes(page);

		await archiveRow(page, 'arch-03').locator('[data-cell-target][data-col="4"]').press('Delete');

		await expect.poll(deletes).toEqual(['arch-01', 'arch-02', 'arch-03']);
	});

	test('zaškrtnutí vydrží, když do konverzace přijde nová zpráva', async ({ page }) => {
		// With all the messages left ticked, the selection was kept under the
		// newest of them, and the next message took it away without a word.
		await openApp(page, `/mail/${accountId}/ARCHIVE`);
		await archiveRow(page, 'arch-03').locator('[data-expand-toggle]').click();
		await memberBox(page, 'arch-01').check();
		await memberBox(page, 'arch-02').check();
		await archiveMember(page, 'arch-03')
			.locator('[data-cell-target][data-col="4"]')
			.press('Delete');
		const toolbar = page.getByRole('toolbar', { name: 'Hromadné akce' });
		await expect(toolbar.getByText('1 vybraná konverzace')).toBeVisible();

		await changeThread(page, { arrived: 'newest' });
		await pushSyncCompleted(page, 'ARCHIVE');

		await expect(memberBox(page, 'arch-new')).toBeVisible();
		await expect(memberBox(page, 'arch-new')).not.toBeChecked();
		await expect(memberBox(page, 'arch-01')).toBeChecked();
		await expect(memberBox(page, 'arch-02')).toBeChecked();
		await expect(toolbar.getByText('2 vybrané zprávy')).toBeVisible();
	});

	test('jediná zbylá zpráva vybrané konverzace se počítá jednou', async ({ page }) => {
		await openApp(page, `/mail/${accountId}/ARCHIVE`);
		await archiveRow(page, 'arch-03').locator('[data-expand-toggle]').click();
		await expect(archiveMember(page, 'arch-01')).toBeVisible();
		await parentBox(page, 'arch-03').check();
		await changeThread(page, { gone: 'arch-01' });
		await archiveMember(page, 'arch-03')
			.locator('[data-cell-target][data-col="4"]')
			.press('Delete');

		await expect(archiveMember(page, 'arch-03')).toHaveCount(0);
		await expect(parentBox(page, 'arch-02')).toBeChecked();
		await expect(
			page
				.getByRole('toolbar', { name: 'Hromadné akce' })
				.getByRole('status')
				.filter({ hasText: /^\s*1 vybraná konverzace\s*$/ })
		).toBeVisible();
	});

	test('opětovné zaškrtnutí všech členů se sloučí zpět na výběr konverzace', async ({ page }) => {
		// A fully ticked thread has to fall back to the conversation-level
		// selection: that is the state a collapsed row can still show, and what the
		// toolbar counts.
		await openApp(page, `/mail/${accountId}/ARCHIVE`);

		const parent = archiveRow(page, 'arch-03');
		await parent.locator('[data-expand-toggle]').click();
		await expect(archiveMember(page, 'arch-01')).toBeVisible();
		await parentBox(page, 'arch-03').check();
		await memberBox(page, 'arch-01').uncheck();

		const toolbar = page.getByRole('toolbar', { name: 'Hromadné akce' });
		await expect(toolbar.getByText('2 vybrané zprávy')).toBeVisible();

		await memberBox(page, 'arch-01').check();

		await expect(toolbar.getByText('1 vybraná konverzace')).toBeVisible();
		await expect(parentBox(page, 'arch-03')).toBeChecked();
		await expect(parentBox(page, 'arch-03')).toHaveJSProperty('indeterminate', false);
	});
});

test.describe('Hromadné akce nad konverzacemi', () => {
	test('smazání vybrané konverzace zasáhne členy v aktuální složce, kopii jinde nechá být', async ({
		page
	}) => {
		// The inbox copy is a counted member of this conversation, which is what
		// makes it the right probe: a bulk delete fired from ARCHIVE still must not
		// reach it, even though the row it was fired from counts it.
		await setMockFlags(page, { inboxThreadMember: true });
		await openApp(page, `/mail/${accountId}/ARCHIVE`);

		const parent = archiveRow(page, 'arch-03');
		await expect(parent).toBeVisible();
		await parent.locator('input[type="checkbox"]').check();

		const toolbar = page.getByRole('toolbar', { name: 'Hromadné akce' });
		await expect(toolbar.getByText('1 vybraná konverzace')).toBeVisible();
		await toolbar.getByRole('button', { name: 'Smazat vybrané' }).click();

		// ARCHIVE is not the trash folder, so the delete moves the conversation's
		// ARCHIVE members out — the folder empties and the treegrid unmounts.
		await expect(conversationGrid(page)).toHaveCount(0);
		await expect(page.locator('[role="row"][data-stable-id="arch-03"]')).toHaveCount(0);
		await expect(
			page.getByRole('status').filter({ hasText: 'Smazány 3 zprávy z konverzace: Re: Plán vydání' })
		).toBeVisible();

		// Folder-scoped semantics: the received reply in the same thread must
		// survive a bulk delete fired from the ARCHIVE view.
		await openApp(page, `/mail/${accountId}/INBOX`);
		await expect(
			conversationGrid(page).locator('[role="row"][data-stable-id="inbox-plan-01"]')
		).toBeVisible();
	});

	test('přesun vybrané konverzace přesune členy v aktuální složce', async ({ page }) => {
		await openApp(page, `/mail/${accountId}/ARCHIVE`);

		const parent = archiveRow(page, 'arch-03');
		await expect(parent).toBeVisible();
		await parent.locator('input[type="checkbox"]').check();

		const toolbar = page.getByRole('toolbar', { name: 'Hromadné akce' });
		await toolbar.getByRole('button', { name: 'Přesunout vybrané' }).click();
		await page.getByRole('menuitem', { name: 'Spam', exact: true }).click();

		await expect(conversationGrid(page)).toHaveCount(0);
		await expect(page.locator('[role="row"][data-stable-id="arch-03"]')).toHaveCount(0);
	});
});

test.describe('Řádkové menu Akce v seskupeném režimu', () => {
	test('konverzace má menu Akce a smazání z něj zasáhne členy v aktuální složce', async ({
		page
	}) => {
		// Same probe as the bulk-bar test above: the inbox copy is a counted member
		// of this conversation, so it proves the row menu keeps the same
		// folder-scoped semantics the bulk bar has instead of reaching the whole
		// thread.
		await setMockFlags(page, { inboxThreadMember: true });
		await openApp(page, `/mail/${accountId}/ARCHIVE`);

		const parent = archiveRow(page, 'arch-03');
		await expect(parent).toBeVisible();

		// A conversation row names itself as such — "Akce pro zprávu" would promise
		// the menu acts on one message, which for read/move/delete it does not.
		await parent
			.getByRole('button', { name: 'Akce pro konverzaci Re: Plán vydání', exact: true })
			.click();
		await page.getByRole('menu').getByRole('menuitem', { name: 'Smazat' }).click();

		await expect(conversationGrid(page)).toHaveCount(0);
		await expect(page.locator('[role="row"][data-stable-id="arch-03"]')).toHaveCount(0);
		// Named, as a delete of the open message is — and counted in this folder
		// only, without the inbox copy the thread also holds.
		await expect(
			page.getByRole('status').filter({ hasText: 'Smazány 3 zprávy z konverzace: Re: Plán vydání' })
		).toBeVisible();

		await openApp(page, `/mail/${accountId}/INBOX`);
		await expect(
			conversationGrid(page).locator('[role="row"][data-stable-id="inbox-plan-01"]')
		).toBeVisible();
	});

	test('člen vlákna má vlastní menu a smaže jen sebe', async ({ page }) => {
		await openApp(page, `/mail/${accountId}/ARCHIVE`);

		const parent = archiveRow(page, 'arch-03');
		await expect(parent).toBeVisible();
		await parent.locator('[data-expand-toggle]').click();

		const member = archiveMember(page, 'arch-01');
		await expect(member).toBeVisible();
		await member.getByRole('button', { name: /^Akce pro zprávu/ }).click();
		await page.getByRole('menu').getByRole('menuitem', { name: 'Smazat' }).click();

		// Only that message goes; the conversation and its other members stay.
		await expect(archiveMember(page, 'arch-01')).toHaveCount(0);
		await expect(archiveRow(page, 'arch-03')).toBeVisible();
		// By its own subject, which is not the one the conversation row shows.
		await expect(
			page.getByRole('status').filter({ hasText: 'Zpráva smazána: Plán vydání' })
		).toBeVisible();
	});

	test('člen z jiné složky menu nemá a buňka říká proč', async ({ page }) => {
		await setMockFlags(page, { inboxThreadMember: true });
		await openApp(page, `/mail/${accountId}/ARCHIVE`);

		const parent = archiveRow(page, 'arch-03');
		await expect(parent).toBeVisible();
		await parent.locator('[data-expand-toggle]').click();

		// Actions here are folder-scoped, so a member living elsewhere gets no
		// menu — but the cell is named rather than left as a silent gap, the same
		// way its selection cell is.
		const inboxMember = archiveMember(page, 'inbox-plan-01');
		await expect(inboxMember).toBeVisible();
		await expect(inboxMember.getByRole('button', { name: /^Akce pro/ })).toHaveCount(0);
		await expect(
			inboxMember.getByRole('gridcell', { name: 'Bez akcí, zpráva je ve složce Doručené' })
		).toBeVisible();
	});
});

test.describe('Řádkové menu Akce v koši', () => {
	test('smazání konverzace z řádkového menu v koši se potvrzuje', async ({ page }) => {
		/*
		 * The destructive path this menu must not shortcut. In the trash a delete
		 * is an expunge, and the confirmation is driven by the folder role the
		 * grouped view knows — which is exactly why these actions go through
		 * conversationBulk instead of the flat pipeline the row menu uses
		 * elsewhere.
		 */
		await setMockFlags(page, { trashThreadMember: true });
		await openApp(page, `/mail/${accountId}/TRASH`);

		const parent = conversationGrid(page).locator(
			'[role="row"][data-row-kind="conversation"][data-stable-id="trash-plan-02"]'
		);
		await expect(parent).toBeVisible();

		await parent.getByRole('button', { name: /^Akce pro konverzaci/ }).click();
		await page.getByRole('menu').getByRole('menuitem', { name: 'Smazat' }).click();

		const dialog = page.getByRole('dialog', { name: 'Trvalé smazání' });
		await expect(dialog).toBeVisible();
		// Both trashed members are counted, not just the representative.
		await expect(dialog.getByText('Trvale smazat 2 zprávy z koše?')).toBeVisible();

		await dialog.getByRole('button', { name: 'Smazat trvale' }).click();
		await expect(page.locator('[role="row"][data-stable-id="trash-plan-02"]')).toHaveCount(0);
	});
});

test('klávesnice dojde na buňku akcí a Enter tam otevře menu místo konverzace', async ({
	page
}) => {
	// The reason the column exists: without it the row's actions were reachable
	// only by opening the message. End jumps to the last column, and Enter there
	// must open the menu — the row-open handler has to stay out of that cell.
	await openApp(page, `/mail/${accountId}/ARCHIVE`);

	const parent = archiveRow(page, 'arch-03');
	await expect(parent).toBeVisible();
	const actionsCell = parent.locator('[data-cell-target][data-col="3"]');
	await actionsCell.focus();
	await waitForFocus(actionsCell);

	await page.keyboard.press('End');
	await expect(parent.locator('[data-cell-target]:focus')).toHaveAttribute('data-col', '6');

	await page.keyboard.press('Enter');
	await expect(page.getByRole('menu')).toBeVisible();
	await expect(page).toHaveURL(/\/mail\/1\/ARCHIVE$/);
});

test('samostatná zpráva má menu pojmenované jako zpráva, ne jako konverzace', async ({ page }) => {
	// Same rule as the checkbox label: a row holding one message is a message.
	// Calling it a conversation promises a thread that is not there and tells a
	// screen-reader user that read/move/delete will reach more than one mail.
	await openApp(page, `/mail/${accountId}/${encodeURIComponent(folderName)}`);

	await expect(
		page.getByRole('button', { name: 'Akce pro zprávu Projektové podklady', exact: true })
	).toBeVisible();
	await expect(page.getByRole('button', { name: /^Akce pro konverzaci/ })).toHaveCount(0);

	// The ARCHIVE row really is a 4-message thread, so there it stays a conversation.
	await openApp(page, `/mail/${accountId}/ARCHIVE`);
	await expect(
		page.getByRole('button', { name: 'Akce pro konverzaci Re: Plán vydání', exact: true })
	).toBeVisible();
});

test.describe('Fokus po řádkové akci v seskupeném režimu', () => {
	test('smazání konverzace z menu posadí fokus na sousední řádek, ne na body', async ({ page }) => {
		// The whole point of the column is keyboard reach; a delete that drops the
		// reading cursor on <body> takes it away again. Same contract the flat list
		// keeps via listFocusRestore.
		await openApp(page, `/mail/${accountId}/${encodeURIComponent(folderName)}`);

		const grid = conversationGrid(page);
		const rows = rowsOf(grid);
		const firstId = await rows.first().getAttribute('data-stable-id');
		const secondId = await rows.nth(1).getAttribute('data-stable-id');
		if (!firstId || !secondId) throw new Error('Fixture musí mít aspoň dva řádky.');

		await grid
			.locator(`[role="row"][data-stable-id="${firstId}"]`)
			.getByRole('button', { name: /^Akce pro/ })
			.click();
		await page.getByRole('menu').getByRole('menuitem', { name: 'Smazat' }).click();

		await expect(grid.locator(`[role="row"][data-stable-id="${firstId}"]`)).toHaveCount(0);

		// Focus lands on the neighbouring row, on its subject cell — the reading
		// anchor, not the actions column of some other message.
		const focused = page.locator('[data-cell-target]:focus');
		await expect(focused).toHaveCount(1);
		await expect(focused).toHaveAttribute('data-col', '3');
		await expect(
			grid.locator(`[role="row"][data-stable-id="${secondId}"] [data-cell-target]:focus`)
		).toHaveCount(1);
	});

	test('hvězdička z menu členského řádku nechá fokus na tom řádku', async ({ page }) => {
		// The member rows unmount for a moment on every reload (the member cache is
		// cleared before the expanded threads refetch), so even a non-removing
		// action costs the focused trigger.
		await openApp(page, `/mail/${accountId}/ARCHIVE`);

		const parent = archiveRow(page, 'arch-03');
		await expect(parent).toBeVisible();
		await parent.locator('[data-expand-toggle]').click();

		const member = archiveMember(page, 'arch-01');
		await expect(member).toBeVisible();
		await member.getByRole('button', { name: /^Akce pro zprávu/ }).click();
		await page.getByRole('menu').getByRole('menuitem', { name: 'Označit hvězdičkou' }).click();

		// The row survives, so focus comes back to it — and stays in the actions
		// column the user was in, because it still names the same message.
		await expect(archiveMember(page, 'arch-01').locator('[data-cell-target]:focus')).toHaveCount(1);
		await expect(page.locator('[data-cell-target]:focus')).toHaveAttribute('data-col', '6');
	});

	test('Ctrl+U na členském řádku nechá fokus na tom řádku, i když jsou pod vláknem další řádky', async ({
		page
	}) => {
		// #1107. The reload after the action refetches the expanded thread's
		// members, so for a moment the member row is not there. In ARCHIVE, where
		// the star test above runs, the thread is all the folder lists, so the
		// restore had no other row to take and waited for the members. In TRASH
		// the default trash rows sit below the thread, and the restore took the
		// first of them instead; the next key then acted on that other message.
		// MSW answering at once still leaves that gap, so no delayed fetch is
		// needed to open it.
		await setMockFlags(page, { trashThreadMember: true });
		const writes = recordSeenWrites(page);
		await openApp(page, `/mail/${accountId}/TRASH`);

		const grid = conversationGrid(page);
		const parent = grid.locator(
			'[role="row"][data-row-kind="conversation"][data-stable-id="trash-plan-02"]'
		);
		await expect(parent).toBeVisible();
		await parent.locator('[data-expand-toggle]').click();
		const member = grid.locator(
			'[role="row"][data-row-kind="member"][data-stable-id="trash-plan-01"]'
		);
		await expect(member).toBeVisible();
		await member.press('Control+u');

		await expect(
			page.getByRole('status').filter({ hasText: 'Označena 1 zpráva jako nepřečtená.' })
		).toBeVisible();
		await expect(member.locator('[data-cell-target]:focus')).toHaveCount(1);

		// The next key reaches the same message, not the row after the thread.
		await page.keyboard.press('Control+q');
		await expect(
			page.getByRole('status').filter({ hasText: 'Označena 1 zpráva jako přečtená.' })
		).toBeVisible();
		expect(writes).toEqual(['trash-plan-01=false', 'trash-plan-01=true']);
	});
});

/*
 * #1104. Every row action reloads the list, and an expanded thread refetches
 * its members after it. Focus has to stay in the grid and on its row all
 * along: a screen reader told that it left reads the document, the main
 * region and the grid again before the row, and one told of a detour reads
 * the row it passed. Sampled once a frame, because a focused element that
 * unmounts sends no event at all.
 */
test.describe('Fokus během znovunačtení seznamu konverzací', () => {
	const grid = '[role="treegrid"]';
	// The reading anchors: a conversation's subject, a member's sender.
	const subjectCell = '[data-cell-target][data-col="3"]';
	const senderCell = '[data-cell-target][data-col="4"]';

	/** Focuses `cell` the way the arrow keys leave it, and starts watching from there. */
	async function startOn(page: Page, cell: Locator): Promise<void> {
		await cell.focus();
		await waitForFocus(cell);
		await watchFocusWithin(page, grid);
	}

	test('Ctrl+U na řádku konverzace nechá fokus v jeho buňce', async ({ page }) => {
		await sampleFocusEveryFrame(page);
		await openApp(page, `/mail/${accountId}/ARCHIVE`);

		const cell = archiveRow(page, 'arch-03').locator(subjectCell);
		await startOn(page, cell);
		await page.keyboard.press('Control+u');

		await expect(
			page.getByRole('status').filter({ hasText: 'Označeny 3 zprávy jako nepřečtené.' })
		).toBeVisible();
		await expect(cell).toBeFocused();
		expect(await framesFocusWasOutside(page)).toEqual([]);
		expect(await rowsFocusEntered(page)).toEqual(['conversation arch-03']);
	});

	test('Ctrl+U na zprávě rozbaleného vlákna nechá fokus v její buňce', async ({ page }) => {
		await sampleFocusEveryFrame(page);
		await openApp(page, `/mail/${accountId}/ARCHIVE`);

		await archiveRow(page, 'arch-03').locator('[data-expand-toggle]').click();
		const member = archiveMember(page, 'arch-02');
		const cell = member.locator(senderCell);
		await startOn(page, cell);
		await page.keyboard.press('Control+u');

		await expect(
			page.getByRole('status').filter({ hasText: 'Označena 1 zpráva jako nepřečtená.' })
		).toBeVisible();
		await expect(member.getByText('Nepřečtená.', { exact: true })).toBeAttached();
		await expect(cell).toBeFocused();
		expect(await framesFocusWasOutside(page)).toEqual([]);
		expect(await rowsFocusEntered(page)).toEqual(['member arch-02']);
	});

	test('Delete na řádku konverzace předá fokus rovnou sousedovi', async ({ page }) => {
		await sampleFocusEveryFrame(page);
		await openApp(page, `/mail/${accountId}/${encodeURIComponent(folderName)}`);

		const rows = rowsOf(conversationGrid(page));
		const firstId = await rows.nth(0).getAttribute('data-stable-id');
		const secondId = await rows.nth(1).getAttribute('data-stable-id');
		if (!firstId || !secondId) throw new Error('Fixture musí mít aspoň dva řádky.');
		await startOn(page, rows.nth(0).locator(subjectCell));
		await page.keyboard.press('Delete');

		await expect(anyArchiveRow(page, firstId)).toHaveCount(0);
		await expect(archiveRow(page, secondId).locator(subjectCell)).toBeFocused();
		expect(await framesFocusWasOutside(page)).toEqual([]);
		expect(await rowsFocusEntered(page)).toEqual([
			`conversation ${firstId}`,
			`conversation ${secondId}`
		]);
	});

	test('Delete na zprávě rozbaleného vlákna předá fokus rovnou jiné zprávě vlákna', async ({
		page
	}) => {
		await sampleFocusEveryFrame(page);
		await openApp(page, `/mail/${accountId}/ARCHIVE`);

		// The middle member: the mock names a thread after its first message, so
		// deleting arch-01 would hand the thread a new id and collapse it.
		await archiveRow(page, 'arch-03').locator('[data-expand-toggle]').click();
		await startOn(page, archiveMember(page, 'arch-02').locator(senderCell));
		await page.keyboard.press('Delete');

		// Focus goes on to the next message of the thread. The member row goes
		// only once the thread's refetch lands, after the action itself has
		// settled.
		await expect(anyArchiveRow(page, 'arch-02')).toHaveCount(0);
		await expect(archiveMember(page, 'arch-03').locator(senderCell)).toBeFocused();
		expect(await framesFocusWasOutside(page)).toEqual([]);
		expect(await rowsFocusEntered(page)).toEqual(['member arch-02', 'member arch-03']);
	});

	test('druhé Delete, než se vlákno znovu načte, nesmaže smazanou zprávu znovu', async ({
		page
	}) => {
		// Until the thread is fetched again it shows its messages from before the
		// first Delete, the deleted one included and focused. The second key used
		// to send the same delete again and report that it failed.
		const deleted = recordDeletedMessages(page);
		await sampleFocusEveryFrame(page);
		await openApp(page, `/mail/${accountId}/ARCHIVE`);

		await archiveRow(page, 'arch-03').locator('[data-expand-toggle]').click();
		const cell = archiveMember(page, 'arch-02').locator(senderCell);
		await startOn(page, cell);
		const refetch = await holdNextFetch(page, '/threads/');
		await page.keyboard.press('Delete');
		await refetch.started();
		await expect(cell).toBeFocused();
		await page.keyboard.press('Delete');
		await refetch.release();

		await expect(anyArchiveRow(page, 'arch-02')).toHaveCount(0);
		await expect(archiveMember(page, 'arch-03').locator(senderCell)).toBeFocused();
		expect(deleted).toEqual(['arch-02']);
		await expect(page.getByText('nepodařilo smazat')).toHaveCount(0);
		expect(await framesFocusWasOutside(page)).toEqual([]);
	});
});

/*
 * Delete on a message of an expanded thread takes that one message, and the
 * rest of the thread stays. Focus went past all of it to the row below the
 * thread, by the rule meant for a conversation row, whose delete takes its
 * members along (heard with NVDA on 2026-12-12, in the listen of #1104). It
 * goes on in the thread, as in Outlook and in the flat list.
 */
/*
 * Arrow Up and Arrow Down keep the column, and in an expanded thread that read
 * too little (#1106). A member's subject cell and the expanded conversation
 * row's sender and date cells say nothing by design, and NVDA read just the row
 * number there. A cell that only states a property of the message (status,
 * sender, date) said nothing about the kind of row either: leaving a thread in
 * the sender column, where expanding puts the cursor, read the next
 * conversation's sender, and nothing told that the thread was behind. A thread
 * from one sender also read the same name on every row. Both heard with NVDA,
 * in the listens of #1111 and #1106.
 */
test.describe('Čtení rozbaleného vlákna šipkami (#1106)', () => {
	const cellText = (cell: Locator) =>
		cell.evaluate((element) =>
			(element.getAttribute('aria-label') ?? element.textContent ?? '').replace(/\s+/g, ' ').trim()
		);
	const cell = (row: Locator, col: number) => row.locator(`[data-cell-target][data-col="${col}"]`);
	const selectCol = 0;
	const subjectCol = 3;
	const senderCol = 4;
	// In the Inbox the seeded reply makes "Re: Plán vydání" a thread of four
	// between msg-17 and msg-18. arch-01 and arch-03 are both from Petr Marek.
	const members = ['arch-01', 'arch-02', 'inbox-plan-01', 'arch-03'];

	async function openThread(page: Page) {
		await setMockFlags(page, { inboxThreadMember: true });
		await openApp(page, `/mail/${accountId}/INBOX`);
		const grid = conversationGrid(page);
		return {
			grid,
			parent: grid.locator(
				'[role="row"][data-row-kind="conversation"][data-stable-id="inbox-plan-01"]'
			),
			next: grid.locator('[role="row"][data-row-kind="conversation"][data-stable-id="msg-18"]'),
			member: (stableId: string) =>
				grid.locator(`[role="row"][data-row-kind="member"][data-stable-id="${stableId}"]`)
		};
	}

	test('šipky vlákno přečtou po zprávách, které se liší, a z vlákna vyjdou na předmět', async ({
		page
	}) => {
		const { grid, parent, next, member } = await openThread(page);

		// The toggle steps into the thread, onto the first member's sender cell.
		await parent.locator('[data-expand-toggle]').click();
		await expect(grid.locator('[role="row"][data-row-kind="member"]')).toHaveCount(4);
		await expect(cell(member('arch-01'), senderCol)).toBeFocused();

		const heard = [await cellText(cell(member('arch-01'), senderCol))];
		for (const stableId of members.slice(1)) {
			await page.keyboard.press('ArrowDown');
			const anchor = cell(member(stableId), senderCol);
			await expect(anchor).toBeFocused();
			heard.push(await cellText(anchor));
		}
		expect(heard.every((text) => text.length > 0)).toBe(true);
		expect(new Set(heard).size).toBe(members.length);

		// Out of the thread from the sender column: the next conversation is read
		// by its subject, which says the thread is behind.
		await page.keyboard.press('ArrowDown');
		await expect(cell(next, subjectCol)).toBeFocused();

		// And back up, through the members to the conversation's subject.
		for (const stableId of [...members].reverse()) {
			await page.keyboard.press('ArrowUp');
			await expect(cell(member(stableId), senderCol)).toBeFocused();
		}
		await page.keyboard.press('ArrowUp');
		await expect(cell(parent, subjectCol)).toBeFocused();
	});

	test('sloupec výběru zůstane i přes hranici vlákna', async ({ page }) => {
		// A cell that names its row keeps the column: a checkbox reads "Vybrat
		// konverzaci …" or "Vybrat zprávu od …", and ticking messages one under
		// another must not be thrown to another column.
		const { grid, parent, next, member } = await openThread(page);
		await parent.locator('[data-expand-toggle]').click();
		await expect(grid.locator('[role="row"][data-row-kind="member"]')).toHaveCount(4);

		const parentBox = cell(parent, selectCol);
		await parentBox.focus();
		await waitForFocus(parentBox);
		for (const stableId of members) {
			await page.keyboard.press('ArrowDown');
			await expect(cell(member(stableId), selectCol)).toBeFocused();
		}
		await page.keyboard.press('ArrowDown');
		await expect(cell(next, selectCol)).toBeFocused();
	});
});

test.describe('Fokus po smazání zprávy rozbaleného vlákna', () => {
	const memberRow = (page: Page, stableId: string) =>
		conversationGrid(page).locator(
			`[role="row"][data-row-kind="member"][data-stable-id="${stableId}"]`
		);
	const subjectCell = '[data-cell-target][data-col="3"]';
	const senderCell = '[data-cell-target][data-col="4"]';

	test('Delete na zprávě vlákna předá fokus další zprávě téhož vlákna', async ({ page }) => {
		// In the Inbox the seeded reply makes "Re: Plán vydání" a thread of four
		// (arch-01, arch-02, inbox-plan-01, arch-03), between msg-17 and msg-18.
		// arch-02 is neither the root the mock names the thread after nor the
		// Inbox's own copy, whose delete would take the thread out of the folder.
		await setMockFlags(page, { inboxThreadMember: true });
		await openApp(page, `/mail/${accountId}/INBOX`);

		const grid = conversationGrid(page);
		await grid
			.locator('[role="row"][data-row-kind="conversation"][data-stable-id="inbox-plan-01"]')
			.locator('[data-expand-toggle]')
			.click();
		const cell = memberRow(page, 'arch-02').locator(senderCell);
		await cell.focus();
		await waitForFocus(cell);
		await page.keyboard.press('Delete');

		await expect(grid.locator('[role="row"][data-stable-id="arch-02"]')).toHaveCount(0);
		await expect(memberRow(page, 'inbox-plan-01').locator(senderCell)).toBeFocused();
	});

	test('Delete na předposlední zprávě vlákna předá fokus zbylé zprávě, ne řádku pod vláknem', async ({
		page
	}) => {
		// A thread of two in the trash: deleting one leaves a single message, and
		// the thread's member rows go with its expansion. Focus belongs on the row
		// that message now has, not on the next conversation in the trash.
		await setMockFlags(page, { trashThreadMember: true });
		await openApp(page, `/mail/${accountId}/TRASH`);

		const grid = conversationGrid(page);
		await grid
			.locator('[role="row"][data-row-kind="conversation"][data-stable-id="trash-plan-02"]')
			.locator('[data-expand-toggle]')
			.click();
		const cell = memberRow(page, 'trash-plan-02').locator(senderCell);
		await cell.focus();
		await waitForFocus(cell);
		await page.keyboard.press('Delete');
		const dialog = page.getByRole('dialog', { name: 'Trvalé smazání' });
		await dialog.getByRole('button', { name: 'Smazat trvale' }).click();

		await expect(grid.locator('[role="row"][data-stable-id="trash-plan-02"]')).toHaveCount(0);
		await expect(
			grid
				.locator('[role="row"][data-row-kind="conversation"][data-stable-id="trash-plan-01"]')
				.locator(subjectCell)
		).toBeFocused();
	});
});

/*
 * The grouped view lists from the conversations store, and the flat `messages`
 * store is never loaded while it is on screen — but every action on the OPEN
 * message (the toolbar, its shortcut, the palette) goes through the flat
 * pipeline in `mail/mailbox.ts`. Anything that pipeline read out of the flat
 * store therefore came back empty here, and no e2e covered the combination.
 */
test.describe('Otevřená zpráva v seskupeném režimu', () => {
	async function openGroupedMessage(page: Page, folder: string, stableId: string): Promise<void> {
		await openApp(page, `/mail/${accountId}/${folder}`);
		await conversationGrid(page)
			.locator(`[role="row"][data-stable-id="${stableId}"] [data-cell-target][data-col="3"]`)
			.click();
		await page.waitForURL(`**/mail/${accountId}/${folder}/${stableId}`);
		await expect(page.getByRole('toolbar', { name: 'Akce se zprávami' })).toBeVisible();
		/*
		 * Opening a message parks focus in the body frame a frame later, and a key
		 * sent inside that gap can be lost: pressing on an element focuses it first,
		 * so the app takes focus back between the two halves of the press and CI
		 * dropped one Delete there while the same test passed locally. Wait for the
		 * app's own move to land, then send the key from the keyboard — the frame
		 * forwards it to the global handler (mail/mailFrame.ts), which is how a
		 * reader's keystroke arrives here too.
		 */
		const frame = bodyFrame(page);
		await expect(frame).toBeVisible();
		await waitForFocus(frame);
	}

	const openArchiveMessage = (page: Page) => openGroupedMessage(page, 'ARCHIVE', 'arch-03');

	test('smazání klávesou Delete ohlásí předmět smazané zprávy', async ({ page }) => {
		await openArchiveMessage(page);

		await page.keyboard.press('Delete');

		await expect(
			page.getByRole('status').filter({ hasText: 'Zpráva smazána: Re: Plán vydání' })
		).toBeVisible();
	});

	test('smazání se vrátí do složky, ve které zpráva byla', async ({ page }) => {
		await openArchiveMessage(page);

		await page.keyboard.press('Delete');

		// Not the inbox: closing goes back to the folder the grouped view is
		// listing, which is the only store that knows it here.
		await page.waitForURL(`**/mail/${accountId}/ARCHIVE`);
		await expect(conversationGrid(page)).toBeVisible();
	});

	test('smazání přepíše seznam, i když vlákno zůstává', async ({ page }) => {
		/*
		 * The thread keeps two of its three ARCHIVE messages, so its row stays and
		 * is re-represented by the next newest, with the badge down to two. The
		 * grouped store has no local patch that could work that out - which is why
		 * the row used to sit there unchanged until the next sync.
		 */
		await openArchiveMessage(page);

		await page.keyboard.press('Delete');

		await page.waitForURL(`**/mail/${accountId}/ARCHIVE`);
		const row = archiveRow(page, 'arch-02');
		await expect(row).toBeVisible();
		await expect(row.getByText('konverzace, 2 zprávy')).toBeAttached();
		await expect(anyArchiveRow(page, 'arch-03')).toHaveCount(0);
		// And the reading cursor is on the thread that was being read, not on
		// <body> where a closed detail otherwise drops it.
		await expect(row.locator('[data-cell-target]:focus')).toHaveCount(1);
	});

	test('smazání nepřečtené zprávy sníží odznak složky', async ({ page }) => {
		/*
		 * The badge is adjusted optimistically from the list the mutation came
		 * from, and the grouped one answered for no list at all, so the count sat
		 * there until a sync corrected it.
		 *
		 * Marked unread first, deliberately: opening a message marks it read, so
		 * without that step there is nothing left for the delete to subtract - in
		 * either view. The badge follows both, down by one and back up, which is
		 * why it reads three here.
		 */
		const inbox = page.getByRole('link', { name: /^Doručené/ });
		await openGroupedMessage(page, 'INBOX', 'msg-01');
		await page.getByRole('button', { name: 'Označit jako nepřečtené', exact: true }).click();
		/*
		 * Waited for by the button flipping its label, not by the badge, which
		 * reads three before the open as well and so says nothing about the toggle
		 * having landed. The delete that follows reads the same state this label
		 * is drawn from, and on CI it went first: the message was still marked
		 * read and there was nothing to subtract.
		 */
		await expect(
			page.getByRole('button', { name: 'Označit jako přečtené', exact: true })
		).toBeVisible();
		await expect(inbox).toHaveAccessibleName('Doručené 3 nepřečtené');

		await page.keyboard.press('Delete');

		await page.waitForURL(`**/mail/${accountId}/INBOX`);
		// The badge first: it is what this test is about, and asserting the row
		// before it would make the test fail on the refetch above instead.
		await expect(inbox).toHaveAccessibleName('Doručené 2 nepřečtené');
		await expect(page.locator('[role="row"][data-stable-id="msg-01"]')).toHaveCount(0);
	});

	test('Esc se vrátí do složky, ve které zpráva byla', async ({ page }) => {
		await openArchiveMessage(page);

		await page.keyboard.press('Escape');

		await page.waitForURL(`**/mail/${accountId}/ARCHIVE`);
		await expect(archiveRow(page, 'arch-03')).toBeVisible();
	});

	/*
	 * Delete on a row, with a message open in the reading pane and focus on
	 * another row. The row used to leave the key alone, so it fell through to
	 * the open-message handler and deleted the open message instead (#1093). It
	 * now takes what the row menu's delete takes, through the same path. The
	 * pane is on the right so the list stays beside the open message; with the
	 * default, off, the message takes the list's place.
	 */
	test('Delete na řádku konverzace v koši smaže celé vlákno po potvrzení, ne otevřenou zprávu', async ({
		page
	}) => {
		await setPrefs(page, { readingPane: 'right' });
		await setMockFlags(page, { trashThreadMember: true });
		const deleted = recordDeletedMessages(page);
		await openGroupedMessage(page, 'TRASH', 'trash-01');

		const thread = conversationGrid(page).locator(
			'[role="row"][data-row-kind="conversation"][data-stable-id="trash-plan-02"]'
		);
		await thread.press('Delete');

		// The trash asks first, counting both trashed members, as the row menu does.
		const dialog = page.getByRole('dialog', { name: 'Trvalé smazání' });
		await expect(dialog.getByText('Trvale smazat 2 zprávy z koše?')).toBeVisible();
		await dialog.getByRole('button', { name: 'Smazat trvale' }).click();

		await expect(thread).toHaveCount(0);
		await expect(
			page.getByRole('status').filter({ hasText: 'Smazány 2 zprávy z konverzace: Re: Plán vydání' })
		).toBeVisible();
		expect([...deleted].sort()).toEqual(['trash-plan-01', 'trash-plan-02']);
		// The open message stays open, and the reading cursor lands on the row
		// after the deleted one, as it does after the row menu's delete.
		expect(new URL(page.url()).pathname).toBe(`/mail/${accountId}/TRASH/trash-01`);
		await expect(
			conversationGrid(page).locator(
				'[role="row"][data-stable-id="trash-01"] [data-cell-target][data-col="3"]:focus'
			)
		).toHaveCount(1);
	});

	test('Delete na členském řádku smaže jen tu zprávu, ne otevřenou', async ({ page }) => {
		await setPrefs(page, { readingPane: 'right' });
		const deleted = recordDeletedMessages(page);
		await openArchiveMessage(page);

		// The toggle hands the reading cursor to the oldest member, on its sender
		// cell; the key goes out only once it is there.
		await archiveRow(page, 'arch-03').locator('[data-expand-toggle]').click();
		const member = archiveMember(page, 'arch-01');
		await waitForFocus(member.locator('[data-cell-target][data-col="4"]'));
		await page.keyboard.press('Delete');

		// The request first: deleting the open arch-03 instead reloads the thread
		// and takes arch-01's row away too, so the row alone proves nothing.
		await expect.poll(() => deleted).toEqual(['arch-01']);
		await expect(member).toHaveCount(0);
		await expect(
			page.getByRole('status').filter({ hasText: 'Zpráva smazána: Plán vydání' })
		).toBeVisible();
		expect(deleted).toEqual(['arch-01']);
		expect(new URL(page.url()).pathname).toBe(`/mail/${accountId}/ARCHIVE/arch-03`);
		await expect(conversationGrid(page).locator('[data-cell-target]:focus')).toHaveCount(1);
	});
});

test.describe('Delete v seskupeném režimu', () => {
	test('Delete na členu z jiné složky smaže jen ten člen', async ({ page }) => {
		/*
		 * A member from another folder has no row menu, but Backspace and Ctrl+Q /
		 * Ctrl+U act on it, and so does Delete: the one message, never the rest of
		 * the thread in the folder in view.
		 */
		await setMockFlags(page, { inboxThreadMember: true });
		const deleted = recordDeletedMessages(page);
		await openApp(page, `/mail/${accountId}/ARCHIVE`);

		await archiveRow(page, 'arch-03').locator('[data-expand-toggle]').click();
		// Settled on the oldest member first, where the toggle sends the cursor,
		// so that move cannot land between the focus and the key below.
		await waitForFocus(archiveMember(page, 'arch-01').locator('[data-cell-target][data-col="4"]'));
		const inboxMember = archiveMember(page, 'inbox-plan-01');
		await inboxMember.press('Delete');

		await expect(inboxMember).toHaveCount(0);
		expect(deleted).toEqual(['inbox-plan-01']);
		await expect(archiveRow(page, 'arch-03')).toBeVisible();
	});
});

test.describe('Backspace v seskupeném režimu', () => {
	test('Backspace na řádku konverzace ji přesune do archivu, jen členy v aktuální složce', async ({
		page
	}) => {
		const moves: { stableId: string; body: unknown }[] = [];
		page.on('request', (r) => {
			const match = /\/api\/v1\/messages\/([^/]+)\/move$/.exec(r.url());
			if (r.method() === 'POST' && match) {
				moves.push({ stableId: match[1], body: r.postDataJSON() });
			}
		});
		// The inbox copy belongs to the ARCHIVE "Plán vydání" thread: only it may
		// move, not its archived siblings the conversation also holds.
		await setMockFlags(page, { inboxThreadMember: true });
		await openApp(page, `/mail/${accountId}/INBOX`);

		const row = conversationGrid(page).locator('[role="row"][data-stable-id="inbox-plan-01"]');
		await expect(row).toBeVisible();
		await row.press('Backspace');

		await expect(row).toHaveCount(0);
		expect(moves).toEqual([{ stableId: 'inbox-plan-01', body: { folderRef: 'ARCHIVE' } }]);
	});

	test('Backspace na konverzaci v archivu nic nepřesune a řekne proč', async ({ page }) => {
		const moves: string[] = [];
		page.on('request', (r) => {
			if (r.method() === 'POST' && /\/move$/.test(r.url())) moves.push(r.url());
		});
		await openApp(page, `/mail/${accountId}/ARCHIVE`);

		const parent = archiveRow(page, 'arch-03');
		await expect(parent).toBeVisible();
		await parent.press('Backspace');

		await expect(
			page.getByRole('status').filter({ hasText: 'Zpráva už je ve složce Archiv.' })
		).toBeVisible();
		await expect(parent).toBeVisible();
		expect(moves).toEqual([]);
	});
});

/*
 * With the reading pane showing, the selection follows the reading cursor, and
 * opening a message marks it read. The flat list patches its row in place; the
 * conversation row kept saying "3 nepřečtené" until the next sync event, so a
 * thread read through member by member still announced itself unread (heard
 * with NVDA on 2026-12-09, #1108).
 */
test.describe('Otevření zprávy v seskupeném režimu (#1108)', () => {
	test('otevřená zpráva vlákna sníží počet nepřečtených na řádku konverzace i na svém řádku', async ({
		page
	}) => {
		await setPrefs(page, { readingPane: 'right' });
		const writes = recordSeenWrites(page);
		await openApp(page, `/mail/${accountId}/ARCHIVE`);

		// The archive thread starts read; Ctrl+U makes all three members unread.
		const parent = archiveRow(page, 'arch-03');
		const parentSubject = parent.locator('[data-cell-target][data-col="3"]');
		await expect(parent).toBeVisible();
		await parent.press('Control+u');
		await expect(
			page.getByRole('status').filter({ hasText: 'Označeny 3 zprávy jako nepřečtené.' })
		).toBeVisible();
		await expect(parentSubject).toContainText('konverzace, 3 zprávy, 3 nepřečtené.');

		// The toggle puts the reading cursor on the oldest member and opens nothing.
		await parent.locator('[data-expand-toggle]').click();
		const sender = (stableId: string) =>
			archiveMember(page, stableId).locator('[data-cell-target][data-col="4"]');
		await waitForFocus(sender('arch-01'));
		await expect(sender('arch-02')).toContainText('Nepřečtená.');

		// Arrow Down opens arch-02 in the pane, which marks it read.
		await page.keyboard.press('ArrowDown');
		await expect.poll(() => writes).toContain('arch-02=true');
		await expect(parentSubject).toContainText('konverzace, 3 zprávy, 2 nepřečtené.');
		await expect(sender('arch-02')).not.toContainText('Nepřečtená.');
		await expect(sender('arch-02')).toBeFocused();

		// And Arrow Up opens arch-01.
		await page.keyboard.press('ArrowUp');
		await expect.poll(() => writes).toContain('arch-01=true');
		await expect(parentSubject).toContainText('konverzace, 3 zprávy, 1 nepřečtená.');
		await expect(sender('arch-01')).not.toContainText('Nepřečtená.');
		await expect(sender('arch-01')).toBeFocused();
	});
});

/*
 * The messages under a conversation are fetched after its row. Until then the row
 * of the message just opened says unread, and an action on it took the message
 * off the folder's count a second time.
 */
for (const key of ['Control+q', 'Delete']) {
	test(`${key} na řádku zprávy, kterou otevření právě označilo, neodečte počet složky podruhé`, async ({
		page
	}) => {
		await setPrefs(page, { readingPane: 'right' });
		await openApp(page, `/mail/${accountId}/ARCHIVE`);
		const parent = archiveRow(page, 'arch-03');
		await parent.press('Control+u');
		const heading = page.getByRole('heading', { level: 1 });
		await expect(heading).toContainText('3 nepřečtené');
		await parent.locator('[data-expand-toggle]').click();
		const sender = (stableId: string) =>
			archiveMember(page, stableId).locator('[data-cell-target][data-col="4"]');
		await waitForFocus(sender('arch-01'));
		await expect(sender('arch-02')).toContainText('Nepřečtená.');

		const members = await holdNextFetch(page, '/threads/');
		await page.keyboard.press('ArrowDown');
		await members.started();
		await expect(heading).toContainText('2 nepřečtené');
		await expect(sender('arch-02')).toContainText('Nepřečtená.');
		await waitForFocus(sender('arch-02'));
		await page.keyboard.press(key);
		await expect(
			page.getByRole('status').filter({ hasText: /Označena|Zpráva smazána/ })
		).toBeVisible();

		await expect(heading).toContainText('2 nepřečtené');
		await members.release();
		await expect(sender('arch-03')).toContainText('Nepřečtená.');
		await expect(heading).toContainText('2 nepřečtené');
	});
}

test.describe('Ctrl+Q a Ctrl+U v seskupeném režimu', () => {
	test('Ctrl+U na řádku konverzace označí její členy v aktuální složce jako nepřečtené', async ({
		page
	}) => {
		// The set the row menu's read toggle takes, and the bulk bar: every member
		// in this folder, not the inbox copy the thread also holds.
		await setMockFlags(page, { inboxThreadMember: true });
		const writes = recordSeenWrites(page);
		await openApp(page, `/mail/${accountId}/ARCHIVE`);

		const parent = archiveRow(page, 'arch-03');
		await expect(parent).toBeVisible();
		await parent.press('Control+u');

		await expect(
			page.getByRole('status').filter({ hasText: 'Označeny 3 zprávy jako nepřečtené.' })
		).toBeVisible();
		expect([...writes].sort()).toEqual(['arch-01=false', 'arch-02=false', 'arch-03=false']);
		// Marked in place: the key opened nothing, and focus stayed on the row.
		expect(new URL(page.url()).pathname).toBe(`/mail/${accountId}/ARCHIVE`);
		await expect(
			conversationGrid(page).locator(
				'[role="row"][data-row-kind="conversation"][data-stable-id="arch-03"]:focus-within'
			)
		).toHaveCount(1);
	});

	test('Ctrl+U na členském řádku označí jen tu zprávu', async ({ page }) => {
		const writes = recordSeenWrites(page);
		await openApp(page, `/mail/${accountId}/ARCHIVE`);

		const parent = archiveRow(page, 'arch-03');
		await expect(parent).toBeVisible();
		await parent.locator('[data-expand-toggle]').click();
		const member = archiveMember(page, 'arch-01');
		await expect(member).toBeVisible();
		await member.press('Control+u');

		await expect(
			page.getByRole('status').filter({ hasText: 'Označena 1 zpráva jako nepřečtená.' })
		).toBeVisible();
		expect(writes).toEqual(['arch-01=false']);
	});
});

/*
 * The app keeps the detail of every message it opens, and opening a message
 * decides from that detail whether to mark it read. A message another client
 * marked unread after it had been opened read here was answered from the kept
 * copy, which still said read, so opening it again left it unread on the server
 * and in the list (#1114).
 */
test.describe('Zpráva označená jinde jako nepřečtená (#1114)', () => {
	test('znovu otevřená zpráva, kterou jiný klient označil jako nepřečtenou, se označí jako přečtená', async ({
		page
	}) => {
		await setPrefs(page, { readingPane: 'right' });
		const writes = recordSeenWrites(page);
		await openApp(page, `/mail/${accountId}/${folderName}`);

		const row = (stableId: string) =>
			conversationGrid(page).locator(
				`[role="row"][data-row-kind="conversation"][data-stable-id="${stableId}"]`
			);
		async function open(stableId: string, subject: string): Promise<void> {
			await row(stableId).locator('[data-cell-target][data-col="3"]').click();
			await page.waitForURL(`**/mail/${accountId}/${folderName}/${stableId}`);
			await expect(page.getByRole('heading', { name: subject })).toBeVisible();
		}

		// msg-05 starts read, so opening it writes nothing; its detail is kept.
		await open('msg-05', 'Testovací zpráva 5');
		await open('msg-06', 'Testovací zpráva 6');

		// Another client marks it unread, through the backend as a sync would.
		const status = await page.evaluate(async () => {
			const response = await fetch('/api/v1/messages/msg-05/flags?type=seen&value=false', {
				method: 'PATCH',
				headers: { 'X-API-KEY': 'e2e-test-key' }
			});
			return response.status;
		});
		expect(status).toBe(204);

		// The list learns of it when it is loaded again.
		await page.getByRole('link', { name: 'Archiv' }).click();
		await page.waitForURL(`**/mail/${accountId}/ARCHIVE`);
		await page.getByRole('link', { name: /^Doručené/ }).click();
		await page.waitForURL(`**/mail/${accountId}/${folderName}`);
		await expect(row('msg-05')).toContainText('Nepřečtená.');

		await open('msg-05', 'Testovací zpráva 5');
		await expect.poll(() => writes).toContain('msg-05=true');
		await expect(row('msg-05')).not.toContainText('Nepřečtená.');
	});
});

/*
 * Ctrl+Q and Ctrl+U on a conversation row went through the grouped view's own
 * pipeline, which reloaded the list and left the open message alone: with the
 * reading pane on, the toolbar went on offering "mark as unread" on a message
 * the row had just marked unread (heard on 2026-12-13, #1118).
 */
test.describe('Otevřená zpráva po akci na řádku konverzace (#1118)', () => {
	test('Ctrl+U a Ctrl+Q na řádku otevřené zprávy přepnou i lištu', async ({ page }) => {
		await setPrefs(page, { readingPane: 'right' });
		const writes = recordSeenWrites(page);
		await openApp(page, `/mail/${accountId}/${folderName}`);
		const cell = conversationGrid(page).locator(
			'[role="row"][data-row-kind="conversation"][data-stable-id="msg-05"] [data-cell-target][data-col="3"]'
		);
		await cell.click();
		await page.waitForURL(`**/mail/${accountId}/${folderName}/msg-05`);
		const toolbar = page.getByRole('toolbar', { name: 'Akce se zprávami' });
		// Read when opened, so the open leaves it alone.
		await expect(toolbar.getByRole('button', { name: 'Označit jako nepřečtené' })).toBeVisible();

		await cell.press('Control+u');
		await expect.poll(() => writes).toEqual(['msg-05=false']);
		await expect(toolbar.getByRole('button', { name: 'Označit jako přečtené' })).toBeVisible();

		// The list drops a key until the reload after the action before has landed
		// and focus is back, a frame later. The toolbar switches before that.
		await expect(cell.locator('xpath=ancestor::*[@role="row"]')).toContainText('Nepřečtená.');
		await page.evaluate(
			() =>
				new Promise<void>((resolve) =>
					requestAnimationFrame(() => requestAnimationFrame(() => resolve()))
				)
		);
		await cell.press('Control+q');
		await expect.poll(() => writes).toEqual(['msg-05=false', 'msg-05=true']);
		await expect(toolbar.getByRole('button', { name: 'Označit jako nepřečtené' })).toBeVisible();
	});
});

/*
 * A row action on a conversation row loads the thread's members first, to know
 * what it acts on. The row read as busy while they loaded, and NVDA spoke
 * "busy, collapsed" on the focused row before the action's own announcement
 * (heard on 2026-12-09, #1105). Busy belongs to an expansion the user asked for,
 * whose rows are about to appear.
 */
test.describe('Zaneprázdněný řádek konverzace (#1105)', () => {
	test('Ctrl+Q na sbaleném řádku konverzace ho neoznačí jako zaneprázdněný', async ({ page }) => {
		const writes = recordSeenWrites(page);
		await openApp(page, `/mail/${accountId}/ARCHIVE`);
		const parent = archiveRow(page, 'arch-03');
		await expect(parent).toBeVisible();
		const thread = await holdNextFetch(page, '/threads/');

		await parent.press('Control+q');
		await thread.started();
		// The members are on their way and the row is not busy for them.
		await expect(parent).not.toHaveAttribute('aria-busy');
		await expect(parent.locator('[data-expand-toggle]')).toHaveAttribute(
			'aria-label',
			/^Rozbalit konverzaci/
		);

		await thread.release();
		await expect(
			page.getByRole('status').filter({ hasText: 'Označeny 3 zprávy jako přečtené.' })
		).toBeVisible();
		expect([...writes].sort()).toEqual(['arch-01=true', 'arch-02=true', 'arch-03=true']);
		await expect(parent).not.toHaveAttribute('aria-busy');
	});

	test('rozbalení je zaneprázdněné, dokud nedorazí zprávy vlákna', async ({ page }) => {
		await openApp(page, `/mail/${accountId}/ARCHIVE`);
		const parent = archiveRow(page, 'arch-03');
		const toggle = parent.locator('[data-expand-toggle]');
		await expect(parent).toBeVisible();
		const thread = await holdNextFetch(page, '/threads/');

		await toggle.click();
		await thread.started();
		await expect(parent).toHaveAttribute('aria-busy', 'true');
		await expect(toggle).toHaveAttribute('aria-label', 'Načítání konverzace…');

		await thread.release();
		await expect(archiveMember(page, 'arch-01')).toBeVisible();
		await expect(parent).not.toHaveAttribute('aria-busy');
	});
});

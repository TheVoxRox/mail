<script lang="ts">
	import { afterNavigate } from '$app/navigation';
	import { page } from '$app/state';
	import { tick, untrack } from 'svelte';
	import { Command as BitsCommand } from 'bits-ui';
	import Icon from '#lib/components/Icon.svelte';
	import { DialogDescription, DialogShell, DialogTitle } from '#lib/components/ui/dialog/index.js';
	import { commandsFor, type Command } from '#lib/stores/commands.js';
	import { landingClaimed, landingTarget } from '#lib/landingFocus.js';
	import {
		closePalette,
		closePaletteOnto,
		paletteCloseAutoFocus,
		paletteOpen
	} from '#lib/stores/palette.js';
	import { pushToast } from '#lib/stores/toasts.js';
	import { toErrorMessage } from '#lib/api/errors.js';
	import { _, appLocale, SUPPORTED_LOCALES } from '#lib/i18n/index.js';
	import {
		matchesAllTokens,
		normalizeText,
		sortByRelevance,
		tokenizeQuery,
		type VisibleCommand
	} from '#lib/commands/paletteRanking.js';
	import { translatedKeywords, type CommandGroup } from '#lib/commands/shared.js';
	import {
		focusRingActiveOption,
		focusRingScrollArea
	} from '#lib/components/ui/focus-ring/index.js';
	import { inputVariants } from '#lib/components/ui/input/index.js';
	import { menuItemVariants } from '#lib/components/ui/menu/index.js';
	import { cn } from '#lib/utils.js';

	type PositionedCommand = VisibleCommand & { position: number };

	type CommandGroupView = {
		groupKey: CommandGroup;
		groupLabel: string;
		entries: PositionedCommand[];
	};

	let query = $state('');
	let selectedCommandId = $state('');
	/*
	 * The option the user moved the selection to since the query last changed —
	 * with the arrow keys, Home/End or the pointer — or null. See the effect
	 * that keeps the selection.
	 */
	let chosenCommandId = $state<string | null>(null);
	let inputElement = $state<HTMLInputElement | null>(null);
	let listElement = $state<HTMLElement | null>(null);
	let executionError = $state('');

	function commandOptionId(command: Command): string {
		return `palette-option-${command.id.replace(/[^a-zA-Z0-9_-]/g, '-')}`;
	}

	const pathname = $derived(page.url.pathname);

	/*
	 * A command is found by its title in every interface language, not only the
	 * one on screen, and by the synonyms each language's message file gives it:
	 * a user types the word they think of, and a Czech user who thinks
	 * "settings" should not need a Czech word to get there. The other languages'
	 * titles match at word starts only (`otherTitlesText`), so a short query does
	 * not find commands through letters inside words the user cannot see.
	 */
	const visibleCommands = $derived.by<VisibleCommand[]>(() =>
		$commandsFor(pathname).map((command, baseIndex) => {
			const values = command.titleValues ? { values: command.titleValues } : undefined;
			const title = $_(command.titleKey, values);
			const otherTitles = SUPPORTED_LOCALES.filter((locale) => locale !== $appLocale).map(
				(locale) => $_(command.titleKey, { ...values, locale })
			);
			const groupLabel = $_(`palette.group_${command.groupKey}`);
			const keywords = [
				...translatedKeywords(command.titleKey, $appLocale),
				...(command.keywords ?? [])
			];
			const searchText = normalizeText([title, groupLabel, ...keywords].join(' '));
			const otherTitlesText = normalizeText(otherTitles.join(' '));
			return { command, title, groupLabel, searchText, otherTitlesText, baseIndex };
		})
	);

	const filteredCommands = $derived.by<VisibleCommand[]>(() => {
		const normalizedQuery = normalizeText(query.trim());
		if (!normalizedQuery) return sortByRelevance(visibleCommands, normalizedQuery, pathname);

		const tokens = tokenizeQuery(normalizedQuery);
		return sortByRelevance(
			visibleCommands.filter((entry) => matchesAllTokens(entry, tokens)),
			normalizedQuery,
			pathname
		);
	});

	const groupedCommands = $derived.by<CommandGroupView[]>(() => {
		const groups: CommandGroupView[] = [];

		filteredCommands.forEach((entry, index) => {
			const positioned = { ...entry, position: index + 1 };
			const lastGroup = groups[groups.length - 1];
			if (lastGroup?.groupKey === entry.command.groupKey) {
				lastGroup.entries.push(positioned);
			} else {
				groups.push({
					groupKey: entry.command.groupKey,
					groupLabel: entry.groupLabel,
					entries: [positioned]
				});
			}
		});

		return groups;
	});

	const selectedOptionId = $derived.by(() => {
		const entry = filteredCommands.find((candidate) => candidate.command.id === selectedCommandId);
		return entry ? commandOptionId(entry.command) : undefined;
	});

	/** The option the selection rests on among `results`; see the effect that keeps it. */
	function selectionIn(
		results: VisibleCommand[],
		chosenId: string | null
	): VisibleCommand | undefined {
		return results.find((entry) => entry.command.id === chosenId) ?? results[0];
	}

	/*
	 * A palette opens empty, and it is emptied as it opens, before the dialog
	 * renders, not as it closes (#1148). The result count is a live region
	 * inside the dialog: clearing the query on close rewrote it to the count for
	 * an empty query a moment before the dialog left the DOM, and a screen
	 * reader that noticed in time said "43 commands found" after the command's
	 * own announcement, with the palette gone. `.pre` is what keeps the opening
	 * quiet too: the dialog renders with the empty query's count, rather than
	 * with the last query's and a correction a frame later.
	 */
	$effect.pre(() => {
		if (!$paletteOpen) return;
		query = '';
		selectedCommandId = '';
		chosenCommandId = null;
		executionError = '';
	});

	/*
	 * The live region beside the search field: how many commands the results
	 * hold and, when they changed around the selected command, which command
	 * Enter runs (#1151). A screen reader says the selected option itself only
	 * when `aria-activedescendant` moves to another one. A query that narrowed
	 * the list around the selected command was heard as a count alone, and the
	 * user pressed NVDA+Tab to learn what Enter would run. When the selection
	 * does move, the reader names the new option, so the region gives the count
	 * alone: naming it here too would say it twice. Results that keep both the
	 * count and the selection change nothing here, as there is nothing new to
	 * say.
	 *
	 * The region follows the results, not the query: the list of commands can
	 * grow under a query the user has already typed, as the app loads. Neither
	 * the arrow keys nor the pointer change the results, and the reader says
	 * the moves they make itself.
	 */
	let resultsAnnouncement = $state('');
	let announcedCount = 0;

	/*
	 * `.pre`, so that it runs before the effect below moves the selection onto
	 * the new results: `selectedCommandId` is still the option the reader last
	 * heard named, and comparing it with the option the selection will rest on
	 * tells whether it moved. Only the results and the dialog are tracked. Being
	 * declared after the opening's reset, it runs after it, and a palette that
	 * opens, with no selection yet, says the count alone.
	 */
	$effect.pre(() => {
		const results = filteredCommands;
		if (!$paletteOpen) return;
		untrack(() => {
			const countBefore = announcedCount;
			announcedCount = results.length;
			if (results.length === 0) {
				resultsAnnouncement = $_('palette.noResultsLive');
				return;
			}
			const selected = selectionIn(results, chosenCommandId);
			const stayed = selected !== undefined && selected.command.id === selectedCommandId;
			if (stayed && results.length === countBefore) return;
			const count = $_('palette.resultsLive', { values: { count: results.length } });
			resultsAnnouncement = stayed
				? $_('palette.resultsLiveWithCommand', {
						values: { results: count, command: selected.title }
					})
				: count;
		});
	});

	$effect(() => {
		if ($paletteOpen) void tick().then(() => inputElement?.focus());
	});

	/*
	 * The selection is the first result, where Enter runs it, until the user
	 * moves it; then it is their option for as long as the results hold it. It
	 * used to be kept on whatever option it was on while that option still
	 * matched, and bits-ui, which also selects its first item on its own after a
	 * tick, was left to move it. In CI the selection came to rest on the
	 * right-hand reading pane command with the Sent folder's command above it,
	 * which never happened locally (#815). This effect reads the selection too,
	 * so whatever else sets it, it ends on the option this rule names; and a
	 * refreshed list, after which bits-ui selects its first item again, no
	 * longer drops the option the user arrowed to.
	 */
	$effect(() => {
		if (!$paletteOpen) return;
		const wanted = selectionIn(filteredCommands, chosenCommandId)?.command.id ?? '';
		if (selectedCommandId !== wanted) selectedCommandId = wanted;
	});

	function choose(commandId: string): void {
		chosenCommandId = commandId;
		selectedCommandId = commandId;
	}

	function moveSelection(delta: number): void {
		if (filteredCommands.length === 0) return;
		const currentIndex = filteredCommands.findIndex(
			(entry) => entry.command.id === selectedCommandId
		);
		const nextIndex =
			currentIndex === -1
				? delta > 0
					? 0
					: filteredCommands.length - 1
				: (currentIndex + delta + filteredCommands.length) % filteredCommands.length;
		choose(filteredCommands[nextIndex].command.id);
	}

	/*
	 * The option Enter runs has to be on screen. bits-ui scrolls to the options
	 * it selects itself, but here this component moves the selection, so nothing
	 * scrolled: End, or the eighth ArrowDown, left it below the list's edge
	 * (WCAG 2.4.11). The keyboard, a new query and a list that changes around it
	 * move it out of sight; the pointer chooses what it is over. The first result
	 * brings its group's heading back into view with it, and scrolling into view
	 * also scrolls the dialog, which has its own scrollbar when the window is
	 * short.
	 */
	function revealSelection(): void {
		void tick().then(() => {
			const option = selectedOptionId ? document.getElementById(selectedOptionId) : null;
			if (!option) return;
			if (listElement && filteredCommands[0]?.command.id === selectedCommandId) {
				listElement.scrollTop = 0;
			}
			option.scrollIntoView({ block: 'nearest' });
		});
	}

	const resultIds = $derived(filteredCommands.map((entry) => entry.command.id).join('\n'));

	/*
	 * The app loads its accounts and folders on its own schedule, so the list can
	 * grow under a palette opened early. Their commands came in above the option
	 * End had just selected and pushed it below the list's edge, where it stayed.
	 * The browser's scroll anchoring makes up for that only while the first
	 * visible option is below the place they come in at.
	 * Compared by id, because a sync refreshes the list without changing it, and
	 * that must not scroll back a list the user has scrolled with the wheel.
	 */
	$effect(() => {
		void resultIds;
		if ($paletteOpen) revealSelection();
	});

	/*
	 * Home and End too, which bits-ui would otherwise handle on the root without
	 * this component knowing the user moved the selection. The results list
	 * takes the same keys when it has focus itself; Enter it leaves to bits-ui,
	 * which runs the selected option.
	 */
	function handleSelectionKeydown(event: KeyboardEvent): void {
		if (filteredCommands.length > 0 && (event.key === 'Home' || event.key === 'End')) {
			event.preventDefault();
			event.stopPropagation();
			choose(filteredCommands[event.key === 'Home' ? 0 : filteredCommands.length - 1].command.id);
			revealSelection();
			return;
		}
		if (event.key !== 'ArrowDown' && event.key !== 'ArrowUp') return;
		event.preventDefault();
		event.stopPropagation();
		moveSelection(event.key === 'ArrowDown' ? 1 : -1);
		revealSelection();
	}

	function handleQueryInput(): void {
		executionError = '';
		// A new query is a new search: the selection goes back to its first result.
		chosenCommandId = null;
		revealSelection();
	}

	/*
	 * A command that moves focus itself (focusAfter `command`) runs once the
	 * palette is gone. Run under the open dialog, the dialog's focus trap pulled
	 * back every focus the command made, and then returned focus to what was
	 * focused before the palette opened. Such a command reports a failure by
	 * toast alone, because the palette is closed by then.
	 */
	let runAfterClose: Command | null = null;

	/*
	 * A command that opens another page (focusAfter `page`) runs under the open
	 * palette instead, and the palette closes once the new page is in, giving
	 * focus straight from its input to where the navigation lands (#1153).
	 * Leaving the dialog, NVDA reads the line its browse cursor is on before it
	 * says where focus went. With the palette closed before the navigation, that
	 * line was the old page's: its heading, ahead of the new one. With the page
	 * changed under the dialog, it is the new page's own heading, which NVDA
	 * then says twice, as it does after Escape.
	 *
	 * The palette does the landing because the navigation keeps SvelteKit from
	 * doing it (`reset: false`, see CommandFocus), and the layout leaves alone
	 * the focus it finds in the input. It lands where the layout would
	 * (`landingTarget`), unless the page chose for itself. A page that gave one
	 * of its elements focus while the palette was still open had it taken back
	 * by the dialog's focus trap, and gets it now: the composer focuses its "To"
	 * field once its prefill is in, and nothing orders that after the end of
	 * the navigation. A page that claimed the landing places focus itself once
	 * its data is in, and the palette only closes for it.
	 */
	let pageOnItsWay = false;
	let pageFocus: HTMLElement | null = null;
	let paletteDialog: Element | null = null;

	function notePageFocus(event: FocusEvent): void {
		const target = event.target;
		// The page's own, not the rail's or a toast's, which outlive the page.
		if (target instanceof HTMLElement && target.closest('#main-content')) pageFocus = target;
	}

	/** A dialog other than the palette, such as the composer's "unsaved changes" one. */
	function anotherDialogOpen(): boolean {
		return [...document.querySelectorAll('[role="dialog"], [role="alertdialog"]')].some(
			(dialog) => dialog !== paletteDialog
		);
	}

	/** Stops noting focus the page takes, and gives the last it took, if still there. */
	function stopNotingPageFocus(): HTMLElement | null {
		window.removeEventListener('focusin', notePageFocus, true);
		const noted = pageFocus?.isConnected ? pageFocus : null;
		pageFocus = null;
		return noted;
	}

	/** The palette will hand the page nothing: the command failed, opened nothing, or Escape came first. */
	function stopWaitingForPage(): void {
		pageOnItsWay = false;
		stopNotingPageFocus();
	}

	afterNavigate(() => {
		if (!pageOnItsWay) return;
		pageOnItsWay = false;
		// Asked as the dialog unmounts, when the trap takes nothing back any more.
		closePaletteOnto(() => {
			const noted = stopNotingPageFocus();
			if (noted) return noted;
			return landingClaimed() ? null : landingTarget();
		});
	});

	async function openPage(command: Command): Promise<void> {
		pageOnItsWay = true;
		pageFocus = null;
		paletteDialog = inputElement?.closest('[role="dialog"]') ?? null;
		window.addEventListener('focusin', notePageFocus, true);
		try {
			await command.run({ reset: false });
		} catch (err) {
			stopWaitingForPage();
			const message = reportFailure(err);
			if (!$paletteOpen) return;
			executionError = message;
			await tick();
			inputElement?.focus();
			return;
		}
		if (!pageOnItsWay) return;
		/*
		 * No page came of it. Either nothing navigated (a search with no account
		 * to search), and focus goes back to where Ctrl+K was pressed, or a page
		 * with unsaved work stopped the navigation to ask first, and its dialog
		 * takes focus. Given back meanwhile, focus went to the composer's body
		 * and that dialog's trap took it back, twice.
		 */
		stopWaitingForPage();
		closePaletteOnto((opener) => (anotherDialogOpen() ? null : opener));
	}

	function reportFailure(err: unknown): string {
		const message = $_('palette.commandFailed', { values: { message: toErrorMessage(err) } });
		pushToast(message, { tone: 'error' });
		return message;
	}

	async function execute(command: Command): Promise<void> {
		// A second Enter while the page loads would open a second one.
		if (pageOnItsWay) return;
		executionError = '';
		if (command.focusAfter === 'page') {
			await openPage(command);
			return;
		}
		if (command.focusAfter === 'command') {
			runAfterClose = command;
			closePalette({ returnFocus: 'onUnmount' });
			return;
		}
		try {
			await command.run();
			closePalette({ returnFocus: 'now' });
		} catch (err) {
			executionError = reportFailure(err);
			await tick();
			inputElement?.focus();
		}
	}

	function handleOpenChangeComplete(open: boolean): void {
		if (open || !runAfterClose) return;
		const command = runAfterClose;
		runAfterClose = null;
		void (async () => {
			try {
				await command.run();
			} catch (err) {
				reportFailure(err);
			}
		})();
	}

	function handleOpenChange(open: boolean): void {
		if (open) return;
		// Escape while a page loads: the page arrives with the palette gone.
		if (pageOnItsWay) stopWaitingForPage();
		closePalette();
	}
</script>

<DialogShell
	open={$paletteOpen}
	onOpenChange={handleOpenChange}
	onOpenChangeComplete={handleOpenChangeComplete}
	onCloseAutoFocus={paletteCloseAutoFocus}
	size="2xl"
	placement="top"
	padding="none"
	scroll
	class="flex flex-col"
>
	<!--
		A column so that the results give way when the window is short: they
		shrink to a few rows before the dialog itself starts to scroll, and every
		result can still be brought on screen at 200% and 400% zoom (WCAG 1.4.10).
	-->
	<BitsCommand.Root
		label={$_('palette.title')}
		bind:value={selectedCommandId}
		shouldFilter={false}
		loop
		vimBindings={false}
		class="flex min-h-0 flex-col"
	>
		<div class="shrink-0 border-b border-border px-4 py-3">
			<DialogTitle id="palette-title">
				{$_('palette.title')}
			</DialogTitle>
			<!--
				The id stays explicit here, unlike in the other dialogs: the search
				field aims its own aria-describedby at the same hint, so the text has
				to be addressable by something other than the dialog itself.
			-->
			<DialogDescription id="palette-hint" class="mt-1 text-xs">
				{$_('palette.hint')}
			</DialogDescription>
		</div>

		<div class="shrink-0 border-b border-border px-4 py-3">
			<!--
				Named by aria-label, with the placeholder's own words, so the name a
				screen reader says stays what it was. It used to come from the
				placeholder alone, which axe's label-title-only fails: a placeholder
				is a hint that leaves the field as soon as the user types, not a label.
			-->
			<BitsCommand.Input
				id="command-palette-input"
				bind:ref={inputElement}
				bind:value={query}
				oninput={handleQueryInput}
				onkeydown={handleSelectionKeydown}
				aria-label={$_('palette.placeholder')}
				aria-describedby="palette-hint"
				autofocus
				placeholder={$_('palette.placeholder')}
				class={cn(inputVariants(), 'px-3 py-2')}
			/>
			<div aria-live="polite" class="sr-only">{resultsAnnouncement}</div>
			{#if executionError}
				<p role="alert" class="mt-2 text-sm text-destructive-foreground">
					{executionError}
				</p>
			{/if}
		</div>

		<!--
			Outside the listbox, which is hidden while it has nothing to list: a
			listbox holding only this sentence has no option for the role to own
			(axe aria-required-children). The live region above says it as well.
		-->
		{#if filteredCommands.length === 0}
			<p class="px-6 py-6 text-sm text-muted-foreground">{$_('palette.noResults')}</p>
		{/if}

		<!--
			A tab stop of its own because it scrolls, and axe's
			scrollable-region-focusable fails without one. Focused, it has to be
			usable too: it names the selected option as the field does and takes
			the same keys, so a screen reader hears the option rather than an
			empty list, and the arrows move it.
		-->
		<BitsCommand.List
			bind:ref={listElement}
			aria-label={$_('palette.resultsLabel')}
			aria-activedescendant={selectedOptionId}
			tabindex={0}
			hidden={filteredCommands.length === 0}
			onkeydown={handleSelectionKeydown}
			onfocus={revealSelection}
			class={cn('max-h-[26rem] min-h-30 overflow-y-auto p-2', focusRingScrollArea)}
		>
			<BitsCommand.Viewport id="palette-listbox">
				{#if filteredCommands.length > 0}
					{#each groupedCommands as group (group.groupKey)}
						<BitsCommand.Group value={group.groupKey}>
							<BitsCommand.GroupHeading
								class="px-2 pb-1 pt-3 text-sm font-semibold text-muted-foreground first:pt-0"
							>
								{group.groupLabel}
							</BitsCommand.GroupHeading>
							<BitsCommand.GroupItems>
								{#each group.entries as entry (entry.command.id)}
									<BitsCommand.Item
										id={commandOptionId(entry.command)}
										value={entry.command.id}
										keywords={entry.command.keywords ?? []}
										aria-posinset={entry.position}
										aria-setsize={filteredCommands.length}
										onpointermove={() => (chosenCommandId = entry.command.id)}
										onSelect={() => void execute(entry.command)}
										class={cn(
											menuItemVariants(),
											'items-center gap-3 hover:bg-muted data-[selected]:bg-muted',
											focusRingActiveOption
										)}
									>
										{#if entry.command.icon}
											<span
												class="flex h-9 w-9 shrink-0 items-center justify-center rounded-lg border border-border bg-background"
											>
												<Icon name={entry.command.icon} size={16} />
											</span>
										{/if}
										<!--
											The title is the whole name. Keywords are search aliases —
											diacritic-free Czech, raw IMAP paths, the title's own
											folder name — so shown here they became part of the
											option's accessible name and a screen reader read them
											after the title on every match.

											It wraps rather than truncating: at 320px, 400% zoom on
											a 1280px screen, four titles lost their ends to an
											ellipsis (WCAG 1.4.10).
										-->
										<span class="min-w-0 flex-1 text-sm font-medium break-words">
											{entry.title}
										</span>
										{#if entry.command.shortcut}
											<span
												class="shrink-0 rounded-md border border-border px-2 py-1 text-caption text-muted-foreground"
											>
												{entry.command.shortcut}
											</span>
										{/if}
									</BitsCommand.Item>
								{/each}
							</BitsCommand.GroupItems>
						</BitsCommand.Group>
					{/each}
				{/if}
			</BitsCommand.Viewport>
		</BitsCommand.List>
	</BitsCommand.Root>
</DialogShell>

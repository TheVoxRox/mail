import type { IconName } from '#lib/components/Icon.svelte';
import { wordsInEveryLocale } from '#lib/i18n/bundles.js';
import type { AppLocale } from '#lib/i18n/index.js';
import type { NavigationOptions } from '#lib/mail/actions.js';
import type { WorkspaceMode } from '#lib/stores/workspaceMode.js';

export type CommandGroup = 'nav' | 'mail' | 'account' | 'view' | 'other';

/**
 * What a palette command does with focus, and so when it runs:
 *
 * - `restore`: it changes state in place (a toggle, a sync). It runs while the
 *   palette is open, and the palette then returns focus to where Ctrl+K was
 *   pressed.
 * - `command`: it moves focus itself (delete, move, loading images) or acts
 *   from where the palette was opened (printing, a confirmation whose dialog
 *   returns focus there). It runs once the palette has closed, after focus
 *   has been returned. Run under the open dialog, the focus trap took back
 *   every move the command made.
 * - `page`: it opens another page. It runs while the palette is open, with
 *   the `NavigationOptions` its `run` is given, and the palette closes once
 *   the new page is in, giving focus to where the navigation lands (#1153).
 *   Focus is not returned: the element it would go to goes with the old page,
 *   and NVDA announced it, with no name, ahead of the new page's heading
 *   (#1150). Closed before the navigation, the palette left NVDA reading a
 *   line of the old page first. A `page` command that forwards no options
 *   lets SvelteKit take focus out of the dialog before the page changes.
 */
export type CommandFocus = 'restore' | 'command' | 'page';

export interface Command {
	id: string;
	titleKey: string;
	groupKey: CommandGroup;
	titleValues?: Record<string, string | number>;
	/** Search words no translation carries; translated ones: {@link translatedKeywords}. */
	keywords?: string[];
	shortcut?: string;
	icon?: IconName;
	contexts?: WorkspaceMode[];
	routePrefixes?: string[];
	priority?: number;
	/**
	 * Where focus goes once the command has run. Required, so that a new
	 * command has to choose; an optional flag left a command that opens a page
	 * on the default, which turned out wrong for it (#1150).
	 */
	focusAfter: CommandFocus;
	available: () => boolean;
	/** `navigation` goes to the command's `goto`; the palette passes it to `page` commands. */
	run: (navigation?: NavigationOptions) => void | Promise<unknown>;
}

const TITLE_PREFIX = 'command.';

/**
 * The synonyms a command is found by: the `commandKeywords` entry that shares
 * its title's name (`command.openSearch` → `commandKeywords.openSearch`), in
 * every language at once, the interface language first. What a user types is
 * the word they think of, which need not be in the interface language, and a
 * new language brings its synonyms in its own message file, with no change
 * here. `Command.keywords` holds what no translation can: addresses, folder
 * names, locale codes.
 */
export function translatedKeywords(titleKey: string, locale: AppLocale | null): string[] {
	if (!titleKey.startsWith(TITLE_PREFIX)) return [];
	return wordsInEveryLocale(`commandKeywords.${titleKey.slice(TITLE_PREFIX.length)}`, locale);
}

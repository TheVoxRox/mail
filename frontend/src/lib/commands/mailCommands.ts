import { get } from 'svelte/store';
import { _ } from '#lib/i18n/index.js';
import {
	forwardMessage,
	goToCompose,
	goToSearch,
	replyToMessage,
	syncCurrentAccount
} from '#lib/mail/actions.js';
import {
	deleteMessages,
	moveMessages,
	toggleMessageFlag,
	toggleMessageSeen
} from '#lib/mail/mailbox.js';
import type { Command } from '#lib/commands/shared.js';
import { emptiableRole, emptyFolder } from '#lib/mail/emptyFolder.js';
import {
	canChangeFolder,
	canHoldNewFolder,
	createFolder,
	deleteFolder,
	renameFolder
} from '#lib/mail/folderChanges.js';
import { folderLabel } from '#lib/mail/folderLabel.js';
import { printOpenMessage, type PrintableSelection } from '#lib/mail/printMessages.js';
import type { RemoteImageOffer } from '#lib/mail/remoteImageOffer.js';
import { SHORTCUT_LABELS } from '#lib/shortcuts/shortcutLabels.js';
import type { FolderResponse } from '#lib/types.js';

type MessageCommandDetail = {
	flagged: boolean;
	seen: boolean;
} | null;

interface MailCommandOptions {
	activeAccountId: number | null;
	folders: FolderResponse[];
	pathname: string;
	selectedDetail: MessageCommandDetail;
	stableId: string | null;
	/** The ticked rows of the list in view, when there are any. */
	printableSelection: PrintableSelection | null;
	/** The open message's blocked remote images, while its banner is on screen. */
	remoteImageOffer: RemoteImageOffer | null;
}

function mailRouteAvailable(pathname: string): boolean {
	return pathname.startsWith('/mail/');
}

function messageRouteAvailable(pathname: string): boolean {
	return mailRouteAvailable(pathname) && pathname.split('/').length >= 5;
}

export function createMailCommands(options: MailCommandOptions): Command[] {
	const {
		activeAccountId,
		folders,
		pathname,
		selectedDetail,
		stableId,
		printableSelection,
		remoteImageOffer
	} = options;
	const currentFolderName = decodeURIComponent(pathname.split('/')[3] ?? '');
	const moveTargets = folders.filter((folder) => folder.folderRef !== currentFolderName);
	const commands: Command[] = [
		{
			id: 'nav.search',
			titleKey: 'command.openSearch',
			groupKey: 'nav',
			icon: 'folder',
			contexts: ['mail'],
			routePrefixes: ['/mail/', '/search/'],
			priority: 12,
			focusAfter: 'page',
			available: () => activeAccountId != null,
			run: (navigation) => goToSearch(navigation)
		},
		{
			id: 'other.compose',
			titleKey: 'command.openCompose',
			groupKey: 'mail',
			icon: 'pencil-square',
			contexts: ['mail', 'contacts', 'settings'],
			routePrefixes: ['/'],
			priority: 26,
			focusAfter: 'page',
			available: () => true,
			run: (navigation) => goToCompose(navigation)
		},
		{
			id: 'other.sync',
			titleKey: 'command.syncNow',
			groupKey: 'mail',
			icon: 'arrow-path',
			contexts: ['mail'],
			routePrefixes: ['/mail/', '/search/'],
			priority: 18,
			focusAfter: 'restore',
			shortcut: SHORTCUT_LABELS.syncMail,
			available: () => activeAccountId != null,
			run: () => syncCurrentAccount()
		}
	];

	/*
	 * Its own entry next to "Print message" rather than one entry that follows
	 * focus the way Ctrl+P does: with the palette open, focus is in the palette,
	 * so each entry says exactly what it prints. No shortcut label, because
	 * Ctrl+P prints the ticked rows only when focus is outside the open message.
	 */
	if (printableSelection) {
		commands.push({
			id: 'mail.printSelection',
			titleKey: 'command.printSelection',
			titleValues: { summary: printableSelection.summary },
			groupKey: 'mail',
			icon: 'printer',
			contexts: ['mail'],
			routePrefixes: ['/mail/'],
			priority: 58,
			focusAfter: 'restore',
			available: () => true,
			run: () => printableSelection.print()
		});
	}

	/*
	 * Emptying belongs to the folder, not to a message, so it is offered on the
	 * folder's list as well as with one of its messages open (#1078). No
	 * shortcut: Outlook has none for it either.
	 */
	const currentFolder = folders.find((folder) => folder.folderRef === currentFolderName);
	const emptyRole = emptiableRole(currentFolder);
	if (activeAccountId != null && currentFolder && emptyRole && mailRouteAvailable(pathname)) {
		commands.push({
			id: 'mail.emptyFolder',
			titleKey: emptyRole === 'TRASH' ? 'command.emptyTrash' : 'command.emptyJunk',
			groupKey: 'mail',
			icon: 'trash',
			contexts: ['mail'],
			routePrefixes: ['/mail/'],
			priority: 50,
			focusAfter: 'command',
			available: () => true,
			run: () => emptyFolder(activeAccountId, currentFolder)
		});
	}

	/*
	 * The items of the mail pane's folder menu (#973), by the same names. After
	 * the palette has closed, since each opens a dialog of its own. Low in the
	 * ranking: with nothing typed the palette starts on a new message.
	 */
	if (activeAccountId != null && mailRouteAvailable(pathname)) {
		const folderCommand = (
			id: string,
			titleKey: string,
			priority: number,
			run: () => void | Promise<unknown>
		): Command => ({
			id,
			titleKey,
			titleValues: currentFolder ? { folder: folderLabel(currentFolder, get(_)) } : undefined,
			groupKey: 'mail',
			icon: 'folder',
			contexts: ['mail'],
			routePrefixes: ['/mail/'],
			priority,
			focusAfter: 'command',
			available: () => true,
			run
		});
		commands.push(
			folderCommand('mail.createFolder', 'command.createFolder', 10, () =>
				createFolder(activeAccountId, null)
			)
		);
		if (canHoldNewFolder(currentFolder)) {
			commands.push(
				folderCommand('mail.createFolderInside', 'command.createFolderInside', 9, () =>
					createFolder(activeAccountId, currentFolder)
				)
			);
		}
		if (canChangeFolder(currentFolder)) {
			commands.push(
				folderCommand('mail.renameFolder', 'command.renameFolder', 8, () =>
					renameFolder(activeAccountId, currentFolder)
				),
				folderCommand('mail.deleteFolder', 'command.deleteFolder', 7, () =>
					deleteFolder(activeAccountId, currentFolder)
				)
			);
		}
	}

	if (!stableId || !messageRouteAvailable(pathname)) return commands;

	/*
	 * Listed only while there is something to load, like "Print selection"
	 * above: an entry that would answer "nothing is blocked" for most messages
	 * is noise in every search for "images". It loads outright, as the banner's
	 * first button does, and then moves focus to the body itself — so it runs
	 * after the palette has closed (focusAfter 'command'), or the dialog's focus trap
	 * would take that move back. No shortcut label: Ctrl+Shift+W goes to the
	 * banner, it does not load. An offer left over from another message is not
	 * this message's to make.
	 */
	const loadImages: Command[] =
		remoteImageOffer?.stableId === stableId
			? [
					{
						id: 'mail.loadRemoteImages',
						titleKey: 'command.loadRemoteImages',
						groupKey: 'mail',
						icon: 'arrow-down-tray',
						contexts: ['mail'],
						routePrefixes: ['/mail/'],
						priority: 56,
						focusAfter: 'command',
						available: () => true,
						run: () => remoteImageOffer.load()
					}
				]
			: [];

	return [
		...commands,
		...loadImages,
		{
			id: 'mail.reply',
			titleKey: 'command.reply',
			groupKey: 'mail',
			shortcut: SHORTCUT_LABELS.reply,
			icon: 'arrow-uturn-left',
			contexts: ['mail'],
			routePrefixes: ['/mail/'],
			priority: 80,
			focusAfter: 'page',
			available: () => true,
			run: (navigation) => replyToMessage(stableId, false, navigation)
		},
		{
			id: 'mail.replyAll',
			titleKey: 'command.replyAll',
			groupKey: 'mail',
			shortcut: SHORTCUT_LABELS.replyAll,
			icon: 'arrow-uturn-left-double',
			contexts: ['mail'],
			routePrefixes: ['/mail/'],
			priority: 76,
			focusAfter: 'page',
			available: () => true,
			run: (navigation) => replyToMessage(stableId, true, navigation)
		},
		{
			id: 'mail.print',
			titleKey: 'command.print',
			groupKey: 'mail',
			shortcut: SHORTCUT_LABELS.printMessage,
			icon: 'printer',
			contexts: ['mail'],
			routePrefixes: ['/mail/'],
			priority: 60,
			focusAfter: 'command',
			available: () => true,
			run: () => printOpenMessage()
		},
		{
			id: 'mail.forward',
			titleKey: 'command.forward',
			groupKey: 'mail',
			shortcut: SHORTCUT_LABELS.forward,
			icon: 'arrow-uturn-right',
			contexts: ['mail'],
			routePrefixes: ['/mail/'],
			priority: 72,
			focusAfter: 'page',
			available: () => true,
			run: (navigation) => forwardMessage(stableId, navigation)
		},
		{
			id: 'mail.flag',
			titleKey: selectedDetail?.flagged ? 'command.unflag' : 'command.flag',
			groupKey: 'mail',
			shortcut: SHORTCUT_LABELS.toggleFlag,
			icon: selectedDetail?.flagged ? 'star' : 'star-outline',
			contexts: ['mail'],
			routePrefixes: ['/mail/'],
			priority: 64,
			focusAfter: 'restore',
			available: () => true,
			run: () => toggleMessageFlag(stableId)
		},
		{
			id: 'mail.seen',
			titleKey: selectedDetail?.seen ? 'command.markUnread' : 'command.markRead',
			groupKey: 'mail',
			shortcut: selectedDetail?.seen ? SHORTCUT_LABELS.markUnread : SHORTCUT_LABELS.markRead,
			icon: 'inbox',
			contexts: ['mail'],
			routePrefixes: ['/mail/'],
			priority: 60,
			focusAfter: 'restore',
			available: () => true,
			run: () => toggleMessageSeen(stableId)
		},
		{
			id: 'mail.delete',
			titleKey: 'command.deleteMessage',
			groupKey: 'mail',
			shortcut: SHORTCUT_LABELS.deleteMessage,
			icon: 'trash',
			contexts: ['mail'],
			routePrefixes: ['/mail/'],
			priority: 52,
			focusAfter: 'command',
			available: () => true,
			run: () => deleteMessages([stableId])
		},
		...moveTargets.map((folder): Command => ({
			id: `mail.move.${folder.folderRef}`,
			titleKey: 'command.moveMessageToFolder',
			titleValues: { folder: folder.displayName },
			groupKey: 'mail',
			keywords: [folder.displayName],
			// Backspace runs archiveMessage, which moves to this same folder.
			shortcut: folder.role === 'ARCHIVE' ? SHORTCUT_LABELS.archiveMessage : undefined,
			icon: 'folder',
			contexts: ['mail'],
			routePrefixes: ['/mail/'],
			priority: 48,
			focusAfter: 'command',
			available: () => true,
			run: () => moveMessages([stableId], folder.folderRef)
		}))
	];
}

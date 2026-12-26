/**
 * Ctrl+. and Ctrl+, in an open message: Outlook's next and previous message.
 * "Next" is one row down in the listing the message was opened from.
 *
 * The order comes from the listing stores rather than from the list
 * components, because with the reading pane off the list is not mounted while a
 * message is open. The one thing the stores do not know is which threads the
 * grouped list has expanded, so that list says so here.
 */
import { goto } from '$app/navigation';
import { get } from 'svelte/store';
import { pushErrorToast } from '#lib/api/errors.js';
import { _ } from '#lib/i18n/index.js';
import { claimLandingFocus } from '#lib/landingFocus.js';
import { requestBodyFocus } from '#lib/mail/bodyFocus.js';
import { messageHref } from '#lib/mail/messageHref.js';
import { conversationsState, loadConversationsPage } from '#lib/stores/conversations.js';
import { loadPage, messagesState } from '#lib/stores/messages.js';
import { selectedMessage } from '#lib/stores/selectedMessage.js';
import { pushToast } from '#lib/stores/toasts.js';
import { messageGrouping } from '#lib/stores/uiLayout.js';
import type { ConversationSummaryResponse, MailSummaryResponse } from '#lib/types.js';

export type AdjacentDirection = 'next' | 'previous';

let expandedThreads: ReadonlyMap<string, readonly MailSummaryResponse[]> = new Map();

/**
 * The member rows the grouped list shows, in their order. Kept after the list
 * unmounts: opening a message with the reading pane off is what unmounts it.
 */
export function noteExpandedMembers(
	rows: Iterable<{ threadId: string; message: MailSummaryResponse }>
): void {
	const threads = new Map<string, MailSummaryResponse[]>();
	for (const { threadId, message } of rows) {
		const members = threads.get(threadId);
		if (members) members.push(message);
		else threads.set(threadId, [message]);
	}
	expandedThreads = threads;
}

/**
 * The messages one conversation row stands for, each once. Collapsed, that is
 * its newest message, the one the row opens. Expanded, it is the members below
 * the row, which list the newest one again. Members in other folders are left
 * out: a message opens under its own folder, so stepping onto one would swap
 * the list being stepped through for that folder's.
 */
function messagesOf(
	conversation: ConversationSummaryResponse,
	folderName: string
): readonly MailSummaryResponse[] {
	const { threadId, latest } = conversation;
	const members = (threadId === null ? undefined : expandedThreads.get(threadId))?.filter(
		(message) => message.folderName === folderName
	);
	if (!members?.length) return [latest];
	// A reload since the members were noted can have brought a newer message.
	return members.some((message) => message.stableId === latest.stableId)
		? members
		: [...members, latest];
}

/** The listing on screen, or behind the open message, as a flat run of messages. */
function currentRun() {
	if (get(messageGrouping) === 'grouped') {
		const state = get(conversationsState);
		if (state.status !== 'ready') return null;
		const { context, page } = state;
		return {
			context,
			page,
			load: loadConversationsPage,
			messages: page.content.flatMap((row) => messagesOf(row, context.folderName))
		};
	}
	const state = get(messagesState);
	if (state.status !== 'ready') return null;
	return { context: state.context, page: state.page, load: loadPage, messages: state.page.content };
}

let stepping = false;

/**
 * Opens the message next to the open one, turning the listing's page when the
 * open one is at its edge. At the end of the listing it says so: a key that
 * does nothing and says nothing leaves a screen-reader user unsure it landed.
 *
 * A press while the previous one is still being answered is dropped. It would
 * count from the message that is about to be replaced.
 */
export async function openAdjacentMessage(direction: AdjacentDirection): Promise<void> {
	if (stepping) return;
	stepping = true;
	try {
		await step(direction);
	} finally {
		stepping = false;
	}
}

async function step(direction: AdjacentDirection): Promise<void> {
	const openId = get(selectedMessage)?.stableId;
	if (!openId) return;
	const forward = direction === 'next';

	const run = currentRun();
	const index = run?.messages.findIndex((message) => message.stableId === openId) ?? -1;
	if (!run || index < 0) {
		// A deep link, a list still loading, or new mail that pushed the open
		// message onto another page: there is no row to count from.
		pushToast(get(_)('detail.adjacent.notInList'), { tone: 'info' });
		return;
	}

	let target: MailSummaryResponse | undefined = run.messages[forward ? index + 1 : index - 1];
	const { accountId, folderName, page, size } = run.context;
	if (!target && !(forward ? run.page.last : run.page.first)) {
		await run.load(accountId, folderName, forward ? page + 1 : page - 1, size);
		// The user moved on while the page was loading.
		if (get(selectedMessage)?.stableId !== openId) return;
		const state = get(messageGrouping) === 'grouped' ? get(conversationsState) : get(messagesState);
		if (state.status === 'error') {
			pushErrorToast(state.error);
			return;
		}
		// The next page can be gone since this one was loaded; the list then shows
		// the last page there is, which is this one or one before it.
		if (forward && state.status === 'ready' && state.context.page <= page) target = undefined;
		else target = currentRun()?.messages.at(forward ? 0 : -1);
	}
	if (!target) {
		pushToast(get(_)(forward ? 'detail.adjacent.noNext' : 'detail.adjacent.noPrevious'), {
			tone: 'info'
		});
		return;
	}

	// The subject is spoken because nothing else says which message this is:
	// opened from the list, the reader has just heard the row.
	requestBodyFocus(target.stableId, target.subject || get(_)('messages.noSubject'));
	// The body takes focus once it is in. Without the claim the layout would
	// first land on the folder's heading, since focus goes with the old body.
	claimLandingFocus();
	await goto(messageHref(accountId, folderName, target.stableId), { reset: false });
}

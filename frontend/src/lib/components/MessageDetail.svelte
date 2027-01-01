<script lang="ts">
	import { get } from 'svelte/store';
	import { requestListFocusRestore, selectedMessage } from '#lib/stores/selectedMessage.js';
	import { downloadAttachment } from '#lib/api/mailRead.js';
	import { pushErrorToast, toErrorMessage } from '#lib/api/errors.js';
	import { saveBlobAsFile } from '#lib/download.js';
	import { pushToast } from '#lib/stores/toasts.js';
	import { _ } from '#lib/i18n/index.js';
	import ErrorRemedyLink from '#lib/components/ErrorRemedyLink.svelte';
	import { StateMessage } from '#lib/components/ui/state-message/index.js';
	import { Surface } from '#lib/components/ui/surface/index.js';
	import AttachmentList from '#lib/components/AttachmentList.svelte';
	import MessageContent from '#lib/components/message-detail/MessageContent.svelte';
	import MessageHeaderCard from '#lib/components/message-detail/MessageHeaderCard.svelte';
	import { isMailHtml } from '#lib/mail/content-sanitizer.js';
	import { resolvedActiveAccountId } from '#lib/stores/accounts.js';
	import {
		markMessageSeen,
		resetSeenTrackerForSelection,
		seenDecisionDue
	} from '#lib/mail/message-seen.js';
	import type { AttachmentResponse } from '#lib/types.js';
	import { landingTarget } from '#lib/landingFocus.js';
	import { closeCurrentMessageDetail } from '#lib/mail/actions.js';
	import { holdFocusedBody } from '#lib/mail/bodyFrameFocus.js';
	import { registerDetailCloser, type DetailCloseContext } from '#lib/mail/detailHost.js';
	import MailToolbar from '#lib/components/MailToolbar.svelte';

	type Props = {
		/**
		 * How to close the detail. Defaults to the mail route's own closing path
		 * — back to the folder list with focus on the message's row. The search
		 * results render this component in place instead, and navigating to a
		 * mail folder there would throw the user out of their results, so that
		 * screen passes its own handler.
		 */
		onClose?: (context: DetailCloseContext) => void | Promise<void>;
	};

	let { onClose }: Props = $props();

	/*
	 * The same closing behaviour is needed when the pipeline removes the open
	 * message (delete/move from the toolbar, palette or a shortcut), so it is
	 * registered for as long as this detail is mounted — see mail/detailHost.ts.
	 */
	$effect(() => registerDetailCloser((context) => closeDetail(context)));

	function closeDetail(context: DetailCloseContext): void | Promise<void> {
		holdFocusedBody();
		if (onClose) return onClose(context);
		// A message that was just removed has no row left to return focus to;
		// the pipeline has already pointed the list at a neighbour. When the list
		// shows another page there was none, and the list is asked as Escape asks
		// it: it does not find the row and takes focus where it stands.
		if (context.removedStableId && context.unplacedFocus) {
			requestListFocusRestore(context.removedStableId, context.unplacedFocus);
		}
		return closeCurrentMessageDetail({ restoreFocus: !context.removedStableId });
	}

	const msgContent = $derived($selectedMessage?.content?.content ?? '');
	const looksLikeHtml = $derived(isMailHtml(msgContent));

	let selectedStableId = $state<string | null>(null);
	let seenDecidedFor = $state<string | null>(null);

	$effect(() => {
		const message = $selectedMessage;
		const tracker = resetSeenTrackerForSelection(message?.stableId ?? null, {
			selectedStableId,
			seenDecidedFor
		});

		if (
			tracker.selectedStableId !== selectedStableId ||
			tracker.seenDecidedFor !== seenDecidedFor
		) {
			selectedStableId = tracker.selectedStableId;
			seenDecidedFor = tracker.seenDecidedFor;
		}

		if (!seenDecisionDue(message, { seenDecidedFor })) return;
		seenDecidedFor = message.stableId;
		if (message.detail.seen) return;

		void markMessageSeen(message.stableId).catch(() => {
			// just swallow the error and retry on the next open
		});
	});

	/*
	 * Stepping to the next message leaves focus to the body that is on its way
	 * (mail/adjacentMessage.ts), and a message that fails to load has none.
	 * Focus would stay on <body>, where the old body dropped it.
	 */
	$effect(() => {
		if (!$selectedMessage?.error && !$selectedMessage?.notFound) return;
		if (document.activeElement === document.body) landingTarget()?.focus({ preventScroll: true });
	});

	function handleClose() {
		void closeDetail({});
	}

	function handleWindowKeydown(event: KeyboardEvent) {
		if (event.key !== 'Escape' || event.defaultPrevented) return;
		if (event.ctrlKey || event.metaKey || event.altKey || event.shiftKey) return;
		if (!get(selectedMessage)) return;
		const target = event.target;
		if (target instanceof HTMLElement) {
			if (
				target.isContentEditable ||
				target.closest('[contenteditable="true"]') !== null ||
				target instanceof HTMLInputElement ||
				target instanceof HTMLTextAreaElement ||
				target instanceof HTMLSelectElement
			) {
				return;
			}
			/*
			 * Escape belongs to the popup it was pressed in: the dialog or menu
			 * closes and the message stays open. Menus were missing here, so
			 * Escape in the account switcher's menu closed the menu and the
			 * message together and left focus in the list, where the menu button
			 * pattern returns it to the button (APG; caught by apgLosses).
			 */
			if (target.closest('[role="dialog"], [role="menu"]') !== null) return;
		}
		event.preventDefault();
		handleClose();
	}

	// Success/error toast mirrors the contacts vCard export: the save-file
	// dialog gives no screen-reader feedback and a failure was silently lost.
	async function handleDownload(att: AttachmentResponse) {
		const message = get(selectedMessage);
		if (!message) return;
		try {
			const blob = await downloadAttachment(message.stableId, att.partPath, att.fileName);
			saveBlobAsFile(blob, att.fileName);
			pushToast($_('detail.attachmentDownloadDone', { values: { name: att.fileName } }), {
				tone: 'success'
			});
		} catch (err) {
			pushErrorToast(err);
		}
	}
</script>

<svelte:window onkeydown={handleWindowKeydown} />

{#if $selectedMessage}
	{const state = $derived($selectedMessage)}
	{const detail = $derived(state.detail)}
	<!--
		scroll-pt-14 keeps the sticky toolbar out of the area the browser scrolls a
		focused element into (WCAG 2.4.11). Without it, Shift+Tab from the body of
		a message read to its end put the attachment button under the toolbar,
		entirely hidden, and nothing scrolled. 3.5rem clears the 53px toolbar and
		scales with it under the text size setting.
	-->
	<div
		class="flex flex-1 scroll-pt-14 flex-col overflow-y-auto"
		tabindex="-1"
		data-print="document"
	>
		<div
			class="sticky top-0 z-10 flex items-center gap-3 border-b border-border bg-background px-3 py-2"
		>
			<MailToolbar />
		</div>

		{#if state.error}
			<div class="border-b border-border bg-background px-5 py-4">
				<Surface variant="danger" padding="sm">
					<StateMessage variant="error" padding="none" role="alert">
						{toErrorMessage(state.error)}
					</StateMessage>
					<ErrorRemedyLink error={state.error} class="mt-2" />
				</Surface>
			</div>
		{/if}

		{#if state.notFound}
			<div class="px-5 py-4">
				<Surface variant="subtle" padding="sm">
					<StateMessage padding="none" role="status">{$_('detail.notFound')}</StateMessage>
				</Surface>
			</div>
		{/if}

		{#if detail}
			<MessageHeaderCard {detail} onBack={handleClose} />
		{/if}

		{#if detail?.attachments && detail.attachments.length > 0}
			<AttachmentList attachments={detail.attachments} onDownload={handleDownload} />
		{/if}

		{#if state.loading && !state.content}
			<div class="px-5 py-4">
				<Surface variant="subtle" padding="sm">
					<StateMessage padding="none" role="status">{$_('detail.contentLoading')}</StateMessage>
				</Surface>
			</div>
		{:else if state.content}
			<!--
				One body per message. A message opened from the cache used to reuse
				the frame of the one before it, and stepping there from inside that
				frame left focus where it was: no focus moved, so nothing told a
				screen reader that the text had changed.
			-->
			{#key state.stableId}
				<MessageContent
					content={msgContent}
					{looksLikeHtml}
					stableId={state.stableId}
					senderEmail={state.content.senderEmail}
					accountId={$resolvedActiveAccountId ?? 0}
					remoteImagesAllowedForSender={state.content.remoteImagesAllowedForSender}
					remoteImageTrustOffered={state.content.remoteImageTrustOffered}
					bodyIncomplete={state.content.bodyIncomplete}
				/>
			{/key}
		{/if}
	</div>
{/if}

<script lang="ts">
	import { mergeContacts } from '#lib/api/contacts.js';
	import { toErrorMessage } from '#lib/api/errors.js';
	import { _ } from '#lib/i18n/index.js';
	import { pushToast } from '#lib/stores/toasts.js';
	import { badgeVariants } from '#lib/components/ui/badge/index.js';
	import { Button } from '#lib/components/ui/button/index.js';
	import { DialogDescription, DialogShell, DialogTitle } from '#lib/components/ui/dialog/index.js';
	import { StateMessage } from '#lib/components/ui/state-message/index.js';
	import {
		nativeChoiceClass,
		nativeChoiceControlClass
	} from '#lib/components/ui/native-control/index.js';
	import {
		MAX_EMAILS_PER_CONTACT,
		buildMergePreview,
		exceedsEmailLimit,
		exceedsNoteLimit,
		MAX_NOTE_LENGTH,
		mergedNoteLength
	} from '#lib/contacts/mergePreview.js';
	import type { ContactResponse } from '#lib/types.js';
	import { cn } from '#lib/utils.js';

	interface Props {
		open: boolean;
		contacts: ContactResponse[];
		onOpenChange: (open: boolean) => void;
		/** Receives the surviving contact, so the caller can put focus on its row. */
		onMerged: (targetId: number) => void | Promise<void>;
	}

	let { open, contacts, onOpenChange, onMerged }: Props = $props();

	let targetId = $state<number | null>(null);
	let busy = $state(false);
	let serverError = $state<string | null>(null);

	$effect(() => {
		if (open) {
			targetId = contacts[0]?.id ?? null;
			serverError = null;
			busy = false;
		}
	});

	const target = $derived(contacts.find((c) => c.id === targetId) ?? null);
	const sources = $derived(contacts.filter((c) => c.id !== targetId));

	const mergedEmails = $derived(buildMergePreview(target, sources));

	const exceedsLimit = $derived(exceedsEmailLimit(mergedEmails.length));
	const noteLength = $derived(mergedNoteLength(target, sources));
	const noteTooLong = $derived(exceedsNoteLimit(noteLength));
	const hasEnoughContacts = $derived(contacts.length >= 2 && target !== null);
	// The submit control is described by whichever message stands in its way, so
	// a screen reader says why it is unavailable when it lands on it.
	const blockingWarningIds = $derived(
		[
			hasEnoughContacts ? null : 'contact-merge-needs-two',
			exceedsLimit ? 'contact-merge-limit-warning' : null,
			noteTooLong ? 'contact-merge-note-warning' : null
		]
			.filter((id): id is string => id !== null)
			.join(' ')
	);
	/*
	 * Unavailable is aria-disabled on the submit control, never disabled (#1007).
	 * A disabled button leaves the focus order, so the description above was
	 * never reached: Tab went from the radio group to Cancel and back. And the
	 * control disables itself on activation, which drops the focus it holds to
	 * <body>, outside the dialog, where a failed merge left the user with Tab
	 * doing nothing (the reasoning of the Sync button in MailSidebar).
	 * `submit()` refuses a press while unavailable, so the attribute is the only
	 * guard needed; `buttonVariants` styles aria-disabled like disabled.
	 */
	const unavailable = $derived(!hasEnoughContacts || exceedsLimit || noteTooLong || busy);

	function contactLabel(c: ContactResponse): string {
		const name = [c.name, c.surname].filter(Boolean).join(' ').trim();
		if (name) return name;
		return c.emails[0]?.email ?? $_('contacts.noName');
	}

	/** A target choice: the contact and its first address, which a nameless contact is already named by. */
	function choiceLabel(c: ContactResponse): string {
		const label = contactLabel(c);
		const address = c.emails[0]?.email;
		return address && address !== label ? `${label}, ${address}` : label;
	}

	function close(): void {
		if (busy) return;
		onOpenChange(false);
	}

	async function submit(): Promise<void> {
		if (unavailable || !target) return;
		busy = true;
		serverError = null;
		try {
			await mergeContacts(target.id, {
				source: sources.map((c) => c.id)
			});
			pushToast($_('contacts.mergeDone'), { tone: 'success' });
			onOpenChange(false);
			await onMerged(target.id);
		} catch (err) {
			serverError = toErrorMessage(err);
		} finally {
			busy = false;
		}
	}
</script>

<DialogShell {open} onOpenChange={(next) => (next ? onOpenChange(true) : close())} size="xl" scroll>
	<DialogTitle>{$_('contacts.mergeDialogTitle')}</DialogTitle>
	<DialogDescription>
		{$_('contacts.mergeDialogIntro')}
	</DialogDescription>

	{#if !hasEnoughContacts}
		<StateMessage
			variant="error"
			padding="none"
			role="alert"
			class="mt-4"
			id="contact-merge-needs-two"
		>
			{$_('contacts.mergeNeedsTwo')}
		</StateMessage>
	{:else}
		<!--
			The choices follow the Contact us form's radio group: straight in the
			fieldset, each a radio and one line of text. A list around them made a
			screen reader say "list, 2 items" between the legend and the first
			choice, and the address count on a block line of its own was read as a
			second line in NVDA's browse mode. The line names the contact and its
			first address, so two contacts of one name still differ.
		-->
		<fieldset class="mt-4 space-y-1">
			<legend class="mb-1 block text-sm font-medium text-foreground">
				{$_('contacts.mergeTargetLegend')}
			</legend>
			{#each contacts as c (c.id)}
				{const inputId = $derived(`contact-merge-target-${c.id}`)}
				<label for={inputId} class={cn(nativeChoiceClass, 'text-sm')}>
					<input
						id={inputId}
						type="radio"
						name="contact-merge-target"
						class={nativeChoiceControlClass}
						value={c.id}
						checked={targetId === c.id}
						onchange={() => (targetId = c.id)}
						disabled={busy}
					/>
					<span class="text-foreground">{choiceLabel(c)}</span>
				</label>
			{/each}
		</fieldset>

		<section
			class="mt-4 rounded-md border border-border bg-muted/20 p-3 text-sm"
			aria-live="polite"
			aria-atomic="true"
		>
			<h3 class="text-sm font-semibold text-foreground">
				{$_('contacts.mergePreviewHeading', {
					values: { count: mergedEmails.length }
				})}
			</h3>
			{#if target}
				<p class="mt-1 text-xs text-muted-foreground">
					{$_('contacts.mergePreviewSubject', {
						values: { label: contactLabel(target) }
					})}
				</p>
				<ul class="mt-2 space-y-1 text-xs">
					{#each mergedEmails as entry (entry.email)}
						<li class="flex flex-wrap items-center gap-1.5">
							<span class="truncate">{entry.email}</span>
							{#if entry.primary}
								<span class={badgeVariants()}>
									{$_('contacts.emailPrimary')}
								</span>
							{/if}
							{#if !entry.fromTarget}
								<span class={badgeVariants({ tone: 'muted' })}>
									{$_('contacts.mergeFromSource')}
								</span>
							{/if}
						</li>
					{/each}
				</ul>
			{/if}
		</section>

		{#if exceedsLimit}
			<StateMessage
				variant="error"
				padding="none"
				role="alert"
				class="mt-3"
				id="contact-merge-limit-warning"
			>
				{$_('contacts.mergeLimitWarning', {
					values: { count: mergedEmails.length, max: MAX_EMAILS_PER_CONTACT }
				})}
			</StateMessage>
		{/if}

		{#if noteTooLong}
			<StateMessage
				variant="error"
				padding="none"
				role="alert"
				class="mt-3"
				id="contact-merge-note-warning"
			>
				{$_('contacts.mergeNoteLimitWarning', {
					values: { count: noteLength, max: MAX_NOTE_LENGTH }
				})}
			</StateMessage>
		{/if}

		{#if serverError}
			<StateMessage variant="error" padding="none" role="alert" class="mt-3">
				{serverError}
			</StateMessage>
		{/if}
	{/if}

	<div class="mt-5 flex flex-wrap justify-end gap-2">
		<Button variant="outline" onclick={close} aria-disabled={busy}>
			{$_('common.cancel')}
		</Button>
		<Button
			onclick={submit}
			aria-disabled={unavailable ? 'true' : undefined}
			aria-describedby={blockingWarningIds || undefined}
		>
			{busy ? $_('contacts.mergeBusy') : $_('contacts.mergeSubmit')}
		</Button>
	</div>
</DialogShell>

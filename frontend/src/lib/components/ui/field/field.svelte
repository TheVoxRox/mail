<script lang="ts">
	import type { Snippet } from 'svelte';
	import { cn } from '#lib/utils.js';
	import { fieldControlProps, fieldHintId, type FieldControlProps } from './field.js';
	import RequiredMark from './required-mark.svelte';

	interface Props {
		class?: string;
		label?: string;
		for?: string;
		/**
		 * Rendered with id="{for}-hint" and handed to the control through the
		 * children snippet — without the link, screen readers skip the hint
		 * entirely when the user tabs through the form (focus mode). The
		 * paragraph itself is aria-hidden: linked, the hint is read with the
		 * control, and left in the tree as well it was read a second time as
		 * the next line in browse mode. A node aria-describedby references
		 * directly still counts when hidden, so the description stays.
		 */
		hint?: string | null;
		error?: string | null;
		errorId?: string;
		/**
		 * Whether the error is announced as it appears (`role="alert"`). A form
		 * that marks several fields at once announces only the one it moves
		 * focus to: the others are read with their fields, and a screen reader
		 * handed every one of them at once loses them to the focus move.
		 */
		announce?: boolean;
		labelClass?: string;
		/**
		 * The field must be filled: an asterisk after the label, and `required`
		 * handed to the control with the rest of `control`. The form puts a
		 * `RequiredFieldsNote` ahead of its first field to explain the asterisk.
		 */
		required?: boolean;
		/** Merged over the hint's muted text, e.g. a warning colour for a hint that must not be missed. */
		hintClass?: string;
		/**
		 * Receives the `aria-describedby` / `aria-invalid` the control needs to
		 * be described by the hint and error above. Spread it:
		 * `{#snippet children(control)}<Input {...control} />{/snippet}`.
		 */
		children?: Snippet<[FieldControlProps]>;
	}

	let {
		class: className,
		label,
		for: forId,
		hint = null,
		error = null,
		errorId,
		announce = true,
		labelClass,
		required = false,
		hintClass,
		children
	}: Props = $props();

	const control = $derived(fieldControlProps({ for: forId, hint, error, errorId, required }));
</script>

<div class={cn('space-y-1', className)}>
	{#if label && required}
		<!--
			The mark beside the label, not in it, so the label's text stays the
			field's name exactly: a tool that reads a label by its text, as
			Playwright's getByLabel does, would otherwise find "Heslo*".
		-->
		<div class="flex items-baseline">
			<label for={forId} class={cn('block text-sm font-medium text-foreground', labelClass)}>
				{label}
			</label>
			<RequiredMark class={cn('text-sm font-medium text-foreground', labelClass)} />
		</div>
	{:else if label}
		<label for={forId} class={cn('block text-sm font-medium text-foreground', labelClass)}>
			{label}
		</label>
	{/if}

	{@render children?.(control)}

	{#if hint}
		<p
			id={fieldHintId(forId)}
			aria-hidden="true"
			class={cn('text-xs text-muted-foreground', hintClass)}
		>
			{hint}
		</p>
	{/if}
	{#if error}
		<p
			id={errorId}
			class="text-xs text-destructive-foreground"
			role={announce ? 'alert' : undefined}
		>
			{error}
		</p>
	{/if}
</div>

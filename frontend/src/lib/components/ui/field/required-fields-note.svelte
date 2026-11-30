<script lang="ts">
	import { _ } from '#lib/i18n/index.js';
	import { cn } from '#lib/utils.js';

	let { class: className }: { class?: string } = $props();
</script>

<!--
	What the asterisk of a `RequiredMark` means, once, ahead of the first field of
	a form that has one (WCAG 3.3.2, technique H90). Hidden from a screen reader
	for the reason the mark is: the asterisks it explains are not read, and each
	required control says "required" itself.
-->
<p aria-hidden="true" class={cn('text-xs text-muted-foreground', className)}>
	{$_('common.requiredFieldsNote')}
</p>

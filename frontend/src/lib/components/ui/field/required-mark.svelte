<script lang="ts">
	import { cn } from '#lib/utils.js';

	/** The text style of the label it stands beside, which it does not inherit from outside it. */
	let { class: className }: { class?: string } = $props();
</script>

<!--
	The asterisk after the label of a field that must be filled (#1054;
	docs/DECISIONS.md, "A required field carries an asterisk, explained once per
	form"). Hidden from a screen reader: the control's own `required` already
	says "required", and a read asterisk would say it twice, as "star" first.
	It stands beside a label, not inside it, so the label's text stays the
	field's name; inside a legend it takes the legend's style. Where it stands,
	a `RequiredFieldsNote` explains it.
-->
<span aria-hidden="true" class={cn('ml-0.5', className)}>*</span>

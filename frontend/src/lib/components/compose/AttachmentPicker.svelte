<script lang="ts">
	import Icon from '#lib/components/Icon.svelte';
	import { Button } from '#lib/components/ui/button/index.js';
	import { chipVariants } from '#lib/components/ui/chip/index.js';
	import { focusRingInset, focusRingWithin } from '#lib/components/ui/focus-ring/index.js';
	import { createRovingGrid } from '#lib/components/grid/rovingGrid.svelte.js';
	import { cn } from '#lib/utils.js';
	import { formatSize } from '#lib/formatters.js';
	import { dragHasFiles, filesFromDataTransfer, filesFromFileSystem } from '#lib/dragPayload.js';
	import { clientConfig } from '#lib/stores/clientConfig.js';
	import { confirmAction } from '#lib/stores/confirmDialog.js';
	import { announcePolite } from '#lib/stores/toasts.js';
	import { _, appLocale } from '#lib/i18n/index.js';
	import { toErrorMessage } from '#lib/api/errors.js';
	import { MAX_ATTACHMENTS, type ComposeAttachment } from '#lib/compose/request.js';
	import { duplicateKey, splitDuplicates } from '#lib/compose/attachmentDuplicates.js';
	import { onDestroy, onMount } from 'svelte';

	interface Props {
		attachments: ComposeAttachment[];
		/**
		 * True while selected files are still being read into memory. The parent
		 * must not build a mail/draft request from `attachments` in that window —
		 * the in-flight files are not in the array yet and would be silently lost.
		 */
		reading?: boolean;
		onSelectStart?: () => void;
		onError?: (message: string) => void;
		disabled?: boolean;
		/**
		 * An ancestor that accepts a drop on this zone's behalf. The strip is two
		 * lines tall between the recipients and the body, and a file dragged at
		 * the compose window is aimed at the big empty area below it; that drop
		 * used to bubble to the window guard unclaimed and be cancelled, so
		 * nothing happened at all. The form lends its element rather than the
		 * picker reaching for one, so this component still owns every drop it
		 * accepts.
		 */
		dropSurface?: HTMLElement | null;
	}

	let {
		attachments = $bindable(),
		reading = $bindable(false),
		onSelectStart,
		onError,
		disabled = false,
		dropSurface = null
	}: Props = $props();
	let readingFileName = $state('');
	let dragActive = $state(false);
	let fileInput = $state<HTMLInputElement | null>(null);
	let gridElement = $state<HTMLElement | null>(null);

	/*
	 * The attachments are a grid with a roving tabindex, one Tab stop for the
	 * whole strip: as a list of buttons, Tab from the subject to the body
	 * stopped on every remove button. The arrows move between attachments and
	 * to the remove button, and Delete removes the attachment of the row.
	 */
	const COL_FILE = 0;
	const COL_REMOVE = 1;
	const grid = createRovingGrid({
		element: () => gridElement,
		initialCol: COL_FILE,
		maxCol: COL_REMOVE
	});

	$effect(() => {
		grid.clampRow(attachments.length);
	});
	// addFiles can overlap (file dialog, drop and document-level paste are all
	// live during a read), so `reading` must clear only when the LAST batch
	// settles — a plain boolean would be cleared by whichever finishes first.
	let readingBatches = 0;
	// What those overlapping batches have been let through with but not yet
	// added. The limits below are on the message, so a batch validated while
	// another is still reading has to count that one too, or two of them that
	// each fit pass together over the limit.
	let pendingCount = 0;
	let pendingBytes = 0;
	let pendingKeys: string[] = [];

	function attachmentTotalSize(list: ComposeAttachment[]): number {
		return list.reduce((total, item) => total + item.size, 0);
	}

	function fileTotalSize(files: File[]): number {
		return files.reduce((total, file) => total + file.size, 0);
	}

	function validateFiles(files: File[]): string | null {
		// An empty file the user picks is almost always a mistake (a download
		// that never finished, the wrong file), so it is refused by name. The
		// backend takes empty data, since a zero-length part is valid MIME and
		// arrives with a forward or a draft written elsewhere; this guard is for
		// what the user adds, not a limit of the message.
		const empty = files.find((file) => file.size === 0);
		if (empty) {
			return $_('compose.attachmentEmpty', { values: { name: empty.name } });
		}

		const tooLarge = files.find((file) => file.size > $clientConfig.attachmentMaxBytes);
		if (tooLarge) {
			return $_('compose.attachmentTooLarge', {
				values: {
					name: tooLarge.name,
					limit: formatSize($clientConfig.attachmentMaxBytes, $appLocale)
				}
			});
		}

		// Past the backend's cap the attachment would be added, and every
		// autosave and the send would then fail with a generic validation
		// message. Refused whole, as for the size, saying how many still fit.
		const remaining = MAX_ATTACHMENTS - attachments.length - pendingCount;
		if (files.length > remaining) {
			return $_('compose.attachmentsTooMany', {
				values: { limit: MAX_ATTACHMENTS, remaining: Math.max(0, remaining) }
			});
		}

		const nextTotal = attachmentTotalSize(attachments) + pendingBytes + fileTotalSize(files);
		if (nextTotal > $clientConfig.attachmentTotalMaxBytes) {
			return $_('compose.attachmentsTooLarge', {
				values: { limit: formatSize($clientConfig.attachmentTotalMaxBytes, $appLocale) }
			});
		}

		return null;
	}

	function confirmLargeFiles(files: File[]): Promise<boolean> {
		const largeFiles = files.filter(
			(file) => file.size >= $clientConfig.largeAttachmentWarningBytes
		);
		if (largeFiles.length === 0) return Promise.resolve(true);
		return confirmAction({
			title: $_('compose.largeAttachmentConfirmTitle'),
			description: $_('compose.largeAttachmentConfirm', {
				values: {
					count: largeFiles.length,
					limit: formatSize($clientConfig.largeAttachmentWarningBytes, $appLocale)
				}
			}),
			confirmLabel: $_('compose.largeAttachmentConfirmAction'),
			cancelLabel: $_('common.cancel')
		});
	}

	function readAsBase64(file: File): Promise<string> {
		return new Promise((res, rej) => {
			const reader = new FileReader();
			reader.onload = () => {
				const result = reader.result as string;
				const comma = result.indexOf(',');
				res(comma >= 0 ? result.slice(comma + 1) : result);
			};
			reader.onerror = () => rej(reader.error ?? new Error('FileReader failed'));
			reader.readAsDataURL(file);
		});
	}

	/*
	 * Nothing the screen reader follows moves when a file lands: the file
	 * dialog hands focus back to the button it opened from, and a paste leaves
	 * it in the body. Without this an added attachment was found only by
	 * walking the strip, and one pasted into the body not at all.
	 */
	function announceAdded(added: ComposeAttachment[], clipboard: boolean): void {
		const values = {
			count: added.length,
			name: added[0]?.fileName ?? '',
			size: formatSize(attachmentTotalSize(added), $appLocale)
		};
		announcePolite(
			clipboard
				? $_('compose.attachmentAddedFromClipboard', { values })
				: $_('compose.attachmentAdded', { values })
		);
	}

	async function addFiles(selected: File[], options: { clipboard?: boolean } = {}) {
		if (disabled || selected.length === 0) return;
		onSelectStart?.();
		const { fresh: files, duplicates } = splitDuplicates(selected, [
			...attachments.map((attachment) => duplicateKey(attachment.fileName, attachment.size)),
			...pendingKeys
		]);
		if (duplicates.length > 0) {
			onError?.(
				$_('compose.attachmentDuplicate', {
					values: { count: duplicates.length, name: duplicates[0]?.name ?? '' }
				})
			);
		}
		if (files.length === 0) return;
		const validationError = validateFiles(files);
		if (validationError) {
			onError?.(validationError);
			return;
		}
		// The flag goes up before the large-file confirm: the files are already
		// selected, so a snapshot of `attachments` is incomplete from here on.
		readingBatches += 1;
		reading = true;
		const batchBytes = fileTotalSize(files);
		const batchKeys = files.map((file) => duplicateKey(file.name, file.size));
		pendingCount += files.length;
		pendingBytes += batchBytes;
		pendingKeys = [...pendingKeys, ...batchKeys];
		try {
			if (!(await confirmLargeFiles(files))) return;
			const added: ComposeAttachment[] = [];
			for (const file of files) {
				readingFileName = file.name;
				const base64Data = await readAsBase64(file);
				added.push({
					localId: crypto.randomUUID(),
					fileName: file.name,
					contentType: file.type || 'application/octet-stream',
					base64Data,
					size: file.size
				});
			}
			attachments = [...attachments, ...added];
			announceAdded(added, options.clipboard === true);
		} catch (err) {
			onError?.(toErrorMessage(err));
		} finally {
			pendingCount -= files.length;
			pendingBytes -= batchBytes;
			pendingKeys = pendingKeys.filter((key) => !batchKeys.includes(key));
			readingBatches -= 1;
			if (readingBatches === 0) {
				reading = false;
				readingFileName = '';
			}
		}
	}

	async function handleAttachmentSelect(event: Event) {
		if (disabled) return;
		const input = event.target as HTMLInputElement;
		const files = input.files;
		if (!files || files.length === 0) return;
		const fileList = Array.from(files);
		await addFiles(fileList);
		input.value = '';
	}

	/*
	 * Each of these sits on the strip and, through `dropSurface`, on the compose
	 * form as well, so a drop on the strip reaches them twice — the second time
	 * as the form's. Bailing on `defaultPrevented` is what keeps such a drop
	 * from being added twice, and it is the contract lib/fileDropGuard.ts
	 * follows one step further out.
	 */
	function handleDragEnter(event: DragEvent): void {
		if (event.defaultPrevented || disabled || !dragHasFiles(event)) return;
		event.preventDefault();
		dragActive = true;
	}

	function handleDragOver(event: DragEvent): void {
		if (event.defaultPrevented || disabled || !dragHasFiles(event)) return;
		event.preventDefault();
		if (event.dataTransfer) event.dataTransfer.dropEffect = 'copy';
		dragActive = true;
	}

	/**
	 * Clears once the pointer has left the element the handler sits on. Moving
	 * between that element's children is not leaving it, and leaving a child for
	 * somewhere outside is — which is why this reads `relatedTarget` rather than
	 * comparing `target` with `currentTarget`, as it used to.
	 */
	function handleDragLeave(event: DragEvent): void {
		const surface = event.currentTarget;
		const next = event.relatedTarget;
		if (surface instanceof Node && next instanceof Node && surface.contains(next)) return;
		dragActive = false;
	}

	function handleDrop(event: DragEvent): void {
		if (event.defaultPrevented) return;
		const files = filesFromDataTransfer(event.dataTransfer);
		if (disabled || files.length === 0) return;
		event.preventDefault();
		dragActive = false;
		void addFiles(files);
	}

	$effect(() => {
		const surface = dropSurface;
		if (!surface) return;
		surface.addEventListener('dragenter', handleDragEnter);
		surface.addEventListener('dragover', handleDragOver);
		surface.addEventListener('dragleave', handleDragLeave);
		surface.addEventListener('drop', handleDrop);
		return () => {
			surface.removeEventListener('dragenter', handleDragEnter);
			surface.removeEventListener('dragover', handleDragOver);
			surface.removeEventListener('dragleave', handleDragLeave);
			surface.removeEventListener('drop', handleDrop);
		};
	});

	/*
	 * Only a file copied from the file system becomes an attachment on a
	 * paste; anything else on the clipboard, an image among it, is left to the
	 * paste the browser makes. See filesFromFileSystem for why.
	 */
	function handlePaste(event: ClipboardEvent): void {
		const files = filesFromFileSystem(event.clipboardData);
		if (disabled || files.length === 0) return;
		event.preventDefault();
		void addFiles(files, { clipboard: true });
	}

	function handleDocumentPaste(event: Event): void {
		handlePaste(event as ClipboardEvent);
	}

	/*
	 * The row leaves with the focused cell inside it, which dropped focus on
	 * <body> and left a screen reader nowhere. Focus moves to the same cell of
	 * the next attachment, or of the previous one after the last, and to the
	 * add button once none is left, as removing a recipient lands in the
	 * address field. It moves before the row goes, not after: moved a tick
	 * later, focus did reach the button, but JAWS rebuilt its view of the strip
	 * in between and kept its cursor where the chip had been, on the end of the
	 * group.
	 */
	function removeAttachment(localId: string) {
		if (disabled) return;
		const rowIndex = attachments.findIndex((a) => a.localId === localId);
		const removed = attachments[rowIndex];
		if (!removed) return;
		const col = grid.col;
		const neighbour = rowIndex + 1 < attachments.length ? rowIndex + 1 : rowIndex - 1;
		if (neighbour < 0 || !grid.focusNow(neighbour, col)) {
			fileInput?.focus();
			grid.track(0, COL_FILE);
		}
		attachments = attachments.filter((a) => a.localId !== localId);
		// The next row moves up into the removed one's index.
		if (neighbour > rowIndex) grid.track(rowIndex, col);
		announcePolite($_('compose.attachmentRemoved', { values: { name: removed.fileName } }));
	}

	function handleRowKeydown(event: KeyboardEvent, attachment: ComposeAttachment, rowIndex: number) {
		if (event.key === 'Delete' || event.key === 'Backspace') {
			event.preventDefault();
			// An auto-repeat is claimed and dropped: the next row takes focus, so a
			// held key would empty the list.
			if (!event.repeat) removeAttachment(attachment.localId);
			return;
		}
		grid.navigate(event, rowIndex, attachments.length);
	}

	onMount(() => {
		document.addEventListener('paste', handleDocumentPaste);
	});

	onDestroy(() => {
		document.removeEventListener('paste', handleDocumentPaste);
	});
</script>

<div
	role="group"
	aria-label={$_('compose.attachmentDropZone')}
	class={`flex flex-wrap items-center gap-3 border-b px-4 py-2 transition-colors ${
		dragActive ? 'border-primary bg-primary/10' : 'border-border bg-background'
	}`}
	ondragenter={handleDragEnter}
	ondragover={handleDragOver}
	ondragleave={handleDragLeave}
	ondrop={handleDrop}
>
	<label
		class={cn(
			chipVariants({ tone: 'outline' }),
			focusRingWithin,
			disabled
				? 'cursor-not-allowed bg-muted text-muted-foreground'
				: 'cursor-pointer hover:bg-muted'
		)}
	>
		<Icon name="paperclip" size={14} />
		<!--
			The visible caption for the chip; the input below carries the same name
			for the screen reader. Hidden from it, or browse mode read the caption
			as a line of text right before the button that says the same thing.
		-->
		<span aria-hidden="true">{$_('compose.addAttachment')}</span>
		<input
			bind:this={fileInput}
			id="compose-attachment-input"
			type="file"
			multiple
			{disabled}
			class="sr-only"
			onchange={handleAttachmentSelect}
			aria-label={$_('compose.addAttachment')}
			aria-keyshortcuts="Control+Shift+A"
		/>
	</label>
	<!--
		Shown while nothing is attached yet and during a drag, and kept from the
		screen reader: it was read on every pass through the strip, though files
		are not dragged with a reader, and Ctrl+V is on the shortcuts page.
	-->
	{#if dragActive || attachments.length === 0}
		<p class="text-xs text-muted-foreground" aria-hidden="true">
			{dragActive ? $_('compose.dropAttachmentsActive') : $_('compose.dropAttachmentsHint')}
		</p>
	{/if}
	{#if attachments.length > 0}
		<div
			bind:this={gridElement}
			role="grid"
			aria-label={$_('compose.attachmentsLabel')}
			class="flex flex-wrap gap-2"
		>
			<div role="row" class="sr-only">
				<span role="columnheader">{$_('compose.attachmentColumnFile')}</span>
				<span role="columnheader">{$_('compose.attachmentColumnActions')}</span>
			</div>
			{#each attachments as att, rowIndex (att.localId)}
				<div
					role="row"
					tabindex="-1"
					data-row-index={rowIndex}
					class={chipVariants()}
					onkeydown={(event: KeyboardEvent) => handleRowKeydown(event, att, rowIndex)}
				>
					<span
						role="rowheader"
						{...grid.cell(rowIndex, COL_FILE)}
						class={cn('-mx-1 rounded-sm px-1', focusRingInset)}
					>
						{att.fileName}
						<span class="text-muted-foreground">({formatSize(att.size, $appLocale)})</span>
					</span>
					<span role="gridcell">
						<Button
							type="button"
							variant="ghost"
							size="icon-xs"
							{...grid.cell(rowIndex, COL_REMOVE)}
							onclick={() => removeAttachment(att.localId)}
							{disabled}
							class="ml-0.5 text-muted-foreground hover:text-destructive-foreground"
							aria-label={$_('compose.removeAttachment', { values: { name: att.fileName } })}
						>
							<Icon name="trash" size={12} />
						</Button>
					</span>
				</div>
			{/each}
		</div>
		<p class="text-xs text-muted-foreground">
			{$_('compose.attachmentsTotal', {
				values: {
					total: formatSize(attachmentTotalSize(attachments), $appLocale),
					limit: formatSize($clientConfig.attachmentTotalMaxBytes, $appLocale)
				}
			})}
		</p>
	{/if}
	{#if reading && readingFileName}
		<p class="text-xs text-muted-foreground" role="status">
			{$_('compose.attachmentReading', { values: { name: readingFileName } })}
		</p>
	{/if}
</div>

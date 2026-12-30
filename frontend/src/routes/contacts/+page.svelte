<script lang="ts">
	import { onDestroy, tick } from 'svelte';
	import { goto } from '$app/navigation';
	import { resolve } from '$app/paths';
	import { SvelteURLSearchParams } from 'svelte/reactivity';
	import {
		createContact,
		getContact,
		listContacts,
		updateContact,
		type ContactSort
	} from '#lib/api/contacts.js';
	import { listContactLabels } from '#lib/api/contactLabels.js';
	import { reportClientError } from '#lib/api/clientErrors.js';
	import { toError, toErrorMessage } from '#lib/api/errors.js';
	import {
		contactCounts,
		ensureContactCounts,
		refreshContactCounts
	} from '#lib/stores/contactCounts.js';
	import { contactSortPreference } from '#lib/stores/contactSort.js';
	import { getClientConfigSnapshot } from '#lib/stores/clientConfig.js';
	import { _ } from '#lib/i18n/index.js';
	import { announcePolite, pushToast } from '#lib/stores/toasts.js';
	import ContactList from '#lib/components/ContactList.svelte';
	import ContactForm from '#lib/components/ContactForm.svelte';
	import { importVCardFiles } from '#lib/contacts/importVCards.js';
	import { dragHasFiles } from '#lib/dragPayload.js';
	import { landingTarget } from '#lib/landingFocus.js';
	import { lastPageIfPastEnd } from '#lib/paging.js';
	import { Button } from '#lib/components/ui/button/index.js';
	import { PageShell } from '#lib/components/ui/page-shell/index.js';
	import { StateMessage } from '#lib/components/ui/state-message/index.js';
	import { Surface } from '#lib/components/ui/surface/index.js';
	import type { ContactCreateRequest, ContactResponse, PagedResponse } from '#lib/types.js';

	let { data } = $props();

	type ListState =
		| { status: 'idle' }
		| { status: 'loading' }
		| { status: 'ready'; page: PagedResponse<ContactResponse> }
		| { status: 'error'; error: Error };

	type EditState =
		| { status: 'idle' }
		| { status: 'loading' }
		| { status: 'ready'; contact: ContactResponse }
		| { status: 'error'; error: Error };

	let listState = $state<ListState>({ status: 'idle' });
	let editState = $state<EditState>({ status: 'idle' });
	let loadedEditId: number | null = null;
	/*
	 * The page the list shows, 0-based. Plain rather than state: load() writes
	 * it when a removal emptied the page in view, and as state that write would
	 * re-run the list effect, whose reload unmounts the list and with it the
	 * focus target the removal had set up. Paging calls load() itself.
	 */
	let pageNumber = 0;
	// Plain for the same reason: the list effect compares it and writes it, so as
	// state it ran the effect again, and every load of the list was sent twice.
	let lastContext = '';
	// Set by pagination handlers and list-context switches (search, filter,
	// account change) so the next successful load announces the result to
	// screen-reader users (matches the Messages list behaviour). Plain
	// variable — it's a one-shot signal, not reactive state.
	let announceNextLoad = false;

	/*
	 * The active label's name, for the heading, window title, announcements and
	 * empty state. Not taken from the list response — a filtered page that
	 * happens to be empty still has to name itself.
	 *
	 * The counts store is the cheap path (already loaded for the sidebar badges),
	 * but it swallows its own failures by design, so relying on it alone leaves
	 * the view anonymous whenever that one request lost: heading "Kontakty" over
	 * a filtered list. `resolvedLabelName` is the fallback that asks the labels
	 * endpoint directly, so the name survives a failed counts refresh.
	 */
	let resolvedLabel = $state<{ id: number; name: string } | null>(null);

	const countsLabelName = $derived(
		data.labelId == null
			? null
			: ($contactCounts?.labels.find((item) => item.id === data.labelId)?.name ?? null)
	);

	const activeLabelName = $derived(
		data.labelId == null
			? null
			: (countsLabelName ?? (resolvedLabel?.id === data.labelId ? resolvedLabel.name : null))
	);

	$effect(() => {
		const labelId = data.labelId;
		if (labelId == null || countsLabelName != null || resolvedLabel?.id === labelId) return;
		// Best-effort: a failure here just leaves the view unnamed, exactly the
		// state we were already in, so it must not surface as a list error.
		void listContactLabels()
			.then((labels) => {
				const match = labels.find((item) => item.id === labelId);
				if (match) resolvedLabel = { id: match.id, name: match.name };
			})
			.catch(() => undefined);
	});

	/*
	 * Which load is the newest. An older one that answers later is dropped, its
	 * failure too: the list showed the rows of the previous search under the
	 * query of the new one. As in createPagedListStore, which holds the mail lists.
	 */
	let loadToken = 0;
	// Left meanwhile: another screen has no page of contacts to hear about.
	onDestroy(() => (loadToken += 1));

	async function load(
		query: string,
		page: number,
		sort: ContactSort | null,
		labelId: number | null,
		preserveCurrent = false
	) {
		const current = ++loadToken;
		isRetrying = false;
		if (!preserveCurrent) listState = { status: 'loading' };
		// Every list reload — mutation callbacks (create/edit/delete/merge/import
		// all funnel into onChanged → load), filters, pagination — also refreshes
		// the sidebar count badges. Fire-and-forget: badge staleness must never
		// block or fail the list itself.
		void refreshContactCounts();
		try {
			const size = getClientConfigSnapshot().contactDefaultPageSize;
			const fetchPage = (target: number) =>
				listContacts({
					q: query || undefined,
					page: target,
					size,
					sort: sort ?? undefined,
					labelId: labelId ?? undefined
				});
			let result = await fetchPage(page);
			if (current !== loadToken) return;
			/*
			 * A removal that took the last rows of the last page reloads a page that
			 * no longer exists. Shown as it came, it said the address book was empty
			 * and drew no pager to get back by; the last page that exists holds the
			 * rows just before the ones that went, which is where the user was.
			 */
			for (let back = lastPageIfPastEnd(result); back !== null; back = lastPageIfPastEnd(result)) {
				result = await fetchPage(back);
				if (current !== loadToken) return;
			}
			pageNumber = result.page;
			listState = { status: 'ready', page: result };
			if (announceNextLoad) {
				announceNextLoad = false;
				const info = $_('contacts.pageInfo', {
					values: {
						current: result.page + 1,
						total: Math.max(1, result.totalPages),
						totalCount: $_('contacts.totalCount', { values: { count: result.totalElements } })
					}
				});
				// With a label filter the reload is otherwise indistinguishable from
				// the unfiltered list for a screen-reader user — name the view.
				announcePolite(
					activeLabelName == null
						? info
						: $_('contacts.pageInfoLabeled', { values: { label: activeLabelName, info } })
				);
			}
		} catch (err) {
			if (current !== loadToken) return;
			const held = document.activeElement;
			listState = { status: 'error', error: toError(err) };
			await tick();
			// The list went and the control the user was on with it, as the pager does
			// when its page does not come: the retry is the one thing left to do.
			if (held && !held.isConnected && document.activeElement === document.body) {
				retryElement?.focus();
			}
		}
	}

	let retryElement = $state<HTMLElement | null>(null);
	let isRetrying = $state(false);

	/** The error stays while the page loads again, or the button would go from under the focus. */
	async function retryLoad(): Promise<void> {
		announceNextLoad = true;
		const loading = load(data.query, pageNumber, data.sort, data.labelId, true);
		// After the call, which is a new load and so ends the retry before it.
		isRetrying = true;
		const current = loadToken;
		await loading;
		if (current !== loadToken) return;
		isRetrying = false;
		if (listState.status !== 'ready') return;
		await tick();
		// Focus that is not nowhere is the user's, in the search box for one.
		if (document.activeElement !== document.body) return;
		const [firstContact] = listState.page.content;
		if (firstContact) restoreFocusContactId = firstContact.id;
		else landingTarget()?.focus();
	}

	/**
	 * Recovery path for a render failure the list boundary caught. Reloads
	 * before letting the boundary try again: a bare `reset()` would re-render
	 * the very data that just threw, so the button would do nothing visible.
	 * Refetching is the one thing that can change the outcome — the response
	 * that broke the renderer came from a backend that has since been replaced
	 * (see the boundary comment below).
	 */
	async function retryListRender(reset: () => void) {
		await load(data.query, pageNumber, data.sort, data.labelId, true);
		reset();
	}

	// No account gate: the address book belongs to the application, not to a
	// mailbox, so it opens and works even before the first account is set up.
	// The list reload refreshes the counts on its own, but the form routes
	// (?create=1, ?edit=) never load a list — and the label checkboxes in the
	// form read the same store as the sidebar badges. Without this, opening the
	// new-contact form directly (Ctrl+N, a bookmark) offered no labels at all.
	// Only there: beside a list it would ask for the same counts a second time.
	$effect(() => {
		if (data.create || data.edit != null) ensureContactCounts();
	});

	$effect(() => {
		if (data.create) {
			listState = { status: 'idle' };
			return;
		}
		// Edit renders the full-page form instead of the list; loading is handled
		// by the dedicated edit effect below.
		if (data.edit != null) return;

		const context = `${data.query}:${data.sort ?? ''}:${data.labelId ?? ''}`;
		if (lastContext !== context) {
			// A context switch is always user-triggered (search, filter, account
			// change) and often keeps focus in place, so the reload is otherwise
			// silent — announce the result. The initial load stays quiet.
			if (lastContext !== '') announceNextLoad = true;
			lastContext = context;
			pageNumber = 0;
		}
		void load(data.query, pageNumber, data.sort, data.labelId);
	});

	$effect(() => {
		if (data.edit == null) {
			editState = { status: 'idle' };
			loadedEditId = null;
			return;
		}
		// Guard purely on the id — do NOT read editState here, or the effect would
		// re-run on every load transition and refetch in a loop after an error.
		if (loadedEditId === data.edit) return;
		loadedEditId = data.edit;
		void loadEditContact(data.edit);
	});

	async function loadEditContact(contactId: number) {
		editState = { status: 'loading' };
		try {
			const contact = await getContact(contactId);
			// Another contact was opened, or none is, while this one was on its way.
			if (loadedEditId !== contactId) return;
			editState = { status: 'ready', contact };
		} catch (err) {
			if (loadedEditId !== contactId) return;
			editState = { status: 'error', error: toError(err) };
		}
	}

	function contactsHref(
		options: {
			query?: string;
			create?: boolean;
			edit?: number | null;
			sort?: ContactSort | null;
			labelId?: number | null;
		} = {}
	): string {
		// Each list param defaults to its current value unless the option is
		// present (so passing `sort: null` clears it, while omitting it keeps the
		// current sort); `create`/`edit` are one-shot view switches. Every param
		// is then set only when truthy.
		const query = (options.query ?? data.query)?.trim();
		const sort = 'sort' in options ? options.sort : data.sort;
		const labelId = 'labelId' in options ? options.labelId : data.labelId;

		const params = new SvelteURLSearchParams();
		if (query) params.set('q', query);
		if (options.create) params.set('create', '1');
		if (options.edit != null) params.set('edit', String(options.edit));
		if (sort) params.set('sort', sort);
		if (labelId != null) params.set('labelId', String(labelId));

		const queryString = params.toString();
		return `${resolve('contacts')}${queryString ? `?${queryString}` : ''}`;
	}

	function handleFilterApply(filters: { sort: ContactSort | null; labelId: number | null }) {
		// Remember the sort as a view preference so sidebar view links (clean
		// URLs) do not reset it; null means the 'surname' default.
		contactSortPreference.set(filters.sort ?? 'surname');
		void goto(contactsHref(filters), { reset: false });
	}

	/*
	 * The form replaces the list, so the roving focus cannot survive in the
	 * grid — coming back, focus would land on <main> and the user would have to
	 * find their contact again. The list takes the row to return to from here.
	 */
	let restoreFocusContactId = $state<number | null>(null);

	async function handleCreate(payload: ContactCreateRequest) {
		const created = await createContact(payload);
		pushToast($_('contacts.createDone'), { tone: 'success' });
		if (data.returnTo) {
			// Opened from a message: that message is where the user was, and where
			// the sender line now offers the contact instead of adding it.
			await goto(data.returnTo);
			return;
		}
		restoreFocusContactId = created.id;
		// Returning to the list view clears `create`, which re-runs the list
		// effect and reloads — no explicit load() here, that would fetch twice.
		await goto(contactsHref({ create: false }));
	}

	async function handleEditSave(payload: ContactCreateRequest) {
		if (data.edit == null) return;
		await updateContact(data.edit, payload);
		pushToast($_('contacts.saveDone'), { tone: 'success' });
		// Clearing `edit` re-runs the list effect, which reloads the list.
		await leaveEditForm();
	}

	/** Where leaving a form goes: back to the message it was opened from, else the list. */
	function leaveFormHref(options: { create?: boolean; edit?: number | null }): string {
		return data.returnTo ?? contactsHref(options);
	}

	/**
	 * Back to the list from the edit form. The target is remembered *before*
	 * navigating: a dirty form routes the navigation through the leave guard
	 * inside ContactForm, which never comes back through here.
	 */
	async function leaveEditForm() {
		restoreFocusContactId = data.edit;
		await goto(leaveFormHref({ edit: null }));
	}

	async function goToPage(target: number): Promise<void> {
		if (listState.status !== 'ready') return;
		announceNextLoad = true;
		pageNumber = target;
		// The page on screen stays until the new one is in: with it goes the pager
		// and the focus on its button.
		await load(data.query, target, data.sort, data.labelId, true);
	}

	// The list heading, window title and reload announcement all carry the
	// active label so the view is identifiable without inspecting the filter UI.
	const windowTitle = $derived(
		activeLabelName
			? $_('contacts.pageTitleLabeled', { values: { label: activeLabelName } })
			: $_('contacts.pageTitle')
	);

	let dragActive = $state(false);
	let importing = $state(false);

	function handleWindowDragOver(event: DragEvent) {
		if (data.create || data.edit != null) return;
		if (!dragHasFiles(event)) return;
		event.preventDefault();
		/*
		 * Said out loud because the window drop guard says the opposite for
		 * everything it does not recognise, and the two listeners sit on the
		 * same target: whichever order they were added in, the zone has the
		 * last word only if it sets its own effect (see lib/fileDropGuard.ts).
		 */
		if (event.dataTransfer) event.dataTransfer.dropEffect = 'copy';
		dragActive = true;
	}

	function handleWindowDragLeave(event: DragEvent) {
		if (event.relatedTarget) return;
		dragActive = false;
	}

	async function handleWindowDrop(event: DragEvent) {
		if (data.create || data.edit != null) return;
		if (!dragHasFiles(event)) return;
		event.preventDefault();
		dragActive = false;
		if (importing) return;

		importing = true;
		try {
			const imported = await importVCardFiles(Array.from(event.dataTransfer?.files ?? []), $_);
			if (imported) await load(data.query, pageNumber, data.sort, data.labelId);
		} finally {
			importing = false;
		}
	}
</script>

<svelte:head>
	<title>{windowTitle}</title>
</svelte:head>

<svelte:window
	ondragover={handleWindowDragOver}
	ondragleave={handleWindowDragLeave}
	ondrop={handleWindowDrop}
/>

{#if !data.create && data.edit == null && dragActive}
	<div
		class="fixed inset-0 z-50 flex items-center justify-center bg-background/80 backdrop-blur-sm"
		aria-hidden="true"
	>
		<div
			class="rounded-xl border-2 border-dashed border-primary/70 bg-background/90 px-10 py-8 text-center shadow-lg"
		>
			<p class="text-base font-semibold text-foreground">{$_('contacts.vcardImportPrompt')}</p>
			<p class="mt-1 text-sm text-muted-foreground">{$_('contacts.vcardImportHint')}</p>
		</div>
	</div>
{/if}

{#if data.create}
	<section class="flex-1 overflow-y-auto bg-background outline-hidden">
		<div class="max-w-4xl space-y-4 p-6">
			<ContactForm
				initial={data.prefill}
				onSubmit={handleCreate}
				onCancel={() => goto(leaveFormHref({ create: false }))}
			/>
		</div>
	</section>
{:else if data.edit != null}
	<section class="flex-1 overflow-y-auto bg-background outline-hidden">
		<div class="max-w-4xl space-y-4 p-6">
			{#if editState.status === 'loading' || editState.status === 'idle'}
				<StateMessage>{$_('contacts.loading')}</StateMessage>
			{:else if editState.status === 'error'}
				<StateMessage variant="error" role="alert">{toErrorMessage(editState.error)}</StateMessage>
			{:else if editState.status === 'ready'}
				<ContactForm
					contact={editState.contact}
					onSubmit={handleEditSave}
					onCancel={() => void leaveEditForm()}
				/>
			{/if}
		</div>
	</section>
{:else}
	<PageShell
		title={activeLabelName ?? $_('contacts.listHeading')}
		contentClass="max-w-4xl space-y-4"
	>
		<Surface as="section" variant="list" padding="none">
			{#if listState.status === 'loading'}
				<StateMessage>{$_('contacts.loading')}</StateMessage>
			{:else if listState.status === 'error'}
				<div class="space-y-3 p-4">
					<StateMessage variant="error" padding="none" role="alert">
						{isRetrying ? $_('contacts.loading') : toErrorMessage(listState.error)}
					</StateMessage>
					<Button
						bind:ref={retryElement}
						type="button"
						variant="outline"
						aria-disabled={isRetrying}
						onclick={() => void retryLoad()}
					>
						{$_('app.retry')}
					</Button>
				</div>
			{:else if listState.status === 'ready'}
				<!--
					A contact the renderer cannot make sense of must cost that one
					list, not the page: before the boundary, a row that threw while
					rendering left the view on its loading placeholder forever, with
					no message and nothing to retry (#252 — a backend older than
					contact labels sent rows without `labels`).

					That particular shape is handled where it belongs, at the API
					boundary; what stays here is the class the normaliser cannot
					repair, a field whose *type* changed under us. The error is still
					reported — the boundary catching it is what stops it reaching the
					window handler that reports uncaught errors, so it has to be
					handed over explicitly, or the fix would have bought a quiet page
					instead of a dead one.
				-->
				<svelte:boundary
					onerror={(error) => {
						void reportClientError({
							kind: 'manual',
							error,
							context: { boundary: 'contact-list' }
						});
					}}
				>
					<ContactList
						page={listState.page}
						sort={data.sort}
						labelId={data.labelId}
						{activeLabelName}
						onChanged={() => load(data.query, pageNumber, data.sort, data.labelId, true)}
						editHref={(id) => contactsHref({ edit: id })}
						onEdit={(id) => goto(contactsHref({ edit: id }))}
						onFilterApply={handleFilterApply}
						onNavigate={goToPage}
						{restoreFocusContactId}
						onFocusRestored={() => (restoreFocusContactId = null)}
					/>

					{#snippet failed(_error, reset)}
						<div class="space-y-3 p-4">
							<StateMessage variant="error" padding="none" role="alert">
								{$_('contacts.renderError')}
							</StateMessage>
							<Button type="button" onclick={() => void retryListRender(reset)}>
								{$_('contacts.renderErrorRetry')}
							</Button>
						</div>
					{/snippet}
				</svelte:boundary>
			{/if}
		</Surface>
	</PageShell>
{/if}

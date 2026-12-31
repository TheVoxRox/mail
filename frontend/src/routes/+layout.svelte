<script lang="ts">
	import AppRail from '#lib/components/AppRail.svelte';
	import LiveAnnouncer from '#lib/components/LiveAnnouncer.svelte';
	import ToastRegion from '#lib/components/ToastRegion.svelte';
	import { onMount, type Component } from 'svelte';
	import { afterNavigate, goto } from '$app/navigation';
	import { resolve } from '$app/paths';
	import { page } from '$app/state';
	import { SvelteURLSearchParams } from 'svelte/reactivity';
	import { bootstrap } from '#lib/bootstrap.js';
	import { reportClientError, resetClientErrorReportingForTests } from '#lib/api/clientErrors.js';
	import { downloadDiagnosticDump } from '#lib/api/diagnostics.js';
	import { toErrorMessage } from '#lib/api/errors.js';
	import { saveBlobAsFile } from '#lib/download.js';
	import { initErrorReporting } from '#lib/errorReporting.js';
	import { landingTarget, takeLandingClaim } from '#lib/landingFocus.js';
	import { sessionState } from '#lib/stores/session.js';
	import { accountsState } from '#lib/stores/accounts.js';
	import { backendSidecarState } from '#lib/backend/sidecar.js';
	import { watchSidecarAutoRestart } from '#lib/backend/sidecarRecovery.js';
	import { installCurrentPageLinkGuard } from '#lib/currentPageLinkGuard.js';
	import { installExternalLinkHandler } from '#lib/externalLinks.js';
	import { installFileDialogFocus } from '#lib/fileDialogFocus.js';
	import { installFileDropGuard } from '#lib/fileDropGuard.js';
	import { bootState } from '#lib/stores/boot.js';
	import { setNativeWindowTitle } from '#lib/windowTitle.js';
	import { _ } from '#lib/i18n/index.js';
	import { openPalette, paletteOpen } from '#lib/stores/palette.js';
	import { initThemeSideEffects } from '#lib/stores/theme.js';
	import { initTextSizeSideEffects } from '#lib/stores/textSize.js';
	import {
		currentWorkspaceMode,
		type WorkspaceMode,
		workspaceHref
	} from '#lib/stores/workspaceMode.js';
	import { handleGlobalKeydown } from '#lib/shortcuts/globalShortcuts.js';
	import {
		closePane,
		goToPane,
		paneFolded,
		paneOpen,
		syncPaneToFold
	} from '#lib/stores/workspacePane.js';
	import { focusAnchor } from '#lib/shortcuts/focusAnchor.js';
	import { selectedMessage } from '#lib/stores/selectedMessage.js';
	import { pushToast } from '#lib/stores/toasts.js';
	import {
		finishPrintJob,
		printableSelection,
		printJob,
		printOpenMessage,
		type PrintJob
	} from '#lib/mail/printMessages.js';
	import {
		forwardMessage,
		goToInbox,
		replyToMessage,
		syncCurrentAccount
	} from '#lib/mail/actions.js';
	import { openAdjacentMessage } from '#lib/mail/adjacentMessage.js';
	import { remoteImageOffer } from '#lib/mail/remoteImageOffer.js';
	import {
		archiveMessage,
		deleteMessages,
		markMessagesSeen,
		toggleMessageFlag
	} from '#lib/mail/mailbox.js';
	import { loadSidebar } from '#lib/components/sidebar/loader.js';
	// Straight from the module, never the sidebar-shell barrel: the barrel
	// re-exports the component and would pull it out of its lazy chunk.
	import { SIDEBAR_PANE_FRAME } from '#lib/components/ui/sidebar-shell/frame.js';
	import { cn } from '#lib/utils.js';
	import BootErrorView from '#lib/components/boot/BootErrorView.svelte';
	import { bootFailureText, type BootFailureText } from '#lib/components/boot/bootFailureText.js';
	import BootLoadingView from '#lib/components/boot/BootLoadingView.svelte';
	import { resetUpdateStateForTests, showMockUpdateForTests } from '#lib/updates.js';
	import '../app.css';

	let { children } = $props();

	/*
	 * Lazy-loaded dialog components. Each is shown on a rare trigger (Ctrl+K
	 * palette, update prompts once per release, confirms on destructive
	 * actions), so keeping them out of the initial bundle measurably shrinks
	 * boot parse cost. Components are prefetched in onMount in parallel with
	 * bootstrap() — they typically land long before the user triggers them,
	 * because bootstrap takes 1-3 s while each dialog chunk is 5-30 KB.
	 */
	let CommandPaletteComp = $state<Component | null>(null);
	let ConfirmDialogComp = $state<Component | null>(null);
	let FolderNameDialogComp = $state<Component | null>(null);
	let UpdatePromptDialogComp = $state<Component | null>(null);
	let UpdateFailureDialogComp = $state<Component | null>(null);
	/*
	 * Loaded on the first print of ticked messages rather than prefetched: most
	 * sessions never print, and the sheet pulls in the message-body renderer.
	 */
	let PrintSheetComp = $state<Component<{ job: PrintJob; onDone: () => void }> | null>(null);
	$effect(() => {
		if (!$printJob || PrintSheetComp) return;

		void import('#lib/components/message-detail/MessagePrintSheet.svelte').then(
			(m) => (PrintSheetComp = m.default),
			abandonPrintJob
		);
	});

	/*
	 * Only the sheet's afterprint releases a print job. A sheet that never
	 * arrives — its chunk failed to load — or that throws while rendering would
	 * otherwise hold printInProgress for the rest of the session: the bulk bar
	 * stuck on "Preparing to print…" and every later print refused. Drop the job
	 * and say that nothing was printed.
	 */
	function abandonPrintJob(error: unknown): void {
		console.warn('[mail] the print sheet failed', error);
		finishPrintJob();
		pushToast($_('messages.printFailed'), { tone: 'error' });
	}

	/*
	 * Sidebar is loaded per active workspace (see ./components/sidebar/
	 * loader.ts). Only one is ever visible at a time; eager-loading all three
	 * pulled each sidebar's bits-ui + per-feature stores into the initial
	 * bundle even though only one ever renders.
	 */
	const sidebarPromise = $derived(loadSidebar(currentWorkspaceMode()));

	let diagnosticBusy = $state(false);
	let diagnosticError = $state<string | null>(null);
	/*
	 * The dump is the backend's, so it needs a session and a backend still
	 * running. A sidecar that stopped after boot leaves the session ready, and
	 * the error view that replaces the app would otherwise offer a dump from a
	 * process that is gone.
	 */
	const diagnosticUnavailable = $derived(
		$backendSidecarState.status === 'error' || $sessionState.status !== 'ready'
	);
	const diagnosticDisabled = $derived(diagnosticBusy || diagnosticUnavailable);

	/*
	 * Mirrored from document.title by the observer below, so the route keeps
	 * owning what it is called and the layout does not grow a second copy of
	 * that logic — the same reason the native window title is mirrored rather
	 * than recomputed. Empty until boot settles, hence the workspace fallback.
	 */
	let routeTitle = $state('');

	/*
	 * The aria-label for <main> in the ready state. It deliberately does NOT
	 * prefix with "Main content:" — screen readers append "main region" (or the
	 * localised equivalent) from role=main by themselves, so prefixing would
	 * duplicate it ("Main content: Settings, main region"). A landmark's label
	 * carries only the context, never the role name. Boot/error <main> elements
	 * have no label at all: their state is transitive and the generic landmark
	 * announcement is enough.
	 *
	 * Named after the route, not the workspace. Measured with NVDA while focus
	 * still landed on <main> itself: after switching folders, with the name
	 * fixed at the workspace name, the landing said just that, then began
	 * reading content — in split mode the empty reading-pane placeholder — so
	 * the folder was never announced at all and could only be had on demand
	 * via NVDA+T. Focus now lands on the page heading inside it (see
	 * focusLandingIfUnclaimed below); the name is still what a reader says on
	 * entering the landmark and what landmark navigation lists.
	 *
	 * The route title is taken whole. That used to need a strip: three settings
	 * pages titled themselves "{app.title} – {page}" while every other route
	 * prefixed the product name, so the landmark repeated what the window title
	 * already said and pushed the useful half to the end. The titles were made
	 * uniform instead, which is why nothing is trimmed here — a title that needs
	 * shortening is shortened where it is written.
	 */
	const mainLandmarkLabel = $derived(routeTitle || $_(`workspace.${currentWorkspaceMode()}`));

	/** What the boot failure screen says about a backend that stopped or never started. */
	function sidecarErrorText(error: Error): BootFailureText {
		return bootFailureText(error, $_, 'sidecar');
	}

	/** What the boot failure screen says: the first of the three that failed. */
	function bootErrorText(): BootFailureText {
		if ($bootState.phase === 'failed' && $bootState.error) {
			return bootFailureText($bootState.error, $_, 'boot');
		}
		if ($sessionState.status === 'error') return bootFailureText($sessionState.error, $_, 'boot');
		if ($accountsState.status === 'error') {
			return bootFailureText($accountsState.error, $_, 'boot');
		}
		return { message: '', detail: null };
	}

	/*
	 * Native OS window title (taskbar / Alt+Tab, and the name a screen reader
	 * reads when the window gains focus) tracks boot readiness: a "loading" title
	 * until the backend is up or boot fails, then the app name. The window is
	 * created with the loading title in Rust (src-tauri/src/lib.rs) so the very
	 * first focus — before the webview even hydrates — is already informative.
	 * document.title (the webview/route title) is handled separately by SvelteKit.
	 */
	/*
	 * Once booted the native title mirrors the route title instead of staying on
	 * the bare app name. NVDA+T — the "where am I?" command — reads the native
	 * title and nothing else, so an app name alone answered it with "in the
	 * app": the open message's subject reached the reader only on window focus,
	 * where the document title is read after it. Confirmed by listening, along
	 * with the cost: on Alt+Tab the subject is now spoken twice, once per
	 * channel, which the maintainer weighed and accepted for the orientation it
	 * buys (Outlook titles its message windows by subject too).
	 *
	 * Mirrored through an observer rather than recomputed here, because the
	 * route owns its title and the layout must not grow a second copy of that
	 * logic. A navigation hook would not do either: the message detail writes
	 * its title twice, the placeholder first and the subject once the body
	 * arrives. `document.head` is the observed node, not the <title> element —
	 * SvelteKit may swap the element itself, which would leave an observer
	 * bound to it silently watching a detached node.
	 */
	$effect(() => {
		const settled = $bootState.phase === 'ready' || $bootState.phase === 'failed';
		if (!settled) {
			setNativeWindowTitle($_('app.titleLoading'));
			return;
		}
		let last = '';
		const sync = () => {
			if (document.title && document.title !== last) {
				last = document.title;
				routeTitle = last;
				setNativeWindowTitle(last);
			}
		};
		sync();
		const observer = new MutationObserver(sync);
		observer.observe(document.head, { childList: true, characterData: true, subtree: true });
		return () => observer.disconnect();
	});

	/*
	 * Starting the sidecar, waiting for its session and checking its readiness
	 * are one step to the user, so they share one line. Named apart, they read
	 * the plumbing aloud ("backend", "session", "readiness") and cost a screen
	 * reader two more status changes on every start; which of them a slow start
	 * hangs in is still in the boot timings the diagnostics report carries. Idle
	 * is the same line, so the status region holds still when boot begins: the
	 * text it starts with and the text boot sets are one, so nothing is announced
	 * at that moment but what a retry pushes itself (`app.loadingApp`, see
	 * bootstrap).
	 *
	 * The folder list a start on `/` waits for says what `/` itself says while
	 * it waits, because it is the same wait, now spent on the boot screen
	 * (lib/mail/startFolder.ts).
	 */
	const bootPhaseTextKey = $derived.by(() => {
		switch ($bootState.phase) {
			case 'loading-client-config':
				return 'app.bootPhase.loadingClientConfig';
			case 'loading-accounts':
				return 'app.bootPhase.loadingAccounts';
			case 'loading-mail':
				return 'root.loadingMail';
			case 'failed':
				return 'app.bootFailed';
			case 'ready':
				return 'settings.about.connection.ready';
			case 'idle':
			case 'starting-sidecar':
			case 'waiting-for-session':
			case 'checking-readiness':
			default:
				return 'app.bootPhase.startingService';
		}
	});

	/*
	 * After every navigation (and after the initial load) we move focus to the
	 * new page's <h1> unless another element actively claimed it (autofocus,
	 * programmatic focus() in a component's onMount). Without this SvelteKit
	 * would leave focus on <body>, so a keyboard user would have to Tab through
	 * the entire AppRail + sidebar before reaching real content.
	 *
	 * The heading, not <main>. <main> is one element for the whole session —
	 * routes swap what is inside it — and a screen reader reading in browse mode
	 * usually has its cursor somewhere inside it already. Focus arriving on an
	 * element that contains the cursor does not move the cursor, so after
	 * Ctrl+2 both JAWS and NVDA carried on from the same spot in their buffer
	 * and read whatever the new page had put there: the contacts pagination, a
	 * date in the message list. DOM focus was on <main> every time, which is
	 * why no test saw it; measured over CDP in the running app and heard with
	 * both readers. A heading is new with every page, so the cursor cannot be
	 * in it yet, and it is where reading the page starts. `landingTarget` picks
	 * it and gives it tabindex=-1, so a page only has to have an <h1>; one
	 * without a rendered <h1> falls back to <main>.
	 *
	 * `requestAnimationFrame` waits for Svelte to commit the new DOM and
	 * for components to finish onMount — only then do we check
	 * `document.activeElement` so we don't steal focus from an autofocused
	 * input.
	 *
	 * Only in the shell. The boot and error views are not pages: whatever focus
	 * lands on in them is thrown away when boot ends (see shellShown below).
	 * Focus used to land on the boot screen's <main>, and NVDA, starting the
	 * installed build, heard the start out several times over (#1162): the
	 * <main> read whole when focus arrived, the same line again when the page
	 * finished loading and NVDA read the line under its cursor, and once boot
	 * was over, the document named a second time with the line under its
	 * cursor, as focus fell back to it from the <main> that had gone. Left on
	 * the document, the start is a page load like any other: NVDA names the
	 * document and reads the line at the top, which is the boot's status, and
	 * the status region says each phase after it.
	 */
	function focusLandingIfUnclaimed() {
		if (!shellShown) return;
		// A page that focuses once its data is in said so while it rendered.
		if (takeLandingClaim()) return;
		const active = document.activeElement;
		const isDefaultFocus =
			!active || active === document.body || active === document.documentElement;
		if (!isDefaultFocus) return;
		landingTarget()?.focus({ preventScroll: true });
	}

	afterNavigate(({ shallow, type }) => {
		if (shallow && type === 'goto') return;
		if (typeof window === 'undefined') return;
		// A folder or page picked in the folded pane closes it, as in Outlook,
		// and the page's heading then takes focus like after any navigation.
		closePane();
		requestAnimationFrame(focusLandingIfUnclaimed);
	});

	$effect(() => {
		syncPaneToFold($paneFolded);
	});

	/*
	 * Escape is the popup's while one is open: a dialog, menu or list the pane
	 * opened closes first, and the pane on the next press. The key can still
	 * reach the pane in that state, when it comes before the dialog has moved
	 * focus into itself, and then closed the two together.
	 */
	const PANE_POPUPS = '[role="dialog"], [role="alertdialog"], [role="menu"], [role="listbox"]';

	function handlePaneKeydown(event: KeyboardEvent) {
		if (!$paneFolded || !$paneOpen || event.key !== 'Escape' || event.defaultPrevented) return;
		if ([...document.querySelectorAll(PANE_POPUPS)].some((el) => el.checkVisibility())) return;
		event.preventDefault();
		closePane({ returnFocus: true });
	}

	/*
	 * The folded pane lies over the content, so focus that leaves it for the
	 * content would sit underneath (WCAG 2.4.11): close it when that happens.
	 * Only then. A dialog or menu the pane opens lives in a portal outside it
	 * and hands focus back to its trigger in the pane when it closes, the rail
	 * beside the pane is not covered by it, and focus going nowhere (another
	 * window) has not left it.
	 *
	 * Judged a frame later, where focus has settled, and by where it is rather
	 * than where it is not: an earlier "anywhere but a dialog" rule closed the
	 * pane under a dialog's trigger once in a while, when the dialog passed
	 * focus through a helper of its focus trap on the way in.
	 */
	function handlePaneFocusOut() {
		if (!$paneFolded || !$paneOpen) return;
		requestAnimationFrame(() => {
			if (document.activeElement?.closest('#main-content')) closePane();
		});
	}

	/*
	 * Whether the app itself is on screen, rather than the boot or an error
	 * view. Those carry their own `<main id="main-content">` and are replaced
	 * wholesale, with no navigation, when boot finishes or the backend stops, so
	 * the landing after the navigation that started the app is skipped while
	 * they show and made here instead, once the shell exists. Without it focus
	 * would stay on `<body>`, and a keyboard user would have the whole rail and
	 * pane to Tab through. The same goes for the shell coming back after the
	 * backend recovered: the error view it replaces had no focus worth keeping.
	 */
	const shellShown = $derived(
		$backendSidecarState.status !== 'error' &&
			$bootState.phase === 'ready' &&
			$sessionState.status === 'ready' &&
			$accountsState.status === 'ready'
	);

	$effect(() => {
		if (!shellShown) return;
		requestAnimationFrame(focusLandingIfUnclaimed);
	});

	onMount(() => {
		const cleanupTheme = initThemeSideEffects();
		const cleanupTextSize = initTextSizeSideEffects();
		const cleanupErrorReporting = initErrorReporting();

		/*
		 * After an automatic sidecar restart the backend returns on a new port
		 * with a new handshake key; re-handshake so requests / SSE stop hitting
		 * the dead old port (see lib/backend/sidecarRecovery.ts).
		 */
		const stopSidecarAutoRestartWatch = watchSidecarAutoRestart();
		const removeFileDropGuard = installFileDropGuard();
		const removeFileDialogFocus = installFileDialogFocus();
		const removeCurrentPageLinkGuard = installCurrentPageLinkGuard();
		const removeExternalLinkHandler = installExternalLinkHandler();

		const exposeE2E = window.localStorage.getItem('mail.e2e') === '1';
		if (exposeE2E) {
			window.__MAIL_E2E__ = {
				openPalette,
				reportClientError,
				resetClientErrorReportingForTests,
				showMockUpdateForTests,
				resetUpdateStateForTests
			};
		}
		// i18n is initialised eagerly at module import (see lib/i18n/index.ts —
		// messages are bundled via import.meta.glob({ eager: true }), so `$_`
		// works synchronously from the first render). No await needed here.
		bootstrap().catch(() => {});

		/*
		 * Prefetch lazy dialog chunks in parallel with bootstrap. Bootstrap takes
		 * 1-3 s while each chunk is small, so by the time the user can trigger
		 * any of these (post-boot), the component is already resolved.
		 */
		void import('#lib/components/CommandPalette.svelte').then(
			(m) => (CommandPaletteComp = m.default as Component)
		);

		void import('#lib/components/ConfirmDialog.svelte').then(
			(m) => (ConfirmDialogComp = m.default as Component)
		);
		void import('#lib/components/FolderNameDialog.svelte').then(
			(m) => (FolderNameDialogComp = m.default as Component)
		);
		void import('#lib/components/UpdatePromptDialog.svelte').then(
			(m) => (UpdatePromptDialogComp = m.default as Component)
		);
		void import('#lib/components/UpdateFailureDialog.svelte').then(
			(m) => (UpdateFailureDialogComp = m.default as Component)
		);

		return () => {
			if (window.__MAIL_E2E__) {
				delete window.__MAIL_E2E__;
			}
			stopSidecarAutoRestartWatch();
			removeFileDropGuard();
			removeFileDialogFocus();
			removeCurrentPageLinkGuard();
			removeExternalLinkHandler();
			cleanupErrorReporting();
			cleanupTheme();
			cleanupTextSize();
		};
	});

	async function retryBootstrap() {
		try {
			diagnosticError = null;
			await bootstrap({ force: true, restartSidecar: $backendSidecarState.status === 'error' });
		} catch {
			// Error state is exposed by the session/accounts stores rendered below.
		}
	}

	async function restartBootstrap() {
		try {
			diagnosticError = null;
			await bootstrap({ force: true, restartSidecar: true });
		} catch {
			// Error state is exposed by the boot/session/accounts stores rendered below.
		}
	}

	async function handleDownloadDiagnosticDump() {
		if (diagnosticBusy || diagnosticUnavailable) return;
		diagnosticBusy = true;
		diagnosticError = null;
		try {
			const { blob, filename } = await downloadDiagnosticDump();
			saveBlobAsFile(blob, filename);
		} catch (err) {
			diagnosticError = toErrorMessage(err);
		} finally {
			diagnosticBusy = false;
		}
	}

	async function goToWorkspace(mode: WorkspaceMode) {
		await goto(workspaceHref(mode));
	}

	async function goToCompose() {
		await goto(resolve('compose'));
	}

	async function goToNewContact() {
		// No account guard: the address book is application-wide, so a new
		// contact can be written before any mailbox is set up.
		const params = new SvelteURLSearchParams(page.url.search);
		params.set('create', '1');
		const query = params.toString();
		await goto(`${resolve('contacts')}${query ? `?${query}` : ''}`);
	}

	async function goToPrimaryNewAction() {
		if (currentWorkspaceMode() === 'contacts') {
			await goToNewContact();
			return;
		}
		await goToCompose();
	}

	/*
	 * A message is "open" when the route carries a stableId segment, i.e.
	 * /mail/[accountId]/[folderName]/[stableId] — five segments once split on
	 * "/". The message-action shortcuts apply only there, not when a row is
	 * merely focused in the list.
	 */
	function isOpenMessageRoute(pathname: string): boolean {
		return pathname.startsWith('/mail/') && pathname.split('/').length >= 5;
	}

	function runOnOpenMessage(action: (stableId: string) => unknown): void {
		const stableId = $selectedMessage?.stableId;
		if (stableId) void action(stableId);
	}

	function handleGlobalKeydownWired(event: KeyboardEvent) {
		handleGlobalKeydown(event, {
			openPalette,
			isPaletteOpen: () => $paletteOpen,
			goToPrimaryNewAction,
			goToWorkspace,
			goToInbox,
			goToPane,
			syncMail: syncCurrentAccount,
			isMessageOpen: () =>
				Boolean($selectedMessage?.stableId) && isOpenMessageRoute(page.url.pathname),
			reply: () => runOnOpenMessage((id) => replyToMessage(id, false)),
			replyAll: () => runOnOpenMessage((id) => replyToMessage(id, true)),
			forward: () => runOnOpenMessage((id) => forwardMessage(id)),
			toggleFlag: () => runOnOpenMessage((id) => toggleMessageFlag(id)),
			setSeen: (seen) => runOnOpenMessage((id) => markMessagesSeen([id], seen)),
			deleteMessage: () => runOnOpenMessage((id) => deleteMessages([id])),
			archiveMessage: () => runOnOpenMessage((id) => archiveMessage(id)),
			openAdjacentMessage: (direction) => void openAdjacentMessage(direction),
			printOpenMessage,
			announceNothingToPrint: () => pushToast($_('detail.nothingToPrint'), { tone: 'info' }),
			// With nothing blocked the key still answers: a press that does nothing
			// and says nothing leaves a screen-reader user unsure it landed.
			goToRemoteImageOffer: () => {
				if ($remoteImageOffer) $remoteImageOffer.focus();
				else pushToast($_('detail.remoteImages.noneBlocked'), { tone: 'info' });
			},
			// The reading pane's root carries data-print="document"; focus in the
			// body frame reports the iframe element, which sits inside it. A menu
			// opened from the message toolbar lives in a portal, so it counts
			// where its trigger is.
			isFocusInOpenMessage: () =>
				focusAnchor(document.activeElement)?.closest('[data-print="document"]') != null,
			hasPrintableSelection: () => $printableSelection !== null,
			printSelection: () => void $printableSelection?.print()
		});
	}
</script>

<svelte:head><title>{$_('app.title')}</title></svelte:head>
<svelte:window onkeydown={handleGlobalKeydownWired} />
<!--
	Mounted at the root, outside every {#if}, so the screen-reader live regions
	exist from the first render and never remount across i18n / boot transitions.
-->
<LiveAnnouncer />

<div class="flex h-screen flex-col bg-background text-foreground antialiased">
	<!--
		The skip links come with the shell: they skip its rail and pane, which the
		boot and error views do not have, and the shortcuts page cannot open
		before boot is over. They also stay out of what a screen reader reads at
		the start. Focus is left on the document while the app boots, so NVDA
		reads the line at the top of the page when the page loads, and that line
		has to be the boot's status rather than a link (#1162).
	-->
	{#if shellShown}
		<a href="#main-content" class="sr-only-focusable">{$_('app.skipToMain')}</a>

		<a href={resolve('settings/shortcuts')} class="sr-only-focusable">
			{$_('app.skipToShortcuts')}
		</a>
	{/if}

	<div class="flex flex-1 overflow-hidden bg-muted/30">
		{#if $backendSidecarState.status === 'error'}
			{const sidecarError = $derived(sidecarErrorText($backendSidecarState.error))}
			<BootErrorView
				errorMessage={sidecarError.message}
				errorDetail={sidecarError.detail}
				onRetry={retryBootstrap}
				onRestart={restartBootstrap}
				onDownloadDiagnostic={handleDownloadDiagnosticDump}
				{diagnosticBusy}
				{diagnosticDisabled}
				{diagnosticError}
				{diagnosticUnavailable}
			/>
		{:else if shellShown}
			<AppRail />
			{#if $paneFolded && $paneOpen}
				<!--
					Click-away for the pointer, over the content and not the rail, so
					the toggle stays clickable. Hidden from assistive technology:
					Escape and leaving the pane with Tab close it from the keyboard.
				-->
				<div
					class="fixed inset-y-0 right-0 left-16 z-30 bg-black/40"
					aria-hidden="true"
					data-print="chrome"
					onclick={() => closePane({ returnFocus: true })}
				></div>
			{/if}
			<!--
				Docked, `contents`, so the wrapper adds no box to the flex row and
				only carries data-print across the three branches of the lazy
				sidebar. Folded, in a narrow window or by the user's choice
				(stores/workspacePane.ts), it is the folded pane instead: out of
				the row, over the content when open, and `hidden` when not, which
				also takes it out of the tab order and the landmark list until the
				toggle or Ctrl+Y brings it back.
			-->
			<!-- svelte-ignore a11y_no_static_element_interactions (the wrapper only hears Escape and focus leaving the pane, both bubbling from the controls inside; nothing here is activated) -->
			<div
				class={$paneFolded ? 'fixed inset-y-0 left-16 z-40 flex shadow-2xl' : 'contents'}
				hidden={$paneFolded && !$paneOpen}
				data-print="chrome"
				onkeydown={handlePaneKeydown}
				onfocusout={handlePaneFocusOut}
			>
				{#await sidebarPromise}
					<!--
					Holds the pane's slot open at its real width while the lazy chunk
					loads. Not decoration: the sidebar sits left of <main>, so an empty
					slot renders the whole content area a pane-width too far left and
					then slides it right the instant the chunk lands — visible as a jump
					on every cold start and every workspace switch, and the cause of a
					flaky e2e click (see ui/sidebar-shell/frame.ts). Nothing inside it,
					so a screen reader has nothing to announce and nothing to leave
					behind; the real pane replaces it in the same slot.
				-->
					<div class={SIDEBAR_PANE_FRAME} aria-hidden="true"></div>
				{:then sidebarMod}
					{const Sidebar = $derived(sidebarMod.default)}
					<Sidebar />
				{:catch}
					<!--
					A lazy sidebar chunk failed to load (corrupt/missing bundle on a
					desktop install). Render a visible, screen-reader-announced
					message in the sidebar slot instead of silently dropping the
					primary navigation. The loader (sidebar/loader.ts) evicts the
					failed chunk from its cache, so navigating away and back retries.
				-->
					<div
						class={cn(SIDEBAR_PANE_FRAME, 'gap-2 px-3 py-4 text-sm text-muted-foreground')}
						role="alert"
					>
						{$_('app.sidebarLoadFailed')}
					</div>
				{/await}
			</div>
			<main
				id="main-content"
				tabindex="-1"
				aria-label={mainLandmarkLabel}
				class="flex flex-1 flex-col overflow-hidden bg-background"
			>
				{@render children()}
			</main>
		{:else if $bootState.phase === 'failed' || $sessionState.status === 'error' || $accountsState.status === 'error'}
			{const bootError = $derived(bootErrorText())}
			<BootErrorView
				errorMessage={bootError.message}
				errorDetail={bootError.detail}
				onRetry={retryBootstrap}
				onRestart={restartBootstrap}
				onDownloadDiagnostic={handleDownloadDiagnosticDump}
				{diagnosticBusy}
				{diagnosticDisabled}
				{diagnosticError}
				{diagnosticUnavailable}
			/>
		{:else}
			<BootLoadingView
				statusKey={bootPhaseTextKey}
				slowLevel={$bootState.slowLevel}
				onRetry={retryBootstrap}
				onRestart={restartBootstrap}
				onDownloadDiagnostic={handleDownloadDiagnosticDump}
				{diagnosticBusy}
				{diagnosticDisabled}
				{diagnosticError}
				{diagnosticUnavailable}
			/>
		{/if}
	</div>

	<ToastRegion />
	{#if CommandPaletteComp}
		<CommandPaletteComp />
	{/if}
	{#if UpdatePromptDialogComp}
		<UpdatePromptDialogComp />
	{/if}
	{#if UpdateFailureDialogComp}
		<UpdateFailureDialogComp />
	{/if}
	{#if ConfirmDialogComp}
		<ConfirmDialogComp />
	{/if}
	{#if FolderNameDialogComp}
		<FolderNameDialogComp />
	{/if}
	{#if $printJob && PrintSheetComp}
		<svelte:boundary onerror={abandonPrintJob}>
			{#key $printJob.id}
				<PrintSheetComp job={$printJob} onDone={finishPrintJob} />
			{/key}
		</svelte:boundary>
	{/if}
</div>

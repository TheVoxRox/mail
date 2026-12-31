import { http, HttpResponse } from 'msw';
import {
	conversationsOf,
	draftToSummary,
	fixtureState,
	forwardFor,
	getFolderMessages,
	incrementFolderUnreadCount,
	listPage,
	moveMessageToFolder,
	plainBodyFor,
	remoteImageFlagsFor,
	removeMessageEverywhere,
	replaceFolderMessages,
	replyFor,
	threadOf,
	upsertAccount,
	upsertContact
} from './fixtures.js';
import { openSyncStream } from './sse-bridge.js';
import type {
	CreateFolderRequest,
	DeleteFolderRequest,
	EmptyFolderRequest,
	RenameFolderRequest
} from '#lib/api/generated.js';
import type {
	AccountConnectionTestRequest,
	AccountCreateRequest,
	AccountUpdateRequest,
	BulkContactCreateRequest,
	BulkContactDeleteRequest,
	ContactCreateRequest,
	ContactEmailRequest,
	ContactLabelAssignmentRequest,
	ContactLabelCreateRequest,
	ContactLabelResponse,
	ContactLabelUpdateRequest,
	ContactMergeRequest,
	ContactResponse,
	ContactUpdateRequest,
	DraftRequest,
	FolderResponse,
	MailFlagType,
	MailRequest,
	MoveRequest,
	PagedResponse
} from '#lib/types.js';

type MockResponse = Response;

/** Mirrors CorrespondentService.ROBOT_LOCAL_PARTS on the backend. */
const ROBOT_LOCAL_PARTS = new Set([
	'no-reply',
	'noreply',
	'donotreply',
	'do-not-reply',
	'bounce',
	'bounces',
	'mailer-daemon',
	'postmaster'
]);

function problem(status: number, detail: string, errorCode: string): MockResponse {
	return HttpResponse.json(
		{
			type: `https://example.test/errors/${errorCode.toLowerCase()}`,
			title: detail,
			status,
			detail,
			instance: '/api/v1',
			errorCode,
			timestamp: new Date().toISOString()
		},
		{ status }
	);
}

function accepted(): MockResponse {
	return new HttpResponse(null, { status: 202 });
}

let sendSequence = 0;

/** 202 for the async send endpoints: returns a sendId and records it so the SSE bridge can echo the outcome. */
function acceptedSend(accountId: number): MockResponse {
	const sendId = `e2e-send-${++sendSequence}`;
	fixtureState.lastSendId = sendId;
	fixtureState.lastSendAccountId = accountId;
	return HttpResponse.json({ sendId }, { status: 202 });
}

function noContent(): MockResponse {
	return new HttpResponse(null, { status: 204 });
}

function decodeSegment(value: string | undefined): string {
	return decodeURIComponent(value ?? '');
}

function requireApiKey(request: Request): MockResponse | null {
	const url = new URL(request.url);
	if (request.headers.has('X-API-KEY') || url.searchParams.has('apiKey')) {
		return null;
	}
	return problem(401, 'Chybějící nebo neplatný X-API-KEY.', 'UNAUTHORIZED');
}

function findAccount(id: number) {
	return fixtureState.accounts.find((account) => account.id === id);
}

function validateAccountPayload(
	body: AccountCreateRequest | AccountUpdateRequest | AccountConnectionTestRequest,
	method: 'POST' | 'PUT',
	accountId?: number
): MockResponse | null {
	const hasImap = body.imap != null;
	const hasSmtp = body.smtp != null;
	const providerId = body.providerId ?? null;
	const hasProvider = providerId != null;

	if (body.email != null) {
		const normalizedEmail = body.email.trim().toLowerCase();
		const duplicate = fixtureState.accounts.some(
			(account) =>
				account.id !== accountId && account.email.trim().toLowerCase() === normalizedEmail
		);
		if (duplicate) return problem(409, 'Účet s tímto e-mailem už existuje.', 'ACCOUNT_EXISTS');
	}

	if (hasProvider && (hasImap || hasSmtp)) {
		return problem(
			400,
			'Vyberte buď poskytovatele, nebo vyplňte celé vlastní nastavení serverů, ne obojí.',
			'ACCOUNT_XOR'
		);
	}

	if (!hasProvider && !hasImap && !hasSmtp) {
		return problem(
			400,
			'Vyberte buď poskytovatele, nebo vyplňte celé vlastní nastavení serverů, ne obojí.',
			'ACCOUNT_CONFIG_REQUIRED'
		);
	}

	if (!hasProvider && hasImap !== hasSmtp) {
		return problem(
			400,
			'Vlastní konfigurace musí obsahovat IMAP i SMTP.',
			'ACCOUNT_CUSTOM_INCOMPLETE'
		);
	}

	if (hasProvider && !fixtureState.providers.some((provider) => provider.id === providerId)) {
		return problem(404, 'Provider nenalezen.', 'PROVIDER_NOT_FOUND');
	}

	return null;
}

let vCardExportDelayMs = 0;
let failNextVCardExport = false;
let failNextHistoryForget = false;
let readinessDelayMs = 0;
let flagResponsesHeld = false;
const heldFlagResponses: (() => void)[] = [];
let mergeResponsesHeld = false;
const heldMergeResponses: (() => void)[] = [];
let readinessFailures = 0;
let folderAuthFailure = false;
let reauthRequired = false;
let connectionTestAuthFailure = false;
let mailPageSizeOverride: number | null = null;
let mailListingDepthOverride: number | null = null;
let contactsLegacyShape = false;
let contactsBrokenRow = false;

export function setVCardExportDelayMs(delayMs: number): void {
	vCardExportDelayMs = Math.max(0, delayMs);
}

export function failNextVCardExportOnce(): void {
	failNextVCardExport = true;
}

export function failNextHistoryForgetOnce(): void {
	failNextHistoryForget = true;
}

export function setReadinessDelayMs(delayMs: number): void {
	readinessDelayMs = Math.max(0, delayMs);
}

/**
 * Holds every answer to a flag change until {@link releaseFlagResponses}, the
 * fixture's stand-in for a backend busy with something else. The change itself
 * is applied when the request arrives, as a server handling them in arrival
 * order would; only the answer waits.
 *
 * A gate rather than a delay because what a test needs is for its keystroke to
 * be *inside* that window, and a wall-clock delay only makes that likely — on a
 * loaded machine the window closed first and the test measured the case it was
 * not written for.
 */
export function holdFlagResponses(): void {
	flagResponsesHeld = true;
}

/** Lets every held flag answer through, and stops holding new ones. */
export function releaseFlagResponses(): void {
	flagResponsesHeld = false;
	for (const release of heldFlagResponses.splice(0)) release();
}

/**
 * Holds every answer to a contact merge until {@link releaseMergeResponses},
 * on the terms of {@link holdFlagResponses}: the merge is applied when the
 * request arrives and only the answer waits, so a test can press keys while
 * the merge dialog is busy.
 */
export function holdMergeResponses(): void {
	mergeResponsesHeld = true;
}

/** Lets every held merge answer through, and stops holding new ones. */
export function releaseMergeResponses(): void {
	mergeResponsesHeld = false;
	for (const release of heldMergeResponses.splice(0)) release();
}

export function setReadinessFailures(count: number): void {
	readinessFailures = Math.max(0, count);
}

export function setFolderAuthFailure(enabled: boolean): void {
	folderAuthFailure = enabled;
}

/**
 * Fails every request for data while set, so each screen shows its own error
 * state. 'bare' answers 500 with no body, the shape whose text reached the
 * screen as "API error 500: …" before #929; 'network' fails the request
 * itself, which reached it as "Failed to fetch". What the app needs to start
 * (client config, readiness, the notification stream, sign-in and the list of
 * accounts, which bootstrap loads) answers as usual, or every screen would show
 * the boot failure instead: measured, it did, before the account list was let
 * through.
 */
let dataFailure: 'bare' | 'network' | null = null;
const STARTUP_SEGMENTS = new Set(['client-config', 'system', 'notifications', 'auth']);

export function setDataFailure(mode: 'bare' | 'network' | null): void {
	dataFailure = mode;
}

function failsForData(method: string, segments: string[]): boolean {
	if (!dataFailure || STARTUP_SEGMENTS.has(segments[0] ?? '')) return false;
	return !(segments[0] === 'accounts' && segments.length === 1 && method === 'GET');
}

/**
 * Answers what needs the mail server — the folder list and a sync — the way
 * the backend does for an account flagged to sign in again
 * (ImapConnectionManager#requireUsableAccount).
 */
export function setReauthRequired(enabled: boolean): void {
	reauthRequired = enabled;
}

function reauthProblem(accountId: number): MockResponse {
	const email = findAccount(accountId)?.email ?? '';
	return problem(
		401,
		`Přihlášení k účtu ${email} už neplatí. Dokud se znovu nepřihlásíte, nová pošta z něj nechodí. Tlačítko Znovu přihlásit najdete v Nastavení, Účty.`,
		'MAIL_ACCOUNT_REQUIRES_REAUTH'
	);
}

/** Makes the pre-create IMAP/SMTP probe reject the credentials. */
export function setConnectionTestAuthFailure(enabled: boolean): void {
	connectionTestAuthFailure = enabled;
}

/*
 * Shrinks `mailDefaultPageSize` in the client-config response (driven by the
 * `mail.e2e.mailPageSize` localStorage flag). The fixture set is exactly one
 * default page (25 messages), so pagination behaviour — page announcements,
 * pager buttons — is untestable without a smaller page size.
 */
export function setMailPageSize(size: number | null): void {
	mailPageSizeOverride = size && size > 0 ? size : null;
}

/*
 * Cuts the folder listing at a depth (driven by the `mail.e2e.mailListingDepth`
 * localStorage flag), the way the backend cuts a folder past its local window
 * (B1-9): the total stays the folder's, the pages stop at the depth, and the
 * last of them says older mail is on the server only. The fixture folder holds
 * 25 messages, so the cut is untestable without a smaller depth.
 */
export function setMailListingDepth(depth: number | null): void {
	mailListingDepthOverride = depth && depth > 0 ? depth : null;
}

function windowedListing<T>(listing: PagedResponse<T>): PagedResponse<T> {
	if (mailListingDepthOverride === null) return listing;
	const browsable = Math.min(listing.totalElements, mailListingDepthOverride);
	const totalPages = Math.max(1, Math.ceil(browsable / listing.size));
	return {
		...listing,
		totalPages,
		last: listing.page >= totalPages - 1,
		olderOnServer: listing.totalElements > mailListingDepthOverride
	};
}

/**
 * Answers the contact endpoints the way a backend built before user-defined
 * contact labels did: rows without a `labels` key, the pre-labels counts shape
 * and no `/contact-labels` endpoint. This is the drift #252 came from — a
 * sidecar older than the frontend it was running under — and the shape the
 * mocks otherwise never produce, because they always serve today's contract.
 */
export function setContactsLegacyShape(enabled: boolean): void {
	contactsLegacyShape = enabled;
}

/**
 * Serves contacts whose `name` is an object where the UI expects a string: the
 * renderer calls a string method on it and throws mid-render. Stands in for
 * the class of drift no defaulting normaliser can repair — a field whose type
 * changed — so the boundary around the list has a real failure to catch.
 */
export function setContactsBrokenRow(enabled: boolean): void {
	contactsBrokenRow = enabled;
}

function contactListResponse(page: PagedResponse<ContactResponse>): MockResponse {
	if (contactsBrokenRow) {
		return HttpResponse.json({
			...page,
			content: page.content.map((contact) => ({ ...contact, name: { given: contact.name } }))
		});
	}
	if (contactsLegacyShape) {
		return HttpResponse.json({
			...page,
			content: page.content.map(({ labels: _labels, ...rest }) => rest)
		});
	}
	return HttpResponse.json(page);
}

function vCardExportResponse(contacts: ContactResponse[]): MockResponse {
	const lines: string[] = [];
	for (const contact of contacts) {
		const fullName = [contact.name, contact.surname].filter(Boolean).join(' ');
		lines.push('BEGIN:VCARD', 'VERSION:4.0');
		if (fullName) lines.push(`FN:${fullName}`);
		for (const email of contact.emails) {
			const params = email.primary ? ';PREF=1' : '';
			lines.push(`EMAIL${params}:${email.email}`);
		}
		lines.push('END:VCARD');
	}
	return new HttpResponse(lines.join('\r\n'), {
		status: 200,
		headers: {
			'Content-Type': 'text/vcard; charset=utf-8',
			'Content-Disposition': `attachment; filename="contacts.vcf"`
		}
	});
}

function accountRoutes(
	method: string,
	segments: string[],
	request: Request
): Promise<MockResponse> | MockResponse | null {
	if (segments[0] !== 'accounts') return null;

	if (segments.length === 1) {
		if (method === 'GET') return HttpResponse.json(fixtureState.accounts);
		if (method === 'POST') {
			return request.json().then((body) => {
				const requestBody = body as AccountCreateRequest;
				const validationError = validateAccountPayload(requestBody, 'POST');
				return validationError ?? HttpResponse.json(upsertAccount(requestBody), { status: 201 });
			});
		}
	}

	if (segments[1] === 'test-connection' && method === 'POST') {
		return request.json().then((body) => {
			const requestBody = body as AccountConnectionTestRequest;
			/*
			 * Probing an existing account resends its own e-mail; passing the id
			 * exempts it from the duplicate check, the way the real backend does —
			 * AccountConnectionTestService only resolves credentials and dials out,
			 * it never asks whether the address is already taken.
			 */
			const validationError = validateAccountPayload(
				requestBody,
				'POST',
				requestBody.accountId ?? undefined
			);
			if (connectionTestAuthFailure) {
				return (
					validationError ??
					problem(401, 'Chybné přihlašovací údaje k e-mailu.', 'MAIL_AUTHENTICATION_FAILED')
				);
			}
			return (
				validationError ??
				HttpResponse.json({
					imapOk: true,
					smtpOk: true,
					message: 'Připojení k serverům pro příjem i odesílání pošty je ověřené.'
				})
			);
		});
	}

	if (segments[1] === 'providers') {
		if (segments[2] === 'resolve') {
			const email = new URL(request.url).searchParams.get('email') ?? '';
			const domain = email.split('@')[1]?.toLowerCase() ?? '';
			const provider =
				fixtureState.providers.find((item) =>
					item.domains
						.split(',')
						.map((value) => value.trim().toLowerCase())
						.includes(domain)
				) ?? null;
			return provider
				? HttpResponse.json(provider)
				: problem(404, 'Provider nenalezen.', 'PROVIDER_NOT_FOUND');
		}
		// Nothing else lives under /providers; any other path is the mock's own 404.
		return segments.length === 2 ? HttpResponse.json(fixtureState.providers) : null;
	}

	const accountId = Number(segments[1]);
	if (!Number.isInteger(accountId)) return problem(400, 'Neplatné ID účtu.', 'INVALID_ACCOUNT_ID');

	if (segments.length === 2) {
		const account = findAccount(accountId);
		if (!account && method !== 'POST') return problem(404, 'Účet nenalezen.', 'ACCOUNT_NOT_FOUND');
		if (method === 'GET') return HttpResponse.json(account);
		if (method === 'DELETE') {
			fixtureState.accounts = fixtureState.accounts.filter((item) => item.id !== accountId);
			return noContent();
		}
		if (method === 'PUT') {
			return request.json().then((body) => {
				const requestBody = body as AccountUpdateRequest;
				const validationError = validateAccountPayload(requestBody, 'PUT', accountId);
				return validationError ?? HttpResponse.json(upsertAccount(requestBody, accountId));
			});
		}
	}

	/*
	 * Emptying the trash or the junk folder (#1078). The fixtures carry no UIDs,
	 * so the bounds are stand-ins: the preview counts the folder, and the empty
	 * removes what it holds. Any other folder is refused as the backend refuses
	 * it.
	 */
	if (segments[2] === 'folders' && segments[3]?.startsWith('empty')) {
		const respond = (folderRef: string): MockResponse => {
			const folder = (fixtureState.foldersByAccount[accountId] ?? []).find(
				(item) => item.folderRef === folderRef
			);
			if (folder?.role !== 'TRASH' && folder?.role !== 'JUNK') {
				return problem(400, 'Vyprázdnit lze jen Koš a složku Spam.', 'VALIDATION_ERROR');
			}
			const messages = getFolderMessages(accountId, folderRef);
			if (method === 'GET') {
				return HttpResponse.json({
					messageCount: messages.length,
					uidValidity: 1,
					uidNext: messages.length + 1
				});
			}
			for (const message of messages) removeMessageEverywhere(message.stableId);
			replaceFolderMessages(accountId, folderRef, []);
			return HttpResponse.json({ removed: messages.length, unreadCount: 0, refusedLeft: 0 });
		};
		if (segments[3] === 'empty-preview' && method === 'GET') {
			return respond(new URL(request.url).searchParams.get('folderRef') ?? '');
		}
		if (segments[3] === 'empty' && method === 'POST') {
			return request.json().then((body) => respond((body as EmptyFolderRequest).folderRef));
		}
	}

	/*
	 * Creating, renaming and deleting a folder (#973), with the slash as the
	 * hierarchy delimiter. The refusals are the backend's: a folder with a role,
	 * a name that is taken, a folder with subfolders.
	 */
	if (segments[2] === 'folders' && (method === 'POST' || segments[3] === 'delete-preview')) {
		const all = fixtureState.foldersByAccount[accountId] ?? [];
		const own = (folderRef: string): MockResponse | null => {
			const folder = all.find((item) => item.folderRef === folderRef);
			if (!folder) return problem(404, 'Složka na serveru není.', 'RESOURCE_NOT_FOUND');
			return folder.role === 'USER'
				? null
				: problem(400, 'Systémovou složku nejde přejmenovat ani smazat.', 'VALIDATION_ERROR');
		};
		const taken = (folderRef: string, except?: string): MockResponse | null =>
			all.some(
				(item) =>
					item.folderRef !== except && item.folderRef.toLowerCase() === folderRef.toLowerCase()
			)
				? problem(400, 'Složka s tímto názvem tu už je.', 'VALIDATION_ERROR')
				: null;
		const undeletable = (folderRef: string): MockResponse | null =>
			own(folderRef) ??
			(all.some((item) => item.parentRef === folderRef)
				? problem(400, 'Složka má podsložky. Smažte nejdřív je.', 'VALIDATION_ERROR')
				: null);

		if (segments.length === 3) {
			return request.json().then((body) => {
				const { name, parentRef } = body as CreateFolderRequest;
				const folderRef = parentRef ? `${parentRef}/${name}` : name;
				const refused = taken(folderRef);
				if (refused) return refused;
				const created: FolderResponse = {
					displayName: name,
					folderRef,
					unreadCount: 0,
					role: 'USER',
					parentRef: parentRef ?? null
				};
				fixtureState.foldersByAccount[accountId] = [...all, created];
				return HttpResponse.json(created, { status: 201 });
			});
		}
		if (segments[3] === 'rename') {
			return request.json().then((body) => {
				const { folderRef, name } = body as RenameFolderRequest;
				const renamedRef = folderRef.slice(0, folderRef.lastIndexOf('/') + 1) + name;
				const refused = own(folderRef) ?? taken(renamedRef, folderRef);
				if (refused) return refused;
				const moved = (ref: string): string =>
					ref === folderRef || ref.startsWith(`${folderRef}/`)
						? renamedRef + ref.slice(folderRef.length)
						: ref;
				fixtureState.foldersByAccount[accountId] = all.map((item) => ({
					...item,
					displayName: item.folderRef === folderRef ? name : item.displayName,
					folderRef: moved(item.folderRef),
					parentRef: item.parentRef == null ? null : moved(item.parentRef)
				}));
				for (const { folderRef: ref } of all) {
					if (moved(ref) === ref) continue;
					replaceFolderMessages(accountId, moved(ref), getFolderMessages(accountId, ref));
					replaceFolderMessages(accountId, ref, []);
				}
				return HttpResponse.json(
					fixtureState.foldersByAccount[accountId].find((item) => item.folderRef === renamedRef)
				);
			});
		}
		if (segments[3] === 'delete-preview') {
			const folderRef = new URL(request.url).searchParams.get('folderRef') ?? '';
			const messageCount = getFolderMessages(accountId, folderRef).length;
			return (
				undeletable(folderRef) ??
				HttpResponse.json({
					messageCount,
					uidValidity: 1,
					uidNext: messageCount + 1,
					messagesKept: false
				})
			);
		}
		if (segments[3] === 'delete') {
			return request.json().then((body) => {
				const { folderRef } = body as DeleteFolderRequest;
				const refused = undeletable(folderRef);
				if (refused) return refused;
				for (const message of getFolderMessages(accountId, folderRef)) {
					removeMessageEverywhere(message.stableId);
				}
				fixtureState.foldersByAccount[accountId] = all.filter(
					(item) => item.folderRef !== folderRef
				);
				return noContent();
			});
		}
	}

	if (segments[2] === 'folders' && method === 'GET') {
		if (reauthRequired) return reauthProblem(accountId);
		if (folderAuthFailure) {
			return problem(
				401,
				'Autorizace u Google vypršela nebo byla zrušena.',
				'MAIL_AUTHENTICATION_FAILED'
			);
		}
		return HttpResponse.json(fixtureState.foldersByAccount[accountId] ?? []);
	}

	if (segments[2] === 'drafts') {
		if (method === 'GET')
			return HttpResponse.json(
				listPage(fixtureState.draftsByAccount[accountId] ?? [], new URL(request.url))
			);
		if (method === 'POST' && segments[4] === 'send') {
			// POST /accounts/{id}/drafts/{stableId}/send — async draft send (no body).
			// Mirrors verifyDraftForSend: a stableId that is not a draft of this
			// account is rejected up front instead of blindly accepting.
			const stableId = decodeSegment(segments[3]);
			const draft = (fixtureState.draftsByAccount[accountId] ?? []).find(
				(item) => item.stableId === stableId
			);
			if (!draft) {
				return problem(404, 'Koncept nenalezen.', 'MESSAGE_NOT_FOUND');
			}
			// The backend hard-deletes the sent draft only after delivery.
			fixtureState.lastSendSupersedesDraftId = stableId;
			fixtureState.lastSendMailRequest = null;
			return acceptedSend(accountId);
		}
		if (method === 'POST') {
			return request.json().then((body) => {
				const draft = body as DraftRequest;
				if (draft.subject === '__FAIL_DRAFT__') {
					return problem(500, 'Koncept se nepodařilo uložit.', 'DRAFT_SAVE_FAILED');
				}
				const summary = draftToSummary(
					accountId,
					draft,
					new URL(request.url).searchParams.get('replaces')
				);
				// B1 contract: the 202 carries the stableId the draft persists under.
				return HttpResponse.json({ stableId: summary.stableId }, { status: 202 });
			});
		}
	}

	return null;
}

/**
 * `/contact-labels` — CRUD plus bulk assignment. The name
 * uniqueness and the 409 are modelled because the label dialog's error path is
 * a real e2e case, not an edge one.
 */
function contactLabelRoutes(
	method: string,
	segments: string[],
	request: Request
): Promise<MockResponse> | MockResponse | null {
	if (segments[0] !== 'contact-labels') return null;
	segments = segments.slice(1);

	if (contactsLegacyShape) {
		// The endpoint does not exist in that build, and an unmapped path under
		// the API prefix is answered by the error handler, not by a 404 the
		// client could tell apart — same as the 500 observed in #252.
		return problem(500, 'Interní chyba serveru.', 'INTERNAL_ERROR');
	}
	const labels = fixtureState.contactLabels;

	if (segments.length === 0) {
		if (method === 'GET') {
			return HttpResponse.json(labels);
		}
		if (method === 'POST') {
			return request.json().then((body) => {
				const name = ((body as ContactLabelCreateRequest).name ?? '').trim();
				if (name.length === 0) {
					return HttpResponse.json({ errorCode: 'VALIDATION_ERROR' }, { status: 400 });
				}
				if (labels.some((label) => label.name.toLowerCase() === name.toLowerCase())) {
					return HttpResponse.json({ errorCode: 'CONTACT_LABEL_DUPLICATE' }, { status: 409 });
				}
				const created = { id: Math.max(0, ...labels.map((label) => label.id)) + 1, name };
				fixtureState.contactLabels = [...labels, created].sort((a, b) =>
					a.name.localeCompare(b.name)
				);
				return HttpResponse.json(created, { status: 201 });
			});
		}
	}

	if (segments[0] === 'assignments' && method === 'POST') {
		return request.json().then((body) => {
			const req = body as ContactLabelAssignmentRequest;
			const add = (req.addLabelIds ?? [])
				.map((id) => labels.find((label) => label.id === id))
				.filter((label): label is ContactLabelResponse => label != null);
			const remove = new Set(req.removeLabelIds ?? []);
			const contacts = fixtureState.contacts;

			let changed = 0;
			fixtureState.contacts = contacts.map((contact) => {
				if (!req.contactIds.includes(contact.id)) return contact;
				const kept = contact.labels.filter((label) => !remove.has(label.id));
				const next = [...kept];
				for (const label of add) {
					if (!next.some((existing) => existing.id === label.id)) next.push(label);
				}
				next.sort((a, b) => a.name.localeCompare(b.name));
				const same =
					next.length === contact.labels.length &&
					next.every((label, i) => label.id === contact.labels[i]?.id);
				if (same) return contact;
				changed += 1;
				return { ...contact, labels: next };
			});
			return HttpResponse.json({ total: new Set(req.contactIds).size, changed });
		});
	}

	const labelId = Number(segments[0]);
	const label = labels.find((item) => item.id === labelId);
	if (!label) {
		return HttpResponse.json({ errorCode: 'CONTACT_LABEL_NOT_FOUND' }, { status: 404 });
	}

	if (method === 'PATCH') {
		return request.json().then((body) => {
			const name = ((body as ContactLabelUpdateRequest).name ?? '').trim();
			if (name.length === 0) {
				return HttpResponse.json({ errorCode: 'VALIDATION_ERROR' }, { status: 400 });
			}
			if (
				labels.some(
					(other) => other.id !== labelId && other.name.toLowerCase() === name.toLowerCase()
				)
			) {
				return HttpResponse.json({ errorCode: 'CONTACT_LABEL_DUPLICATE' }, { status: 409 });
			}
			const renamed = { id: labelId, name };
			fixtureState.contactLabels = labels
				.map((item) => (item.id === labelId ? renamed : item))
				.sort((a, b) => a.name.localeCompare(b.name));
			// The name is denormalized onto the contacts, same as the real
			// response would carry it — keep both sides in step.
			fixtureState.contacts = fixtureState.contacts.map((contact) => ({
				...contact,
				labels: contact.labels.map((item) => (item.id === labelId ? renamed : item))
			}));
			return HttpResponse.json(renamed);
		});
	}

	if (method === 'DELETE') {
		fixtureState.contactLabels = labels.filter((item) => item.id !== labelId);
		// The contacts survive and simply lose the label.
		fixtureState.contacts = fixtureState.contacts.map((contact) => ({
			...contact,
			labels: contact.labels.filter((item) => item.id !== labelId)
		}));
		return new HttpResponse(null, { status: 204 });
	}

	return null;
}

function contactRoutes(
	method: string,
	segments: string[],
	request: Request
): Promise<MockResponse> | MockResponse | null {
	if (segments[0] !== 'contacts') return null;
	segments = segments.slice(1);

	const contacts = fixtureState.contacts;
	const url = new URL(request.url);

	if (segments.length === 0) {
		if (method === 'GET') {
			const q = (url.searchParams.get('q') ?? '').toLowerCase();
			const labelIdRaw = url.searchParams.get('labelId');
			const labelId = labelIdRaw == null ? null : Number(labelIdRaw);
			const matchedByQuery = q
				? contacts.filter((contact) =>
						[contact.name, contact.surname, ...contact.emails.map((email) => email.email)].some(
							(value) => value?.toLowerCase().includes(q)
						)
					)
				: contacts;
			const filtered =
				labelId == null
					? matchedByQuery
					: matchedByQuery.filter((contact) =>
							contact.labels.some((label) => label.id === labelId)
						);
			return contactListResponse(listPage(filtered, url));
		}
		if (method === 'POST') {
			return request
				.json()
				.then((body) =>
					HttpResponse.json(upsertContact(body as ContactCreateRequest), { status: 201 })
				);
		}
	}

	if (segments[0] === 'counts' && method === 'GET') {
		if (contactsLegacyShape) {
			// The pre-labels response: counts per fixed address type, no `labels`.
			return HttpResponse.json({ total: contacts.length, work: 0, home: 0, other: 0 });
		}
		// Every label of the account, including unused ones — the sidebar has to
		// list those too, so a zero must be a real row rather than a gap.
		const labels = fixtureState.contactLabels.map((label) => ({
			id: label.id,
			name: label.name,
			contacts: contacts.filter((contact) => contact.labels.some((l) => l.id === label.id)).length
		}));
		return HttpResponse.json({ total: contacts.length, labels });
	}

	if (segments[0] === 'bulk') {
		if (method === 'POST') {
			return request.json().then((body) => {
				const requestBody = body as BulkContactCreateRequest;
				const results = requestBody.contacts.map((contact, index) => ({
					index,
					status: 'CREATED' as const,
					contact: upsertContact(contact)
				}));
				return HttpResponse.json({
					total: requestBody.contacts.length,
					created: results.length,
					failed: 0,
					results
				});
			});
		}
		if (method === 'DELETE') {
			return request.json().then((body) => {
				const requestBody = body as BulkContactDeleteRequest;
				const existingIds = new Set(contacts.map((contact) => contact.id));
				const idsToDelete = new Set(requestBody.ids.filter((id) => existingIds.has(id)));
				fixtureState.contacts = contacts.filter((contact) => !idsToDelete.has(contact.id));
				const results = requestBody.ids.map((id) =>
					existingIds.has(id)
						? { id, status: 'DELETED' as const }
						: {
								id,
								status: 'FAILED' as const,
								errorCode: 'CONTACT_NOT_FOUND',
								errorMessage: 'Kontakt nenalezen.'
							}
				);
				return HttpResponse.json({
					total: requestBody.ids.length,
					deleted: idsToDelete.size,
					failed: requestBody.ids.length - idsToDelete.size,
					results
				});
			});
		}
	}

	if (segments[0] === 'export.vcf' && method === 'GET') {
		if (failNextVCardExport) {
			failNextVCardExport = false;
			return problem(500, 'Export vCard se nepodařil.', 'VCARD_EXPORT_FAILED');
		}
		if (vCardExportDelayMs > 0) {
			return new Promise((resolve) => {
				setTimeout(() => resolve(vCardExportResponse(contacts)), vCardExportDelayMs);
			});
		}
		return vCardExportResponse(contacts);
	}

	if (segments[0] === 'autocomplete' && method === 'GET') {
		// The mailbox being composed from: it picks whose history is blended in.
		// The address book half is global and ignores it.
		const accountId = Number(url.searchParams.get('accountId') ?? 0);
		const q = (url.searchParams.get('q') ?? '').toLowerCase();
		// Falls back rather than trusting Number(): a non-numeric limit would give
		// NaN, and slice(0, NaN) returns nothing — turning a request the real
		// backend rejects with a 400 into a plausible-looking empty result.
		const requestedLimit = Number(url.searchParams.get('limit') ?? 10);
		const limit = Number.isFinite(requestedLimit) && requestedLimit > 0 ? requestedLimit : 10;
		const contactRows = contacts.flatMap((contact) =>
			contact.emails
				.filter((email) => email.email.toLowerCase().includes(q))
				.map((email) => ({
					contactId: contact.id,
					emailId: email.id,
					email: email.email,
					label: email.label,
					primary: email.primary,
					name: contact.name,
					surname: contact.surname,
					source: 'CONTACT' as const
				}))
		);
		// The merge is the server's job, so the double has to do it too: an
		// address in both sources appears once (as the contact) and the limit
		// applies to the merged list. Without that a test would pass against a
		// double that hides exactly the bug the merge exists to prevent.
		const offered = new Set(contactRows.map((row) => row.email.toLowerCase()));
		const historyRows = (fixtureState.correspondentsByAccount[accountId] ?? [])
			.filter((correspondent) => {
				const email = correspondent.email.toLowerCase();
				if (offered.has(email)) return false;
				// Simplification against the backend: there the robot filter only
				// applies while sent_count is 0, and the fixture carries no counts.
				if (ROBOT_LOCAL_PARTS.has(email.slice(0, email.indexOf('@')))) return false;
				return email.startsWith(q) || (correspondent.name ?? '').toLowerCase().includes(q);
			})
			.map((correspondent) => ({
				contactId: null,
				emailId: null,
				historyId: correspondent.id,
				email: correspondent.email,
				label: null,
				primary: null,
				name: correspondent.name,
				surname: null,
				source: 'HISTORY' as const
			}));
		return HttpResponse.json([...contactRows, ...historyRows].slice(0, limit));
	}

	if (segments[0] === 'autocomplete' && segments[1] === 'history' && method === 'DELETE') {
		if (failNextHistoryForget) {
			failNextHistoryForget = false;
			return problem(500, 'Interní chyba serveru.', 'INTERNAL_ERROR');
		}
		// Idempotent like the real endpoint: an id that names no row is a 204 too.
		const historyId = Number(segments[2]);
		for (const [accountId, rows] of Object.entries(fixtureState.correspondentsByAccount)) {
			fixtureState.correspondentsByAccount[Number(accountId)] = rows.filter(
				(row) => row.id !== historyId
			);
		}
		return new HttpResponse(null, { status: 204 });
	}

	const contactId = Number(segments[0]);
	const contact = contacts.find((item) => item.id === contactId);
	if (!contact) return problem(404, 'Kontakt nenalezen.', 'CONTACT_NOT_FOUND');

	if (segments.length === 1) {
		if (method === 'GET') return HttpResponse.json(contact);
		if (method === 'DELETE') {
			fixtureState.contacts = contacts.filter((item) => item.id !== contactId);
			return noContent();
		}
		if (method === 'PUT') {
			return request
				.json()
				.then((body) => HttpResponse.json(upsertContact(body as ContactUpdateRequest, contactId)));
		}
	}

	if (segments[1] === 'merge' && method === 'POST') {
		// The gate joins the queue as the request arrives, before its body is
		// read: a release that lands while request.json() is still pending would
		// otherwise empty the queue first, and the answer would wait forever.
		const gate = mergeResponsesHeld
			? new Promise<void>((resolve) => heldMergeResponses.push(resolve))
			: undefined;
		const answer = request.json().then((body) => {
			const requestBody = body as ContactMergeRequest;
			const sourceIds = requestBody.source ?? [];
			const uniqueSourceIds = [...new Set(sourceIds)];
			if (uniqueSourceIds.length !== sourceIds.length) {
				return problem(400, 'Některý kontakt je mezi slučovanými vícekrát.', 'VALIDATION_ERROR');
			}
			if (uniqueSourceIds.includes(contactId)) {
				return problem(
					400,
					'Cílový kontakt nesmí být zároveň ve zdrojovém seznamu.',
					'VALIDATION_ERROR'
				);
			}

			const sources = uniqueSourceIds.map((id) => contacts.find((item) => item.id === id));
			if (sources.some((item) => item == null)) {
				return problem(404, 'Kontakt nenalezen.', 'CONTACT_NOT_FOUND');
			}

			const seenEmails = new Set(contact.emails.map((email) => email.email.toLowerCase()));
			const nextEmailId =
				Math.max(0, ...contacts.flatMap((item) => item.emails.map((email) => email.id))) + 1;
			let emailId = nextEmailId;
			const addedEmails = sources.flatMap((source) =>
				source!.emails
					.filter((email) => {
						const key = email.email.toLowerCase();
						if (seenEmails.has(key)) return false;
						seenEmails.add(key);
						return true;
					})
					.map((email) => ({
						...email,
						id: emailId++,
						primary: false
					}))
			);
			if (contact.emails.length + addedEmails.length > 10) {
				return problem(
					400,
					`Po sloučení by kontakt měl ${contact.emails.length + addedEmails.length} e-mailů, maximum je 10.`,
					'VALIDATION_ERROR'
				);
			}

			const mergedContact: ContactResponse = {
				...contact,
				emails: [...contact.emails, ...addedEmails],
				note:
					[contact.note, ...sources.map((source) => source!.note)]
						.filter(Boolean)
						.join('\n\n---\n\n') || null,
				updatedAt: new Date().toISOString()
			};
			const sourceIdSet = new Set(uniqueSourceIds);
			fixtureState.contacts = contacts
				.filter((item) => !sourceIdSet.has(item.id))
				.map((item) => (item.id === contactId ? mergedContact : item));
			return HttpResponse.json(mergedContact);
		});
		return gate ? Promise.all([answer, gate]).then(([response]) => response) : answer;
	}

	if (segments[1] === 'emails') {
		const emailId = Number(segments[2]);
		if (segments.length === 2 && method === 'POST') {
			return request.json().then((body) => {
				const nextId = Math.max(0, ...contact.emails.map((email) => email.id)) + 1;
				const requestBody = body as ContactEmailRequest;
				const email = {
					id: nextId,
					email: requestBody.email,
					label: requestBody.label ?? null,
					primary: contact.emails.length === 0
				};
				contact.emails = [...contact.emails, email];
				return HttpResponse.json(email, { status: 201 });
			});
		}
		if (segments.length === 3 && method === 'DELETE') {
			contact.emails = contact.emails.filter((email) => email.id !== emailId);
			return noContent();
		}
		if (segments[3] === 'primary' && method === 'PATCH') {
			contact.emails = contact.emails.map((email) => ({ ...email, primary: email.id === emailId }));
			return HttpResponse.json(contact);
		}
	}

	return null;
}

function messageRoutes(
	method: string,
	segments: string[],
	request: Request
): Promise<MockResponse> | MockResponse | null {
	if (segments[0] !== 'messages') return null;
	const url = new URL(request.url);

	if (segments[1] === 'account') {
		const accountId = Number(segments[2]);
		if (segments[3] === 'sync' && method === 'POST') {
			return reauthRequired ? reauthProblem(accountId) : accepted();
		}
		if (segments[3] === 'send' && method === 'POST')
			return request.json().then((body) => {
				// Rejected before it is accepted, so the sender keeps the message. The
				// marker may stand anywhere in the subject: the Contact us form puts
				// its own prefix in front of what the user typed.
				if ((body as MailRequest).subject.includes('__FAIL_SEND__')) {
					return problem(500, 'Zprávu se nepodařilo odeslat.', 'INTERNAL_ERROR');
				}
				// Recorded so the SSE bridge can mirror the backend contract: delete
				// the superseded draft on send_completed, park a recovery draft on a
				// send_failed with no supersede (B2).
				fixtureState.lastSendMailRequest = body as MailRequest;
				fixtureState.lastSendSupersedesDraftId = url.searchParams.get('supersedesDraftId');
				return acceptedSend(accountId);
			});
		if (segments[3] === 'folder' && segments[4] === 'conversations' && method === 'GET') {
			const folderName = url.searchParams.get('folderRef') ?? '';
			return HttpResponse.json(listPage(conversationsOf(accountId, folderName), url));
		}
		if (segments[3] === 'threads' && method === 'GET') {
			const thread = threadOf(
				accountId,
				decodeSegment(segments[4]),
				url.searchParams.get('folderRef') ?? undefined
			);
			return thread ? HttpResponse.json(thread) : new HttpResponse(null, { status: 404 });
		}
		if (segments[3] === 'folder' && method === 'GET') {
			const folderName = url.searchParams.get('folderRef') ?? decodeSegment(segments[4]);
			return HttpResponse.json(
				windowedListing(listPage(getFolderMessages(accountId, folderName), url))
			);
		}
		if (segments[3] === 'search' && method === 'GET') {
			const q = (url.searchParams.get('q') ?? '').toLowerCase();
			const messages = Object.entries(fixtureState.messagesByFolder)
				.filter(([key]) => key.startsWith(`${accountId}:`))
				.flatMap(([, items]) => items)
				.filter((message) =>
					[message.subject, message.sender].some((value) => value.toLowerCase().includes(q))
				);
			return HttpResponse.json(listPage(messages, url));
		}
	}

	const stableId = decodeSegment(segments[1]);
	const detail = fixtureState.messageDetails[stableId];
	if (!detail) return problem(404, 'Zpráva nenalezena.', 'MESSAGE_NOT_FOUND');

	if (segments.length === 2) {
		if (method === 'GET') return HttpResponse.json(detail);
		if (method === 'DELETE') {
			removeMessageEverywhere(stableId);
			return noContent();
		}
	}

	if (segments[2] === 'flags' && method === 'PATCH') {
		const type = url.searchParams.get('type') as MailFlagType | null;
		const value = url.searchParams.get('value') === 'true';
		if (type) {
			detail[type] = value;
			for (const [key, messages] of Object.entries(fixtureState.messagesByFolder)) {
				const folderName = key.split(':')[1];
				// The folder's unread count follows, as the server's does.
				if (type === 'seen' && messages.some((m) => m.stableId === stableId && m.seen !== value)) {
					incrementFolderUnreadCount(Number(key.split(':')[0]), folderName, value ? -1 : 1);
				}
				replaceFolderMessages(
					Number(key.split(':')[0]),
					folderName,
					messages.map((message) =>
						message.stableId === stableId ? { ...message, [type]: value } : message
					)
				);
			}
		}
		if (flagResponsesHeld) {
			return new Promise<MockResponse>((resolve) => {
				heldFlagResponses.push(() => resolve(noContent()));
			});
		}
		return noContent();
	}

	if (segments[2] === 'reply' && method === 'GET') {
		return HttpResponse.json(replyFor(stableId, url.searchParams.get('all') === 'true'));
	}
	if (segments[2] === 'forward' && method === 'GET') return HttpResponse.json(forwardFor(stableId));
	if (segments[2] === 'content' && method === 'GET') {
		const stored = fixtureState.messageContents[stableId];
		if (stored?.withheld) {
			// The sentence in the request's language, through the plain-text wrapper
			// of HtmlSanitizer.escapePlainText, as MailContentService serves it.
			const language = request.headers.get('Accept-Language') === 'en' ? 'en' : 'cs';
			return HttpResponse.json({
				content: `<div class='mail-content-wrapper' style='all: revert;'><pre>${stored.withheld[language]}</pre></div>`,
				bodyWithheld: true,
				bodyIncomplete: false,
				senderEmail: stored.senderEmail,
				...remoteImageFlagsFor(detail, stored.senderEmail)
			});
		}
		return HttpResponse.json(
			stored
				? {
						content: stored.content,
						senderEmail: stored.senderEmail,
						bodyWithheld: false,
						bodyIncomplete: stored.incomplete ?? false,
						...remoteImageFlagsFor(detail, stored.senderEmail)
					}
				: { content: plainBodyFor(detail), bodyWithheld: false, bodyIncomplete: false }
		);
	}
	if (segments[2] === 'attachments' && method === 'GET') {
		const partPath = decodeSegment(segments[3]);
		return HttpResponse.arrayBuffer(
			new TextEncoder().encode(
				fixtureState.attachments[`${stableId}:${partPath}`] ? 'fixture attachment' : ''
			).buffer,
			{
				headers: {
					'Content-Type': detail.attachments[0]?.contentType ?? 'application/octet-stream'
				}
			}
		);
	}
	if (segments[2] === 'move' && method === 'POST') {
		return request.json().then((body) => {
			const { folderRef } = body as MoveRequest;
			const sourceEntry = Object.entries(fixtureState.messagesByFolder).find(([, messages]) =>
				messages.some((message) => message.stableId === stableId)
			);
			if (!sourceEntry) return problem(404, 'Zpráva nenalezena.', 'MESSAGE_NOT_FOUND');

			const [sourceKey] = sourceEntry;
			const accountId = Number(sourceKey.split(':')[0]);
			const sourceFolder = sourceKey.slice(`${accountId}:`.length);
			// Under the id the target folder gives it, as the backend does.
			moveMessageToFolder(accountId, sourceFolder, stableId, folderRef);
			return accepted();
		});
	}

	return null;
}

function authRoutes(method: string, segments: string[]): MockResponse | null {
	if (
		segments[0] === 'auth' &&
		segments[1] === 'google' &&
		segments[2] === 'success' &&
		method === 'GET'
	) {
		return HttpResponse.json({ ok: true });
	}
	return null;
}

/**
 * The per-sender remote-image allow-list. Missing until the banner's second
 * button got a test: without a handler the PUT fell through to the mock's 404,
 * so "Always load images from this sender" took the error path in every e2e run while
 * looking like it worked — nothing asserted it, and the banner it leaves
 * standing is also what a failed attempt leaves standing.
 *
 * GET and DELETE were left out for as long as no client called them: an
 * unexercised mock branch is a claim about the contract that nothing checks,
 * and the DELETE once modelled here was wrong unnoticed — it read `accountId`
 * and `senderEmail` from a JSON body, while
 * `RemoteImageAllowlistController.disallow` takes them as query parameters and
 * has no body at all. The account settings now list the senders and remove
 * them, so both are modelled, as the controller shapes them, and exercised by
 * remote-images.functional.e2e.ts.
 *
 * The list is state for the same reason: the content endpoint reads it
 * (`remoteImageFlagsFor`), so trusting a sender here is what makes that
 * sender's next message open with its images loaded, and removing one is what
 * brings the banner back.
 */
function remoteImageRoutes(
	method: string,
	segments: string[],
	request: Request
): Promise<MockResponse> | MockResponse | null {
	if (segments[0] !== 'remote-images' || segments[1] !== 'allowlist') return null;
	const normalize = (email: string) => email.trim().toLowerCase();
	const listOf = (accountId: number) => (fixtureState.remoteImageAllowlist[accountId] ??= []);

	if (method === 'PUT') {
		return request.json().then((body) => {
			const { accountId, senderEmail } = body as { accountId: number; senderEmail: string };
			const list = listOf(accountId);
			const sender = normalize(senderEmail);
			// Idempotent on the real endpoint: 204 whether or not the sender was new.
			if (!list.includes(sender)) list.push(sender);
			return noContent();
		});
	}

	const params = new URL(request.url).searchParams;
	const accountId = Number(params.get('accountId') ?? 0);
	if (method === 'GET') {
		// RemoteImageSenderRepository orders by address.
		return HttpResponse.json([...listOf(accountId)].sort());
	}
	if (method === 'DELETE') {
		const sender = normalize(params.get('senderEmail') ?? '');
		fixtureState.remoteImageAllowlist[accountId] = listOf(accountId).filter(
			(entry) => entry !== sender
		);
		return noContent();
	}
	return null;
}

function notificationRoutes(method: string, segments: string[]): MockResponse | null {
	if (segments[0] === 'notifications' && segments[1] === 'stream' && method === 'GET') {
		return openSyncStream();
	}
	return null;
}

function clientConfigRoutes(method: string, segments: string[]): MockResponse | null {
	if (segments[0] !== 'client-config' || method !== 'GET') return null;
	return HttpResponse.json({
		mailDefaultPageSize: mailPageSizeOverride ?? 25,
		mailApiMaxPageSize: 200,
		searchQueryMaxLength: 256,
		contactDefaultPageSize: 25,
		contactQueryMaxLength: 100,
		contactAutocompleteDefaultLimit: 6,
		contactAutocompleteMaxLimit: 20,
		attachmentMaxBytes: 10 * 1024 * 1024,
		attachmentTotalMaxBytes: 25 * 1024 * 1024,
		largeAttachmentWarningBytes: 5 * 1024 * 1024
	});
}

function systemRoutes(
	method: string,
	segments: string[]
): Promise<MockResponse> | MockResponse | null {
	if (segments[0] !== 'system' || segments[1] !== 'readiness' || method !== 'GET') return null;
	if (readinessFailures > 0) {
		readinessFailures -= 1;
		return HttpResponse.json(
			{
				ready: false,
				phase: 'STARTING',
				appName: 'mail',
				appVersion: '0.0.1-SNAPSHOT',
				apiVersion: '1.0.0',
				minClientVersion: '0.0.1',
				dbSchemaVersion: '1',
				reason: 'Backend se ještě připravuje.'
			},
			{ status: 503 }
		);
	}

	const response = HttpResponse.json({
		ready: true,
		phase: 'READY',
		appName: 'mail',
		appVersion: '0.0.1-SNAPSHOT',
		apiVersion: '1.0.0',
		minClientVersion: '0.0.1',
		dbSchemaVersion: '1',
		reason: null
	});

	if (readinessDelayMs > 0) {
		return new Promise((resolve) => {
			setTimeout(() => resolve(response), readinessDelayMs);
		});
	}
	return response;
}

async function routeInternalRequest(request: Request): Promise<MockResponse> {
	const authError = requireApiKey(request);
	if (authError) return authError;

	const url = new URL(request.url);
	const apiIndex = url.pathname.indexOf('/api/internal/');
	const path = apiIndex >= 0 ? url.pathname.slice(apiIndex + '/api/internal/'.length) : '';
	const segments = path.split('/').filter(Boolean);
	const method = request.method.toUpperCase();

	if (segments[0] === 'client-errors' && method === 'POST') {
		await request.json();
		return accepted();
	}
	if (segments[0] === 'client-boot' && method === 'POST') {
		await request.json();
		return accepted();
	}
	if (segments[0] === 'diagnostic-dump' && method === 'GET') {
		return new HttpResponse(new TextEncoder().encode('mock diagnostic dump'), {
			status: 200,
			headers: {
				'Content-Type': 'application/zip',
				'Content-Disposition': 'attachment; filename="mail-diagnostic.zip"'
			}
		});
	}

	return problem(404, `Mock handler nenalezen pro ${method} ${url.pathname}.`, 'MOCK_NOT_FOUND');
}

async function routeApiRequest(request: Request): Promise<MockResponse> {
	const authError = requireApiKey(request);
	if (authError) return authError;

	const url = new URL(request.url);
	const apiIndex = url.pathname.indexOf('/api/v1/');
	const path = apiIndex >= 0 ? url.pathname.slice(apiIndex + '/api/v1/'.length) : '';
	const segments = path.split('/').filter(Boolean);
	const method = request.method.toUpperCase();

	if (failsForData(method, segments)) {
		return dataFailure === 'network'
			? HttpResponse.error()
			: new HttpResponse(null, { status: 500 });
	}

	const response =
		clientConfigRoutes(method, segments) ??
		systemRoutes(method, segments) ??
		accountRoutes(method, segments, request) ??
		contactRoutes(method, segments, request) ??
		contactLabelRoutes(method, segments, request) ??
		messageRoutes(method, segments, request) ??
		authRoutes(method, segments) ??
		remoteImageRoutes(method, segments, request) ??
		notificationRoutes(method, segments);

	if (response) return response;
	return problem(404, `Mock handler nenalezen pro ${method} ${url.pathname}.`, 'MOCK_NOT_FOUND');
}

export const handlers = [
	http.all(/\/api\/internal\/.*/, ({ request }) => routeInternalRequest(request)),
	http.all(/\/api\/v1\/.*/, ({ request }) => routeApiRequest(request))
];

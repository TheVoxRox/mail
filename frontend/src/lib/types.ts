/**
 * Types mapped directly onto the Spring Boot backend DTOs.
 *
 * Jackson serializes `LocalDateTime` and `Instant` as ISO-8601 strings and
 * `long`/`Long` as number. All DTOs are Java `record`s; here they are
 * declared as `interface` (easier to extend on the FE side).
 */

import type {
	BulkContactCreateResponse as GeneratedBulkContactCreateResponse,
	BulkContactDeleteResponse as GeneratedBulkContactDeleteResponse,
	ClientConfigResponse as GeneratedClientConfigResponse,
	ContactEmailRequest as GeneratedContactEmailRequest,
	FolderResponse as GeneratedFolderResponse,
	MoveRequest as GeneratedMoveRequest
} from '#lib/api/generated.js';

// ─── Common ────────────────────────────────────────────────────────────────

export interface PagedResponse<T> {
	content: T[];
	page: number;
	size: number;
	totalPages: number;
	totalElements: number;
	first: boolean;
	last: boolean;
	/**
	 * The listing holds more than can be browsed: a folder past the local window
	 * pages only that deep, while totalElements keeps the folder's real size.
	 * Absent from listings that are never cut (contacts, search).
	 */
	olderOnServer?: boolean;
}

// ─── Accounts & providers ──────────────────────────────────────────────────

export type AuthType = 'PASSWORD' | 'OAUTH2';

export interface AccountResponse {
	id: number;
	accountName: string;
	email: string;
	displayName: string | null;
	/** Per-account outgoing signature (RFC 3676 `"-- "` block), or `null` when unset. */
	signature: string | null;
	/** Whether new-message / mailto compose auto-inserts the signature above. */
	signatureAutoInsert: boolean;
	providerId: number | null;
	providerName: string | null;
	imapHost: string;
	imapPort: number;
	imapUseSsl: boolean;
	smtpHost: string;
	smtpPort: number;
	smtpUseSsl: boolean;
	username: string;
	authType: AuthType;
	/** OAuth2 provider registrationId (`"google"`, `"microsoft"`, …) or `null` for PASSWORD accounts. */
	oauth2Provider: string | null;
	active: boolean;
	requiresReauth: boolean;
	/** ISO-8601 LocalDateTime, e.g. `2026-04-17T08:30:00`. */
	lastSyncAt: string | null;
	lastError: string | null;
	lastErrorCode: string | null;
	lastErrorArgs: Record<string, string>;
}

/**
 * Nested block for IMAP/SMTP server configuration on "custom" accounts.
 * The client sends it on create/update when the user does not pick a
 * template. The backend does not allow field-level patches inside the
 * block — always the whole object.
 */
export interface MailServerSettings {
	host: string;
	port: number;
	useSsl: boolean;
}

export interface AccountCreateRequest {
	accountName: string;
	displayName?: string | null;
	email: string;
	/** XOR with `imap`+`smtp` — either a template or custom config. */
	providerId?: number | null;
	imap?: MailServerSettings;
	smtp?: MailServerSettings;
	username: string;
	password: string;
}

export interface AccountUpdateRequest {
	accountName: string;
	email: string;
	displayName?: string | null;
	/** Per-account outgoing signature (RFC 3676 `"-- "` block). Null/blank clears it. */
	signature?: string | null;
	/** Whether new-message / mailto compose auto-inserts the signature. PUT is a full replacement, so always sent. */
	signatureAutoInsert: boolean;
	providerId?: number | null;
	imap?: MailServerSettings;
	smtp?: MailServerSettings;
	username: string;
	password?: string | null;
	active: boolean;
}

export interface AccountConnectionTestRequest {
	accountId?: number | null;
	email: string;
	providerId?: number | null;
	imap?: MailServerSettings;
	smtp?: MailServerSettings;
	username: string;
	password?: string | null;
}

export interface AccountConnectionTestResponse {
	imapOk: boolean;
	smtpOk: boolean;
	message: string;
}

export interface MailProviderResponse {
	id: number;
	name: string;
	imapHost: string;
	imapPort: number;
	imapSsl: boolean;
	smtpHost: string;
	smtpPort: number;
	smtpSsl: boolean;
	/** Comma-separated list of domains (e.g. "gmail.com,googlemail.com"). */
	domains: string;
	/** Whether the backend has an OAuth2 implementation for this provider. */
	supportsOauth2?: boolean;
	/**
	 * Spring Security ClientRegistration id (`"google"`, `"microsoft"`, …) or
	 * null/absent for password-only providers. Stable across display renames,
	 * so it — not {@link name} — is the key the wizard pairs presets on.
	 */
	oauth2RegistrationId?: string | null;
}

// ─── Folders ───────────────────────────────────────────────────────────────

/*
 * The hand-written FE model stays stricter than the current OpenAPI response
 * DTO, but enum unions are derived from schema.d.ts so that schema drift
 * fails the check.
 */
export type FolderRole = NonNullable<GeneratedFolderResponse['role']>;

export interface FolderResponse {
	displayName: string;
	/** Internal IMAP folder name – used in paths `/messages/.../folder/{folderRef}`. */
	folderRef: string;
	unreadCount: number;
	role: FolderRole;
	/**
	 * `folderRef` of the folder this one is shown under, `null` at the top level.
	 * Always a folder earlier in the same list; see `mail/folderTree`.
	 */
	parentRef: string | null;
}

// ─── Messages: listing / detail / content ──────────────────────────────────

export interface MailSummaryResponse {
	id: number;
	stableId: string;
	folderName: string;
	subject: string;
	sender: string;
	recipientsTo: string | null;
	receivedAt: string;
	seen: boolean;
	flagged: boolean;
	answered: boolean;
	hasAttachments: boolean;
	/**
	 * RFC 5322 Message-ID. Copies of one mail kept in several folders (Gmail's
	 * INBOX + All Mail) share it while having different `stableId`s, so a thread
	 * rendered from several folders has to collapse rows by this value to match
	 * the server's `messageCount`. `null` when the sender omitted the header.
	 */
	messageId: string | null;
}

/**
 * One row of the conversation-grouped folder listing (threading Phase 2). Each
 * row collapses a conversation into its newest message in the current folder
 * (`latest`) plus the counts.
 */
export interface ConversationSummaryResponse {
	/** Conversation id; `null` only for a message the threading backfill has not processed yet (then a singleton). */
	threadId: string | null;
	/** Newest message of the conversation in this folder — the row's representative. */
	latest: MailSummaryResponse;
	/**
	 * Messages of the conversation (>= 1). Cross-folder except trash/junk/drafts
	 * in a regular folder, counting a mail stored in several folders once;
	 * folder-scoped in Trash, Junk and Drafts views.
	 */
	messageCount: number;
	/** How many messages of the conversation IN THIS FOLDER are not yet seen. */
	unreadCount: number;
	/**
	 * stableIds of the conversation's messages IN THIS FOLDER, `latest` among
	 * them, in no particular order: what the row stood for when it was listed.
	 */
	folderMessageIds: string[];
}

/**
 * Full conversation fetched on demand when a grouped row is expanded (threading
 * Phase 2). Members are account-wide (all folders) and ordered oldest-first by
 * threadPosition; the grouped list applies the view's own filter (and collapses
 * cross-folder copies by `messageId`) so the expanded rows match the collapsed
 * row's count.
 */
export interface ThreadResponse {
	threadId: string;
	/** RFC 5322 Message-ID of the oldest message, or null when the root has none. */
	rootMessageId: string | null;
	/** Total messages in the thread across all folders. */
	participantsTotal: number;
	/** How many of those are not yet seen. */
	unreadCount: number;
	/** Thread members in ascending threadPosition order. */
	messages: MailSummaryResponse[];
}

export interface AttachmentResponse {
	partPath: string;
	fileName: string;
	contentType: string;
	size: number;
}

export interface MailDetailResponse {
	stableId: string;
	/**
	 * Folder the message lives in (folderRef). Lets the delete flow warn before
	 * deleting a message whose folder has the TRASH role — there the delete is
	 * permanent, not a move to trash.
	 */
	folderName: string;
	subject: string;
	sender: string;
	/**
	 * Where a reply goes when it does not go to the sender, bare addresses joined
	 * with ", ". Null when it does, so the header names it only then.
	 */
	replyTo: string | null;
	recipientsTo: string;
	recipientsCc: string;
	/** Only present on the user's own draft/sent copies; received mail never carries Bcc. */
	recipientsBcc: string;
	receivedAt: string;
	seen: boolean;
	flagged: boolean;
	answered: boolean;
	messageId: string;
	inReplyTo: string;
	references: string;
	hasAttachments: boolean;
	attachments: AttachmentResponse[];
	/**
	 * How the message is signed or encrypted, read by the backend from its MIME
	 * structure. The app verifies no signature and decrypts nothing: the header
	 * says a signed message is signed (its signature is not among the
	 * attachments), and the content endpoint answers an encrypted one with a
	 * sentence in place of the body.
	 */
	protection: MessageProtection;
}

export type MessageProtection =
	| 'NONE'
	| 'SMIME_SIGNED'
	| 'OPENPGP_SIGNED'
	| 'SMIME_ENCRYPTED'
	| 'OPENPGP_ENCRYPTED'
	| 'SMIME_OPAQUE';

export interface MailContentResponse {
	content: string;
	/**
	 * True when `content` is not the message's text but the app's own sentence
	 * in its place: the body is too large, or the message is encrypted.
	 * A reader shows it where the body would be; the composer does not open
	 * such a draft for editing (content-rendering audit, F6).
	 */
	bodyWithheld: boolean;
	/**
	 * True when a part of the message is missing from `content`, because it is
	 * too large or damaged or the server did not send it. The reader is told beside
	 * the body; the composer does not open such a draft for editing either.
	 */
	bodyIncomplete: boolean;
	/** Bare sender email — the allow-list key for the remote-image opt-in. */
	senderEmail: string;
	/** Whether the sender is already trusted to load remote images. */
	remoteImagesAllowedForSender: boolean;
	/**
	 * Whether trusting the sender may be offered. False in a Junk folder, where
	 * the backend does not apply the allow-list either: its key is the `From`
	 * address, and junk is where a message forged in a trusted name ends up.
	 */
	remoteImageTrustOffered: boolean;
}

export type MailFlagType = 'seen' | 'flagged' | 'answered';

export type MoveRequest = GeneratedMoveRequest;

// ─── Client runtime configuration ─────────────────────────────────────────

export type ClientConfigResponse = GeneratedClientConfigResponse;

// ─── Messages: send / drafts ───────────────────────────────────────────────

export interface AttachmentRequest {
	fileName: string;
	contentType: string;
	base64Data: string;
}

export interface MailRequest {
	to: string;
	cc?: string | null;
	bcc?: string | null;
	subject: string;
	body: string;
	attachments?: AttachmentRequest[];
	inReplyTo?: string | null;
	references?: string | null;
}

export interface DraftRequest {
	to?: string | null;
	cc?: string | null;
	bcc?: string | null;
	subject?: string | null;
	body?: string | null;
	attachments?: AttachmentRequest[];
	inReplyTo?: string | null;
	references?: string | null;
}

/**
 * Body of the 202 returned by the async draft save. The stableId is minted
 * before the append is dispatched, so it is valid immediately for
 * `replaces=` chaining and `?draft=` reopen.
 */
export interface DraftSaveAcceptedResponse {
	stableId: string;
}

// ─── Contacts ──────────────────────────────────────────────────────────────

export type EmailLabel = NonNullable<GeneratedContactEmailRequest['label']>;

export interface ContactEmailRequest {
	email: string;
	label?: EmailLabel | null;
}

export interface ContactEmailResponse {
	id: number;
	email: string;
	label: EmailLabel | null;
	primary: boolean;
}

/**
 * A user-defined contact label ("Rodina", "Klienti"). Distinct from
 * {@link EmailLabel}, which is the WORK/HOME/OTHER *type* of a single address:
 * a label groups whole contacts and the user creates it, matching how Google
 * Contacts splits sidebar labels from the inline address type.
 */
export interface ContactLabelResponse {
	id: number;
	name: string;
}

export interface ContactCreateRequest {
	emails: ContactEmailRequest[];
	/** Replace semantics on PUT — omitting it clears the contact's labels. */
	labelIds?: number[] | null;
	name?: string | null;
	surname?: string | null;
	note?: string | null;
}

export interface ContactUpdateRequest {
	emails: ContactEmailRequest[];
	labelIds?: number[] | null;
	name?: string | null;
	surname?: string | null;
	note?: string | null;
}

export interface ContactResponse {
	id: number;
	emails: ContactEmailResponse[];
	labels: ContactLabelResponse[];
	name: string | null;
	surname: string | null;
	note: string | null;
	createdAt: string;
	updatedAt: string;
}

/** One sidebar row: a contact label and how many contacts carry it. */
export interface ContactLabelCountResponse {
	id: number;
	name: string;
	contacts: number;
}

/**
 * Sidebar counts. Every label of the address book is present, including ones no
 * contact carries yet — otherwise a freshly created label would be invisible.
 */
export interface ContactCountsResponse {
	total: number;
	labels: ContactLabelCountResponse[];
}

export interface ContactLabelCreateRequest {
	name: string;
}

export interface ContactLabelUpdateRequest {
	name: string;
}

/** One bulk apply of the label dialog: everything ticked and everything unticked. */
export interface ContactLabelAssignmentRequest {
	contactIds: number[];
	addLabelIds?: number[] | null;
	removeLabelIds?: number[] | null;
}

export interface ContactLabelAssignmentResponse {
	total: number;
	/** Contacts whose label set actually differed afterwards. */
	changed: number;
}

/**
 * Where a compose suggestion came from. `HISTORY` rows are addresses harvested
 * from synced message headers — offered by the typeahead but not in the address
 * book, which is why the UI says so rather than letting them pass as contacts.
 */
export type AutocompleteSource = 'CONTACT' | 'HISTORY';

export interface ContactAutocompleteResponse {
	/** Null on a HISTORY row — nothing in the address book backs it. */
	contactId: number | null;
	emailId: number | null;
	/**
	 * The harvested row a HISTORY suggestion is forgotten by. Null on a CONTACT
	 * row, which goes away only by editing the address book.
	 */
	historyId: number | null;
	email: string;
	label: EmailLabel | null;
	primary: boolean | null;
	/** On a HISTORY row this is the whole display name last seen in a header. */
	name: string | null;
	/** Always null on a HISTORY row: a header display name is not split. */
	surname: string | null;
	source: AutocompleteSource;
}

export interface BulkContactCreateRequest {
	contacts: ContactCreateRequest[];
}

export type BulkContactCreateResponse = GeneratedBulkContactCreateResponse;

export interface BulkContactDeleteRequest {
	ids: number[];
}

export type BulkContactDeleteResponse = GeneratedBulkContactDeleteResponse;

export interface ContactMergeRequest {
	source: number[];
}

/** Body of the 202 returned by the async send endpoints. */
export interface SendAcceptedResponse {
	/** Correlation id for tracking the send outcome on the notification stream. */
	sendId: string;
}

// ─── Real-time notifications ───────────────────────────────────────────────

/** Payload of the `sync_completed` event from `/notifications/stream`. */
export interface SyncNotification {
	type: string;
	accountId: number;
	folderName: string;
	/**
	 * Every message the folder's cycle downloaded — a first sync's window and a
	 * mirror of Sent included. What the open list has to reload.
	 */
	newMessagesCount: number;
	/**
	 * The part of `newMessagesCount` that has just arrived for the user:
	 * downloaded above the folder's existing mirror, into Inbox or Newsletters.
	 * Zero for a first sync. The only count announced as new mail: the in-app
	 * toast and the Windows notification (`#lib/newMailNotifications.ts`).
	 */
	arrivedMessagesCount: number;
	/** ISO-8601 Instant, e.g. `2026-04-17T08:30:00Z`. */
	timestamp: string;
}

/**
 * Payload of the `sync_cycle_completed` event — a sync the user asked for has
 * finished, whatever it found.
 *
 * {@link SyncNotification} cannot answer that question: it reports one folder
 * and the backend suppresses it when the folder downloaded nothing, which is
 * the ordinary outcome of pressing Synchronise. Emitted for manual passes only;
 * the five-minute scheduled pass stays silent.
 */
export interface SyncCycleNotification {
	type: 'sync_cycle_completed';
	accountId: number;
	/**
	 * Messages that arrived for the user across the pass, zero included.
	 * Mirrored downloads into Sent, Drafts, Junk and Trash are not counted —
	 * they are not new mail.
	 */
	newMessagesCount: number;
	/**
	 * Whether every role-matched folder actually ran. When false the count is a
	 * floor, not a total, so a zero must not be reported as "nothing arrived":
	 * a folder skipped because its own cycle was already running downloads
	 * without the pass ever seeing it.
	 */
	allFoldersSynced: boolean;
	/** ISO-8601 Instant. */
	timestamp: string;
}

/**
 * Payload of the `send_completed` / `send_failed` events. Correlated with the
 * original request via {@link SendAcceptedResponse.sendId}; recipient / subject
 * are held by the client and not duplicated here.
 */
export interface SendNotification {
	type: 'send_completed' | 'send_failed';
	sendId: string;
	accountId: number;
	/** Set only for `send_failed`; mirrors the account lastError code. */
	errorCode: string | null;
	/**
	 * Set on a failed send of a brand-new message whose content the backend
	 * parked as a recovery draft (the composer is typically unmounted by the
	 * time the outcome arrives, so the toast points the user at Drafts).
	 */
	recoveryDraftStableId: string | null;
}

/**
 * Payload of the `sync_failed` / `sync_recovered` events — the account's
 * standing sync error started, changed kind, or cleared.
 *
 * Emitted on the transition only, never once per pass: the backend syncs every
 * five minutes, so a per-pass event would notify that often for as long as a
 * server stays unreachable.
 *
 * The payload is minimal. The message placeholders
 * (folder, error class, detail) live in the account's `lastErrorArgs`, so the
 * client refetches accounts instead of carrying a second copy here — the
 * notification and Settings → Accounts then cannot disagree about the same
 * failure.
 */
export interface SyncStatusNotification {
	type: 'sync_failed' | 'sync_recovered';
	accountId: number;
	/** {@link AccountResponse.lastErrorCode} of the new state; null on recovery. */
	errorCode: string | null;
	/** ISO-8601 Instant. */
	timestamp: string;
}

/** Any event delivered over `/notifications/stream`. */
export type StreamNotification =
	SyncNotification | SyncCycleNotification | SyncStatusNotification | SendNotification;

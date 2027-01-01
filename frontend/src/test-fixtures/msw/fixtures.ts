import type {
	AccountCreateRequest,
	AccountResponse,
	AccountUpdateRequest,
	AttachmentResponse,
	ContactCreateRequest,
	ContactEmailResponse,
	ContactLabelResponse,
	ContactResponse,
	ContactUpdateRequest,
	ConversationSummaryResponse,
	DraftRequest,
	FolderResponse,
	MailContentResponse,
	MailDetailResponse,
	MailProviderResponse,
	MailRequest,
	MailSummaryResponse,
	PagedResponse,
	ThreadResponse
} from '#lib/types.js';

export type StoredMailContent = Pick<MailContentResponse, 'content' | 'senderEmail'> & {
	/**
	 * The backend's sentence in place of a body it cannot show, per language.
	 * Set, the content endpoint answers it in the request's language with
	 * `bodyWithheld`, as `MailContentService` serves an encrypted message.
	 */
	withheld?: Record<'cs' | 'en', string>;
	/** A part of the message is missing from `content`: the endpoint answers `bodyIncomplete`. */
	incomplete?: true;
};

export interface E2EFixtureState {
	accounts: AccountResponse[];
	providers: MailProviderResponse[];
	foldersByAccount: Record<number, FolderResponse[]>;
	messagesByFolder: Record<string, MailSummaryResponse[]>;
	messageDetails: Record<string, MailDetailResponse>;
	/**
	 * Body and sender only. The two remote-image flags of the content endpoint
	 * are not stored: the backend derives them per request from the folder's
	 * role and the allow-list, and so does the mock (`remoteImageFlagsFor`).
	 */
	messageContents: Record<string, StoredMailContent>;
	/**
	 * Senders trusted to load remote images, per account, as the backend keeps
	 * them: normalized, and listed in address order.
	 */
	remoteImageAllowlist: Record<number, string[]>;
	/** One address book for the whole app — deliberately not keyed by account. */
	contacts: ContactResponse[];
	contactLabels: ContactLabelResponse[];
	/**
	 * Addresses the backend harvested from message headers, in the order its
	 * ranking would return them. The autocomplete double merges these behind the
	 * contacts and drops any address a contact already carries — the same
	 * server-side dedup the real endpoint performs.
	 */
	correspondentsByAccount: Record<number, { id: number; email: string; name: string | null }[]>;
	draftsByAccount: Record<number, MailSummaryResponse[]>;
	attachments: Record<string, Blob>;
	/** sendId of the most recent async send, so the SSE bridge can echo its outcome. */
	lastSendId: string | null;
	lastSendAccountId: number | null;
	/**
	 * `supersedesDraftId` of the most recent send (or the draft id itself for a
	 * draft-send). Mirrors the backend contract: the SSE bridge deletes it on
	 * `send_completed` and keeps it on `send_failed`.
	 */
	lastSendSupersedesDraftId: string | null;
	/** Body of the most recent `POST .../send`, for the B2 recovery draft on failure. */
	lastSendMailRequest: MailRequest | null;
}

const now = new Date('2026-04-21T08:00:00.000Z');
let draftSequence = 100;

function iso(minutesAgo: number): string {
	return new Date(now.getTime() - minutesAgo * 60_000).toISOString();
}

function folderKey(accountId: number, folderName: string): string {
	return `${accountId}:${folderName}`;
}

function makeSummary(index: number): MailSummaryResponse {
	const stableId = `msg-${index.toString().padStart(2, '0')}`;
	return {
		id: index,
		stableId,
		folderName: 'INBOX',
		subject: index === 1 ? 'Projektové podklady' : `Testovací zpráva ${index}`,
		sender:
			index === 1
				? 'Jana Novak <jana@example.com>'
				: `Odesílatel ${index} <sender${index}@example.com>`,
		recipientsTo: 'me@example.com',
		receivedAt: iso(index * 17),
		seen: index > 3,
		flagged: index === 2,
		answered: index === 3,
		hasAttachments: index === 1,
		messageId: `<${stableId}@example.com>`
	};
}

function makeDetail(summary: MailSummaryResponse): MailDetailResponse {
	const attachments: AttachmentResponse[] = summary.hasAttachments
		? [
				{
					partPath: '2',
					fileName: 'brief.pdf',
					contentType: 'application/pdf',
					size: 2048
				}
			]
		: [];

	return {
		stableId: summary.stableId,
		folderName: summary.folderName,
		subject: summary.subject,
		sender: summary.sender,
		// The seventh asks for its replies elsewhere, as a web form does.
		replyTo: summary.stableId === 'msg-07' ? 'zakaznik@example.com' : null,
		recipientsTo: 'tester@example.com',
		recipientsCc: '',
		recipientsBcc: '',
		receivedAt: summary.receivedAt,
		seen: summary.seen,
		flagged: summary.flagged,
		answered: summary.answered,
		messageId: `<${summary.stableId}@example.com>`,
		inReplyTo: '',
		references: '',
		hasAttachments: summary.hasAttachments,
		attachments,
		// The first message is signed, as a document from an authority usually is,
		// so every screen that opens it shows the signature line.
		protection: summary.stableId === 'msg-01' ? 'SMIME_SIGNED' : 'NONE'
	};
}

/**
 * The plain text of a fixture message: what a reply or forward quotes, and what
 * the content endpoint serves for a seeded message that has no content of its
 * own. The backend quotes the real body; the mock keeps one line per message.
 */
export function plainBodyFor(detail: MailDetailResponse): string {
	return `Text zprávy ${detail.subject}`;
}

/**
 * The remote-image flags of the content endpoint, derived as
 * `MailFacade.getMessageContentOnly` derives them: in a folder with the JUNK
 * role the allow-list is neither applied nor offered, anywhere else the sender
 * is looked up in the account's list.
 */
export function remoteImageFlagsFor(
	detail: MailDetailResponse,
	senderEmail: string
): Pick<MailContentResponse, 'remoteImagesAllowedForSender' | 'remoteImageTrustOffered'> {
	const owner = Object.entries(fixtureState.messagesByFolder).find(([, messages]) =>
		messages.some((message) => message.stableId === detail.stableId)
	);
	const accountId = owner ? Number(owner[0].split(':')[0]) : null;
	const folders = accountId === null ? [] : (fixtureState.foldersByAccount[accountId] ?? []);
	const inJunk = folders.some(
		(folder) => folder.folderRef === detail.folderName && folder.role === 'JUNK'
	);
	const trusted =
		accountId !== null &&
		(fixtureState.remoteImageAllowlist[accountId] ?? []).includes(senderEmail.trim().toLowerCase());
	return { remoteImagesAllowedForSender: !inJunk && trusted, remoteImageTrustOffered: !inJunk };
}

function pageOf<T>(content: T[], page: number, size: number): PagedResponse<T> {
	const start = page * size;
	const slice = content.slice(start, start + size);
	const totalPages = Math.max(1, Math.ceil(content.length / size));
	return {
		content: slice,
		page,
		size,
		totalPages,
		totalElements: content.length,
		first: page === 0,
		last: page >= totalPages - 1
	};
}

const inboxMessages = Array.from({ length: 25 }, (_, index) => makeSummary(index + 1));
// A single 3-message conversation (subject "Plán vydání" + two replies) so the
// grouped view's in-row expand can be exercised. ARCHIVE is otherwise empty and
// no other test asserts its contents, so this seed is blast-radius free. All
// seen, keeping the folder's unread badge (0) consistent.
const archiveMessages: MailSummaryResponse[] = [
	{
		...makeSummary(61),
		stableId: 'arch-01',
		folderName: 'ARCHIVE',
		subject: 'Plán vydání',
		sender: 'Petr Marek <petr@example.com>',
		receivedAt: iso(600),
		seen: true,
		flagged: false,
		answered: false,
		hasAttachments: false
	},
	{
		...makeSummary(62),
		stableId: 'arch-02',
		folderName: 'ARCHIVE',
		subject: 'Re: Plán vydání',
		sender: 'Jana Novak <jana@example.com>',
		receivedAt: iso(400),
		seen: true,
		flagged: false,
		answered: false,
		hasAttachments: false
	},
	{
		...makeSummary(63),
		stableId: 'arch-03',
		folderName: 'ARCHIVE',
		subject: 'Re: Plán vydání',
		sender: 'Petr Marek <petr@example.com>',
		receivedAt: iso(200),
		seen: true,
		flagged: false,
		answered: false,
		hasAttachments: false
	}
];
// A junked member of the ARCHIVE "Plán vydání" thread. Without it the "skip
// trash/junk members" branch of the cross-folder filter is dead code under test:
// the trash fixtures deliberately carry a subject no live thread shares. JUNK is
// otherwise empty and only ever used as a move target, so this is blast-radius
// free.
const junkMessages: MailSummaryResponse[] = [
	{
		...makeSummary(65),
		stableId: 'junk-plan-01',
		folderName: 'JUNK',
		subject: 'Re: Plán vydání',
		receivedAt: iso(250),
		seen: true,
		flagged: false,
		answered: false,
		hasAttachments: false
	}
];
const sentMessages: MailSummaryResponse[] = [
	{
		...makeSummary(31),
		stableId: 'sent-01',
		folderName: 'SENT',
		subject: 'Odeslaná zpráva',
		seen: true,
		hasAttachments: false
	},
	// The user's own reply inside the ARCHIVE "Plán vydání" thread. Sent is one of
	// the folders a conversation never spans, so this copy must stay out of the
	// ARCHIVE row's badge and out of its expanded members — the negative half of
	// the scope, mirroring junk-plan-01 and draft-plan-01. The cross-folder seam
	// that is still shown lives in seedInboxThreadMember().
	{
		...makeSummary(64),
		stableId: 'sent-plan-01',
		folderName: 'SENT',
		subject: 'Re: Plán vydání',
		receivedAt: iso(300),
		seen: true,
		flagged: false,
		answered: false,
		hasAttachments: false
	}
];
const draftMessages: MailSummaryResponse[] = [
	{
		...makeSummary(42),
		stableId: 'draft-42',
		folderName: 'DRAFTS',
		subject: 'Rozepsaný koncept',
		seen: true,
		hasAttachments: false
	},
	// A second draft so keyboard tests can exercise a row change in Drafts
	// (arrows must not open the composer — only Enter/Space does).
	{
		...makeSummary(43),
		stableId: 'draft-43',
		folderName: 'DRAFTS',
		subject: 'Druhý rozepsaný koncept',
		seen: true,
		hasAttachments: false
	},
	// A half-written reply to the ARCHIVE "Plán vydání" thread. It must not raise
	// that conversation's count nor appear among its expanded members — an unsent
	// draft is not part of the conversation yet, and a draft row opened from the
	// ARCHIVE list would go to the reader instead of the composer.
	{
		...makeSummary(44),
		stableId: 'draft-plan-01',
		folderName: 'DRAFTS',
		subject: 'Re: Plán vydání',
		receivedAt: iso(150),
		seen: true,
		flagged: false,
		answered: false,
		hasAttachments: false
	}
];
// Two messages so the trash permanent-delete flow can exercise both the
// single-row Delete and the select-all bulk path.
const trashMessages: MailSummaryResponse[] = [
	{
		...makeSummary(51),
		stableId: 'trash-01',
		folderName: 'TRASH',
		// "e-mail", not "zpráva" — the search e2e counts fixture matches for
		// the query "zpráva" and trash rows must stay out of that result set.
		subject: 'Smazaný e-mail 1',
		seen: true,
		hasAttachments: false
	},
	{
		...makeSummary(52),
		stableId: 'trash-02',
		folderName: 'TRASH',
		subject: 'Smazaný e-mail 2',
		seen: true,
		hasAttachments: false
	}
];
const allMessages = [
	...inboxMessages,
	...archiveMessages,
	...junkMessages,
	...sentMessages,
	...draftMessages,
	...trashMessages
];

function createInitialState(): E2EFixtureState {
	return {
		// The app lists accounts by name and starts on the first one. Most tests
		// start on account 1, so its name has to stay the first of these two.
		accounts: [
			{
				id: 1,
				accountName: 'Pracovní účet',
				email: 'tester@example.com',
				displayName: 'Tester',
				signature: null,
				signatureAutoInsert: true,
				providerId: 1,
				providerName: 'Example Mail',
				imapHost: 'imap.example.com',
				imapPort: 993,
				imapUseSsl: true,
				smtpHost: 'smtp.example.com',
				smtpPort: 465,
				smtpUseSsl: true,
				username: 'tester@example.com',
				authType: 'PASSWORD',
				oauth2Provider: null,
				active: true,
				requiresReauth: false,
				lastSyncAt: iso(5),
				lastError: null,
				lastErrorCode: null,
				lastErrorArgs: {}
			},
			{
				id: 2,
				accountName: 'Soukromý účet',
				email: 'personal@another.test',
				displayName: null,
				signature: null,
				signatureAutoInsert: true,
				providerId: 2,
				providerName: 'Another Mail',
				imapHost: 'imap.another.test',
				imapPort: 993,
				imapUseSsl: true,
				smtpHost: 'smtp.another.test',
				smtpPort: 587,
				smtpUseSsl: true,
				username: 'personal@another.test',
				authType: 'PASSWORD',
				oauth2Provider: null,
				active: true,
				requiresReauth: false,
				lastSyncAt: null,
				lastError: null,
				lastErrorCode: null,
				lastErrorArgs: {}
			}
		],
		providers: [
			{
				id: 1,
				name: 'Example Mail',
				imapHost: 'imap.example.com',
				imapPort: 993,
				imapSsl: true,
				smtpHost: 'smtp.example.com',
				smtpPort: 465,
				smtpSsl: true,
				domains: 'example.com'
			},
			{
				id: 2,
				name: 'Another Mail',
				imapHost: 'imap.another.test',
				imapPort: 993,
				imapSsl: true,
				smtpHost: 'smtp.another.test',
				smtpPort: 587,
				smtpSsl: true,
				domains: 'another.test'
			},
			{
				id: 3,
				name: 'Google',
				imapHost: 'imap.gmail.com',
				imapPort: 993,
				imapSsl: true,
				smtpHost: 'smtp.gmail.com',
				smtpPort: 465,
				smtpSsl: true,
				domains: 'gmail.com',
				supportsOauth2: true,
				oauth2RegistrationId: 'google'
			},
			{
				id: 4,
				name: 'Microsoft',
				imapHost: 'outlook.office365.com',
				imapPort: 993,
				imapSsl: true,
				smtpHost: 'smtp-mail.outlook.com',
				smtpPort: 587,
				smtpSsl: true,
				domains: 'outlook.com,hotmail.com,office365.com',
				supportsOauth2: true,
				oauth2RegistrationId: 'microsoft'
			},
			{
				id: 5,
				name: 'Seznam',
				imapHost: 'imap.seznam.cz',
				imapPort: 993,
				imapSsl: true,
				smtpHost: 'smtp.seznam.cz',
				smtpPort: 465,
				smtpSsl: true,
				domains: 'seznam.cz,email.cz,post.cz'
			}
		],
		foldersByAccount: {
			1: [
				{
					displayName: 'Doručené',
					folderRef: 'INBOX',
					unreadCount: 3,
					role: 'INBOX',
					parentRef: null
				},
				{
					displayName: 'Odeslané',
					folderRef: 'SENT',
					unreadCount: 0,
					role: 'SENT',
					parentRef: null
				},
				{
					displayName: 'Koncepty',
					folderRef: 'DRAFTS',
					unreadCount: 0,
					role: 'DRAFTS',
					parentRef: null
				},
				{ displayName: 'Spam', folderRef: 'JUNK', unreadCount: 0, role: 'JUNK', parentRef: null },
				{
					displayName: 'Archiv',
					folderRef: 'ARCHIVE',
					unreadCount: 0,
					role: 'ARCHIVE',
					parentRef: null
				},
				{ displayName: 'Koš', folderRef: 'TRASH', unreadCount: 0, role: 'TRASH', parentRef: null },
				// A user folder with a subfolder, so the sidebar's nested list and the
				// Move to menu's group are in every scan. The ref carries the server's
				// delimiter as a real one would; the client never reads it.
				{
					displayName: 'Projekty',
					folderRef: 'Projekty',
					unreadCount: 0,
					role: 'USER',
					parentRef: null
				},
				{
					displayName: '2024',
					folderRef: 'Projekty/2024',
					unreadCount: 0,
					role: 'USER',
					parentRef: 'Projekty'
				}
			],
			2: [
				{
					displayName: 'Doručené',
					folderRef: 'INBOX',
					unreadCount: 0,
					role: 'INBOX',
					parentRef: null
				}
			]
		},
		messagesByFolder: {
			[folderKey(1, 'INBOX')]: inboxMessages.map((message) => ({ ...message })),
			[folderKey(1, 'ARCHIVE')]: archiveMessages.map((message) => ({ ...message })),
			[folderKey(1, 'JUNK')]: junkMessages.map((message) => ({ ...message })),
			[folderKey(1, 'SENT')]: sentMessages.map((message) => ({ ...message })),
			[folderKey(1, 'DRAFTS')]: draftMessages.map((message) => ({ ...message })),
			[folderKey(1, 'TRASH')]: trashMessages.map((message) => ({ ...message })),
			[folderKey(2, 'INBOX')]: []
		},
		messageDetails: Object.fromEntries(
			allMessages.map((message) => [message.stableId, makeDetail(message)])
		),
		messageContents: Object.fromEntries(
			allMessages.map((message) => [
				message.stableId,
				{
					content:
						message.stableId === 'msg-01'
							? `<div><p onclick="window.__xss=1">HTML obsah pro <strong>${message.subject}</strong>.</p><script>window.__xss=1</script><img src="https://tracker.example.test/pixel.png" onerror="window.__xss=1" alt="tracker"><a href="javascript:alert(1)">nebezpečný odkaz</a><a href="https://example.com/safe">bezpečný odkaz</a></div>`
							: message.stableId === 'msg-02'
								? `<div><p>Newsletter pro <strong>${message.subject}</strong>.</p><img data-voxrox-remote-src="https://cdn.example.test/logo.png" alt="logo"></div>`
								: message.stableId === 'msg-04'
									? // A text/plain body exactly as the backend wraps it after
										// linkifying a bare URL (HtmlSanitizer.escapePlainText, audit F4).
										`<div class='mail-content-wrapper' style='all: revert;'><pre>Textová zpráva bez HTML.\nOdkaz: <a href="https://example.com/plain">https://example.com/plain</a> na konci.</pre></div>`
									: message.stableId === 'junk-plan-01'
										? // The one junk message, with a remote image: the case
											// where the allow-list is neither applied nor offered.
											`<div><p>Výhra pro <strong>${message.subject}</strong>.</p><img data-voxrox-remote-src="https://cdn.example.test/prize.png" alt="výhra"></div>`
										: `<p>HTML obsah pro <strong>${message.subject}</strong>.</p>`,
					senderEmail: 'newsletter@example.com'
				}
			])
		),
		// Neither address is the one the message fixtures carry
		// (newsletter@example.com), so every message still opens with its images
		// blocked. Account 2 has none: the empty state of the settings list.
		remoteImageAllowlist: {
			1: ['faktury@example.com', 'novinky@example.com'],
			2: []
		},
		contacts: [
			{
				id: 1,
				name: 'Jana',
				surname: 'Novak',
				note: 'Projekt',
				createdAt: iso(400),
				updatedAt: iso(30),
				emails: [
					{ id: 1, email: 'jana@example.com', label: 'WORK', primary: true },
					{ id: 2, email: 'jana.home@example.com', label: 'HOME', primary: false }
				],
				labels: [{ id: 1, name: 'Klienti' }]
			}
		],
		// jana@example.com is deliberately also contact 1's address: the merged
		// list must show it once, as the contact. jan.dvorak has no contact at
		// all, so it is the row that proves history reaches the typeahead.
		correspondentsByAccount: {
			1: [
				{ id: 1, email: 'jan.dvorak@example.com', name: 'Jan Dvorak' },
				{ id: 2, email: 'jana@example.com', name: 'Jana Novak' },
				{ id: 3, email: 'no-reply@example.com', name: null },
				// A second history-only row matching "jan", so forgetting the first
				// one leaves a suggestion for the highlight to move to.
				{ id: 4, email: 'jan.kral@example.com', name: 'Jan Kral' }
			],
			2: []
		},
		// "Rodina" deliberately has no contact: the sidebar must still list it
		// (with a zero badge), which is the case a used-labels-only view misses.
		contactLabels: [
			{ id: 1, name: 'Klienti' },
			{ id: 2, name: 'Rodina' }
		],
		draftsByAccount: {
			1: draftMessages.map((message) => ({ ...message })),
			2: []
		},
		attachments: {
			'msg-01:2': new Blob(['fixture attachment'], { type: 'application/pdf' })
		},
		lastSendId: null,
		lastSendAccountId: null,
		lastSendSupersedesDraftId: null,
		lastSendMailRequest: null
	};
}

export let fixtureState: E2EFixtureState = createInitialState();

export function resetFixtures(): E2EFixtureState {
	draftSequence = 100;
	homeFolderOfId = new Map();
	fixtureState = createInitialState();
	return fixtureState;
}

/**
 * Opt-in seed (`mail.e2e.trashThreadMember`): two trashed replies inside the
 * ARCHIVE "Plán vydání" thread. The default trash fixtures deliberately carry a
 * subject no live thread shares, which leaves the trash side of the
 * conversation scope untested in both directions — this seed covers both. From
 * ARCHIVE the two must stay out of the conversation (a deleted reply is not part
 * of the live thread, and the badge must not count it); from the Trash view the
 * conversation must be folder-scoped, so expanding it reveals the other trashed
 * reply and never the ARCHIVE or SENT members.
 *
 * Kept opt-in rather than added to `trashMessages`: the permanent-delete e2e
 * asserts on exactly the two default rows ("Trvale smazat 2 zprávy z koše?").
 */
export function seedTrashThreadMembers(): E2EFixtureState {
	const trashed: MailSummaryResponse[] = [
		{
			...makeSummary(66),
			stableId: 'trash-plan-01',
			folderName: 'TRASH',
			subject: 'Re: Plán vydání',
			receivedAt: iso(350),
			seen: true,
			flagged: false,
			answered: false,
			hasAttachments: false
		},
		{
			...makeSummary(67),
			stableId: 'trash-plan-02',
			folderName: 'TRASH',
			subject: 'Re: Plán vydání',
			receivedAt: iso(100),
			seen: true,
			flagged: false,
			answered: false,
			hasAttachments: false
		}
	];
	fixtureState.messagesByFolder[folderKey(1, 'TRASH')] = [
		...getFolderMessages(1, 'TRASH'),
		...trashed
	];
	for (const message of trashed) {
		fixtureState.messageDetails[message.stableId] = makeDetail(message);
	}
	return fixtureState;
}

/**
 * Opt-in seed (`mail.e2e.inboxThreadMember`): one received reply in INBOX that
 * belongs to the ARCHIVE "Plán vydání" thread — the cross-folder seam a
 * conversation really does span, now that Sent is excluded like Trash and Junk.
 * From ARCHIVE the row must count it and reveal it tagged with its folder, it
 * must open under INBOX rather than the folder in view, and a folder-scoped bulk
 * action fired from ARCHIVE must leave it alone.
 *
 * Kept opt-in rather than added to `inboxMessages`: the inbox fixture is exactly
 * 25 rows, which several tests take as one full page, and it carries the unread
 * count the folder heading asserts.
 */
export function seedInboxThreadMember(): E2EFixtureState {
	const received: MailSummaryResponse = {
		...makeSummary(68),
		stableId: 'inbox-plan-01',
		folderName: 'INBOX',
		subject: 'Re: Plán vydání',
		sender: 'Karel Dvorak <karel@example.com>',
		receivedAt: iso(300),
		seen: true,
		flagged: false,
		answered: false,
		hasAttachments: false
	};
	fixtureState.messagesByFolder[folderKey(1, 'INBOX')] = [
		...getFolderMessages(1, 'INBOX'),
		received
	];
	fixtureState.messageDetails[received.stableId] = makeDetail(received);
	return fixtureState;
}

/**
 * Opt-in seed (`mail.e2e.withheldDraft`): a draft another client stored
 * encrypted in S/MIME, as Thunderbird can. The content endpoint answers it as
 * the backend does, with the sentence of `mail.message.bodyEncryptedSmime` in
 * place of the body and `bodyWithheld` set, and the composer must not open it
 * for editing (content-rendering audit, F6).
 *
 * Kept opt-in rather than added to `draftMessages`: the Drafts list is counted
 * and walked by other tests, and every screen scan would carry the extra row.
 */
export function seedWithheldDraft(): E2EFixtureState {
	const draft: MailSummaryResponse = {
		...makeSummary(45),
		stableId: 'draft-encrypted',
		folderName: 'DRAFTS',
		subject: 'Zašifrovaný koncept',
		seen: true,
		hasAttachments: false
	};
	fixtureState.messagesByFolder[folderKey(1, 'DRAFTS')] = [
		...getFolderMessages(1, 'DRAFTS'),
		draft
	];
	fixtureState.messageDetails[draft.stableId] = {
		...makeDetail(draft),
		protection: 'SMIME_ENCRYPTED'
	};
	fixtureState.messageContents[draft.stableId] = {
		content: '',
		senderEmail: 'tester@example.com',
		withheld: {
			cs: 'Zpráva je zašifrovaná (S/MIME) a aplikace šifrované zprávy otevřít neumí. Přečtěte ji v programu, ve kterém máte svůj certifikát.',
			en: 'This message is encrypted (S/MIME), and the app cannot open encrypted messages. Read it in a program that holds your certificate.'
		}
	};
	return fixtureState;
}

/**
 * Opt-in seed (`mail.e2e.incompleteBody`): a message in the Inbox and a draft
 * of another client, each with a part the app left out as too large. The reader
 * is told; the composer must not open the draft for editing.
 */
export function seedIncompleteBody(): E2EFixtureState {
	for (const [id, stableId, folderName, subject] of [
		[46, 'incomplete-message', 'INBOX', 'Obří výpis'],
		[47, 'draft-incomplete', 'DRAFTS', 'Obří koncept']
	] as const) {
		const summary: MailSummaryResponse = {
			...makeSummary(id),
			stableId,
			folderName,
			subject,
			seen: true,
			hasAttachments: false
		};
		fixtureState.messagesByFolder[folderKey(1, folderName)] = [
			summary,
			...getFolderMessages(1, folderName)
		];
		fixtureState.messageDetails[stableId] = makeDetail(summary);
		fixtureState.messageContents[stableId] = {
			content: '<p>První část.</p><p><a href="https://example.com/">Celý výpis</a></p>',
			senderEmail: 'tester@example.com',
			incomplete: true
		};
	}
	return fixtureState;
}

/**
 * Drops every mailbox and everything that belongs to one. Contacts and their
 * labels deliberately stay: the address book belongs to the application, not to
 * an account, so it outlives the last mailbox — the harvested correspondence
 * cache (`correspondentsByAccount`) is the per-account half and does go.
 */
/**
 * A Gmail account a Google sign-in owns, beside the two password accounts. The
 * add-account wizard refuses its address before it opens the browser, since
 * signing in with it again would only renew that account's sign-in.
 */
export function seedOAuthAccount(): E2EFixtureState {
	fixtureState.accounts = [
		...fixtureState.accounts,
		{
			id: 3,
			accountName: 'Gmail',
			email: 'oauth.user@gmail.com',
			displayName: null,
			signature: null,
			signatureAutoInsert: true,
			providerId: null,
			providerName: 'Gmail',
			imapHost: 'imap.gmail.com',
			imapPort: 993,
			imapUseSsl: true,
			smtpHost: 'smtp.gmail.com',
			smtpPort: 465,
			smtpUseSsl: true,
			username: 'oauth.user@gmail.com',
			authType: 'OAUTH2',
			oauth2Provider: 'google',
			active: true,
			requiresReauth: false,
			lastSyncAt: null,
			lastError: null,
			lastErrorCode: null,
			lastErrorArgs: {}
		}
	];
	return fixtureState;
}

/** The Gmail account {@link seedOAuthAccount} adds. */
const OAUTH_ACCOUNT_ID = 3;

/**
 * Flags the Gmail account a Google sign-in owns for a new sign-in, with the
 * standing error that flagged it, the way ImapConnectionManager leaves an
 * account whose sign-in the provider refused. The account list offers its
 * sign-in-again button for it.
 */
export function requireOAuthAccountReauth(): E2EFixtureState {
	fixtureState.accounts = fixtureState.accounts.map((account) =>
		account.id === OAUTH_ACCOUNT_ID
			? {
					...account,
					requiresReauth: true,
					lastError:
						'Poskytovatel pošty odmítl aplikaci přístup ke schránce. Přihlaste se znovu tlačítkem Znovu přihlásit v Nastavení, Účty.',
					lastErrorCode: 'OAUTH2_IMAP_ACCESS_DENIED',
					lastErrorArgs: {}
				}
			: account
	);
	return fixtureState;
}

/**
 * What a sign-in again does on the backend once its callback lands
 * (ExternalProviderLoginService): the flag goes, and the standing error with
 * it. The e2e build opens no browser, so a test stands in for the callback.
 */
export function completeReauth(accountId: number): void {
	fixtureState.accounts = fixtureState.accounts.map((account) =>
		account.id === accountId
			? {
					...account,
					requiresReauth: false,
					lastError: null,
					lastErrorCode: null,
					lastErrorArgs: {}
				}
			: account
	);
}

/**
 * A password account on servers typed in by hand. The backend gives such an
 * account no provider and names it by `account.provider.custom`, so the
 * account screen shows its "custom configuration" badge — which no other
 * fixture account reaches.
 */
export function seedCustomAccount(): E2EFixtureState {
	fixtureState.accounts = [
		...fixtureState.accounts,
		{
			id: 4,
			accountName: 'Firemní server',
			email: 'tester@firma.test',
			displayName: null,
			signature: null,
			signatureAutoInsert: true,
			providerId: null,
			providerName: 'Vlastní',
			imapHost: 'mail.firma.test',
			imapPort: 993,
			imapUseSsl: true,
			smtpHost: 'mail.firma.test',
			smtpPort: 465,
			smtpUseSsl: true,
			username: 'tester@firma.test',
			authType: 'PASSWORD',
			oauth2Provider: null,
			active: true,
			requiresReauth: false,
			lastSyncAt: null,
			lastError: null,
			lastErrorCode: null,
			lastErrorArgs: {}
		}
	];
	return fixtureState;
}

/**
 * A password account on the Seznam provider, whose password field explains
 * when an app password is needed (only with two-factor authentication). No
 * other fixture account has a provider with an app-password rule.
 */
export function seedSeznamAccount(): E2EFixtureState {
	fixtureState.accounts = [
		...fixtureState.accounts,
		{
			id: 5,
			accountName: 'Seznam',
			email: 'jana@seznam.cz',
			displayName: null,
			signature: null,
			signatureAutoInsert: true,
			providerId: 5,
			providerName: 'Seznam',
			imapHost: 'imap.seznam.cz',
			imapPort: 993,
			imapUseSsl: true,
			smtpHost: 'smtp.seznam.cz',
			smtpPort: 465,
			smtpUseSsl: true,
			username: 'jana@seznam.cz',
			authType: 'PASSWORD',
			oauth2Provider: null,
			active: true,
			requiresReauth: false,
			lastSyncAt: null,
			lastError: null,
			lastErrorCode: null,
			lastErrorArgs: {}
		}
	];
	return fixtureState;
}

export function clearAccounts(): E2EFixtureState {
	fixtureState.accounts = [];
	fixtureState.foldersByAccount = {};
	fixtureState.messagesByFolder = {};
	fixtureState.correspondentsByAccount = {};
	fixtureState.draftsByAccount = {};
	return fixtureState;
}

export function listPage<T>(items: T[], url: URL): PagedResponse<T> {
	const page = Number(url.searchParams.get('page') ?? '0');
	const size = Number(url.searchParams.get('size') ?? '25');
	return pageOf(items, Number.isFinite(page) ? page : 0, Number.isFinite(size) ? size : 25);
}

export function getFolderMessages(accountId: number, folderName: string): MailSummaryResponse[] {
	return fixtureState.messagesByFolder[folderKey(accountId, folderName)] ?? [];
}

/**
 * Collapses a folder's messages into conversations for the grouped listing
 * mock. The real backend groups by `thread_id`; fixtures carry no thread ids,
 * so this stand-in groups by normalized subject (strips Re:/Fwd: prefixes) —
 * enough to exercise multi-message rows and the count badge. Mirrors the
 * backend's cross-folder contract: the representative is the newest message in
 * the folder in view and `unreadCount` counts that folder's own messages, while
 * `messageCount` spans whatever {@link conversationPool} says the view covers.
 * Conversations are ordered newest-representative first.
 */
export function conversationsOf(
	accountId: number,
	folderName: string
): ConversationSummaryResponse[] {
	const folderMessages = getFolderMessages(accountId, folderName);
	const pool = conversationPool(accountId, folderName);

	const groups = new Map<string, MailSummaryResponse[]>();
	for (const message of folderMessages) {
		const key = normalizeSubject(message.subject);
		const bucket = groups.get(key);
		if (bucket) bucket.push(message);
		else groups.set(key, [message]);
	}
	return [...groups.entries()]
		.map(([key, folderMembers]) => {
			const latest = [...folderMembers].sort((a, b) => b.receivedAt.localeCompare(a.receivedAt))[0];
			const members = pool.filter((message) => normalizeSubject(message.subject) === key);
			/*
			 * Rooted at the thread's oldest message, not at whichever message
			 * represents it in this folder right now. A conversation id names the
			 * conversation in the backend, so it survives its newest message being
			 * deleted — and code leans on that: the restore of the reading cursor
			 * after the open message is deleted asks for the thread it was in, and
			 * an id that moved with the representative made that request resolve to
			 * nothing. Deleting the root still changes it, which no fixture does.
			 */
			const root = [...members].sort((a, b) => a.receivedAt.localeCompare(b.receivedAt))[0];
			return {
				threadId: `thread-${seededIdOf((root ?? latest).stableId)}`,
				latest,
				messageCount: members.length,
				// Folder-scoped on purpose, like the backend: marking read from this
				// listing only reaches the folder's own messages.
				unreadCount: folderMembers.filter((m) => !m.seen).length,
				folderMessageIds: folderMembers.map((m) => m.stableId)
			} satisfies ConversationSummaryResponse;
		})
		.sort((a, b) => b.latest.receivedAt.localeCompare(a.latest.receivedAt));
}

function folderRoleOf(accountId: number, folderName: string): string | undefined {
	return (fixtureState.foldersByAccount[accountId] ?? []).find(
		(folder) => folder.folderRef === folderName
	)?.role;
}

/** Every message of the account, in folder-key order. */
function accountMessages(accountId: number): MailSummaryResponse[] {
	return Object.entries(fixtureState.messagesByFolder)
		.filter(([key]) => key.startsWith(`${accountId}:`))
		.flatMap(([, items]) => items);
}

/**
 * The messages one folder's conversation view spans — the mock's single scope
 * resolution, mirroring the backend's `ConversationScope`. Both the listing's
 * `messageCount` and the member list served by {@link threadOf} come from it, so
 * a fixture can never produce a badge the expanded rows disagree with (the real
 * server has the same property, which is what lets the client skip the check).
 *
 * Trash/Junk/Drafts/Sent views stay folder-scoped. Every other view spans the
 * account minus those folders, with copies of one mail (a shared `messageId` —
 * Gmail's INBOX + All Mail) collapsed to the copy in the folder in view, exactly
 * as the backend's `COUNT(DISTINCT COALESCE(message_id, stable_id))` counts
 * them. Sent is excluded like the rest since the conversation in a receiving
 * folder is about the mail that arrived (`MailFacade.CONVERSATION_EXCLUDED_ROLES`).
 */
const CONVERSATION_EXCLUDED_ROLES = ['TRASH', 'JUNK', 'DRAFTS', 'SENT'];

function conversationPool(accountId: number, folderName: string): MailSummaryResponse[] {
	const role = folderRoleOf(accountId, folderName);
	if (role && CONVERSATION_EXCLUDED_ROLES.includes(role)) {
		return getFolderMessages(accountId, folderName);
	}
	const excluded = new Set(
		(fixtureState.foldersByAccount[accountId] ?? [])
			.filter((folder) => folder.role && CONVERSATION_EXCLUDED_ROLES.includes(folder.role))
			.map((folder) => folderKey(accountId, folder.folderRef))
	);
	const pool = Object.entries(fixtureState.messagesByFolder)
		.filter(([key]) => key.startsWith(`${accountId}:`) && !excluded.has(key))
		.flatMap(([, items]) => items);
	// set() on an existing key keeps its insertion position, so replacing the
	// surviving copy never reorders the pool.
	const byIdentity = new Map<string, MailSummaryResponse>();
	for (const message of pool) {
		const identity = message.messageId ? `mid:${message.messageId}` : `sid:${message.stableId}`;
		const kept = byIdentity.get(identity);
		if (!kept || survivesCollapse(message, kept, folderName)) {
			byIdentity.set(identity, message);
		}
	}
	return [...byIdentity.values()];
}

/**
 * Which copy of one mail survives the collapse — mirrors the backend's
 * `ConversationViewService.survivesCollapse`. A copy in the folder in view beats one outside
 * it; among copies inside the folder the newest wins, so the surviving copy is
 * the same message the listing picks as the row's representative. The client
 * drops the parent row by stableId and relies on exactly that.
 */
function survivesCollapse(
	candidate: MailSummaryResponse,
	kept: MailSummaryResponse,
	folderName: string
): boolean {
	const candidateInView = candidate.folderName === folderName;
	if (candidateInView !== (kept.folderName === folderName)) {
		return candidateInView;
	}
	if (!candidateInView) return false;
	return candidate.receivedAt > kept.receivedAt;
}

/**
 * Reconstructs a thread for the {@code /threads/{threadId}} mock. Fixture thread
 * ids are `thread-${seededIdOf(root.stableId)}` (see {@link conversationsOf}),
 * so a move, which changes the root's id, keeps the thread's. This finds
 * that message, then collects the ones sharing its normalized subject, ascending
 * by receivedAt (the threadPosition proxy). Returns null when the id resolves to
 * no message (404) — which is also what a deleted root gives, as the backend
 * would not.
 *
 * `folderName` scopes the members to that folder's conversation view via
 * {@link conversationPool} — the same set its `messageCount` was taken from, so
 * `messages.length` equals that badge. Omitted, the whole account-wide thread
 * comes back. `rootMessageId` is always taken from the unscoped thread, like the
 * backend's `findThreadRootMessageIds`: the root is a property of the
 * conversation, not of the folder it is being viewed from.
 */
export function threadOf(
	accountId: number,
	threadId: string,
	folderName?: string
): ThreadResponse | null {
	const rootId = threadId.replace(/^thread-/, '');
	const all = accountMessages(accountId);
	const anchor = all.find((message) => seededIdOf(message.stableId) === rootId);
	if (!anchor) return null;
	const subjectKey = normalizeSubject(anchor.subject);
	const inThread = (message: MailSummaryResponse) =>
		normalizeSubject(message.subject) === subjectKey;
	const byReceivedAt = (a: MailSummaryResponse, b: MailSummaryResponse) =>
		a.receivedAt.localeCompare(b.receivedAt);

	const root = [...all.filter(inThread)].sort(byReceivedAt)[0];
	const pool = folderName == null ? all : conversationPool(accountId, folderName);
	const members = pool.filter(inThread).sort(byReceivedAt);
	return {
		threadId,
		rootMessageId: root ? `<${seededIdOf(root.stableId)}@example.com>` : null,
		participantsTotal: members.length,
		// Folder-scoped when scoped, like the backend — it mirrors the row's
		// unreadCount, which counts only what marking read from that row reaches.
		unreadCount: members.filter(
			(message) => !message.seen && (folderName == null || message.folderName === folderName)
		).length,
		messages: members
	};
}

function normalizeSubject(subject: string): string {
	return subject
		.replace(/^((re|fwd?|fw)\s*:\s*)+/i, '')
		.trim()
		.toLowerCase();
}

export function replaceFolderMessages(
	accountId: number,
	folderName: string,
	messages: MailSummaryResponse[]
): void {
	fixtureState.messagesByFolder[folderKey(accountId, folderName)] = messages;
}

export function incrementFolderUnreadCount(
	accountId: number,
	folderName: string,
	count: number
): void {
	fixtureState.foldersByAccount[accountId] = (fixtureState.foldersByAccount[accountId] ?? []).map(
		(folder) =>
			folder.folderRef === folderName
				? { ...folder, unreadCount: Math.max(0, folder.unreadCount + count) }
				: folder
	);
}

/**
 * Sets (or clears) the account's standing error, the way a backend sync pass
 * would. The `sync_failed` notification carries only the code; the localized
 * text lives on the account and the client refetches it, so a test driving the
 * notification has to move both together.
 */
export function setAccountSyncError(
	accountId: number,
	errorCode: string | null,
	detail: string | null
): void {
	fixtureState.accounts = fixtureState.accounts.map((account) =>
		account.id === accountId
			? { ...account, lastError: detail, lastErrorCode: errorCode, lastErrorArgs: {} }
			: account
	);
}

export function upsertAccount(
	body: AccountCreateRequest | AccountUpdateRequest,
	id = Math.max(0, ...fixtureState.accounts.map((account) => account.id)) + 1
): AccountResponse {
	const existing = fixtureState.accounts.find((account) => account.id === id);
	const providerFromBody =
		body.providerId != null
			? (fixtureState.providers.find((item) => item.id === body.providerId) ?? null)
			: null;

	// Denormalization rules (mirror of the backend):
	//  - body.providerId → copy from the template, providerName = template name
	//  - body.imap/smtp → custom config, providerId=null, providerName="Vlastní"
	//  - neither of them (PATCH) → keep existing
	const hasCustomServer = body.imap != null || body.smtp != null;
	const existingHasProvider = existing?.providerId != null;
	const providerKept =
		!providerFromBody && !hasCustomServer && existingHasProvider
			? (fixtureState.providers.find((item) => item.id === existing!.providerId) ?? null)
			: null;

	let providerId: number | null;
	let providerName: string | null;
	let imapHost: string;
	let imapPort: number;
	let imapUseSsl: boolean;
	let smtpHost: string;
	let smtpPort: number;
	let smtpUseSsl: boolean;

	if (providerFromBody) {
		providerId = providerFromBody.id;
		providerName = providerFromBody.name;
		imapHost = providerFromBody.imapHost;
		imapPort = providerFromBody.imapPort;
		imapUseSsl = providerFromBody.imapSsl;
		smtpHost = providerFromBody.smtpHost;
		smtpPort = providerFromBody.smtpPort;
		smtpUseSsl = providerFromBody.smtpSsl;
	} else if (hasCustomServer) {
		providerId = null;
		providerName = 'Vlastní';
		imapHost = body.imap?.host ?? existing?.imapHost ?? 'imap.example.com';
		imapPort = body.imap?.port ?? existing?.imapPort ?? 993;
		imapUseSsl = body.imap?.useSsl ?? existing?.imapUseSsl ?? true;
		smtpHost = body.smtp?.host ?? existing?.smtpHost ?? 'smtp.example.com';
		smtpPort = body.smtp?.port ?? existing?.smtpPort ?? 465;
		smtpUseSsl = body.smtp?.useSsl ?? existing?.smtpUseSsl ?? true;
	} else if (providerKept) {
		providerId = providerKept.id;
		providerName = providerKept.name;
		imapHost = existing!.imapHost;
		imapPort = existing!.imapPort;
		imapUseSsl = existing!.imapUseSsl;
		smtpHost = existing!.smtpHost;
		smtpPort = existing!.smtpPort;
		smtpUseSsl = existing!.smtpUseSsl;
	} else {
		providerId = existing?.providerId ?? null;
		providerName = existing?.providerName ?? null;
		imapHost = existing?.imapHost ?? 'imap.example.com';
		imapPort = existing?.imapPort ?? 993;
		imapUseSsl = existing?.imapUseSsl ?? true;
		smtpHost = existing?.smtpHost ?? 'smtp.example.com';
		smtpPort = existing?.smtpPort ?? 465;
		smtpUseSsl = existing?.smtpUseSsl ?? true;
	}

	const account: AccountResponse = {
		id,
		accountName: body.accountName ?? existing?.accountName ?? 'Nový účet',
		email: body.email ?? existing?.email ?? 'new@example.com',
		displayName: body.displayName ?? existing?.displayName ?? null,
		signature: ('signature' in body ? body.signature : undefined) ?? existing?.signature ?? null,
		signatureAutoInsert:
			('signatureAutoInsert' in body ? body.signatureAutoInsert : undefined) ??
			existing?.signatureAutoInsert ??
			true,
		providerId,
		providerName,
		imapHost,
		imapPort,
		imapUseSsl,
		smtpHost,
		smtpPort,
		smtpUseSsl,
		username: body.username ?? existing?.username ?? body.email ?? 'new@example.com',
		authType: existing?.authType ?? 'PASSWORD',
		oauth2Provider: existing?.oauth2Provider ?? null,
		active: ('active' in body ? body.active : undefined) ?? existing?.active ?? true,
		requiresReauth: existing?.requiresReauth ?? false,
		lastSyncAt: existing?.lastSyncAt ?? null,
		lastError: existing?.lastError ?? null,
		lastErrorCode: existing?.lastErrorCode ?? null,
		lastErrorArgs: existing?.lastErrorArgs ?? {}
	};

	if (existing) {
		fixtureState.accounts = fixtureState.accounts.map((item) => (item.id === id ? account : item));
	} else {
		fixtureState.accounts.push(account);
		fixtureState.foldersByAccount[id] = [
			{
				displayName: 'Doručené',
				folderRef: 'INBOX',
				unreadCount: 0,
				role: 'INBOX',
				parentRef: null
			}
		];
		fixtureState.messagesByFolder[folderKey(id, 'INBOX')] = [];
		fixtureState.correspondentsByAccount[id] = [];
		fixtureState.draftsByAccount[id] = [];
	}

	return account;
}

export function upsertContact(
	body: ContactCreateRequest | ContactUpdateRequest,
	id = Math.max(0, ...fixtureState.contacts.map((contact) => contact.id)) + 1
): ContactResponse {
	const contacts = fixtureState.contacts;
	const existing = contacts.find((contact) => contact.id === id);
	const emails: ContactEmailResponse[] =
		body.emails?.map((email, index) => ({
			id: existing?.emails[index]?.id ?? index + 1,
			email: email.email,
			label: email.label ?? null,
			primary: index === 0
		})) ??
		existing?.emails ??
		[];
	// Mirrors the backend: an explicit labelIds replaces the set (empty clears
	// it), an absent one keeps what the contact already had. Unknown ids are
	// dropped rather than invented, so a fixture cannot fake a label into being.
	const known = fixtureState.contactLabels;
	const labels: ContactLabelResponse[] =
		body.labelIds == null
			? (existing?.labels ?? [])
			: body.labelIds
					.map((labelId) => known.find((label) => label.id === labelId))
					.filter((label): label is ContactLabelResponse => label != null);
	const contact: ContactResponse = {
		id,
		name: body.name ?? existing?.name ?? null,
		surname: body.surname ?? existing?.surname ?? null,
		note: body.note ?? existing?.note ?? null,
		emails,
		labels,
		createdAt: existing?.createdAt ?? iso(0),
		updatedAt: iso(0)
	};

	fixtureState.contacts = existing
		? contacts.map((item) => (item.id === id ? contact : item))
		: [...contacts, contact];
	return contact;
}

export function draftToSummary(
	accountId: number,
	body: DraftRequest,
	replaces?: string | null
): MailSummaryResponse {
	const id = (draftSequence += 1);
	const stableId = `draft-${id}`;
	const summary: MailSummaryResponse = {
		id,
		stableId,
		folderName: 'DRAFTS',
		subject: body.subject || '(bez předmětu)',
		sender:
			fixtureState.accounts.find((account) => account.id === accountId)?.email ??
			'tester@example.com',
		recipientsTo: body.to ?? null,
		receivedAt: iso(0),
		seen: true,
		flagged: false,
		answered: false,
		hasAttachments: Boolean(body.attachments?.length),
		messageId: `<${stableId}@example.com>`
	};
	if (replaces) {
		fixtureState.draftsByAccount[accountId] = (
			fixtureState.draftsByAccount[accountId] ?? []
		).filter((draft) => draft.stableId !== replaces);
		replaceFolderMessages(
			accountId,
			'DRAFTS',
			getFolderMessages(accountId, 'DRAFTS').filter((draft) => draft.stableId !== replaces)
		);
		delete fixtureState.messageDetails[replaces];
		delete fixtureState.messageContents[replaces];
	}
	fixtureState.draftsByAccount[accountId] = [
		summary,
		...(fixtureState.draftsByAccount[accountId] ?? [])
	];
	replaceFolderMessages(accountId, 'DRAFTS', [summary, ...getFolderMessages(accountId, 'DRAFTS')]);
	fixtureState.messageDetails[stableId] = {
		...makeDetail(summary),
		recipientsTo: body.to ?? '',
		recipientsCc: body.cc ?? '',
		recipientsBcc: body.bcc ?? '',
		inReplyTo: body.inReplyTo ?? '',
		references: body.references ?? '',
		hasAttachments: Boolean(body.attachments?.length)
	};
	fixtureState.messageContents[stableId] = {
		content: body.body ?? '',
		senderEmail: 'me@example.com'
	};
	return summary;
}

/**
 * Removes a message from every fixture index (folders, drafts listing,
 * detail/content). Used by DELETE /messages/{id} and by the SSE bridge when a
 * `send_completed` supersedes a draft.
 */
export function removeMessageEverywhere(stableId: string): void {
	for (const [key, messages] of Object.entries(fixtureState.messagesByFolder)) {
		fixtureState.messagesByFolder[key] = messages.filter(
			(message) => message.stableId !== stableId
		);
	}
	for (const [accountId, drafts] of Object.entries(fixtureState.draftsByAccount)) {
		fixtureState.draftsByAccount[Number(accountId)] = drafts.filter(
			(draft) => draft.stableId !== stableId
		);
	}
	delete fixtureState.messageDetails[stableId];
	delete fixtureState.messageContents[stableId];
}

/**
 * The folder each moved message's seeded id belongs to, by that id. Fixture ids
 * name no folder, so the first move of a message records the folder it was
 * seeded in, and moving it back there gives the seeded id again.
 */
let homeFolderOfId = new Map<string, string>();

/** The id a message was seeded under, before any move gave it another. */
function seededIdOf(stableId: string): string {
	return stableId.split('~')[0];
}

/**
 * Moves a message to another folder of its account, under the id the target
 * folder gives it. Nothing happens when the message is not in `sourceFolder`.
 *
 * The backend derives a message's stableId from its account, its folder and
 * its Message-ID (`MessageStableId`), so a moved message is a new row under a
 * new id, and anything still holding the old one holds a message that is gone.
 * A mock that kept the id let a search result survive Backspace with focus on
 * it, which the app never does: heard with NVDA in the listen of #1104. The
 * backend also drops the local row at once and lists the message again only
 * once the target folder syncs. The mock skips that wait and lists it at once.
 */
export function moveMessageToFolder(
	accountId: number,
	sourceFolder: string,
	stableId: string,
	targetFolder: string
): void {
	const sourceMessages = getFolderMessages(accountId, sourceFolder);
	const summary = sourceMessages.find((message) => message.stableId === stableId);
	if (!summary) return;

	const seededId = seededIdOf(stableId);
	const home = homeFolderOfId.get(seededId) ?? sourceFolder;
	homeFolderOfId.set(seededId, home);
	const movedId =
		targetFolder === home
			? seededId
			: `${seededId}~${targetFolder.replace(/[^A-Za-z0-9]/g, '').toLowerCase()}`;

	replaceFolderMessages(
		accountId,
		sourceFolder,
		sourceMessages.filter((message) => message.stableId !== stableId)
	);
	replaceFolderMessages(accountId, targetFolder, [
		{ ...summary, stableId: movedId, folderName: targetFolder },
		...getFolderMessages(accountId, targetFolder)
	]);

	const detail = fixtureState.messageDetails[stableId];
	if (detail) {
		fixtureState.messageDetails[movedId] = {
			...detail,
			stableId: movedId,
			folderName: targetFolder
		};
		delete fixtureState.messageDetails[stableId];
	}
	const content = fixtureState.messageContents[stableId];
	if (content) {
		fixtureState.messageContents[movedId] = content;
		delete fixtureState.messageContents[stableId];
	}
	for (const [key, blob] of Object.entries(fixtureState.attachments)) {
		if (!key.startsWith(`${stableId}:`)) continue;
		fixtureState.attachments[`${movedId}${key.slice(stableId.length)}`] = blob;
		delete fixtureState.attachments[key];
	}
}

export function replyFor(stableId: string, all: boolean): MailRequest {
	const detail = fixtureState.messageDetails[stableId];
	return {
		to: all
			? `${detail.replyTo ?? detail.sender}, ${detail.recipientsTo}`
			: (detail.replyTo ?? detail.sender),
		cc: all ? detail.recipientsCc : undefined,
		subject: detail.subject.startsWith('Re:') ? detail.subject : `Re: ${detail.subject}`,
		body: `\n\n--- Původní zpráva ---\n${plainBodyFor(detail)}`,
		inReplyTo: detail.messageId,
		references: detail.references || detail.messageId
	};
}

export function forwardFor(stableId: string): MailRequest {
	const detail = fixtureState.messageDetails[stableId];
	return {
		to: '',
		subject: detail.subject.startsWith('Fwd:') ? detail.subject : `Fwd: ${detail.subject}`,
		body: `\n\n--- Přeposlaná zpráva ---\n${plainBodyFor(detail)}`
	};
}

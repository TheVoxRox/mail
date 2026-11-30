import { strip, stripToNull } from '#lib/storedText.js';
import type { AttachmentRequest, DraftRequest, MailRequest } from '#lib/types.js';

/**
 * The most attachments a draft save or a send accepts: `@Size(max = 50)` on
 * the attachment list of both MailRequest and DraftRequest. It is not in the
 * client config, so it is written down here; request.test.ts holds it to the
 * `maxItems` the OpenAPI snapshot records for both.
 */
export const MAX_ATTACHMENTS = 50;

/**
 * The longest subject a send or a draft save accepts: `@Size(max = 500)` on
 * the subject of both MailRequest and DraftRequest, held to the OpenAPI
 * snapshot's `maxLength` by request.test.ts like MAX_ATTACHMENTS. Checked in
 * the composer before anything goes out, never enforced with maxlength
 * (docs/DECISIONS.md, "A length limit is checked and said").
 */
export const MAX_SUBJECT_LENGTH = 500;

/**
 * The subject's length as it goes on the wire (stripped, as buildMailRequest
 * and buildDraftRequest send it) when that is over MAX_SUBJECT_LENGTH, or
 * null when the backend would take it.
 */
export function subjectOverLimit(subject: string): number | null {
	const length = strip(subject).length;
	return length > MAX_SUBJECT_LENGTH ? length : null;
}

export interface ComposeAttachment extends AttachmentRequest {
	localId: string;
	size: number;
}

export interface ComposeDraft {
	to: string;
	cc: string;
	bcc: string;
	subject: string;
	body: string;
	attachments: ComposeAttachment[];
	inReplyTo: string | null;
	references: string | null;
}

/** A message with nothing in it: the safe-to-lose state of a compose whose prefill is its only copy. */
export function emptyComposeDraft(): ComposeDraft {
	return {
		to: '',
		cc: '',
		bcc: '',
		subject: '',
		body: '',
		attachments: [],
		inReplyTo: null,
		references: null
	};
}

function toAttachmentRequest(list: ComposeAttachment[]): AttachmentRequest[] | undefined {
	if (list.length === 0) return undefined;
	return list.map(({ fileName, contentType, base64Data }) => ({
		fileName,
		contentType,
		base64Data
	}));
}

export function buildMailRequest(draft: ComposeDraft): MailRequest {
	return {
		to: draft.to,
		cc: draft.cc || null,
		bcc: draft.bcc || null,
		// Without the whitespace around it (#lib/storedText.js), as typed spaces at
		// either end mean nothing to the recipient; the body is sent exactly as written.
		subject: strip(draft.subject),
		body: draft.body,
		attachments: toAttachmentRequest(draft.attachments),
		inReplyTo: draft.inReplyTo,
		references: draft.references
	};
}

export function buildDraftRequest(draft: ComposeDraft): DraftRequest {
	return {
		to: draft.to || null,
		cc: draft.cc || null,
		bcc: draft.bcc || null,
		subject: stripToNull(draft.subject),
		body: draft.body || null,
		attachments: toAttachmentRequest(draft.attachments),
		inReplyTo: draft.inReplyTo,
		references: draft.references
	};
}

/**
 * What the compose session compares to tell an edit from no change, on every
 * keystroke. An attachment counts by its `localId`, not its data: an
 * attachment is never changed in place, and its id is minted together with its
 * data wherever one is made (the picker, the prefill), so the id stands for
 * the content. With the data in here, every keystroke serialized each
 * attachment's whole base64 twice and every save left two copies of it alive,
 * which with large attachments made typing visibly lag.
 */
export function draftFingerprint(draft: ComposeDraft): string {
	return JSON.stringify({
		to: draft.to,
		cc: draft.cc,
		bcc: draft.bcc,
		subject: draft.subject,
		body: draft.body,
		inReplyTo: draft.inReplyTo,
		references: draft.references,
		attachments: draft.attachments.map(({ localId, fileName, contentType, size }) => ({
			localId,
			fileName,
			contentType,
			size
		}))
	});
}

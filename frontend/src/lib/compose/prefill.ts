import { prepareForward, prepareReply } from '#lib/api/mailWrite.js';
import type { AttachmentResponse, MailRequest } from '#lib/types.js';
import type { ComposeAttachment } from '#lib/compose/request.js';
import { composeSession, type ComposeSession } from '#lib/compose/session.js';
import { isMailHtml, mailHtmlToPlainText } from '#lib/mail/content-sanitizer.js';
import { blobToBase64 } from '#lib/base64.js';

export interface ComposePrefill extends Omit<MailRequest, 'attachments'> {
	replacesDraftId: string | null;
	attachments: ComposeAttachment[];
	/**
	 * The content is the compose session's newest save of the opened draft, not
	 * the server's copy of the revision opened: that save may still be waiting
	 * for the server, so the draft is not sent as-is but rebuilt from the fields.
	 */
	fromNewestSave: boolean;
	/**
	 * The account to compose from, when the content belongs to one: the account
	 * the newest save went to. Null leaves the From account as it is.
	 */
	accountId: number | null;
}

/**
 * A draft the composer does not open for editing (content-rendering audit, F6).
 * The content endpoint answered with the app's own sentence in place of the
 * draft's text, because the draft is encrypted or its text is too large, or
 * with the text less a part it could not read. Opened, the sentence became the draft's body, and the first save
 * replaced the draft on the server with it: an encrypted draft the user meant
 * to finish in the client that wrote it, or a text the app never read. A part
 * missing from the text would be gone from the server the same way.
 */
export interface WithheldDraft {
	withheld: true;
	/**
	 * The server's sentence saying why, as plain text in the app's language.
	 * Null when only a part of the draft is missing: the server then sends the rest
	 * of it, and the composer has its own sentence.
	 */
	reason: string | null;
}

export function isWithheldDraft(
	prefill: ComposePrefill | WithheldDraft | null
): prefill is WithheldDraft {
	return prefill != null && 'withheld' in prefill;
}

function fromMailRequest(
	request: MailRequest,
	overrides: Partial<ComposePrefill> = {}
): ComposePrefill {
	return {
		to: request.to ?? '',
		cc: request.cc ?? '',
		bcc: request.bcc ?? '',
		subject: request.subject ?? '',
		body: request.body ?? '',
		inReplyTo: request.inReplyTo ?? null,
		references: request.references ?? null,
		replacesDraftId: null,
		attachments: [],
		fromNewestSave: false,
		accountId: null,
		...overrides
	};
}

/**
 * Downloads a message's attachments into the composer, which holds every
 * attachment in memory and rebuilds the MIME from them on send. One failed
 * download fails the whole prefill: a draft that silently lost a file, or a
 * forward without the file it was being sent for, is worse than an error the
 * user can retry.
 */
async function loadAttachments(
	stableId: string,
	attachments: AttachmentResponse[]
): Promise<ComposeAttachment[]> {
	const { downloadAttachment } = await import('#lib/api/mailRead.js');
	return Promise.all(
		attachments.map(async (att) => {
			const blob = await downloadAttachment(stableId, att.partPath, att.fileName);
			return {
				localId: crypto.randomUUID(),
				fileName: att.fileName,
				contentType: att.contentType,
				base64Data: await blobToBase64(blob),
				size: blob.size
			};
		})
	);
}

/**
 * The pictures inside the text of a body that are not among its attachments.
 * One sent without a name is in the text alone, since the list of files leaves
 * it out, and the composer holds plain text: a draft lost it from the server
 * with the first save, and a forward left it behind. A named one is in both, so
 * they are told apart by their data.
 */
function embeddedPictures(html: string, attachments: ComposeAttachment[]): ComposeAttachment[] {
	if (!/data:image\//i.test(html)) return [];
	const data = new Set(attachments.map((att) => att.base64Data));
	const names = new Set(attachments.map((att) => att.fileName.toLowerCase()));
	const pictures: ComposeAttachment[] = [];
	let number = 0;
	// A parsed document that is not shown loads nothing.
	for (const img of new DOMParser().parseFromString(html, 'text/html').images) {
		const match = /^data:image\/(\w+);base64,(.*)$/is.exec(img.getAttribute('src') ?? '');
		if (!match) continue;
		let bytes: string;
		try {
			bytes = atob(match[2]);
		} catch {
			// The webview decodes the data by the same rules and shows no picture.
			continue;
		}
		// Written anew, so that it reads as the data of a downloaded file does.
		const base64Data = btoa(bytes);
		if (!bytes || data.has(base64Data)) continue;
		data.add(base64Data);
		const type = match[1].toLowerCase().replace('jpg', 'jpeg');
		// The name mail programs give such a picture; the search leaves it out (V6).
		let fileName: string;
		do {
			fileName = `image${String(++number).padStart(3, '0')}.${type.replace('jpeg', 'jpg')}`;
		} while (names.has(fileName));
		pictures.push({
			localId: crypto.randomUUID(),
			fileName,
			contentType: `image/${type}`,
			base64Data,
			size: bytes.length
		});
	}
	return pictures;
}

/**
 * What the composer opens with for its URL. A `?draft=` that the compose
 * session's saves have already replaced opens that session's newest save
 * instead (IMAP/SMTP audit B1-26): the Drafts list shows the revision until
 * the newer save is stored, and the user who opens it again expects what they
 * last wrote. A `?draft=` whose text the app cannot show is not opened at all
 * ({@link WithheldDraft}).
 */
export async function loadComposePrefill(
	params: Pick<URLSearchParams, 'get'>,
	session: Pick<ComposeSession, 'newestSaveOf'> = composeSession
): Promise<ComposePrefill | WithheldDraft | null> {
	const replyId = params.get('reply');
	const forwardId = params.get('forward');
	const draftId = params.get('draft');
	const to = params.get('to');
	const all = params.get('all') === '1';

	if (replyId) {
		return fromMailRequest(await prepareReply(replyId, all));
	}

	if (forwardId) {
		// The forward carries the original's attachments as its reading pane
		// lists them; the backend's prefill holds only the quoted body. Without
		// this a forward left every attachment behind.
		const { getMessageDetail, getMessageContent } = await import('#lib/api/mailRead.js');
		const [request, detail] = await Promise.all([
			prepareForward(forwardId),
			getMessageDetail(forwardId)
		]);
		const attachments = await loadAttachments(forwardId, detail.attachments ?? []);
		// Asked after the quote, which stored the body. Where the body cannot be had,
		// the backend quotes nothing, and that is a forward the user can still write.
		const html = await getMessageContent(forwardId).then(
			(content) => content.content ?? '',
			() => ''
		);
		return fromMailRequest(request, {
			attachments: [...attachments, ...embeddedPictures(html, attachments)]
		});
	}

	if (to) {
		return fromMailRequest({ to, subject: '', body: '' });
	}

	if (draftId) {
		const newest = await session.newestSaveOf(draftId);
		if (newest) {
			return {
				...newest.draft,
				replacesDraftId: newest.draftStableId,
				fromNewestSave: true,
				accountId: newest.accountId
			};
		}

		const { getMessageDetail, getMessageContent } = await import('#lib/api/mailRead.js');
		const [detail, content] = await Promise.all([
			getMessageDetail(draftId),
			getMessageContent(draftId)
		]);

		// The content endpoint returns sanitized display HTML; the composer is a
		// plain-text editor, so flatten it (same as reply/forward do server-side).
		const rawBody = content.content ?? '';
		const body = isMailHtml(rawBody) ? mailHtmlToPlainText(rawBody) : rawBody;

		// Told by the flag, never by the text: the sentence is the backend's, in
		// whichever language the request asked for. Checked before the attachments
		// are fetched, which an unopened draft does not need.
		if (content.bodyWithheld) return { withheld: true, reason: body };
		if (content.bodyIncomplete) return { withheld: true, reason: null };

		// Pull the draft's attachments into the composer so an edited send rebuilds
		// the MIME with them intact (an untouched draft is still sent as-is, see
		// ComposeForm.handleSend).
		const attachments = await loadAttachments(draftId, detail.attachments ?? []);

		return {
			to: detail.recipientsTo ?? '',
			cc: detail.recipientsCc ?? '',
			bcc: detail.recipientsBcc ?? '',
			subject: detail.subject ?? '',
			body,
			inReplyTo: detail.inReplyTo || null,
			references: detail.references || null,
			replacesDraftId: draftId,
			attachments: [...attachments, ...embeddedPictures(rawBody, attachments)],
			fromNewestSave: false,
			accountId: null
		};
	}

	return null;
}

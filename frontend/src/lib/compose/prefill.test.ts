// @vitest-environment jsdom
import { beforeEach, describe, expect, it, vi } from 'vitest';
import type { Mock } from 'vitest';
import { isWithheldDraft, loadComposePrefill } from './prefill.js';
import type { ComposeDraft } from './request.js';
import type { NewestDraftSave } from './session.js';

vi.mock('#lib/api/mailRead.js', () => ({
	getMessageDetail: vi.fn(),
	getMessageContent: vi.fn(),
	downloadAttachment: vi.fn()
}));

vi.mock('#lib/api/mailWrite.js', () => ({ prepareForward: vi.fn(), prepareReply: vi.fn() }));

import { downloadAttachment, getMessageContent, getMessageDetail } from '#lib/api/mailRead.js';
import { prepareForward } from '#lib/api/mailWrite.js';

const getMessageDetailMock = getMessageDetail as Mock;
const getMessageContentMock = getMessageContent as Mock;
const downloadAttachmentMock = downloadAttachment as Mock;

const prepareForwardMock = prepareForward as Mock;

function params(query: string): URLSearchParams {
	return new URLSearchParams(query);
}

function session(newest: NewestDraftSave | null) {
	return { newestSaveOf: vi.fn().mockResolvedValue(newest) };
}

describe('loadComposePrefill for ?draft=', () => {
	beforeEach(() => {
		getMessageDetailMock.mockReset();
		getMessageContentMock.mockReset();
		downloadAttachmentMock.mockReset();
	});

	it('opens the server copy of a draft no save of this session has replaced', async () => {
		getMessageDetailMock.mockResolvedValue({
			subject: 'Server subject',
			recipientsTo: 'jana@example.com',
			recipientsCc: '',
			recipientsBcc: '',
			inReplyTo: '',
			references: '',
			attachments: []
		});
		getMessageContentMock.mockResolvedValue({ content: 'Server body', bodyWithheld: false });
		const noNewerSave = session(null);

		const prefill = await loadComposePrefill(params('draft=draft-42'), noNewerSave);

		expect(noNewerSave.newestSaveOf).toHaveBeenCalledWith('draft-42');
		expect(prefill).toMatchObject({
			to: 'jana@example.com',
			subject: 'Server subject',
			body: 'Server body',
			replacesDraftId: 'draft-42',
			fromNewestSave: false,
			accountId: null
		});
	});

	/*
	 * IMAP/SMTP audit B1-26: the Drafts list still shows a revision the composer's
	 * save replaced until that save is stored. Opened again, it showed the old
	 * text, and its save lost the newer one.
	 */
	it("opens the session's newest save of a revision that save replaced, without asking the server", async () => {
		const draft: ComposeDraft = {
			to: 'jana@example.com',
			cc: 'petr@example.com',
			bcc: '',
			subject: 'Edited subject',
			body: 'What the user last wrote',
			attachments: [
				{
					localId: 'a1',
					fileName: 'plan.pdf',
					contentType: 'application/pdf',
					base64Data: 'QUJD',
					size: 3
				}
			],
			inReplyTo: '<parent@example.com>',
			references: '<root@example.com> <parent@example.com>'
		};

		const prefill = await loadComposePrefill(
			params('draft=draft-42'),
			session({ draftStableId: 'saved-later', accountId: 2, draft })
		);

		expect(prefill).toEqual({
			...draft,
			replacesDraftId: 'saved-later',
			fromNewestSave: true,
			accountId: 2
		});
		expect(getMessageDetailMock).not.toHaveBeenCalled();
		expect(getMessageContentMock).not.toHaveBeenCalled();
	});

	/*
	 * Content-rendering audit, F6: the content endpoint answers a draft whose
	 * text the app cannot show (encrypted, or over the size cap) with its own
	 * sentence. Opened, the sentence was the body, and the first save replaced
	 * the draft on the server with it.
	 */
	it('does not open a draft whose text the content endpoint withheld', async () => {
		getMessageDetailMock.mockResolvedValue({
			subject: 'Encrypted draft',
			recipientsTo: 'jana@example.com',
			recipientsCc: '',
			recipientsBcc: '',
			inReplyTo: '',
			references: '',
			attachments: [
				{
					partPath: '1',
					fileName: 'smime.p7m',
					contentType: 'application/pkcs7-mime',
					size: 4096
				}
			]
		});
		getMessageContentMock.mockResolvedValue({
			content: 'This message is encrypted (S/MIME).',
			bodyWithheld: true
		});

		const prefill = await loadComposePrefill(params('draft=draft-42'), session(null));

		expect(prefill).toEqual({ withheld: true, reason: 'This message is encrypted (S/MIME).' });
		expect(isWithheldDraft(prefill)).toBe(true);
		expect(downloadAttachmentMock).not.toHaveBeenCalled();
	});

	// The first save would replace the draft on the server without the missing part.
	it('does not open a draft a part of whose text is missing', async () => {
		getMessageDetailMock.mockResolvedValue({ subject: 'Long draft', attachments: [] });
		getMessageContentMock.mockResolvedValue({
			content: 'The first part.',
			bodyWithheld: false,
			bodyIncomplete: true
		});

		const prefill = await loadComposePrefill(params('draft=draft-42'), session(null));

		expect(prefill).toEqual({ withheld: true, reason: null });
	});
});

/*
 * A picture sent without a name is in the text and not among the files, and the
 * composer holds plain text: the first save of such a draft removed the picture
 * from the server without a word.
 */
describe('pictures inside the text', () => {
	const img = (data: string, type = 'png') => `<img src="data:image/${type};base64,${data}">`;
	const detail = (attachments: object[]) => ({ subject: 'S', recipientsTo: 'a@x', attachments });
	const open = {
		draft: () => loadComposePrefill(params('draft=d'), session(null)),
		forward: () => loadComposePrefill(params('forward=d'), session(null))
	};
	const files = async (kind: keyof typeof open) => {
		const prefill = await open[kind]();
		if (prefill === null || isWithheldDraft(prefill)) throw new Error('not opened');
		return prefill.attachments.map(({ localId, ...file }) => {
			expect(localId).toBeTruthy();
			return file;
		});
	};

	beforeEach(() => {
		prepareForwardMock.mockResolvedValue({ to: '', subject: 'Fwd: S', body: 'quote' });
		getMessageDetailMock.mockResolvedValue(detail([]));
	});

	it.each(['draft', 'forward'] as const)('become attachments of a %s', async (kind) => {
		getMessageContentMock.mockResolvedValue({
			content: `<p>text</p>${img('QUJD')}${img('QUJDRA==', 'jpeg')}${img('QUJD')}`
		});

		expect(await files(kind)).toEqual([
			{ fileName: 'image001.png', contentType: 'image/png', base64Data: 'QUJD', size: 3 },
			{ fileName: 'image002.jpg', contentType: 'image/jpeg', base64Data: 'QUJDRA==', size: 4 }
		]);
	});

	it.each(['draft', 'forward'] as const)(
		'are not added to a %s twice when they are files too',
		async (kind) => {
			getMessageDetailMock.mockResolvedValue(
				detail([{ partPath: '2', fileName: 'Image001.png', contentType: 'image/png' }])
			);
			downloadAttachmentMock.mockResolvedValue(new Blob(['ABC']));
			getMessageContentMock.mockResolvedValue({
				content: `${img('QUJD')}${img('QU JD\n')}${img('REVG')}`
			});

			expect((await files(kind)).map((file) => file.fileName)).toEqual([
				'Image001.png',
				'image002.png'
			]);
		}
	);

	it('leaves out what is no embedded picture', async () => {
		getMessageContentMock.mockResolvedValue({
			content: `<pre>data:image/png;base64,QUJD</pre>${img('A')}${img('')}<img data-voxrox-remote-src="https://x.example/a.png">`
		});

		expect(await files('draft')).toEqual([]);
	});

	it('opens a forward whose text cannot be had, with the files of the message', async () => {
		getMessageDetailMock.mockResolvedValue(
			detail([{ partPath: '2', fileName: 'a.pdf', contentType: 'application/pdf' }])
		);
		downloadAttachmentMock.mockResolvedValue(new Blob(['ABC']));
		getMessageContentMock.mockRejectedValue(new Error('offline'));

		expect((await files('forward')).map((file) => file.fileName)).toEqual(['a.pdf']);
	});
});

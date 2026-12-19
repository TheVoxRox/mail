// @vitest-environment jsdom
// FileReader, which blobToBase64 reads through, is a DOM API that Node lacks.
import { describe, expect, it } from 'vitest';
import { blobToBase64 } from './base64.js';

describe('blobToBase64', () => {
	it('gives the bytes as bare base64, without the data URL head', async () => {
		await expect(blobToBase64(new Blob(['ABC'], { type: 'application/zip' }))).resolves.toBe(
			'QUJD'
		);
	});

	it('gives an empty string for an empty blob', async () => {
		await expect(blobToBase64(new Blob([]))).resolves.toBe('');
	});
});

/**
 * A blob's bytes as bare base64, the form an attachment takes in a send or a
 * draft request (`AttachmentRequest.base64Data`): the data URL FileReader
 * produces, without its `data:…;base64,` head.
 */
export function blobToBase64(blob: Blob): Promise<string> {
	return new Promise((resolve, reject) => {
		const reader = new FileReader();
		reader.onload = () => {
			const result = reader.result as string;
			const comma = result.indexOf(',');
			resolve(comma >= 0 ? result.slice(comma + 1) : result);
		};
		reader.onerror = () => reject(reader.error ?? new Error('FileReader failed'));
		reader.readAsDataURL(blob);
	});
}

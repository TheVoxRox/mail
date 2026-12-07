/**
 * `/api/v1/accounts/{accountId}/folders` — the IMAP folder listing of an
 * account, and emptying its trash or junk folder (#1078).
 */

import { api } from './client.js';
import type {
	EmptyFolderRequest,
	EmptyFolderResponse,
	FolderEmptyPreviewResponse
} from './generated.js';
import type { FolderResponse } from '#lib/types.js';

export function listFolders(accountId: number): Promise<FolderResponse[]> {
	return api.get<FolderResponse[]>(`/accounts/${accountId}/folders`);
}

/**
 * What emptying the folder would remove, as the server counts it now. The
 * count goes into the confirmation; the two bounds go back with the confirmed
 * request, so mail arriving in between survives. The folderRef travels as a
 * parameter because names such as `[Gmail]/Trash` contain a slash.
 */
export function previewEmptyFolder(
	accountId: number,
	folderRef: string
): Promise<FolderEmptyPreviewResponse> {
	return api.get<FolderEmptyPreviewResponse>(`/accounts/${accountId}/folders/empty-preview`, {
		params: { folderRef }
	});
}

/** Deletes for good what the preview counted; answers with how many went. */
export function emptyFolder(
	accountId: number,
	body: EmptyFolderRequest
): Promise<EmptyFolderResponse> {
	return api.post<EmptyFolderResponse>(`/accounts/${accountId}/folders/empty`, body);
}

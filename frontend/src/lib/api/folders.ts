/**
 * `/api/v1/accounts/{accountId}/folders` — the IMAP folder listing of an
 * account, emptying its trash or junk folder (#1078), and creating, renaming
 * and deleting its folders (#973).
 */

import { api } from './client.js';
import type {
	CreateFolderRequest,
	DeleteFolderRequest,
	EmptyFolderRequest,
	EmptyFolderResponse,
	FolderDeletePreviewResponse,
	FolderEmptyPreviewResponse,
	RenameFolderRequest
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

/** Creates a folder at the top level, or inside `parentRef`. */
export function createFolder(
	accountId: number,
	body: CreateFolderRequest
): Promise<FolderResponse> {
	return api.post<FolderResponse>(`/accounts/${accountId}/folders`, body);
}

/** Renames one of the user's folders; it comes back under its new folderRef. */
export function renameFolder(
	accountId: number,
	body: RenameFolderRequest
): Promise<FolderResponse> {
	return api.post<FolderResponse>(`/accounts/${accountId}/folders/rename`, body);
}

/**
 * What deleting the folder would take with it. All three numbers go back with
 * the confirmed request, which the server refuses once they no longer hold.
 */
export function previewDeleteFolder(
	accountId: number,
	folderRef: string
): Promise<FolderDeletePreviewResponse> {
	return api.get<FolderDeletePreviewResponse>(`/accounts/${accountId}/folders/delete-preview`, {
		params: { folderRef }
	});
}

export function deleteFolder(accountId: number, body: DeleteFolderRequest): Promise<void> {
	return api.post<void>(`/accounts/${accountId}/folders/delete`, body);
}

import { writable } from 'svelte/store';

/** What the folder name dialog asks for: a name for a new folder, or another one. */
interface FolderNameRequest {
	title: string;
	/** Says where the new folder goes; absent when the title says it all. */
	description?: string;
	/** The name the field starts with, selected. */
	initialName: string;
	submitLabel: string;
	/**
	 * Carries the name out. The dialog stays open over a rejection and shows it
	 * with the field, so a name that is taken can be changed and sent again.
	 */
	submit: (name: string) => Promise<void>;
}

/** The request being asked, or null. One at a time, as with the confirmation. */
export const folderNameDialog = writable<FolderNameRequest | null>(null);

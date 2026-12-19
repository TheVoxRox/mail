import { writable } from 'svelte/store';
import type { FeedbackFields } from './message.js';

export interface FeedbackFormState extends FeedbackFields {
	includeDiagnostics: boolean;
}

export function emptyFeedbackForm(): FeedbackFormState {
	return { category: null, summary: '', description: '', includeDiagnostics: false };
}

/**
 * What the user has typed into the form, kept while they look elsewhere in the
 * app (to find the message that went wrong, say) and cleared once the backend
 * has accepted the report for sending.
 */
export const feedbackForm = writable<FeedbackFormState>(emptyFeedbackForm());

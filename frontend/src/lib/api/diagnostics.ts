/** `/api/internal/diagnostic-dump` — local support diagnostic ZIP. */

import { apiErrorFrom, downloadFileName } from './client.js';
import { httpFetch } from './http.js';
import { invalidateSession, requireSession } from '#lib/stores/session.js';

interface DiagnosticDumpResult {
	blob: Blob;
	filename: string;
}

function diagnosticDumpUrl(baseUrl: string): string {
	return `${baseUrl.replace(/\/+$/, '')}/internal/diagnostic-dump`;
}

async function fetchDiagnosticDump(): Promise<Response> {
	const session = await requireSession();
	return httpFetch(diagnosticDumpUrl(session.baseUrl), {
		headers: {
			Accept: 'application/zip',
			'X-API-KEY': session.apiKey
		}
	});
}

export async function downloadDiagnosticDump(): Promise<DiagnosticDumpResult> {
	let response = await fetchDiagnosticDump();
	if (response.status === 401) {
		invalidateSession();
		response = await fetchDiagnosticDump();
	}

	if (!response.ok) {
		throw await apiErrorFrom(response);
	}

	return {
		blob: await response.blob(),
		filename: downloadFileName(response, 'mail-diagnostic.zip')
	};
}

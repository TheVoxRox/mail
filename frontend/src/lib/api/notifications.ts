/**
 * SSE `/api/v1/notifications/stream` – real-time notifications about sync
 * progress.
 *
 * We deliberately do NOT use the native `EventSource`: it cannot attach the
 * `X-API-KEY` header and would also hit CORS under Tauri. Instead a custom
 * `SseClient` reads the stream over `httpFetch` (streaming response body),
 * which lets us send the API key in the `X-API-KEY` request header exactly
 * like every other call (see `loop()` below) and adds reconnect-with-backoff.
 *
 * Security: the API key travels in a header, never in the URL/query string —
 * the backend `ApiKeyFilter` authenticates from the header only, so the key
 * is kept out of access logs, browser history and Referer. Do not move it
 * into the URL "because EventSource would need it there"; that path does not
 * exist on the backend and would leak the key.
 */

import { buildApiUrl } from './client.js';
import { httpFetch } from './http.js';
import { toError } from './errors.js';
import { delayWithAbort } from '#lib/delay.js';
import { invalidateSession } from '#lib/stores/session.js';
import type { StreamNotification } from '#lib/types.js';

type Listener = (event: StreamNotification) => void;
type ErrorListener = (err: Error) => void;
type OpenListener = () => void;

// An event of any other type is dropped before it is parsed, so the listeners
// only ever see a StreamNotification.
const KNOWN_EVENT_TYPES = new Set([
	'sync_completed',
	'sync_cycle_completed',
	'sync_failed',
	'sync_recovered',
	'send_completed',
	'send_failed'
]);
const INITIAL_BACKOFF_MS = 1000;
const MAX_BACKOFF_MS = 30_000;

interface SseClientOptions {
	/** Callback for a successful stream open (including after reconnect). */
	onOpen?: OpenListener;
	/** Error callback (reconnect happens automatically). */
	onError?: ErrorListener;
}

export class SseClient {
	private abort: AbortController | null = null;
	private listeners = new Set<Listener>();
	private closed = false;
	private backoff = INITIAL_BACKOFF_MS;
	/**
	 * Monotonic loop counter. `start()` bakes the current value into the loop it
	 * spawns; a loop whose token no longer matches exits instead of running next
	 * to its successor. Without it, `close()` during the reconnect backoff
	 * followed by `start()` left the old loop sleeping — it would wake, see
	 * `closed === false` again, and keep a SECOND stream open (duplicate
	 * connections, every event delivered twice). Same bug class as the sidecar
	 * process-generation race.
	 */
	private loopToken = 0;

	constructor(private readonly options: SseClientOptions = {}) {}

	on(listener: Listener): () => void {
		this.listeners.add(listener);
		return () => this.listeners.delete(listener);
	}

	start(): void {
		if (this.abort) return;
		this.closed = false;
		void this.loop(++this.loopToken);
	}

	close(): void {
		this.closed = true;
		this.abort?.abort();
		this.abort = null;
	}

	private async loop(token: number): Promise<void> {
		while (!this.closed && token === this.loopToken) {
			const abort = new AbortController();
			this.abort = abort;
			try {
				const { url, apiKey } = await buildApiUrl('/notifications/stream');
				const response = await httpFetch(url, {
					method: 'GET',
					headers: {
						Accept: 'text/event-stream',
						'X-API-KEY': apiKey
					},
					signal: abort.signal
				});

				if (!response.ok || !response.body) {
					if (response.status === 401) {
						invalidateSession();
					}
					throw new Error(`SSE stream failed: ${response.status}`);
				}

				this.options.onOpen?.();
				this.backoff = INITIAL_BACKOFF_MS;
				const openedAt = Date.now();
				await this.readStream(response.body);
				// The backend ends a stream every half an hour, and then the next one
				// opens at once, since nothing sent in between is replayed. One that
				// ends as soon as it opens would be opened again without a pause.
				if (Date.now() - openedAt < INITIAL_BACKOFF_MS) {
					await delayWithAbort(INITIAL_BACKOFF_MS, abort.signal);
				}
			} catch (err) {
				if (this.closed || token !== this.loopToken) return;
				const error = toError(err);
				this.options.onError?.(error);
				// Abort-aware backoff: close() aborts the controller of the failed
				// attempt, which cuts the sleep short instead of leaving a zombie
				// sleeper behind.
				await delayWithAbort(this.backoff, abort.signal);
				this.backoff = Math.min(this.backoff * 2, MAX_BACKOFF_MS);
			}
		}
	}

	private async readStream(body: ReadableStream<Uint8Array>): Promise<void> {
		const reader = body.getReader();
		const decoder = new TextDecoder();
		let buffer = '';

		try {
			while (!this.closed) {
				const { value, done } = await reader.read();
				if (done) return;
				buffer = `${buffer}${decoder.decode(value, { stream: true })}`.replace(/\r\n/g, '\n');

				let boundary: number;
				while ((boundary = buffer.indexOf('\n\n')) !== -1) {
					const chunk = buffer.slice(0, boundary);
					buffer = buffer.slice(boundary + 2);
					this.handleChunk(chunk);
				}
			}
		} finally {
			reader.releaseLock();
		}
	}

	private handleChunk(chunk: string): void {
		let eventType = 'message';
		const dataLines: string[] = [];
		for (const line of chunk.split('\n')) {
			const normalizedLine = line.endsWith('\r') ? line.slice(0, -1) : line;
			if (normalizedLine.startsWith(':')) continue; // heartbeat / comment
			if (normalizedLine.startsWith('event:')) {
				eventType = normalizedLine.slice(6).trim();
			} else if (normalizedLine.startsWith('data:')) {
				dataLines.push(normalizedLine.slice(5).trim());
			}
		}
		if (!KNOWN_EVENT_TYPES.has(eventType) || dataLines.length === 0) return;
		const raw = dataLines.join('\n');
		try {
			const parsed = JSON.parse(raw) as StreamNotification;
			for (const listener of this.listeners) listener(parsed);
		} catch {
			/* ignore invalid payload */
		}
	}
}

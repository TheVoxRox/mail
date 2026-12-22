/**
 * Resolves after `ms` OR as soon as `signal` aborts — it NEVER rejects.
 *
 * Callers that must surface an abort as an error re-check `signal.aborted`
 * after the await (the polling loops in `loadSession` and
 * `waitForBackendReadiness` both do this and throw their own typed error).
 * Rejecting here instead would be a footgun under `Promise.race`: nothing
 * awaits the losing promise, so a later abort would surface as an unhandled
 * rejection — reported by the global errorReporting handler as a spurious
 * boot error.
 *
 * Cleanup runs on both exits: the abort path clears the timer, and the timer
 * path removes the abort listener so listeners do not accumulate on a shared
 * signal across hundreds of polling iterations.
 */
export function delayWithAbort(ms: number, signal?: AbortSignal): Promise<void> {
	return new Promise<void>((resolve) => {
		if (signal?.aborted) {
			resolve();
			return;
		}
		const onAbort = () => {
			clearTimeout(timer);
			resolve();
		};
		const timer = setTimeout(() => {
			signal?.removeEventListener('abort', onAbort);
			resolve();
		}, ms);
		signal?.addEventListener('abort', onAbort, { once: true });
	});
}

/**
 * Settles as `promise` does, or rejects with `signal.reason` as soon as
 * `signal` aborts, whichever comes first. For a wait that has to end with the
 * signal whether or not the work behind it listens: a request handed the same
 * signal is cancelled by it, but the wait should not depend on every layer
 * below doing that.
 *
 * It rejects where {@link delayWithAbort} resolves, and that is safe here: the
 * promise it returns is the one the caller awaits, and a rejection of `promise`
 * that comes after the abort is caught inside, so neither turns into an
 * unhandled rejection.
 */
export function unlessAborted<T>(promise: Promise<T>, signal?: AbortSignal): Promise<T> {
	if (!signal) return promise;
	return new Promise<T>((resolve, reject) => {
		const onAbort = () => {
			reject(signal.reason as Error);
		};
		promise.finally(() => signal.removeEventListener('abort', onAbort)).then(resolve, reject);
		if (signal.aborted) onAbort();
		else signal.addEventListener('abort', onAbort, { once: true });
	});
}

import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { delayWithAbort, unlessAborted } from './delay.js';

describe('delayWithAbort', () => {
	beforeEach(() => {
		vi.useFakeTimers();
	});

	afterEach(() => {
		vi.useRealTimers();
	});

	it('resolves after the given delay without a signal', async () => {
		let resolved = false;
		void delayWithAbort(200).then(() => {
			resolved = true;
		});

		await vi.advanceTimersByTimeAsync(199);
		expect(resolved).toBe(false);
		await vi.advanceTimersByTimeAsync(1);
		expect(resolved).toBe(true);
	});

	it('resolves immediately when the signal is already aborted', async () => {
		const controller = new AbortController();
		controller.abort();

		let resolved = false;
		void delayWithAbort(10_000, controller.signal).then(() => {
			resolved = true;
		});

		await vi.advanceTimersByTimeAsync(0);
		expect(resolved).toBe(true);
	});

	it('resolves (never rejects) as soon as the signal aborts mid-delay', async () => {
		const controller = new AbortController();

		let resolved = false;
		void delayWithAbort(10_000, controller.signal).then(() => {
			resolved = true;
		});

		await vi.advanceTimersByTimeAsync(100);
		expect(resolved).toBe(false);
		controller.abort();
		await vi.advanceTimersByTimeAsync(0);
		expect(resolved).toBe(true);
	});

	it('removes the abort listener when the timer wins (no accumulation on a shared signal)', async () => {
		const controller = new AbortController();
		const removeSpy = vi.spyOn(controller.signal, 'removeEventListener');

		// Mirrors the production pattern: one long-lived signal shared across
		// many polling iterations — each finished delay must detach its listener.
		await Promise.all([
			(async () => {
				for (let i = 0; i < 3; i++) {
					await delayWithAbort(100, controller.signal);
				}
			})(),
			vi.advanceTimersByTimeAsync(300)
		]);

		expect(removeSpy).toHaveBeenCalledTimes(3);
	});
});

describe('unlessAborted', () => {
	const never = () => new Promise<string>(() => {});

	it('settles as the promise does while the signal stays quiet', async () => {
		const controller = new AbortController();

		await expect(unlessAborted(Promise.resolve('list'), controller.signal)).resolves.toBe('list');
		await expect(
			unlessAborted(Promise.reject(new Error('HTTP 500')), controller.signal)
		).rejects.toThrow('HTTP 500');
	});

	it('rejects with the reason when the signal aborts, though the promise never settles', async () => {
		const controller = new AbortController();
		const reason = new Error('boot timed out');
		const waiting = unlessAborted(never(), controller.signal);

		controller.abort(reason);

		await expect(waiting).rejects.toBe(reason);
	});

	it('rejects at once when the signal is already aborted', async () => {
		const controller = new AbortController();
		const reason = new Error('boot timed out');
		controller.abort(reason);

		await expect(unlessAborted(never(), controller.signal)).rejects.toBe(reason);
	});

	it('keeps a rejection that comes after the abort from going unhandled', async () => {
		// Vitest fails the run on an unhandled rejection, so this test needs no
		// assertion of its own for it: the request rejecting once the boot has
		// given up on it is what a cancelled fetch does.
		const controller = new AbortController();
		let rejectLate!: (err: Error) => void;
		const late = new Promise<string>((_resolve, reject) => {
			rejectLate = reject;
		});
		const waiting = unlessAborted(late, controller.signal);

		controller.abort(new Error('boot timed out'));
		rejectLate(new Error('Request cancelled'));

		await expect(waiting).rejects.toThrow('boot timed out');
	});

	it('removes its abort listener once the promise settles', async () => {
		const controller = new AbortController();
		const removeSpy = vi.spyOn(controller.signal, 'removeEventListener');

		await unlessAborted(Promise.resolve('config'), controller.signal);

		expect(removeSpy).toHaveBeenCalledWith('abort', expect.any(Function));
	});

	it('is the promise itself without a signal', () => {
		const promise = Promise.resolve('accounts');

		expect(unlessAborted(promise)).toBe(promise);
	});
});

import { get } from 'svelte/store';
import { beforeEach, describe, expect, it } from 'vitest';
import { closeRefusedMoveNotices, showRefusedMoveNotice } from '#lib/mail/refusedMoveNotice.js';
import { toasts } from '#lib/stores/toasts.js';

const messages = () => get(toasts).map((toast) => toast.message);

describe('the notice of refused moves', () => {
	beforeEach(() => {
		closeRefusedMoveNotices(1, 'Work');
		closeRefusedMoveNotices(2, 'Work');
		toasts.set([]);
	});

	it('stays until closed, and the same words of the same folder stand there once', () => {
		showRefusedMoveNotice(1, 'Work', 'Three left');
		showRefusedMoveNotice(1, 'Work', 'One left');
		showRefusedMoveNotice(1, 'Work', 'Three left');

		expect(messages()).toEqual(['One left', 'Three left']);
		expect(get(toasts)).toEqual([
			expect.objectContaining({ tone: 'error', ttl: 0 }),
			expect.objectContaining({ tone: 'error', ttl: 0 })
		]);
	});

	it('goes with its own folder and account alone', () => {
		showRefusedMoveNotice(1, 'Work', 'First account');
		showRefusedMoveNotice(2, 'Work', 'Second account');

		closeRefusedMoveNotices(1, 'Work');

		expect(messages()).toEqual(['Second account']);
	});
});

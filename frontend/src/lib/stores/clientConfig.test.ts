import { get } from 'svelte/store';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { getClientConfig } from '#lib/api/clientConfig.js';
import { clientConfig, loadClientConfig } from './clientConfig.js';
import type { ClientConfigResponse } from '#lib/types.js';

vi.mock('#lib/api/clientConfig.js', () => ({ getClientConfig: vi.fn() }));

describe('loadClientConfig with the boot signal', () => {
	beforeEach(() => {
		vi.mocked(getClientConfig).mockReset();
		vi.spyOn(console, 'warn').mockImplementation(() => {});
	});

	it('rejects when the signal aborts on limits that never come, and keeps the limits it had', async () => {
		// Limits from the backend first, so the ones kept are not the
		// built-in values a failure would also leave.
		const fromBackend = { ...get(clientConfig), mailDefaultPageSize: 75 } as ClientConfigResponse;
		vi.mocked(getClientConfig)
			.mockResolvedValueOnce(fromBackend)
			.mockReturnValue(new Promise(() => {}));
		await loadClientConfig();
		const controller = new AbortController();
		const reason = new Error('boot timed out');

		const loading = loadClientConfig({ signal: controller.signal });
		controller.abort(reason);

		await expect(loading).rejects.toBe(reason);
		expect(getClientConfig).toHaveBeenLastCalledWith({ signal: controller.signal });
		expect(get(clientConfig)).toEqual(fromBackend);
	});

	it('still falls back on a request that fails, and resolves', async () => {
		vi.mocked(getClientConfig).mockRejectedValue(new Error('HTTP 500'));
		const controller = new AbortController();

		const config = await loadClientConfig({ signal: controller.signal });

		expect(config.mailDefaultPageSize).toBeGreaterThan(0);
		expect(get(clientConfig)).toEqual(config);
	});

	it('takes the backend limits that come in time', async () => {
		const fromBackend = { ...get(clientConfig), mailDefaultPageSize: 50 } as ClientConfigResponse;
		vi.mocked(getClientConfig).mockResolvedValue(fromBackend);
		const controller = new AbortController();

		await expect(loadClientConfig({ signal: controller.signal })).resolves.toEqual(fromBackend);
		expect(get(clientConfig)).toEqual(fromBackend);
	});
});

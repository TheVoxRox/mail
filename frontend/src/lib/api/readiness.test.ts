import { beforeEach, describe, expect, it, vi } from 'vitest';
import { CLIENT_VERSION } from '#lib/version.js';
import {
	assertCompatible,
	assertSessionMatchesReadiness,
	BackendCompatibilityError,
	BackendReadinessError,
	compareSemver,
	parseReadiness,
	parseSemver,
	waitForBackendReadiness,
	type SystemReadinessResponse
} from './readiness.js';
import type { SessionPayload } from './session.js';

const { httpFetchMock } = vi.hoisted(() => ({ httpFetchMock: vi.fn<typeof fetch>() }));

vi.mock('./http.js', () => ({ httpFetch: httpFetchMock }));

const baseReadiness: SystemReadinessResponse = {
	ready: true,
	phase: 'READY',
	appName: 'mail',
	appVersion: '0.1.0',
	apiVersion: '1.0.0',
	minClientVersion: '0.1.0',
	dbSchemaVersion: '1',
	reason: null
};

const baseSession: SessionPayload = {
	appName: 'mail',
	appVersion: '0.1.0',
	apiVersion: '1.0.0',
	minClientVersion: '0.1.0',
	dbSchemaVersion: '1',
	port: 51234,
	apiKey: 'k',
	baseUrl: 'http://127.0.0.1:51234/api'
};

describe('parseSemver', () => {
	it('parses major.minor.patch', () => {
		expect(parseSemver('1.2.3', 'x')).toEqual({ major: 1, minor: 2, patch: 3 });
	});

	it('parses with pre-release / build metadata', () => {
		expect(parseSemver('0.1.0-rc.1', 'x')).toEqual({ major: 0, minor: 1, patch: 0 });
		expect(parseSemver('1.2.3+sha.abc', 'x')).toEqual({ major: 1, minor: 2, patch: 3 });
	});

	it('rejects non-semver', () => {
		expect(() => parseSemver('1.2', 'x')).toThrow(BackendCompatibilityError);
		expect(() => parseSemver('v1.2.3', 'x')).toThrow(BackendCompatibilityError);
		expect(() => parseSemver('', 'x')).toThrow(BackendCompatibilityError);
	});
});

describe('compareSemver', () => {
	it('orders by major, then minor, then patch', () => {
		expect(
			compareSemver({ major: 1, minor: 0, patch: 0 }, { major: 2, minor: 0, patch: 0 })
		).toBeLessThan(0);
		expect(
			compareSemver({ major: 1, minor: 5, patch: 0 }, { major: 1, minor: 2, patch: 99 })
		).toBeGreaterThan(0);
		expect(compareSemver({ major: 1, minor: 2, patch: 3 }, { major: 1, minor: 2, patch: 3 })).toBe(
			0
		);
	});
});

describe('parseReadiness', () => {
	it('parses a valid payload', () => {
		const result = parseReadiness({ ...baseReadiness });
		expect(result.ready).toBe(true);
		expect(result.phase).toBe('READY');
		expect(result.appName).toBe('mail');
	});

	it('throws on null/non-object', () => {
		expect(() => parseReadiness(null)).toThrow(BackendReadinessError);
		expect(() => parseReadiness('string')).toThrow(BackendReadinessError);
	});

	it('rejects missing `ready` (non-boolean)', () => {
		expect(() => parseReadiness({ ...baseReadiness, ready: 'yes' })).toThrow(BackendReadinessError);
	});

	it('gives helpful diagnostic when appName is missing (stale sidecar)', () => {
		const broken = { ...baseReadiness, appName: '' };
		expect(() => parseReadiness(broken)).toThrow(/old sidecar version/i);

		const message = (() => {
			try {
				parseReadiness(broken);
				return '';
			} catch (error) {
				return (error as Error).message;
			}
		})();
		// The way out has to be one that rebuilds what the app launches. `mvn
		// package` builds only the jar, so following it left the old image in
		// place.
		expect(message).toContain('npm run sidecar:rebuild:windows');
		expect(message).not.toContain('mvn package');
	});

	it('rejects empty required string fields', () => {
		for (const field of [
			'phase',
			'appVersion',
			'apiVersion',
			'minClientVersion',
			'dbSchemaVersion'
		] as const) {
			const broken = { ...baseReadiness, [field]: '' };
			expect(() => parseReadiness(broken), `empty ${field}`).toThrow(BackendReadinessError);
		}
	});

	it('allows null/undefined reason but rejects non-string', () => {
		expect(() => parseReadiness({ ...baseReadiness, reason: null })).not.toThrow();
		expect(() => parseReadiness({ ...baseReadiness, reason: undefined })).not.toThrow();
		expect(() => parseReadiness({ ...baseReadiness, reason: 42 })).toThrow(BackendReadinessError);
	});
});

describe('assertCompatible', () => {
	it('accepts matching API major and adequate client version', () => {
		expect(() => assertCompatible(baseReadiness)).not.toThrow();
	});

	it('rejects API major mismatch', () => {
		expect(() => assertCompatible({ ...baseReadiness, apiVersion: '2.0.0' })).toThrow(
			BackendCompatibilityError
		);
	});

	it('rejects client older than minClientVersion', () => {
		// One minor past the client's own version, so a version bump cannot meet it
		const client = parseSemver(CLIENT_VERSION, 'clientVersion');
		const newer = `${client.major}.${client.minor + 1}.0`;
		expect(() => assertCompatible({ ...baseReadiness, minClientVersion: newer })).toThrow(
			BackendCompatibilityError
		);
	});

	it('rejects malformed apiVersion semver', () => {
		expect(() => assertCompatible({ ...baseReadiness, apiVersion: 'one.two' })).toThrow(
			BackendCompatibilityError
		);
	});
});

describe('assertSessionMatchesReadiness', () => {
	it('passes when fields match', () => {
		expect(() => assertSessionMatchesReadiness(baseSession, baseReadiness)).not.toThrow();
	});

	it('throws on any drift', () => {
		const drift: Array<keyof SystemReadinessResponse & keyof SessionPayload> = [
			'appName',
			'appVersion',
			'apiVersion',
			'minClientVersion',
			'dbSchemaVersion'
		];
		for (const field of drift) {
			const readiness = { ...baseReadiness, [field]: 'X' } as SystemReadinessResponse;
			expect(
				() => assertSessionMatchesReadiness(baseSession, readiness),
				`drift on ${field}`
			).toThrow(BackendReadinessError);
		}
	});
});

/*
 * The readiness request has no timeout of its own, so on a backend that never
 * answers it only the boot's signal ends the wait (UPDATER_AUDIT §6).
 */
describe('waitForBackendReadiness with the boot signal', () => {
	beforeEach(() => {
		httpFetchMock.mockReset();
	});

	it('gives up on a request that is never answered when the signal aborts, and sends no other', async () => {
		// As the HTTP plugin does: the request ends only when the signal it was
		// handed aborts. Without one it stays pending.
		httpFetchMock.mockImplementation(
			(_input, init) =>
				new Promise((_resolve, reject) => {
					init?.signal?.addEventListener('abort', () => reject(new Error('Request cancelled')));
				})
		);
		const controller = new AbortController();

		const waiting = waitForBackendReadiness(baseSession, { signal: controller.signal });
		expect(httpFetchMock).toHaveBeenCalledOnce();
		controller.abort(new Error('boot timed out'));

		await expect(waiting).rejects.toThrow('Backend readiness check was aborted');
		expect(httpFetchMock).toHaveBeenCalledOnce();
	});

	it('gives up in the pause between two attempts when the signal aborts', async () => {
		httpFetchMock.mockRejectedValue(new Error('connection refused'));
		const controller = new AbortController();

		const waiting = waitForBackendReadiness(baseSession, {
			delayMs: 60_000,
			signal: controller.signal
		});
		// Past the failed request and into the pause, which starts in microtasks.
		await new Promise((resolve) => setTimeout(resolve, 0));
		controller.abort(new Error('boot timed out'));

		await expect(waiting).rejects.toThrow('Backend readiness check was aborted');
		expect(httpFetchMock).toHaveBeenCalledOnce();
	});
});

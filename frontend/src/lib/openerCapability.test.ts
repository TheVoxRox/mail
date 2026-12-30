import { readFileSync } from 'node:fs';
import { describe, expect, it } from 'vitest';
import { EXTERNAL_LINK_PROTOCOLS } from './externalLinks.js';

/*
 * Every suite mocks the plugin, so none of them reaches the permission. These
 * hold what the shell grants to what the frontend asks for.
 */
describe('the opener capability', () => {
	const { permissions } = JSON.parse(
		readFileSync(new URL('../../src-tauri/capabilities/default.json', import.meta.url), 'utf8')
	) as { permissions: (string | { identifier: string; allow: unknown[] })[] };
	const identifier = (permission: (typeof permissions)[number]) =>
		typeof permission === 'string' ? permission : permission.identifier;
	const named = (prefix: string) =>
		permissions.filter((permission) => identifier(permission).startsWith(prefix));

	it('opens addresses of the four schemes in the default application, and nothing else', () => {
		expect(named('opener:')).toEqual([
			{
				identifier: 'opener:allow-open-url',
				allow: ['http://*', 'https://*', 'mailto:*', 'tel:*'].map((url) => ({ url }))
			}
		]);
		expect([...EXTERNAL_LINK_PROTOCOLS]).toEqual(['http:', 'https:', 'mailto:', 'tel:']);
	});

	// By the whole list, since the deprecated open comes back as `shell:default` too.
	it('grants the shell plugin the start and the end of the sidecar alone', () => {
		expect(named('shell:').map(identifier)).toEqual(['shell:allow-spawn', 'shell:allow-kill']);
	});
});

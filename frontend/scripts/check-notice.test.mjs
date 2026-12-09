import path from 'node:path';
import { afterEach, beforeEach, describe, expect, it } from 'vitest';
import { createGateRepo } from './test-support/gate-repo.mjs';

/*
 * The gate compares the components of the bundled NOTICE.txt with those of the
 * three license inventories, by name and version per ecosystem. The fixtures
 * below are written in the formats the four generators write, and the cases
 * are the faults the gate exists for (a notice behind an inventory, a notice
 * listing what ships nothing, a scope dropped), the differences it has to leave
 * alone (licence spelling, prose, a Maven title with brackets, licence-text
 * bullets, line endings), and the ways it could pass by reading nothing.
 */

const GATE = 'check-notice.mjs';

const NOTICE = 'frontend/src-tauri/resources/NOTICE.txt';
const FRONTEND = 'frontend/THIRD_PARTY_LICENSES.md';
const BACKEND = 'backend/THIRD_PARTY_LICENSES.md';
const TAURI = 'frontend/src-tauri/THIRD_PARTY_LICENSES.md';

/** An inventory as the three regen scripts write one: prose, counts, licence groups. */
function inventory(title, groups) {
	const lines = [`# Third-Party Licenses — ${title}`, '', 'Scope paragraph.', ''];
	const total = groups.reduce((sum, [, entries]) => sum + entries.length, 0);
	lines.push(`Counts: ${total} total.`, '');
	for (const [license, entries] of groups) {
		lines.push(`## ${license} (${entries.length})`, '');
		for (const entry of entries) lines.push(`- ${entry}`);
		lines.push('');
	}
	return lines.join('\n');
}

const RULE = '------------------------------------------------------------------';

/**
 * A notice as generate-bundled-notice.mjs writes one. `components` are
 * [name, version, ecosystem]; a group may carry a licence text, whose own
 * bullets must not be read as components.
 */
function notice(groups) {
	const lines = [
		'VoxRox Mail — Third-Party Notices',
		'',
		'Total third-party components: 0',
		RULE,
		''
	];
	for (const { license, text, components } of groups) {
		lines.push(`## ${license}  —  ${components.length} component(s)`, '');
		lines.push(
			text ? 'License text:' : `License text: see https://spdx.org/licenses/${license}.html`
		);
		if (text) lines.push('', text);
		lines.push('', 'Components and their copyright notices:', '');
		for (const [name, version, ecosystem] of components) {
			lines.push(
				`  * ${name} ${version}  [${ecosystem}]`,
				'      Someone',
				'      git+https://example.com/x.git',
				''
			);
		}
		lines.push(RULE, '');
	}
	return lines.join('\n');
}

const BSD_TEXT = [
	'Redistribution and use in source and binary forms, with or without',
	'modification, are permitted provided that the following conditions are met:',
	'',
	'  * Redistributions of source code must retain the above copyright notice.'
].join('\n');

const INVENTORIES = {
	[FRONTEND]: inventory('Frontend (npm)', [
		[
			'MIT',
			[
				'**@emnapi/core** 1.11.3 — [https://github.com/toyobayashi/emnapi](https://github.com/toyobayashi/emnapi)',
				'**cookie** 1.1.1'
			]
		],
		['MIT\\*', ['**svelte-toolbelt** 0.10.7']]
	]),
	[BACKEND]: inventory('Backend (Maven)', [
		[
			'Apache-2.0',
			[
				'**Byte Buddy** `without dependencies) (net.bytebuddy:byte-buddy:1.18.17` — [https://bytebuddy.net/byte-buddy](https://bytebuddy.net/byte-buddy)',
				'**SQLite JDBC** `org.xerial:sqlite-jdbc:3.54.1.0 (natives-windows, without-natives)` — [https://github.com/xerial/sqlite-jdbc](https://github.com/xerial/sqlite-jdbc)'
			]
		],
		['BSD-3-Clause', ['**jsoup** `org.jsoup:jsoup:1.24.1`']]
	]),
	[TAURI]: inventory('Tauri Runtime (Cargo crates)', [
		[
			'MIT OR Apache-2.0',
			[
				'**cookie** 0.18.3 — [https://github.com/SergioBenitez/cookie-rs](https://github.com/SergioBenitez/cookie-rs)'
			]
		]
	])
};

/*
 * The same components, grouped as the SBOMs group them: svelte-toolbelt under
 * MIT where license-checker says `MIT*`, jsoup under MIT where the Maven
 * inventory says BSD-3-Clause. Licences are not compared, so this agrees.
 */
const NOTICE_GROUPS = [
	{
		license: 'MIT',
		components: [
			['@emnapi/core', '1.11.3', 'npm'],
			['cookie', '1.1.1', 'npm'],
			['svelte-toolbelt', '0.10.7', 'npm'],
			['jsoup', '1.24.1', 'maven']
		]
	},
	{
		license: 'BSD-3-Clause',
		text: BSD_TEXT,
		components: [
			['byte-buddy', '1.18.17', 'maven'],
			['sqlite-jdbc', '3.54.1.0', 'maven']
		]
	},
	{ license: 'MIT OR Apache-2.0', components: [['cookie', '0.18.3', 'cargo']] }
];

let repo;

function seed({ inventories = INVENTORIES, groups = NOTICE_GROUPS } = {}) {
	for (const [file, text] of Object.entries(inventories)) repo.write(file, text);
	repo.write(NOTICE, notice(groups));
	repo.commit('seed');
}

/** The notice groups with one component's fields replaced, or the component dropped. */
function withComponent(name, ecosystem, replacement) {
	return NOTICE_GROUPS.map((group) => ({
		...group,
		components: group.components.flatMap((c) =>
			c[0] === name && c[2] === ecosystem ? (replacement ? [replacement] : []) : [c]
		)
	}));
}

beforeEach(() => {
	repo = createGateRepo();
});

afterEach(() => {
	repo.cleanup();
});

describe('check-notice', () => {
	/*
	 * Also the cases it must leave alone: a licence spelled differently on each
	 * side, Maven compared by artifactId and version whatever the group and the
	 * classifiers, a Maven title whose brackets spill into the code span, a
	 * licence text with a bullet of its own, and `cookie` in two ecosystems.
	 */
	it('passes when the notice and the three inventories name the same components', () => {
		seed();

		const result = repo.run(GATE);

		expect(result.stderr).toBe('');
		expect(result.status).toBe(0);
		expect(result.stdout).toContain('Notice OK');
		expect(result.stdout).toContain('3 npm, 3 maven, 1 cargo');
	});

	/*
	 * The incident of #890: a dependency PR regenerates the inventory its bump
	 * needs and leaves the notice as it was.
	 */
	it('fails when an inventory moved a version and the notice was not rendered again', () => {
		seed();
		repo.write(FRONTEND, INVENTORIES[FRONTEND].replace('**cookie** 1.1.1', '**cookie** 1.1.2'));
		repo.commit('bump cookie, regen:licenses only');

		const result = repo.run(GATE);

		expect(result.status).toBe(1);
		expect(result.stderr).toContain(`npm: cookie 1.1.1 is in NOTICE.txt, not in ${FRONTEND}`);
		expect(result.stderr).toContain(`npm: cookie 1.1.2 is in ${FRONTEND}, not in NOTICE.txt`);
		expect(result.stderr).not.toContain('cargo:');
		expect(result.stderr).toContain('npm run regen:notice');
	});

	/*
	 * The digest this gate replaced could not see either of the next two: the
	 * notice rendered from an SBOM that lists more than ships, with the
	 * inventories untouched.
	 */
	it('fails when the notice lists a package the inventory does not', () => {
		seed({
			groups: [
				...NOTICE_GROUPS,
				{ license: 'MIT', components: [['@emnapi/core', '1.11.1', 'npm']] }
			]
		});

		const result = repo.run(GATE);

		expect(result.status).toBe(1);
		expect(result.stderr).toContain(
			`npm: @emnapi/core 1.11.1 is in NOTICE.txt, not in ${FRONTEND}`
		);
	});

	it('fails when the notice prints an npm package without its scope', () => {
		seed({ groups: withComponent('@emnapi/core', 'npm', ['core', '1.11.3', 'npm']) });

		const result = repo.run(GATE);

		expect(result.status).toBe(1);
		expect(result.stderr).toContain('npm: core 1.11.3 is in NOTICE.txt');
		expect(result.stderr).toContain(
			`npm: @emnapi/core 1.11.3 is in ${FRONTEND}, not in NOTICE.txt`
		);
	});

	it('fails when a Maven artifact is in the inventory and not in the notice', () => {
		seed({ groups: withComponent('sqlite-jdbc', 'maven', null) });

		const result = repo.run(GATE);

		expect(result.status).toBe(1);
		expect(result.stderr).toContain(
			`maven: sqlite-jdbc 3.54.1.0 is in ${BACKEND}, not in NOTICE.txt`
		);
	});

	it('passes when only the prose above an inventory component list changed', () => {
		seed();
		repo.write(
			BACKEND,
			INVENTORIES[BACKEND].replace('Scope paragraph.', 'A reworded scope paragraph.')
		);
		repo.commit();

		const result = repo.run(GATE);

		expect(result.status).toBe(0);
	});

	it('passes on a working copy with CRLF line endings', () => {
		seed();
		repo.write(FRONTEND, INVENTORIES[FRONTEND].replace(/\n/g, '\r\n'));
		repo.write(NOTICE, notice(NOTICE_GROUPS).replace(/\n/g, '\r\n'));

		const result = repo.run(GATE);

		expect(result.status).toBe(0);
	});

	/*
	 * A generator that changed its format would otherwise leave entries the gate
	 * skips, and two lists that agree because neither was read.
	 */
	it('fails on an inventory entry it cannot read', () => {
		seed();
		repo.write(TAURI, INVENTORIES[TAURI].replace('**cookie** 0.18.3', 'cookie@0.18.3'));
		repo.commit();

		const result = repo.run(GATE);

		expect(result.status).toBe(1);
		expect(result.stderr).toContain(`${TAURI}: - cookie@0.18.3`);
		expect(result.stderr).toContain('check-notice.test.mjs');
	});

	it('fails on a notice component it cannot read', () => {
		seed();
		repo.write(
			NOTICE,
			notice(NOTICE_GROUPS).replace('  * jsoup 1.24.1  [maven]', '  * jsoup 1.24.1 [maven]')
		);
		repo.commit();

		const result = repo.run(GATE);

		expect(result.status).toBe(1);
		expect(result.stderr).toContain(`${NOTICE}: * jsoup 1.24.1 [maven]`);
	});

	it('fails when an ecosystem has no components on either side', () => {
		const inventories = {
			...INVENTORIES,
			[TAURI]: inventory('Tauri Runtime (Cargo crates)', [['MIT', []]])
		};
		seed({ inventories, groups: withComponent('cookie', 'cargo', null) });

		const result = repo.run(GATE);

		expect(result.status).toBe(1);
		expect(result.stderr).toContain(`cargo: no components read from ${TAURI}`);
	});

	it('fails when an inventory has no component list', () => {
		seed();
		repo.write(FRONTEND, '# Third-Party Licenses — Frontend (npm)\n\nCounts: 0 packages total.\n');
		repo.commit();

		const result = repo.run(GATE);

		expect(result.status).toBe(1);
		expect(result.stderr).toContain(`${FRONTEND}: no \`## \` licence heading`);
	});

	it('fails when the notice is missing', () => {
		seed();
		repo.remove(NOTICE);
		repo.commit();

		const result = repo.run(GATE);

		expect(result.status).toBe(1);
		expect(result.stderr).toContain(`cannot read ${NOTICE}`);
	});

	/*
	 * A hook in a linked worktree exports GIT_DIR, and git then takes the
	 * current directory, frontend/, for the top of the tree. A root asked of
	 * git (`rev-parse --show-toplevel`) would be frontend/, and every file would
	 * be looked for under frontend/frontend/ — this case fails on exactly that.
	 */
	it('reads the files from a hook that exports GIT_DIR, as a linked worktree does', () => {
		seed();

		const result = repo.run(GATE, [], { env: { GIT_DIR: path.join(repo.root, '.git') } });

		expect(result.status).toBe(0);
	});
});

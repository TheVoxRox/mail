/**
 * Fails when the bundled NOTICE.txt and the license inventories do not name
 * the same components.
 *
 * `frontend/src-tauri/resources/NOTICE.txt` ships inside the installer and is
 * shown in Settings, so a stale one hands the user a component list that does
 * not match the package. It went stale in five dependency PRs in a row (#872,
 * #873, #875, #876, #886): each regenerated the inventory its bump needed and
 * none rendered the notice again, and nothing noticed until the release cut
 * (#890) compared them by hand.
 *
 * The notice cannot be rendered here. It is built from the three CycloneDX
 * SBOMs, the packaged backend jar, `cargo tree` and the installed
 * `node_modules`, none committed and all needing a full toolchain. But the
 * notice is committed, and so are the three inventories, each the account of
 * one ecosystem's shipped components by another tool. So this gate reads the
 * components out of all four files and compares them, ecosystem by ecosystem,
 * by name and version. It reads only committed files, so it gives the same
 * answer on every platform and in CI.
 *
 * Before the npm lists of the two agreed, this gate compared a digest of each
 * inventory, recorded when the notice was rendered (#891). That caught an
 * inventory regenerated without the notice, and nothing else: not a notice
 * rendered from a stale SBOM, and not the two generators disagreeing about what
 * ships, which is how the notice's npm part went without the packages npm
 * installs inside another package (#923), listed packages nothing loads, and
 * printed scoped packages without their scope.
 *
 * Name and version, not licence: license-checker, the Maven license plugin and
 * the SBOMs each spell licences their own way (`MIT*`, a multi-licensed Jakarta
 * spec grouped under the licence the inventory redistributes it by), so a
 * licence comparison would fail on files that are both fresh. A component that
 * changes licence does so in a new version. The notice prints a Maven artifact
 * by its artifactId and the inventory by `group:artifact:version` with the
 * classifiers it ships under, so Maven compares by artifactId and version.
 *
 * What it cannot see: a dependency bump that regenerated neither the inventory
 * nor the notice. The release checklist's section 8a covers that half, by
 * regenerating everything on the release platform.
 *
 * A line in a component list that it cannot read fails the gate rather than
 * being skipped: a generator that changed its format would otherwise leave two
 * lists that agree because both are empty.
 *
 * Usage: node scripts/check-notice.mjs (or `npm run check:notice`).
 */

import { readFileSync } from 'node:fs';
import path from 'node:path';
import process from 'node:process';
import { fileURLToPath } from 'node:url';

/*
 * From where this script lives, like the NUL and line-ending gates: a hook in a
 * linked worktree exports GIT_DIR, which makes git take the current directory
 * for the top of the tree, so a root asked of git would be frontend/.
 */
const repoRoot = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..', '..');

const NOTICE = 'frontend/src-tauri/resources/NOTICE.txt';

/** Each ecosystem's inventory, and how its entry lines carry name and version. */
const INVENTORIES = [
	{ ecosystem: 'npm', file: 'frontend/THIRD_PARTY_LICENSES.md', format: 'plain' },
	{ ecosystem: 'maven', file: 'backend/THIRD_PARTY_LICENSES.md', format: 'gav' },
	{ ecosystem: 'cargo', file: 'frontend/src-tauri/THIRD_PARTY_LICENSES.md', format: 'plain' }
];

const REGEN =
	'Render the notice again — from frontend/, `npm run regen:sbom:all && npm run regen:notice`, ' +
	'or `npm run regen:licenses:all`, which also regenerates the inventories — and commit ' +
	'NOTICE.txt with the inventory. If a fresh render still differs, the notice generator ' +
	'(frontend/scripts/generate-bundled-notice.mjs) and the generator of that inventory ' +
	'disagree about what ships: fix the one that is wrong, not either file by hand.';

const NEW_FORMAT =
	'A generator changed how it writes a component. Teach this check the new format in the ' +
	'same commit, and its suite (scripts/check-notice.test.mjs) with it.';

function fail(message, remedy = REGEN) {
	console.error(`check:notice: ${message}\n\n${remedy}`);
	process.exit(1);
}

function read(file) {
	try {
		return readFileSync(path.join(repoRoot, file), 'utf8').replace(/\r\n/g, '\n');
	} catch (e) {
		return fail(
			`cannot read ${file}: ${e.message}`,
			'Each of these files is committed; restore it.'
		);
	}
}

const unreadable = [];

/*
 * The notice's components, by ecosystem. Only the lines under each group's
 * "Components and their copyright notices:" are read: the licence texts above
 * them have `  * ` bullets of their own (BSD's conditions, for one).
 */
function noticeComponents(text) {
	const found = new Map(INVENTORIES.map(({ ecosystem }) => [ecosystem, new Set()]));
	let inList = false;
	for (const line of text.split('\n')) {
		if (line === 'Components and their copyright notices:') inList = true;
		else if (/^-{10,}$/.test(line)) inList = false;
		else if (inList && line.startsWith('  * ')) {
			const m = line.match(/^ {2}\* (\S+) (\S+) {2}\[([a-z]+)\]$/);
			if (m && found.has(m[3])) found.get(m[3]).add(`${m[1]} ${m[2]}`);
			else unreadable.push(`  ${NOTICE}: ${line.trim()}`);
		}
	}
	return found;
}

/** An inventory's components: the `- ` lines from its first licence heading on. */
function inventoryComponents({ file, format }) {
	const text = read(file);
	const found = new Set();
	const firstGroup = text.search(/^## /m);
	if (firstGroup === -1) {
		unreadable.push(`  ${file}: no \`## \` licence heading, so no component list`);
		return found;
	}
	for (const line of text.slice(firstGroup).split('\n')) {
		if (!line.startsWith('- ')) continue;
		const entry = format === 'gav' ? gavEntry(line) : plainEntry(line);
		if (entry) found.add(entry);
		else unreadable.push(`  ${file}: ${line}`);
	}
	return found;
}

/** `- **@scope/name** 1.2.3 — [url](url)`, with Prettier's backslash escapes undone. */
function plainEntry(line) {
	const m = line.match(/^- \*\*(.+?)\*\* (\S+)(?: — .*)?$/);
	return m ? `${m[1].replace(/\\(.)/g, '$1')} ${m[2]}` : null;
}

/*
 * `- **Title** \`group:artifact:version (classifier, …)\` — [url](url)`. Read
 * from the end of the code span, because a title with brackets of its own
 * ("Byte Buddy (without dependencies)") leaves part of itself in front of
 * the group.
 */
function gavEntry(line) {
	const m = line.match(/^- \*\*.+?\*\* `([^`]+)`(?: — .*)?$/);
	const gav = m?.[1].match(/:([^\s:()]+):([^\s:()]+)(?: \([^)]*\))?$/);
	return gav ? `${gav[1]} ${gav[2]}` : null;
}

const notice = noticeComponents(read(NOTICE));
const problems = [];
for (const inventory of INVENTORIES) {
	const { ecosystem, file } = inventory;
	const listed = inventoryComponents(inventory);
	const noticed = notice.get(ecosystem);
	if (listed.size === 0 || noticed.size === 0) {
		problems.push(
			`  ${ecosystem}: no components read from ${listed.size === 0 ? file : NOTICE}, ` +
				'so there is nothing to compare'
		);
		continue;
	}
	for (const c of [...noticed].sort()) {
		if (!listed.has(c)) problems.push(`  ${ecosystem}: ${c} is in NOTICE.txt, not in ${file}`);
	}
	for (const c of [...listed].sort()) {
		if (!noticed.has(c)) problems.push(`  ${ecosystem}: ${c} is in ${file}, not in NOTICE.txt`);
	}
}

if (unreadable.length > 0) {
	fail(`lines in a component list this check cannot read:\n${unreadable.join('\n')}`, NEW_FORMAT);
}
if (problems.length > 0) {
	fail(
		`${NOTICE} and the license inventories do not name the same components.\n${problems.join('\n')}`
	);
}

const counts = INVENTORIES.map(({ ecosystem }) => `${notice.get(ecosystem).size} ${ecosystem}`);
console.log(`Notice OK: NOTICE.txt names what the license inventories do (${counts.join(', ')}).`);

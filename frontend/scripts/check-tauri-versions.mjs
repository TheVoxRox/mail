/**
 * Keeps the Tauri set on one release: the crates in src-tauri/Cargo.lock, the
 * packages in package-lock.json, and the installer template ported from the
 * bundler.
 *
 * `tauri build` and `tauri dev` stop with "Found version mismatched Tauri
 * packages" when an npm package and the crate it pairs with differ in major or
 * minor version (`check_mismatched_packages` in tauri-cli's info/plugins.rs):
 * `@tauri-apps/api` with the `tauri` crate, and every `@tauri-apps/plugin-*`
 * with its `tauri-plugin-*` crate. Nothing in CI runs a Tauri build, so a split
 * bump stays green until somebody builds the app on their own machine or a
 * release is cut. Dependabot proposes exactly that split: the crate in its
 * Cargo pull request and the two npm packages in two npm ones, each green on
 * its own (#1079, #1080).
 *
 * Four things are asserted, all against the lockfiles, which are what a build
 * installs:
 *   1. `@tauri-apps/api` and the `tauri` crate share major.minor.
 *   2. Every `@tauri-apps/plugin-<name>` installed and its `tauri-plugin-<name>`
 *      crate share major.minor. A crate plugin with no npm half, such as the
 *      log plugin driven from Rust only, has nothing to agree with.
 *   3. `@tauri-apps/cli` shares major.minor with the `tauri` crate. The CLI does
 *      not check itself, but it is the bundler, and the bundler and the runtime
 *      it packages are released as one set.
 *   4. The NSIS template named in tauri.conf.json says, in a `(tauri-cli X.Y.Z)`
 *      marker, which bundler template it was ported from, and that is the CLI
 *      installed, to the patch. The template is our copy of the bundler's
 *      installer.nsi, and the includes the CLI writes beside it at build time
 *      come from the installed CLI, so the two have to come from one release.
 *      Patch releases change the template too: the copy here was 2.12.3's
 *      while 2.12.6 built it, and 2.13.0 renamed the variables the language
 *      strings read. A copy behind its includes fails to compile or, worse,
 *      compiles and prints a variable's name where its value belongs.
 */

import { readFile } from 'node:fs/promises';
import path from 'node:path';
import process from 'node:process';

const frontendDir = process.cwd();
const tauriDir = path.join(frontendDir, 'src-tauri');

/** `name` -> every version Cargo.lock resolves it to. */
function cratesOf(cargoLock) {
	const crates = new Map();
	for (const block of cargoLock.split(/^\[\[package\]\]$/m).slice(1)) {
		const name = /^name = "([^"]+)"$/m.exec(block)?.[1];
		const version = /^version = "([^"]+)"$/m.exec(block)?.[1];
		if (!name || !version) continue;
		if (!crates.has(name)) crates.set(name, []);
		crates.get(name).push(version);
	}
	return crates;
}

/**
 * `@tauri-apps/<name>` -> the version installed at the top of node_modules,
 * which is the one the CLI asks the package manager about.
 */
function npmPackagesOf(packageLock) {
	const packages = new Map();
	for (const [key, entry] of Object.entries(packageLock.packages ?? {})) {
		const match = /^node_modules\/(@tauri-apps\/[^/]+)$/.exec(key);
		if (match && typeof entry.version === 'string') packages.set(match[1], entry.version);
	}
	return packages;
}

function majorMinor(version) {
	const match = /^(\d+)\.(\d+)\./.exec(version);
	return match ? `${match[1]}.${match[2]}` : null;
}

const cargoLock = await readFile(path.join(tauriDir, 'Cargo.lock'), 'utf8');
const packageLock = JSON.parse(await readFile(path.join(frontendDir, 'package-lock.json'), 'utf8'));
const tauriConf = JSON.parse(await readFile(path.join(tauriDir, 'tauri.conf.json'), 'utf8'));

const crates = cratesOf(cargoLock);
const npm = npmPackagesOf(packageLock);

const missing = [
	['src-tauri/Cargo.lock', 'tauri', crates.has('tauri')],
	['package-lock.json', '@tauri-apps/api', npm.has('@tauri-apps/api')],
	['package-lock.json', '@tauri-apps/cli', npm.has('@tauri-apps/cli')]
].filter(([, , present]) => !present);
if (missing.length > 0) {
	throw new Error(
		`Tauri versions: ${missing.map(([file, name]) => `${file} has no ${name}`).join('; ')}. ` +
			`If the app moved away from it, this gate needs rewriting, not deleting: the packages ` +
			`that remain still have to agree.`
	);
}

const problems = [];

/** One npm package against one crate, every resolved copy of the crate. */
function pair(npmName, crateName) {
	const npmVersion = npm.get(npmName);
	for (const crateVersion of crates.get(crateName)) {
		if (majorMinor(npmVersion) !== majorMinor(crateVersion)) {
			problems.push(`${npmName} ${npmVersion} and the ${crateName} crate ${crateVersion}`);
		}
	}
}

pair('@tauri-apps/api', 'tauri');
pair('@tauri-apps/cli', 'tauri');

const pluginPairs = [];
for (const npmName of [...npm.keys()].sort()) {
	const plugin = /^@tauri-apps\/plugin-(.+)$/.exec(npmName)?.[1];
	if (!plugin || !crates.has(`tauri-plugin-${plugin}`)) continue;
	pair(npmName, `tauri-plugin-${plugin}`);
	pluginPairs.push(plugin);
}

if (problems.length > 0) {
	throw new Error(
		`Tauri versions: these npm packages and crates differ in major.minor:\n` +
			problems.map((problem) => `  ${problem}`).join('\n') +
			`\n\n\`tauri build\` and \`tauri dev\` refuse to run on such a pair, and no CI job ` +
			`builds the app, so nothing else reports it. Move the set in one pull request: the ` +
			`crates in src-tauri (\`cargo update -p tauri\`), the npm packages, and the installer ` +
			`template with the CLI. A Dependabot pull request that moves only one half holds that ` +
			`half back in its record commit (CONTRIBUTING.md, "Landing a Dependabot pull request").`
	);
}

const cli = npm.get('@tauri-apps/cli');
const templateRel = tauriConf.bundle?.windows?.nsis?.template;
let templateNote = 'no NSIS template configured';
if (templateRel) {
	const template = await readFile(path.join(tauriDir, templateRel), 'utf8');
	const portedFrom = /\(tauri-cli (\d+\.\d+\.\d+[^)\s]*)\)/.exec(template)?.[1];
	if (!portedFrom) {
		throw new Error(
			`Tauri versions: src-tauri/${templateRel} does not say which bundler template it was ` +
				`ported from. Its first comment names it as "(tauri-cli ${cli})", the version of ` +
				`@tauri-apps/cli whose installer.nsi it copies.`
		);
	}
	if (portedFrom !== cli) {
		throw new Error(
			`Tauri versions: src-tauri/${templateRel} is ported from tauri-cli ${portedFrom}, but ` +
				`package-lock.json installs @tauri-apps/cli ${cli}.\n\n` +
				`The CLI writes its own includes beside the template at build time, so the two have ` +
				`to come from one release. Compare the bundler's template between the two tags, ` +
				`crates/tauri-bundler/src/bundle/windows/nsis/ (installer.nsi, includes/, ` +
				`languages/English.nsh):\n` +
				`  https://github.com/tauri-apps/tauri/compare/tauri-cli-v${portedFrom}...tauri-cli-v${cli}\n` +
				`port what changed into the template and windows/Czech.nsh, then write ${cli} in its ` +
				`marker. An empty comparison needs only the marker.`
		);
	}
	templateNote = `${templateRel} ported from tauri-cli ${portedFrom}`;
}

console.log(
	`Tauri versions OK: tauri ${crates.get('tauri').join(', ')}, @tauri-apps/api ` +
		`${npm.get('@tauri-apps/api')}, @tauri-apps/cli ${cli}; ${pluginPairs.length} plugin ` +
		`pair(s)${pluginPairs.length > 0 ? ` (${pluginPairs.join(', ')})` : ''}; ${templateNote}.`
);

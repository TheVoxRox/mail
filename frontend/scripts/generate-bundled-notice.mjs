#!/usr/bin/env node
/**
 * Builds NOTICE.txt that ships with the desktop installer.
 *
 * Strict-compliance content (compared to the simpler list-only version):
 *
 *   1. Full canonical text of every license that appears in the
 *      dependency tree (vendored under scripts/notice-templates/). MIT
 *      and BSD only mandate the permission notice + copyright; Apache 2.0
 *      and MPL mandate the full text. We include all of them so the
 *      reader has the actual terms in front of them.
 *
 *   2. Per-component copyright holder (extracted from each CycloneDX SBOM
 *      via `publisher` for Maven and `author` for Cargo; for npm the
 *      SBOM has neither field, so we fall back to license-checker
 *      output cached in THIRD_PARTY_LICENSES.md). Without the copyright
 *      holder the MIT permission notice in (1) cannot legally be honoured
 *      by the redistributor.
 *
 *   3. Source-code availability statement for MPL 2.0 components — the
 *      upstream repository URL printed beside the package.
 *
 * Source of truth: the three CycloneDX SBOMs produced by `regen:sbom:all`,
 * with the Maven one narrowed to what the packaged jar actually carries — a
 * NOTICE is a statement about redistribution, and the dependency tree is wider
 * than the artifact in one direction and narrower in the other (see
 * distributedMavenComponents below). That narrowing needs a built backend jar.
 * The Cargo one is narrowed the same way, to what the Windows build compiles
 * (builtCargoComponents below), which needs `cargo` on the PATH.
 * Run `npm run regen:sbom:all && npm run regen:notice` to render this file
 * directly, or `npm run regen:licenses:all` for the one-shot release regen
 * (inventories + SBOMs + this notice). Either way the SBOMs must be fresh
 * first — this script reads them, it does not build them.
 *
 * Output: `frontend/src-tauri/resources/NOTICE.txt` (overwritten).
 * `npm run check:notice` compares its components with the three committed
 * license inventories, name and version, so regenerating an inventory without
 * rendering the notice again fails `npm run check`, and so does a notice that
 * lists what an inventory does not.
 */

import { readFileSync, writeFileSync, mkdirSync, readdirSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import path from 'node:path';
import { packagedArtifacts } from '../../backend/scripts/lib/packaged-artifacts.mjs';
import { builtCrates } from '../src-tauri/scripts/lib/built-crates.mjs';

const here = path.dirname(fileURLToPath(import.meta.url));
const repoRoot = path.resolve(here, '..', '..');
const templatesDir = path.join(here, 'notice-templates');
const outDir = path.resolve(repoRoot, 'frontend', 'src-tauri', 'resources');
const outFile = path.join(outDir, 'NOTICE.txt');

const sbomSources = [
	{
		label: 'Frontend (npm — runtime dependencies)',
		path: path.resolve(repoRoot, 'frontend', 'bom.json'),
		ecosystem: 'npm'
	},
	{
		label: 'Backend (Maven — artefacts inside the shipped jar)',
		path: path.resolve(repoRoot, 'backend', 'target', 'bom.json'),
		ecosystem: 'maven'
	},
	{
		label: 'Tauri runtime (Cargo — crates the Windows build compiles)',
		path: path.resolve(repoRoot, 'frontend', 'src-tauri', 'bom.json'),
		ecosystem: 'cargo'
	}
];

function readSbom(file) {
	try {
		return JSON.parse(readFileSync(file, 'utf8'));
	} catch (e) {
		console.error(
			`Cannot read ${path.relative(repoRoot, file)}: ${e.message}\n` +
				`Run \`npm run regen:sbom:all\` first.`
		);
		process.exit(1);
	}
}

/**
 * Normalise the licence identifier coming out of a CycloneDX SBOM into
 * a canonical SPDX id. CycloneDX accepts either `license.id` (preferred)
 * or `license.expression` (compound). We keep simple SPDX ids and treat
 * "A OR B" expressions as a separate group so users can see them
 * verbatim.
 */
function componentLicense(component) {
	const lic = component.licenses?.[0];
	if (!lic) return 'UNKNOWN';
	if (lic.license?.id) return lic.license.id;
	if (lic.expression) return lic.expression;
	if (lic.license?.name) return lic.license.name;
	return 'UNKNOWN';
}

const frontendDir = path.resolve(repoRoot, 'frontend');

/** The value of a CycloneDX property on a component, or undefined. */
function componentProperty(component, name) {
	return component.properties?.find((p) => p.name === name)?.value;
}

/**
 * The name a reader looks an npm package up by. cyclonedx-npm splits a scoped
 * name into `group` and `name`, so `@tauri-apps/api` arrives as group
 * `@tauri-apps` and name `api`. Printed without the scope, `@emnapi/core` and
 * `@floating-ui/core` were both `core`.
 */
function npmPackageName(component) {
	return component.group ? `${component.group}/${component.name}` : component.name;
}

/*
 * Read from the directory cyclonedx-npm says the component is installed in.
 * Looking it up by name read `node_modules/api` for `@tauri-apps/api`, which
 * does not exist, and the top-level copy for a package nested at another
 * version.
 */
function npmAuthor(component) {
	const installedAt =
		componentProperty(component, 'cdx:npm:package:path') ??
		path.join('node_modules', npmPackageName(component));
	try {
		const pkg = JSON.parse(
			readFileSync(path.join(frontendDir, installedAt, 'package.json'), 'utf8')
		);
		if (typeof pkg.author === 'string' && pkg.author.trim()) return pkg.author.trim();
		if (pkg.author && typeof pkg.author === 'object' && pkg.author.name) {
			const email = pkg.author.email ? ` <${pkg.author.email}>` : '';
			return `${pkg.author.name}${email}`;
		}
		if (Array.isArray(pkg.contributors) && pkg.contributors.length > 0) {
			const first = pkg.contributors[0];
			if (typeof first === 'string') return first;
			if (first?.name) return `${first.name}${first.email ? ` <${first.email}>` : ''}`;
		}
		if (typeof pkg.maintainers?.[0] === 'object' && pkg.maintainers[0].name) {
			return pkg.maintainers[0].name;
		}
	} catch {
		// No package.json where the SBOM says, as for an SBOM older than
		// node_modules. Caller falls back to the repo URL.
	}
	return '';
}

function componentCopyright(component, ecosystem) {
	if (component.copyright) return component.copyright;
	if (component.author) return component.author;
	if (component.publisher) return component.publisher;
	if (ecosystem === 'npm') {
		const author = npmAuthor(component);
		if (author) return author;
		const repo = component.externalReferences?.find((r) => r.type === 'vcs')?.url;
		return repo
			? `(no author in package.json — see ${repo})`
			: '(copyright not declared in package metadata)';
	}
	return '(copyright not declared)';
}

function componentRepo(component) {
	return component.externalReferences?.find((r) => r.type === 'vcs')?.url || '';
}

/*
 * The Maven SBOM describes the dependency tree, which is deliberately wider
 * than what ships: `repackage` in backend/pom.xml drops springdoc, swagger, the
 * webjars and Jackson 2, and the Spring Boot starters are POM aggregators with
 * no jar. A NOTICE listing those claims to redistribute software it does not.
 *
 * The SBOM itself stays as it is — CVE scanners consume it and want the build's
 * whole surface — so the narrowing happens here, where the question is what
 * reaches a user. The direction that matters legally is the other one:
 * `repackage` injects spring-boot-jarmode-tools, which appears in no scope and
 * so in no SBOM, and shipping it without a notice is the omission this fixes.
 */
function distributedMavenComponents(bom) {
	const packaged = packagedArtifacts(path.resolve(repoRoot, 'backend'));
	/*
	 * Deduplicated by coordinate: since #395 sqlite-jdbc ships as two
	 * classifier jars and the SBOM carries a component for each, which would
	 * print the same package, licence and copyright twice. A notice is per
	 * component, not per file.
	 */
	const seen = new Set();
	const distributed = bom.components.filter((c) => {
		if (!packaged.ships(c.name, c.version)) return false;
		const coordinate = `${c.group}:${c.name}:${c.version}`;
		if (seen.has(coordinate)) return false;
		seen.add(coordinate);
		return true;
	});
	for (const entry of packaged.injected) {
		distributed.push({
			group: entry.groupId,
			name: entry.artifactId,
			version: entry.version,
			publisher: entry.copyright,
			licenses: [{ license: { id: entry.license } }],
			externalReferences: [{ type: 'vcs', url: entry.repo }]
		});
	}
	packaged.assertAllAccountedFor('NOTICE.txt');
	return distributed;
}

/*
 * The Cargo SBOM is wider than the shell for two reasons, and stays so for the
 * same scanners. It carries the build-script crates (cc, embed-resource,
 * tauri-build and what they use), which cargo-cyclonedx marks with the
 * CycloneDX scope `excluded`: "not reachable within a call graph at runtime".
 * And it lists optional crates no build compiles, because it reads
 * `cargo metadata` (see frontend/src-tauri/scripts/lib/built-crates.mjs):
 * https://github.com/CycloneDX/cyclonedx-rust-cargo/issues/766, which the
 * draft PR #877 there fixes.
 * The scope is honoured as the SBOM states it; the second filter, against
 * `cargo tree`, is the workaround for #766 and can go once a cargo-cyclonedx
 * release carries the fix. What is left is the list in
 * frontend/src-tauri/THIRD_PARTY_LICENSES.md, and a crate the build compiles
 * that the SBOM scopes out or lacks fails the assertion instead of vanishing.
 */
function builtCargoComponents(bom) {
	const built = builtCrates(path.resolve(repoRoot, 'frontend', 'src-tauri'));
	const distributed = bom.components.filter(
		(c) => c.scope !== 'excluded' && built.ships(c.name, c.version)
	);
	built.assertAllAccountedFor('NOTICE.txt');
	return distributed;
}

/*
 * cyclonedx-npm puts a package that is installed inside another package's own
 * node_modules, a bundled dependency or a version npm could not hoist, under
 * that package's `components` rather than at the top level. Reading only the
 * top level left those out of the notice while frontend/THIRD_PARTY_LICENSES.md,
 * which walks node_modules, listed them; #906 moved five more there when npm
 * started installing Tailwind's WebAssembly runtime inside
 * `@tailwindcss/oxide-wasm32-wasi`. A package nested at one version in two
 * places is one component, as it is one entry in the inventory.
 *
 * What the walk leaves out is what cyclonedx-npm marks extraneous: installed,
 * yet required by nothing the app installs, so nothing built from the tree can
 * load it. npm ci installs what an optional dependency it skipped asked for:
 * when this was written, the WebAssembly runtime (`@napi-rs/wasm-runtime` and
 * the `@emnapi` packages it needs) of oxc-resolver's wasm32 build,
 * which no machine that builds the app installs. license-checker's
 * `--production`, which builds frontend/THIRD_PARTY_LICENSES.md, drops
 * extraneous packages by the same rule; the notice listed them. The SBOM
 * keeps them for the scanners, as the Maven and Cargo ones keep theirs.
 */
function installedNpmComponents(bom) {
	const seen = new Set();
	const installed = [];
	const visit = (components) => {
		for (const c of components ?? []) {
			const key = `${c.group ?? ''}/${c.name}@${c.version}`;
			const extraneous = componentProperty(c, 'cdx:npm:package:extraneous') === 'true';
			if (!extraneous && !seen.has(key)) {
				seen.add(key);
				installed.push(c);
			}
			visit(c.components);
		}
	};
	visit(bom.components);
	return installed;
}

const licenseTexts = new Map();
for (const file of readdirSync(templatesDir)) {
	if (!file.endsWith('.txt')) continue;
	const id = file.replace(/\.txt$/, '');
	licenseTexts.set(id, readFileSync(path.join(templatesDir, file), 'utf8').trimEnd());
}

// Aggregate components across all three SBOMs, grouped by licence id.
/** @type {Map<string, Array<{name: string, version: string, copyright: string, repo: string, ecosystem: string}>>} */
const byLicense = new Map();
const ecosystemCounts = new Map();
for (const src of sbomSources) {
	const bom = readSbom(src.path);
	const components =
		src.ecosystem === 'maven'
			? distributedMavenComponents(bom)
			: src.ecosystem === 'cargo'
				? builtCargoComponents(bom)
				: installedNpmComponents(bom);
	ecosystemCounts.set(src.ecosystem, components.length);
	for (const c of components) {
		const license = componentLicense(c);
		if (!byLicense.has(license)) byLicense.set(license, []);
		byLicense.get(license).push({
			name: src.ecosystem === 'npm' ? npmPackageName(c) : c.name,
			version: c.version,
			copyright: componentCopyright(c, src.ecosystem),
			repo: componentRepo(c),
			ecosystem: src.ecosystem
		});
	}
}

const sortedLicenses = Array.from(byLicense.keys()).sort((a, b) => {
	const ca = byLicense.get(a).length;
	const cb = byLicense.get(b).length;
	if (ca !== cb) return cb - ca;
	return a.localeCompare(b);
});

const totalComponents = Array.from(byLicense.values()).reduce((acc, list) => acc + list.length, 0);

const header = [
	'VoxRox Mail — Third-Party Notices',
	'==================================',
	'',
	'This file lists every third-party software component bundled with',
	'VoxRox Mail and, when the license requires it, includes the full',
	'license text and the copyright notice that the upstream author has',
	'attached to the component. The product itself is licensed under',
	'the terms of the LICENSE file shipped alongside this notice in the',
	'installation directory.',
	'',
	`Total third-party components: ${totalComponents}`
];
for (const [eco, count] of ecosystemCounts.entries()) {
	header.push(`  ${eco.padEnd(6)} ${count}`);
}
header.push(
	'',
	`Generated: ${new Date().toISOString().slice(0, 10)}`,
	'',
	'Machine-readable CycloneDX SBOM files for each ecosystem are',
	'published alongside the installer on the GitHub Releases page.',
	'',
	'------------------------------------------------------------------',
	''
);

function renderLicenseGroup(licenseId, components) {
	const sortedComponents = components.slice().sort((a, b) => a.name.localeCompare(b.name));
	const sectionLines = [`## ${licenseId}  —  ${components.length} component(s)`, ''];

	const text = licenseTexts.get(licenseId);
	if (text) {
		sectionLines.push('License text:', '', text, '');
	} else {
		// Compound expressions ("Apache-2.0 OR MIT") or licenses we have
		// not vendored: refer the reader to the SPDX repository instead
		// of inlining a guess.
		sectionLines.push(
			`License text: see https://spdx.org/licenses/${encodeURIComponent(licenseId)}.html`,
			''
		);
	}

	sectionLines.push('Components and their copyright notices:', '');
	for (const c of sortedComponents) {
		sectionLines.push(`  * ${c.name} ${c.version}  [${c.ecosystem}]`);
		sectionLines.push(`      ${c.copyright}`);
		if (c.repo) sectionLines.push(`      ${c.repo}`);
		sectionLines.push('');
	}
	sectionLines.push('------------------------------------------------------------------', '');
	return sectionLines.join('\n');
}

const sections = sortedLicenses.map((lic) => renderLicenseGroup(lic, byLicense.get(lic)));

mkdirSync(outDir, { recursive: true });
writeFileSync(outFile, [...header, ...sections].join('\n'), 'utf8');

const sizeKb = (Buffer.byteLength(readFileSync(outFile)) / 1024).toFixed(1);
console.log(
	`Wrote ${path.relative(repoRoot, outFile)} (${sizeKb} KB) — ` +
		`${totalComponents} components across ${sortedLicenses.length} license groups.`
);

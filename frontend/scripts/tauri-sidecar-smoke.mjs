/**
 * Headless release gate for the claims only the packaged sidecar can settle.
 *
 * Everything here is a thing that is true of the shipped artifact or of
 * nothing: `mvn verify` and the GreenMail ITs run on the full system JDK and
 * the full compile classpath, and `tauri dev` runs the plain JIT jar, so the
 * configuration that reaches a user is the one no other check exercises. Each
 * assertion lands in this one script rather than a sibling, because booting the
 * sidecar is the expensive part and it is already paid for here.
 *
 * The first was CORS, which is where the file got its original name. The
 * packaged Windows WebView2 talks to the loopback backend with
 * `Origin: http://tauri.localhost`. `tauri dev` instead serves the frontend
 * from `http://localhost:<port>`, so the webview origin only ever appears in a
 * real bundle — both a `tauri dev` run and a backend-only probe (no Origin
 * header) miss a CORS allowlist regression, which is exactly why the original
 * 403 shipped. This smoke launches the EXACT packaged sidecar binary and
 * asserts:
 *   - the webview origin is accepted (2xx) and echoed back in
 *     Access-Control-Allow-Origin;
 *   - a foreign web origin is rejected (403), so the allowlist cannot silently
 *     widen to "*";
 *   - the boot endpoints the client actually calls (client-config, accounts)
 *     answer 2xx with JSON through the webview origin. These exercise the
 *     AOT-compiled controller + JPA + Jackson paths that only the packaged
 *     sidecar runs (dev uses the plain JIT jar) and that a readiness-only
 *     probe never touches;
 *   - an account can be created and mapped. This is the half the boot probes
 *     cannot reach: over the empty table of a fresh install they map no row, so
 *     everything AccountMapper pulls in stays unloaded. #393 shipped straight
 *     through that gap. See assertMappedAccount;
 *   - a message in the trash can be deleted. The record of that delete is the
 *     one write whose native query bound a null first, which the AOT-generated
 *     repository cannot do on SQLite. See assertPurgeInTrash.
 *
 * It deliberately does NOT launch the full Tauri app: the sidecar is what
 * enforces CORS, and a headless check is deterministic on a CI runner (no
 * WebView2 / desktop session needed). It needs no backend/.env either — the
 * packaged sidecar has its OAuth client ids baked in by
 * package-sidecar-windows.ps1 and self-bootstraps its crypto key from the
 * (isolated, temporary) data dir.
 *
 * Usage: node scripts/tauri-sidecar-smoke.mjs [--exe=<path>] [--timeout-ms=<n>]
 */

import { spawn } from 'node:child_process';
import { mkdtemp, readFile, rm, stat } from 'node:fs/promises';
import http from 'node:http';
import os from 'node:os';
import path from 'node:path';
import process from 'node:process';
import { DatabaseSync } from 'node:sqlite';
import { fileURLToPath } from 'node:url';
import { findLeaks } from './lib/log-scan.mjs';
import { terminateProcessTree, waitForExit } from './lib/process-tree.mjs';
import { wait } from './lib/run.mjs';
import { readZipEntries } from './lib/zip-entry.mjs';

const scriptDir = path.dirname(fileURLToPath(import.meta.url));

/*
 * Kept in sync with the CORS allowlist in backend
 * SecurityConfig#corsConfigurationSource. Windows WebView2 reports this origin;
 * macOS/Linux use tauri://localhost (V0.1.0 ships Windows-only).
 */
const WEBVIEW_ORIGIN = 'http://tauri.localhost';
const FOREIGN_ORIGIN = 'https://cors-probe.invalid';
const SIDECAR_NAME = 'voxrox-mail-backend-x86_64-pc-windows-msvc.exe';

const args = new Map(
	process.argv
		.slice(2)
		.filter((arg) => arg.startsWith('--') && arg.includes('='))
		.map((arg) => {
			const [key, ...rest] = arg.slice(2).split('=');
			return [key, rest.join('=')];
		})
);

const exePath = path.resolve(
	args.get('exe') ?? path.join(scriptDir, '..', 'src-tauri', 'binaries', SIDECAR_NAME)
);
const startupTimeoutMs = positiveInt(args.get('timeout-ms'), 60_000);

function positiveInt(raw, fallback) {
	const value = Number.parseInt(raw ?? '', 10);
	return Number.isFinite(value) && value > 0 ? value : fallback;
}

async function exists(filePath) {
	try {
		await stat(filePath);
		return true;
	} catch {
		return false;
	}
}

/**
 * Resolves with { status, headers, body } for ANY response — a 403 is an
 * expected outcome here, so a non-2xx is data, not an error.
 */
function send(url, { method = 'GET', origin, apiKey, timeoutMs, body, acceptLanguage }) {
	return new Promise((resolve, reject) => {
		const headers = {};
		if (apiKey) headers['X-API-KEY'] = apiKey;
		if (origin) headers.Origin = origin;
		if (acceptLanguage) headers['Accept-Language'] = acceptLanguage;
		const payload = body === undefined ? null : Buffer.from(JSON.stringify(body), 'utf8');
		if (payload) {
			headers['Content-Type'] = 'application/json';
			headers['Content-Length'] = String(payload.length);
		}
		const request = http.request(url, { method, headers, timeout: timeoutMs }, (response) => {
			const chunks = [];
			response.on('data', (chunk) => chunks.push(chunk));
			response.on('end', () => {
				const bytes = Buffer.concat(chunks);
				resolve({
					status: response.statusCode ?? 0,
					headers: response.headers,
					body: bytes.toString('utf8'),
					bytes
				});
			});
		});
		request.on('timeout', () =>
			request.destroy(new Error(`${method} ${url} timed out after ${timeoutMs} ms`))
		);
		request.on('error', reject);
		if (payload) request.write(payload);
		request.end();
	});
}

const probe = (url, options) => send(url, { ...options, method: 'GET' });

async function waitForSession(sessionPath, child) {
	const deadline = Date.now() + startupTimeoutMs;
	while (Date.now() < deadline) {
		if (child.exitCode !== null) {
			throw new Error(`Sidecar exited before writing session.json (code ${child.exitCode}).`);
		}
		if (await exists(sessionPath)) {
			return JSON.parse(await readFile(sessionPath, 'utf8'));
		}
		await wait(150);
	}
	throw new Error(`Timed out after ${startupTimeoutMs} ms waiting for ${sessionPath}.`);
}

async function assertCorsContract(session) {
	const url = `${session.baseUrl}/v1/system/readiness`;

	const allowed = await probe(url, {
		origin: WEBVIEW_ORIGIN,
		apiKey: session.apiKey,
		timeoutMs: 3_000
	});
	if (allowed.status < 200 || allowed.status >= 300) {
		throw new Error(
			`Webview origin ${WEBVIEW_ORIGIN} got HTTP ${allowed.status} (expected 2xx). ` +
				`The installed app would fail to reach the backend — CORS allowlist regression.`
		);
	}
	const allowOrigin = allowed.headers['access-control-allow-origin'];
	if (allowOrigin !== WEBVIEW_ORIGIN) {
		throw new Error(
			`Expected Access-Control-Allow-Origin=${WEBVIEW_ORIGIN}, got ${allowOrigin ?? '<none>'}.`
		);
	}

	const foreign = await probe(url, {
		origin: FOREIGN_ORIGIN,
		apiKey: session.apiKey,
		timeoutMs: 3_000
	});
	if (foreign.status !== 403) {
		throw new Error(
			`Foreign origin ${FOREIGN_ORIGIN} got HTTP ${foreign.status} (expected 403). ` +
				`The CORS allowlist is too broad.`
		);
	}

	return {
		webviewStatus: allowed.status,
		allowOriginHeader: allowOrigin,
		foreignStatus: foreign.status
	};
}

/*
 * Endpoints the desktop client fetches during boot (see frontend bootstrap.ts:
 * loadClientConfig + loadAccounts). Probing them through the real webview
 * origin proves the packaged sidecar can actually serve data — not
 * just answer the static readiness probe.
 *
 * On the fresh isolated DB these are the first-run shape: client-config is
 * static and accounts is an empty list. That empty list used to be written here
 * as the reason the probe is safe. It is also the reason it was weak — see
 * assertMappedAccount, which runs after these and supplies the row they cannot.
 */
const BOOT_ENDPOINTS = ['/v1/client-config', '/v1/accounts'];

async function assertBootEndpoints(session) {
	const results = [];
	for (const endpoint of BOOT_ENDPOINTS) {
		const url = `${session.baseUrl}${endpoint}`;
		const response = await probe(url, {
			origin: WEBVIEW_ORIGIN,
			apiKey: session.apiKey,
			timeoutMs: 5_000
		});
		if (response.status < 200 || response.status >= 300) {
			throw new Error(
				`${endpoint} returned HTTP ${response.status} (expected 2xx) through the packaged sidecar.`
			);
		}
		try {
			JSON.parse(response.body);
		} catch {
			throw new Error(
				`${endpoint} returned a non-JSON body through the packaged sidecar ` +
					`(AOT serialization / controller regression?).`
			);
		}
		results.push(`${endpoint} → ${response.status}`);
	}
	return results;
}

/*
 * The one shape a fresh install does not have: an account to map.
 *
 * AccountMapper.toResponse calls AccountLastErrorJson.read unconditionally, and
 * that class holds a static ObjectMapper and TypeReference — so mapping a
 * single account is what class-initialises it, whether or not last_error is
 * set. Over an empty table listAllAccounts maps nothing, the class is never
 * loaded, and a dependency missing behind it has nowhere to show.
 *
 * That is not hypothetical. It is how #393 shipped: the packaging check did
 * probe /v1/accounts and did get 200 — over an empty list — while the packaged
 * sidecar died with NoClassDefFoundError on the first account a real user had.
 * ArchitectureTest.productionCodeDoesNotUseJackson2 now guards that particular
 * import; this guards the general case, which is any dependency the fat jar
 * excludes and production code still reaches.
 *
 * Offline by construction: createAccount saves, encrypts the credentials and
 * maps — it opens no connection (that is /test-connection), nothing here
 * triggers a sync, and the hosts are .invalid, which RFC 2606 reserves as
 * guaranteed not to resolve. The row dies with the temporary data dir.
 */
const SMOKE_ACCOUNT = {
	accountName: 'Packaging smoke',
	email: 'smoke@voxrox.invalid',
	username: 'smoke@voxrox.invalid',
	password: 'not-a-real-password',
	imap: { host: 'imap.voxrox.invalid', port: 993, useSsl: true },
	smtp: { host: 'smtp.voxrox.invalid', port: 465, useSsl: true }
};

async function assertMappedAccount(session) {
	const created = await send(`${session.baseUrl}/v1/accounts`, {
		method: 'POST',
		origin: WEBVIEW_ORIGIN,
		apiKey: session.apiKey,
		timeoutMs: 10_000,
		body: SMOKE_ACCOUNT
	});
	if (created.status !== 201) {
		throw new Error(
			`POST /v1/accounts returned HTTP ${created.status} (expected 201) through the packaged ` +
				`sidecar. Body: ${created.body.slice(0, 400)}`
		);
	}

	let account;
	try {
		account = JSON.parse(created.body);
	} catch {
		throw new Error(
			`POST /v1/accounts returned a non-JSON body through the packaged sidecar ` +
				`(AccountMapper / AOT serialization regression?): ${created.body.slice(0, 400)}`
		);
	}
	if (account.email !== SMOKE_ACCOUNT.email) {
		throw new Error(
			`POST /v1/accounts mapped the wrong account: expected email ${SMOKE_ACCOUNT.email}, ` +
				`got ${account.email ?? '<none>'}.`
		);
	}

	// Again through the list path, which is the one a user's first sync hits and
	// the one that mapped nothing while the table was empty.
	const listed = await probe(`${session.baseUrl}/v1/accounts`, {
		origin: WEBVIEW_ORIGIN,
		apiKey: session.apiKey,
		timeoutMs: 5_000
	});
	if (listed.status < 200 || listed.status >= 300) {
		throw new Error(
			`GET /v1/accounts returned HTTP ${listed.status} (expected 2xx) once an account existed.`
		);
	}
	const accounts = JSON.parse(listed.body);
	if (!Array.isArray(accounts) || accounts.length !== 1) {
		throw new Error(
			`GET /v1/accounts returned ${JSON.stringify(accounts).slice(0, 200)}; expected exactly ` +
				`the one account this smoke created.`
		);
	}

	return {
		accountId: account.id,
		summary: `POST → 201, GET → ${listed.status} over ${accounts.length} account`
	};
}

/*
 * jdk.localedata, asserted against the running image rather than trusted.
 *
 * The jlink module list in backend/scripts/package-sidecar-windows.ps1 carries
 * four modules no static analysis can see, and the packaging step that
 * recomputes that list with jdeps cannot see them either. The module itself
 * cannot vanish unnoticed while `--include-locales` stays — jlink refuses to
 * run without it ("jdk.localedata module was not specified with --add-modules
 * option"). What is unguarded is the flag's *value*: `--include-locales=en`
 * builds a perfectly good image that carries no Czech locale data at all, and a
 * future trim that drops both the flag and the module leaves nothing behind
 * either.
 *
 * It is also the one whose absence produces no exception and no log line. Every
 * locale past the root one falls back to it, so MessageFormat runs the Long
 * argument of a Czech message through the root NumberFormat and a screen reader
 * reads an English "999,999" in the middle of a Czech sentence.
 *
 * The smallest request that reaches that path: a page of contacts larger than
 * the API allows, with Accept-Language: cs. It needs no account, and the size
 * check runs before any query. ContactController refuses it with
 * validation.pageSizeTooLarge, and GlobalExceptionHandler resolves that for the
 * request locale and formats the requested size into it; cs groups with a
 * no-break space (U+00A0 in current CLDR, U+202F in older data — both pass),
 * and the comma is exactly what the missing module produces.
 *
 * Until #1028 the probe asked for an account id that does not exist, and the
 * 404 message quoted the id. #1028 took ids out of the not-found messages, and
 * the smoke went on to blame jdk.localedata for a sentence with no number in
 * it. So a detail that does not carry the number at all is reported as a probe
 * that lost its number, not as missing locale data.
 */
const LOCALE_PROBE_PAGE_SIZE = 999999;

async function assertCzechNumberFormatting(session) {
	const request = `GET /v1/contacts?size=${LOCALE_PROBE_PAGE_SIZE}`;
	const response = await probe(`${session.baseUrl}/v1/contacts?size=${LOCALE_PROBE_PAGE_SIZE}`, {
		origin: WEBVIEW_ORIGIN,
		apiKey: session.apiKey,
		acceptLanguage: 'cs',
		timeoutMs: 5_000
	});
	if (response.status !== 400) {
		throw new Error(
			`${request} returned HTTP ${response.status} (expected 400: the size is above ` +
				`mail.client.sync.api-max-page-size). Body: ${response.body.slice(0, 400)}`
		);
	}

	let detail;
	try {
		detail = JSON.parse(response.body).detail;
	} catch {
		throw new Error(
			`${request} returned a non-JSON body through the packaged sidecar: ` +
				`${response.body.slice(0, 400)}`
		);
	}
	if (typeof detail !== 'string') {
		throw new Error(
			`The 400 ProblemDetail carried no string detail to check the locale data against: ` +
				`${response.body.slice(0, 400)}`
		);
	}
	if (!/999\D?999/.test(detail)) {
		throw new Error(
			`The Czech message for ${request} does not carry the requested size at all: ` +
				`${JSON.stringify(detail)}. This says nothing about the locale data; the probe needs a ` +
				`message that formats a number, so point it at another one.`
		);
	}
	// Escaped rather than literal: both separators are invisible in a diff.
	if (!/999[\u00a0\u202f]999/.test(detail)) {
		throw new Error(
			`The Czech message for ${request} grouped ${LOCALE_PROBE_PAGE_SIZE} as ` +
				`${JSON.stringify(detail)} — expected a no-break space. The packaged runtime is missing ` +
				`jdk.localedata, or --include-locales dropped cs: every Czech message with a number in ` +
				`it now reads with an English separator, silently. See the module list in ` +
				`backend/scripts/package-sidecar-windows.ps1.`
		);
	}

	return `400 detail groups ${LOCALE_PROBE_PAGE_SIZE} the Czech way`;
}

/*
 * RELEASE_CHECKLIST §7 on the shipped artifact. The account above exists by now,
 * so the dump has an address and a password it could leak, and the session's
 * API key. Every entry is scanned, its copy of the logs included, not a list of
 * known ones, so a file added to the dump later is covered the day it appears.
 * DiagnosticDumpPrivacyIT checks the same claim on synced mail under mvn
 * verify; this checks the build a user runs.
 */
async function assertDumpHoldsNoSecret(session) {
	const response = await probe(`${session.baseUrl}/internal/diagnostic-dump`, {
		origin: WEBVIEW_ORIGIN,
		apiKey: session.apiKey,
		timeoutMs: 10_000
	});
	if (response.status !== 200) {
		throw new Error(
			`GET /internal/diagnostic-dump returned HTTP ${response.status} (expected 200) through the ` +
				`packaged sidecar.`
		);
	}
	const entries = readZipEntries(response.bytes);
	// The home directory is not looked for: the dump's copy of the logs carries
	// the paths the log on disk does, and so may the bundle a user sends.
	const secrets = [session.apiKey, SMOKE_ACCOUNT.email, SMOKE_ACCOUNT.password];
	const leaks = entries.flatMap(({ name, data }) =>
		findLeaks(data.toString('utf8'), name, { secrets })
	);
	if (leaks.length > 0) {
		throw new Error(
			`The diagnostic dump carries what it must not: ` +
				leaks.map((leak) => `${leak.file}:${leak.line} ${leak.kind} ${leak.hint}`).join('; ')
		);
	}
	return `${entries.length} entries, no credential, key or full address`;
}

/*
 * A delete inside the trash, through the AOT-generated repository the packaged
 * sidecar runs (spring.aot.enabled). That repository binds the parameters of a
 * native query without their types, and Hibernate then asks sqlite-jdbc for the
 * type of a null, which the driver cannot answer while no parameter of the
 * statement is bound yet. The record of a delete inside the trash (#1063) has no
 * target, and the target was the first parameter of its statement, so every such
 * delete failed with a 500 here while every suite passed: the repository Spring
 * Data builds at run time, which mvn verify and tauri dev use, binds the null
 * with its type. The fix writes NULL into the statement instead
 * (PendingServerMoveRepository.recordPurge).
 *
 * Nothing the API offers puts a message in a folder without a mail server, so the
 * smoke writes the two rows a sync would have left: the account's trash folder
 * with its role, and one message in it. Straight into the sidecar's database
 * (spring.datasource.url in backend/src/main/resources/application.properties),
 * which WAL lets a second connection write while the sidecar runs. Only the
 * columns without a default are written, and the folder's role, so a later
 * migration that adds a column with a default leaves this alone.
 *
 * Not offline like the rest: the delete dispatches the expunge to the server
 * after it responds, and that fails at resolving imap.voxrox.invalid. A failed
 * expunge keeps the record for the next sync, so the record is still there to be
 * read. It runs last for the same reason, after the dump, whose logs would
 * otherwise depend on how far that failure had got.
 */
const SMOKE_TRASH = 'Trash';
const SMOKE_PURGED_STABLE_ID = 'smoke-purge-in-trash';
const SMOKE_PURGED_UID = 1;

function openDatabase(dataDir) {
	const db = new DatabaseSync(path.join(dataDir, 'db', 'mail.db'));
	db.exec('PRAGMA busy_timeout = 5000');
	return db;
}

async function assertPurgeInTrash(session, dataDir, accountId) {
	const seed = openDatabase(dataDir);
	try {
		seed
			.prepare(
				"INSERT INTO folder_sync_state (account_id, folder_name, role) VALUES (?, ?, 'TRASH')"
			)
			.run(accountId, SMOKE_TRASH);
		seed
			.prepare(
				'INSERT INTO messages (stable_id, account_id, folder_name, uid, uid_validity, received_at) ' +
					'VALUES (?, ?, ?, ?, 1, ?)'
			)
			.run(SMOKE_PURGED_STABLE_ID, accountId, SMOKE_TRASH, SMOKE_PURGED_UID, Date.now());
	} finally {
		seed.close();
	}

	const request = `DELETE /v1/messages/${SMOKE_PURGED_STABLE_ID}`;
	const response = await send(`${session.baseUrl}/v1/messages/${SMOKE_PURGED_STABLE_ID}`, {
		method: 'DELETE',
		origin: WEBVIEW_ORIGIN,
		apiKey: session.apiKey,
		timeoutMs: 10_000
	});
	if (response.status !== 204) {
		throw new Error(
			`${request}, a message in the trash, returned HTTP ${response.status} (expected 204) through the ` +
				`packaged sidecar. The record of this delete has failed here, and only here, by binding a ` +
				`null as the first parameter of a native query; see PendingServerMoveRepository. Body: ` +
				`${response.body.slice(0, 400)}`
		);
	}

	const check = openDatabase(dataDir);
	try {
		const left = check
			.prepare('SELECT COUNT(*) AS n FROM messages WHERE stable_id = ?')
			.get(SMOKE_PURGED_STABLE_ID).n;
		if (left !== 0) {
			throw new Error(`${request} answered 204 and left the message row in place.`);
		}
		const records = check
			.prepare(
				'SELECT folder_name, uid, target_folder FROM pending_server_moves WHERE account_id = ?'
			)
			.all(accountId);
		const recorded =
			records.length === 1 &&
			records[0].folder_name === SMOKE_TRASH &&
			Number(records[0].uid) === SMOKE_PURGED_UID &&
			records[0].target_folder === null;
		if (!recorded) {
			throw new Error(
				`${request} answered 204, but the record of the delete is not the one expected ` +
					`(one row for ${SMOKE_TRASH} UID ${SMOKE_PURGED_UID} with no target): ` +
					`${JSON.stringify(records)}`
			);
		}
	} finally {
		check.close();
	}

	return `${request} → 204, the row gone and the expunge recorded with no target`;
}

async function removeWithRetry(dir) {
	// The sidecar JVM briefly keeps the SQLite db handles after the process tree
	// is torn down; one retry clears the transient lock. The dir lives under the
	// OS temp root, so a leftover is harmless even if both attempts fail.
	for (let attempt = 0; attempt < 2; attempt++) {
		try {
			await rm(dir, { recursive: true, force: true });
			return;
		} catch {
			await wait(800);
		}
	}
	await rm(dir, { recursive: true, force: true }).catch(() => {});
}

if (!(await exists(exePath))) {
	throw new Error(
		`Sidecar executable not found: ${exePath}. Package it (backend/scripts/package-sidecar-windows.ps1) ` +
			`and sync it (npm run sidecar:sync:windows) first.`
	);
}

const dataDir = await mkdtemp(path.join(os.tmpdir(), 'voxrox-sidecar-smoke-'));
const sessionPath = path.join(dataDir, 'session.json');

console.log(`Packaged sidecar smoke: launching ${exePath}`);
console.log(`Isolated data dir: ${dataDir}`);

const child = spawn(exePath, [], {
	cwd: path.dirname(exePath),
	env: { ...process.env, APP_DATA_DIR: dataDir },
	windowsHide: true
});

let stderr = '';
child.stderr?.setEncoding('utf8');
child.stderr?.on('data', (chunk) => {
	stderr += chunk;
});

try {
	const session = await waitForSession(sessionPath, child);
	const result = await assertCorsContract(session);
	const endpoints = await assertBootEndpoints(session);
	const mapped = await assertMappedAccount(session);
	const localeData = await assertCzechNumberFormatting(session);
	const dump = await assertDumpHoldsNoSecret(session);
	const purge = await assertPurgeInTrash(session, dataDir, mapped.accountId);
	console.log(
		`OK — webview origin ${WEBVIEW_ORIGIN} → ${result.webviewStatus} ` +
			`(Access-Control-Allow-Origin ${result.allowOriginHeader}); foreign origin → ${result.foreignStatus}.`
	);
	console.log(`OK - boot endpoints through ${WEBVIEW_ORIGIN}: ${endpoints.join(', ')}.`);
	console.log(`OK - account mapped through the packaged sidecar: ${mapped.summary}.`);
	console.log(`OK - jdk.localedata live in the packaged runtime: ${localeData}.`);
	console.log(`OK - diagnostic dump: ${dump}.`);
	console.log(`OK - delete inside the trash: ${purge}.`);
} catch (error) {
	if (stderr.trim()) {
		console.error('--- sidecar stderr (tail) ---');
		console.error(stderr.split(/\r?\n/).slice(-20).join('\n'));
	}
	throw error;
} finally {
	await terminateProcessTree(child).catch(() => {});
	await waitForExit(child).catch(() => null);
	await removeWithRetry(dataDir);
}

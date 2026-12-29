# VoxRox Mail Backend — operations runbook

Internal maintenance guide for the single-user desktop backend. The goal is to tell quickly whether a problem sits in the sidecar startup, the database, the IMAP/SMTP/OAuth layer, or the client.

## Base paths

The default standalone data directory of the backend:

```text
${user.home}/.voxrox/mail
```

The desktop/Tauri release on Windows uses an explicit data directory:

```text
%LOCALAPPDATA%\VoxRox\Mail
```

Contents:

```text
crypto.bin                         local master key + salt (Windows: DPAPI-protected, VOXSEC1 format), created on the first start
session.json                       current port, baseUrl, X-API-KEY and API version
.ready                             ready signal for the Tauri client
db/mail.db                 SQLite DB
db/mail.db-wal             SQLite WAL, if the DB is active
db/mail.db-shm             SQLite shared memory file
logs/mail.log              main application log
logs/audit.log                     security/audit log
tmp/                               an attachment while it is being downloaded
```

`app.data-dir` can be overridden with a JVM argument:

```powershell
java -jar (Get-Item target\mail-backend-*.jar) --app.data-dir=C:\temp\mail-smoke
```

## Start and sidecar

By default the backend listens on loopback only:

```text
server.address=127.0.0.1
server.port=0
```

`server.port=0` means a random free port chosen by Spring. The actual port is
written to `session.json` after startup as `port` and `baseUrl`; the client must
never guess a fixed port number.

For diagnostics, or for compatibility with a provider that requires an exact
OAuth redirect URI, the port can be overridden temporarily:

```powershell
java -jar (Get-Item target\mail-backend-*.jar) --server.port=60100
```

When an explicitly chosen port is already taken, the backend exits before the
Spring start with exit code `78` and a readable message.

The Tauri client is expected to wait for `${app.data-dir}/.ready`, then read `${app.data-dir}/session.json` and use `baseUrl` + `apiKey`. If `.ready` does not appear, look for the error in `logs/mail.log`.

## Health check

Endpoint:

```text
GET /api/internal/health
```

It is protected by the internal API key from `session.json`. Mind how the URL is
assembled: `baseUrl` already contains `/api`
(`http://127.0.0.1:<port>/api`, see
[HandshakeService.java](src/main/java/org/voxrox/mailbackend/core/init/HandshakeService.java)),
so `/internal/...` is appended to it, not `/api/internal/...` — otherwise you get
`/api/api/...` and the answer is a 404 that looks like a dead backend:

```powershell
$session = Get-Content "$env:LOCALAPPDATA\VoxRox\Mail\session.json" | ConvertFrom-Json
Invoke-RestMethod "$($session.baseUrl)/internal/health" -Headers @{ "X-API-KEY" = $session.apiKey }
```

Health carries the DB state, disk space and the `sync` component. `requiresReauth` accounts do not pull health `DOWN`; they mean a user action is needed (sign in to the OAuth account again).

## Diagnostic dump

Internal support snapshot:

```text
GET /api/internal/diagnostic-dump
```

The endpoint is protected by the same `X-API-KEY` as the health check and returns a ZIP attachment. The user gets the same ZIP from **Stáhnout diagnostiku** in Settings → About and on the boot screens. It holds:

- `manifest.json` — what the bundle carries and what it left out: each part's outcome, every log file with its size and whether it went in whole, was cut at the budget or was left out, and how many addresses, tokens and API keys the safety net replaced. Read it first.
- `summary.json` — versions (app, API, DB schema), counts, the IMAP pool and the number of cached OAuth tokens.
- `accounts.json` — per account a masked email, the provider, the authentication type, the IMAP/SMTP host/port/SSL configuration, the reauth state and the last error as its code and arguments (`cause` is a `MailFailureCause` name).
- `folder-sync-states.json`, `message-counts.json` — per folder, under its own name, next to its role.
- `runtime.json` — data paths with the home directory as `~`, Java and OS versions, heap, the size of `mail.db` and its WAL, free disk space.
- `client-boot.json`, `startup-timings.json` — the last client boot (with the frontend's version) and the backend's startup phases.
- `threads.txt` — every thread, virtual ones included, as `jcmd Thread.dump_to_file` would write them. The one to read when something hangs.
- `logs/` — the logs folder as it is on disk: `mail.log`, `mail-frontend.log` and `audit.log`, then the rotated files from the newest, uncompressed and under their own names, up to 24 MB of text. Folder names, account names and paths stay as the log wrote them. Only what no log may hold is replaced, as a safety net for text the app did not write itself (an SMTP server's `550 <address> unknown`): an unmasked address is masked the way `LogMasker` masks one, a token shape becomes `[token]` and the session API key `[api-key]`. Unpacked, the folder scans as it is: `npm run release:scan-logs -- --logs <unpacked>/logs`.

The dump carries no passwords, OAuth tokens, internal API key, message content or message subjects, and no full address. A dump that cannot read the database (pool exhausted, database locked) still comes back with the runtime, the thread dump and the logs, without accounts and folders, and `manifest.json` names the failure.

Frontend errors reach the bundle through the log: the client posts every uncaught error to `POST /api/internal/client-errors`, which writes one `[CLIENT]` WARN line into `mail.log` — at most twenty a minute, then one line counting what was dropped.

Windows PowerShell:

```powershell
$session = Get-Content "$env:LOCALAPPDATA\VoxRox\Mail\session.json" | ConvertFrom-Json
Invoke-WebRequest "$($session.baseUrl)/internal/diagnostic-dump" -Headers @{ "X-API-KEY" = $session.apiKey } -OutFile "$env:TEMP\mail-diagnostic.zip"
```

## Maintenance endpoints

Two repairs the application does not offer in its UI. Both take one account, run on the calling request rather than in the background, and answer `200` with a count once they are done; on a large mailbox that is minutes, not seconds. Both are hidden from the OpenAPI document and protected by the same `X-API-KEY` as the health check. Neither talks to the mail server: they work on what is already in `mail.db`.

```text
POST /api/internal/threading/recompute?accountId=<id>
POST /api/internal/correspondent/rebuild?accountId=<id>
```

**`threading/recompute`** assigns a conversation to every message of the account that has none, and fills in the reference index and the normalized subjects that threading reads. The same pass runs by itself at every start, so on a healthy database the call finds nothing to do and answers `0`. It is for a database whose threading columns were cleared by hand, or one filled by something other than the sync. It skips nothing a start would not skip, with one exception: a start leaves out an account that needs sign-in or is inactive, the call does not. The count is the number of messages newly assigned.

**`correspondent/rebuild`** drops the account's harvested addresses, the ones the recipient field suggests, and harvests them again from the stored mail. The pass at start cannot do this: it runs only for an account whose cache is empty, so a harvest that was interrupted half way, or an account that needed sign-in when the pass ran, keeps a partial cache for good. The rebuild is the way out of both. It also brings back every address the user removed from the suggestions, because a removal is not recorded anywhere but in the cache itself. The count is the number of messages read. The log gains two `[API]` lines around the run, and `audit.log` a `correspondent_rebuild` record with the number of addresses dropped.

Windows PowerShell, with the application running:

```powershell
$session = Get-Content "$env:LOCALAPPDATA\VoxRox\Mail\session.json" | ConvertFrom-Json
$headers = @{ "X-API-KEY" = $session.apiKey }
# The ids to pass as accountId
Invoke-RestMethod "$($session.baseUrl)/v1/accounts" -Headers $headers | Select-Object id, email
Invoke-RestMethod "$($session.baseUrl)/internal/correspondent/rebuild?accountId=1" -Method Post -Headers $headers
```

## Logs

Main log:

```text
${app.data-dir}/logs/mail.log
```

Audit log:

```text
${app.data-dir}/logs/audit.log
```

The main log rotates daily and at `10MB`, keeps 7 days and caps at `100MB`. The audit log has a longer retention: 365 days, `10MB` per file, `500MB` cap. Both compress what they rotate out (`mail.log.2026-09-15.0.gz`, `audit.2026-09-15.0.log.gz`), so a text search over the folder sees only the live files.

Quick search for the latest errors in the live files, in Windows PowerShell:

```powershell
Select-String "$env:LOCALAPPDATA\VoxRox\Mail\logs\mail.log" -Pattern "ERROR|WARN|CRITICAL" | Select-Object -Last 80
Select-String "$env:LOCALAPPDATA\VoxRox\Mail\logs\audit.log" -Pattern "FAILURE|CRITICAL" | Select-Object -Last 80
```

The full scan, rotated files included, runs from a repository checkout against the logs folder (a copy of a user's folder works too): `npm run release:scan-logs -- --logs <folder>` from `frontend/`. It groups every ERROR and WARN, sorts the transient IMAP hiccup into its three states, lists CRITICAL audit records, and fails on anything a log must not hold — see RELEASE_CHECKLIST §7.

## Database and backups

SQLite runs with WAL:

```text
journal_mode=WAL
synchronous=NORMAL
foreign_keys=ON
busy_timeout=5000
cache_size=-20000
```

On startup, before Flyway reads or migrates anything, the backend runs `PRAGMA quick_check`. A damaged file (a result other than `ok`, or a file SQLite refuses as not a database) fails the start with exit code 65 and writes `db_corruption_detected` into the audit log; a damaged database is therefore never snapshotted or migrated. A database that cannot be opened at all (a full disk, missing permissions, a file another process holds) fails with exit code 74. A file that is a sound database but holds tables and no Flyway history table was not created by this application: it also fails with exit code 65, with `db_without_migration_history` in the audit log, before any snapshot of it is taken, and the way out is the same. See "Damaged database" below and the exit code table in "Sidecar startup failures".

A safe backup:

1. Quit the Tauri client and verify that no Java sidecar is running.
2. Copy the whole `${app.data-dir}` directory, not just the `.db` file.
3. To restore, put the whole directory back including `crypto.bin`; without it the credentials cannot be decrypted.

Note (Windows): `crypto.bin` is protected through DPAPI in **USER scope** — only
the same Windows user on the same machine can decrypt it. A backup restored
under a different user account or on a different computer therefore does not
start as it is: the backend exits with code 77, the application says it cannot
read the key to the saved passwords and what to do, `mail.log` holds
`DPAPI unprotect failed` and `audit.log` `crypto_key_unreadable`. To use it
there:

1. Quit the application and rename `crypto.bin` in the restored directory to
   `crypto-old.bin`, or delete it. The next start creates a new one.
2. Sign in to every account again, see "Credentials that can no longer be read"
   below.

Mail, contacts and the rest of the data in `mail.db` stay readable — the DB
itself is not encrypted.

The same code 77 on a computer where the data always was may be a refusal of
Windows that passes: the backend cannot tell the two apart. Restart the computer
and start the application again before the steps above. A `crypto.bin` renamed
rather than deleted can be put back: quit the application, give the file its name
back and start. A password entered in the meantime then has to be entered again.

DB consistency after a suspicious crash:

```sql
PRAGMA quick_check;
SELECT version, success FROM flyway_schema_history ORDER BY installed_rank;
```

`quick_check` must return `ok`; every migration must have `success = 1`.

### Damaged database

The start fails with exit code 65, the application says the mail database is damaged, and `audit.log` holds `db_corruption_detected`. Restarting does not help, so the client does not spend its restart budget on it. Two ways out, in this order.

**Restore the newest pre-migration backup.** A start that has a migration to apply takes one first (`db/mail.db.backup-pre-v<version>`), so the newest holds the state from just before the last schema change, and whatever changed after it is not in it. The first start of a fresh installation takes none: its database is empty, and a snapshot of it would restore nothing, so an installation that has never had an update to apply has no backup. The procedure is covered step by step by `DatabaseRecoveryTest` (`backend/src/test/java/org/voxrox/mailbackend/core/config/DatabaseRecoveryTest.java`):

```powershell
# 1. Quit the application; Task Manager must show no voxrox-mail-backend process
$db = "$env:LOCALAPPDATA\VoxRox\Mail\db"
# 2. Find the newest backup
$backup = Get-ChildItem "$db\mail.db.backup-pre-v*" | Sort-Object LastWriteTime -Descending | Select-Object -First 1
# 3. Move the damaged database aside and remove its WAL and SHM (an old WAL would
#    be applied to the restored file and could damage it)
Move-Item "$db\mail.db" "$db\mail.db.broken"
Remove-Item "$db\mail.db-wal", "$db\mail.db-shm" -ErrorAction SilentlyContinue
# 4. Put the backup in place
Copy-Item $backup.FullName "$db\mail.db"
# 5. Start the application; the version that took the backup migrates it again
```

If the restored database is damaged again by that same start, the update itself is the cause: wait for a fixed version rather than retrying, because the downgrade installer is blocked.

**Start with an empty database** when there is no usable backup: step 3 without step 4. The application starts as a fresh installation. Mail comes back from the servers once the accounts are added again; what lived only in the database (the accounts, contacts and labels, and drafts never saved to the server) is gone. Keep `mail.db.broken`: `sqlite3 mail.db.broken ".recover"` can often salvage part of it for support.

Report the case with the `db_corruption_detected` line from `audit.log`.

## JVM tuning and Spring AOT

The sidecar JVM (jpackage app-image, Java 25) runs with tuning aimed at the
single-user desktop scenario — unlike the server-oriented JVM defaults, which
are optimised for throughput over a long lifetime, the sidecar needs a **fast
start** and a **small heap**. The current arguments from
`backend/scripts/package-sidecar-windows.ps1`:

```text
--enable-native-access=ALL-UNNAMED  Java 25 native access (JNI) without a warning.
-Dfile.encoding=UTF-8               Consistent encoding across platforms.
-Dspring.aot.enabled=true           Activates the Spring AOT artifacts from the jar (see below).
-XX:TieredStopAtLevel=1             C1 JIT only (~10-15 % faster cold start).
-Xms64m / -Xmx384m                  Single-user sidecar; the default Xmx (1/4 RAM)
                                    is an order of magnitude more than needed.
-XX:+UseSerialGC                    1 GC thread = minimal startup overhead
                                    and a small footprint for a small heap.
-XX:+ExitOnOutOfMemoryError         Exit(3) on the first OutOfMemoryError. The
                                    default keeps the JVM alive with a thread
                                    killed mid-operation; the client's sidecar
                                    supervisor restarts an exited process.
```

A packaging step verifies that all of the above reached the published
`app/<launcher>.cfg` — an option jpackage fails to write is otherwise
invisible, since the sidecar starts and serves mail without it. Exit 3 is the
JVM's, not one of the backend's own sysexits.h codes, and the client names it
as an out-of-memory stop (`frontend/src/lib/backend/sidecar.ts`).

**Spring AOT** is enabled through the Maven profile `aot` (`mvn -Paot package`).
The profile adds the `spring-boot-maven-plugin` goal `process-aot`, which
generates `__BeanDefinitions.java` classes into `target/spring-aot/main/sources`
and packs them into the fat jar. At runtime with `-Dspring.aot.enabled=true`
Spring uses those context classes instead of the reflective bean factory, which
cuts 20-40 % off the cold start (measured empirically for this project; see
`PERFORMANCE_BASELINE.md`).

AOT is the `aot` profile, **NOT** the default — `mvn test` and
`mvn spring-boot:run` do not run it, so the dev/test build is not slowed down by
`process-aot` starting an AppContext internally during the build.

**Springdoc** (the Swagger UI starter) is excluded from the fat jar through
`spring-boot-maven-plugin` `<excludeGroupIds>` on both the `repackage` and
`process-aot` executions (CAREFUL: `<excludes>` requires both groupId and
artifactId — an entry with groupId alone silently matches nothing; the exclusion
on `process-aot` is necessary, otherwise AOT generates springdoc
`__BeanDefinitions` referring to classes missing from the jar). It shrinks the
fat jar by ~3 MB and shortens the classpath scan by ~200-500 ms.
For a fat jar WITH Swagger docs (a debug build):

```powershell
mvn -Popenapi -Dspringdoc.api-docs.enabled=true `
    -Dspringdoc.swagger-ui.enabled=true package
```

A standalone `mvn spring-boot:run` keeps springdoc on the classpath, but serves
`/v3/api-docs` and Swagger UI only when started with `MAIL_OPENAPI_ENABLED=true`
and `MAIL_SWAGGER_UI_ENABLED=true`; both default to `false` in
`application.properties`.

### JEP 483 AOT class cache (not shipped)

Java 25+ supports "ahead-of-time class loading & linking": a training run
writes a binary cache of class loading and linking metadata, which a later
start maps instead of rebuilding it from the jars. Release builds shipped such
a cache, trained on the build machine, from 0.1.0 to the first `0.2.0-beta.1`
candidate. **Since 2026-11-01 they do not, and the cache does not come back**
([DECISIONS.md](../docs/DECISIONS.md), "The backend ships without a JEP 483
AOT class cache", which says what reopens it).

On JDK 25 a class the JVM loads from the cache takes its `CodeSource` from the
path the cache was trained at. On any other machine that path does not exist
and the location is `null`; Spring Boot's `JarLauncher` reads it first thing,
so the backend stopped before it started ("`Cannot invoke
"java.net.URL.toURI()" because the return value of
"java.security.CodeSource.getLocation()" is null`"). The JDK fixed this in 28
(JDK-8376576) with no JDK 25 update. 0.1.0 never hit it only because its cache
never mapped on an installation (#756). The packaging check that started the
image on its cache passed, because it ran on the build machine, where the
training directory exists; Release Candidate Smoke caught it on the installed
candidate, and moving the image elsewhere while renaming the training
directory reproduces it.

What ships instead is the layout Spring Boot recommends for production: the
executable jar extracted (`java -Djarmode=tools -jar … extract`) into an
application jar, whose manifest names the main class and a `Class-Path` into
`lib\`, and the dependencies as plain jars in `lib\`. Measured on one machine,
three starts of each: the extracted layout without a cache reaches ready in
about 2.7 s, against 3.0 s for the executable jar with its cache and 4.3 s
without (PERFORMANCE_BASELINE.md, 2026-11-01).

Should that decision be reopened, bringing the cache back takes all of:

- a runtime with the JDK-8376576 fix;
- training on the extracted layout, not the executable jar: Spring Boot
  documents a cache used with the executable jar as having no effect, since
  every class past the launcher comes through a class loader of its own;
- the file times rounded to the installer's 2 seconds before training (NSIS
  rounds them down on install, and the JVM compares the jar's time in whole
  seconds; the rounding step went with the cache, see git history of
  `package-sidecar-windows.ps1` before 2026-11-01);
- a packaging check that starts the image with the training directory gone,
  and an installed-app smoke that checks the cache maps rather than only that
  the JVM did not warn.

> Historical note: an older version of the codebase had `@Lazy <Self> self`
> injection in `ContactService` and `MailContentService`, which failed under
> Spring AOT (even without `-XX:AOTCache`) with a `ClassCastException` in
> `CglibAopProxy.setCallbacks` — the proxy generated through
> `ContextAnnotationAutowireCandidateResolver.buildLazyResolutionProxy` received
> `SerializableNoOp` instead of `Dispatcher`. The bug was resolved by moving to
> `ObjectProvider<Self>` (Spring native lazy resolution, which does not go
> through CGLib). If you ever reach for `@Lazy <Self>` injection again, or an
> equivalent CGLib lazy proxy, test the startup from a `mvn -Paot package` jar,
> not only from `spring-boot:run`.

The training script stays, for measurement against a `mvn package` jar and the
system JDK (what `measure-cold-start-windows.ps1` does for itself; such a cache
does not fit the app image):

```powershell
.\scripts\generate-aot-cache-windows.ps1 `
    -JarPath (Get-Item target\mail-backend-*.jar) `
    -CachePath target\coldstart\mail.aot
```

The cache is bound to the exact jar hash + Java version — it must be regenerated
when the jar is rebuilt. The AOT record phase typically returns a non-zero exit
because of `Preload Warning: Verification failed` on Spring Security
configurations (SAML, OAuth2 server, LDAP) — those warnings are benign and the
script ignores them as long as the config file was produced.

### Measuring the cold start

```powershell
# After `.ready` is written, the backend logs a summary:
Get-Content "$env:LOCALAPPDATA\VoxRox\Mail\logs\mail.log" |
  Select-String "Startup timing|Started MailBackend|spring.application-ready" |
  Select-Object -First 30
```

For frontend boot timings: the dev console in `tauri:dev`, store `bootState.timings`.

## Update process

Updates arrive as a whole Tauri bundle (frontend + backend sidecar together). A version mismatch therefore cannot happen — what the release pipeline signed reaches the user atomically.

What happens when a new version starts:

1. The backend starts from the same `${app.data-dir}` as the previous version; the installer does not delete the data dir.
2. `PRAGMA quick_check` runs before anything reads or copies the database; a damaged one stops the start here (exit 65, "Damaged database").
3. Before `flyway.migrate()`, `DatabaseBackupService` writes a consistent snapshot of the DB through `VACUUM INTO` as `db/mail.db.backup-pre-v<currentAppVersion>` (idempotent — a no-op if one already exists for that version). `VACUUM INTO` makes a transactionally consistent, self-contained copy **including committed data still sitting in an uncheckpointed `-wal`** — a plain file copy of the main `.db` would silently drop the last transactions from the WAL after an unclean shutdown (crash / killed sidecar), and the restore point would be incomplete.
4. It prunes old backups outside the retention window (default: the 3 newest, see `mail.backup.retention-count`).
5. It applies the cumulative Flyway migrations. Before the first release there is
   a single `V1__init.sql` (older V2/V3 were repeatedly folded into it, see
   `backend/CHANGELOG.md`); from the v0.1.0 publish on it is frozen and every
   further schema change arrives as `V2+` (the rule is in `RELEASE_CHECKLIST.md`
   §8b).
6. `verifySqlitePragmas` logs the effective PRAGMAs once the application has started.
7. The `app_started` audit record captures `appVersion`, `dbSchemaVersion` and `previousAppVersion` (derived from the newest backup file another version took; this version's own backup from step 3 is skipped).

The diagnostic dump carries `dbSchemaVersion` in `summary.json`, and the `app_started` records with the checksum in its copy of `audit.log`.

Manual fallback if the Tauri updater fails (network timeout, signature mismatch, disk full): download the current `voxrox-mail-<version>-windows-x64-setup.exe` from GitHub Releases by hand and run it "over" the installation. Data files are preserved. Downgrading with the ordinary installer is forbidden because of the database migrations.

### Update troubleshooting

`The sidecar does not start after an update` with `db_corruption_detected` in the audit log (exit code 65) → follow "Damaged database" above.

`The sidecar does not start after an update` with the audit event `db_migration_altered_after_apply` (exit code 70) (detail `V<n> CHECKSUM_MISMATCH` / `DESCRIPTION_MISMATCH` / `TYPE_MISMATCH`) → **restoring from a backup will NOT help here and the procedure above does not apply to this case.** The database is fine; the faulty part is a build carrying a different version of an already-applied migration than the one recorded in `flyway_schema_history`. It can only arise by editing an existing migration after the release instead of adding a new one. `npm run check:migrations` stands against that for every migration a `v*` tag carries, and `FlywayBaselineChecksumTest` for V1 besides (docs/DECISIONS.md, "A released migration is frozen by its tag"). A Java migration recorded without a checksum, which is `V2__Fold_keys_and_strip_text`, never fails this way: Flyway does not compare it, and an edited one would run on new installations only, without a word.

Procedure:

1. Read the `app_started` line of the previous run from the audit log. `dbSchemaVersion` is the schema version, and `dbSchemaChecksums` lists the checksum each applied migration was recorded with, oldest first, as `V1:<checksum>,V2:<none>`; a Java migration recorded without one reads `<none>`. The migration the failure detail names is the one whose recorded checksum here differs from what the new build carries. A build up to 0.2.1-beta.2 logs `dbSchemaChecksum` instead, the newest migration's checksum alone, which reads `<none>` from V2 on.
2. **Do not run `flyway repair`** as a blanket fix. Repair overwrites the recorded checksums with whatever the new build carries, which turns a loud refusal to start into silent acceptance of a schema the database does not have — an unstartable application becomes corrupted data.
3. The fix is roll-forward: ship a higher version whose migrations match (typically revert the edit to that migration + a new `V<n+1>__*.sql` carrying the intended change). Downgrading with the installer is blocked.
4. If the faulty build already went out to a channel, re-point the beta channel to the last good tag (`beta-channel.yml`, `force=true`) — see "Release channels".

`db_backup_failed` in the audit log at startup (exit code 74) → check the free disk space and the permissions on `${app.data-dir}/db/`. The backup cannot fail silently — if it does, Flyway migrate does not run at all and the user stays on the previous schema version.

`The update notification does not appear` (the Tauri client does not report a new version) → check the `tauri.conf.json` `plugins.updater.endpoints` URL (in Tauri 2 the updater is a plugin, **not** `bundle.updater` — looking under `bundle` finds nothing) and that the manifest signing key matches `pubkey`. On the beta channel, additionally verify that the `beta` release holds a fresh `latest.json` (see Release channels below).

## Release channels

This section describes the channels and what to do when something goes wrong.
The ordered release procedure (version → changelog → tag → build → draft →
publish) is in [docs/RELEASE_PROCESS.md](../docs/RELEASE_PROCESS.md).

The updater has two channels. Each installation holds the choice in Settings → About (default Stable; webview `localStorage` key `mail.updateChannel`). The channel maps onto a manifest URL in the Tauri shell (`check_for_update` in `frontend/src-tauri/src/lib.rs`) — the webview never passes a URL, only a channel name.

| Channel | Manifest                                                                      | Who fills it                                                      |
| ------- | ----------------------------------------------------------------------------- | ----------------------------------------------------------------- |
| Stable  | `releases/latest/download/latest.json` (GitHub redirect; ignores prereleases) | publishing a full release                                         |
| Beta    | `releases/download/beta/latest.json` (the moving `beta` prerelease)           | the workflow `.github/workflows/beta-channel.yml` on each publish |

**Never publish a release without `latest.json` + `.sig`** (not even "just a tag with notes"): the stable channel is a GitHub redirect to the latest non-prerelease publish, so a bare release immediately becomes "latest" and every installation gets an update-check error on every start. Anything that is not a full signed build stays a draft or a prerelease (review #170).

### Immutable releases

Enabled on 2026-11-02 (Settings → General → Releases). From publication on, a release's files cannot be added, replaced or deleted and its tag cannot be moved or deleted while the release exists; the title, the notes and the prerelease flag stay editable, and GitHub records a release attestation, checked with `gh release verify <tag>` and `gh release verify-asset <tag> <file>`. Drafts are not affected, so a re-cut before publishing works as before. A mistake in a published release's files is repaired by roll-forward only, which the rule above already required.

It applies only to releases published after it was enabled, and that is what keeps the beta channel working: the moving `beta` release predates it, so `beta-channel.yml` can still replace its `latest.json`. **Never delete the `beta` release.** A recreated one would be locked from the start and the channel would stop moving, and its URL is compiled into every installation. `beta-channel.yml` therefore refuses to create it and fails instead. If it is gone anyway: turn immutable releases off, create `beta` again as a **prerelease** titled "Beta channel" (a full release would capture the `releases/latest` redirect and feed the beta manifest to the stable channel), run "Beta Channel Manifest" with the newest published tag, and turn immutable releases back on. A release created while the setting is off stays writable after it is turned back on.

### The release model: everything goes through beta

**Every change ships as a beta first and is promoted to stable after testing.** Why, and the one exception, the first ship `v0.1.0`, are in [DECISIONS.md](../docs/DECISIONS.md) "Everything ships through beta". Two properties follow, and the rest of this section rests on them:

- **No stable release skips beta.**
- **Every beta can be promoted.** When stable needs a fix, the fix goes into the beta line and is promoted with it, so a stable patch such as `0.2.1` next to a running beta `0.3.0-beta.1` is never needed: `0.3.0` is releasable by definition.

**This is why a red `beta-channel.yml` is a signal, not noise.** The guard rejects a candidate older than the current beta manifest, and in this model such a candidate has no legitimate way to arise — red means something happened outside the model, typically a re-publish of an old tag. **Do not solve it with `force=true`**; that is reserved for the HALT below. First find out which publish triggered it.

**A fix that cannot wait for a beta cycle** is outside the model. Build the next patch from the last stable tag with that fix alone (e.g. `0.2.1` from `v0.2.0` while `0.3.0-beta.1` runs), publish it (stable users get it), **expect `beta-channel.yml` to end red and leave it that way** (the beta manifest must not be overwritten, it would send testers backwards), and get the fix into the beta line separately as the next beta (`0.3.0-beta.2`). Until then the beta testers are on an unfixed version — which is exactly why this path is not used.

### Shipping a beta build

A beta is cut by [RELEASE_PROCESS.md](../docs/RELEASE_PROCESS.md), and its version is written by `npm run bump:version`, never by hand. What the channels do with it:

1. A prerelease-suffixed tag makes Windows Signed Release create the draft with `--prerelease`; if the release already exists (pre-drafted notes, a partial earlier run), the workflow adds the flag through `gh release edit` — without it, publishing would hand the beta build to the `releases/latest` redirect of the stable channel.
2. After the release is published, `beta-channel.yml` overwrites `beta/latest.json`. The stable channel does not see the build — the `releases/latest` redirect skips prereleases.

A beta candidate is checked by the machine half of the release checklist and §9, not by its manual sections, which the maintainer takes during development and at the latest on the beta ([DECISIONS.md](../docs/DECISIONS.md), "A beta's sheet takes no manual section; the promotion carries them from the beta"); the testers on the beta channel are the wider circle the model is for.

### Promotion to stable

Ship a full version (no suffix) through the ordinary release process, in its promotion shape: [RELEASE_PROCESS.md](../docs/RELEASE_PROCESS.md) step 1 — the machine half, the update smoke and the channel check run again, and the manual sections carry from the beta it promotes, so only what moved since the beta is taken by hand on it. Publishing triggers `beta-channel.yml` here too, so beta users converge onto the same stable build (SemVer: `0.2.0` > `0.2.0-beta.1`) and the beta channel never lags behind stable.

### HALT — withdrawing a faulty beta

1. Delete the faulty prerelease in GitHub Releases — that ends manual installer downloads. A release published since 2026-11-02 is immutable (see "Immutable releases" above): its files cannot change, so do not count on switching it back to draft, and once it is deleted its tag name cannot be used again, which roll-forward never needs.
2. Re-point the beta manifest to the last good version: Actions → "Beta Channel Manifest" → Run workflow with `tag=<last good tag>` and `force=true`. The guard (`frontend/scripts/beta-channel-guard.mjs`) otherwise refuses a manifest downgrade — `force` exists precisely for this step.
3. Anyone who already installed the faulty beta will not get a downgrade (`allowDowngrades: false` + DB migrations) — for them the roll-forward below applies.

### Roll-forward (fixing an already-installed faulty version)

There is no binary rollback: both the updater and the installer block a downgrade because of the DB migrations. The fix ships as a NEW higher version (revert/fix the code, bump the patch — e.g. a faulty `0.2.0-beta.1` → fix `0.2.0-beta.2`; a faulty stable `0.2.0` → `0.2.1`). If the faulty version damaged data, restore from the pre-migration backup, see "Update troubleshooting" above.

## Account reset

The preferred procedure is deleting the account through the application. Emergency SQL procedure for support:

1. Stop the backend.
2. Back up the whole `${app.data-dir}`.
3. Delete the account in SQLite by ID or by email:

```sql
DELETE FROM accounts WHERE email = 'user@example.com';
```

The FK `ON DELETE CASCADE` deletes the credentials, sync state, messages, contacts and related rows. After a restart the user adds the account again.

## Crypto key rotation

`crypto.bin` is the permanent local anchor for encrypting credentials and the internal API key. Do not delete it on its own.

On Windows `crypto.bin` is stored in the protected `VOXSEC1` format: the key+salt
are wrapped through Windows DPAPI (`CryptProtectData`, USER scope + app entropy),
so the file copied to another Windows account/machine is unusable. On the other
platforms (and in tests) an identity fallback is used and confidentiality rests
on the file permissions (`rw-------`), as before. Older installations with a
plaintext `crypto.bin` migrate seamlessly to `VOXSEC1` on the first start after
the update (in place, with no key change → no DB re-encrypt). DPAPI USER scope
does not protect against malware running as the same user (unprotect succeeds for
it) — that is outside the threat model.

The release and the ordinary Tauri desktop mode use `crypto.bin` as the default
key source. A local `backend/.env` may contain `MAIL_CRYPTO_KEY` /
`MAIL_CRYPTO_SALT` for an explicit backend-only override, but the Tauri
dev/release launcher does not forward them to the sidecar by default. That way
the release runs the same as a fresh install: the first start creates
`crypto.bin`, later starts reuse it. If you need to test the explicit env crypto
mode, run it separately and not against an existing user `${app.data-dir}`.

If `crypto.fingerprint` is stale or does not match the current `crypto.bin`, the
desktop bootstrap mode regenerates it from `crypto.bin` at startup. The internal
handshake API key is generated in memory on every sidecar start and written to
`session.json` — no persistent artifact, so rotating crypto material does not
affect it. User credentials are separate: passwords/OAuth tokens cannot be
recovered without the original `crypto.bin` or the original env crypto values.

A practical single-user rotation procedure:

1. Remove all accounts in the UI, or accept that they will have to be added again.
2. Stop the backend.
3. Back up the whole `${app.data-dir}`.
4. Delete `crypto.bin` and the DB, or the whole data directory.
5. Start the backend; it creates a new `crypto.bin`, `session.json` and a fresh DB.
6. Add the accounts again.

Changing `MAIL_CRYPTO_KEY`/`MAIL_CRYPTO_SALT` against an existing DB without a re-encrypt migration results in unreadable credentials.

### Credentials that can no longer be read

After `crypto.bin` was deleted or replaced, the application starts and the mail
already downloaded is there, but no account can sync or send. The last error of
each carries the cause `CREDENTIALS_UNREADABLE` and says the stored credentials
can no longer be read. The way back keeps the account and its mail:

- **An account with a password:** Nastavení → Účty → **Upravit**, type the
  password again and save.
- **A Google or Microsoft account:** Nastavení → Účty → **Znovu přihlásit**. The
  first sync that meets the unreadable token sets `requires_reauth`, which shows
  the button.

Up to 0.2.3 nothing marked such an account: `last_error` said only
`CryptoOperationException (UNEXPECTED)` and the button did not appear. There, sign
in through **Přidat účet** with the same Google or Microsoft account; the sign-in
finds the existing one and stores the new token in it.

## IMAP/SMTP diagnostics

Order of checks:

1. `/api/internal/health` - DB, disk and the sync component.
2. `accounts.last_error` - the last user-relevant error of the account.
3. `logs/mail.log` - the `IMAP`, `SMTP`, `SYNC`, `AUTH` categories.
4. `logs/audit.log` - `imap_auth`, `mail_send`, `account_requires_reauth`, `decrypt`, `api_key_auth`.

Useful SQL queries:

```sql
SELECT id, email, active, requires_reauth, last_sync_at, last_error
FROM accounts
ORDER BY id;

SELECT account_id, folder_name, last_known_uid, last_sync_at
FROM folder_sync_state
ORDER BY account_id, folder_name;
```

If `requires_reauth = 1`, this is not a backend outage. The user has to go through the OAuth login again.

## OAuth tokens and system time

Google and Microsoft access tokens are cached in the process (per account, in a
shared in-memory `TokenCache`) and are considered stale 60 seconds before their
nominal expiry. That is how the backend protects IMAP/SMTP XOAUTH2 logins against
a token that would expire right between a cache hit and its use.

Production must run with active system time synchronisation (Windows Time/NTP).
Without NTP a large clock drift can cause needlessly early token refreshes, or a
brief use of an already expired token. The second case is benign: an IMAP/SMTP
auth failure invalidates the cache and the next attempt refreshes the token, but
the log gains needless auth-retry noise.

### Microsoft refresh token revoke

The Microsoft Identity Platform does not implement RFC 7009 token revoke. On
account deletion the backend clears only the local cache and writes the audit
event `token_revoke ... revoke=local_cache_only`; the refresh token on
Microsoft's side stays valid until the original period elapses (typically 90 days
of inactivity) or until the user revokes it explicitly.

If the user wants to revoke access immediately (e.g. after losing the device):

1. Open `https://account.microsoft.com/privacy` (a personal MSA account) or
   `https://myapps.microsoft.com` (an organisational AAD account).
2. In "Apps and services" / "Apps with access", find the application by its
   client ID and click "Remove permission".
3. The backend record no longer exists anyway (deleteAccount removed it), so
   this step is cleanup on the provider's side.

### Microsoft verified publisher (once a legal entity exists)

The Entra app registration `VoxRox Mail` has no verified publisher, and gets
none while the project has no legal entity (decided 2026-06-20). That does not
block the target audience: personal Microsoft accounts and the own
`@voxrox.org` tenant consent without it and only see an "unverified" notice.
Work and school accounts are supported since #763, but a foreign tenant whose
ordinary users may not consent to an app from an unverified publisher needs its
administrator to approve the app (admin consent) — and that stays true even
after verification wherever the tenant has user consent turned off.

The procedure, checked against Microsoft's documentation on 2026-06-20:

1. Get a verified **Microsoft AI Cloud Partner Program** account — a Partner
   Global Account with completed business verification (tax ID or D-U-N-S) —
   which gives a global **Partner One ID**. Registration is free; the vetting
   takes days and is the slow step.
2. DNS-verify `voxrox.org` in the Default Directory tenant and set it as the
   app's publisher domain. It must match the domain of the e-mail address used
   to verify the Partner account.
3. Give `info@voxrox.org` the Entra role Application Administrator (or Cloud
   Application Administrator) and the Partner Center role CPP Partner Admin
   (or Account Admin), and sign in with MFA.
4. portal.azure.com → Default Directory → App registrations → `VoxRox Mail` →
   Branding & properties → **Partner One ID** → **Verify and save** (about five
   minutes once steps 1–3 hold). Check that the consent screen shows
   "Verified".

## Sidecar startup failures

Telling them apart:

```text
No session.json and no .ready      the backend did not get through bootstrap
session.json but no .ready         the backend crashed between handshake and the ready signal
.ready present, health silent      port/firewall/wrong baseUrl, or a dead process
health answers, UI does not        a problem in the Tauri client / API client
```

The exit code of the backend process says which failure it was; the client shows the matching message:

```text
65   the database is damaged                        "Damaged database"
70   this build's migrations do not match the DB     "Update troubleshooting"
74   the database cannot be opened or written        disk space, permissions, another instance
77   crypto.bin cannot be read                      the restore note in "Database and backups"
78   the port is taken or misconfigured              another instance is running
1    any other failed start                         read mail.log
-1   ended from outside, e.g. by Stop-Process       not a failed start; taskkill /F leaves 1
```

What to look for in the log:

```text
The explicit port is taken         another backend instance or a foreign process
SQLite database is damaged         see "Damaged database"
Crypto self-test failed            wrong or changed crypto key/salt
GOOGLE_OAUTH_CLIENT_* missing      missing OAuth configuration for the dev/prod build
MICROSOFT_OAUTH_CLIENT_* missing   missing OAuth configuration for Outlook/Exchange Online
```

When the sidecar exits, the Tauri client restarts it up to three times within a minute and then shows what the exit code means; exits 65, 70 and 77 skip the restarts, since a restart cannot fix them. The backend is restart-idempotent: Flyway is a no-op on a matching schema, the SQLite WAL recovers automatically, and IMAP connections are established again.

What a JVM writes before its own log is open (a launcher that cannot find the runtime, a bad option, an `OutOfMemoryError` on the way out) goes to stderr, and every exit has a code. The client writes both into `logs/mail-frontend.log`, as `Sidecar stderr: …` (at most 500 lines a run) and `Sidecar exited on its own: code …` (or `Sidecar stopped as asked` for a quit or a restart), so a crash shows there even when `mail.log` stops short. With no backend there is no diagnostic dump, so the loading screen and every error screen offer **Uložit logy**, the one shown when the backend stops before it is up included (#734). 0.1.0 does not offer it on that one, a known issue of the release, so with 0.1.0 the logs folder is taken by hand there. The shell handles the ZIP alone (`src-tauri/src/logs.rs`): a ZIP named `voxrox-mail-logs-<UTC time>.zip` in the user's Downloads folder holding the logs folder as it is on disk, newest files first up to 64 MB of text, rotated `.gz` files unpacked, each line through the same safety net as the dump (`src-tauri/src/redact.rs`, a port of `DiagnosticLogRedactor`: unmasked addresses, token shapes, the key in `session.json`), stored uncompressed, and an `about.txt` with the version, the replacement counts and what was left out.

## Release smoke

The minimal backend verification before a release:

```powershell
# from backend/
mvn '-Dapp.data-dir=target/test-data' clean verify
```

`clean verify`, not `package`: without `clean`, SpotBugs analyses the
`__BeanDefinitions` classes left in `target/` by an earlier `-Paot package` and
fails on generated code; `package` additionally does not fire the failsafe
integration tests. [RELEASE_CHECKLIST.md](RELEASE_CHECKLIST.md) §1 holds the same
command.

Expectations:

```text
Failures: 0, Errors: 0, Skipped: 0   on both suites — surefire and failsafe
target/mail-backend-<version>.jar exists as a repackaged Spring Boot JAR
StartupSmokeTest creates crypto.bin, session.json, .ready and applies the Flyway migrations
```

The test count is not written here: it rotates faster than the runbook is read,
and no gate recomputes it in this file.

The sidecar artifact for Windows:

```powershell
.\scripts\package-sidecar-windows.ps1
```

> Requires a real OAuth client id in the environment (CI secrets), and fails the
> build otherwise. For a local build use `package-sidecar-dev-windows.ps1` (which
> reads them from `.env`), or add `-AllowPlaceholderOAuth` for a build without a
> working OAuth login.

Output:

```text
target/sidecar/x86_64-pc-windows-msvc/
```

Copy the whole directory with `.exe`, `app/` and `runtime/` into the Tauri bundle, not just the `.exe` itself.

`app/packaged-backend-source.sha256` is the digest of what the image was built
from (`src/main`, `pom.xml` and `scripts/package-sidecar-windows.ps1`), taken
before the build. `npm run tauri:dev` compares it with the checked-out tree;
nothing at runtime reads it.

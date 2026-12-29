# Release checklist

Checklist for the final verification before releasing the desktop application with the sidecar backend.

This document answers the question "did this candidate pass". The question "how a
release is cut" — version, tag, changelog split, release notes, draft vs.
publish, approval — is answered by [docs/RELEASE_PROCESS.md](../docs/RELEASE_PROCESS.md),
which refers back to this checklist wherever one of its steps needs per-candidate evidence.

Each candidate is recorded on its own sheet in the appendix, started from the
skeleton in [RELEASE_PROCESS.md](../docs/RELEASE_PROCESS.md) "Templates".

**The boxes in this document are the template: they stay unticked.** The
per-candidate record is the worksheet in the appendix, which is where a tick
carries a date and a candidate ref. §1 and §2 were the exception until
2026-09-10 — twelve boxes ticked in the body, carrying evidence from two
candidates ago, while the same two sections were also recorded per candidate in
the appendix. A tick with no candidate attached cannot be read by the next
release, so the body no longer holds one. The dated `Notes:` blocks stay: they
carry their own date and read as history, which is what they are.

**Not every candidate re-takes every section.** A beta's sheet ticks none of the sections done by hand on the installed candidate, §3 to §8: the maintainer takes them during development. The stable candidate that promotes the beta carries each of them from it when nothing the section rests on has moved since, a change only in comments aside, and only what moved is re-taken; the appendix holds the rule and what each section rests on. [RELEASE_PROCESS.md](../docs/RELEASE_PROCESS.md) step 1 says what runs on every candidate regardless.

## 0. Version

- [ ] Change the version **only** through `cd frontend ; npm run bump:version <X.Y.Z>`. It lands at once on every file that carries the version — `frontend/package.json`, `frontend/src-tauri/tauri.conf.json`, `frontend/src/lib/version.ts`, `frontend/src-tauri/Cargo.toml` and `backend/pom.xml`, plus the project's own entry in both lockfiles, `frontend/package-lock.json` and `frontend/src-tauri/Cargo.lock` — and editing any of them by hand puts the rest out of step. The gate `npm run check:versions` (part of `npm run check`) catches the divergence, but only after it exists; the script will not allow it. The argument is validated against `SEMVER_RE`, so a typo does not get through.

## 1. Backend build

**Run `npm run regen:licenses:all` (Section 8a) before this build, not after it.** `NOTICE.txt` is bundled into the installer as a Tauri resource (`resources/NOTICE.txt` in [tauri.conf.json](../frontend/src-tauri/tauri.conf.json)), so a regen that changes anything once the candidate is built means the shipped package carries a component list that does not match it -- and the build has to be repeated. Section 8a is where that is verified, not where it is first run.

- [ ] `mvn -Dapp.data-dir=target/test-data clean verify` — one command, not `spotless:check` + `package` separately. `clean` because otherwise SpotBugs analyses the `__BeanDefinitions` left by an earlier `-Paot package` and fails on generated code; `verify` because `package` does not fire the failsafe integration tests. Spotless and SpotBugs both run inside it. From PowerShell, quote the `-D` argument (`'-Dapp.data-dir=target/test-data'`): unquoted, PowerShell splits it at the first dot and Maven stops on the unknown lifecycle phase `.data-dir=target/test-data` before building anything.
- [ ] Verify that the build reports `Failures: 0, Errors: 0, Skipped: 0` on both suites — surefire and failsafe. The test count is not recorded: it rotates faster than the checklist is read, and no gate recomputes it here.
- [ ] The artifact `target/mail-backend-<version>.jar` was produced.
- [ ] The Windows sidecar packaging passed through `scripts/package-sidecar-windows.ps1`.
- [ ] The sidecar launcher `app/voxrox-mail-backend-x86_64-pc-windows-msvc.cfg` carries the baked-in `...google.client-id` (not a `mail-local-*` placeholder). Both the signed workflow and `package-sidecar-dev-windows.ps1` ensure this; a bare `package-sidecar-windows.ps1` without the OAuth env now fails the build unless it runs with `-AllowPlaceholderOAuth`. **Verified 2026-06-26** (`package-sidecar-dev-windows.ps1 -SkipTests`): 3 OAuth values injected, the built-in verification step reports "Google client-id baked into the launcher; no placeholder"; the `.cfg` carries `google.client-id` + `google.client-secret` + `microsoft.client-id`, with no `mail-local-*`.
- [ ] The sidecar output contains `voxrox-mail-backend-x86_64-pc-windows-msvc.exe`, `app/` and `runtime/`. **Verified 2026-06-26:** top-level `mail-x86_64-pc-windows-msvc.exe` (a 495 KB launcher) + `app/` (jar 77.9 MiB + `.cfg` + `.jpackage.xml`) + `runtime/` (a 123 MB bundled JRE).
- [ ] The release candidate runs on a clean Windows profile without a system-installed Java/JDK/JRE. Note: `runtime/` is structurally self-contained — a bundled JRE `JAVA_VERSION=25.0.3` with `bin/jli.dll`, `bin/java.dll`, `bin/server/jvm.dll` (the native launcher loads the JVM through JNI; a standalone `java.exe` is deliberately not bundled by the jpackage app-image). All that remains is a real run on a clean machine.

## 2. Frontend automation

Run in the frontend repo against a dev/preview build with the backend sidecar running, or in mock mode where that is deliberate.

- [ ] `npm run generate:api`
- [ ] `npm run check:i18n`
- [ ] `npm run build`
- [ ] `npm run test:e2e` (the functional and the a11y suite, in one run)

Notes:

```text
2026-05-08: The backend package passed with Tests run: 625, Failures: 0, Errors: 0, Skipped: 0.
2026-05-08: The Windows sidecar packaging passed after a separate backend package through scripts/package-sidecar-windows.ps1 -SkipTests and then npm run sidecar:sync:windows.
2026-05-08: npm run test:e2e passed; the wrapper runs the functional suite and the a11y suite through the stable preview mode.
2026-05-08: npm run test:a11y was unified onto the stable preview runner and passed 42/42.
2026-06-26: `mvn verify` on main (3210e1a) green — surefire 885 + failsafe 28 = 913 tests, 0 fail/error/skip; artifact mail-backend-0.1.0.jar (77.9 MB). Frontend gate (3210e1a) green — check (1368 files, 0 errors), check:i18n (570 keys), check:i18n:backend (82), check:translations:strict, knip, test:unit (357), build, test:functional:stable (116), test:a11y:stable (54). The log-scan gate (§7/§8) was run by hand over the last smoke log: bug D = 0, audit.log 0 CRITICAL; the remaining ERROR/WARN are pre-fix noise from a build before #69/#70/#71 (bugs F/G/E).
2026-06-26: §1.23–24 (sidecar packaging) verified with a fresh `package-sidecar-dev-windows.ps1 -SkipTests` from main (3516bf5, code unchanged since 3210e1a — only docs commits since). BUILD SUCCESS, jpackage app-image into `target/sidecar/x86_64-pc-windows-msvc/`. §1.23: the built-in verify step reports "Google client-id baked into the launcher; no placeholder", the `.cfg` carries the google client-id+secret + the microsoft client-id, 0× `mail-local-`. §1.24: top-level exe + `app/` (jar 77.9 MiB) + `runtime/` (123 MB JRE, Java 25.0.3, jli/java/jvm.dll). §1.25 remains — the runtime is self-contained, but a real run on a clean Windows profile without system Java is a manual step.
```

## 3. Fresh install

**The machine half runs on a clean runner since 2026-09-13.** Actions → **Release Candidate Smoke** — started on its own after every successful Windows Signed Release, or dispatched from `main` with the tag — downloads the installer attached to the release, checks its SHA-256 and its build provenance, installs it on a clean `windows-latest` profile and runs [installed-app-smoke.mjs](../frontend/scripts/installed-app-smoke.mjs). It covers the silent install and that it records no answer about the startup update check (§3a), the per-user registration and install path, what the installation carries, both shortcuts, a first start to ready with `session.json`, `.ready`, health 200, `crypto.bin`, the WebView2 profile and the Tauri log under `VoxRox\Mail`, no JVM warning or error from the sidecar in that log, no `org.voxrox.mail*` folder, the webview reaching boot phase ready, a second start over the existing `crypto.bin`, reinstalling the same version without touching it (§3a), killing `voxrox-mail.exe` alone and the sidecar following it (§6), and the silent uninstall. A second job in the same run updates to the candidate from the latest published stable release (§3a, the update smoke and the downgrade block). A green run is the evidence for those items on a candidate's worksheet — record its URL there rather than repeating them by hand. It cannot see a first start while WebView2 is still being installed (runners have it preinstalled) or the absence of a UAC prompt (runners are administrators), so those stay manual, as does everything from §4 on.

- [ ] Install the release candidate through the Windows NSIS installer `voxrox-mail-<version>-windows-x64-setup.exe` onto a clean profile with no existing `%LOCALAPPDATA%\VoxRox\Mail`.
- [ ] Verify the default installation path (per-user, `installMode: currentUser`): binaries in `%LOCALAPPDATA%\Programs\VoxRox\Mail`, separate from the data in `%LOCALAPPDATA%\VoxRox\Mail`.
- [ ] The installation folder `%LOCALAPPDATA%\Programs\VoxRox\Mail` contains the desktop shell `voxrox-mail.exe`, the bundled sidecar launcher `voxrox-mail-backend.exe`, `app/` and `runtime/`. The target triple in `voxrox-mail-backend-x86_64-pc-windows-msvc.exe` belongs to the build output only: Tauri strips it when it bundles `externalBin`, which the first Release Candidate Smoke run confirmed on the installed `v0.1.0` candidate.
- [ ] Start the client.
- [ ] The backend sidecar auto-starts.
- [ ] `${app.data-dir}/crypto.bin` is created.
- [ ] After the first run, `%LOCALAPPDATA%\VoxRox\Mail\webview\` (WebView2) and `%LOCALAPPDATA%\VoxRox\Mail\logs\mail-frontend.log` (the Tauri log) exist.
- [ ] NO `org.voxrox.mail*` folder was created in `%LOCALAPPDATA%` — all data is under `VoxRox\Mail`.
- [ ] The release start does not use `MAIL_CRYPTO_KEY`/`MAIL_CRYPTO_SALT` from a local `backend/.env`; the desktop default is `crypto.bin`.
- [ ] A repeated start with an existing `crypto.bin` succeeds even with a stale `crypto.fingerprint`; the internal handshake API key is generated in memory on every start and written to `session.json` (no persistent artifact to rotate), and user credentials remain untouched.
- [ ] `${app.data-dir}/session.json` is created.
- [ ] `session.json` contains the current random loopback port and a `baseUrl` of the form `http://127.0.0.1:<port>/api`.
- [ ] `${app.data-dir}/.ready` is created.
- [ ] The UI does not show an error dialog.
- [ ] `/api/internal/health` returns 200 with the `X-API-KEY` from `session.json`.
- [ ] Measure the start of the release build: `cd frontend ; npm run tauri:smoke:release-startup`. It runs the exe from `src-tauri/target/release/`, waits for the sidecar and drops a report into `frontend/target/tauri-release-startup-<stamp>.json` plus both logs. It refuses to run when a backend is already going (it detects that from `session.json`) — close the app first in that case, otherwise it would measure a foreign process.

## 3a. Installer and update behavior

- [ ] The installation is per-user (`installMode: currentUser`) — the installer shows no mode choice and requires no elevation (UAC). Binaries go to `%LOCALAPPDATA%\Programs\VoxRox\Mail`.
- [ ] The installer language is automatically Czech/English by system; other locales fall back to English.
- [ ] **Privacy page** (since 2026-09-14): an interactive install shows the page "Soukromí" / "Privacy" before any file is copied — a summary of what leaves the computer, a link that opens the privacy policy in the browser, and the checkbox "Check for updates when the application starts", ticked on a first install. With a screen reader focus lands on the checkbox, which NVDA names without reading the text first; Shift+Tab reaches the link and then the text. Untick it: after the first start Settings → About shows the box unticked and `HKCU\Software\VoxRox\Mail` holds `UpdateStartupCheck` = 0. A reinstall offers the previous answer. The silent case (no value written) is a Release Candidate Smoke check. SignPath Foundation's terms ask for this page — see [CODE_SIGNING_POLICY.md](../CODE_SIGNING_POLICY.md).
- [ ] The desktop shortcut is created **always** — the installer deliberately offers no choice for it (decided 2026-09-07, see [DECISIONS.md](../docs/DECISIONS.md)). The template [nsis-installer.nsi](../frontend/src-tauri/windows/nsis-installer.nsi) calls `CreateOrUpdateDesktopShortcut` unconditionally and has neither a components page nor the `MUI_FINISHPAGE_SHOWREADME` checkbox through which the default Tauri template offers that choice. Only `/NS` (NoShortcutMode) or `/UPDATE` on the command line suppresses it. What is verified is therefore that the shortcut is created and points at `${MAINBINARYNAME}.exe`, not that it can be unticked.
- [ ] **One frame for every page** (since 2026-12-08): each page of the installer and of the uninstaller has the title in the header and the page below it, with no full-height side picture on any of them. A first install opens on the privacy page with no Back button. The installer ends on "Instalace dokončena" / "Installation Complete", one sentence and the Run checkbox, which has focus; Back and Cancel are off. The uninstaller's confirm page starts on "Smazat data aplikace" / "Delete the application data", unticked, and Enter uninstalls without deleting the data. The uninstaller ends on "Odinstalace dokončena" / "Uninstallation Complete", one sentence, focus on Finish. With NVDA no page reads its text before the control that has focus.
- [ ] The Start menu shortcut is created as `VoxRox\VoxRox Mail`.
- [ ] Reinstalling the same version succeeds without data loss.
- [ ] Downgrading to an older version is blocked. Release Candidate Smoke's update job checks it whenever the latest published stable release is older than the candidate: after the update it runs that release's installer, which must fail and leave the installation as it was.
- [ ] The signed release contains `voxrox-mail-<version>-windows-x64-setup.exe`, `.sig` and `latest.json`.
- [ ] **Signing pair match:** the public key bundled in the running app matches the signing private key (`TAURI_UPDATER_PUBKEY` ↔ `TAURI_SIGNING_PRIVATE_KEY`). **Since 2026-08-27 a build gate watches this**, not just this item: the step "Verify updater signature against the shipped pubkey" in `windows-signed-release.yml` verifies the installer signature against the `pubkey` from the generated release config and fails the build before publishing on a mismatch (`npm run tauri:verify-updater-signature`). The manual verification does **not** end there — the gate proves the pair matches, not that an update actually happens, so the update smoke vN-1 → vN stays mandatory for the rest of the chain (download, install, data survival). **Unfixable after shipping.**
- [ ] **Update smoke vN-1 -> vN on the real channel:** install the previous version, let the running application take the update, then confirm the data survived and the app starts. Until 2026-09-09 this lived only inside the item above and in `todo.md`, so the one step nothing else covers had no line of its own -- the build gate proves the key pair and the audit proves the trust chain, and neither proves that the NSIS installer overwrites `runtime/**` and `app/**` of a _running_ installation without a "file in use" failure. **Unfixable after shipping**: an updater broken in the version people already have cannot be repaired through the updater. **The installer half runs on a clean runner since 2026-10-20**: Release Candidate Smoke's update job, [installed-app-update-smoke.mjs](../frontend/scripts/installed-app-update-smoke.mjs), installs the latest published stable release, starts it, adds a contact and runs the candidate's installer over the running installation with the updater's `/P /UPDATE`. It checks that the shell and its sidecar are gone afterwards, that the contact and `crypto.bin` survived and the updated application reaches ready, that the update laid down every file a fresh install of the candidate does with the same content, and that nothing of the previous release is left in the installation or after its uninstall. Record its run on the worksheet. What stays by hand is the updater itself, §3b. The first ship, `v0.1.0`, had no previous release and accepted this item in Section 9.
- [ ] The release build passed through the signed workflow (`windows-signed-release.yml`), which applies `tauri.release.conf.json` (env `TAURI_UPDATER_*`). The base `tauri.conf.json` updater block (endpoint + pubkey) is only a dev reference — a bare `npm run tauri:build` would ship the base values without a `.sig`; do not publish a manually assembled build.
- [ ] Release channels: the tag matches the version in `tauri.conf.json` (the workflow fails otherwise); a prerelease-suffixed tag (`vX.Y.Z-…`) was created as a GitHub **prerelease** (outside the `releases/latest` redirect = outside the stable channel); after Publish, `beta-channel.yml` completed and `releases/download/beta/latest.json` carries the published version. Halt/re-point procedure: [OPERATIONS.md](OPERATIONS.md) "Release channels".

## 3b. Updater

- [ ] **The updater itself, on the real channel:** an installation of the previous release, on the channel the candidate ships on (Settings → About), finds the candidate through **Zkontrolovat aktualizace** or the startup check, downloads it, accepts its signature and hands over to the installer. The shell and the sidecar of the previous release end ("Sidecar stopped as asked" in `mail-frontend.log`), and the next start records `app_started appVersion=<candidate>` in `audit.log`, with the data and the channel kept. It is the one end-to-end proof that an installed application accepts the candidate's signature, which no gate gives: §3a's build gate proves the key pair, Release Candidate Smoke runs the installer over a running installation without the updater, and Release Channel Check reads the manifest without installing it. It needs the candidate published, so on a beta it follows the publish.

**It is taken only when the updater changed.** §3b carries like the sections after it (appendix): its row names the updater's configuration, its plugin's version in `Cargo.lock`, and the code that checks, downloads and hands over. Two things the row cannot see, and the line states instead:

- **The signing key.** The pubkey a release build trusts comes from the release environment (`TAURI_UPDATER_PUBKEY`), not from the repository, so a key rotation moves no input. A rotation re-takes §3b, from an installation that trusts the new key, as #829's did with 0.2.0-beta.2 to 0.2.0-beta.3.
- **The release after a change to the update code.** The release that ships the change is updated into by the old code; the code it ships does its first update on the next release. Take §3b on that one too, and say why on the line.

Decided 2026-11-10 (#895): until then every beta asked for it, also when nothing on the update path had moved (docs/DECISIONS.md, "The updater is taken by hand only when it changed").

## 4. Account flows

- [ ] Add a PASSWORD account with a predefined provider.
- [ ] Add a PASSWORD account with custom IMAP/SMTP settings.

### Google OAuth (Gmail)

Preconditions before the smoke:

- [ ] `GOOGLE_OAUTH_CLIENT_ID` / `GOOGLE_OAUTH_CLIENT_SECRET` in the release build are the _real production_ values from the Google Cloud Console (a "Desktop app" client), not the `mail-local-*` placeholder. Without them Google rejects the login with `Error 401: invalid_client` / "OAuth client was not found" (root cause 2026-06-17: the production sidecar was packaged without the OAuth env → a launcher `.cfg` with no `...google.client-id`; verify with the item in §1).
- [ ] OAuth consent screen: for v0.1.0 it stays `Testing` and that is a deliberate exception (decided 2026-06-25, a closed beta — see [DECISIONS.md](../docs/DECISIONS.md)). The cost is written down in advance, not discovered during the smoke: the refresh token expires after **7 days**, so a tester signs in again weekly, and only an account on the test users list can sign in at all. This item is signed off as "the state matches the decision"; `In production` is a condition only for a public release.
- [ ] The restricted scope `https://mail.google.com/` (`application.properties`) has completed Google verification (the CASA security assessment). Without it external users get an "unverified app" screen / a 100-user limit. **A blocking item for a production consumer release** (the counterpart to the MS "verified publisher").

Smoke flow:

- [ ] Add a Google OAuth account against a real account through the loopback redirect with the current random port. **Blocking — it confirms that Google accepts the baked-in client-id.**
- [ ] Revoke the Google grant on Google's side.
- [ ] The next sync marks the account `requires_reauth=true`.
- [ ] The UI shows a prompt to sign in again.
- [ ] Re-login returns the account to a syncable state.

### Microsoft OAuth (Outlook / Exchange Online)

Preconditions before the smoke:

- [ ] The Azure App Registration `VoxRox Mail` exists under `info@voxrox.org` in the tenant `Default Directory (infovoxrox.onmicrosoft.com)`.
- [ ] The **Application (client) ID** in `backend/.env` (`MICROSOFT_OAUTH_CLIENT_ID`) matches the value in Azure → Overview → "Application (client) ID". CAREFUL: do not use the value from the "Secret ID" column of the client secrets table — that is a Secret ID, not the Application ID (the mix-up was the root cause of `unauthorized_client` on 2026-05-20).
- [ ] **No client secret** — Microsoft is registered as a _public client_ (`client-authentication-method=none`, the flow secured by PKCE). `MICROSOFT_OAUTH_CLIENT_SECRET` is neither sent to the token endpoint nor bundled into the installer; it is unused and may stay empty.
- [ ] **Supported account types** in Azure → Authentication = "Accounts in any organizational directory + personal Microsoft accounts" (multitenant + MSA, matching the `common` tenant in `application.properties`).
- [ ] **Platform** = "Mobile and desktop applications", **Redirect URI** = exactly `http://localhost/login/oauth2/code/microsoft` (no port, no https, `localhost` NOT `127.0.0.1`). CAREFUL: this is a migration from the original Web platform — under the Web platform a public client (with no secret) would end up at `AADSTS7000218` (missing client_secret).
- [ ] Azure → Authentication → **"Allow public client flows" = Yes**.
- [ ] ~~Client secret rotation~~ **does not apply** — a public client uses no secret, so there is nothing to rotate and nothing that expires (previously planned for 2028-04-18).
- [ ] **Verified publisher / Partner One ID** (formerly MPN ID) — **DEFERRED (decided 2026-06-20: no legal entity for now).** NOT blocking for a consumer release: MSA accounts (`@outlook.com`/`@hotmail.com`/`@live.com`) and our own tenant (`@voxrox.org`) get consent without it (they only see an "unverified" notice). The hard block AADSTS700016 (reproduced 2026-05-20 with a foreign enterprise tenant) applies ONLY to foreign organizational Entra tenants (B2B) — that audience is deferred until a verified legal entity exists (MS business verification requires a company verified against official registers). The procedure once/if an entity exists is in [OPERATIONS.md](OPERATIONS.md) "Microsoft verified publisher".

Smoke flow:

- [ ] Add a Microsoft OAuth account against a real `@outlook.com` account — the wizard offers the Microsoft button after the domain is entered.
- [ ] The Microsoft authorization page **shows an account picker** (a consequence of `prompt=select_account` in `application.properties`), and possibly a consent screen too.
- [ ] After consent, the redirect to `http://localhost:<port>/login/oauth2/code/microsoft` succeeds, the account is created in the DB with the provider `outlook.com` and `requires_reauth=false`.
- [ ] The first IMAP sync comes up over OAuth2 / XOAUTH2 SASL against `outlook.office365.com:993` and downloads the real inbox.
- [ ] An SMTP send over OAuth against a real account delivers a message (this requires the `SMTP.Send` scope in the token — already in `application.properties`).
- [ ] Repeat the smoke with `@hotmail.com` and `@live.com` (both are in the provider seed).
- [ ] Refresh token roundtrip: after the access token expires (3599 s) `MicrosoftTokenService` refreshes it automatically and the sync continues without user action.
- [ ] Revoke the Microsoft grant on Microsoft's side (`https://account.microsoft.com/privacy/app-access`).
- [ ] The next sync marks the account `requires_reauth=true`.
- [ ] The UI shows a prompt to sign in again.
- [ ] Re-login returns the account to a syncable state.

## 5. Mail workflows

The manual smoke covers what the automated suites cannot: a real IMAP/SMTP
server, real folders at the provider, a real recipient, the desktop shell and a
screen reader. **What automated tests already prove is listed at the end of
this section instead of being repeated by hand**, each entry naming the test
that proves it, so `check:refs` fails if a named test file disappears. Trimmed
2026-09-13: the hand-run list had grown to cover what tests run on every push,
and the time went into re-proving those rather than into what only a person at
a real account can see. Where the coverage turned out thinner than it looked,
the item stayed here.

### By hand — a real provider, a real recipient, the shell or a screen reader

- [ ] A full sync of 5000+ messages against a real IMAP account.
- [ ] Open a message with an attachment and save the attachment through the desktop save dialog.
- [ ] Send a new email with Markdown in the editor (`**bold**`, `# heading`, `- bullet`) to a real recipient: the received message carries the formatting and, at the same time, exactly what was typed.
- [ ] Send an email with a 30 MB attachment.
- [ ] Save a draft, then send it — the Drafts folder at the provider no longer holds it.
- [ ] Reply all, and forward a message with an attachment — the recipient gets the attachment and sees the reply in the same thread.
- [ ] Move a message to Trash, to a custom folder, and to Spam and back — verify each at the provider, not just in the UI.
- [ ] Search in contacts finds a contact by name and by e-mail. Only a unit test over a mocked repository covers it.
- [ ] Export vCard through the desktop save dialog and import the same file back — no duplicates are created. The e2e suite runs in a browser, without that dialog.
- [ ] Command palette (Ctrl+K) in the shell: it opens, runs a command, and Escape returns focus to where it was opened from — the shortcut reaches the app rather than the webview.
- [ ] Settings → Appearance → Window close: "Keep running in the notification area" — the close button hides the window, and the notification-area icon brings the app back and offers to quit. The default is Quit the application.
- [ ] Settings → About: switch the update channel between Stable and Beta. Only the channel mapping in `updates.ts` has a unit test.
- [ ] A screen-reader pass (NVDA) over the message list, an open message and compose — the rows read as grid cells, opening a message puts the reading cursor in its body, and sending is announced.

### Covered by automated tests — not repeated by hand

- HTML content, declared charsets, and a cid image rendered inline: [MailContentGreenMailIT](src/test/java/org/voxrox/mailbackend/feature/mail/service/MailContentGreenMailIT.java), [sanitizer.functional.e2e.ts](../frontend/src/routes/mail/sanitizer.functional.e2e.ts).
- Remote images blocked by default, loaded once, trusted per sender: [remote-images.functional.e2e.ts](../frontend/src/routes/mail/remote-images.functional.e2e.ts), [RemoteImageAllowlistServiceTest](src/test/java/org/voxrox/mailbackend/feature/mail/service/RemoteImageAllowlistServiceTest.java).
- Conversation grouping, expanding a thread, members from other folders: [grouping.functional.e2e.ts](../frontend/src/routes/mail/grouping.functional.e2e.ts), [ThreadingServiceTest](src/test/java/org/voxrox/mailbackend/feature/mail/service/ThreadingServiceTest.java).
- FTS5 search over a real SQLite index — content stays searchable, a replaced term stops matching: [MessageRepositoryIT](src/test/java/org/voxrox/mailbackend/feature/mail/repository/MessageRepositoryIT.java); the results UI in [search.functional.e2e.ts](../frontend/src/routes/search.functional.e2e.ts).
- Reply and forward prefill, and drafts saved, replaced and reopened over IMAP: [compose.functional.e2e.ts](../frontend/src/routes/compose.functional.e2e.ts), [DraftLifecycleGreenMailIT](src/test/java/org/voxrox/mailbackend/feature/mail/service/DraftLifecycleGreenMailIT.java).
- Markdown rendered into the HTML alternative: [MarkdownBodyRendererTest](src/test/java/org/voxrox/mailbackend/feature/mail/service/MarkdownBodyRendererTest.java).
- The signature, inserted automatically and through the button: [signature.functional.e2e.ts](../frontend/src/routes/signature.functional.e2e.ts).
- Address typeahead from the address book and from correspondence history: [compose.functional.e2e.ts](../frontend/src/routes/compose.functional.e2e.ts), [CorrespondentServiceTest](src/test/java/org/voxrox/mailbackend/feature/contact/service/CorrespondentServiceTest.java).
- `seen` and `flagged` on one message, and flag changes synced over IMAP: [toolbar.functional.e2e.ts](../frontend/src/routes/mail/toolbar.functional.e2e.ts), [MailSyncGreenMailIT](src/test/java/org/voxrox/mailbackend/feature/mail/service/MailSyncGreenMailIT.java).
- Bulk read, move and delete, and permanent deletion in Trash: [toolbar.functional.e2e.ts](../frontend/src/routes/mail/toolbar.functional.e2e.ts), [trash-delete.functional.e2e.ts](../frontend/src/routes/mail/trash-delete.functional.e2e.ts).
- Creating a contact, labels, merge, bulk delete and vCard import: [contacts.functional.e2e.ts](../frontend/src/routes/contacts.functional.e2e.ts).
- "Add to contacts" from the sender row of an open message: [sender-contact.functional.e2e.ts](../frontend/src/routes/mail/sender-contact.functional.e2e.ts).
- Command palette focus return, in the browser build: [palette.functional.e2e.ts](../frontend/src/routes/palette.functional.e2e.ts).

## 6. Sidecar lifecycle

- [ ] Kill the Tauri parent process through Task Manager / `kill -9`.
- [ ] Verify that the sidecar backend does not stay running as an orphaned Java process.
  - _Since 2026-06-30 a parent-death watchdog handles this ([ParentProcessWatchdog.java](src/main/java/org/voxrox/mailbackend/core/lifecycle/ParentProcessWatchdog.java)): the frontend starts the sidecar with `MAIL_SIDECAR_WATCH_PARENT=1`, the backend reads `System.in` and calls `System.exit(0)` when the stdin pipe closes (the frontend dying, force-kill included). This item verifies that it really works on a packaged build — the `voxrox-mail-backend` process should disappear from Task Manager within a few seconds._
  - _Verified 2026-06-30 on a dev-packaged sidecar through tauri:dev: force-kill of `app.exe` → both `mail.exe` (launcher + JVM grandchild) disappeared in ~13 s, 0 orphans (of which ~10 s was the graceful timeout on a hanging SSE, then a clean DB close). To be repeated on a signed release build._
- [ ] Kill only the sidecar backend.
- [ ] The UI shows an understandable error state.
- [ ] The UI offers to restart the sidecar.
- [ ] Restarting the sidecar restores health and ordinary API calls.
- [ ] Reboot the computer in the middle of a sync. The weekly soak kills the backend hard in the middle of its work and checks that the restarted one leaves a sound database and a complete mirror; a reboot adds only the machine itself.
- [ ] The next start goes through SQLite WAL recovery and the application continues.
- [ ] A damaged DB (`mail.db` or the WAL) — the application starts into a readable error state, not a silent crash. The backend half is covered by [DatabaseRecoveryTest](src/test/java/org/voxrox/mailbackend/core/config/DatabaseRecoveryTest.java): a file that is not a database and one with damaged pages both stop the start before Flyway, as exit 65, with nothing written. By hand only the shell half: the boot error view says the database is damaged, at once and without restarts.
- [ ] Restore from the backup `db/mail.db.backup-pre-v*` (the pre-migration snapshot) — after replacing the DB with the backup the app starts and the data matches the snapshot. The same test follows OPERATIONS.md "Damaged database" step by step on a real file, so this needs a hand only when that procedure changes.
- [ ] Disk full during a sync — the sync fails in a controlled way (a readable error, no DB corruption) and continues once space is freed. The weekly soak does this on a small tmpfs: the backend stays up and healthy while the disk is full, and the database and the mirror are sound at the end.

## 7. Diagnostics

- [ ] `npm run release:scan-logs` (from `frontend/`) over the installation's logs: every ERROR and WARN group it lists is explained or has an issue. It reads the rotated `.gz` files as well, which a `Select-String` over `mail.log.*` silently does not.
- [ ] The same scan reports no CRITICAL audit record and no leak — no unmasked address or Message-ID, no token, not the session API key; it exits 1 on any of them.
- [ ] Generate the dump with **Stáhnout diagnostiku** in Settings → About (or `/api/internal/diagnostic-dump`).
- [ ] The ZIP contains `manifest.json`, `summary.json`, `accounts.json`, `folder-sync-states.json`, `message-counts.json`, `runtime.json`, `threads.txt` and `logs/` with `mail.log`, `mail-frontend.log` and `audit.log`; `manifest.json` lists every log file of the installation as `complete`.
- [ ] The ZIP, its `logs/` included, contains no full email addresses, OAuth tokens, internal API key or message content. Folder names, account names and paths are expected: the logs go in as they are on disk. Checked by machine twice — [DiagnosticDumpPrivacyIT](src/test/java/org/voxrox/mailbackend/core/diagnostic/DiagnosticDumpPrivacyIT.java) on synced mail under `mvn verify`, and `tauri:smoke:sidecar` on the packaged sidecar in the signed build — so by hand this is reading the dump of a real installation once, and running `npm run release:scan-logs -- --logs <unpacked>/logs` over its `logs/`.
- [ ] On a start that fails (the damaged DB of §6 is one), the error screen offers **Uložit logy**; it saves `voxrox-mail-logs-<UTC time>.zip` to Downloads with `logs/` and `about.txt`, the screen reader announces the file's name, and `logs/mail-frontend.log` in it holds the `Sidecar stderr:` and `Sidecar exited on its own:` lines of that start.

## 8. Long run

**Gate (proportionate for v0.1.0):** run the app with sync enabled across two windows — a first hour that fits in the same sitting as §3–§7, and an overnight stretch that only wall-clock time can buy — and run the log-scan gate over both. **A deep JFR + JDK Mission Control analysis (lock contention) is an optional post-release deep-dive** — do it on a real performance complaint or a suspected leak, not as a blocker of the first release.

**Why it is split, measured 2026-09-10.** The length was never about the application's own timers. Sync runs on a five-minute interval and the UID enumeration hourly, so what those exercise is bound by how many cycles pass, not by how long the clock runs. `reclaim` — the expensive maintenance pass, a WAL checkpoint plus a threshold-gated VACUUM — is scheduled at the same interval as the soak itself (`mail.client.db.reclaim-interval`, 24 h as configured today, after a 30-minute initial delay), so a 24 h run exercises it **exactly once**, at the half-hour mark, and no more than a one-hour run would; its second pass falls past the end of the run. What the long stretch actually buys is the machine's daily cycle — sleep and wake, a network change, a scheduled antivirus pass, an OAuth access token expiring while the app is up. That is why the second window is "overnight" rather than a number, and why the checks that need minutes no longer queue behind the ones that need a night. Before this split the section was one undifferentiated 24 h block, and it had never been performed once.

### 8.1 First hour — the same sitting as §3–§7

- [ ] Start the application with sync enabled and leave it running.
- [ ] Check that the IMAP pool does not wrongly recycle dead connections.
- [ ] An OAuth access token expires and is refreshed while the application keeps running. §4 covers the revoke → re-login cycle and the refresh across a restart; neither exercises an expiry under load.
- [ ] The first `reclaim` pass (half an hour in) completes without stalling the UI or leaving the database locked — the only time this pass runs, whatever the length of the soak.
- [ ] Log-scan gate after every smoke and long run: `npm run release:scan-logs -- --since <start of the run>`, and either explain every group it lists or open an issue — a silent error path is exactly the class of bug from the 2026-06 review.

### 8.2 Overnight — what only wall-clock time buys

**Decided 2026-09-13: this is no longer a manual gate before publishing, and automation replaces it.** A manual overnight run before every publish is unusual, and this one had never once been performed: it held the publish back by a night for what the paragraph above says the length buys — the machine's daily cycle, not the application's timers. What replaces it, built 2026-09-17: deterministic tests for what the night was meant to cover — [SyncConnectionFaultGreenMailIT](src/test/java/org/voxrox/mailbackend/feature/mail/service/SyncConnectionFaultGreenMailIT.java) (connections dead after a sleep, a server that cannot be reached, a network that goes quiet) and [OAuthTokenExpiryGreenMailIT](src/test/java/org/voxrox/mailbackend/feature/mail/service/OAuthTokenExpiryGreenMailIT.java) (an access token the server stops accepting, a refresh token that was revoked), both in every `mvn verify` — and the weekly [soak.yml](../.github/workflows/soak.yml), whose [SyncSoakIT](src/test/java/org/voxrox/mailbackend/feature/mail/service/SyncSoakIT.java) runs the packaged backend for half an hour with shortened intervals, pauses it with `SIGSTOP`, kills and restarts it and fills its disk, and then checks the database, the mirror against the server, the heap, the WAL and the log signals listed below. Run it by hand with `mvn -Psoak verify -Dsoak.duration=PT10M` from `backend/`. The daily cycle on real machines is then observed on the beta, through the diagnostic dumps testers send. **For v0.1.0 this section does not run and goes into §9 as an accepted risk**: the audience is the closed beta, and a defect found after publishing is repaired through the updater. The items below stay as the list that automation has to cover.

- [ ] The application is still running in the morning, having crossed at least one sleep/wake of the machine.
- [ ] Check the memory footprint.
- [ ] Check the growth of the SQLite DB/WAL.
- [ ] Check that repeated syncs do not create duplicate messages.
- [ ] A passive log-watch for the transient hiccup **D** (`failed to create new store connection`) — wrapped in a bounded retry+backoff since #78, with the transient classified by [TransientMailErrors.java](src/main/java/org/voxrox/mailbackend/feature/mail/service/TransientMailErrors.java). `npm run release:scan-logs` sorts `logs\mail.log` and its rotated files into the three signals:
  - **Healthy:** `WARN` "Transient IMAP error during folder sync … reconnecting and retrying", or "… during folder listing …" for the listing a pass starts with ([MailSyncService.java](src/main/java/org/voxrox/mailbackend/feature/mail/service/MailSyncService.java)) followed by recovery on the next attempt — a couple per day is expected noise, just record the count.
  - **Escalate (should be ~0):** `ERROR` "Folder sync … still failing after N transient-retry attempt(s)", or "Folder listing … still failing after …" ([MailSyncService.java](src/main/java/org/voxrox/mailbackend/feature/mail/service/MailSyncService.java)) = the retry budget is exhausted → investigate the cause / raise `mail.client.retry.*`.
  - **Investigate the classifier:** `ERROR` "Critical error during folder sync … failed to create new store connection", or "Account sync … failed" with that text in its stack trace ([MailSyncService.java](src/main/java/org/voxrox/mailbackend/feature/mail/service/MailSyncService.java)) should no longer appear for a transient cause; if it does, `TransientMailErrors` missed it → extend the classifier.
  - On escalation, record the dimensions: does it cluster after sleep/wake or a network change? which provider/folder? was recovery confirmed on the next cycle?

### Post-release deep-dive (optional, not a release blocker)

- [ ] Run with JFR: `-XX:StartFlightRecording=duration=24h,filename=soak.jfr,settings=profile` (for the sidecar, add it to `--java-options` in the package script; for a dev run, to `JAVA_TOOL_OPTIONS`).
- [ ] Evaluate `soak.jfr` in JDK Mission Control: lock contention (Java Monitor Blocked / Park) on `accountLocks`/`refreshLocks`, exception counts, thread growth (executor leaks).
- [ ] Take a thread dump at the end of the run (`jcmd <pid> Thread.print`) — no orphaned/parked threads outside the known pools.

## 8a. Docs & web sync

- [ ] `npm run check` green — this includes the doc-claims lint (stack versions and stale phrases in README/CONTRIBUTING vs `pom.xml`/`package.json`/`.nvmrc`).
- [ ] The version date on <https://voxrox.org/privacy/> (both CS and EN) matches `PRIVACY.md` / `PRIVACY.en.md` in the repo.
- [ ] The page <https://voxrox.org/support/> matches `SECURITY.md` (supported versions, timelines, vulnerability scope).
- [ ] `frontend/END_USER_README.md` matches the version being released (features, the state of the OAuth providers, the installer name), and its verification steps match `docs/VERIFYING_THE_INSTALLER.md`, their English copy.
- [ ] The third-party inventories and the bundled `NOTICE.txt` match the real dependency tree: from `frontend/` run `npm run regen:licenses:all` and inspect `git diff`. **The regen itself belongs before Section 1** (see the note there): `NOTICE.txt` ships inside the installer, so anything found here invalidates an already-built candidate instead of being fixed in place. **At most a single changed line is acceptable — `Generated:` in `NOTICE.txt`.** That one carries the run date, so it appears only when the previous regen fell on a different day; two regens on the same day leave the tree completely clean, which is also fine. Discard that line. Anything else (a component, a version, a count) means the files have diverged from the tree since the last regen — and `NOTICE.txt` is bundled into the installer, so the user would get a list that does not match what is in the package. Half of this is watched continuously. `npm run check:notice`, part of `npm run check` and so of the pre-push gate and CI, fails while `NOTICE.txt` and the three committed inventories do not name the same components, compared by name and version per ecosystem: an inventory regenerated without the notice fails it, and so does a notice rendered from a stale SBOM. It reads only committed files, so it reads no `node_modules` and gives the same answer on every platform. Dependabot regenerates nothing, so on a dependency PR the regeneration is the maintainer's commit on its branch, and that commit renders the notice too (`npm run regen:sbom:all && npm run regen:notice`, or `regen:licenses:all`) and commits it with the inventory. The other half is not watched: an inventory nobody regenerated after a bump stays as it was, the check stays green with it, and this item is the first place that shows. **The comparison holds only against a regen taken on the same platform.** The npm half comes from `license-checker --production` in [regen-third-party-licenses.mjs](../frontend/scripts/regen-third-party-licenses.mjs), which walks the installed `node_modules` rather than the lockfile, so a package npm declines to install here is simply absent from the file. Measured 2026-09-10: five packages under the optional, platform-gated `*-wasm32-wasi` bindings (`@emnapi/core`, `@emnapi/runtime`, `@emnapi/wasi-threads`, `@napi-rs/wasm-runtime`, `@tybys/wasm-util`) left the inventory while `package-lock.json` did not change at all. Regenerate on the platform the release is built on -- for this repo the Windows runner -- and read a difference of that shape as the platform rather than as drift.
- [ ] The status badge on <https://voxrox.org> ("Stabilní verze" since 2026-11-19) matches the reality of the release.
- [ ] GitHub repo metadata: description + Website (`https://voxrox.org`) filled in; the Releases page contains a published release (not just a draft).

## 8b. Permanent rules from the release publish onward (review #170)

Timed process bombs from the 2026-07-17 review (issue #170). The first two items are not one-off checks — on the day the first release is published they become permanent rules.

- [ ] **The V1 migration is frozen on publish day.** The pre-release rule "edit `V1__init.sql` in place + reset the dev DB" ends with the first installed release. Every further schema change = a new `V2+` migration. `application.properties` does not disable Flyway validation (default `validate-on-migrate=true`) — an installation with a recorded V1 checksum would, after an update carrying an edited V1, fail on `Migration checksum mismatch` and the sidecar would not start (it surfaces as a mysterious startup crash at the user's end).
  - The rule is watched by the build gate `FlywayBaselineChecksumTest` (which pins the Flyway checksum of V1). **Until the release has shipped, updating the constant `PINNED_V1_CHECKSUM` is a legitimate part of editing the baseline; after publishing, changing that constant is always a bug.** The specific action on publish day: none — the test is already armed, it just must not be re-pinned from then on.
  - If it happens anyway, startup fails with the audit event `db_migration_altered_after_apply` and a message that explicitly says restoring from a backup will not help; the procedure is roll-forward, see OPERATIONS.md "Update troubleshooting".
- [ ] **Every published release = a full signed build.** The stable channel reads `releases/latest/download/latest.json` (`frontend/src-tauri/tauri.conf.json`) and the signed workflow turns on `VITE_ENABLE_AUTO_UPDATE_CHECK=1`, so **anything** published in the repo becomes "latest" and every installation that has not turned the startup check off in Settings → About checks it on every start. A release published without `latest.json` + `.sig` (a tag with notes, say) = an update-check error on every start of every installation. Keep notes, partial builds and the like as a **draft** or a **prerelease** (the `releases/latest` redirect skips prereleases — see OPERATIONS.md "Release channels").
- [ ] **Review of temporary pins and exceptions** (on every release, and on every bump of the affected dependency, check the removal conditions):
  - the security overrides in `backend/pom.xml` `<properties>`: **two today**. `sqlite-jdbc.version` 3.55.0.0 over the 3.53.4.0 Spring Boot 4.2.0 manages, for the ten SQLite library CVEs that 3.54.0 fixes (#856): **remove** once Boot's BOM manages the version set there or a later one. `tomcat.version` 11.0.30 over the 11.0.27 Spring Boot 4.2.0 manages, for CVE-2026-118028 (#1175): **remove** with the bump to Spring Boot 4.2.1, which manages 11.0.30. The comment beside each says so. The three before them, Tomcat (CVE-2026-66299) and the Jackson 3 and Jackson 2 boms (five advisories of 2026-10-05), went away on 2026-10-27 with Spring Boot 4.1.2, which manages Tomcat 11.0.27, `jackson-bom` 3.1.7 and `jackson-2-bom` 2.21.7 (#789). A new one carries its removal condition in a comment beside it.
  - The temporary `cargo audit` exceptions are **not in `vuln-scan.yml`** but in [.cargo/audit.toml](../frontend/src-tauri/.cargo/audit.toml); the job `Tauri cargo audit (RustSec)` runs with `working-directory: frontend/src-tauri` and `cargo audit` picks that file up from there by itself — anyone looking for them in the workflow finds nothing. **One temporary vulnerability exception today:** `RUSTSEC-2026-0724`, zbus 5, Linux-only and not in the Windows build (#1241). **Remove** once no Tauri plugin asks for zbus 5 or a fixed 5.x is out, and before any release for Linux; the comment beside it says how to check. Both quick-xml entries (`RUSTSEC-2026-0194`, `RUSTSEC-2026-0195`) fell away on 2026-09-08 through an upgrade, not through another acceptance — `plist` 1.10.1 pulls quick-xml 0.42.0. The review also asks whether a new temporary exception has appeared; the rest of the file is permanently accepted unmaintained/unsound entries with their own justifications.
  - The `overrides` in [frontend/package.json](../frontend/package.json) carry no comment (JSON has none), so their removal conditions live here. A pin left alone does not stay harmless: it drifts into a vulnerable range (`js-yaml`, `postcss` and `brace-expansion` have each done so), or holds a library below what its consumer requires (`undici` 7.x forced under jsdom's `^8.9.0`). Without a security reason a pin is not bumped — an advisory is the reason, a review is not. Re-checked 2026-11-02, every condition below still unmet:
    - `js-yaml` — the one load-bearing override: `@redocly/openapi-core` 1.x asks for exactly `4.1.1`, so without it npm installs the vulnerable version, and js-yaml 5.x is not an option (redocly 1.x uses `JSON_SCHEMA.extend()` and `types.*`, which 5.x lacks). **Remove** once `openapi-typescript` moves to redocly 2.x; today it depends on `@redocly/openapi-core ^1.34.6`.
    - `openapi-typescript` → `typescript: $typescript` — its peer range is `typescript ^5.x` and the repo is on TypeScript 6. **Remove** once `openapi-typescript` accepts TypeScript 6.
    - `runed` → `@sveltejs/kit: $@sveltejs/kit` — `runed` before 0.38 declares an optional peer `@sveltejs/kit ^2.21.0`, so npm refuses Kit 3; only the subpath `runed/kit` touches Kit and the app does not use it. **Remove** once both `bits-ui` and `svelte-toolbelt` take `runed` >= 0.38; both still ask for `^0.35.1`.
    - `esbuild` — pushes the package above its consumer's range (`svelte-i18n` wants `esbuild ^0.19.2`). **Keep**; on every bump of `svelte-i18n` check that the override is still needed and still works.
  - The `ignore` entries in [.github/dependabot.yml](../.github/dependabot.yml) each carry their reason and their removal condition in a comment beside them. The temporary ones hold majors: TypeScript 7, until typescript-eslint, svelte-check and SvelteKit admit it in their peer ranges (#925; until then an `@dependabot ignore` command on #147 held it, out of sight), and `@formatjs/icu-messageformat-parser` 3, until svelte-i18n brings a 3.x for `check:i18n` to parse with. The three Windows crates in the cargo block are not temporary: they move with Tauri, by hand.

## 9. Release decision

```text
Blockers:

Known issues:

Approved:
```

---

## Appendix — candidate sheet

One sheet per release candidate, for the sections above. It is a record, not an
argument: one line per section with the result and where the evidence is (a
run URL, a report, a log), plus the findings. Why a section was re-taken, and
anything else that explains a tick, belongs in the commit that records it. A
sheet that a re-cut replaces is deleted rather than kept below the new one; the
git history holds it, a finding it still carried moves to the new sheet, and a
section the new sheet carries from it names it on the line.

**The candidate is the tag, not a commit on `main`.** A tick recorded against a
branch commit goes stale as soon as anything merges; a tag cannot move, so
nothing merged later invalidates it. One window stays open because the process
needs it: §0–§2 run on the cut branch, before its squash merge makes the commit
that gets tagged, so nothing else merges until the tag exists (RELEASE_PROCESS
step 2). The object id table is what lets
`npm run release:status` (from `frontend/`) tell whether the sheet still
describes `main` and the tag; it reads the newest sheet, its object id rows,
its `- [x] **§N**` lines and the tag each sheet's heading names, so keep
those four shapes.

**A manual section carries when what it rests on has not moved.** A stable
candidate re-takes by hand only what changed. A beta's sheet ticks none of §3
to §8 (RELEASE_PROCESS step 1): the maintainer takes them during
development and at the latest on the beta, and the pull requests record those
passes as `Heard by the maintainer: …`, or as `Accepted by the maintainer: …`
where the maintainer accepts what stands in for a pass not taken. So a stable
candidate that promotes a
beta carries each section from the beta: from the newest sheet whose tag is a
prerelease of this version, when none of the section's inputs in the table
below moved between that sheet's object ids and this sheet's, which are the
tag's. Its line then says it was carried from the beta and names the beta's
sheet, which with the pull requests' notes is the record of the passes; what
that sheet's §9 named as not yet seen or heard is heard before publishing, on
the beta or on this candidate. A stable candidate with no beta of its version
carries each section from the last sheet that ticked it, on the same
comparison, and its line says it was carried from the `YYYY-MM-DD` sheet and
why the carry holds, as §3a on the 2026-10-19 sheet does. §3b never carries
from the beta, which proves nothing about the updater by existing; it carries
from the last sheet that ticked it. When an input moved, the
section is re-taken: the items the moved paths can reach are taken on this
candidate, and the line says what it carried for the rest. Carrying a section
whose inputs moved is the maintainer's decision, written on the line as one.
What never carries: §0 to §2, the signed build and Release Candidate Smoke,
which run on every candidate; §9, the decision on this candidate; and the
update smoke vN-1 → vN in §3a, since every release is a new pair of versions.
An input outside the repository is not in the table and is the line's to state:
§4 carries only while the OAuth clients and the Azure registration are the ones
the earlier sheet signed in with. **No section carries from a sheet more than 90
days older than this one**, whatever its inputs did: the WebView2 runtime,
Windows, the screen readers and the providers move without moving any input,
so a carry that never expired would vouch for a pass taken on a world that is
gone (docs/DECISIONS.md, "A manual section carries for 90 days at most"). Until 2026-10-20 a re-cut discarded §3 to
§8.1 whole, and v0.1.0 went through ten cuts that way, each re-taking the same
items by hand.

How the table is read, by `npm run release:status` and by hand:

- An input is compared by object id, as `check:audits` compares an audit with
  its `Code paths`. The earlier side is read under that sheet's own object id
  rows (`<tree id>:<path>`), which needs neither the commit it was taken on nor
  a tag a re-cut has moved since. So an input has to lie under one of the rows;
  one that does not cannot be compared, and its section is re-taken.
- A path ending in `#key` compares only that key of a JSON file, dot-separated.
  In a `Cargo.lock` the key is a crate's name and what is compared is the
  version the lock holds for it, so §3b moves with `tauri-plugin-updater` and
  not with every other crate a dependency update touches. In a `pom.xml` the
  key `parent` is the parent's version, Spring Boot and every library its BOM
  manages, and any other key a property of `<properties>`, such as
  `jsoup.version`.
  That names `tauri.conf.json`, the lockfile and the pom without the version
  `npm run bump:version` writes: no input names a file the bump writes whole, so
  a version bump alone moves nothing. A promotion moves nothing since its beta
  unless a change that ships was merged after it, and release tooling such as
  `frontend/scripts` lies under no input.
- An input that moved only in comments and layout has not moved, in the
  languages `check:audits` reads exactly (Java, TypeScript, JavaScript,
  `.properties`; `frontend/scripts/lib/comment-only-objects.mjs` holds the rule
  for both). The report names such a path, "changed only in comments, not
  counted", so the line can say why it carried. Anything else, a Svelte or Rust
  file included, is compared byte for byte.
- An audit document stands for its `Code paths` as `main` has them, so a path
  that joins the audit joins the section.
- A test that sits beside the code under a frontend path moves that path as
  code does. A carry over a change that touched only tests is the maintainer's
  decision like any other.

`release:status` finds the beta a stable tag promotes among the sheets on
`main` and compares every open section but §3b against it; for §3b, and on a
stable tag no beta was cut for, it walks the checklist's history on `main` for
the last sheet that ticked each open section. It reports "carry from" the beta
or the sheet, or "re-take" with the inputs that moved. It reads this table by its header and the backticked
tokens of each row, so keep both shapes. A section the table does not name is
taken on every candidate.

| section | rests on                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                         |
| ------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------ |
| §3      | `frontend/src-tauri/windows`, `frontend/src-tauri/tauri.conf.json#bundle`, `frontend/package-lock.json#packages.node_modules/@tauri-apps/cli`, `frontend/src-tauri/src/lib.rs`, `frontend/src-tauri/src/main.rs`, `frontend/src-tauri/src/webview_defaults.rs`, `backend/scripts/package-sidecar-windows.ps1`, `backend/scripts/generate-aot-cache-windows.ps1`, `frontend/src/lib/bootstrap.ts`, `frontend/src/lib/backend`, `frontend/src/lib/components/boot`, `frontend/src-tauri/Cargo.lock#tauri`, `frontend/src-tauri/Cargo.lock#wry`, `frontend/src-tauri/Cargo.lock#webview2-com`                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                       |
| §3a     | `frontend/src-tauri/windows`, `frontend/src-tauri/tauri.conf.json#bundle`, `frontend/package-lock.json#packages.node_modules/@tauri-apps/cli`, `frontend/src-tauri/src/update_preference.rs`, `frontend/src/lib/stores/updateStartupCheck.ts`, `frontend/src/lib/components/settings/AboutSettings.svelte`                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                       |
| §3b     | `frontend/src-tauri/tauri.conf.json#plugins.updater`, `frontend/src-tauri/Cargo.lock#tauri-plugin-updater`, `frontend/src-tauri/src/lib.rs`, `frontend/src/lib/updates.ts`, `frontend/src/lib/stores/updateChannel.ts`                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                           |
| §4      | `docs/OAUTH_AUDIT.md`, `backend/src/main/resources/application.properties`, `backend/src/main/java/org/voxrox/mailbackend/feature/account`, `frontend/src/lib/accounts`, `frontend/src/lib/components/AccountForm.svelte`, `frontend/src/lib/components/account-form`, `frontend/src/routes/settings/accounts`, `backend/pom.xml#parent`                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                         |
| §5      | `docs/IMAP_SMTP_AUDIT.md`, `docs/CONTENT_RENDERING_AUDIT.md`, `backend/src/main/java/org/voxrox/mailbackend/feature/mail`, `backend/src/main/java/org/voxrox/mailbackend/feature/contact`, `frontend/src/routes`, `frontend/src/lib/components`, `frontend/src/lib/mail`, `frontend/src/lib/compose`, `frontend/src/lib/contacts`, `frontend/src/lib/stores`, `frontend/src/lib/shortcuts`, `frontend/src/lib/commands`, `frontend/src/lib/i18n`, `frontend/src/lib/updates.ts`, `frontend/src/lib/tray.ts`, `frontend/src-tauri/src/tray.rs`, `frontend/package-lock.json#packages.node_modules/svelte`, `frontend/package-lock.json#packages.node_modules/@sveltejs/kit`, `frontend/package-lock.json#packages.node_modules/bits-ui`, `frontend/src-tauri/Cargo.lock#tauri`, `frontend/src-tauri/Cargo.lock#wry`, `frontend/src-tauri/Cargo.lock#webview2-com`, `frontend/src-tauri/Cargo.lock#tauri-plugin-notification`, `frontend/package-lock.json#packages.node_modules/@tauri-apps/api`, `backend/pom.xml#parent`, `backend/pom.xml#jsoup.version`, `backend/pom.xml#commonmark.version` |
| §6      | `frontend/src/lib/backend`, `frontend/src/lib/bootstrap.ts`, `frontend/src/lib/components/boot`, `frontend/src-tauri/src/lib.rs`, `backend/scripts/package-sidecar-windows.ps1`, `backend/src/main/java/org/voxrox/mailbackend/core/lifecycle`, `backend/src/main/java/org/voxrox/mailbackend/core/config/DatabaseConfig.java`, `backend/src/main/java/org/voxrox/mailbackend/core/backup`, `frontend/src-tauri/Cargo.lock#tauri`, `frontend/src-tauri/Cargo.lock#tauri-plugin-shell`, `frontend/src-tauri/Cargo.lock#tauri-plugin-single-instance`, `backend/pom.xml#parent`, `backend/pom.xml#sqlite-jdbc.version`                                                                                                                                                                                                                                                                                                                                                                                                                                                                             |
| §7      | `backend/src/main/java/org/voxrox/mailbackend/core/diagnostic`, `backend/src/main/java/org/voxrox/mailbackend/util/LogMasker.java`, `backend/src/main/resources/logback-spring.xml`, `frontend/src-tauri/src/logs.rs`, `frontend/src-tauri/src/redact.rs`, `frontend/src/lib/logs.ts`, `frontend/src/lib/components/boot`, `frontend/src/lib/components/settings/AboutSettings.svelte`, `frontend/src-tauri/Cargo.lock#zip`                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                      |
| §8      | `docs/IMAP_SMTP_AUDIT.md`, `docs/OAUTH_AUDIT.md`, `backend/src/main/java/org/voxrox/mailbackend/core/maintenance`, `backend/pom.xml#parent`                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                      |

Each row is what the section's by-hand items can see break. §3 is the
installer, the shell's start and the sidecar it packages, since Release
Candidate Smoke covers the rest of a first start on every build; §3a is the
installer's pages and the update-check answer it leaves behind; §3b is the
updater's configuration, its plugin and the code that checks, downloads and
hands over, `lib.rs` whole since that code lives there; §4 is the OAuth
audit's scope with the registrations of `application.properties`, and the
account form; §5 is the mail backend and the whole UI with the three packages a
screen reader pass rests on; §6 and §7 are the sidecar's supervision, its
recovery and its logs; §8 is the sync and the token refresh under load, and the
`reclaim` pass. A directory moves with anything added under it, so a new file
inside one needs no row of its own.

The libraries are rows too, since a dependency update moves no source file.
`tauri`, `wry` and `webview2-com` are the window and the WebView2 that hosts
the UI, so they reach the shell's start, every screen-reader pass and the
sidecar the shell supervises. `backend/pom.xml#parent` is Spring Boot, with the
mail, security and database libraries it manages, so it reaches every backend
section; `jsoup` and `commonmark` are the message HTML and plain text a §5 pass
reads, `sqlite-jdbc` the database §6 recovers, and `zip` the diagnostics archive
of §7. Until 2026-11-11 no row named a library but `bits-ui`, `svelte`,
SvelteKit and the updater plugin, and a Spring Boot or Tauri update carried
every section.

The skeleton of a new sheet is in [RELEASE_PROCESS.md](../docs/RELEASE_PROCESS.md)
"Templates", next to the commands that fill its object id table.

### Candidate 2026-12-25 — tag `v0.2.3` (see the object ids below)

```text
Platform:  Windows 11 Pro x64, the desktop (§0–§2)
Tester:    machine half automated; §3–§9 are the maintainer's
```

| path                         | object id      |
| ---------------------------- | -------------- |
| `backend/src`                | `399ae6aa7e48` |
| `backend/pom.xml`            | `b1cff9d8f5a0` |
| `backend/scripts`            | `01e462f97b09` |
| `frontend/src`               | `47512a3f42d2` |
| `frontend/src-tauri`         | `7431eeaebec0` |
| `frontend/package.json`      | `e58e957c10f6` |
| `frontend/package-lock.json` | `55314885ab89` |

- [x] **§0 Version** — `npm run bump:version 0.2.3` and `npm run check:versions` OK on all seven files.
- [x] **§1 Backend build** — `clean verify` on the tree this cut tags, the version already bumped: 0 failures and 0 errors on surefire and failsafe; the two skips are `MailSyncQresyncDovecotIT` and `FlagWriteOutageDovecotIT` without Docker, which CI runs. SpotBugs reports no bug instance. `mail-backend-0.2.3.jar` produced. Sidecar packaged by `npm run sidecar:rebuild:windows` with `--allow-placeholder-oauth`, so this local image signs nobody in with Google or Microsoft; the signed build bakes the client values in from its own secrets and checks them. The image holds the application jar and 106 libraries in `lib\`, started to ready from a copy outside `target\`, and the packaged sidecar smoke passed, the delete inside the trash included. `regen:licenses:all` after `npm ci`, on the built jar, changed only the `Generated:` line of `NOTICE.txt`, which is not committed. The run without a system JDK is taken on the installed candidate.
- [x] **§2 Frontend automation** — on the same tree, after `npm ci`: `generate:api` (no drift in `schema.d.ts`), `check:i18n`, `build`, `test:unit`, and `test:e2e`, the functional project and then the a11y suite, all passed with no flake and no re-run. Playwright 1.66.0 ran on Chromium revision 1259, the one CI installs.
- [x] **§3 Fresh install** — carried from the `v0.2.3-beta.2` sheet of 2026-12-24: `release:status` reports it carrying, as nothing it rests on moved since that sheet, and this installer is that beta's code under a new version. The record of the passes is that sheet and the `Heard by the maintainer: …` and `Accepted by the maintainer: …` notes of the pull requests it shipped. Machine half on this build: Release Candidate Smoke [51667061582](https://github.com/TheVoxRox/mail/actions/runs/51667061582), a fresh install on a clean runner.
- [x] **§3a Installer behaviour** — carried from the `v0.2.3-beta.2` sheet of 2026-12-24: nothing it rests on moved since that sheet. The update smoke vN-1 → vN is green in [51667061582](https://github.com/TheVoxRox/mail/actions/runs/51667061582): the published `v0.2.2` over its running installation, schema 4 before and 5 after.
- [x] **§3b Updater** — carried from the 2026-12-24 sheet, which records the update of the desktop's installation to 0.2.3-beta.2 through the updater and the build it came from: `release:status` reports it carrying. The update code of 0.2.3-beta.2 does its first update when an installation of it on the beta channel takes this release, once it is published.
- [x] **§4 Account flows** — carried from the `v0.2.3-beta.2` sheet of 2026-12-24: nothing it rests on moved since that sheet. The OAuth clients and the Azure registration are those the beta used: the Outlook.com account's access token refreshed on it through 2026-12-24.
- [x] **§5 Mail workflows** — carried from the `v0.2.3-beta.2` sheet of 2026-12-24: `release:status` names `frontend/src-tauri/tauri.conf.json` as moved, and its only change since that sheet is the top-level `version` that `bump:version` writes (`git diff v0.2.3-beta.2 v0.2.3 -- frontend/src-tauri/tauri.conf.json`), so nothing is re-taken. The file became an input when the content rendering audit took it into its `Code paths`. What that sheet's §9 named as not yet seen or heard is answered in its findings.
- [x] **§6 Sidecar lifecycle** — carried from the `v0.2.3-beta.2` sheet of 2026-12-24: nothing it rests on moved since that sheet. Machine half on this build: Release Candidate Smoke [51667061582](https://github.com/TheVoxRox/mail/actions/runs/51667061582).
- [x] **§7 Diagnostics** — carried from the `v0.2.3-beta.2` sheet of 2026-12-24: nothing it rests on moved since that sheet. The logs of the installed beta were scanned on 2026-12-24 with no leak.
- [x] **§8 Long run** — carried from the `v0.2.3-beta.2` sheet of 2026-12-24: nothing it rests on moved since that sheet. §8.2 is the weekly soak, last green on 2026-12-19: [50471014234](https://github.com/TheVoxRox/mail/actions/runs/50471014234).
- [x] **§9** — Blockers: none open. Known issues, as in `CHANGELOG.md` and `docs/release-notes/v0.2.3.md`: four named for the first time, a move or a delete reported as done without being made (B1-32, Low), keyboard focus lost when mail arrives in a folder that was just emptied, NVDA announcing the start twice (#1167), and the sheets a long message leaves empty in print; and the six of 0.2.3-beta.2: three on printing (a print started with the window out of sight or longer than about twenty sheets; the last line of large text at a display scale of 125 to 175 percent; a table wider than the paper); Gmail only for accounts on the test list; the transient IMAP connection failure; and a hostile server that can still run the service out of memory when two such accounts sync at once, with the sync of an account paused after three restarts in a row. §3 to §8 carry from the `v0.2.3-beta.2` sheet of 2026-12-24, §3b with them, which that sheet records as taken. What that sheet's §9 named as not yet seen or heard is answered in its findings of 2026-12-24: heard on the installed beta, the message body and a held Delete (#1184 to #1186), Ctrl+. and Ctrl+, (#1178), Ctrl+M (#1147), the palette right after the start (#1202) and the start-up with JAWS (#1166, #1168); printing through the application's dialog, into PDF and not on paper (#1188, #1190, #1196, #1198); the logs scanned with no leak (#1181, #1182); and accepted without a pass, the message about a refused move (#1201) and the error screen after a stalled start (#1171). Gmail's half minute was not taken on an installed build, which has no Gmail account; it rests on the development build of 2026-12-16 (#1135). Machine half: the signed build [51665685621](https://github.com/TheVoxRox/mail/actions/runs/51665685621) and Release Candidate Smoke [51667061582](https://github.com/TheVoxRox/mail/actions/runs/51667061582) on it, both green on 2026-12-24. The scheduled vulnerability scan of 2026-12-24 is green ([51571745881](https://github.com/TheVoxRox/mail/actions/runs/51571745881)). §8a: `npm run check` green; `PRIVACY.md`, `PRIVACY.en.md`, `SECURITY.md` and `END_USER_README.md` did not change since `v0.2.3-beta.2`, and voxrox.org carries both halves of the policy in the version of 2026-12-19, as here. §8b: no new temporary pin or exception since `v0.2.3-beta.2`. Approved: the maintainer, 2026-12-24, by merging #1210, a day before the date this sheet was named after at the cut.

Findings:

- **This cut takes what merged since `v0.2.3-beta.2` (`56514c8`): release records and
  audits only,** #1204, #1206 and #1208. None of it ships.
  `git diff --stat v0.2.3-beta.2 origin/main -- . ':(exclude)*.md' ':(exclude)frontend/scripts'`
  lists `docs/audit-freshness.json` alone. Against the beta tag the shipped paths
  moved only in the version, with `backend/src` and `backend/scripts` keeping their
  object ids: the installer this tag builds is the beta's code under a new version.
- **Four known issues are named for the first time,** all older than the last beta:
  a move or a delete reported as done without being made (B1-32,
  Low, IMAP/SMTP audit 2.24, in every release since `v0.2.2-beta.2`), and keyboard
  focus lost when mail arrives in a folder that was just emptied, whose fixes, #1207
  and #1205, wait for the next version, so that this installer stays the beta's code;
  and two from the hands-on test of the beta, NVDA announcing the start twice (#1167)
  and the sheets a long message leaves empty in print. Neither has a fix yet.
- **No audit stands on acknowledged drift.** The independent pass on `main` (#1206)
  cleared the ledger.
- **The installation of `v0.2.3-beta.2` on the desktop took this release through its
  updater on 2026-12-25**, after publishing: the first update that beta's own update code
  carried out, which the §3b line names. `mail-frontend.log` records "Sidecar stopped as
  asked" at 17:55:35 UTC, the hand-over to the installer, and the shell starting again at
  17:55:43 UTC. `audit.log` records, in local time, `app_started` for `0.2.3-beta.2` at
  18:54:35 and for `0.2.3` at 18:55:48, with `dbSchemaVersion=5` and the V1 to V5
  checksums unchanged: no migration ran and no backup was due. Windows lists the
  application as 0.2.3. The first sync after the start completed in every folder it covers
  of both accounts, one Seznam and one Outlook.com, with no message downloaded again, and
  neither account asked for a new sign-in. `npm run release:scan-logs` reports no leak,
  and the log since the update holds no WARN and no ERROR; it covers twelve minutes, after
  which the application was closed. The maintainer reports the update in order.

### Candidate 2026-12-24 — tag `v0.2.3-beta.2` (see the object ids below)

```text
Platform:  Windows 11 Pro x64, the desktop (§0–§2)
Tester:    machine half automated; §3–§9 are the maintainer's
```

| path                         | object id      |
| ---------------------------- | -------------- |
| `backend/src`                | `399ae6aa7e48` |
| `backend/pom.xml`            | `51bac1285be6` |
| `backend/scripts`            | `01e462f97b09` |
| `frontend/src`               | `05bba6692d80` |
| `frontend/src-tauri`         | `6d5ffc7c6ed1` |
| `frontend/package.json`      | `efe6d13dd34a` |
| `frontend/package-lock.json` | `8e2be999edd4` |

- [x] **§0 Version** — `npm run bump:version 0.2.3-beta.2` and `npm run check:versions` OK on all seven files.
- [x] **§1 Backend build** — `clean verify` on the tree this cut tags, the version already bumped: 0 failures and 0 errors on surefire and failsafe; the two skips are `MailSyncQresyncDovecotIT` and `FlagWriteOutageDovecotIT` without Docker, which CI runs. SpotBugs reports no bug instance. `mail-backend-0.2.3-beta.2.jar` produced. Sidecar packaged by `npm run sidecar:rebuild:windows` with `--allow-placeholder-oauth`, so this local image signs nobody in with Google or Microsoft; the signed build bakes the client values in from its own secrets and checks them. The packaged sidecar smoke passed. `regen:licenses:all` after `npm ci`, on the built jar, changed only the `Generated:` line of `NOTICE.txt`, which is not committed. The run without a system JDK is taken on the installed candidate.
- [x] **§2 Frontend automation** — on the same tree, after `npm ci`: `generate:api` (no drift in `schema.d.ts`), `check:i18n`, `build`, `test:unit`, and `test:e2e`, the functional project and then the a11y suite, all passed with no flake and no re-run. Playwright 1.66.0 ran on Chromium revision 1259, the one CI installs.
- [ ] **§3 Fresh install**
- [ ] **§3a Installer behaviour**
- [x] **§3b Updater** — taken on 2026-12-24, after publishing, on the desktop: the installed application found this release on the beta channel, downloaded it, accepted its signature and handed over to the installer. The first finding of 2026-12-24 below holds the records and says which build it came from. The update code this release ships does its first update on the next one.
- [ ] **§4 Account flows**
- [ ] **§5 Mail workflows**
- [ ] **§6 Sidecar lifecycle**
- [ ] **§7 Diagnostics**
- [ ] **§8 Long run**
- [x] **§9** — Blockers: none open. Known issues, as in `CHANGELOG.md` and `docs/release-notes/v0.2.3-beta.2.md`: the six of 0.2.3-beta.1, none new. Three on printing (a print started with the window out of sight or longer than about twenty sheets; the last line of large text at a display scale of 125 to 175 percent; a table wider than the paper); Gmail only for accounts on the test list; the transient IMAP connection failure; and a hostile server that can still run the service out of memory when two such accounts sync at once, with the sync of an account paused after three restarts in a row. This beta takes no manual section: §3 to §8 stay unticked, and §3b is taken once it is published. Heard or accepted by the maintainer during development: what the 2026-12-23 sheet lists, nothing since. Not yet seen or heard, new here: the message about a refused move after the trash or the junk folder is emptied, which no real mail server, installed app or screen reader has shown (#1201), and the command palette opened right after the start, in an installed app and with a screen reader (#1202). Still open from the 2026-12-23 sheet: the message body in an installed build, that is its keys, links and **Načíst obrázky**, and a held Delete (#1184 to #1186); printing through the system dialog, on paper and from an installed build (#1188, #1190, #1196, #1198); a screen-reader pass of Ctrl+. and Ctrl+, (#1178); Ctrl+M in an installed build (#1147); the start-up with JAWS (#1166, #1168); Gmail's half minute in an installed build (#1135); the error screen after a start that stalls once the service is up, covered by unit tests only (#1171); and the masked logs of an installed app (#1181, #1182). Machine half: the signed build [51560186944](https://github.com/TheVoxRox/mail/actions/runs/51560186944) from the tag, and Release Candidate Smoke [51562586315](https://github.com/TheVoxRox/mail/actions/runs/51562586315), green on a fresh install and on the update from the published `v0.2.2` over its running installation, which reports "Backend 0.2.2 with schema 4 before, 0.2.3-beta.2 with schema 5 after". The draft is a prerelease carrying the installer, `.sig`, `.sha256` and `latest.json`; the installer is built from `56514c8` on `refs/tags/v0.2.3-beta.2` by its build provenance, and `npm run release:status` reads `latest.json` as consistent. The last scheduled vulnerability scan is the one of 2026-12-23, green ([51316413981](https://github.com/TheVoxRox/mail/actions/runs/51316413981)); no dependency changed since. §8a: `npm run check` green; `PRIVACY.md`, `PRIVACY.en.md`, `SECURITY.md` and `END_USER_README.md` did not change since `v0.2.3-beta.1`. §8b: no new temporary pin or exception since `v0.2.3-beta.1`. Approved: the maintainer, 2026-12-24, by merging #1204.

Findings:

- **This cut takes what merged since `v0.2.3-beta.1` (`4a39bf0`),** #1191 and #1200
  to #1202. What ships: emptying the trash or the junk folder leaves a message whose
  move out of it the server refused, and says so (#1201), and the command palette
  keeps its selection in view when its list grows (#1202). The rest is a workflow
  and release records.
- **No migration.** `v0.2.3-beta.1` carries `V5__Idle_watch_crash_guard`, so it is
  frozen; an installation from 0.2.2 or older runs it here.
- **§3b does not carry**, for the reason on the 2026-12-23 sheet: `lib.rs` moved
  since the last sheet that ticked it, and no installation is recorded as having
  taken `v0.2.3-beta.1` through its updater. It is taken after publishing, from an
  installation of that beta.
- **Two audits stand on acknowledged drift**, both from #1201: the IMAP/SMTP audit
  (2.23, four acknowledgements) and the API surface audit (one). An independent pass
  confirmed the fix (IMAP/SMTP audit 2.22); the message was reworded after it, and
  that rewording had no pass of its own.
- **Not seen in an installed build**, still open from the 2026-12-23 sheet: the
  message body's keys, links and images, and printing.
- **An installation on the desktop took this release through its updater on
  2026-12-24**, after publishing, and it was not `v0.2.3-beta.1`, the previous beta
  this item asked for. The installation called itself 0.2.2 and already had schema 5,
  which the published 0.2.2 does not have: a build of `main` from 21 December, before
  the version moved. No installation is recorded as having run beta.1.
  `mail-frontend.log` records "Sidecar stopped as asked" at 11:00:13 UTC, the
  hand-over to the installer, and the shell starting again at 11:00:21 UTC.
  `audit.log` records, in local time, `app_started` for `0.2.2` at 11:58:53 and for
  `0.2.3-beta.2` at 12:00:26, with `dbSchemaVersion=5` and the V1 to V5 checksums
  unchanged: no migration ran. The update from the published 0.2.2, with the migration
  to schema 5, is Release Candidate Smoke's (§9). The maintainer reports the update in
  order.
- **The installed beta was tried by hand on 2026-12-24**, on the desktop, with NVDA and
  its speech viewer read along, on the real mailboxes, one Seznam and one Outlook.com.
  What §9 named as not yet seen or heard:
  - **The message body** (#1184 to #1186): a link opened in the browser, **Načíst
    obrázky** loaded the images and said so, Escape went back to the message's row, and
    a held Delete moved one message to the trash, one `mail_trash` in `audit.log`.
  - **Ctrl+. and Ctrl+,** (#1178): each opened the neighbouring message and NVDA said
    its subject, also when pressed with the reading cursor in the body. At the
    first message Ctrl+, says there is no previous one. The end of the list was not
    tried.
  - **Printing** (#1188, #1190, #1196, #1198): through the application's print dialog
    into PDF, read page by page: one open message on four pages and two ticked ones on
    six, no text missing. Ctrl+P opens the dialog, and with nothing to print it says
    so. Nothing was printed on paper.
  - **Ctrl+M** (#1147): the start and the end of the sync are announced.
  - **The palette right after the start** (#1202): End read the last of 23 commands, the
    arrows went both ways, and Escape gave focus back. The accounts had loaded by then,
    so the list growing under the selection was not met.
  - **The start-up with JAWS** (#1166, #1168): the Inbox is announced once, with no
    address.
  - **The logs** (#1181, #1182): `npm run release:scan-logs` over everything since the
    update reports no leak, no ERROR and no CRITICAL audit record. Of its 111 WARN
    lines, 92 come from two dropped connections, at 13:00 and 16:20 local time, one line per
    message of the folder being read; the next pass recovered from both. The rest are
    connections the servers closed, the Outlook.com one with its token each hour, and
    one sync asked for while another ran.
- **Accepted by the maintainer without a pass**, 2026-12-24: the message about a refused
  move after the trash or the junk folder is emptied (#1201), which no real server here
  refuses, and the error screen after a start that stalls once the service is up
  (#1171). Automated tests stand in for both.
- **Gmail's half minute was not taken** (#1135): the installed application has no Gmail
  account. It was measured on a development build on 2026-12-16, and the announcement
  of new mail was heard on the installed application with Outlook.com on 2026-12-21.
- **Found on the way, none a blocker:**
  - With NVDA the start reads the page's address and announces the Inbox twice, on both
    starts read that day, though the switch of #1168 is on in the running application.
    So #1167 is not fixed for every start.
  - With the reading cursor in the body, Ctrl+. and Ctrl+, make NVDA read the window's
    title and the word for an unknown object after the subject.
  - A long message leaves most of its first sheet empty, and a long ticked one a second
    sheet too. The content rendering audit has it as Low, but no release has named it
    as a known issue.
  - The bar about blocked images prints with its two buttons.

### Candidate 2026-12-23 — tag `v0.2.3-beta.1` (see the object ids below)

```text
Platform:  Windows 11 Pro x64, the desktop (§0–§2)
Tester:    machine half automated; §3–§9 are the maintainer's
```

| path                         | object id      |
| ---------------------------- | -------------- |
| `backend/src`                | `49b049432b95` |
| `backend/pom.xml`            | `286ac8e14142` |
| `backend/scripts`            | `01e462f97b09` |
| `frontend/src`               | `bb5004018bbc` |
| `frontend/src-tauri`         | `33b75a8c96d2` |
| `frontend/package.json`      | `6fae3f3a3ddb` |
| `frontend/package-lock.json` | `c1d5176df90d` |

- [x] **§0 Version** — `npm run bump:version 0.2.3-beta.1` and `npm run check:versions` OK on all seven files.
- [x] **§1 Backend build** — `clean verify` on the tree this cut tags, the version already bumped: 0 failures and 0 errors on surefire and failsafe; the two skips are `MailSyncQresyncDovecotIT` and `FlagWriteOutageDovecotIT` without Docker, which CI runs. SpotBugs reports no bug instance. `mail-backend-0.2.3-beta.1.jar` produced. Sidecar packaged by `npm run sidecar:rebuild:windows` with `--allow-placeholder-oauth`, so this local image carries no OAuth client values and signs nobody in with Google or Microsoft; the signed build bakes them in from its own secrets and checks them. The image holds the application jar and 106 libraries in `lib\`, started to ready from a copy outside `target\`, and the packaged sidecar smoke passed, the delete inside the trash included. `regen:licenses:all` after `npm ci`, on the built jar, changed nothing. The run without a system JDK is taken on the installed candidate.
- [x] **§2 Frontend automation** — on the same tree, after `npm ci`: `generate:api` (no drift in `schema.d.ts`), `check:i18n`, `build`, `test:unit`, and `test:e2e`, the functional project and then the a11y suite, all passed with no flake and no re-run. Playwright 1.66.0 ran on Chromium revision 1259, the one CI installs.
- [ ] **§3 Fresh install**
- [ ] **§3a Installer behaviour**
- [ ] **§3b Updater**
- [ ] **§4 Account flows**
- [ ] **§5 Mail workflows**
- [ ] **§6 Sidecar lifecycle**
- [ ] **§7 Diagnostics**
- [ ] **§8 Long run**
- [x] **§9** — Blockers: none open. Known issues, as in `CHANGELOG.md` and `docs/release-notes/v0.2.3-beta.1.md`: three on printing, named for the first time (a print started with the window out of sight or longer than about twenty sheets; the last line of large text at a display scale of 125 to 175 percent; a table wider than the paper), and the three of 0.2.2 that remain: Gmail only for accounts on the test list; the transient IMAP connection failure; and a hostile server that can still run the service out of memory when two such accounts sync at once, with the sync of an account paused after three restarts in a row. This beta takes no manual section: §3 to §8 stay unticked, and §3b is taken once it is published. Heard or accepted by the maintainer during development, each with its note on the pull request: new Inbox mail announced over IDLE in the installed app, with Outlook.com (#1133, #1135); the retry of a connection closed at folder open, accepted (#1141); the report sent from its own form (#1144); Ctrl+M in the dev app (#1147); the command palette (#1149, #1152, #1161); the installer, its upgrade over an installed release and the uninstaller (#1155, #1165); and the start-up said once (#1166). Not yet seen or heard, from "Not verified" notes no `Heard by the maintainer: …` or `Accepted by the maintainer: …` note answers: the message body in an installed build, that is its keys, links and **Načíst obrázky**, and a held Delete (#1184 to #1186); printing through the system dialog, on paper and from an installed build (#1188, #1190, #1196, #1198); a screen-reader pass of Ctrl+. and Ctrl+, (#1178); Ctrl+M in an installed build (#1147); the start-up with JAWS (#1166, #1168); Gmail's half minute in an installed build (#1135); the error screen after a start that stalls once the service is up, covered by unit tests only (#1171); and the masked logs of an installed app (#1181, #1182). Machine half: the signed build [51330474321](https://github.com/TheVoxRox/mail/actions/runs/51330474321) from the tag, and Release Candidate Smoke [51333318934](https://github.com/TheVoxRox/mail/actions/runs/51333318934), green on a fresh install and on the update from the published `v0.2.2` over its running installation, which reports "Backend 0.2.2 with schema 4 before, 0.2.3-beta.1 with schema 5 after", so V5 ran, on the packaged sidecar with Tomcat 11.0.30 (#1176). The draft is a prerelease carrying the installer, `.sig`, `.sha256` and `latest.json`; the installer is built from `4a39bf0` on `refs/tags/v0.2.3-beta.1` by its build provenance, and `npm run release:status` reads `latest.json` as consistent. The scheduled vulnerability scan of 2026-12-23 passed ([51316413981](https://github.com/TheVoxRox/mail/actions/runs/51316413981)). §8a: `npm run check` green; `PRIVACY.md` and `PRIVACY.en.md` changed since `v0.2.2`, and voxrox.org carries their version of 2026-12-19 in both languages; `SECURITY.md` did not change; `END_USER_README.md` matches this version. §8b: one new temporary pin since `v0.2.2`, `tomcat.version` in `backend/pom.xml`, with its removal condition beside it (#1176); `backend/dependency-check-suppressions.xml`, `frontend/npm-audit-accepted.json`, `frontend/src-tauri/.cargo/audit.toml` and `.github/dependabot.yml` are unchanged. Approved: the maintainer, 2026-12-23, by merging #1200.

Findings:

- **This cut takes everything merged since `v0.2.2` (`1fae317`),** #1131 to
  #1193, and #1196 to #1199. What ships: new Inbox mail watched over IMAP IDLE, with
  the migration
  `V5__Idle_watch_crash_guard` (#1133, #1140 to #1142, #1179); the first message
  into a folder that was empty announced (#1134); the headers of the synced
  folders filled in the background, so search finds older mail (#1137); no
  second copy in Sent on Outlook (#1146); addresses and URL queries kept out of
  the logs (#1181, #1182); **Napište nám** sending by itself (#1144); **Ctrl+M**
  (#1147) and **Ctrl+.** with **Ctrl+,** (#1178); the palette's focus and
  announcements (#1149, #1152, #1157, #1161); the start-up said once and a
  stalled one ended (#1166, #1168, #1171); the installer's Cancel, confirm page
  and empty folder (#1165); keys, links and remote images inside a message body
  in an installed app, without cookies or error reports to an image's server,
  and a held Delete deleting one message (#1184 to #1186); messages
  printed whole, ticked or open (#1188, #1190, #1196, #1198); and Tauri 2.13.1,
  Svelte 5.61, SvelteKit 3.5.3,
  bits-ui 2.24.1, Tomcat 11.0.30 and SQLite 3.55.0 (#1154 to #1158, #1176). The
  rest is release records, audits, tests and workflows.
- **§3b does not carry.** `frontend/src-tauri/src/lib.rs`, which the updater
  rests on, moved in #1168 and #1186, and the shell to Tauri 2.13.1. It is taken
  after publishing, as RELEASE_PROCESS step 5 says: an installation on the beta
  channel takes this release through its updater.
- **Not seen in an installed build.** The app's own content policy, which broke
  the message body in every release up to `v0.2.2`, is applied only there. The
  fixes were measured in WebView2 outside the app and under the policy in the
  end-to-end tests; no installation has run them (#1184 to #1186, #1188, #1190,
  #1196, #1198).
- **The print fixes of #1196 and #1198 came after the first cut of this sheet**, on
  the maintainer's decision. They touch the frontend and `tauri.conf.json`, so §2 was
  run again on the tree with them; the backend paths kept their object ids, so §1
  stands. The pass over #1196 (#1197) found it lost the last lines of ordinary text;
  #1198 fixes that, and the pass over it (#1199, content rendering audit 2.23)
  confirmed it. A print started while the window is out of sight, a message over
  about twenty sheets, the last line of large text at a display scale of 125 to
  175 percent and a table wider than the paper can still be cut; the changelog's
  known issues name all four. The blank body of a ticked message, named there
  before, came from how the prints were measured and is no longer listed: the real
  print preview had the body in 37 of 37.
- **The tag freezes `V5__Idle_watch_crash_guard`.** No tag carries it yet, so it
  is free to change until this one exists; after it, a change to its columns is
  a `V6` (`check:migrations`).
- **The scheduled vulnerability scan is green**, the run of 2026-12-23 on `main`
  ([51316413981](https://github.com/TheVoxRox/mail/actions/runs/51316413981)). The
  one before it was red on Tomcat 11.0.27, CVE-2026-118028, which #1176 moved to
  11.0.30 (#1175).
- **`npm audit` reports one moderate advisory**, GHSA-67xj-gfww-g738 in
  `postcss-selector-parser`, which only `eslint-plugin-svelte` pulls in; nothing
  the app ships carries it, and `npm run audit:ci` passes below high.
- **The privacy policy changed since `v0.2.2`**, to the version of 2026-12-19,
  and voxrox.org carries that version in both languages.

### Candidate 2026-12-15 — tag `v0.2.2` (see the object ids below)

```text
Platform:  Windows 11 Pro x64, the desktop (§0–§2)
Tester:    machine half automated; §3–§9 are the maintainer's
```

| path                         | object id      |
| ---------------------------- | -------------- |
| `backend/src`                | `61b2dce064a8` |
| `backend/pom.xml`            | `b3b488e8571f` |
| `backend/scripts`            | `01e462f97b09` |
| `frontend/src`               | `330fbf42ed51` |
| `frontend/src-tauri`         | `46ca86ccc233` |
| `frontend/package.json`      | `6a3d58181aec` |
| `frontend/package-lock.json` | `2d1834cb913d` |

- [x] **§0 Version** — `npm run bump:version 0.2.2` and `npm run check:versions` OK on all seven files.
- [x] **§1 Backend build** — `clean verify` on the tree this cut tags, the version already bumped: 0 failures and 0 errors on surefire and failsafe; the two skips are `MailSyncQresyncDovecotIT` and `FlagWriteOutageDovecotIT` without Docker, which CI runs. SpotBugs reports no bug instance. `mail-backend-0.2.2.jar` produced. Sidecar packaged by `npm run sidecar:rebuild:windows` with the OAuth values from `backend/.env`: the application jar and 106 libraries in `lib\`, as in 0.2.2-beta.3, "All 3 OAuth client values baked into the launcher; no placeholder", all 10 JVM options present in the launcher, "A copy of the image outside target\ started to ready and exited", and the packaged sidecar smoke passed, the delete inside the trash included. `regen:licenses:all` after `npm ci`, before this section, changed nothing. The run without a system JDK is taken on the installed candidate.
- [x] **§2 Frontend automation** — on the same tree, after `npm ci`: `generate:api` (no drift in `schema.d.ts`), `check:i18n`, `build`, `test:unit`, and `test:e2e`, the functional project and then the a11y suite, all passed with no flake and no re-run. Playwright 1.65.2 ran on Chromium revision 1255, the one CI installs.
- [x] **§3 Fresh install** — carried from the `v0.2.2-beta.3` sheet of 2026-12-14: `release:status` reports it carrying, as nothing it rests on moved since that sheet, and this installer is that beta's code under a new version. The record of the passes is that sheet and the `Heard by the maintainer: …` and `Accepted by the maintainer: …` notes of the pull requests it shipped. Machine half on this build: Release Candidate Smoke [49386235902](https://github.com/TheVoxRox/mail/actions/runs/49386235902), a fresh install on a clean runner.
- [x] **§3a Installer behaviour** — carried from the `v0.2.2-beta.3` sheet of 2026-12-14: nothing it rests on moved since that sheet. The update smoke vN-1 → vN passed in the same run [49386235902](https://github.com/TheVoxRox/mail/actions/runs/49386235902), from the published `v0.2.1` over its running installation.
- [x] **§3b Updater** — carried from the 2026-12-14 sheet, which carried it from the 2026-12-08 sheet and records the update of the desktop's installation from 0.2.2-beta.2 to 0.2.2-beta.3 through the updater (#1127): `release:status` reports it carrying, as nothing it rests on moved but the version in `tauri.conf.json`. An installation of 0.2.2-beta.3 on the beta channel takes this release through the updater once it is published, as a check of the channel rather than of the updater.
- [x] **§4 Account flows** — carried from the `v0.2.2-beta.3` sheet of 2026-12-14: nothing it rests on moved since that sheet. The OAuth clients and the Azure registration are those the 0.2.2 betas signed in with: a Microsoft sign-in through the browser in the installed `v0.2.2-beta.2` (#1011, 2026-12-14), and the Outlook.com account's token refresh after the update to 0.2.2-beta.3 (the 2026-12-14 sheet's last finding).
- [x] **§5 Mail workflows** — carried from the `v0.2.2-beta.3` sheet of 2026-12-14: nothing it rests on moved since that sheet. The screen-reader passes of the pull requests it shipped are noted on each; what that sheet's §9 named as not yet heard has been answered since (§9 below).
- [x] **§6 Sidecar lifecycle** — carried from the `v0.2.2-beta.3` sheet of 2026-12-14: nothing it rests on moved since that sheet. Machine half on this build: Release Candidate Smoke [49386235902](https://github.com/TheVoxRox/mail/actions/runs/49386235902).
- [x] **§7 Diagnostics** — carried from the `v0.2.2-beta.3` sheet of 2026-12-14: nothing it rests on moved since that sheet.
- [x] **§8 Long run** — carried from the `v0.2.2-beta.3` sheet of 2026-12-14: nothing it rests on moved since that sheet. §8.2 is the weekly soak, last green on 2026-12-12 ([49011727663](https://github.com/TheVoxRox/mail/actions/runs/49011727663)).
- [x] **§9** — Blockers: none open. Known issues, as in `CHANGELOG.md` and `docs/release-notes/v0.2.2.md`, are the three of 0.2.2-beta.3: Gmail only for accounts on the test list; the transient IMAP connection failure; and a hostile server that can still run the service out of memory when two such accounts sync at once, with the sync of an account paused after three restarts in a row. §3 to §8 carry from the `v0.2.2-beta.3` sheet of 2026-12-14, §3b with them. What that sheet's §9 named as not yet seen or heard was answered on 2026-12-14, each with its note on the pull request: the installer with JAWS on the desktop at a display scaling of 125%, through a fresh install, an upgrade over an installed release and an uninstall, as `Heard by the maintainer: …` on #1091; and a first start on a Windows display language other than Czech or English as `Accepted by the maintainer: …` on #1018, with the language detection tests in `frontend/src/lib/i18n/index.test.ts` standing in for it. Nothing is left not seen or heard. 0.2.2-beta.3 had been on the beta channel for a day when this sheet was cut (the finding below). Machine half: the signed build [49383291747](https://github.com/TheVoxRox/mail/actions/runs/49383291747) from the tag, and Release Candidate Smoke [49386235902](https://github.com/TheVoxRox/mail/actions/runs/49386235902), green on a fresh install and on the update from the published `v0.2.1` over its running installation. The draft is a stable release, not a prerelease, carrying the installer, `.sig`, `.sha256` and `latest.json`; the installer is built from `1fae317` on `refs/tags/v0.2.2` by its build provenance, and `npm run release:status` reads `latest.json` as consistent. The scheduled vulnerability scan of 2026-12-14 passed ([49382661067](https://github.com/TheVoxRox/mail/actions/runs/49382661067)). §8a: `npm run check` green; `PRIVACY.md`, `PRIVACY.en.md` and `SECURITY.md` did not change since `v0.2.2-beta.3`, and voxrox.org carries the policy of 2026-11-24 in both languages, the version in the repository; `END_USER_README.md` gained signed and encrypted mail in #1126 and matches this version. §8b: no new pin or exception since `v0.2.2-beta.3`: `backend/pom.xml` moved only in the version and in `greenmail.version`, a test-scope dependency, `frontend/package.json` only in the version, and `backend/dependency-check-suppressions.xml`, `frontend/npm-audit-accepted.json`, `frontend/src-tauri/.cargo/audit.toml` and `.github/dependabot.yml` did not change. Approved: the maintainer, 2026-12-15, by merging #1131.

Findings:

- **`regen:licenses:all` after `npm ci` changed nothing**, not even the
  `Generated:` line of `NOTICE.txt`: the inventories and the notice match the
  tree.
- **This cut takes everything merged since `v0.2.2-beta.3` (`1021c0a`):**
  #1126, the beta's release decision and notes; #1123, GreenMail 2.1.17 for
  the integration tests; #1124, `actions/setup-node` 7.2.0 in the workflows;
  and #1127, the record of the beta's update. None of it ships.
  `git diff --stat v0.2.2-beta.3 origin/main -- . ':(exclude)*.md' ':(exclude)frontend/scripts'`
  lists six workflows, `docs/audit-freshness.json`, `backend/pom.xml`, whose
  one change is `greenmail.version`, a test-scope dependency, and
  `ImapStartTlsRequiredGreenMailIT` under `backend/src/test`. Against the beta
  tag the shipped paths moved only in the version, with
  `backend/src/main` and `backend/scripts` keeping their object ids: the
  installer this tag builds is the beta's code under a new version.
- **0.2.2-beta.3 was published on 2026-12-14 at 09:17 UTC**, the day before
  this sheet, so the beta channel has carried it for a day. The run the sheets
  record is the maintainer's installation on the desktop, which the updater
  took to it that morning (the 2026-12-14 sheet's last finding).
- **CI on the cut pull request passed on its second attempt.** The first,
  [49379983263](https://github.com/TheVoxRox/mail/actions/runs/49379983263)
  attempt 1, failed Backend build at "Package JAR": Maven Central answered
  `spring-boot-starter-parent:pom:4.2.0` with status 429. A re-run of that job
  alone passed, and CI on `main` for the tag commit passed on its first
  attempt.
- **The installation of `v0.2.2-beta.3` on the beta channel, on the desktop,
  took this release through its updater on 2026-12-15**, after publishing:
  the check of the channel the §3b line names. `mail-frontend.log` records
  "Sidecar stopped as asked" at 05:22:41 UTC, the hand-over to the installer,
  and the shell starting again at 05:22:49 UTC. `audit.log` records, in local
  time, `app_started` for `0.2.2-beta.3` at 06:21:28 and for `0.2.2` at
  06:22:54, with `previousAppVersion=0.2.2-beta.3`, `dbSchemaVersion=4` and
  the V1 to V4 checksums unchanged: no migration ran and no backup was
  written, as a promotion with no change to the code expects. The Outlook.com
  account's access token refreshed with no new sign-in, the Seznam and the
  Outlook.com account each completed six syncs after the start, and
  `npm run release:scan-logs -- --since 2026-12-15T05:21:00Z` reports no
  ERROR, no WARN, no CRITICAL audit record and no leak.

### Candidate 2026-12-14 — tag `v0.2.2-beta.3` (see the object ids below)

```text
Platform:  Windows 11 Pro x64, the desktop (§0–§2)
Tester:    machine half automated; §3–§9 are the maintainer's
```

| path                         | object id      |
| ---------------------------- | -------------- |
| `backend/src`                | `4b2c61c5a483` |
| `backend/pom.xml`            | `6b8a998522a7` |
| `backend/scripts`            | `01e462f97b09` |
| `frontend/src`               | `0ffaafbf0af8` |
| `frontend/src-tauri`         | `4e2437550899` |
| `frontend/package.json`      | `c5d5b43e422f` |
| `frontend/package-lock.json` | `127d4e75d47a` |

- [x] **§0 Version** — `npm run bump:version 0.2.2-beta.3` and `npm run check:versions` OK on all seven files.
- [x] **§1 Backend build** — `clean verify` on the tree this cut tags, the version already bumped: 0 failures and 0 errors on surefire and failsafe; the two skips are `MailSyncQresyncDovecotIT` and `FlagWriteOutageDovecotIT` without Docker, which CI runs. SpotBugs reports no bug instance. `mail-backend-0.2.2-beta.3.jar` produced. Sidecar packaged by `npm run sidecar:rebuild:windows` with the OAuth values from `backend/.env`: the application jar and 106 libraries in `lib\`, as in 0.2.2-beta.2, "All 3 OAuth client values baked into the launcher; no placeholder", all 10 JVM options present in the launcher, "A copy of the image outside target\ started to ready and exited", and the packaged sidecar smoke passed, the delete inside the trash included. `regen:licenses:all` after `npm ci`, before this section, changed only the `Generated:` line of `NOTICE.txt`. The run without a system JDK is taken on the installed candidate.
- [x] **§2 Frontend automation** — on the same tree, after `npm ci`: `generate:api` (no drift in `schema.d.ts`), `check:i18n`, `build`, `test:unit`, and `test:e2e`, the functional project and then the a11y suite, all passed with no flake and no re-run. Playwright 1.65.2 ran on Chromium revision 1255, the one CI installs.
- [ ] **§3 Fresh install**
- [ ] **§3a Installer behaviour**
- [x] **§3b Updater** — carried from the 2026-12-08 sheet: `npm run release:status` reports that nothing the updater rests on moved since, only the top-level version in `tauri.conf.json`. Neither did the installer the updater hands over to. The update job of Release Candidate Smoke [49247051008](https://github.com/TheVoxRox/mail/actions/runs/49247051008) took a running installation of `v0.2.1` to this build, green: "Backend 0.2.1 with schema 2 before, 0.2.2-beta.3 with schema 4 after".
- [ ] **§4 Account flows**
- [ ] **§5 Mail workflows**
- [ ] **§6 Sidecar lifecycle**
- [ ] **§7 Diagnostics**
- [ ] **§8 Long run**
- [x] **§9** — Blockers: none open. Known issues, as in `CHANGELOG.md` and `docs/release-notes/v0.2.2-beta.3.md`: the three of 0.2.2-beta.1 that remain: Gmail only for accounts on the test list; the transient IMAP connection failure; and a hostile server that can still run the service out of memory when two such accounts sync at once, with the sync of an account paused after three restarts in a row. The conversation view's Delete on a list row, a known issue of 0.2.2-beta.2, is fixed in this release (#1095, #1093 closed). This beta takes no manual section: §3 to §8 stay unticked, and §3b carries. Heard by the maintainer during development, each with its note on the pull request: Delete and Backspace on conversation rows and in search results (#1095), the notice for a draft the app cannot show and the focus on the way to it (#1101, #1102), the focus and reading fixes of the conversation view and the search results (#1109 to #1111, #1113, #1115 to #1117), and an open message following a change another client made to it (#1118). Of what the 2026-12-08 sheet left open, Ctrl+Q and Ctrl+U on a list row with a screen reader and in the running app (#1074, 2026-12-09) and a Microsoft sign-in through the browser on Spring Boot 4.2.0, in the installed `v0.2.2-beta.2` (#1011, 2026-12-14) have been answered since. Not yet seen or heard, from "Not verified" notes no `Heard by the maintainer: …` or `Accepted by the maintainer: …` note answers: the installer with JAWS and at a display scaling other than 100% (#1091), and a first start on a Windows display language other than Czech or English (#1018). The audit passes of #1099 and #1119 built no app; the F6 they read from the code was heard with NVDA on #1101, as the content-rendering audit records at 2.7. #1098 carries no note either way: its header sentence for signed mail is covered by e2e on every screen that opens the S/MIME fixture, and `V4__Message_protection` ran in the smoke's update above and in `MessageProtectionMigrationTest`, but no installation has yet run it over a mailbox holding signed mail; the maintainer's, on the update, is the first. The shell's fs and HTTP plugins moved (#1120), and no CI job builds the app: the smoke's two jobs are the only runs of this build so far. Machine half: the signed build [49244868553](https://github.com/TheVoxRox/mail/actions/runs/49244868553) from the tag, and Release Candidate Smoke [49247051008](https://github.com/TheVoxRox/mail/actions/runs/49247051008), green on a fresh install and on the update from the published `v0.2.1` over its running installation. The draft is a prerelease carrying the installer, `.sig`, `.sha256` and `latest.json`; the installer is built from `1021c0a` on `refs/tags/v0.2.2-beta.3` by its build provenance, and `npm run release:status` reads `latest.json` as consistent. The last completed scheduled vulnerability scan, 2026-12-11, passed. §8a: `npm run check` green; `PRIVACY.md`, `PRIVACY.en.md` and `SECURITY.md` did not change since 0.2.2-beta.2, so voxrox.org needs no resync; `END_USER_README.md` lacked signed and encrypted mail (#1098) and gains it in this pull request, and otherwise matches. §8b: no new temporary exception since 0.2.2-beta.2: `backend/dependency-check-suppressions.xml`, `frontend/npm-audit-accepted.json`, `frontend/src-tauri/.cargo/audit.toml` and `.github/dependabot.yml` are unchanged, and the exceptions they carry keep their removal conditions. Approved: the maintainer, 2026-12-14, by merging #1126.

Findings:

- **`regen:licenses:all` after `npm ci` changed only the `Generated:` line of
  `NOTICE.txt`**, which is not committed: the inventories and the notice match
  the tree. On the final tree, after #1120, it changed nothing.
- **The cut was first prepared on `bb659efe` and rebased over the two
  dependency pull requests that arrived the same morning**, which the
  maintainer chose to land first (#1121, then #1120). They move only the
  frontend's packages and two of the shell's crates: the backend's object ids
  above are those §1 ran on, so §1 and the sidecar stand, and §2 ran again on
  the final tree. #1120 moved the npm and crate halves of the Tauri fs and
  http plugins together, and a local `npm run tauri:build` on its lockfile
  built the app. Three later Dependabot pull requests are left out, none of
  which ships: #1122, the crate half of the same plugins, which #1120 already
  carries; #1123, a test-only GreenMail bump; and #1124, `actions/setup-node`
  for CI.
- **This cut takes everything merged since `v0.2.2-beta.2` (`91fd131`):** #1094
  to #1121. What ships: Delete on a conversation row and Delete and Backspace
  in the search results (#1095); signed mail labelled and an encrypted
  message's body replaced by a sentence, with the migration
  `V4__Message_protection` (#1098); a draft the app cannot show opened as a
  notice, not for editing, and the focus on the way to it (#1101, #1102); the
  npm packages of `NOTICE.txt` named in full (#1103); focus kept in the list
  and in an expanded thread through row actions and reloads, and each thread
  row read by what it is (#1109 to #1111, #1113, #1117); a message read by
  opening it counted on its conversation row (#1115); a reopened message
  checked again behind the kept copy (#1116); a sync that changed only flags
  reported, with the open message following it (#1118); and Svelte 5.60,
  SvelteKit 3.5, bits-ui 2.24, tailwind-merge 3.7.3 and the Tauri fs 2.8 and
  http 2.10 plugins, whose HTTP plugin carries every request to the mail
  service (#1120, #1121). The rest is release records, audits and the e2e
  mock (#1094, #1096, #1099, #1112, #1119).
- **The version stays a patch, 0.2.2-beta.3, by the maintainer's choice of
  2026-12-14**, the third beta of the 0.2.2 cycle, as on the 2026-12-08 sheet.
- **The tag freezes `V4__Message_protection`.** No tag carries it yet, so it
  is free to change until this one exists; after it, a change to
  `message_protection` is a `V5` (`check:migrations`).
- **`npm audit` reports one low advisory**, GHSA-3924-r96c-gp9w in
  `minimatch`, which only development tools pull in (eslint,
  typescript-eslint, openapi-typescript); nothing the app ships carries it,
  and `npm run audit:ci` passes below high.
- **The installation of `v0.2.2-beta.2` on the beta channel, on the desktop,
  took this release through its updater on 2026-12-14**, after publishing: the
  first run of this build outside the smoke, on the HTTP plugin of #1120 that
  carries every request to the mail service, and the first run of
  `V4__Message_protection` over a mailbox holding signed mail.
  `mail-frontend.log` records "Sidecar stopped as asked" at 10:10:58 UTC, the
  hand-over to the installer, and the shell starting again at 10:11:05 UTC.
  `audit.log` records, in local time, `app_started` for `0.2.2-beta.2` at
  11:09:18, `db_backup_created` for `mail.db.backup-pre-v0.2.2-beta.3` at
  11:11:08, and `app_started` for `0.2.2-beta.3` at 11:11:10 with
  `dbSchemaVersion=4` and `V4:-669769255` beside the unchanged V1 to V3
  checksums: the pre-migration backup was written and the migration applied.
  Read from the database afterwards, without writing to it, the migration
  labelled four messages `SMIME_SIGNED`; no signature file is left among the
  attachments, and no message keeps the paperclip without an attachment,
  three of the four keeping it for attachments of their own. The first two
  syncs after the start completed in every folder of the Seznam and the
  Outlook.com account with no new message, the Outlook.com account's access
  token refreshed with no new sign-in, and `mail.log` holds no warning or
  error since the start. `previousAppVersion` reads `0.2.2-beta.1`, the last
  release that migrated, as on the 2026-12-08 sheet. What this reads is the
  database: no signed message was opened in the app on the update.

### Candidate 2026-12-08 — tag `v0.2.2-beta.2` (see the object ids below)

```text
Platform:  Windows 11 Pro x64, the laptop (§0–§2)
Tester:    machine half automated; §3–§9 are the maintainer's
```

| path                         | object id      |
| ---------------------------- | -------------- |
| `backend/src`                | `dc8e42a12beb` |
| `backend/pom.xml`            | `8f44d1d4f67c` |
| `backend/scripts`            | `01e462f97b09` |
| `frontend/src`               | `820af41b54c7` |
| `frontend/src-tauri`         | `556e82f68be4` |
| `frontend/package.json`      | `2afb11cc8cdc` |
| `frontend/package-lock.json` | `306f99a29b72` |

- [x] **§0 Version** — `npm run bump:version 0.2.2-beta.2` and `npm run check:versions` OK on all seven files.
- [x] **§1 Backend build** — `clean verify` on the tree this cut tags, the version already bumped: 0 failures and 0 errors on surefire and failsafe; the two skips are `MailSyncQresyncDovecotIT` and `FlagWriteOutageDovecotIT` without Docker, which CI runs. SpotBugs reports no bug instance. `mail-backend-0.2.2-beta.2.jar` produced. Sidecar packaged by `npm run sidecar:rebuild:windows` with the OAuth values from `backend/.env`: the application jar and 106 libraries in `lib\`, as in 0.2.2-beta.1, "All 3 OAuth client values baked into the launcher; no placeholder", all 10 JVM options present in the launcher, "A copy of the image outside target\ started to ready and exited", and the packaged sidecar smoke passed, the delete inside the trash included. `regen:licenses:all` after `npm ci`, before this section, changed only the `Generated:` line of `NOTICE.txt`. The run without a system JDK is taken on the installed candidate.
- [x] **§2 Frontend automation** — on the same tree: `generate:api` (no drift in `schema.d.ts`), `check:i18n`, `build`, `test:unit`, and `test:e2e`, the functional project and then the a11y suite, all passed with no flake and no re-run. Playwright 1.65.1 ran on Chromium revision 1255, the one CI installs.
- [ ] **§3 Fresh install**
- [ ] **§3a Installer behaviour**
- [x] **§3b Updater** — carried from the 2026-11-30 sheet: `npm run release:status` reports that nothing the updater rests on moved since, only the top-level version in `tauri.conf.json`. The installer the updater hands over to did move (#1089, #1091), and the update job of Release Candidate Smoke [48048806728](https://github.com/TheVoxRox/mail/actions/runs/48048806728) ran it over a running installation of `v0.2.1`, green.
- [ ] **§4 Account flows**
- [ ] **§5 Mail workflows**
- [ ] **§6 Sidecar lifecycle**
- [ ] **§7 Diagnostics**
- [ ] **§8 Long run**
- [x] **§9** — Blockers: none open. Known issues, as in `CHANGELOG.md` and `docs/release-notes/v0.2.2-beta.2.md`: the conversation view's Delete on a list row, which deletes the message open in the reading pane instead, older than this release (#1093); and the three of 0.2.2-beta.1 that remain: Gmail only for accounts on the test list; the transient IMAP connection failure; and a hostile server that can still run the service out of memory when two such accounts sync at once, with the sync of an account paused after three restarts in a row. This beta takes no manual section: §3 to §8 stay unticked, and §3b carries. Heard or accepted by the maintainer during development, each with its note on the pull request: the Seznam deletes (#1076), emptying the trash and the spam folder on Gmail and Seznam with JAWS, Outlook / Microsoft 365 accepted untried (#1084), the reworked installer's upgrade over 0.2.2-beta.1, uninstall with the data and fresh install with NVDA (#1089), and every page of the installer and the uninstaller with NVDA (#1091). Of what the 2026-11-30 sheet left open, the screen-reader passes of #1021, #1022, #1023 and #1025, the send under `EHLO [127.0.0.1]` (#1034), signing in again from **Účty** (#1050, with Gmail) and a Google sign-in through the browser on Spring Boot 4.2.0 (#1011) have been answered since. Not yet seen or heard, from "Not verified" notes no `Heard by the maintainer: …` or `Accepted by the maintainer: …` note answers: a screen-reader pass of Ctrl+Q and Ctrl+U on a list row, and the keys in the running app (#1074); the installer with JAWS and at a display scaling other than 100% (#1091); a Microsoft sign-in through the browser on Spring Boot 4.2.0 (#1011); and a first start on a Windows display language other than Czech or English (#1018). No updater has yet handed over to the reworked installer outside the smoke. Machine half: the signed build [48046563203](https://github.com/TheVoxRox/mail/actions/runs/48046563203) from the tag, and Release Candidate Smoke [48048806728](https://github.com/TheVoxRox/mail/actions/runs/48048806728), green on a fresh install and on the update from the published `v0.2.1` over its running installation. The draft is a prerelease carrying the installer, `.sig`, `.sha256` and `latest.json`; the installer is built from `91fd131` on `refs/tags/v0.2.2-beta.2` by its build provenance, and `npm run release:status` reads `latest.json` as consistent. The scheduled vulnerability scan of 2026-12-07 failed on its OWASP job ([47842850297](https://github.com/TheVoxRox/mail/actions/runs/47842850297), #1088): Dependency-Check read two unscored DOMPurify advisories in the swagger-ui webjar, which only the `openapi` debug build carries, as CVSS 10.0. #1090 suppresses the two until 2027-02-01 with the reason they do not apply, and the scan dispatched after it passed ([47906272436](https://github.com/TheVoxRox/mail/actions/runs/47906272436)); #1088 closes on the next scheduled pass. §8a: `npm run check` green; `PRIVACY.md`, `PRIVACY.en.md` and `SECURITY.md` did not change since 0.2.2-beta.1, so voxrox.org needs no resync; `END_USER_README.md` gained the line on emptying the trash and the spam folder (#1084) and matches this release. §8b: one new temporary exception, the OWASP suppression in `backend/dependency-check-suppressions.xml`, dated until 2027-02-01 with its removal condition in the file (#1090); `frontend/npm-audit-accepted.json` is still empty, `frontend/src-tauri/.cargo/audit.toml` gained only a re-review note for the serde_json advisories, answered by the upgrade (#1085), the dependabot hold of `@formatjs/icu-messageformat-parser` below 3 keeps its removal condition (#1041), and the `sqlite-jdbc` override stays under its removal condition, Spring Boot 4.2.0 still managing 3.53.4.0. Approved: the maintainer, 2026-12-08, by merging #1094.

Findings:

- **`regen:licenses:all` after `npm ci` changed only the `Generated:` line of
  `NOTICE.txt`**, which is not committed: the inventories and the notice match
  the tree.
- **This cut takes everything merged since `v0.2.2-beta.1` (`69e928f`):** #1063
  to #1091. What ships: a flag change, a move and a delete that wait until the
  mail server carries them out, across a restart, with the first migration
  since V2, `V3__Pending_server_writes` (#1063, #1066, #1070, #1071); a folder
  closed without expunging what another client marked deleted (#1067); the
  sync and a `MOVE` on the account's own connection (#1072); a delete in the
  trash that the AOT sidecar no longer fails (#1073); no `UID EXPUNGE` for a
  message Seznam expunged on `STORE` (#1075); Empty Trash and Empty Spam, with
  a move out of a folder being emptied refused (#1078, #1087); Ctrl+Q and
  Ctrl+U on a list row (#1074); opaque toasts (#1080); serde_json 1.0.157 for
  RUSTSEC-2026-0649 and -0650 (#1085), zip 9.9.0 (#1081) and tailwind-variants
  4.1.0 (#1079); Tauri 2.13.0 with the installer on the bundler's 2.13.0
  template (#1089), and the installer's pages reworked for NVDA (#1091). The
  rest is audits, gates, CI and development tooling.
- **The version stays a patch, 0.2.2-beta.2, by the maintainer's choice of
  2026-12-08**, the second beta of the 0.2.2 cycle that 0.2.2-beta.1 opened.
  Emptying a folder (#1078) and Ctrl+Q and Ctrl+U on a row (#1074) are
  features, as #1014, #1018 and #1019 were on the 2026-11-30 sheet.
- **The tag freezes `V3__Pending_server_writes`.** No tag carries it yet, so it
  is free to change until this one exists; after it, a change to the waiting
  tables is a `V4` (`check:migrations`).
- **The installer is the change with the least run behind it as an update.**
  #1089 ran the reworked installer by hand over an installed 0.2.2-beta.1, and
  #1091 heard every page with NVDA on an isolated build; no updater has yet
  handed over to it. Before publishing, Release Candidate Smoke's update job,
  from 0.2.1 over its running installation, is the only run of it as an
  update.
- **#1074 found a defect older than this release:** in the conversation view,
  Delete on a list row deletes the message open in the reading pane instead of
  the row's, since the row does not claim the key. It is a known issue of this
  beta, followed up in #1093 with the shortcuts page that promises Delete and
  Backspace in search results.
- **The installation of `v0.2.1` on the beta channel, on the laptop, took this
  release through its updater on 2026-12-08**, after publishing: the first
  hand-over of an updater to the installer reworked in #1089 and #1091 outside
  Release Candidate Smoke. `mail-frontend.log` records "Sidecar stopped as
  asked" at 12:05:11 UTC, the hand-over to the installer, and the shell
  starting again at 12:05:26 UTC. `audit.log` records, in local time,
  `app_started` for `0.2.1` at 13:04:27, `db_backup_created` for
  `mail.db.backup-pre-v0.2.2-beta.2` at 13:05:29, and `app_started` for
  `0.2.2-beta.2` at 13:05:32 with `dbSchemaVersion=3` and `V3:-874018788`
  beside the unchanged V1 and V2 checksums: the pre-migration backup was
  written and `V3__Pending_server_writes` applied. The first sync after the
  start completed in every folder of the Seznam account with no new message,
  so the stored mail survived, and the maintainer reports the app working. The Gmail account asked for a new sign-in, but Google had refused
  its refresh token at 13:04:29, under 0.2.1 and before the update: the seven
  days a token lasts while the OAuth app is in Testing, as on 2026-11-30
  (#1050). `previousAppVersion` reads `0.2.1-beta.2` in both `app_started`
  records, not `0.2.1`: it names the newest pre-migration backup, and only a
  release that brings a migration writes one, so it names the last version
  that migrated rather than the one the update came from.

### Candidate 2026-11-30 — tag `v0.2.2-beta.1` (see the object ids below)

```text
Platform:  Windows 11 Pro x64, the laptop (§0–§2)
Tester:    machine half automated; §3–§9 are the maintainer's
```

| path                         | object id      |
| ---------------------------- | -------------- |
| `backend/src`                | `74080001c251` |
| `backend/pom.xml`            | `4d76bcbac03f` |
| `backend/scripts`            | `01e462f97b09` |
| `frontend/src`               | `b1fded793cd8` |
| `frontend/src-tauri`         | `c4d0d7b4ec7a` |
| `frontend/package.json`      | `8b76dec77095` |
| `frontend/package-lock.json` | `e5e57bf47b67` |

- [x] **§0 Version** — `npm run bump:version 0.2.2-beta.1` and `npm run check:versions` OK on all seven files.
- [x] **§1 Backend build** — `clean verify` on the tree this cut tags, the version already bumped: 0 failures and 0 errors on surefire and failsafe; the one skip is `MailSyncQresyncDovecotIT` without Docker, which CI runs. SpotBugs reports no bug instance. `mail-backend-0.2.2-beta.1.jar` produced. Sidecar packaged by `npm run sidecar:rebuild:windows` with the OAuth values from `backend/.env`: the application jar and 106 libraries in `lib\`, one fewer than 0.2.1's since Commons Lang left the jar (#1057), "All 3 OAuth client values baked into the launcher; no placeholder", all 10 JVM options present in the launcher, "A copy of the image outside target\ started to ready and exited", and the packaged sidecar smoke passed. `regen:licenses:all` after `npm ci`, before this section, changed nothing. The run without a system JDK is taken on the installed candidate.
- [x] **§2 Frontend automation** — on the same tree: `generate:api` (no drift in `schema.d.ts`), `check:i18n`, `build`, `test:unit`, and `test:e2e`, the functional project and then the a11y suite, all passed with no flake and no re-run. Playwright 1.65.1 ran on Chromium revision 1255, the one CI installs.
- [ ] **§3 Fresh install**
- [ ] **§3a Installer behaviour**
- [x] **§3b Updater** — taken 2026-11-30 by the maintainer on the desktop, after this prerelease was published (re-take: `lib.rs`, the window's first title, #1021): the installation of `v0.2.1-beta.3` on the beta channel took it through the updater. `mail-frontend.log` records "Sidecar stopped as asked" at 19:52:05 UTC, the hand-over to the installer, and the shell starting again at 19:52:14; `audit.log` records `app_started appVersion=0.2.1-beta.3` at 20:50:27 and `appVersion=0.2.2-beta.1 … previousAppVersion=0.2.1-beta.3` at 20:52:19 local time, on the same database (`dbSchemaVersion=2`, `dbSchemaChecksums=V1:186798017,V2:<none>`). The first sync after the start found no new message in any folder of the account it synced, so the mail stored before the update was still there. An installation of `v0.2.1-beta.3` trusts only `068F68E532BCF6DC` (#829), so the update accepting this build's signature shows it signed with that key.
- [ ] **§4 Account flows**
- [ ] **§5 Mail workflows**
- [ ] **§6 Sidecar lifecycle**
- [ ] **§7 Diagnostics**
- [ ] **§8 Long run**
- [x] **§9** — Blockers: none open. Known issues, as in `CHANGELOG.md` and `docs/release-notes/v0.2.2-beta.1.md`, are the three of 0.2.1 that remain: Gmail only for accounts on the test list; the transient IMAP connection failure; and a hostile server that can still run the service out of memory when two such accounts sync at once, with the sync of an account paused after three restarts in a row. The fourth of 0.2.1, the merge dialog's unavailable **Sloučit kontakty** button (#1007), is fixed by #1010. This beta takes no manual section: §3 to §8 stay unticked, and §3b, which `release:status` reports as a re-take since `lib.rs` moved in the window's first title (#1021), is taken after publishing, from an installation of 0.2.1 on the beta channel. Taken by the maintainer on 2026-11-30 in the dev app, on the sidecar packaged from this tree: a reply and a forward quoting the original under a header in each interface language (#1016), and Outlook and Gmail syncing on Spring Boot 4.2.0 (#1011). #1051's reply met the live Outlook account the same evening (see the findings). Not yet seen or heard, from "Not verified" notes no `Heard by the maintainer: …` or `Accepted by the maintainer: …` note answers: the screen-reader passes of the window's first title (#1021), the start screen (#1022), the start failure screen (#1023) and the update failure dialog (#1025); signing in again a live Outlook account from **Účty** (#1050); a send through a real provider under `EHLO [127.0.0.1]` (#1034); and a first start on a Windows display language other than Czech or English (#1018). No sign-in through the browser has yet been taken on Spring Boot 4.2.0, whose first redirect changed (#1011). Machine half: the signed build [46437128261](https://github.com/TheVoxRox/mail/actions/runs/46437128261) from the tag, and Release Candidate Smoke [46439676192](https://github.com/TheVoxRox/mail/actions/runs/46439676192), green on a fresh install and on the update from the published `v0.2.1` over its running installation. The draft is a prerelease carrying the installer, `.sig`, `.sha256` and `latest.json`; the installer is built from `69e928f` on `refs/tags/v0.2.2-beta.1` by its build provenance, and `npm run release:status` reads `latest.json` as consistent. The scheduled vulnerability scan of 2026-11-30 passed ([46442601670](https://github.com/TheVoxRox/mail/actions/runs/46442601670)). §8a: `npm run check` green; `PRIVACY.md` and `PRIVACY.en.md` moved to the version of 2026-11-24, which adds the Contact us form (#1014), and voxrox.org carries it in both languages since 2026-11-30 (see the findings); `SECURITY.md` did not change; `END_USER_README.md` gained the paragraph on **Napište nám** and matches this release. §8b: one new temporary exception, the dependabot hold of `@formatjs/icu-messageformat-parser` below 3, with its removal condition beside it in `.github/dependabot.yml` (#1041); `frontend/npm-audit-accepted.json` is still empty, `frontend/src-tauri/.cargo/audit.toml` did not change, and the `sqlite-jdbc` override stays under its removal condition, Spring Boot 4.2.0 still managing 3.53.4.0. Approved: the maintainer, 2026-11-30, by merging #1064.

Findings:

- **`regen:licenses:all` after `npm ci` changed nothing**, not even the `Generated:` line of `NOTICE.txt`: the inventories and the notice match the tree.
- **voxrox.org showed the privacy policy of 2026-11-16 until 2026-11-30.** The site repository synced the 2026-11-24 version on 2026-11-24, but its Pages deploy failed on GitHub's side ("Deployment failed, try again later") and nobody re-ran it. Re-run on 2026-11-30, it passed, and both `/privacy/` and `/en/privacy/` read "2026-11-24".
- **#1051's reply met a live Outlook account on 2026-11-30, in the dev app on this tree's sidecar.** For about 26 seconds Outlook answered every new connection "User is authenticated but not connected." The app made three attempts per request and reported a connection failure, never a request to sign in again: opening a message, replying to it, loading the next page of the Inbox and marking a message read failed in that window, and the scheduled sync two minutes later connected and cleared the account's error. The read mark that failed was dropped rather than retried; that is older than this release and is followed up apart from it (#1063).
- **This cut takes everything merged since `v0.2.1` (`2ee6265`):** #1009 to #1061. What ships: no computer name in a sent message's `Message-ID`, in EHLO or in a sender-less draft's envelope (audit B1-29 and B1-30, #1034, #1036); Outlook's "authenticated but not connected" taken as a connection failure, not a rejected sign-in (#1051), and the sign-in error kept on the account (#1050); an address of thousands of domain labels that no longer stops a folder's sync (audit A8, #1033); a failed Google or Microsoft sign-in ending on the failure page (#1029) and the mail service's messages in the user's words (#1028); Spring Boot 4.2.0 (#1011) with springdoc 3.2.1 and commonmark 0.33.0 (#1043), and Commons Lang out of the sidecar (#1057); the Contact us page (#1014, #1015); English on a first start without a translation, an interface language as its files, the reply and forward quote header in the interface language and the window's first title in every language (#1016, #1018, #1019, #1021); the start screen and the update dialogs in the user's words (#1022 to #1027); the vCard import that no longer loses a batch over one address (#1013); the merge dialog's unavailable button and main-contact choice (#1010, #1053), the focus kept on a control while its work runs (#1058), required fields marked (#1059) and length limits said rather than enforced in silence (#1060, #1061); Tauri 2.12.7 (#1044), the installer from Tauri CLI 2.12.6 (#1047) and bits-ui 2.22.0 (#1042). The rest is audits, gates, CI and development tooling.
- **The version is a patch, 0.2.2, by the maintainer's choice of 2026-11-30.** The Contact us page (#1014), English on an untranslated system (#1018) and the multilingual command palette (#1019) are features, which would number a minor under "The release after v0.1.0 is 0.2.0: the number follows the content" in `docs/DECISIONS.md`; the release model forbids only a stable patch beside a running beta of a newer version, and none runs.
- **Spring Boot 4.2.0 is the change with the least run behind it on a real account.** The first step of a Google or Microsoft sign-in now redirects the system browser to a path rather than to the full loopback address (#1011). #1011 proved the shipped sidecar over a 4.1.2 database and the redirect on the AOT sidecar, but no sign-in through an installed app has been taken on it; the beta is where it meets one.

### Candidate 2026-11-24 — tag `v0.2.1` (see the object ids below)

```text
Platform:  Windows 11 Pro x64, the desktop (§0–§2)
Tester:    machine half automated; §3–§9 are the maintainer's
```

| path                         | object id      |
| ---------------------------- | -------------- |
| `backend/src`                | `623e9d449c78` |
| `backend/pom.xml`            | `13899fb89987` |
| `backend/scripts`            | `e54c61cab601` |
| `frontend/src`               | `c69885da51e2` |
| `frontend/src-tauri`         | `d0a23b42b731` |
| `frontend/package.json`      | `e2203ac01d5c` |
| `frontend/package-lock.json` | `dab4e9a3fe79` |

- [x] **§0 Version** — `npm run bump:version 0.2.1` and `npm run check:versions` OK on all seven files.
- [x] **§1 Backend build** — `clean verify` on the tree this cut tags, the version already bumped: 0 failures and 0 errors on surefire and failsafe; the one skip is `MailSyncQresyncDovecotIT` without Docker, which CI runs. SpotBugs reports no bug instance. `mail-backend-0.2.1.jar` produced. Sidecar packaged by `npm run sidecar:rebuild:windows` with the OAuth values from `backend/.env`: the application jar and 107 libraries in `lib\`, "All 3 OAuth client values baked into the launcher; no placeholder", all 10 JVM options present in the launcher, "A copy of the image outside target\ started to ready and exited", and the packaged sidecar smoke passed. `regen:licenses:all` after `npm ci`, before this section, changed nothing. The run without a system JDK is taken on the installed candidate.
- [x] **§2 Frontend automation** — on the same tree: `generate:api` (no drift in `schema.d.ts`), `check:i18n`, `build`, `test:unit`, and `test:e2e`, the functional project and then the a11y suite, all passed with no flake and no re-run. Playwright 1.65.1 ran on Chromium revision 1255, the one CI installs, downloaded on this machine for this cut.
- [x] **§3 Fresh install** — carried from the `v0.2.1-beta.3` sheet of 2026-11-23: `release:status` reports it carrying, as nothing it rests on moved since that sheet, and this installer is that beta's code under a new version. The record of the passes is that sheet and the `Heard by the maintainer: …` and `Accepted by the maintainer: …` notes of the pull requests it shipped. Machine half on this build: Release Candidate Smoke [45272877662](https://github.com/TheVoxRox/mail/actions/runs/45272877662), a fresh install on a clean runner.
- [x] **§3a Installer behaviour** — carried from the `v0.2.1-beta.3` sheet of 2026-11-23: nothing it rests on moved since that sheet. The update smoke vN-1 → vN passed in the same run [45272877662](https://github.com/TheVoxRox/mail/actions/runs/45272877662), from the published `v0.2.0` over its running installation.
- [x] **§3b Updater** — carried from the 2026-11-23 sheet, which carried it from the 2026-11-22 sheet: `release:status` reports it carrying, as nothing it rests on moved but the version in `tauri.conf.json`, and 0.2.1-beta.3 shipped no change to the update code. An installation of 0.2.1-beta.3 on the beta channel takes this release through the updater once it is published, as a check of the channel rather than of the updater.
- [x] **§4 Account flows** — carried from the `v0.2.1-beta.3` sheet of 2026-11-23: nothing it rests on moved since that sheet. The OAuth clients and the Azure registration are those of the 2026-11-11 sheet.
- [x] **§5 Mail workflows** — carried from the `v0.2.1-beta.3` sheet of 2026-11-23: nothing it rests on moved since that sheet. The screen-reader passes that sheet's §9 named as not yet heard were heard by the maintainer, each noted on its pull request (§9 below).
- [x] **§6 Sidecar lifecycle** — carried from the `v0.2.1-beta.3` sheet of 2026-11-23: nothing it rests on moved since that sheet. Machine half on this build: Release Candidate Smoke [45272877662](https://github.com/TheVoxRox/mail/actions/runs/45272877662).
- [x] **§7 Diagnostics** — carried from the `v0.2.1-beta.3` sheet of 2026-11-23: nothing it rests on moved since that sheet.
- [x] **§8 Long run** — carried from the `v0.2.1-beta.3` sheet of 2026-11-23: nothing it rests on moved since that sheet. §8.2 is the weekly soak, last green on 2026-11-23 ([45159049442](https://github.com/TheVoxRox/mail/actions/runs/45159049442)).
- [x] **§9** — Blockers: none open. Known issues, as in `CHANGELOG.md` and `docs/release-notes/v0.2.1.md`, are the three of 0.2.1-beta.3 and one found on it: Gmail only for accounts on the test list; the transient IMAP connection failure; a hostile server that can still run the service out of memory when two such accounts sync at once, with the sync of an account paused after three restarts in a row; and the merge dialog's unavailable **Sloučit kontakty** button, which does not speak the warning it is described by (#1007). §3 to §8 carry from the `v0.2.1-beta.3` sheet of 2026-11-23, §3b with them. What that sheet's §9 named as not yet seen or heard was heard on 2026-11-23, each with its note on the pull request: #959, #970, #977, #980, #982, #988 and #991 by the maintainer on an installed `v0.2.1-beta.3`, and #969 and #974 during development, as `Heard by the maintainer: …`; #996 as `Accepted by the maintainer: …`, its look at the mailbox taken on another installation after the updater took it from 0.2.0-beta.4 to 0.2.1-beta.3. Nothing is left not seen or heard. Machine half: the signed build [45270208727](https://github.com/TheVoxRox/mail/actions/runs/45270208727) from the tag, and Release Candidate Smoke [45272877662](https://github.com/TheVoxRox/mail/actions/runs/45272877662), green on a fresh install and on the update from the published `v0.2.0` over its running installation. The draft is a stable release, not a prerelease, carrying the installer, `.sig`, `.sha256` and `latest.json`; the installer is built from `2ee6265` on `refs/tags/v0.2.1` by its build provenance, and `npm run release:status` reads `latest.json` as consistent. The scheduled vulnerability scan of 2026-11-23 passed ([45188609584](https://github.com/TheVoxRox/mail/actions/runs/45188609584)). §8a: `npm run check` green; `PRIVACY.md`, `PRIVACY.en.md`, `SECURITY.md` and `END_USER_README.md` did not change since `v0.2.1-beta.3`, so voxrox.org carries their current version, the policy of 2026-11-16 in both languages. §8b: no new pin or exception since `v0.2.1-beta.3`: `backend/pom.xml` and `frontend/package.json` moved only in the version, `frontend/npm-audit-accepted.json` is still empty, and `frontend/src-tauri/.cargo/audit.toml` did not change. Approved: the maintainer, 2026-11-24, by merging #1009.

Findings:

- **`regen:licenses:all` after `npm ci` changed nothing**, not even the `Generated:` line of `NOTICE.txt`: the inventories and the notice match the tree.
- **This cut takes everything merged since `v0.2.1-beta.3` (`fd6d448`):** #1006, the beta.3 release decision and notes. Documents only: `git diff --stat v0.2.1-beta.3 origin/main -- . ':(exclude)*.md' ':(exclude)frontend/scripts'` lists nothing, and against the beta tag the shipped paths moved only in the version (`backend/src` and `backend/scripts` keep their object ids). The installer this tag builds is the beta's code under a new version.
- **One known issue more than the beta's three.** The maintainer's pass of #977 on the installed `v0.2.1-beta.3` found that the merge dialog's unavailable **Sloučit kontakty** button is natively disabled, so it never speaks the warning it is described by (#1007). The warning is readable as text and the merge is refused; the fix waits for after this release, by the maintainer's decision of 2026-11-23.
- **CI on `main` for the tag commit passed on its second attempt.** The first, [45268133489](https://github.com/TheVoxRox/mail/actions/runs/45268133489) attempt 1, failed Backend build at "Package JAR": Maven Central answered `spring-boot-starter-parent:pom:4.1.2` as absent, though the same job had resolved it on #1008 minutes before, the failure the 2026-11-19 sheet records. A re-run of that job alone passed, and the tag was pushed only after it.

### Candidate 2026-11-23 — tag `v0.2.1-beta.3` (see the object ids below)

```text
Platform:  Windows 11 Pro x64, the laptop (§0–§2)
Tester:    machine half automated; §3–§9 are the maintainer's
```

| path                         | object id      |
| ---------------------------- | -------------- |
| `backend/src`                | `623e9d449c78` |
| `backend/pom.xml`            | `c0e23a6a2c1b` |
| `backend/scripts`            | `e54c61cab601` |
| `frontend/src`               | `b0dd55f80c2b` |
| `frontend/src-tauri`         | `e48c0e1ff3f1` |
| `frontend/package.json`      | `d4975a42bd7b` |
| `frontend/package-lock.json` | `cc4c1c3a875e` |

- [x] **§0 Version** — `npm run bump:version 0.2.1-beta.3` and `npm run check:versions` OK on all seven files.
- [x] **§1 Backend build** — `clean verify` on the tree this cut tags, the version already bumped: 0 failures and 0 errors on surefire and failsafe; the one skip is `MailSyncQresyncDovecotIT` without Docker, which CI runs. SpotBugs reports no bug instance. `mail-backend-0.2.1-beta.3.jar` produced. Sidecar packaged by `npm run sidecar:rebuild:windows` with the OAuth values from `backend/.env`: the application jar and 107 libraries in `lib\`, "All 3 OAuth client values baked into the launcher; no placeholder", all 10 JVM options present in the launcher, "A copy of the image outside target\ started to ready and exited", and the packaged sidecar smoke passed. `regen:licenses:all` after `npm ci`, before this section, changed nothing. The run without a system JDK is taken on the installed candidate.
- [x] **§2 Frontend automation** — on the same tree: `generate:api` (no drift in `schema.d.ts`), `check:i18n`, `build`, `test:unit`, and `test:e2e`, the functional project and then the a11y suite, all passed with no flake and no re-run. Playwright 1.65.1 ran on Chromium revision 1255, the one CI installs, downloaded for this cut.
- [ ] **§3 Fresh install** — re-take: nothing it rests on moved since the 2026-11-22 sheet, which named what moved before it. Machine half: Release Candidate Smoke on the build of this tag.
- [ ] **§3a Installer behaviour** — re-take: nothing moved since the 2026-11-22 sheet. The update smoke vN-1 → vN runs as on every candidate; the updater itself is §3b.
- [x] **§3b Updater** — carried from the 2026-11-22 sheet: `release:status` reports it carrying, as nothing it rests on moved but the version in `tauri.conf.json`, and 0.2.1-beta.2 shipped no change to the update code, so "The release after a change to the update code" does not apply.
- [ ] **§4 Account flows** — re-take: nothing moved since the 2026-11-22 sheet.
- [ ] **§5 Mail workflows** — re-take: since the 2026-11-22 sheet, SvelteKit 3.2.0 (#999), bits-ui 2.21.0 (#998) and `tauri-plugin-notification` 2.8.1 (#1000), beside what that sheet named. Every call these flows make to the sidecar now goes through the HTTP plugin pair at 2.9.0 (#998, #1000), which no row of the table names; see the findings.
- [ ] **§6 Sidecar lifecycle** — re-take: nothing moved since the 2026-11-22 sheet. Machine half: Release Candidate Smoke on the build of this tag.
- [ ] **§7 Diagnostics** — re-take: since the 2026-11-22 sheet, the `zip` crate 9.6.0 that writes the Save logs archive (#1000), beside what that sheet named. `tauri-plugin-log` 2.10.2, whose rotation decides which log files that archive finds, moved with it and no row names it.
- [ ] **§8 Long run** — re-take: nothing moved since the 2026-11-22 sheet. §8.2 is the weekly soak.
- [x] **§9** — Blockers: none open. Known issues, as in `CHANGELOG.md` and `docs/release-notes/v0.2.1-beta.3.md`, are the three of 0.2.1-beta.2: Gmail only for accounts on the test list; the transient IMAP connection failure; and a hostile server that can still run the service out of memory when two such accounts sync at once, with the sync of an account paused after three restarts in a row. This beta takes no manual section: §3 to §8 stay unticked, and §3b carries from the 2026-11-22 sheet. Not yet seen or heard, from "Not verified" notes no `Heard by the maintainer: …` or `Accepted by the maintainer: …` note answers: the screen-reader passes of #959, #969, #970, #974, #977, #980, #982 and #991 on an installed build; a send in the running app against a real SMTP server under the address rule of #988; and a look at the mailbox in the app after the update #996 recorded. The HTTP plugin pair (#998, #1000) is exercised on this beta by use, not by a pass. Machine half: the signed build [45187168105](https://github.com/TheVoxRox/mail/actions/runs/45187168105) from the tag, and Release Candidate Smoke [45189785211](https://github.com/TheVoxRox/mail/actions/runs/45189785211), green on a fresh install and on the update from the published `v0.2.0` over its running installation. The draft is a prerelease carrying every asset, the installer built from `fd6d448` on `refs/tags/v0.2.1-beta.3` by its build provenance, and `npm run release:status` reads `latest.json` as consistent. The scheduled vulnerability scan of 2026-11-23 passed ([45188609584](https://github.com/TheVoxRox/mail/actions/runs/45188609584)). §8a: `npm run check` green; `PRIVACY.md`, `PRIVACY.en.md` and `SECURITY.md` did not change since `v0.2.1-beta.2`, so voxrox.org needs no resync; `END_USER_README.md` did not change and describes the logs and diagnostics in terms this release keeps. §8b: no new pin or exception: `frontend/npm-audit-accepted.json` is still empty, `frontend/src-tauri/.cargo/audit.toml` did not change, #1004 cleared RUSTSEC-2026-0594 by an update rather than an ignore, and the swagger-ui pin moved to 5.35.0 under its existing removal condition (#1001). Approved: the maintainer, 2026-11-23, by merging #1006.

Findings:

- **`regen:licenses:all` after `npm ci` changed nothing**, not even the `Generated:` line of `NOTICE.txt`, which #1004 had rendered the same day: the inventories and the notice match the tree.
- **This cut takes everything merged since `v0.2.1-beta.2` (`3b9aa31`):** #994 to #1004. What ships: the HTTP plugin pair at 2.9.0, which hands request bodies to the shell as bytes and frees the handle of a response with no body (#998, #1000); log rotation that no longer overwrites a file rotated in the same second, and `zip` 9.6.0 for Save logs (#1000); SvelteKit 3.2.0 and Vite 8.3.8 (#999); `app_started` naming the recorded checksum of every applied migration (#1003); `cookie` 0.18.3 for RUSTSEC-2026-0594 (#1004). The rest is release records, a gate, CI and build tooling (#994 to #997, #1001, #1002).
- **§3b carries.** Nothing it rests on moved since the 2026-11-22 sheet ticked it (the version in `tauri.conf.json` only), and 0.2.1-beta.2 shipped no change to the update code, so "The release after a change to the update code" does not apply.
- **The HTTP plugin pair is the change with the least run behind it.** Every call from the webview to the sidecar goes through it (`frontend/src/lib/api/http.ts`). The e2e suite runs in a plain browser, where that wrapper falls back to `window.fetch`, so it does not cross the plugin; Release Candidate Smoke crosses it as far as the webview booting to ready. The beta is where it meets real mailboxes and large attachments.

### Candidate 2026-11-22 — tag `v0.2.1-beta.2` (see the object ids below)

```text
Platform:  Windows 11 Pro x64, the desktop (§0–§2)
Tester:    machine half automated; §3–§9 are the maintainer's
```

| path                         | object id      |
| ---------------------------- | -------------- |
| `backend/src`                | `4690a146d425` |
| `backend/pom.xml`            | `805000cd6fb2` |
| `backend/scripts`            | `e54c61cab601` |
| `frontend/src`               | `ba13d649e13a` |
| `frontend/src-tauri`         | `2165eab659e8` |
| `frontend/package.json`      | `f41542103188` |
| `frontend/package-lock.json` | `42969138a404` |

- [x] **§0 Version** — `npm run bump:version 0.2.1-beta.2` and `npm run check:versions` OK on all seven files.
- [x] **§1 Backend build** — `clean verify` on the tree this cut tags, the version already bumped: 0 failures and 0 errors on surefire and failsafe; the one skip is `MailSyncQresyncDovecotIT` without Docker, which CI runs. SpotBugs reports no bug instance. `mail-backend-0.2.1-beta.2.jar` produced. Sidecar packaged by `npm run sidecar:rebuild:windows` with the OAuth values from `backend/.env`: the application jar and 107 libraries in `lib\`, "All 3 OAuth client values baked into the launcher; no placeholder", all 10 JVM options present in the launcher, "A copy of the image outside target\ started to ready and exited", and the packaged sidecar smoke passed. `regen:licenses:all` after `npm ci`, before this section, changed nothing. The run without a system JDK is taken on the installed candidate.
- [x] **§2 Frontend automation** — on the same tree: `generate:api` (no drift in `schema.d.ts`), `check:i18n`, `build`, `test:unit`, and `test:e2e`, the functional project and then the a11y suite, all passed with no flake and no re-run.
- [ ] **§3 Fresh install** — re-take: since the 2026-11-19 sheet, `package-sidecar-windows.ps1`, which no longer lets an old or broken image through a repackage (#968), beside what that sheet named. Machine half: Release Candidate Smoke on the build of this tag.
- [ ] **§3a Installer behaviour** — re-take: nothing moved since the 2026-11-19 sheet, which named `AboutSettings.svelte` (#929). The update smoke vN-1 → vN runs as on every candidate; the updater itself is §3b.
- [x] **§3b Updater** — taken 2026-11-23 by the maintainer on the laptop, after this prerelease was published (open although `release:status` reported it carrying from the 2026-11-19 sheet: 0.2.1-beta.1 shipped a change to the update code, `updates.ts`, #929, whose first update is this release): the installation of 0.2.1-beta.1 on the beta channel took it through the updater. `mail-frontend.log` records "Sidecar stopped as asked" at 06:52:52 UTC, the hand-over to the installer, and the shell starting again at 06:53:08; `audit.log` records `app_started appVersion=0.2.1-beta.1 dbSchemaVersion=1` at 07:52:21, `db_backup_created file=mail.db.backup-pre-v0.2.1-beta.2` at 07:53:11 and `app_started appVersion=0.2.1-beta.2 dbSchemaVersion=2` at 07:53:14 local time. Between the last two, `mail.log` records Flyway migrating the schema from version 1 to "2 - Fold keys and strip text" in 13 ms, the first run of `V2__Fold_keys_and_strip_text` on a real database. The first sync after the start found no new message in any folder of the account it synced, so the mail stored before the update was still there. An installation of 0.2.1-beta.1 trusts only `068F68E532BCF6DC` (#829), so the update accepting this build's signature shows it signed with that key.
- [ ] **§4 Account flows** — re-take: since the 2026-11-19 sheet, the account backend, which stores its text stripped, answers a create with the credentials it stored and judges an address by the one rule (#982, #983, #984, #985, #987, #988), the account form through the shared text helper (#982, #986) and the account pages without their description (#989), beside what that sheet named. The OAuth clients and the Azure registration are those of the 2026-11-11 sheet.
- [ ] **§5 Mail workflows** — re-take: since the 2026-11-19 sheet, the mail backend (#985, and #988 with `HeaderAddresses.java`), the contacts backend (#974, #976, #977, #978, #980, #981, #983, #984, #985, #988) and the UI (#959, #969, #970, #975, #977, #978, #980, #982, #986, #988, #989, #991), beside what that sheet named. The screen-reader passes these left open are listed in §9.
- [ ] **§6 Sidecar lifecycle** — re-take: since the 2026-11-19 sheet, `package-sidecar-windows.ps1` (#968), beside what that sheet named. Machine half: Release Candidate Smoke on the build of this tag.
- [ ] **§7 Diagnostics** — re-take: nothing moved since the 2026-11-19 sheet, which named `core/diagnostic` (#942), the boot screens and `AboutSettings.svelte` (#929), and the `zip` crate (#918).
- [ ] **§8 Long run** — re-take: since the 2026-11-19 sheet, `feature/mail/service` and `HeaderAddresses.java` (#988), beside what that sheet named. §8.2 is the weekly soak.
- [x] **§9** — Blockers: none open. Known issues, as in `CHANGELOG.md` and `docs/release-notes/v0.2.1-beta.2.md`, are the three of 0.2.1-beta.1: Gmail only for accounts on the test list; the transient IMAP connection failure; and a hostile server that can still run the service out of memory when two such accounts sync at once, with the sync of an account paused after three restarts in a row. This beta takes no manual section: §3 to §8 stay unticked, and §3b is taken from the installation of 0.2.1-beta.1 on the beta channel once this prerelease is published; that update is also the first to run `V2__Fold_keys_and_strip_text`, after its pre-migration backup, on a real database. Not yet seen or heard, from "Not verified" notes no `Heard by the maintainer: …` or `Accepted by the maintainer: …` note answers: the screen-reader passes of #959 (Settings, Language), #969 (Mail's start with no account), #970 (the icon-only toolbar at 1366 px and the single-page count), #974 (the contacts list and the compose suggestions), #977 (the merge dialog's warning and the note error), #980 (a contact without a name), #982 (the account form) and #991 (the search's announcement and empty state), on an installed build; and a send in the running app against a real SMTP server under the new address rule (#988). #993's note is release tooling, which does not ship. Machine half: the signed build [45071232226](https://github.com/TheVoxRox/mail/actions/runs/45071232226) from the tag, and Release Candidate Smoke [45072731020](https://github.com/TheVoxRox/mail/actions/runs/45072731020), 23 of 23 on a fresh install and 16 of 16 updating from the published `v0.2.0` over its running installation. The draft is a prerelease carrying the installer, `.sig`, `.sha256` and `latest.json`, the installer built from `3b9aa31` on `refs/tags/v0.2.1-beta.2` by its build provenance, and `npm run release:status` reads `latest.json` as consistent. The scheduled vulnerability scan of 2026-11-20 passed ([44735286196](https://github.com/TheVoxRox/mail/actions/runs/44735286196)); the scan runs on weekdays only. §8a: `npm run check` green; `PRIVACY.md` changed in #990, its typography only, and voxrox.org carries the same fix (TheVoxRox/TheVoxRox.github.io#13) and the version of 2026-11-16 in both languages; `SECURITY.md` changed in #963, and voxrox.org's support page carries it (TheVoxRox/TheVoxRox.github.io#12); `END_USER_README.md` says the search looks through the mail downloaded to the computer, as the app now says (#991). §8b: no new pin or exception: `frontend/npm-audit-accepted.json` is still empty, `frontend/src-tauri/.cargo/audit.toml` did not change, and #992 cleared RUSTSEC-2026-0592 by an update rather than an ignore. Approved: the maintainer, 2026-11-22, by merging #994.

Findings:

- **`regen:licenses:all` after `npm ci` changed nothing**, not even the `Generated:` line of `NOTICE.txt`, which #992 had rendered the same day: the inventories and the notice match the tree.
- **This cut takes everything merged since `v0.2.1-beta.1` (`f321d0f`):** #957 to #992. What ships: contacts found by their names however they are typed and by the full name, and sorted without regard to case or diacritics (#974, #976); one rule for an email address in the forms and in the backend (#988); stored text without the whitespace around it, with the first migration since `V1__init.sql`, `V2__Fold_keys_and_strip_text` (#980 to #986); a contact merge that would outgrow the note limit refused (#977); search that says what it searched (#991); the toolbar fitted to its width, dark native controls and no pager for one page (#970), Mail's empty start (#969), Settings, Language (#959), an emptied last contacts page and a re-imported vCard (#975), and the account pages without their description (#989); the answer to an account create (#987) and the unused `PATCH` contact endpoint removed (#978); the `url` crate for RUSTSEC-2026-0592 (#992). The rest is audits, gates, tests and documents.
- **§3b is due on this beta although its inputs did not move.** 0.2.1-beta.1 shipped a change to the update code (#929, #950), which does its first update on this release (§3b, "The release after a change to the update code"); it is taken from the installation of 0.2.1-beta.1 on the beta channel once this prerelease is published.
- **After the update, `app_started` reads `dbSchemaChecksum=<none>` and `previousAppVersion=<none>`.** The second is as designed: `DatabaseBackupService.previousAppVersion()` names the version of a backup an earlier version took, and 0.2.1-beta.1 took none, as no migration was pending on any of its starts. The first is not what the field was written for. It reports the checksum of the newest applied migration, and Flyway records a Java migration such as `V2__Fold_keys_and_strip_text` without one, so from this release on every installation reports `<none>`, and the field no longer tells two schemas of one version apart (OPERATIONS.md "Update troubleshooting", step 1). Nothing guards V2 against an edit after release either: `FlywayBaselineChecksumTest` pins V1 only, and Flyway cannot compare a migration it holds no checksum for.

### Candidate 2026-11-19 — tag `v0.2.1-beta.1` (see the object ids below)

```text
Platform:  Windows 11 Pro x64, the laptop (§0–§2)
Tester:    machine half automated; §3–§9 are the maintainer's
```

| path                         | object id      |
| ---------------------------- | -------------- |
| `backend/src`                | `a69378f073bf` |
| `backend/pom.xml`            | `4cc18498756f` |
| `backend/scripts`            | `a6977fc2f2fe` |
| `frontend/src`               | `933457868a72` |
| `frontend/src-tauri`         | `296df55c3d60` |
| `frontend/package.json`      | `b2d86bb30387` |
| `frontend/package-lock.json` | `c67bb2005d08` |

- [x] **§0 Version** — `npm run bump:version 0.2.1-beta.1` and `npm run check:versions` OK on all seven files.
- [x] **§1 Backend build** — `clean verify` on the tree this cut tags, the version already bumped: 0 failures and 0 errors on surefire and failsafe; the one skip is `MailSyncQresyncDovecotIT` without Docker, which CI runs. SpotBugs reports no bug instance. `mail-backend-0.2.1-beta.1.jar` produced. Sidecar packaged by `npm run sidecar:rebuild:windows` with the OAuth values from `backend/.env`: the application jar and 107 libraries in `lib\`, "Google client-id baked into the launcher; no placeholder", all 10 JVM options present in the launcher, "A copy of the image outside target\ started to ready and exited", and the packaged sidecar smoke passed. `regen:licenses:all` after `npm ci`, before this section, changed only the `Generated:` line. The run without a system JDK is taken on the installed candidate.
- [x] **§2 Frontend automation** — on the same tree: `generate:api` (no drift in `schema.d.ts`), `check:i18n`, `build`, `test:unit`, and `test:e2e`, the functional project and then the a11y suite, all passed with no flake and no re-run.
- [ ] **§3 Fresh install** — re-take: `generate-aot-cache-windows.ps1`, which no longer sets the `prod` profile that nothing read (#912), and the boot screens, whose raw sidecar text is now marked as English (#929). Machine half: Release Candidate Smoke on the build of this tag.
- [ ] **§3a Installer behaviour** — re-take: `AboutSettings.svelte`, the session line's technical text marked as English (#929). The update smoke vN-1 → vN runs as on every candidate; the updater itself is §3b.
- [x] **§3b Updater** — taken 2026-11-19 by the maintainer on the laptop, after this prerelease was published (re-take: `updates.ts`, how the text of an update failure is shown, #929): the installation of `v0.2.0` on the beta channel took it through the updater, and its mail was still there. `mail-frontend.log` records "Sidecar stopped as asked" at 10:24:00 UTC, the hand-over to the installer, and the shell starting again at 10:24:32; `audit.log` records `app_started appVersion=0.2.0` at 11:23:20 and `appVersion=0.2.1-beta.1` at 11:24:38 local time, on the same database (`dbSchemaChecksum=186798017`). An installation of `v0.2.0` trusts only `068F68E532BCF6DC` (#829), so the update accepting this build's signature shows it signed with that key.
- [ ] **§4 Account flows** — re-take: the sign-in-again error naming the account (#917), Microsoft through the sign-in alone with the password refused by the backend (#920, #922), a Gmail app password sent without spaces (#919), the account form's rules moved into tested modules (#935), underlined links (#943), and `application.properties`, with Flyway baselining off and the unread `prod` profile gone (#912); `auth` and `account` also moved in unnamed lambda parameters only (#942). `SecurityConfig.java` moved in comments only (#906). The OAuth clients and the Azure registration are those of the 2026-11-11 sheet.
- [ ] **§5 Mail workflows** — re-take: the mail backend (#912, #913, #917, #931, #932, and #952 with Let's Encrypt's intermediates under `resources/tls`), the contacts backend (#912, #930) and the whole UI (#929, #934, #936, #938, #943, #945, #946, #948, #950). The screen-reader passes that #929, #934, #945, #946, #948 and #950 left open, and #936 against a live Google account, were taken by the maintainer during development, each noted on its pull request.
- [ ] **§6 Sidecar lifecycle** — re-take: `DatabaseConfig.java`, a database with tables but no migration history refused at start with exit code 65 (#912), and the boot screens (#929). Machine half: Release Candidate Smoke on the build of this tag.
- [ ] **§7 Diagnostics** — re-take: `core/diagnostic` in unnamed lambda parameters only (#942), the boot screens and `AboutSettings.svelte` (#929), and the `zip` crate 9.5.0 that writes the logs archive (#918).
- [ ] **§8 Long run** — re-take: `feature/mail/service` (#912, #913, #917, #931, #932, #952), `FolderRole.java` with role detection bounded by name length (#913), `auth` (#917, #942), Let's Encrypt's intermediates (#952) and `application.properties` (#912); `SecurityConfig.java` in comments only (#906). §8.2 is the weekly soak.
- [x] **§9** — Blockers: none open. Known issues, as in `CHANGELOG.md` and `docs/release-notes/v0.2.1-beta.1.md`, are the three of 0.2.0: Gmail only for accounts on the test list; the transient IMAP connection failure; and a hostile server that can still run the service out of memory when two such accounts sync at once, with the sync of an account paused after three restarts in a row. This beta takes no manual section: §3 to §8 stay unticked, and the updater itself (§3b) is taken from an installation of `v0.2.0` on the beta channel once this prerelease is published. Heard: the screen-reader passes that #929, #934, #945, #946, #948 and #950 left open, and #936 against a live Google account, each with its `Heard by the maintainer: …` note of 2026-11-19. Not yet seen or heard, from "Not verified" notes no such note answers: a live Gmail sign-in with an app password, with and without its spaces (#919, #921); the underlined links in the running app (#943); a sync against a real IMAP server that sends a leaf-only Generation Y chain (#952). #906's full NSIS bundle without the removed icons is the signed build of this tag; the other such notes are tooling that does not ship (#903, #911, #942). Machine half: the signed build [44490961300](https://github.com/TheVoxRox/mail/actions/runs/44490961300) from the tag, and Release Candidate Smoke [44493056872](https://github.com/TheVoxRox/mail/actions/runs/44493056872), 23 of 23 on a fresh install and 16 of 16 updating from the published `v0.2.0` over its running installation. The draft is a prerelease carrying the installer, `.sig`, `.sha256` and `latest.json`, the installer built from `f321d0f` on `refs/tags/v0.2.1-beta.1` by its build provenance, and `npm run release:status` reads `latest.json` as consistent. The scheduled vulnerability scan of 2026-11-18 passed ([44304717304](https://github.com/TheVoxRox/mail/actions/runs/44304717304)). §8a: `npm run check` green; `PRIVACY.md` and `PRIVACY.en.md` changed in #907 and #929, and voxrox.org carries their version of 2026-11-16 in both languages; `SECURITY.md` changed in #904, and voxrox.org carries it; `END_USER_README.md` says how each provider signs in, Microsoft through the sign-in alone (#921). §8b: no new pin or exception: #906 removed seventeen `cargo audit` ignores that matched nothing, and `frontend/npm-audit-accepted.json` is empty again after #937 and #954. Approved: the maintainer, 2026-11-19, by merging #957.

Findings:

- **`regen:licenses:all` after `npm ci` changed only the `Generated:` line of `NOTICE.txt`**, discarded per §8a: the inventories and the notice match the tree.
- **CI on `main` for the tag commit passed on its second attempt.** The first, [44489339751](https://github.com/TheVoxRox/mail/actions/runs/44489339751), failed Backend build at "Package JAR": Maven Central answered `spring-boot-starter-parent:pom:4.1.2` as absent, though the same job had resolved it on the pull request an hour before. A re-run of that job alone passed, and the tag was pushed only after it.
- **What §9 named as not yet seen or heard was accepted after the decision.** On 2026-11-19 the maintainer accepted, each by an `Accepted by the maintainer: …` note on its pull request, an agent's screenshots of #943's underlined links in Microsoft Edge 157 in place of the Tauri window, and the automated evidence of a Gmail app-password sign-in (#919, #921) and of a mail server with a leaf-only Generation Y chain (#952), which the maintainer has no means to take by hand. The promotion of 0.2.1 has none of them left to take (#960).
- **This cut takes everything merged since `v0.2.0` (`d49c12b`):** #898 to #955. What ships: the Let's Encrypt intermediates (#952); the sign-in-again error naming the account and linking to Settings, Accounts (#917, #936); folder names that can no longer stall an account (audit B1-27 and B1-28, #912, #913); a database with tables but no migration history refused (#912); Microsoft accounts through the sign-in alone (#920, #922) and a Gmail app password without spaces (#919); the WCAG 2.2 AA findings (#929), the grouped list's single announcement (#934), the Contacts pane without the account switcher (#938), and both mail toolbars one Tab stop on bits-ui (#946, #948, #950); dependency updates (#915, #916, #918, #927). The rest is audits, gates, tests and documents.

### Candidate 2026-11-11 — tag `v0.2.0` (see the object ids below)

```text
Platform:  Windows 11 Pro x64, the desktop (§0–§2)
Tester:    machine half automated; §3–§9 are the maintainer's
```

| path                         | object id      |
| ---------------------------- | -------------- |
| `backend/src`                | `92010e86b0ed` |
| `backend/pom.xml`            | `6c420cd58427` |
| `backend/scripts`            | `1cdffbb52cd9` |
| `frontend/src`               | `1fcb35d087d2` |
| `frontend/src-tauri`         | `22d5d4042355` |
| `frontend/package.json`      | `8b1bed5f18cc` |
| `frontend/package-lock.json` | `78dfdd5adf71` |

- [x] **§0 Version** — `npm run bump:version 0.2.0` and `npm run check:versions` OK on all seven files.
- [x] **§1 Backend build** — `clean verify` on the tree this cut tags, the version already bumped: 0 failures and 0 errors on surefire and failsafe; the one skip is `MailSyncQresyncDovecotIT` without Docker, which CI runs. SpotBugs reports no bug instance. `mail-backend-0.2.0.jar` produced. Sidecar packaged by `npm run sidecar:rebuild:windows` with the OAuth values from `backend/.env`: the application jar and 107 libraries in `lib\`, "Google client-id baked into the launcher; no placeholder", all 10 JVM options present in the launcher, "A copy of the image outside target\ started to ready and exited", 14 of 14 modules declared for the runtime, and the packaged sidecar smoke passed. `regen:licenses:all` after `npm ci`, before this section, changed only the `Generated:` line. The run without a system JDK is taken on the installed candidate.
- [x] **§2 Frontend automation** — on the same tree: `generate:api` (no drift in `schema.d.ts`), `check:i18n`, `build`, `test:unit`, and `test:e2e`, the functional project and then the a11y suite, all passed with no flake and no re-run of a test. The first `test:e2e` launched no browser: `@playwright/test` 1.65.0 wants Chromium revision 1254 and the machine held 1248, so every test stopped at `browserType.launch`. After `npx playwright install chromium` the suite ran whole, on the revision CI uses.
- [x] **§3 Fresh install** — carried by the maintainer's decision of 2026-11-11, not re-taken on this candidate: its installer is the code of `v0.2.0-beta.4` under a new version, and the maintainer took what the moved inputs reach during development, at the latest on `0.2.0-beta.4`, the passes written on the pull requests (#894). Moved since the 2026-11-03 sheet: `lib.rs` (#858, #886) and a comment in `package-sidecar-windows.ps1` (#866). Machine half on this build: Release Candidate Smoke [42988069119](https://github.com/TheVoxRox/mail/actions/runs/42988069119), a fresh install on a clean runner.
- [x] **§3a Installer behaviour** — carried by the maintainer's decision of 2026-11-11, not re-taken on this candidate: its installer is the code of `v0.2.0-beta.4` under a new version, and the maintainer took what the moved inputs reach during development, at the latest on `0.2.0-beta.4`, the passes written on the pull requests (#894). Moved since the 2026-11-03 sheet: one expression of the "Poslední synchronizace" line in `AboutSettings.svelte`, outside its update section (#887). The update smoke vN-1 → vN passed in the same run [42988069119](https://github.com/TheVoxRox/mail/actions/runs/42988069119), from the published `v0.1.0` over its running installation.
- [x] **§3b Updater** — carried from the 2026-11-10 sheet: nothing in its row moved since `v0.2.0-beta.4`, and the signing key is still `068F68E532BCF6DC`. An installation of `v0.2.0-beta.4` on the beta channel takes this release through the updater once it is published, as a check of the channel rather than of the updater.
- [x] **§4 Account flows** — carried by the maintainer's decision of 2026-11-11, not re-taken on this candidate: its installer is the code of `v0.2.0-beta.4` under a new version, and the maintainer took what the moved inputs reach during development, at the latest on `0.2.0-beta.4`, the passes written on the pull requests (#894). Moved since the 2026-11-03 sheet: the account form and its edit page (#860, #863, #865, #868), the wizard's steps (#869 to #871), the username saved without a new password (#864) and the remote-image senders list (#889); `SecurityConfig.java` in comments only (#882). The OAuth clients and the Azure registration are those of the 2026-11-03 sheet.
- [x] **§5 Mail workflows** — carried by the maintainer's decision of 2026-11-11, not re-taken on this candidate: its installer is the code of `v0.2.0-beta.4` under a new version, and the maintainer took what the moved inputs reach during development, at the latest on `0.2.0-beta.4`, the passes written on the pull requests (#894). Moved since the 2026-11-03 sheet: the mail backend and the whole UI (#861, #862, #886, #887, #889; bits-ui 2.20.6 in #872), `tauri-plugin-notification` (#886), jsoup 1.24.1 and commonmark 0.32.0 (#876).
- [x] **§6 Sidecar lifecycle** — carried by the maintainer's decision of 2026-11-11, not re-taken on this candidate: its installer is the code of `v0.2.0-beta.4` under a new version, and the maintainer took what the moved inputs reach during development, at the latest on `0.2.0-beta.4`, the passes written on the pull requests (#894). Moved since the 2026-11-03 sheet: `lib.rs` (#858, #886), which changes no line of the sidecar's spawn, supervision or exit, a comment in `package-sidecar-windows.ps1` (#866), and `sqlite-jdbc` 3.54.1.0 (#857). Machine half on this build: Release Candidate Smoke [42988069119](https://github.com/TheVoxRox/mail/actions/runs/42988069119).
- [x] **§7 Diagnostics** — carried by the maintainer's decision of 2026-11-11, not re-taken on this candidate: its installer is the code of `v0.2.0-beta.4` under a new version, and the maintainer took what the moved inputs reach during development, at the latest on `0.2.0-beta.4`, the passes written on the pull requests (#894). Moved since the 2026-11-03 sheet: the same one expression of `AboutSettings.svelte` as §3a (#887), not **Stáhnout diagnostiku**, and the `zip` crate 9.4.1 that writes the logs archive (#875).
- [x] **§8 Long run** — carried by the maintainer's decision of 2026-11-11, not re-taken on this candidate: its installer is the code of `v0.2.0-beta.4` under a new version, and the maintainer took what the moved inputs reach during development, at the latest on `0.2.0-beta.4`, the passes written on the pull requests (#894). Moved since the 2026-11-03 sheet: `feature/mail/service`, the arrived-mail count of a sync (#886) and remote-image trust off in junk (#889); `SecurityConfig.java` in comments only (#882). §8.2 is the weekly soak, last green on 2026-11-09 ([42609099382](https://github.com/TheVoxRox/mail/actions/runs/42609099382)).
- [x] **§9** — Blockers: none open. Known issues, as in `CHANGELOG.md` and `docs/release-notes/v0.2.0.md`, are the three of 0.2.0-beta.4: Gmail only for accounts on the test list; the transient IMAP connection failure; and a hostile server that can still run the service out of memory when two such accounts sync at once, with the sync of an account paused after three restarts in a row. §3 to §8 are carried by the maintainer's decision, each line saying what moved, and §3b from the 2026-11-10 sheet. Machine half: the signed build [42986497519](https://github.com/TheVoxRox/mail/actions/runs/42986497519) from the tag, and Release Candidate Smoke [42988069119](https://github.com/TheVoxRox/mail/actions/runs/42988069119), a fresh install and the update from the published `v0.1.0` over its running installation, both green. The draft is a stable release, not a prerelease, carrying the installer, `.sig`, `.sha256` and `latest.json`; the installer is built from `d49c12b` on `refs/tags/v0.2.0` by its build provenance, and `npm run release:status` reads `latest.json` as consistent. The scheduled vulnerability scan of 2026-11-10 passed ([42811869793](https://github.com/TheVoxRox/mail/actions/runs/42811869793)). §8a: `npm run check` green on `main`; `PRIVACY.md`, `PRIVACY.en.md`, `SECURITY.md` and `END_USER_README.md` are unchanged since `v0.2.0-beta.4`, so voxrox.org carries their current version; the status badge still reads "Ve vývoji (Beta)", which a closed beta on the stable channel still is. §8b: no new pin or exception since `v0.2.0-beta.4`; `backend/pom.xml` and `frontend/package.json` moved only in the version and the `check:notice` entry, and `frontend/src-tauri/.cargo/audit.toml` is unchanged. Approved: the maintainer, 2026-11-11, by merging #898.

Findings:

- **A promotion in substance, not by the letter of RELEASE_PROCESS.** `git diff --name-only v0.2.0-beta.4 main` lists, beside Markdown and the files `bump:version` writes, the release tooling of #891, #892, #895 and #896 (`frontend/scripts/`, the `check:notice` entry of `frontend/package.json`) and `notice-inputs.json`. None of it is bundled: `tauri.conf.json` bundles `resources/NOTICE.txt` alone, and against `v0.2.0-beta.4` the shipped paths moved only in the version (`backend/src` keeps its object id). The installer this tag builds is the beta's code under a new version.
- **`regen:licenses:all` after `npm ci` changed only the `Generated:` line of `NOTICE.txt`**, discarded per §8a: the inventories and the notice match the tree.
- **This cut takes everything merged since `v0.2.0-beta.4` (`5f3fc39`):** #891 (`npm run check` fails while `NOTICE.txt` is behind an inventory), #892 (a beta takes no manual section), #893 (the beta.4 release decision and notes), #894 (the maintainer's own screen-reader passes count), #895 (§3b taken only when the updater changed) and #896 (a carry capped at 90 days, libraries as inputs). Tooling and documents only.
- **§3 to §8 carry by the maintainer's decision, not by the table.** `npm run release:status` reports each as re-take against the 2026-11-03 sheet, the last to tick them, because every beta since left them unticked (#892). The table cannot see where the passes were taken: the maintainer takes them during development, at the latest on the beta, and this candidate's installer is that beta's code under a new version. Each line names what moved, so a later reader can tell what the decision covered.

### Candidate 2026-11-10 — tag `v0.2.0-beta.4` (see the object ids below)

```text
Platform:  Windows 11 Pro x64, the desktop (§0–§2)
Tester:    machine half automated; §3–§9 are the maintainer's
```

| path                         | object id      |
| ---------------------------- | -------------- |
| `backend/src`                | `92010e86b0ed` |
| `backend/pom.xml`            | `8ab23a24a561` |
| `backend/scripts`            | `1cdffbb52cd9` |
| `frontend/src`               | `66f40ffb9d3c` |
| `frontend/src-tauri`         | `f648a3c8a583` |
| `frontend/package.json`      | `f64bc5d87071` |
| `frontend/package-lock.json` | `6b06678f89c6` |

- [x] **§0 Version** — `npm run bump:version 0.2.0-beta.4` and `npm run check:versions` OK on all seven files.
- [x] **§1 Backend build** — `clean verify` on the tree this cut tags, the version already bumped: 0 failures and 0 errors on surefire and failsafe; the one skip is `MailSyncQresyncDovecotIT` without Docker, which CI runs. SpotBugs reports no bug instance. `mail-backend-0.2.0-beta.4.jar` produced. Sidecar packaged by `npm run sidecar:rebuild:windows` with the OAuth values from `backend/.env`: the application jar and 107 libraries in `lib\`, "Google client-id baked into the launcher; no placeholder", all 10 JVM options present in the launcher, "A copy of the image outside target\ started to ready and exited", 14 of 14 modules declared for the runtime, and the packaged sidecar smoke passed. `regen:licenses:all` after `npm ci` changed `NOTICE.txt` beyond its `Generated:` line (first finding); the cut regenerates it before this section, and a second run after the packaging changed nothing. The run without a system JDK is taken on the installed candidate.
- [x] **§2 Frontend automation** — on the same tree: `generate:api` (no drift in `schema.d.ts`), `check:i18n`, `build`, `test:unit`, and `test:e2e`, the functional project and then the a11y suite, all passed with no flake and no re-run.
- [ ] **§3 Fresh install** — re-take: `frontend/src-tauri/src/lib.rs`, which registers `tauri-plugin-notification` with its command and click handler (#886) and builds the window with WebView2's general autofill off (#858). `backend/scripts/package-sidecar-windows.ps1` moved in a comment only (#866). Machine half: Release Candidate Smoke on the build of this tag.
- [ ] **§3a Installer behaviour** — re-take: `AboutSettings.svelte`, one expression of the "Poslední synchronizace" line outside its update section (#887). The update smoke vN-1 → vN runs as on every candidate; the updater itself is §3b.
- [x] **§3b Updater** — taken 2026-11-10 by the maintainer on the desktop, after this prerelease was published: the installation of `v0.2.0-beta.3` on the beta channel took it through the updater. `mail-frontend.log` records "Sidecar stopped as asked" at 20:45:06 UTC, the hand-over to the installer, and the shell starting again at 20:45:14; `audit.log` records `app_started appVersion=0.2.0-beta.3` at 21:43:20 and `appVersion=0.2.0-beta.4` at 21:45:19 local time, on the same database (`dbSchemaChecksum=186798017`). An installation of `v0.2.0-beta.3` trusts only `068F68E532BCF6DC` (#829), so the update accepting this build's signature shows it signed with that key. This is the first sheet with §3b; later ones carry from it while nothing in its row moves.
- [ ] **§4 Account flows** — re-take: the account form and its edit page (#860, #863, #865, #868), the wizard's steps (#869 to #871), a username saved without a new password and refused for OAuth2 (#864), and the remote-image senders list on the account page (#889). `SecurityConfig.java`, which the OAuth audit's `Code paths` bring in, moved in comments only (#882).
- [ ] **§5 Mail workflows** — re-take: the mail backend and the whole UI moved (#861, #862, #886, #887, #889; bits-ui 2.20.6 in #872). The screen-reader passes over what #861, #862 and #886 to #889 reach, and the hand-run items over the palette and the menus that 0.2.0-beta.3 left untaken, were taken by the maintainer during development (second finding). What only an installed build shows is the Windows notification under the app's name.
- [ ] **§6 Sidecar lifecycle** — re-take: `frontend/src-tauri/src/lib.rs` (#858, #886), which changes no line of the sidecar's spawn, supervision or exit; `package-sidecar-windows.ps1` moved in a comment only (#866). Machine half: Release Candidate Smoke on the build of this tag.
- [ ] **§7 Diagnostics** — re-take: `AboutSettings.svelte`, the same one expression as §3a (#887), not **Stáhnout diagnostiku**.
- [ ] **§8 Long run** — re-take: `feature/mail/service`, the arrived-mail count of a sync (#886) and remote-image trust off in junk (#889); `SecurityConfig.java` moved in comments only (#882). §8.2 is the weekly soak.
- [x] **§9** — Blockers: none open. Known issues, as in `CHANGELOG.md` and `docs/release-notes/v0.2.0-beta.4.md`, are the three of 0.2.0-beta.3: Gmail only for accounts on the test list; the transient IMAP connection failure; and a hostile server that can still run the service out of memory when two such accounts sync at once, with the sync of an account paused after three restarts in a row. Under #892 this beta takes no manual section: §3 to §8 stay unticked and are taken on the candidate that promotes 0.2.0, and the updater itself (§3b since #895) is taken from the desktop's installation of `v0.2.0-beta.3` on the beta channel once this prerelease is published. Machine half: the signed build [42886167132](https://github.com/TheVoxRox/mail/actions/runs/42886167132) from the tag, and Release Candidate Smoke [42888620251](https://github.com/TheVoxRox/mail/actions/runs/42888620251), 23 of 23 on a fresh install and 16 of 16 updating from the published `v0.1.0` over its running installation, with no JVM warning or error in the Tauri log on either start. The draft is a prerelease carrying the installer, `.sig`, `.sha256` and `latest.json`, the installer built from `5f3fc39` on `refs/tags/v0.2.0-beta.4` by its build provenance. The scheduled vulnerability scan of 2026-11-10 passed ([42811869793](https://github.com/TheVoxRox/mail/actions/runs/42811869793)). §8a: `npm run check` green on `main`; `PRIVACY.md` and `PRIVACY.en.md` changed in #886, #887 and #889, and voxrox.org carries their version of 2026-11-10 in both languages; `SECURITY.md` is unchanged since `v0.2.0-beta.3`; `END_USER_README.md` describes the Windows notification and the revocable image trust this release brings; the status badge still reads "Ve vývoji (Beta)". §8b: no new pin or exception, and `frontend/src-tauri/.cargo/audit.toml` is unchanged. `sqlite-jdbc` 3.54.1.0 stays while Spring Boot 4.1.2 manages 3.53.4.0, and each `overrides` entry keeps its condition unmet: openapi-typescript 7.13.0 still on `@redocly/openapi-core` ^1.34.6 and TypeScript ^5, bits-ui 2.20.6 and svelte-toolbelt 0.10.7 on runed ^0.35.1, svelte-i18n 4.0.1 on esbuild ^0.19.2. Approved: the maintainer, 2026-11-10, by merging #893.

Findings:

- **`NOTICE.txt` had fallen behind the inventories it is written from.** #872, #873, #875, #876 and #886 each regenerated the license list they touch, and none ran `regen:notice`, so the notice the installer carries stayed at the tree of #857 (2026-11-07): 490 components where the tree has 502, with jsoup 1.23.2, bits-ui 2.20.2, `zip` 9.3.0 and no `tauri-plugin-notification`. The cut regenerates it in its own commit, before §1; no license group is added or dropped. §8a is still the first place this shows: a dependency pull request refreshes the inventories and nothing makes it refresh the notice.
- **The screen-reader passes the pull requests left open were taken during development.** #861, #862, #869, #886, #887 and #889 each say in their description that no screen-reader pass was taken: the Windows notification and a click on it bringing the window back, the blocked-images banner with its sentence on open and Ctrl+Shift+W, the pane toggle at the foot of the rail, "Vytisknout" in the row actions menu, the account wizard's first step. That is the note of the session that wrote the change, which cannot listen, not the state of the change. The maintainer heard each of them during development, before this cut, and took the hand-run §5 items over the palette and the menus that the 2026-11-03 sheet left untaken (stated 2026-11-10, #894). None of it waits for the promotion's pass. The cut had listed them as unheard, read from those notes alone. The one thing only an installed build shows is the Windows notification under the app's name, since a dev build's toast is attributed to Windows PowerShell; unless it was heard in an installed build already, it is seen on the desktop's installation, which §3b brought to this beta.
- **This beta takes no manual section (#892).** The rule changed after the tag: a beta runs the machine half and §9, and §3 to §8 are taken once, on the stable candidate. Their lines above stay unticked and name what moved since the 2026-11-03 sheet; the 0.2.0 candidate re-takes what moved since then, a change only in comments no longer counted.
- **The first candidate with `tauri-plugin-notification`.** #886 adds the plugin with one Rust command and a click handler, and no permission in `frontend/src-tauri/capabilities/default.json`; the updater audit's ledger acknowledges it. Release Candidate Smoke starts and stops the app, but nothing in it raises a notification, so the toast, its sound and the click are §5's to take by hand.
- **The IMAP/SMTP audit's ledger holds 6 of its 8 acknowledgements.** A fix that merges during this beta under its `Code paths` and needs two more reaches the cap, and then only re-verifying the audit clears `check:audits`.
- **This cut takes everything merged since `v0.2.0-beta.3` (`63159d4`):** #853 and #854 (the beta.3 release decision, notes and updater re-takes); #855 and #857 (the SBOM job, SQLite 3.54.1 for the nightly scan's CVEs); #858 to #865 and #868 to #871 (WebView2 autofill off, the account edit page and the wizard read the way a screen reader needs, a username saved without a new password, the pane toggle, Print in the row menu); #866 and #867 (the AOT cache decision, comment-only changes outside audit drift); #872 to #878 (dependency updates: bits-ui 2.20.6, Tailwind 4.3.4, jsoup 1.24.1, commonmark 0.32.0, `zip` 9.4.1, jsdom 31, build plugins, CI actions); #879 (`tauri:build` checks the sidecar first); #880 to #882 and #884 (the updater, crypto and OAuth audits re-verified, the OAuth claims pinned by tests); #885 and #888 (the AOT step's native access, Flyway's login-only repositories); #886 and #887 (the Windows notification for new mail, the toast for arrived mail by account name); and #889 (remote-image trust revocable, named and off in junk). Each fix that merges from here adds its number to the next item.
- **Waiting for the next cut:** #891 (`npm run check` fails while `NOTICE.txt` is behind a license inventory; tooling only, nothing that ships changes); #892 (a beta takes no manual section, and `release:status` no longer counts a change only in comments; tooling and documents only).

### Candidate 2026-11-03 — tag `v0.2.0-beta.3` (see the object ids below)

```text
Platform:  Windows 11 Pro x64, the laptop (§0–§2)
Tester:    machine half automated; §3–§9 are the maintainer's
```

| path                         | object id      |
| ---------------------------- | -------------- |
| `backend/src`                | `481890fb4ad1` |
| `backend/pom.xml`            | `49483b973bdf` |
| `backend/scripts`            | `8a0fe4f8bdc1` |
| `frontend/src`               | `d31f9644aa92` |
| `frontend/src-tauri`         | `92b385ec185f` |
| `frontend/package.json`      | `9db5a16da5e7` |
| `frontend/package-lock.json` | `838523a45cd3` |

- [x] **§0 Version** — `npm run bump:version 0.2.0-beta.3` and `npm run check:versions` OK on all seven files.
- [x] **§1 Backend build** — `clean verify` on the tree this cut tags, the version already bumped: 0 failures and 0 errors on surefire and failsafe; the one skip is `MailSyncQresyncDovecotIT` without Docker, which CI runs. SpotBugs reports no bug instance. `mail-backend-0.2.0-beta.3.jar` produced. Sidecar packaged by `npm run sidecar:rebuild:windows` with the OAuth values from `backend/.env`: the application jar and 107 libraries in `lib\`, "Google client-id baked into the launcher; no placeholder", all 10 JVM options present in the launcher, "A copy of the image outside target\ started to ready and exited", 14 of 14 modules declared for the runtime, and the packaged sidecar smoke passed. `regen:licenses:all` after `npm ci` and the packaging changed nothing: #844 to #846 had already caught the inventories and `NOTICE.txt` up. The run without a system JDK is taken on the installed candidate.
- [x] **§2 Frontend automation** — on the same tree: `generate:api` (no drift in `schema.d.ts`), `check:i18n`, `build`, `test:unit`, and `test:e2e`, the functional project and then the a11y suite, all passed with no flake and no re-run.
- [x] **§3 Fresh install** — machine half: Release Candidate Smoke [41646566234](https://github.com/TheVoxRox/mail/actions/runs/41646566234) on the build of this tag, 23 of 23 checks, the installer from the draft with its SHA-256 and build provenance verified for `refs/tags/v0.2.0-beta.3` at `63159d4`; no JVM warning or error in the Tauri log on either start. Its starts run on the shell's new `wry`, `tao`, `tokio` and `dirs` (#844, #845; second finding). The rest carried from the 2026-11-02 sheet: nothing §3 rests on moved (`npm run release:status`).
- [x] **§3a Installer behaviour** — the installer half of the update smoke vN-1 → vN: Release Candidate Smoke's update job in the same run, 16 of 16, from the published `v0.1.0` over its running installation with `/P /UPDATE`. The contact and `crypto.bin` were kept, the updated installation reached ready and matched a fresh install file for file, nothing of 0.1.0 was left, and the 0.1.0 installer refused to go back (exit 2). **The updater itself, taken after publishing (§9, #836):** with the prerelease published, Beta Channel Manifest [41694741942](https://github.com/TheVoxRox/mail/actions/runs/41694741942) pointed `beta/latest.json` at it and Release Channel Check [41694741927](https://github.com/TheVoxRox/mail/actions/runs/41694741927) passed. On the desktop the maintainer's installation of `v0.2.0-beta.2`, switched to Beta in Settings → About, found this release through **Zkontrolovat aktualizace**, downloaded it, accepted its signature and handed over to the installer (2026-11-03). The shell and sidecar of beta.2 ended ("Sidecar stopped as asked" in the Tauri log), the installation registered `0.2.0-beta.3`, its first start reached ready (`app_started appVersion=0.2.0-beta.3` in `audit.log`), and the channel stayed Beta. The startup-check box that #842 moved reads unticked against `UpdateStartupCheck` = 0 and on one line with its label in NVDA browse mode; ticking and unticking it left the value at 0. The rest carried from the 2026-11-02 sheet: nothing else §3a rests on moved.
- [x] **§4 Account flows** — re-taken where #842 and #843 reach, by the maintainer on the desktop's updated installation (2026-11-03): a PASSWORD account through the predefined provider (Seznam), its server-mode radios and signature box read on one line with their text in NVDA, connected and synced its six folders; opened for editing, its active box the same; deleted cleanly (credentials evicted from the cache, both IMAP lanes closed); and added again with a password, connection test first. A Google OAuth account signed in through the loopback redirect with the client id baked into this build and synced, which re-takes the blocking Google item. Not taken by hand: saving an account through **Vlastní nastavení**. Both PASSWORD accounts went in through the provider template (`providerId` set), and the hand-off named the radio "Vlastní server", which it is not called. The switch to it is what #842 changed; `accounts.functional.e2e.ts` (the toggle from provider to custom and back) and `a11y.e2e.ts` (the radios' roles and names, the custom mode's errors) cover it and passed in §2 and in CI. The save itself carries from the 2026-11-02 sheet, as does the rest of §4: nothing under the OAuth audit's `Code paths` or in `application.properties` moved.
- [x] **§5 Mail workflows** — carried from the 2026-11-02 sheet by the maintainer's decision (2026-11-03), with what this sitting covered: two real accounts synced on the updated installation (Seznam over a password, 239 messages in six folders; Gmail over OAuth with its localized `[Gmail]/` folders), and NVDA read the checkboxes and radios #842 reworked on one line with their labels in the account form and About. What #843, #848, #849 and #850 change in §5's scope (the command palette, every menu, Appearance's selects, the start) is covered by `palette.functional.e2e.ts`, `row-actions-menu.functional.e2e.ts`, `root-redirect.svelte.test.ts` and `a11y.e2e.ts`, which passed in §2 and in CI; the hand-run items over them were not taken on this candidate (see the findings).
- [x] **§6 Sidecar lifecycle** — machine half: Release Candidate Smoke [41646566234](https://github.com/TheVoxRox/mail/actions/runs/41646566234); killing `voxrox-mail.exe` alone took the sidecar with it, on the shell's new `tokio` (#844). The rest carried from the 2026-11-02 sheet: nothing §6 rests on moved.
- [x] **§7 Diagnostics** — machine half: the diagnostic dump in Release Candidate Smoke carries every section. On the desktop's updated installation (2026-11-03), after §4: `npm run release:scan-logs` over its logs, rotated files included, found no CRITICAL audit record, no ERROR and no leak; its one WARN group is the deliberate `[API] START` line of the account deletion. The dump from `/api/internal/diagnostic-dump` holds `manifest.json`, `summary.json`, `accounts.json`, `folder-sync-states.json`, `message-counts.json`, `runtime.json`, `threads.txt` and `logs/` with `mail.log`, `mail-frontend.log`, `audit.log` and the rotated files, every log `complete` in the manifest. None of its files holds an unmasked address, the session API key or an OAuth token, and the scan over its `logs/` is clean. #842 moved only the startup-check box in `AboutSettings.svelte` (§3a), not **Stáhnout diagnostiku**, so the dump was taken through the endpoint. The failed-start item (**Uložit logy**) carried from the 2026-11-02 sheet.
- [x] **§8 Long run** — §8.1 carried from the 2026-11-02 sheet: nothing §8 rests on moved. §8.2 is replaced by the weekly soak (see §8.2), whose last scheduled run passed on 2026-10-31 ([41190398430](https://github.com/TheVoxRox/mail/actions/runs/41190398430)).
- [x] **§9** — Blockers: none open. Known issues, as in `CHANGELOG.md` and `docs/release-notes/v0.2.0-beta.3.md`, are the three of 0.2.0-beta.2: Gmail only for accounts on the test list; the transient IMAP connection failure; and a hostile server that can still run the service out of memory when two such accounts sync at once, with the sync of an account paused after three restarts in a row. Accepted, a departure from RELEASE_PROCESS step 6: §3a, §4, §5 and §7 are taken after publishing, on the desktop's installation of `v0.2.0-beta.2` once the updater has taken it to this release. That one sitting gives the updater item (#836) and the re-takes on the build the beta reaches. The prerelease reaches only installations switched to Beta; a blocker found there is a roll-forward to the next beta, and 0.2.0 is not promoted before these sections and #836 are ticked. Named, not a risk: the scheduled vulnerability scan of 2026-11-03 ([41628164321](https://github.com/TheVoxRox/mail/actions/runs/41628164321), #852) failed in its SBOM job on `ESTRICTALLOWSCRIPTS`, because `npx` installed cyclonedx-npm under the `frontend/.npmrc` of #847 and stopped on libxmljs2's build script — tooling, not a finding. npm audit and cargo audit passed on the same run; OWASP was cancelled on the NVD timeout; the backend's dependencies have not moved since the green scan of 2026-11-02, only its version. §8a: `npm run check` green; `PRIVACY*.md`, `SECURITY.md` and `END_USER_README.md` unchanged since `v0.2.0-beta.2`, so voxrox.org needs no resync. §8b: no new pin or exception — `frontend/package.json` gained `allowScripts`, not an override. Approved: the maintainer, 2026-11-03.

Findings:

- **The first candidate the §3a updater item can be taken on (#836).** Installations of `v0.2.0-beta.2` are the first to trust `068F68E532BCF6DC`, the key this candidate is signed with. Once it is published as a prerelease, an installation of `v0.2.0-beta.2` switched to the beta channel takes it through the updater: the check, the download, the signature, the hand-over to the installer. That is the evidence for §3a and for #836, which blocks the promotion to 0.2.0. Installations of `v0.1.0` and `v0.2.0-beta.1` still install by hand.
- **The shell's crates moved under no section's input.** #844 takes `wry` 0.57.1, `tao` 0.37.2 and `tokio` 1.54.1, the webview, the window and the runtime the shell runs on, and #845 moves the shell to `dirs` 7, which resolves the data folder. `Cargo.lock` is not in the table, so `npm run release:status` reports nothing for them; Release Candidate Smoke's starts, its kill and the update over a running installation run on them. Whether §3 or §6 take them by hand is the maintainer's decision.
- **The UI moved where §3a, §4, §5 and §7 rest.** #842 and #843 change the markup of the account form, `AboutSettings.svelte` and other form controls, and #849 and #850 the command palette and every menu. Which items are re-taken is `npm run release:status`'s report and the maintainer's decision.
- **This cut takes everything merged since `v0.2.0-beta.2` (`f66d8f0`):** #834 (the beta.2 release decision and notes); #824 (tailwind-variants 4.0.0); #835 and #841 (`todo.md` closed and retired); #842, #843, #848, #849 and #850 (checkboxes in NVDA, form control names, the start that pulled back into the mailbox, the command palette, menu focus); #844, #845 and #846 (the shell's lockfile, `dirs` 7, license lists from `cargo tree`); and #847 (install scripts only where `allowScripts` allows, updater audit 1.25), which also made the docs-only correction the 2026-11-02 sheet left waiting. Each fix that merges from here adds its number to the next item.
- **The cut left §3 to §9 out of this sheet.** Earlier cuts wrote them unticked; without them `npm run release:status` read the sheet as complete, printed no carry report and sent the operator on to the release notes. The verdicts above come from its carry judgement run with the lines put back: §3, §6 and §8 carry from the 2026-11-02 sheet; §3a and §7 re-take on `AboutSettings.svelte`, §4 on the account form, §5 on `frontend/src/routes` and `frontend/src/lib/components`.
- **§5's hand-run items over the reworked UI were not taken on this candidate.** Ctrl+K in the shell with its focus return, the NVDA pass over the message list, an open message and compose, and the moves checked at the provider all run over what #849 and #850 changed: the palette and every menu. Their automated suites passed; whether they are taken by hand on the beta before 0.2.0 is promoted is the maintainer's call.
- **`previousAppVersion` stays `<none>` across an update while V1 is the only migration.** The `app_started` record after the update named no version updated from: it reads the newest pre-migration backup, and a backup is taken only when a migration is pending, which no update does before the first `V2+`. The beta.1 sheet's first finding expected the record to serve as the evidence of the version updated from; until a `V2+` migration ships, the evidence is the pair of `app_started` records, here `0.2.0-beta.2` and then `0.2.0-beta.3`.
- **The installation the updater took held no account.** Its data folder dated from a fresh install of `v0.2.0-beta.1` that had never been given one, so on the desktop the update kept the settings (the channel, `UpdateStartupCheck`) and `crypto.bin`; that mail and contacts survive is Release Candidate Smoke's update job's evidence.

### Candidate 2026-11-02 — tag `v0.2.0-beta.2` (see the object ids below)

```text
Platform:  Windows 11 Pro x64, the laptop (§0–§2)
Tester:    machine half automated; §3–§9 are the maintainer's
```

| path                         | object id      |
| ---------------------------- | -------------- |
| `backend/src`                | `e7f162b1f756` |
| `backend/pom.xml`            | `45d8e969d6f5` |
| `backend/scripts`            | `8a0fe4f8bdc1` |
| `frontend/src`               | `28dca14833bc` |
| `frontend/src-tauri`         | `f5733a9c964a` |
| `frontend/package.json`      | `95e29ae3991b` |
| `frontend/package-lock.json` | `b0dfdfa87c0e` |

- [x] **§0 Version** — `npm run bump:version 0.2.0-beta.2`, which since #818 writes both lockfiles too, and `npm run check:versions` OK on all seven files.
- [x] **§1 Backend build** — `clean verify` on the tree this cut tags, the version already bumped: 0 failures and 0 errors on surefire and failsafe; the one skip is `MailSyncQresyncDovecotIT` without Docker, which CI runs. SpotBugs reports no bug instance. `mail-backend-0.2.0-beta.2.jar` produced. Sidecar packaged by `npm run sidecar:rebuild:windows` with the OAuth values from `backend/.env`: the application jar and 107 libraries in `lib\`, "Google client-id baked into the launcher; no placeholder", all 10 JVM options present in the launcher, "A copy of the image outside target\ started to ready and exited", 14 of 14 modules declared for the runtime, and the packaged sidecar smoke passed. `regen:licenses:all` after `npm ci` and the packaging moved exactly the dependency bumps this cut takes: `@tauri-apps/plugin-shell` 2.6.0 and `@sveltejs/kit` 3.1.1 on the npm side; `tauri-plugin-shell` 2.6.0, `tauri-plugin-single-instance` 2.5.5, `tauri-plugin-updater` 2.14.1, and `zip` 9.1.3 with `typed-path` 0.13.0 on the cargo side. The backend inventory did not change. The run without a system JDK is taken on the installed candidate.
- [x] **§2 Frontend automation** — on the same tree: `generate:api` (no drift in `schema.d.ts`), `check:i18n`, `build`, `test:unit`, and `test:e2e`. The first `test:e2e` failed one functional test on a `waitForURL` timeout (third finding). A second full run, the functional project and then the a11y suite, passed with no failure.
- [x] **§3 Fresh install** — machine half: Release Candidate Smoke [41453536494](https://github.com/TheVoxRox/mail/actions/runs/41453536494) on the build of this tag, 23 of 23 checks, the installer from the draft with its SHA-256 and build provenance verified for `refs/tags/v0.2.0-beta.2` at `f66d8f0`; no JVM warning or error in the Tauri log on either start. On the laptop the maintainer installed the candidate by hand over 0.2.0-beta.1 (2026-11-02), the installer checked first against its `.sha256` and with `gh attestation verify`; it started, nothing reported. The rest carried from the 2026-11-01 sheet: nothing §3 rests on moved since (`npm run release:status`).
- [x] **§3a Installer behaviour** — the installer half of the update smoke vN-1 → vN: Release Candidate Smoke's update job in the same run, 16 of 16, from the published `v0.1.0` over its running installation with `/P /UPDATE`. The contact and `crypto.bin` were kept, the updated installation reached ready and matched a fresh install file for file, nothing of 0.1.0 was left, and the 0.1.0 installer refused to go back (exit 2). The rest carried from the 2026-11-01 sheet: nothing §3a rests on moved. **The updater itself is not taken on this candidate:** installations of 0.1.0 and 0.2.0-beta.1 trust the retired `AA238C4CC59B9906`, so no installation can take this build through it — §9.
- [x] **§4 Account flows** — carried from the 2026-11-01 sheet: nothing under the OAuth audit's `Code paths` or in `application.properties` moved, and the OAuth clients and the Azure registration are the ones that sheet signed in with.
- [x] **§5 Mail workflows** — re-taken where `@sveltejs/kit` 3.1.1 (#823) reaches, by the maintainer on the installed candidate (2026-11-02), nothing reported: the screen-reader pass over the message list, an open message and compose; the command palette (Ctrl+K) and its focus return; Settings → About and the update channel switch; a Markdown message sent to a real recipient; and an attachment saved through the desktop dialog. The rest carried from the 2026-11-01 sheet by the maintainer's decision (2026-11-02): the mail and contact backend under §5's paths did not move, so the full sync, the moves checked at the provider, the 30 MB attachment and the vCard round trip stand.
- [x] **§6 Sidecar lifecycle** — machine half: Release Candidate Smoke [41453536494](https://github.com/TheVoxRox/mail/actions/runs/41453536494); killing `voxrox-mail.exe` alone took the sidecar with it. `tauri-plugin-shell` 2.6.0 (#822, #825), which starts the sidecar, is not among §6's inputs, and the smoke's starts, its kill and the update over a running installation all ran on it. The rest carried from the 2026-11-01 sheet: nothing §6 rests on moved.
- [x] **§7 Diagnostics** — machine half: the diagnostic dump in Release Candidate Smoke carries every section. The rest carried from the 2026-11-01 sheet: nothing §7 rests on moved.
- [x] **§8 Long run** — §8.1 carried from the 2026-11-01 sheet: nothing §8 rests on moved. §8.2 is replaced by the weekly soak (see §8.2), whose last scheduled run passed on 2026-10-31 ([41190398430](https://github.com/TheVoxRox/mail/actions/runs/41190398430)).
- [x] **§9** — Blockers: none open. Known issues, as in `CHANGELOG.md` and `docs/release-notes/v0.2.0-beta.2.md`, are the three of 0.2.0-beta.1: Gmail only for accounts on the test list; the transient IMAP connection failure; and a hostile server that can still run the service out of memory when two such accounts sync at once, with the sync of an account paused after three restarts in a row. Accepted risk: the §3a updater item, which no earlier installation can take because they trust the retired key; it is taken from an installation of this candidate to the next release, before that one is promoted. Named, not a risk: the functional test that failed once under the full suite (third finding). Approved: the maintainer, 2026-11-02.

Findings:

- **The first signed build of the two-job workflow and the first signed with the new updater key.** #828 to #831 changed how a release is built and signed, and the workflow runs only from a release tag, so this candidate's signed build is its first run: the build job without the key, the publish job in the `release` environment, the tag-on-`main` check, and the signature made by `tauri signer sign`. Installations of `v0.2.0-beta.1` and `v0.1.0` trust the retired `AA238C4CC59B9906`. This candidate is therefore installed by hand over them, and the §3a updater item is taken from an installation of this candidate to the next release, the first update checked against `068F68E532BCF6DC`.
- **§5 rests on `@sveltejs/kit`, which #823 moves from 3.1.0 to 3.1.1.** Whether §5 carries is `npm run release:status`'s report and the maintainer's decision.
- **A functional test failed once under the full suite.** `palette.functional.e2e.ts`, "umí navigovat do Nastavení přes filtrovaný příkaz", waited 30 s for the Settings URL. It passed 5 of 5 in isolation (`--repeat-each=5`, the file 100 of 100), in the second full run, and in CI on `main` for the same dependency set. Not a blocker; watch it on the next runs.
- **This cut takes everything merged since `v0.2.0-beta.1` (`648a438`):** #821 (the beta.1 release decision and notes); #828, #829, #830 and #831 (the signing split, the `release` environment and the new key, the tag-on-`main` check, immutable releases); #832 (updater audit 1.24, with the `v*` tag ruleset); and the dependency bumps #822, #823, #825, #826 and #827. Each fix that merges from here adds its number to the next item.
- **Waiting for the next cut:** a docs-only correction. U-2's description and a comment in `windows-signed-release.yml` say `npm ci` runs the install scripts of the whole dependency tree. npm 11.20, here and in CI, skips those that `allowScripts` does not cover, so none of the tree's two ran (`es5-ext`, `esbuild`). The dependency code the build job runs is vite's plugins, the crates' build scripts and Maven's plugins.

### Candidate 2026-11-01 — tag `v0.2.0-beta.1` (see the object ids below)

```text
Platform:  Windows 11 Pro x64, the desktop (§0–§2)
Tester:    machine half automated; §3–§9 are the maintainer's
```

| path                         | object id      |
| ---------------------------- | -------------- |
| `backend/src`                | `e7f162b1f756` |
| `backend/pom.xml`            | `b9f41b12f13b` |
| `backend/scripts`            | `8a0fe4f8bdc1` |
| `frontend/src`               | `1dbaab55e06e` |
| `frontend/src-tauri`         | `5b426e68f08b` |
| `frontend/package.json`      | `8cb96b3e0d5f` |
| `frontend/package-lock.json` | `dba15649aabf` |

- [x] **§0 Version** — `npm run bump:version 0.2.0-beta.1`, and `npm run check:versions` OK on all five files. The script writes neither lockfile, so both took the version by hand (`npm install --package-lock-only`, `cargo update -w`), which moved nothing else in either. Unchanged by the re-cut, which keeps the version.
- [x] **§1 Backend build** — `clean verify` on `main` at `f9e0f93` (#819), the tree this re-cut tags: 0 failures and 0 errors on surefire and failsafe; the one skip is `MailSyncQresyncDovecotIT` without Docker, which CI runs. SpotBugs reports no bug instance. `mail-backend-0.2.0-beta.1.jar` produced. Sidecar packaged as the signed build now packages it, extracted and without an AOT cache (#819), with the OAuth values from `backend/.env`: the application jar and 107 libraries in `lib\`, "Google client-id baked into the launcher; no placeholder", all 10 JVM options present in the launcher, "A copy of the image outside target\ started to ready and exited", and 14 of 14 modules declared for the runtime. `regen:licenses:all` after `npm ci` and the packaging changed nothing; the first cut had caught the backend list and `NOTICE.txt` up with what merged since 2026-10-18. The run without a system JDK is taken on the installed candidate.
- [x] **§2 Frontend automation** — on `main` at `f9e0f93`, the version already bumped: `generate:api` (no drift in `schema.d.ts`), `check:i18n`, `build`, `test:unit`, and `test:e2e`, the functional project and then the a11y suite, all passed with no flake and no re-run. The first cut took §2 before the bump, which could not see two tests that held the version as `0.1.0`, `readiness.test.ts` and the About page in `boot.functional.e2e.ts`; CI and the pre-push gate found them, and both now read `CLIENT_VERSION`.
- [x] **§3 Fresh install** — machine half: Release Candidate Smoke [41348557084](https://github.com/TheVoxRox/mail/actions/runs/41348557084) on the build of this tag, 23 of 23 checks, the installer from the draft with its SHA-256 and build provenance verified for `refs/tags/v0.2.0-beta.1` at `648a438`; no JVM warning or error in the Tauri log on either start. The rest taken by hand on the installed candidate by the maintainer (2026-11-01), who reported nothing.
- [x] **§3a Installer behaviour** — the installer half of the update smoke vN-1 → vN: Release Candidate Smoke's update job in the same run, 16 of 16, from the published `v0.1.0` over its running installation with `/P /UPDATE`, the contact and `crypto.bin` kept, the updated installation at ready and file for file a fresh install, nothing of 0.1.0 left, and the 0.1.0 installer refusing to go back (exit 2). The rest of the section by hand per the maintainer (2026-11-01), nothing reported. **The updater itself** (the check against the beta channel's `latest.json`, the download, its signature, the prompt to the installer) can only be taken once the prerelease is published — §9.
- [x] **§4 Account flows** — taken by hand on the installed candidate by the maintainer (2026-11-01), nothing reported.
- [x] **§5 Mail workflows** — taken by hand on the installed candidate by the maintainer (2026-11-01), nothing reported.
- [x] **§6 Sidecar lifecycle** — machine half: Release Candidate Smoke [41348557084](https://github.com/TheVoxRox/mail/actions/runs/41348557084), killing `voxrox-mail.exe` alone took the sidecar with it. The rest by hand per the maintainer (2026-11-01), nothing reported.
- [x] **§7 Diagnostics** — machine half: the diagnostic dump in Release Candidate Smoke carries every section. The rest by hand per the maintainer (2026-11-01), nothing reported.
- [x] **§8 Long run** — §8.1 by hand per the maintainer (2026-11-01), nothing reported. §8.2 is replaced by the weekly soak (see §8.2), whose last scheduled run passed on 2026-10-31 ([41190398430](https://github.com/TheVoxRox/mail/actions/runs/41190398430)).
- [x] **§9** — Blockers: none open. Known issues, as in `CHANGELOG.md` and `docs/release-notes/v0.2.0-beta.1.md`: Gmail only for accounts on the test list; the transient IMAP connection failure; a hostile server can still run the service out of memory when two such accounts sync at once, with the sync of an account paused after three restarts in a row. Accepted risk: the updater itself is taken on the beta channel from an installation of `v0.1.0` right after publishing and before the beta is announced (§3a); a prerelease reaches only installations switched to Beta. Named, not a risk: the scheduled vulnerability scans of 2026-10-29 and 2026-10-30 failed on DOMPurify in the swagger-ui webjar, which only the dev build serves, fixed by #810 and green on `main` by hand ([41331419332](https://github.com/TheVoxRox/mail/actions/runs/41331419332)). Approved: the maintainer, 2026-11-01.

Findings:

- **Blocker of the first cut, fixed: the installed backend did not start off the build machine (#819).** Release Candidate Smoke [41341411496](https://github.com/TheVoxRox/mail/actions/runs/41341411496) failed both jobs on the tag at `e3283f7`, a fresh install and the update from `v0.1.0`: the sidecar stopped in Spring Boot's `JarLauncher` on a null `CodeSource` location, because on JDK 25 a class loaded from an AOT cache takes its code source from the directory the cache was trained in (JDK-8376576, fixed in JDK 28). Reproduced locally by moving the image and renaming the training directory. The tag and its draft were deleted unpublished; the backend now ships extracted and without a cache, and packaging starts a copy of the image outside the build tree. Release Candidate Smoke on this cut's build is the evidence that it starts installed.
- **The first release that updates from a predecessor.** The §3a update smoke vN-1 → vN, accepted in §9 of `v0.1.0` for want of a previous version, is taken on this candidate: Release Candidate Smoke's update job from `v0.1.0`, and the updater itself on the beta channel from an installation of `v0.1.0` before the beta is announced.
- **Found and fixed while cutting: `previousAppVersion` in the `app_started` audit record would have named the new version after the first update (#816).** The backup a version takes before migrating is the newest file when the record is written; the record now skips it. §3a's update smoke on the beta channel can read the record as the evidence of the version updated from.
- **§0–§2 taken before the bump cannot see a test that holds the version.** Two did (§2), found by the pre-push gate and by CI on the cut's pull request rather than by §2. Until no test hard-codes it, the next cut runs `test:unit` and `test:e2e` once more after `bump:version`.
- **This cut takes everything merged since `v0.1.0`:** the pull requests #752 to #819, among them the first new features (#797, #804, #805, #814, #815). Each fix that merges from here adds its number to the next item.
- **Waiting for the next cut:** #828 and #829. The next signed build is the first run of the two-job workflow and the first signed with the new updater key, `068F68E532BCF6DC` (#829). Installations of this tag and of `v0.1.0` trust the retired `AA238C4CC59B9906`, so the §3a updater item cannot be taken from them: the next candidate is installed by hand over them, and the updater itself is taken between two releases signed with the new key.

### Candidate 2026-10-19 — tag `v0.1.0` (see the object ids below)

```text
Platform:  Windows 11 Pro x64, the desktop (§0–§2)
Tester:    machine half automated; §3–§9 are the maintainer's
```

| path                         | object id      |
| ---------------------------- | -------------- |
| `backend/src`                | `0812dec49210` |
| `backend/pom.xml`            | `231ed8a68720` |
| `backend/scripts`            | `28a0fb115d0c` |
| `frontend/src`               | `93f49e5bbcfe` |
| `frontend/src-tauri`         | `0895a400510b` |
| `frontend/package.json`      | `e220104666cd` |
| `frontend/package-lock.json` | `4881be6f20f8` |

- [x] **§0 Version** — `npm run check:versions` OK, `0.1.0` on all five files; unchanged by this cut, which re-takes the same version.
- [x] **§1 Backend build** — `clean verify` green: surefire 1686 and failsafe 168, 0 failures and 0 errors on both. The one skip is `MailSyncQresyncDovecotIT` without Docker, the local condition #511 documents; CI runs it. SpotBugs reports no bug instance. `mail-backend-0.1.0.jar` produced; sidecar packaged with `-EnableAotCache`, as the signed build packages it, with the launcher, `app/`, `runtime/` and the production Google client-id — the packaging step’s own checks report "Google client-id baked into the launcher; no placeholder", all 10 JVM options present in the launcher, "The JVM mapped app\mail.aot from outside the image directory and started on it", and 14 of 14 modules declared for the runtime. `regen:licenses:all` ran after `npm ci` and the packaging and changed no inventory: its only output was the date in `NOTICE.txt` and the order of the two `sqlite-jdbc` classifiers, both left as they were. The run without a system JDK: on the laptop the installed sidecar loads `jvm.dll` from its own `runtime\` although `JAVA_HOME` names a system JDK; a machine with no JDK at all ran the 2026-10-13 build.
- [x] **§2 Frontend automation** — `generate:api` (regenerated `schema.d.ts` with no drift), `check:i18n` (784 keys), `build`, and `test:e2e`, which is the wrapper that runs the functional project (336 passed) and then the a11y suite (168 passed). All green, no flake and no re-run.
- [x] **§3 Fresh install** — machine half: Release Candidate Smoke [39305458066](https://github.com/TheVoxRox/mail/actions/runs/39305458066) on the build of this tag. On the laptop with the previous installation removed: the installer from the draft, SHA-256 `c1e5bed8…888d` matching its `.sha256` and `gh attestation verify` naming `refs/tags/v0.1.0` at `0d84ec6`; first start ready in 8 s, no error dialog, `crypto.bin`, `session.json` with a random port, `.ready`, health 200, `webview\` and `logs\`, no `org.voxrox*` folder (`audit.log`: `crypto_bootstrapped`, `app_started … previousAppVersion=<none>`). `mail-frontend.log` does carry the JVM's AOT cache warning — first finding below.
- [x] **§3a Installer behaviour** — carried from the 2026-10-13 sheet by the maintainer's decision (2026-10-20): since `8728d51` the template changed only in the reinstall cleanup and the downgrade block (#729), not in its pages, so no UAC prompt, the language, the privacy page and its answer stand. On this install: both shortcuts point at `voxrox-mail.exe`, the uninstall entry names it, `UpdateStartupCheck` is written, and `latest.json` on the draft names 0.1.0 with the installer's `.sig` as its signature. A silent reinstall of the same version: Release Candidate Smoke. **Not taken:** the downgrade block, for want of an older installer, and the update smoke vN-1 → vN — §9.
- [x] **§4 Account flows** — Google sign-in against a real account on this build (`audit.log`: `account_create`, `oauth2_login`, `token_refresh`), so Google accepts the client-id the launcher carries, none of its three OAuth values a placeholder; a seznam.cz password account from its preset. The rest carried from the 2026-10-13 sheet: nothing under the OAuth audit's `Code paths` or in `application.properties` changed since `8728d51`, and the three OAuth secrets date from 2026-06-17. The account form with a screen reader (#733) per the maintainer, who reported nothing on it; #735 removes the template list together with its i18n keys, and #746 is covered by the functional suite.
- [x] **§5 Mail workflows** — the screen reader pass on SvelteKit 3 (#721), the skip link a second time (#742) and forgetting a history suggestion (#747), per the maintainer: Esc does not reliably close an open message (second finding), nothing else reported. #722 is covered by `MarkdownBodyRendererTest`; #737 changes colour only and was not taken by hand. The rest carried from the 2026-10-13 sheet by the maintainer's decision (2026-10-20).
- [x] **§6 Sidecar lifecycle** — on this install: the sidecar's JVM killed with `Stop-Process`, restarted on its own and healthy 13 s later, with one launcher and one JVM after it (#718); killed four times within a minute, the error view reads "Službu aplikace ukončil systém (kód -1)" (#734) and **Restartovat službu** restored health and `/api/v1/accounts`; a file that is not a database put in as `mail.db`: exit 65 once, no restart, the view says the database is damaged and offers **Uložit logy** (#734), and the database put back started healthy. The Restart of the boot views not reaching the next backend as a crash (#750) is the independent pass's measurement on this tag (#752); killing `voxrox-mail.exe` with the sidecar following it is Release Candidate Smoke's; the reboot during a sync is carried from the 2026-10-13 sheet.
- [x] **§7 Diagnostics** — the dump from `/api/internal/diagnostic-dump` holds every entry §7 lists plus `client-boot.json` and `startup-timings.json`, which carries `processStartedAt`; `manifest.json` gives the three logs as `complete` with no replacement. `release:scan-logs` over its `logs/`: 0 leaks, and the 2 CRITICAL, 2 ERROR and 2 WARN all come from the deliberately damaged database. **Uložit logy** on the error view of a backend that never started: `voxrox-mail-logs-<UTC time>.zip` in Downloads with `logs/` (three logs, stored) and `about.txt`, its `mail-frontend.log` holding the `Sidecar stderr:` lines and `Sidecar exited on its own: code Some(65)`; the status region names the file. A real installation's dump carried from the 2026-10-13 sheet.
- [x] **§8 Long run** — §8.1 carried from the 2026-10-13 sheet by the maintainer's decision (2026-10-20); the folder listing's retry (#738, #739) and the sync pause (#740, #745) are carried by their tests and the B1 passes (#749, #752). §8.2 does not run for this candidate (see §8.2) — §9.
- [x] **§9** — Blockers: none open. Known issues, as in `CHANGELOG.md` and `docs/release-notes/v0.1.0.md`: the transient IMAP hiccup; Gmail only for accounts on the test list; a hostile server can run the service out of memory (B1-14, B1-21), with the sync of that account paused after three restarts in a row. Accepted risks: §8.2 not run; the §3a update smoke vN-1 → vN, with no previous version on a first ship; the §3a downgrade block, untested; the AOT cache unused on an installed build (first finding). Open, not blocking by the maintainer's decision (2026-10-20): Esc on an open message (second finding). Approved: the maintainer, 2026-10-20.

Findings:

- **New, accepted for 0.1.0 (maintainer, 2026-10-20): the AOT cache does not map on an installed build, so #719's speed-up does not reach users.** On every start the JVM writes `mail-backend-0.1.0.jar … timestamp has changed`, then `Unable to map shared spaces`, and starts without the cache. The cache records the jar's size and modification time; the signed build's own check maps it on the jpackage image before bundling, and after the NSIS install every file in `app\` carries a time rounded to the second, so somewhere between the two the jar's time moves. Startup only: the backend runs, and the four lines are WARN in `mail-frontend.log`. Release Candidate Smoke does not look at it. Fixed after the release, with that smoke checking the cache maps.
- **New, open and not blocking (maintainer, 2026-10-20): Esc does not reliably close an open message with a screen reader.** The path is unchanged since `8728d51` apart from #721's import aliases: Esc is handled on the window and relayed from the body frame's forwarder, and the functional suite covers it from a list row. Not yet told apart from the screen reader taking the first Esc to leave focus or forms mode; to be investigated after the release.
- **Blocker of the 2026-10-13 sheet, fixed since: the app never started on a Windows profile named with diacritics (closed-beta tester, 2026-10-14 and 15).** The tester's logs hold up to sixteen backends alive at once on one database and no account ever added. The JVM wrote its AOT cache warning, which carries the install path, to standard output in the system code page; the shell plugin reported the line as an error, and the supervisor restarted on top of a running backend (#718). The AOT cache it warned about did not map on any path: its `-XX:AOTCache` was relative to the working directory, and from the install directory it was refused with `runtime\lib\modules … size has changed` (#719). On this signed build the JVM still writes an AOT warning on every start (first finding), and the shell logs it as WARN and restarts nothing, one backend running; an install path with diacritics was not taken.
- **An installation of an earlier candidate does not start on this build until its `%LOCALAPPDATA%\VoxRox\Mail\db` is removed, the tester's included.** #741 moved the crash guard's three columns from a V2 migration into `V1__init.sql`, which changes V1's checksum, and the backend refuses a database migrated under the old one. A fresh profile is not affected, and nothing published carries the old checksum.
- **The independent pass over the B1-23 fix (#750) ran alongside this cut (maintainer, 2026-10-19) and confirmed it against this tag, so the tag stands (#752).** It found no confidentiality or integrity finding and no regression of normal sync, the criteria that would have voided the tag: in the running app none of 40 Restarts handed the killed backend's exit over, against 10 of 10 on the shell before the fix. The B1 verdict reads "PASS, two findings accepted" (audit 1.76).
- **B1-23 voided the previous tag, `7f45c48`, and is fixed in this cut (#749, #750).** The independent pass over the B1-22 fix confirmed that fix at 1.74 and found that the Restart of the boot views handed the backend it kills over as a crash, so three Restarts during an account's sync paused it: the regression of normal sync that sheet named. B1-24, a body download beside a crash that counts an innocent account, is accepted for 0.1.0.
- **Fixed in this cut and confirmed on the signed build: Uložit logy on the error screen of a backend that never started, and a sidecar killed on Windows reported as stopped by the system rather than as a failed start (#734).** The first was a known issue of the 2026-10-18 sheet and leaves the provisional list; the second was its Low finding on "kód -1". §6 and §7 record both.
- **Fixed in this cut: a dead pooled connection met while listing folders is retried within the cycle (#738, #739).** It was the Low finding of the 2026-10-13 run, where seznam.cz showed `MAIL_SYNC_CONNECTION_FAILED` until the next cycle while Gmail retried. Carried by its tests; §8.1 was not re-run.
- **New in this cut: the sync of an account the backend keeps dying in pauses after three restarts in a row (#740, #745).** The provisional known issue on running out of memory says so now. Nothing in §3 to §8 provokes it; the unit and repository tests carry it, and the B1-22 pass confirmed it (#749).
- **Minimizing during start stays gone on this build (Tauri 2.12.4, #729).** The `todo.md` repro posted `SC_MINIMIZE` 377 ms after the process started, when the window held only `WRY_WEBVIEW` and no Chromium child yet; 5 s later the window was there, minimized, with its webview, `SW_RESTORE` brought it back, and the log has no `failed to create webview`.
- **Every fix goes into 0.1.0 for now (maintainer, 2026-09-21), and the merge freeze stays suspended.** A merge moves `main`, not the tag, so what merges reaches 0.1.0 only through another cut, and that cut comes **before §3 starts**: manual evidence taken on this tag would be discarded with it, as the 2026-10-13 sheet's §3 to §8.1 were.
- **This cut takes everything merged since `8728d51`.** Up to the 2026-10-18 sheet: #716 (the manual sections of the 2026-10-13 sheet), #720 (the updater without its `zip` feature and `rustls` 0.23.46), #718 and #719 (the blocker above), #721 (SvelteKit 3 and adapter-static 4), #727 and #723 (development and build tools only), #729 (Tauri 2.12.4 and the installer template), #722 (commonmark 0.30.1), #730 (`zip` 9.0.5 and `serde_json` 1.0.154 in the shell) and #731 (the npm SBOM under SvelteKit 3). Since it: #732 (that sheet, whose tag was never moved), #733 (the account form for a screen reader, and Seznam's note), #734 (Uložit logy and the Windows kill, above), #735 and #736 (the "Šablona poskytovatele" list and the endpoint only it used), #737 (the compose label tone), #738 and #739 (the folder listing retry), #740, #741 and #745 (the sync pause, its columns in V1, and B1-22 fixed), #742 (the skip link a second time), #743 (development tooling only), #744 (the IMAP/SMTP audit re-verified at 1.72), #746 (Czech sample addresses) and #747 (forgetting a history suggestion in the typeahead). Since the 2026-10-19 sheet whose tag B1-23 voided: #748 (that sheet), #749 (the B1-22 pass at 1.74, which found B1-23) and #750 (B1-23 fixed). Each fix that merges from here adds its number to the next item.
- **Waiting for the next cut:** #752 (the independent pass over the B1-23 fix, audit 1.76; documents only).

### Helpers

Health and the diagnostic dump, reading the port and the key from `session.json`:

```powershell
$data = "$env:LOCALAPPDATA\VoxRox\Mail"
$s = Get-Content "$data\session.json" -Raw | ConvertFrom-Json
$s | Format-List appVersion, apiVersion, minClientVersion, dbSchemaVersion, port, baseUrl
Invoke-RestMethod "$($s.baseUrl)/internal/health" -Headers @{ 'X-API-KEY' = $s.apiKey }   # → 200 + status
# Invoke-WebRequest "$($s.baseUrl)/internal/diagnostic-dump" -Headers @{ 'X-API-KEY' = $s.apiKey } -OutFile "$env:TEMP\diag-dump.zip"
```

Log scan, from `frontend/` (the dev build's logs are under `Mail.dev`; `--strict=true` also fails on any other ERROR):

```powershell
npm run release:scan-logs
npm run release:scan-logs -- --logs "$env:LOCALAPPDATA\VoxRox\Mail.dev\logs" --since 2026-09-17T08:00
```

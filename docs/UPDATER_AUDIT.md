# VoxRox Mail — Auto-Updater Audit

|                    |                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                 |
| ------------------ | --------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| **Version**        | 1.54                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                            |
| **Date**           | 2027-01-02                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                      |
| **Applies to**     | VoxRox Mail v0.2.2 (`1fae3172`), the app (§1, §3–§5) and the pipeline (§2) both, which under `Code paths` lacks only #1166, #1168, #1171, #1184, #1186, #1188, #1190, #1196 and the changes of 1.45 and 1.47: the start folder a boot opens before the shell comes up, and the WebView2 argument that builds the page's accessibility tree from the start, neither of them on the update path, and the boot timeout over the client-config and account-list requests that 1.30 records (§5), and the CSP widened for the message body (§3), and the network error reports turned off in the webview (§1), and the new hashes of the message body's forwarder (§3); the published `v0.2.3` (`e86ac769`) lacks only #1259, #1260, #1275, #1277, #1283, #1297 and #1302, the hashes of the forwarder, the syntax of 1.49, the plugin and the action of 1.52, the permission of 1.53 and a space in a dialog (1.54), and v0.2.2 lacks those too; `v0.2.0-beta.2` (`f66d8f0`) was the first release the two-job workflow built and signed with the new key, and `v0.2.0-beta.1` and `v0.1.0` (`0d84ec6`) were built and signed by the single-job workflow with the retired key (U-2)                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                 |
| **Audited commit** | `97aad131`, the squash commit of #1305 on `main`; its last change under `Code paths` is #1302 (re-verified 2027-01-02, clearing three acknowledgements; v1.51–1.53 anchor: `175bf8cc`, the squash commit of #1277, re-verified 2026-12-30, clearing two; v1.48–1.50 anchor: `df37a536`, the squash commit of #1260, re-verified 2026-12-28, clearing one acknowledgement; v1.46/1.47 anchor: `d1b8f0e5`, the squash commit of #1259, re-verified 2026-12-28, clearing one; v1.44/1.45 anchor: `469ed45f`, the squash commit of #1196, re-verified 2026-12-23, clearing one; v1.42/1.43 anchor: `1daae33c`, the squash commit of #1190, re-verified 2026-12-23, clearing one; v1.40/1.41 anchor: `2a79678f`, the squash commit of #1188, re-verified 2026-12-22, clearing one; v1.38/1.39 anchor: `788a2646`, the squash commit of #1186, re-verified 2026-12-22, clearing one; v1.36/1.37 anchor: `c98c0346`, the squash commit of #1184, re-verified 2026-12-22, clearing one; v1.31–1.35 anchor: `f1a1eb08`, the squash commit of #1171, re-verified 2026-12-22, clearing one; v1.29/1.30 anchor: `b228af5f`, the squash commit of #1169, re-verified 2026-12-22, clearing six; v1.28 anchor: `403aaaba`, the squash commit of #1041, re-verified 2026-11-29, clearing six; v1.27 anchor: `8e64a7f`, the squash commit of #949, re-verified 2026-11-18, clearing six; v1.26 anchor: `721bc6e`, re-verified 2026-11-09, clearing six; v1.24/1.25 anchor: `c8b09a6`, re-verified 2026-11-02, clearing seven; v1.19–1.23 anchor: `246b2ba`, re-verified 2026-10-25, clearing seven; v1.18 anchor: `5def679`, re-verified 2026-10-12, clearing seven; v1.16/1.17 anchor: `a2e6d43`, re-verified 2026-09-16, clearing seven; v1.5–1.15 anchor: `0165149`, itself a re-verification on 2026-09-07 clearing five; v1.10/1.11 anchor: `3e71529`; v1.5–v1.9 anchor: `c6744a1`; v1.4 anchor: `cad05cb`, recorded pre-squash as `5799e8b`; v1.2/1.3 anchor: `3162e6a` (#144), v1.0/1.1 baseline: `d55b753`)                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                              |
| **Code paths**     | `frontend/src-tauri/src`, `frontend/src-tauri/tauri.conf.json`, `frontend/src-tauri/capabilities`, `frontend/src/lib/updates.ts`, `frontend/src/lib/nativeShell.ts`, `frontend/src/lib/bootstrap.ts`, `frontend/src/lib/components/boot/BootErrorView.svelte`, `frontend/src/lib/components/UpdatePromptDialog.svelte`, `frontend/src/lib/components/UpdateFailureDialog.svelte`, `frontend/src/lib/components/settings/AboutSettings.svelte`, `.github/workflows/windows-signed-release.yml`, `.github/workflows/beta-channel.yml`, `frontend/scripts/beta-channel-guard.mjs`, `frontend/scripts/generate-tauri-latest-windows.mjs`, `frontend/scripts/verify-updater-signature.mjs`, `frontend/scripts/lib/minisign.mjs`, `frontend/scripts/prepare-tauri-windows-release-config.mjs`, `frontend/scripts/lib/tauri-config.mjs`                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                |
| **Auditor**        | 1.54 re-verified by a separate agent, Claude Opus 5.6, that wrote none of the delta it read, #1283, #1297 and #1302; 1.52 and 1.53 by Claude Opus 5.6, the sessions that made the changes; 1.51 re-verified by Claude Opus 5.6, a session that wrote none of the delta it read, #1275 and #1277; 1.49 and 1.50 by Claude Opus 5.6, the sessions that made the changes; 1.48 re-verified by Claude Opus 5.6, a session that wrote none of the delta it read, #1260; 1.47, the forwarder's next hash, by Claude Opus 5.6, the session that made the change; 1.46 re-verified by Claude Opus 5.6, a session that wrote none of the delta it read, #1259; 1.45, the forwarder's next hash, by Claude Opus 5.6, the session that made the change; 1.44 re-verified by Claude Opus 5.6, a session that wrote none of the delta it read, #1196; 1.43, the forwarder's next hash, by Claude Opus 5.6, the session that made the change; 1.42 re-verified by Claude Opus 5.6, a session that wrote none of the delta it read, #1190; 1.41, the forwarder's next hash, by Claude Opus 5.6, the session that made the change; 1.40 re-verified by Claude Opus 5.6, a session that wrote none of the delta it read, #1188; 1.39, the forwarder's new hash, by Claude Opus 5.6, the session that made the change; 1.38 re-verified by Claude Opus 5.6, a session that wrote none of the delta it read, #1186, though it merged it; 1.37, that delta, by Claude Opus 5.6, the session that made the change; 1.36 re-verified by Claude Opus 5.6, a session that wrote none of the delta it read, #1184; 1.31 re-verified by Claude Opus 5.5, a session that wrote none of the code or text it read, #1171, though it wrote the 1.29 observation #1171 closes and the brief of the session that made the change; 1.29 re-verified by Claude Opus 5.5, a session that wrote none of the delta it read, #1047 to #1168; 1.28 re-verified by Claude Opus 5.5, a session that wrote none of the delta it read, #1002 to #1035; 1.27 re-verified by Claude Opus 5.5, a session that wrote none of the delta it read, #886 to #950; 1.26 re-verified by Claude Opus 5.5, a session that wrote none of the delta it read, #833 to #878; 1.24 re-verified by Claude Opus 5.5, a session that wrote none of the delta it read, #780 to #831, the release-pipeline changes #828 to #831 among them; 1.19 re-verified by Claude Opus 5.5, a session that wrote none of the delta it read, #704 to #755; 1.18 re-verified by Claude, an independent agent and not the author of #701; the revisions before it did not record their auditor |
| **Subsystem**      | Tauri auto-updater — Boundary 6 of [SECURITY_THREAT_MODEL.md](../SECURITY_THREAT_MODEL.md)                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                      |
| **Verdict**        | **Security: PASS** — re-verified against `97aad131`. All three findings are fixed: U-1 (workflow script injection, **Low**), U-2 (the updater signing key readable by dependency code in the build, **Medium**, v1.20) and U-3 (any `v*` tag reaching that key while nothing restricted who could push one, **Low**, v1.24, fixed in the repository's settings), and so is the HTTPS-only note §6 had carried since v1.0; one procedural note stays open. The v1.5 code changes came from the operational review in `todo.md`, not from this audit.                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                             |

Per-subsystem release audit of the update channel **"GitHub release →
signature-verified install"**. This is the one path that cannot be fixed after a
bad ship, so the audit focuses on: signature verification (no bypass), a
fail-closed build/sign pipeline (no unsigned or placeholder-keyed release), HTTPS
transport, downgrade protection, safe handling of the attacker-controllable
`latest.json` fields, and graceful failure. Method: static trace of the config,
the frontend check/install flow, and the CI signing workflow + config-prep
scripts.

**Method (1.18).** Every file under `Code paths` read in full against
`5def679` (`git ls-files` on the pathspec lists them), and the delta since
`a2e6d43` (`git diff a2e6d43 5def679 -- <Code paths>`) read as one change rather
than as the seven acknowledgements it had been recorded in: the WebView2
accelerator and context-menu changes for printing, with a test assertion in
`lib.rs` moved into a const assertion (#502, #527, #530), an `aria-hidden` hint
and three class changes on the About page (#543, #687), a class on the boot
error view (#675), the startup check after a failed boot and the manual check
on the boot error view (#698, v1.17), and the log commands and log rotation of
#701 together with `hasNativeShell()`. The commands of §1 re-run, `{@html}`
counted for §4, and U-1's property re-checked over both workflows (§6). Static
only: nothing was built, run or measured. Where a test is cited, it passed in
the CI run of `main` at `5def679` (the Rust and frontend unit jobs).

**Method (1.19).** The whole delta since the previous anchor
(`git diff 5def679 246b2ba -- <Code paths>`) read as one change rather than as
the seven acknowledgements it had been recorded in: the Save logs redactor and
its parity fixes (#704, #705, #708), `logs.rs` on zip 9 (#713), import
specifiers of SvelteKit 3 (#721), Save logs on the error view for a backend
that never started (#734), and the base config's pubkey (#755). `lib.rs`,
`logs.rs`, `redact.rs`, `tauri.conf.json`, `capabilities/default.json` and
`BootErrorView.svelte` read in full at `246b2ba`, and the install and startup
paths of `updates.ts`; the rest of what #721 touched is import specifiers only,
read as a diff. The files under `Code paths` that are byte-identical to
`5def679` (both workflows, the six release scripts, `tray.rs`,
`update_preference.rs`, `webview_defaults.rs`, `main.rs`), which 1.18 read in
full, were checked claim by claim rather than re-read line by line. The
commands of §1 re-run, `{@html}` counted for §4, and U-1's property re-checked
over both workflows with a scanner that finds the two interpolations `ci.yml`
keeps (§6), so it can find one. The pass was held to the rule of
[AUDIT_GUIDE.md](AUDIT_GUIDE.md) §5, stated before it began: a claim false at
the audited commit, or a finding that reaches confidentiality or integrity,
blocks the record; an availability finding within the boundary, or an
observation on code the delta did not touch, is recorded and not chased.
Static only: nothing was built, run or measured. Where a test is cited, it
passed in the CI run of `main` at `246b2ba`.

**Method (1.24).** Every file under `Code paths` read in full at `c8b09a6`
(`git ls-files` on the pathspec lists them), and the delta since `246b2ba`
(`git diff 246b2ba c8b09a6 -- <Code paths>`) read as one change rather than as
the seven acknowledgements it had been recorded in: the redactor's rewrite by
character (#780), the version of the `v0.2.0-beta.1` cut (#817), the sidecar
packaged without the AOT cache (#819), and the release pipeline of #828 to
#831 — the two-job split, the `release` environment and the replaced key, the
tag-on-`main` check, and the `beta` release under immutable releases. The
commands of §1 re-run, `{@html}` counted for §4, and U-1's property re-checked
over both workflows with a scanner that finds the two interpolations `ci.yml`
keeps (§6); every `uses:` in every workflow is pinned to a 40-hex commit, and
each pin was resolved against the upstream tag its comment names. Three things
were run rather than read. The publish job's signing chain, on a dummy
installer with a throwaway key and the Tauri CLI the lockfile pins (2.12.4):
`signer sign --app-version` writes a trusted comment with `timestamp`, `file`
and `version`, the manifest generator accepts the `.sig`, and the key-pair gate
verifies it; one byte changed in the installer fails the gate as a bad
signature, the pinned key `068F68E532BCF6DC` fails it as a key mismatch, and a
wrong or empty password or no key exits 1 without prompting. The two API reads
of the tag-on-`main` step, by hand: the `v0.2.0-beta.1` commit reads `behind`
with a green push run of `ci.yml` on `main`, and #830's pull request head reads
`diverged`. And the repository settings §2 names, with the commands it lists.
The pinned pubkey's key id was decoded from its payload rather than read off
its comment. The repository secret `TAURI_UPDATER_PUBKEY` cannot be read back:
whether it holds the new key shows first in the key-pair gate of the next
signed run, which fails before any upload if it does not. The pass was held to
the rule of [AUDIT_GUIDE.md](AUDIT_GUIDE.md) §5, stated in its brief before it
began: a claim false at the audited commit, or a finding that reaches
confidentiality or integrity, blocks the record; an availability-only finding,
or an observation on code the delta did not touch, is recorded with its
severity, reason and upgrade path and not chased. Where a test is cited, it
passed in the CI run of `main` at `c8b09a6`.

**Method (1.26).** Every file under `Code paths` read in full at `721bc6e`
(`git ls-files` on the pathspec lists them), except `logs.rs` and `redact.rs`,
byte-identical to `c8b09a6` and outside the trust chain, which were read for
the claims §1 makes about them. The delta since `c8b09a6`
(`git diff c8b09a6 721bc6e -- <Code paths>`) was read as one change rather than
as the six acknowledgements it had been recorded in: the versions of the
`v0.2.0-beta.2` and `v0.2.0-beta.3` cuts (#833, #851), the startup-check
checkbox's label markup (#842), the workflow's header comment on
`allowScripts` (#847), WebView2's form autofill switched off (#858) and the
build job's setup-java bump (#878). The commands of §1 re-run, `{@html}`
counted for §4, and U-1's property re-checked over every workflow with a
scanner that finds the two interpolations `ci.yml` keeps (§6). Every `uses:`
in every workflow is pinned to a 40-hex commit, and each pin was resolved
against the upstream tag its comment names, `dtolnay/rust-toolchain`'s against
the head of its `stable` branch. The pinned pubkey's key id was decoded from
its payload. The repository settings §2 and U-3 name were read with the
commands they list, and the permissions of every job in every workflow for
U-3's claim that none holds both `contents: write` and `actions: write`. What
1.24 could only predict was read off the runs since: the publish job has run
on `v0.2.0-beta.2` and `v0.2.0-beta.3` (runs 41451217649 and 41644231544), the
key-pair gate and the tag-on-`main` check passed on both, and the
`latest.json` of each release, and the `beta` one, carries a signature whose
key id, decoded from the signature itself, is `068F68E532BCF6DC`, with the
version bound into its trusted comment. So the repository secret
`TAURI_UPDATER_PUBKEY` holds the new key, which the gate proves without the
secret being read back. The pass was held to the default rule of
[AUDIT_GUIDE.md](AUDIT_GUIDE.md) §5, which its brief did not replace: a claim
false at the audited commit, or a finding that reaches confidentiality or
integrity, blocks the record; an availability-only finding, or an observation
on code the delta did not touch, is recorded with its severity, reason and
upgrade path and not chased. Nothing was built. The unit tests of
`updates.ts`, `bootstrap.ts` and the startup-check store, and those of the
manifest generator and the key-pair gate, were run locally and passed; where
another test is cited, it passed in the CI run of `main` at `721bc6e`, the
Rust job among them.

**Method (1.27).** The delta since `721bc6e`
(`git diff 721bc6e 8e64a7f -- <Code paths>`) read as one change rather than as
the six acknowledgements it had been recorded in: the Windows notification for
new mail (#886), the About page's last-sync count (#887), the versions of the
`v0.2.0-beta.4` and `v0.2.0` cuts (#890, #897), the error texts marked as
English for WCAG 3.1.2 (#929), and the download bar on bits-ui's Progress
(#950). The files the delta touched were read in full at `8e64a7f`: `lib.rs`,
`new_mail.rs`, `tray.rs`, `tauri.conf.json`, `updates.ts` and the four
components. The rest of `Code paths`, byte-identical to `721bc6e`, which 1.26
read in full, was checked claim by claim rather than re-read line by line:
both workflows, the six release scripts, `nativeShell.ts`, `bootstrap.ts`,
`capabilities/default.json`, `update_preference.rs`, `webview_defaults.rs`,
`logs.rs`, `redact.rs` and `main.rs`. Three things outside the repository's
own code were read for #886, since its claims rest on them: the toast builder
of `tauri-winrt-notification` 0.8.1, the Windows path of
`tauri-plugin-notification` 2.8.0 (the versions `Cargo.lock` pins), and the
plugin's `default` permission set, which no capability grants. The text the
failure dialog shows was compared with the anchor's: `toErrorMessage` at
`721bc6e` and `technicalMessage` at `8e64a7f` are the same expression, and
bits-ui 2.20.6's Progress was read for what it writes. The commands of §1
re-run, `{@html}` counted for §4, and U-1's property re-checked over both
release workflows with a scanner that finds the two interpolations `ci.yml`
keeps (§6). U-3's claim that no job holds both `contents: write` and
`actions: write` was re-read over every workflow, since five workflows outside
`Code paths` changed in #901, #902, #906 and #924. The repository settings §2 and U-3 name
were read with the commands they list. The two releases since 1.26 were read
off their runs and their manifests: the publish job of `v0.2.0-beta.4` and
`v0.2.0` (runs 42886167132 and 42986497519) passed the tag-on-`main` check and
the key-pair gate, and the `latest.json` of each, and the `beta` one, carries a
signature whose key id, decoded from the signature, is `068F68E532BCF6DC`, with
the version bound into its trusted comment. The pass was held to the default
rule of [AUDIT_GUIDE.md](AUDIT_GUIDE.md) §5, which its brief did not replace: a
claim false at the audited commit, or a finding that reaches confidentiality
or integrity, blocks the record; an availability-only finding, or an
observation on code the delta did not touch, is recorded with its severity,
reason and upgrade path and not chased. Nothing was built for release. Run
locally at `8e64a7f` and passed: the unit tests of `updates.ts`,
`bootstrap.ts`, the startup-check store, `newMailNotifications.ts`,
`api/errors.ts` and `BootErrorView.svelte`, those of the manifest generator
and the key-pair gate, and every Rust unit test of the shell
(`cargo test --lib`), of which CI runs only the redactor's.

**Method (1.28).** The delta since `8e64a7f`
(`git diff 8e64a7f 403aaaba -- <Code paths>`) read as one change rather than as
the six acknowledgements it had been recorded in: the build job's setup-java
bump (#1002), the About page's link to Contact us (#1014), the window created
under the product name (#1021), the error's English text moved behind a
disclosure on the boot error view and the update failure dialog (#1023,
#1025), one test string in `redact.rs` (#1035), and the version of the
`v0.2.1` cuts in `tauri.conf.json`. `lib.rs`, `UpdateFailureDialog.svelte` and
`BootErrorView.svelte` were read in full at `403aaaba`. The other five files
the delta touched each moved by one link, comment, test string, version or pin
(`AboutSettings.svelte`, `updates.ts`, `redact.rs`, `tauri.conf.json`,
`windows-signed-release.yml`), and were read as a diff together with what
§1 to §5 claim about them: the update parts of `AboutSettings.svelte`,
`showUpdateFailure` and `updateFailureState` in `updates.ts`, and the jobs,
permissions and key steps of the workflow. The rest of `Code paths`,
byte-identical to `8e64a7f`, was checked claim by claim rather than re-read
line by line: `beta-channel.yml`, the six release scripts, `nativeShell.ts`,
`bootstrap.ts`, `UpdatePromptDialog.svelte`, `capabilities/default.json`,
`new_mail.rs`, `tray.rs`, `update_preference.rs`, `webview_defaults.rs`,
`logs.rs` and `main.rs`. bits-ui 2.21.0's Collapsible, which both disclosures
use, was read for what its content element writes. The setup-java pin was
resolved against the upstream tag its comment names (`v6.3.0`, a commit), and
every `uses:` in every workflow is pinned to a 40-hex commit. The commands of
§1 re-run, `{@html}` counted for §4, and U-1's property re-checked over every
workflow with a scanner that finds the two interpolations `ci.yml` keeps (§6).
U-3's claim that no job holds both `contents: write` and `actions: write` was
re-read over every job of every workflow, since `ci.yml` changed outside
`Code paths` in #1003, #1017 and #1040. The repository settings §2 and U-3
name were read with the commands they list. The four releases since 1.27 were
read off their runs and their manifests: the publish job of `v0.2.1-beta.1`,
`v0.2.1-beta.2`, `v0.2.1-beta.3` and `v0.2.1` (runs 44490961300, 45071232226,
45187168105 and 45270208727) passed the tag-on-`main` check and the key-pair
gate, and the `latest.json` of each, and the `beta` one, carries a signature
whose key id, decoded from the signature, is `068F68E532BCF6DC`, with the
version bound into its trusted comment. The pinned pubkey's key id was decoded
from its payload. The pass was held to the default rule of
[AUDIT_GUIDE.md](AUDIT_GUIDE.md) §5, which its brief did not replace: a claim
false at the audited commit, or a finding that reaches confidentiality or
integrity, blocks the record; an availability-only finding, or an observation
on code the delta did not touch, is recorded with its severity, reason and
upgrade path and not chased. Nothing was built for release. Run locally at
`403aaaba` and passed: the unit tests of `updates.ts`, `bootstrap.ts`, the
startup-check store, `api/errors.ts`, `BootErrorView.svelte` and
`bootFailureText.ts`, those of the manifest generator and the key-pair gate,
and every Rust unit test of the shell (`cargo test --lib`). The push run of
`ci.yml` on `main` at `403aaaba` passed.

**Method (1.29).** The delta since `403aaaba`
(`git diff 403aaaba b228af5f -- <Code paths>`) read as one change rather than
as the six acknowledgements it had been recorded in: the About page's markup
reformatted by prettier-plugin-svelte (#1047), the update prompt's and the
About page's busy buttons moved from `disabled` to `aria-disabled` (#1055), a
doc comment in `new_mail.rs` (#1089), the setup-node pin in both jobs of the
signed workflow (#1124), the boot opening its start folder before the shell
(#1166), the WebView2 argument that builds the accessibility tree from the
start (#1168), and the version of the `v0.2.2` cuts in `tauri.conf.json`.
`bootstrap.ts`, the new `lib/mail/startFolder.ts` it awaits and the `Button`
component behind #1055 were read in full at `b228af5f`, and the folder route's
`load`, to see what the start folder's navigation waits on. The other five
files the delta touched each moved by markup, attributes, one argument, a
comment, a pin or a version (`AboutSettings.svelte`,
`UpdatePromptDialog.svelte`, `lib.rs`, `new_mail.rs`, `tauri.conf.json`,
`windows-signed-release.yml`), and were read as a diff together with what §1
to §5 claim about them. In `lib.rs` the functions and structs of the trust
chain were compared with the anchor's as text, and `generate_handler!` as a
list. The rest of `Code paths`, byte-identical to `403aaaba`, was checked
claim by claim rather than re-read line by line: `beta-channel.yml`, the six
release scripts, `updates.ts`, `nativeShell.ts`, `BootErrorView.svelte`,
`UpdateFailureDialog.svelte`, `capabilities/default.json`, `tray.rs`,
`update_preference.rs`, `webview_defaults.rs`, `logs.rs`, `redact.rs` and
`main.rs`. One thing outside the repository's own code was read, since a §6
observation rests on it: the request path of `tauri-plugin-http` 2.10.0, the
version `Cargo.lock` pins, for the timeouts it applies. The setup-node pin was
resolved against the upstream tag its comment names (`v7.2.0`, a commit), and
every `uses:` in every workflow is pinned to a 40-hex commit. The commands of
§1 re-run, `{@html}` counted for §4, and U-1's property re-checked over every
workflow with a scanner that finds the two interpolations `ci.yml` keeps (§6).
U-3's claim that no job holds both `contents: write` and `actions: write` was
re-read over every job of every workflow, since `codeql.yml` and
`vuln-scan.yml` changed outside `Code paths`. The repository settings §2 and
U-3 name were read with the commands they list. The four releases since 1.28
were read off their runs and their manifests: the publish job of
`v0.2.2-beta.1`, `v0.2.2-beta.2`, `v0.2.2-beta.3` and `v0.2.2` (runs
46437128261, 48046563203, 49244868553 and 49383291747) passed the
tag-on-`main` check and the key-pair gate, and the `latest.json` of each, and
the `beta` one, carries a signature whose key id, decoded from the signature,
is `068F68E532BCF6DC`, with the version bound into its trusted comment. The
pinned pubkey's key id was decoded from its payload. The pass was held to the
default rule of [AUDIT_GUIDE.md](AUDIT_GUIDE.md) §5, which its brief did not
replace: a claim false at the audited commit, or a finding that reaches
confidentiality or integrity, blocks the record; an availability-only finding,
or an observation on code the delta did not touch, is recorded with its
severity, reason and upgrade path and not chased. Nothing was built for
release. Run locally at `b228af5f` and passed: the unit tests of `updates.ts`,
`bootstrap.ts`, the startup-check store, `startFolder.ts`,
`BootErrorView.svelte` and `Button`, those of the manifest generator and the
key-pair gate, and every Rust unit test of the shell (`cargo test --lib`).
One was run as a mutation: with the generation check after the start folder's
wait removed from `bootstrap.ts`, the test that a superseded attempt leaves
the startup check to the newer one failed, and no other. The push run of
`ci.yml` on `main` at `b228af5f` passed.

**Method (1.31).** The delta since `b228af5f` under `Code paths` is #1171
alone (`git diff b228af5f f1a1eb08 -- <Code paths>`): in `bootstrap.ts`, the
two calls that now pass the boot's signal and the comment above them, every
line read. `bootstrap` and `runBootstrap` were read in full, for what stands
between the readiness check and the startup check on both of its paths. 1.30's
claim rests on code outside `Code paths`, which was read as #1171 changed it:
`loadAccounts` and `loadClientConfig` in their stores, the two API wrappers,
`api.get`, whose options extend `RequestInit` and so carry the signal to
`httpFetch`, and `unlessAborted` in `lib/delay.ts`; and, for the sidecar start
in front of them, `ensureBackendSidecar`, `restartBackendSidecar` and the
awaits of the spawn in `frontend/src/lib/backend/sidecar.ts`. For "cancels on
abort", the abort path of `tauri-plugin-http` 2.10.0 was read on both sides: the guest calls
`fetch_cancel` with the request's id when the signal aborts, and at once when
it had aborted before the id came back; `fetch_cancel` closes the request's
resource, and closing it sends on the channel whose receiver `fetch_send`
selects on. Beside the claims, what the change could break elsewhere was read:
every other caller of the two stores passes no signal, and `unlessAborted` then
hands back the request's own promise; a forced retry aborts the attempt it
supersedes with no reason, and that attempt's catch rethrows on the generation
check before the startup check; and the root layout shows the boot error view
for a failed boot and for an account list in `error`, which is why an abort
leaves the list `idle`, while that view carries Retry, Restart and the manual
check. Three neutralizations, each run alone and reverted: with the two
`{ signal }` arguments removed from `bootstrap.ts`, the two new cases of
`bootstrap.test.ts` ran into the test's timeout and the other nine passed; with
`unlessAborted` ignoring its signal, four cases of `delay.test.ts` and the
abort case of each store failed; with the stores' abort branch switched off,
those two store cases failed. `bootstrap.ts` was compared afterwards with the
blob the ledger had recorded. Those three neutralizations are all the pass
ran; the other waits in front of the check were neutralized for 1.32 (§6). The
pass was held to the default rule of [AUDIT_GUIDE.md](AUDIT_GUIDE.md) §5, which
its brief did not replace: a claim false at the audited commit, or a finding
that reaches confidentiality or integrity, blocks the record; an
availability-only finding, or an observation on code the delta did not touch,
is recorded with its severity, reason and upgrade path and not chased. Nothing was built, and the app was not run. Run locally on #1171's
head, whose tree `f1a1eb08` carries unchanged, and passed: the unit tests of
`bootstrap.ts`, `delay.ts`, the two stores, `updates.ts`, `startFolder.ts` and
`BootErrorView.svelte`. CI on #1171 passed, and so did the push run of
`ci.yml` on `main` at `f1a1eb08`.

**Method (1.36).** The delta since `f1a1eb08` under `Code paths` is #1184
alone, and in it `tauri.conf.json` alone: two sources added in each of the two
policies, every line read. `csp` and `devCsp` are still equal. The CSP was
compared over every commit that touched the file since `a2e6d43`, the anchor of
1.16: this is the only one that moved it. The pass was held to the default rule
of [AUDIT_GUIDE.md](AUDIT_GUIDE.md) §5. Nothing was built for release. The push
run of `ci.yml` on `main` at `c98c0346` passed.

## 1. Signature verification — no bypass (confirmed)

- The pubkey is **pinned** in the shipped config (minisign/Ed25519). Verification
  happens **natively in the Rust updater plugin** before an update is offered or
  installed — [updates.ts](../frontend/src/lib/updates.ts) never sees or handles
  a signature, so there is no JS-side path to skip it.
- The WebView holds **no updater plugin permissions at all**
  ([capabilities/default.json](../frontend/src-tauri/capabilities/default.json)
  grants nothing under `updater:`); the renderer reaches the updater only
  through **three** app-defined commands in
  [lib.rs](../frontend/src-tauri/src/lib.rs) — `check_for_update(channel)`,
  `download_pending_update(expectedVersion)` and
  `install_pending_update(expectedVersion)`. The `channel` argument accepts only
  the known names `stable` / `beta` (anything else is rejected) and
  `expectedVersion` is a version **to be matched**, never a URL or a path, so a
  compromised renderer can pick between two pinned endpoints but can never
  supply either.
- **Two further commands sit beside them and reach no updater state** (v1.14):
  `get_update_startup_check()` and `set_update_startup_check(enabled)` in
  [update_preference.rs](../frontend/src-tauri/src/update_preference.rs) read
  and write one DWORD, `UpdateStartupCheck` under
  `HKCU\Software\VoxRox\Mail[suffix]`, which the installer's privacy page also
  writes. They take a boolean or nothing — no path, URL, key or version — and
  the pending and downloaded slots, the channel map and the pinned pubkey are
  out of their reach. The value can only keep the startup check from running
  (§5); a renderer able to call the setter could already untick the checkbox.
- **The shell's non-updater code grew without widening that surface** (v1.16).
  [webview_defaults.rs](../frontend/src-tauri/src/webview_defaults.rs) attaches
  two WebView2 handlers to the controller Tauri hands out — accelerator keys and
  the context menu — and `lib.rs` builds the window with
  `disable_drag_drop_handler()`. Neither registers a command: at v1.16
  `generate_handler!` listed the three updater commands, the two preference
  commands and the three tray commands, and nothing else, so the renderer's
  reach was the same set it had been. Switching Tauri's drag-and-drop handler
  off removes an event the shell emitted and the frontend never listened for and
  lets a dropped file reach the page as a `File`, which a file input already
  did; no updater path reads either. The handlers' later changes for printing
  (#502, #527, #530) take a browser accelerator and a context-menu entry away
  from WebView2 and register nothing, and so does the builder's
  `general_autofill_enabled(false)` (#858, 1.26), which switches WebView2's
  own form suggestions off. So does `--force-renderer-accessibility` among
  the webview's browser arguments (#1168, 1.29), which has Chromium build the
  page's accessibility tree from the start rather than once an assistive
  technology answers its probe. `NetworkErrorLogging` among the features those
  arguments disable (1.37) keeps the webview from sending the reports a remote
  image's host can ask for; the updater's requests are made in Rust and never
  sent any.
- **Three log commands joined the surface in #701, none of them near the
  updater** (v1.18). [logs.rs](../frontend/src-tauri/src/logs.rs) adds
  `export_logs()`, `log_sidecar_stderr(line)` and
  `log_sidecar_exit(code, signal, requested)`; `lib.rs` hands it the logs
  folder as managed state (`LogsDir`) and gives `tauri-plugin-log` a 1 MB file
  with two older ones kept. `export_logs` takes nothing from the renderer: on a
  blocking thread it zips the logs folder into a new file in the Downloads
  folder, or in the data root when there is none (opened with `create_new`, so
  never one that is already there), and returns that file's path. Since #704
  every line passes through `redact.rs` on the way in, with the session's key
  read from `session.json` in the data root, which A4 of the API surface audit
  records. The other two write one bounded line each into
  `mail-frontend.log`: a stderr line has its CR/LF replaced and is cut at 2000
  characters, at most 500 a run; an exit is two optional integers and a
  boolean, with no count limit, which the log's rotation bounds on disk. None
  takes a path, URL, key or version, and none reaches `PendingUpdate`,
  `DownloadedUpdate`, the channel map or the pinned pubkey. A renderer gains by
  them a way to write bounded lines into the shell's log and to have the shell
  put one more copy of the logs in the user's Downloads folder, which no `fs:`
  scope lets the webview read. What that ZIP carries is not an updater question;
  it is recorded in [API_SURFACE_AUDIT.md](API_SURFACE_AUDIT.md) as A4.
- **One notification command joined the surface in #886, also away from the
  updater** (v1.27). [new_mail.rs](../frontend/src-tauri/src/new_mail.rs) adds
  `notify_new_mail(title, body)`, and `lib.rs` registers it beside
  `tauri-plugin-notification` 2.8 and a click handler. The command shows a
  Windows notification only while the main window is hidden, minimized or
  without the focus, and returns whether it did. It takes two strings and
  nothing else: no path, URL, key or version, and it reaches none of
  `PendingUpdate`, `DownloadedUpdate`, the channel map or the pinned pubkey.
  The toast is built by `tauri-winrt-notification` 0.8.1 as an XML DOM, each
  string set with `SetInnerText`, so neither can add an element, an action or
  a launch argument. The command sets no action type, so the toast carries
  none. The click handler ignores what the activation carries and calls
  `tray::show_main_window`. No permission lets the page call the plugin's own
  commands: `capabilities/default.json` has no `notification:` entry, and the
  plugin's `default` set is granted only by naming it there. A renderer
  gains by it a Windows notification with text of its choosing while nobody
  looks at the window, whose click only brings the window back. That is less
  than it can already do inside the window, and nothing on the update path
  reads it. The webview fills the body with the arrived count, the account
  and the folder name, which a mail server chooses; as a text node it can only
  read oddly. **Corrected in 1.27**: the B4 **E** row of the threat model
  named the shell's commands as the updater, startup-check, tray and log
  commands "listed in that same section", and this section did not list this
  one.

  Regenerate the surface this section enumerates:

  ```sh
  sed -n '/generate_handler!\[/,/\])/p' frontend/src-tauri/src/lib.rs   # what the renderer may invoke
  grep -rn -A2 '#\[tauri::command\]' frontend/src-tauri/src | grep 'fn '  # each command's signature
  grep -c 'updater:' frontend/src-tauri/capabilities/default.json         # 0: no updater permission
  grep -c 'notification:' frontend/src-tauri/capabilities/default.json    # 0: none of the plugin's own commands
  ```

- **The verified bytes never cross into the renderer.** `download_pending_update`
  verifies the signature inside `Update::download` and parks the package in Rust
  managed state (`DownloadedUpdate`); `install_pending_update` installs from
  there. `Update::install` does not re-check, so routing the package through JS
  would put the one unverified copy on the install path — the split into two
  commands (§5) was made without moving the bytes for exactly that reason.
- **The version pin is checked twice.** Every check replaces the pending slot and
  clears any downloaded package, so `take_expected_update` fails unless the slot
  still holds the version the prompt named; the downloaded package then carries
  its own `version` and is compared again at install, because a check landing
  between the two calls moves the slot on while the bytes stay behind. A stale or
  hostile prompt cannot install a build the user did not approve — it errors out.
- **One event flows the other way**, added in v1.7: `download_pending_update`
  emits `update://download-progress` (byte counts, throttled to whole percents)
  so the dialog can show a bar. It is outbound Rust → webview only, carries no
  handle to the update, and nothing in the install path reads it — a renderer
  that ignores, spoofs or never receives it still gets exactly the same
  signature-verified package. Its payload does reach the DOM, which §4 covers.
  Receiving it takes `core:event:allow-listen` (and `allow-unlisten` for the
  unsubscribe), which the capability set lacked until v1.15: every build since
  the event was added dropped it, and the bar stayed indeterminate exactly as
  the advisory design in §5 intends. The unit tests mock `listen` and never
  reached the permission check. The set still grants no `emit`, so the webview
  can receive events but cannot send one to a Rust listener.
- A hijacked `latest.json` cannot cause code execution: it can point `url`
  anywhere, but the downloaded artifact is verified against the pinned pubkey, so
  a forged installer fails the Ed25519 check and the install aborts. Worst case
  is a bogus "update available" prompt whose install fails — a recoverable
  annoyance, not a compromise.

## 2. Fail-closed build & sign pipeline (confirmed)

The release **always** builds with `--config tauri.release.conf.json`
([windows-signed-release.yml](../.github/workflows/windows-signed-release.yml)),
generated by [prepare-tauri-windows-release-config.mjs](../frontend/scripts/prepare-tauri-windows-release-config.mjs)
→ `buildUpdaterPlugin()` in [lib/tauri-config.mjs](../frontend/scripts/lib/tauri-config.mjs):

- **Pubkey is `requireEnv('TAURI_UPDATER_PUBKEY')`** — an empty/missing key
  throws and aborts the build. A release therefore **cannot** ship with a
  placeholder or missing updater key (the analogue of the OAuth
  `invalid_client` placeholder trap, here closed).
- **Endpoints must contain ≥ 1 URL**, else the build throws.
- **`dangerousInsecureTransportProtocol`** (Tauri's flag to allow `http`
  endpoints) is **opt-in behind `TAURI_UPDATER_DANGEROUS_INSECURE_TRANSPORT_PROTOCOL === 'true'`**
  and is not set — transport is HTTPS-only (`github.com`).
- **The updater signing key never reaches the build** (v1.20, U-2 in §6). The
  workflow is two jobs. `build-signed-windows` runs every step that executes
  dependency code, with `contents: read` and no updater key; the release config
  sets `createUpdaterArtifacts: false`, so `tauri build` does not ask for one.
  `publish-release` holds the key, on its signing step only, together with
  `contents: write` and the attestation's `id-token: write`, on a fresh runner
  that installs the npm tree with `--ignore-scripts`. The only code from
  outside the repository that runs there is the Tauri CLI's signer and the
  GitHub actions the job names, each pinned to a commit: checkout, setup-node
  and the artifact download before the signing step, the attestation and the
  upload after it (**corrected in 1.24**: this said the job ran nothing but the
  signer and the repository's own scripts). That step **throws if
  `TAURI_SIGNING_PRIVATE_KEY` is absent** and signs the installer with
  `signer sign --app-version`, the version binding `tauri build` applies when it
  signs. A missing `.sig` still stops the release, since the manifest generator
  below selects only an artifact that has one.
  Since 1.25 the build's `npm ci` runs only the install scripts that
  `allowScripts` in `frontend/package.json` allows, and `strict-allow-scripts`
  in `frontend/.npmrc` fails the install on a dependency script that
  `allowScripts` does not name. Measured on npm 11.20: without the setting an
  unnamed `postinstall` runs and npm only warns, a `false` entry skips the
  script, and the project's own `prepare` still runs. It narrows what runs in
  the build; it is not what keeps the key out of it, which is the split, and
  no verdict rests on it: neither file is under `Code paths`
  ([DECISIONS.md](DECISIONS.md), "Dependency manifests are not part of an
  audit's `Code paths`").
- **Only a commit `main` has been through is built and signed** (v1.22). The
  build job's tag gate fails a run whose tag is missing on origin or names
  another commit than the one being built, and the step after it fails when
  that commit is not on `main` (the compare API's status is neither
  `identical` nor `behind`) or when the newest `ci.yml` run for it from a push
  to `main` is not completed with success, the reading `release:status` uses.
  Both are steps of the workflow in the commit being built, so they bind the
  workflow as it stands on `main` and nothing else: a run of a workflow edited
  in the tagged commit itself does not have them, and what keeps such a run
  from the key is who may push a `v*` tag, U-3 in §6. **Corrected in 1.24**:
  this bullet said the step ended the case of someone able to push a branch
  and move a tag having a commit of their own built and signed, which it does
  only for someone who leaves the workflow alone.
- **Only a run from a release tag can reach the key** (v1.21).
  `TAURI_SIGNING_PRIVATE_KEY` and its password are secrets of the `release`
  environment, not of the repository; `publish-release` is the one job that
  names the environment, and the environment admits only a run whose ref is a
  `v*` tag, with `can_admins_bypass` off. Before it, any workflow on any branch
  could have read them, a pull request's from this repository included. The
  environment judges a run by its ref's name alone, so any workflow file in a
  commit that carries a `v*` tag can name it; who may push such a tag is U-3
  (§6). The setting lives outside the repository, so check it there:
  `gh api repos/TheVoxRox/mail/environments/release` (`can_admins_bypass`
  false, `custom_branch_policies` true),
  `gh api repos/TheVoxRox/mail/environments/release/deployment-branch-policies`
  (one policy, `tag v*`), and `gh secret list` naming neither key secret at
  repository level while `gh secret list --env release` names both; all four
  read as stated on 2026-11-02 (1.24) and again on 2026-11-09 (1.26),
  2026-11-18 (1.27), 2026-11-29 (1.28), 2026-12-22 (1.29) and 2027-01-02
  (1.54), with no
  protection rule on the
  environment besides that policy. Who may push a `v*` tag is a setting of its
  own, the tag ruleset of U-3 (§6), checked with the command listed there. The
  key
  in the environment is not the one U-2 exposed: `068F68E532BCF6DC` was
  generated on 2026-11-02 on the maintainer's machine, with a password and a
  backup of its own, and replaced `AA238C4CC59B9906`, which had sat in the
  build job's env since 2026-06-16 and existed nowhere outside GitHub. No
  bridge release carried the new pubkey, because the maintainer's own were
  the only installations: those of `0.1.0` and `0.2.0-beta.1` trust the
  retired key and take the next release by hand, not through the updater.
  The new key has signed fifteen releases since, `v0.2.0-beta.2` and
  `v0.2.0-beta.3` (1.26), `v0.2.0-beta.4` and `v0.2.0` (1.27),
  `v0.2.1-beta.1` to `v0.2.1-beta.3` and `v0.2.1` (1.28),
  `v0.2.2-beta.1` to `v0.2.2-beta.3` and `v0.2.2` (1.29), and
  `v0.2.3-beta.1`, `v0.2.3-beta.2` and `v0.2.3` (1.54), all built by the
  two-job workflow with the key-pair gate passing (methods above).
- **A published release cannot be changed** (v1.23). Immutable releases are on
  since 2026-11-02 (`gh api repos/TheVoxRox/mail/immutable-releases` reports
  `enabled: true`): from publication on, the installer, its `.sig`, its
  `.sha256` and `latest.json` cannot be replaced or deleted, and the tag cannot
  be moved, so a write token that leaks after a release, a workflow's included,
  can no longer swap what a first install downloads. Drafts are not affected,
  so the signed build still uploads with `--clobber` before publication. The
  setting covers only releases published after it: `v0.2.0-beta.2` and
  `v0.2.0-beta.3` read `immutable: true` (1.26, 1.27), and so do
  `v0.2.0-beta.4` and `v0.2.0` (1.27, 1.28) and `v0.2.1-beta.1` to
  `v0.2.1-beta.3` and `v0.2.1` (1.28), `v0.2.2-beta.1` to
  `v0.2.2-beta.3` and `v0.2.2` (1.29), and `v0.2.3-beta.1`,
  `v0.2.3-beta.2` and `v0.2.3` (1.54), while `v0.1.0` and
  `v0.2.0-beta.1` read `immutable: false` (1.24, 1.26, 1.27, 1.28, 1.29), so their assets can still be
  replaced by a write token, which reaches a first install from those release
  pages and no update, since an update still has to verify against the pinned
  key. It also keeps the moving `beta` release writable (`immutable: false`,
  1.24, 1.26, 1.27, 1.28, 1.29, 1.54) for
  [beta-channel.yml](../.github/workflows/beta-channel.yml); that workflow no
  longer creates `beta` when it is missing and fails instead, since a new one
  would be locked and the beta channel's compiled-in URL would stop moving.
- **The two halves of the key pair are compared** ("Verify updater signature
  against the shipped pubkey" →
  [verify-updater-signature.mjs](../frontend/scripts/verify-updater-signature.mjs),
  verifier in [lib/minisign.mjs](../frontend/scripts/lib/minisign.mjs)). Both
  inputs are read from the **generated artifacts** rather than from the env vars
  they came from: the pubkey out of `tauri.release.conf.json`, the signature out
  of the `latest.json` the updater will actually fetch, checked against the
  installer in `bundle/`. A manifest naming an installer this build did not
  produce fails the same step. Dependency-free on purpose — widening the supply
  chain of the one step whose job is to distrust the build would be the wrong
  trade.
- [generate-tauri-latest-windows.mjs](../frontend/scripts/generate-tauri-latest-windows.mjs)
  only selects a **signed** artifact (one with a sibling `.sig`), **throws on an
  empty signature**, **throws unless the artifact's name carries the version
  being released** (v1.8), and builds the download `url` with
  `encodeURIComponent`. The version check is the one that catches a manifest
  announcing this version while pointing at an older build — until v1.8 it was
  a preference in a score rather than a condition, so a previous release left in
  `bundle/` could win. Note that **the signature gate above cannot catch that**:
  it verifies the artifact the manifest names, and a stale artifact carries its
  own valid signature. The two checks answer different questions — "is this
  signed by our key" and "is this the build we are releasing".
- Defense in depth beyond the signature: a Sigstore **build-provenance
  attestation** ties the installer to the workflow + commit, and a published
  **SHA-256** checksum accompanies each installer.

**What "fail-closed" did not cover until 2026-08-27, recorded so the claim is
not read backwards.** Up to and including v1.4 this section verified that each
half of the key pair was _present_ — never that they _matched_.
`TAURI_SIGNING_PRIVATE_KEY` produces the `.sig` and `TAURI_UPDATER_PUBKEY` is
baked into the app, they are unrelated secrets, and a rotated or mistyped half
let the workflow finish green while every installation that took the release
lost its updater permanently: the app can only be repaired by an update it now
refuses to accept. The gate above closes that. It has since run on real
release builds: the signed workflow ran it on five builds of `v0.1.0` from
2026-09-21 on, and it passed on each, the published one (run 39303298552, at
`0d84ec6`) among them. **Corrected in
1.19**: this paragraph said the gate had never run on a real release, which
that build ended.

## 3. Config & transport hardening (confirmed)

- `bundle.windows.allowDowngrades: false` ([tauri.conf.json](../frontend/src-tauri/tauri.conf.json)).
- Updater traffic is native (Rust), so it is **not** gated by the WebView CSP —
  and correctly, the WebView `connect-src` stays loopback + `ipc:` only (no
  `github.com`), i.e. the update fetch does not widen the renderer's network
  surface.
- **The CSP and the capability set only narrowed up to v1.16**, and the CSP has
  widened once since (v1.35). `csp` and
  `devCsp` dropped `asset:` from `default-src` and `asset:` plus
  `http://asset.localhost` from `img-src`: the asset protocol is not compiled
  into the shell, so both allowed a scheme that could not answer. `connect-src`,
  which this section rests on, is byte-identical, as are `allowDowngrades` and
  `plugins.updater` (endpoints, pubkey). The capability set lost
  `fs:allow-watch` / `fs:allow-unwatch` along with the session watcher that
  never ran, and its `shell:allow-spawn` / `shell:allow-kill` scopes follow the
  sidecar's new name with `sidecar: true`, `args: false` unchanged.
  `bundle.homepage` was added and feeds the support links of the uninstall
  entry, which no claim here touches. In v1.35 `script-src` gained the hash of
  the message body's forwarder and `img-src` gained `https:`, for F7 of
  [CONTENT_RENDERING_AUDIT.md](CONTENT_RENDERING_AUDIT.md); `connect-src` is
  still byte-identical. v1.39, v1.41, v1.43, v1.45 and v1.47 replaced
  that hash with the one of the changed forwarder. In v1.52 `shell:allow-open`
  gave way to `opener:allow-open-url` for the same four schemes. In v1.53 the
  set gained `core:webview:allow-set-webview-focus`, with which the page asks
  for the keyboard back after a file dialog.
- `installMode: currentUser` / `passive` is the deliberate elevation-free
  auto-update posture already recorded as residual **AR-2** in the threat model
  (a same-user attacker who could swap the installed binary is already out of
  scope). Not re-litigated here.
- **Update channels (stable / beta)** keep the endpoint set pinned. `stable`
  uses the endpoints baked into the release updater config (their single source
  of truth); `beta` swaps in the compile-time constant
  `https://github.com/TheVoxRox/mail/releases/download/beta/latest.json`
  (overridable only at **build** time via `TAURI_UPDATER_BETA_ENDPOINT` /
  `option_env!` — nothing at runtime can move it). Both endpoints are HTTPS
  `github.com`, and both manifests are verified against the **same pinned
  pubkey**, so switching channels never changes the trust anchor. The moving
  `beta` release is refreshed by
  [beta-channel.yml](../.github/workflows/beta-channel.yml), guarded against
  version regression by
  [beta-channel-guard.mjs](../frontend/scripts/beta-channel-guard.mjs); the
  manifest stays attacker-shapeable in principle, but exactly as in §1/§4 the
  installer signature remains the trust anchor.

## 4. Attacker-controlled `latest.json` fields — no XSS (confirmed)

The update prompt ([UpdatePromptDialog.svelte](../frontend/src/lib/components/UpdatePromptDialog.svelte))
renders **only** `version` / `currentVersion`, and only through svelte-i18n
message interpolation inside a `{...}` expression — text-escaped, never `{@html}`.
The `body` / `notes` field (the most free-form, attacker-shapeable field in a
hijacked `latest.json`) is **not rendered at all**. No mail-content-style
sanitizer is needed because no untrusted markup reaches the DOM.

**Download progress is the one remote-influenced value that reaches a style
attribute** ([UpdatePromptDialog.svelte](../frontend/src/lib/components/UpdatePromptDialog.svelte),
v1.7). The denominator is the server's `Content-Length` and the numerator is
bytes actually received, so a hostile host controls both. Neither is ever
interpolated as text: the shell only emits a total it has checked is `> 0`, the
dialog divides and rounds, clamps with `Math.min(100, …)`, and the result is a
finite number in `0..=100` before it becomes `aria-valuenow` and a `width`
percentage. An absurd `Content-Length` therefore yields a bar stuck near 0, not
a malformed style. Where no `Content-Length` arrives at all the shell sends
`null`, `aria-valuenow` is omitted and the bar renders indeterminate — the
correct ARIA for an unknown value rather than a guessed one. Since #950 bits-ui's
`Progress.Root` writes the role and the range from that same number (1.27):
`aria-valuenow` and `data-value` get the value, or nothing for `null`, and
`data-state` a word bits-ui derives from it. The `width` is still the dialog's
own expression.

The failure dialog ([UpdateFailureDialog.svelte](../frontend/src/lib/components/UpdateFailureDialog.svelte))
is the one place where remote-influenced text can reach the screen: the error
string bubbled out of the Rust commands can quote a manifest version (the
mismatch messages in `take_expected_update` and `install_pending_update` do). It
renders through `{message}` in a `<p>` — Svelte text interpolation, no
`{@html}` — so it is escaped on the same terms as the prompt. Since #929 the
text comes from `diagnosticErrorText`, which for an error the shell raised is
the error's own text, the same as `toErrorMessage` gave it before. The `<p>`
also carries a `lang`, which is the constant `en` or nothing and never comes
from the error (1.27). Since #1025 it is no longer part of the dialog's
description but sits after the button row in bits-ui's `Collapsible.Content`,
`hidden` until the user opens Technical details; what bits-ui writes on that
element (an `id`, `hidden`, `data-state` and a style of measured sizes) comes
from the disclosure's state and never from the message (1.28, which replaces
the `<span>` inside the description that 1.27 described at its anchor).

## 5. Install sequence & failure handling (confirmed)

- **Startup check** ([bootstrap.ts](../frontend/src/lib/bootstrap.ts) →
  `checkForUpdateAndPrompt`) runs at the end of a boot **whether the boot
  succeeded or failed** (v1.17). Until then only a good boot reached it, so a
  release whose backend did not start on some machine left that installation
  no way to receive the release that fixed it short of a manual download — the
  updater lives in the shell and needs nothing from the backend, and
  `stopBackendSidecar` returns without a kill when no child is running. A
  superseded boot attempt does not call it. Since #1166 a boot awaits the
  folder a start on `/` opens (`openStartFolder` in `lib/mail/startFolder.ts`)
  between the account list and the check (1.29). Its wait for the folder list
  ends when the boot's signal aborts, so a timeout during it lets the attempt
  go on to the check; its navigation waits on no request, since the folder
  route's `load` only parses its parameters; and an attempt that a forced
  retry superseded during the wait returns before the check. Since 1.30 every
  wait in front of the check that depends on the backend answering ends when
  the boot's signal aborts: the session load, the readiness check, the
  client-config and account-list requests, and the start folder's folder
  list. The sidecar start before them awaits only the shell's own calls (the
  data directory, the stale handshake files, the spawn). The two requests were
  the gap the 1.29 pass recorded (§6): neither has a timeout of its own, so a
  backend that passed the readiness check and then never answered one of them
  left the boot loading with no end, and the check never ran. Each now hands
  the signal to its request, which `tauri-plugin-http` cancels on abort, and
  gives up on the wait whether or not the request ends (`unlessAborted` in
  `lib/delay.ts`), so the boot fails with its timeout and reaches the check as
  any failed boot does. A client config that fails, rather than one that never
  comes, still falls back to built-in values and lets the boot go on.
  It is fire-and-forget and **fails silently** (a
  `console.warn`, no dialog) — a transient network error or an
  as-yet-unpublished release must not throw an alarming dialog on every cold
  start (announced to screen-reader users). Gated on `PROD` + Tauri
  (`hasNativeShell()` in [nativeShell.ts](../frontend/src/lib/nativeShell.ts)
  since #701, the expression `updates.ts` held itself before: a browser, a
  Tauri shell, and not the mocked e2e build; the manual check passes the same
  test) + `VITE_ENABLE_AUTO_UPDATE_CHECK` + the user's "Check for updates
  when the application starts" setting in Settings → About (`mail.updateStartupCheck`,
  on by default; v1.13), and **once per process** (v1.11). The installer's
  privacy page asks the same question and records the answer in the registry;
  after the once-per-process guard the function adopts a recorded answer over
  the webview's value before it reads the setting (v1.14), because the WebView2
  profile survives a reinstall. The setting is read
  by this function only: turning it off removes the unattended request and
  nothing else, since the manual check is the user asking. The gate
  is inside the function rather than at its one call site because `bootstrap()`
  is the boot path, not the startup path: it runs again on both boot-error
  retry buttons, on `sidecarRecovery` after an unexpected sidecar exit, and on
  the restart the failed-install path below performs. Each of those re-entries
  was another unattended request to GitHub — more egress than
  [PRIVACY.md](../PRIVACY.md) describes ("the next request happens at the next
  startup, or when you trigger the check yourself"), and on the failed-install
  path a prompt raised on top of the failure dialog that had caused the reboot.
- **The install runs download → stop the backend → install, in that order**
  (`installPromptedUpdate` in [updates.ts](../frontend/src/lib/updates.ts)). The
  NSIS installer overwrites the sidecar launcher, its `app/` and the whole
  bundled JRE inside the install directory, and Windows will not overwrite a
  file a live process holds open; `install_inner` in tauri-plugin-updater ends
  the app with `std::process::exit(0)`, so the unload hook that normally kills
  the sidecar (`pagehide` in [sidecar.ts](../frontend/src/lib/backend/sidecar.ts);
  `beforeunload` until 2026-09-16) never runs — no unload event of any name
  survives that call. The seam between the two commands is where the
  backend is stopped, which replaces that race with a sequence. Only the middle
  position is correct — stopping before the download leaves the app dead for the
  length of it — so the unit tests assert the **order**, not just the calls.
  Re-confirmed by mutation during this revision: dropping the stop fails two
  tests, moving it ahead of the download fails three, and both name the
  ordering test.
- **The dialog names which of the three steps is running** and shows a progress
  bar for the download (v1.7). Before that it held one static "installing" label
  for the whole sequence, including a multi-minute download of an installer that
  carries a JRE, with both buttons disabled and nothing announced. Phase changes
  and coarse percentage steps go through the app-wide polite live region rather
  than making the bar itself live, so a screen reader hears the transitions
  instead of a hundred percentages. Progress is advisory end to end: a shell that
  cannot deliver the event leaves the bar indeterminate and the install proceeds
  — which is what every build did until v1.15, for want of the listen
  permission (§1).
- A failed install **closes the prompt, surfaces the failure dialog, and only
  then** puts the backend back through `bootstrap({ restartSidecar: true })` — a
  plain respawn is not enough, the new sidecar comes up on a fresh port with a
  fresh handshake key. The order is v1.11 and it is load-bearing twice: the
  restart is a full re-boot (~6–7 s), and running it first left the prompt on
  its `installing` phase for that whole time, whose label and live-region
  announcement both say the app is about to close. The dialogs are mounted
  outside the boot-gated block in `+layout.svelte`, so the failure stays on
  screen while the boot view takes over the main area. The stop is also flagged
  **before** `stopBackendSidecar()` is awaited, not after: that function drops
  its handle on the child and marks the sidecar stopped before the kill that can
  throw, so a rejection means the backend is gone and unreachable rather than
  still running — flagging it on success only left that case with no backend and
  no restart.
- **A check landing during an install cannot take the dialog away from it.**
  `hideStalePrompt` had that rule on the branch that finds nothing; v1.11 adds
  `showPromptUnlessInstalling` for the branch that finds something. Without it a
  check mid-download reverted `installing` to `available`, which re-enables the
  dialog's buttons (they are unavailable on `installing` alone: `aria-disabled`
  since #1055, on which `Button` refuses the press, 1.29) and offers a second
  download — while the shell-side check has just cleared the pending and
  downloaded slots the running install is about to ask for.
- **Manual check** ([AboutSettings.svelte](../frontend/src/lib/components/settings/AboutSettings.svelte),
  and since v1.17 the boot error view
  [BootErrorView.svelte](../frontend/src/lib/components/boot/BootErrorView.svelte),
  for an installation whose startup check is off) surfaces a prominent failure
  UI with a fallback link to the releases page (`RELEASES_URL`). Both call the
  same `checkForUpdateManually`; the prompt and failure dialogs are mounted
  outside the boot-gated block of `+layout.svelte`, so they work over the error
  view.
- A per-version **dismissal** is persisted best-effort in `localStorage`
  (wrapped in try/catch for private-mode).
- Covered by [updates.test.ts](../frontend/src/lib/updates.test.ts): fail-silent
  startup, prompt-when-available, manual-failure-dialog, channel routing (stable
  default, stored beta preference), download/stop/install ordering, the
  backend restart after a failed install, and the guard that refuses a second
  run rather than starting a second download. v1.11 adds four: the startup check
  runs once per process, a check that finds an update leaves an in-flight
  install alone, the backend is restored when stopping it is what failed, and
  the failure is on screen before the restart begins. Each was verified by
  reverting its fix and watching that test — and only that test — fail.
  v1.13 adds two: with the startup-check setting off the startup check sends no
  request at all, and a manual check still answers. v1.14 adds three: a
  recorded "off" wins over a stored "on", a recorded "on" over a stored "off",
  and with nothing recorded the stored value stays in charge;
  [updateStartupCheck.test.ts](../frontend/src/lib/stores/updateStartupCheck.test.ts)
  covers the write-back.
- **Shown by a real update rather than by a unit test** (**corrected in
  1.24**): that the installer overwrites `runtime/**` and `app/**` without a
  file-in-use failure. The update job of Release Candidate Smoke (#761)
  installs the latest published release, starts it, runs the candidate's
  installer with the updater's `/P /UPDATE` over its running shell and
  sidecar, and compares the result file by file with a fresh install of the
  same installer. It passed on the `v0.2.0-beta.1` candidate on 2026-11-01
  (run 41348557084, `v0.1.0` → `v0.2.0-beta.1`), and again on the
  `v0.2.0-beta.2` and `v0.2.0-beta.3` candidates (runs 41453536494 and
  41646566234, 1.26), on the `v0.2.0-beta.4` and `v0.2.0` candidates (runs
  42888620251 and 42988069119, 1.27), and on the `v0.2.1-beta.1`,
  `v0.2.1-beta.2`, `v0.2.1-beta.3` and `v0.2.1` candidates, each updated from
  `v0.2.0` (runs 44493056872, 45072731020, 45189785211 and 45272877662, 1.28),
  and on the `v0.2.2-beta.1`, `v0.2.2-beta.2`, `v0.2.2-beta.3` and `v0.2.2`
  candidates, each updated from `v0.2.1` (runs 46439676192, 48048806728,
  49247051008 and 49386235902, 1.29).
  This bullet said it had not
  yet passed on a candidate, and that the bundled NSIS template ended only the
  shell before installing, so that a manual reinstall over a running app had
  nothing covering the sidecar; the template has ended the sidecar too since
  #762 (2026-10-20), before the 1.19 pass, which did not see it because the
  template lies outside `Code paths`. One green run shows that update on a
  hosted runner, not on every machine; the job runs again on each candidate.

## 6. Findings and informational notes

- **U-1 — script injection in both release workflows (Low, FIXED 2026-08-28).**
  The tag name was interpolated straight into `run:` blocks:
  [beta-channel.yml](../.github/workflows/beta-channel.yml) read
  `${{ github.event.release.tag_name }}` into a bash string,
  [windows-signed-release.yml](../.github/workflows/windows-signed-release.yml)
  did the same with `inputs['release-tag']` into a pwsh one. Git refname rules
  allow `` ` ``, `$`, `;`, `&`, `|` and quotes, so a crafted tag was executable
  code inside a job holding `contents: write` — including the updater signing
  secrets. Rated Low because creating that tag already requires write access to
  the repository, so it escalated an existing privilege rather than granting
  one; it was a **hardening** item, not a way in. Both workflows have been in
  `Code paths` since v1.2 and no revision before v1.5 looked at their injection
  surface.
  **Fix:** every value originating outside the workflow file now arrives through
  a step-level `env:` and is read as a variable — `${TAG_INPUT:-$RELEASE_EVENT_TAG}`
  in bash, `$env:RELEASE_TAG_INPUT` / `$env:REF_TYPE` / `$env:REF_NAME` in pwsh.
  The two boolean inputs (`inputs.force`, `inputs['skip-backend-tests']`) cannot
  carry a payload and were converted anyway, so that **no `${{ }}` remains inside
  any `run:` block in either file** — a reader checking this property does not
  have to judge each interpolation, and a new one is visible as an exception
  rather than as one more of a mixed set. Verified mechanically over both files
  after the change; the other repository workflows were scanned at the same time
  and two still interpolate, neither with attacker-shaped input: `ci.yml` passes
  commit SHAs (`github.event.pull_request.base.sha` / `github.event.before`, both
  40-hex from GitHub), and `vuln-scan.yml` passes the NVD API key — a
  log-hygiene item for a secret, not an injection, and outside this boundary.
- **U-2 — the updater signing key was readable by dependency code in the build
  (Medium, FIXED 2026-11-02).** `TAURI_SIGNING_PRIVATE_KEY` and its password
  sat in the job-level `env:` of
  [windows-signed-release.yml](../.github/workflows/windows-signed-release.yml),
  so every step could read them, and most steps run code the repository does
  not own: `npm ci` ran the install scripts of the whole npm tree (until 1.25,
  §2), Maven runs its plugins, and `tauri build` runs vite's plugins and every crate's build
  script. One compromised package among them, the shape of the npm worms that
  harvested CI secrets in 2025, could take the key and sign an update every
  installation accepts; no later release can revoke it, because the pubkey is
  compiled into each installed version. The same job held `id-token: write`
  and `contents: write`, and checkout left the job's token in `.git/config`, so
  the same package could also have attested a binary of its own as this
  workflow's build or replaced the draft's assets. Rated Medium: the impact is
  the whole installed base, but it needs a dependency compromised first. Not
  Low, as U-1 was, because that compromise needs no access to this repository.
  Found in a best-practices review of the release process, not by a revision of
  this audit: §2 had checked that the key was present and matched its pubkey,
  never what could read it.
  **Fix:** the workflow is two jobs (§2). The build keeps every step that runs
  dependency code, reads the repository only, and makes no updater artifact;
  `publish-release` takes the installer and the release config it was built
  with as an artifact, installs the npm tree with `--ignore-scripts`, and signs
  on the one step that holds the key; the manifest, the key-pair gate, the
  attestation and the upload follow there. Scoping the key to one step of the
  old job was considered and is not enough: an earlier step on the same runner
  can plant what the signing step then runs (a `NODE_OPTIONS` in `GITHUB_ENV`, a
  `node` on `GITHUB_PATH`, an edited signer under `node_modules`). Checkout no
  longer persists the token in either job, and every action in every workflow
  is pinned to a commit SHA, so a moved tag cannot change what runs beside the
  key. Verified before merge: the signer, run on its own over a throwaway key,
  writes a `.sig` that `generate-tauri-latest-windows.mjs` accepts and
  `verify-updater-signature.mjs` verifies, with the trusted comment `tauri build`
  writes (`timestamp`, `file`, `version`); a wrong or empty password and a
  missing key exit 1 without prompting. The workflow itself runs only from a
  release tag, so the first signed build after the merge is its first run.
  **Residual:** an Authenticode certificate, once configured, is imported into
  the build job, where `tauri build` signs through it while running the same
  dependency code. None is configured (AR-4 in
  [SECURITY_THREAT_MODEL.md](../SECURITY_THREAT_MODEL.md)); configuring one
  should move that signing into the publish job too. And what the split does
  not change, stated in 1.24 so the fix is not read wider than it is: the
  publish job signs and attests whatever installer the build job hands it, so
  a dependency compromised in the build still puts its code into that release
  under a valid signature and provenance. That is the threat model's
  compromised-dependency adversary, whose build-time half it keeps out of
  scope, and a dependency the app bundles reaches every installation through
  the app itself anyway. What U-2 ended is the key leaving the pipeline, which
  would have outlived every release and needed none to be used.
- **U-3 — any `v*` tag reached the signing key, and nothing restricted who
  could push one (Low, FIXED 2026-11-02).** The `release` environment admits a
  run by the name of its ref, and its one policy is `tag v*`. The tag gate and
  the tag-on-`main` check are steps of the workflow in the commit being run,
  so they bind the workflow as it stands on `main` and nothing else: someone
  able to push could commit a copy of
  [windows-signed-release.yml](../.github/workflows/windows-signed-release.yml)
  without them, or any workflow that names `environment: release`, push a tag
  named `v` and anything at that commit, and start it; the environment would
  admit the run and hand its job the key. The repository had no tag ruleset
  (its one ruleset covers the default branch), so such a tag took write access
  and nothing more. Rated **Low** on U-1's terms: it needs write access to the
  repository, which only the maintainer's admin account holds
  (`gh api repos/TheVoxRox/mail/collaborators`), and a workflow token cannot
  do it, since no job in any workflow holds both `contents: write` and
  `actions: write` and a push made with `GITHUB_TOKEN` starts no workflow.
  Found by this pass; v1.22 had recorded the tag-on-`main` check as closing
  the path, and v1.21 said only a run from a release tag could reach the key
  without saying that any `v*` tag is one.
  **Fix:** a tag ruleset, `release tags`, on `refs/tags/v*`, restricting
  creating, moving and deleting such a tag to the repository admin role. A run
  the environment admits is now one from a tag the maintainer pushed. An admin
  can still change the environment itself, which no setting prevents; the
  maintainer is the one admin. Like the environment, the setting lives outside
  the repository, so check it there:

  ```sh
  gh api repos/TheVoxRox/mail/rulesets/26363006 \
    --jq '{name, target, enforcement, include: .conditions.ref_name.include, rules: [.rules[].type], bypass: .bypass_actors}'
  ```

  It should read target `tag`, enforcement `active`, include
  `["refs/tags/v*"]`, rules `creation`, `update` and `deletion`, and one
  bypass actor, `RepositoryRole` 5 (admin) with `bypass_mode` `always`; it read
  so on 2026-11-02, when it was created, and again on 2026-11-09 (1.26),
  2026-11-18 (1.27), 2026-11-29 (1.28) and 2026-12-22 (1.29).
  `gh api repos/TheVoxRox/mail/rulesets`
  lists it beside the default branch's.

- **Observations of the 1.24 pass, recorded and not chased.** None reaches the
  trust chain; the upgrade path for each is to correct it in the next change
  to its file.
  - Two comments in
    [windows-signed-release.yml](../.github/workflows/windows-signed-release.yml)
    say what stopped being true in #828 and #829: the tag step's U-1 note calls
    the build job one that "holds contents: write and the updater signing key",
    and the publish job's note says no other workflow, branch or pull request
    can name the `release` environment, which U-3 qualifies.
  - [beta-channel.yml](../.github/workflows/beta-channel.yml) still logs that a
    missing `beta` release "will be created before upload", which #831 ended;
    the upload step then fails with the right message. Log text only.
  - In code the delta did not touch:
    [verify-updater-signature.mjs](../frontend/scripts/verify-updater-signature.mjs)
    calls its HTTPS assertion an open note "since v1.0", closed in v1.9;
    `lib.rs`, `updates.ts` and `tray.rs` name the `beforeunload` hook where the
    sidecar has stopped on `pagehide` since 2026-09-16 (§5); and
    [lib/tauri-config.mjs](../frontend/scripts/lib/tauri-config.mjs) describes
    updater-only and signing-only variants of the release config, of which
    only the release script is left (v1.9). Comments only.
  - §5 rested a claim on the NSIS template, which is outside `Code paths`, and
    it went stale unseen when #762 changed the template. The bullet now rests
    on the update smoke, which runs the installer that template produces. The
    template stays outside: it follows upstream on each Tauri CLI minor, and
    each of those would cost an acknowledgement here.
  - **Re-read in 1.26**, each in the tree at `721bc6e`: all four stand, and
    the 1.26 pass adds none. Three changes to those files went by without
    correcting them, #847 and #878 in `windows-signed-release.yml` and #858 in
    `lib.rs`. The upgrade path stays as stated, the next change with work of
    its own in the file: one that corrected only these comments would itself
    cost an acknowledgement here, since
    [comment-only.mjs](../frontend/scripts/lib/comment-only.mjs) reads neither
    YAML nor Rust.
  - **Re-read in 1.27**, each in the tree at `8e64a7f`: all four stand, and
    the 1.27 pass adds none. Two more changes went by the `beforeunload`
    comments without correcting them. #886 rewrote the very `tray.rs` doc
    comment that names the hook, and #929 changed `updates.ts`, whose
    `installPromptedUpdate` comment still says the exit skips it. The upgrade
    path is unchanged, and five changes to these files (#847, #858, #878, #886
    and #929) have now gone by without taking it. That says the path does not
    work for comments in files that change for other reasons. It does not say
    the comments matter: they misname a hook, and no claim and no code reads
    them.
  - **Re-read in 1.28**, each in the tree at `403aaaba`: all four stand, and
    the 1.28 pass adds none. Three more changes went by them: #1002 in
    `windows-signed-release.yml`, #1021 in `lib.rs`, a few lines above the
    `install_pending_update` comment that names `beforeunload`, and #1025,
    which rewrote the `showUpdateFailure` comment in `updates.ts` and left the
    `installPromptedUpdate` one. Of these stale comments, the ones in
    `updates.ts`, `verify-updater-signature.mjs` and `lib/tauri-config.mjs`
    are ones a change of their own would correct without an acknowledgement,
    since [comment-only.mjs](../frontend/scripts/lib/comment-only.mjs) reads
    TypeScript and JavaScript exactly; those in Rust and YAML would still cost
    one.
  - **Re-read in 1.29**, each in the tree at `b228af5f`: all four stand. Two
    more changes went by them: #1124 in `windows-signed-release.yml`, which
    moved only a pin, and #1168 in `lib.rs`, which added a browser argument
    and its doc comment and left the `install_pending_update` comment that
    names `beforeunload`.

- **Observation of the 1.29 pass: a boot that never ends never reaches the
  startup check. Closed 2026-12-22 (1.30, #1171)** by the upgrade path it
  names: both calls take the boot's signal and give up on their wait when it
  aborts, and §5 says how. The pass of 1.31 confirmed the closure at
  `f1a1eb08`. What follows is the record as 1.29 wrote it, true at
  `b228af5f`. §5's claim is about a boot that ends:
  the check runs after one that succeeds and after one that fails, a timeout
  among the failures. The boot's 60-second timeout ends a boot only through
  the waits that take its signal, which are the session load, the readiness
  check and, since #1166, the start folder's wait for the folder list.
  `loadClientConfig` and `loadAccounts`, which the boot awaits after the
  readiness check, do not take it, and neither request has a timeout of its
  own: the app sets none, and `tauri-plugin-http` 2.10.0 applies only a
  connect timeout, and only when the caller asks for one. A backend that
  answers the readiness check and then never answers one of those two
  requests leaves the boot on its loading view. The slow-boot escalation
  there offers Retry and Restart, each another attempt that waits the same
  way. Nothing reaches `checkForUpdateAndPrompt`, and the manual check is not
  on screen: the root layout shows the loading view in place of every page
  until the boot is ready, and the boot error view only for a boot, a session
  or an account list that has failed, where a hung request is still loading.
  **Low**, availability
  only: no adversary of the threat model drives it, since the sidecar is the
  app's own process, but it strands the installation §5's v1.17 change was
  made for, one whose release does not start on some machine, short of a
  manual download. Not in the delta: both calls predate #1166, which put a
  wait between them and the check that the signal does bound. **Upgrade
  path:** give `loadClientConfig` and `loadAccounts` the boot's signal, or race
  them against it, so that the timeout ends every wait in front of the check.

- **Observation of the 1.31 pass, recorded and not chased: the bounded boot
  rests on code outside `Code paths`.** §5 claims that every wait in front of
  the startup check that depends on the backend answering ends when the boot's
  signal aborts. Under `Code paths` only `bootstrap.ts` hands the signal on.
  The waits that give up on it are elsewhere: in `api/session.ts`,
  `api/readiness.ts` and `lib/mail/startFolder.ts`, and since 1.30 also in
  `stores/accounts.ts` and `stores/clientConfig.ts`, through `lib/delay.ts`. A
  change that stopped one of them giving up would not show as drift in
  `check:audits`, so §5's claim could turn false without this audit being
  asked. **Tests hold part of it, not all** (corrected in 1.32, where 1.31 said
  that they hold it). For 1.32 the signal was taken away at one place at a time
  and the whole unit suite run each time. The two readiness rows failed no test
  then; 1.33 added theirs and ran those two again:

  | Signal taken away in                               | Tests that fail                                          |
  | -------------------------------------------------- | -------------------------------------------------------- |
  | `bootstrap.ts`, the session load                   | one in `bootstrap.test.ts`                               |
  | `bootstrap.ts`, the readiness check                | one in `bootstrap.test.ts` (1.33)                        |
  | `bootstrap.ts`, the client config and account list | two in `bootstrap.test.ts`, one for each                 |
  | `api/session.ts`                                   | **none**                                                 |
  | `api/readiness.ts`                                 | two in `readiness.test.ts` (1.33)                        |
  | `lib/mail/startFolder.ts`                          | one in `startFolder.test.ts`                             |
  | `api/accounts.ts` and `api/clientConfig.ts`        | **none**                                                 |
  | `unlessAborted` in `lib/delay.ts`                  | four in `delay.test.ts` and the abort case of each store |

  The readiness check was the gap that mattered: its request has no timeout and
  no `unlessAborted` around it, so an unanswered one ends only because the
  signal cancels it. The two gaps left cost no boot that never ends. The session
  load ends by its own count of attempts, about 30 seconds, with or without the
  signal. The two API wrappers only cancel the request; the wait ends in the
  stores. The code does all of this today, read at `f1a1eb08`, so §5's claim
  stands. **Low**, availability only. What a regression would cost is the 1.29
  observation again: a boot that never ends, never reaching the startup check,
  with the manual check off screen. **Upgrade path:** its first step, the
  readiness tests, is done (1.33). What is left is to add those files to
  `Code paths`, at the price of acknowledging their changes that have nothing
  to do with the boot; or to put the boot's waits behind one helper under
  `Code paths`.

- **Base-config updater block is a dev reference, not the release source of
  truth.** [tauri.conf.json](../frontend/src-tauri/tauri.conf.json) carries a
  hardcoded pubkey + `TheVoxRox/mail` endpoint; the shipped values come from the
  CI `TAURI_UPDATER_*` env via the release config. A bare `npm run tauri:build`
  would use the base values **and** produce **no `.sig`** (no build does since
  v1.20: the publish job signs), so such a build cannot be a valid release — but
  the guard against publishing one is **procedural** (RELEASE_CHECKLIST §3a),
  not enforced in code. Pubkeys are public by nature, so committing one leaks no
  secret. Since #755 the base key is the one releases sign with, so
  `verify-updater-signature.mjs` with `--config` set to the base file verifies a
  published release; the shipped key still comes from the release config,
  where `requireEnv` still throws on an empty one. Since #829 that key is
  `068F68E532BCF6DC` (v1.21); releases up to `v0.2.0-beta.1` were signed with
  the retired `AA238C4CC59B9906` and verify only against that one.
- ~~**`dangerousInsecureTransportProtocol`** is env-gated and unset; a future CI
  lint asserting it is never `true` for a release would make the HTTPS-only
  guarantee explicit rather than default.~~ **Closed 2026-08-28** (v1.9), after
  being open since v1.0 (2026-07-09). The assertion lives in
  [verify-updater-signature.mjs](../frontend/scripts/verify-updater-signature.mjs),
  which already reads the generated release config, so it judges what ships
  rather than the env var behind it. A config spelling the flag out as `false`
  still passes — Tauri's own default is `false`, and treating "mentioned" as
  "enabled" would fail a correct release.

## 7. References

- [SECURITY_THREAT_MODEL.md](../SECURITY_THREAT_MODEL.md) — Boundary 6 STRIDE matrix + AR-2.
- [API_SURFACE_AUDIT.md](API_SURFACE_AUDIT.md) / [CONTENT_RENDERING_AUDIT.md](CONTENT_RENDERING_AUDIT.md) — companion boundary audits.
- [backend/SECURITY_RELEASE_CHECK.md](../backend/SECURITY_RELEASE_CHECK.md) — per-release security gate.

## 8. Change log

- **1.54** (2027-01-02) — **the independent pass over 1.52 and 1.53, re-verified against
  `97aad131`**, the squash commit of #1305, clearing three acknowledgements, by a separate agent that wrote none of it
  (Claude Opus 5.6). Nothing blocks. Under `Code paths` the delta since `175bf8cc` is #1283, #1297 and #1302, read in
  full. #1302 had no entry here: it puts a space before the hidden note of the link in the dialog after a failed update,
  so a screen reader does not read the two as one word.
  **Confirmed** (run): no capability under `updater:`, the commands of §1, the `actions/attest` commit as that of v4.2.2;
  the environment `release`, its `v*` policy, where the secrets lie, the tag ruleset and immutable releases read as §2
  and §6 say. The runs of `v0.2.3-beta.1`, `v0.2.3-beta.2` and `v0.2.3` (51330474321, 51560186944 and 51665685621)
  passed the key-pair gate and made the attestation.
  **Corrected**: §2 counted twelve releases signed by the new key, and it is fifteen with those three, which are also
  immutable. `Applies to` names what `v0.2.3` lacks.
  **Waits for a release**: none has been built with `actions/attest` yet, so at the next one look at that step and run
  `gh attestation verify` on the installer. No update was run. No code or test changes. No STRIDE row moves. Verdict:
  **PASS**.
- **1.53** (2026-12-31) — **the page may ask for its own keyboard focus** (#1297), by the session that wrote it
  (Claude Opus 5.6). `capabilities/default.json` grants `core:webview:allow-set-webview-focus`, which
  `fileDialogFocus.ts` calls when the dialog of a file input closes: Windows left the focus on the native window
  and no key reached the page. The command takes the label of a webview, and the app has one; it moves the keyboard
  focus into it and neither reads nor returns anything. Still nothing under `updater:`, and `generate_handler!` and
  `lib.rs` are byte-identical. Nothing that checks, downloads or installs an update changes. The **E** row of
  Boundary 4 names the grant. No separate pass has read it. Anchor unchanged, the drift acknowledged. Verdict
  unchanged.
- **1.52** (2026-12-30) — **links are opened by another plugin, and the attestation is made by the action behind the old one** (#1283), by the
  session that wrote it (Claude Opus 5.6). `capabilities/default.json` grants `opener:allow-open-url` in place of `shell:allow-open`
  ([CONTENT_RENDERING_AUDIT.md](CONTENT_RENDERING_AUDIT.md) 2.65) and still nothing under `updater:`; `lib.rs` registers
  tauri-plugin-opener without its script, and the commands in `generate_handler!` are the same. The publish job calls
  `actions/attest`, pinned to the commit of its v4.2.2, where `actions/attest-build-provenance` had only passed its inputs on
  to that action; the subject, the permissions and the one variable the wrapper set are the same. No release was built with it.
  Nothing that checks, downloads, signs or installs an update changes. No STRIDE row of this boundary moves. A separate pass
  found the pinned commit to be v4.2.2 and the inputs and permissions right, and had no note here. Anchor unchanged, the drift acknowledged. Verdict unchanged.
- **1.51** (2026-12-30) — **the independent pass over 1.49 and 1.50, re-verified against
  `175bf8cc`**, the squash commit of #1277, clearing two acknowledgements, by a session that wrote none of it (Claude Opus 5.6).
  The rule was the default of [AUDIT_GUIDE.md](AUDIT_GUIDE.md) §5: a false claim or a finding that reaches confidentiality or integrity blocks, the rest is recorded. Under `Code paths` the delta since `df37a536` is #1275 and #1277, read in
  full: the class of the progress bar, three values of the About page, and one hash in
  `script-src` and its development twin, which is that of the forwarder (run, by the unit
  tests). Nothing that checks, downloads or installs an update changes. `Applies to` names
  what `v0.2.3` lacks. No update was run. No code or test changes. No STRIDE row moves.
  Verdict: **PASS**.
- **1.50** (2026-12-30) — **the next hash of the message body's forwarder** (#1277), by the
  session that wrote it (Claude Opus 5.6). `script-src` and its development twin name the
  script that makes a body without a link a Tab stop
  ([CONTENT_RENDERING_AUDIT.md](CONTENT_RENDERING_AUDIT.md) 2.61) in place of the one
  before; no other source changes, nor anything on the update path. No STRIDE row moves.
  No separate pass has read it. Anchor unchanged, the drift acknowledged. Verdict
  unchanged.
- **1.49** (2026-12-29) — **syntax Svelte 5.63 deprecates, replaced** (#1275), by the
  session that wrote it (Claude Opus 5.6). In `UpdatePromptDialog.svelte` the class that
  makes the progress bar pulse is given through `cn`, on the same condition, and in
  `AboutSettings.svelte` three values of the template are declared the new way. What the
  user is asked, and what checks, downloads or installs an update, does not change. No
  STRIDE row moves. No separate pass has read it. Anchor unchanged, the drift
  acknowledged. Verdict: **PASS**.
- **1.48** (2026-12-28) — **the independent pass over 1.47, re-verified against
  `df37a536`**, the squash commit of #1260, clearing one acknowledgement, by a
  session that wrote none of it. **No finding.** `tauri.conf.json` alone moved
  under `Code paths`, by the one hash in `script-src` of `csp` and of `devCsp`.
  The hash is the SHA-256 of the forwarder in `mailFrame.ts`, recomputed from its
  literal, and the two `script-src` are equal. **Corrected**: §3 lists the
  versions that replaced the hash and left out 1.47. Static, but for the
  forwarder itself, which ran in Edge in the e2e build
  ([CONTENT_RENDERING_AUDIT.md](CONTENT_RENDERING_AUDIT.md) 2.54), not in the
  installed app. Verdict stays **PASS**.
- **1.47** (2026-12-28) — **the message body's forwarder has a new hash again
  ([CONTENT_RENDERING_AUDIT.md](CONTENT_RENDERING_AUDIT.md) 2.53, #1260); drift
  acknowledged, the anchor stays `d1b8f0e5`, verdict stays PASS.**
  `tauri.conf.json` alone moved under `Code paths`, by that one hash in
  `script-src` of `csp` and of `devCsp`. `connect-src`, the endpoints, the public
  key, `allowDowngrades` and the bundle settings are untouched (§3). It waits for
  a pass by another session.

- **1.46** (2026-12-28) — **the independent pass over 1.45, re-verified against
  `d1b8f0e5`**, the squash commit of #1259, clearing one acknowledgement, by a
  session that wrote none of it. **No finding.** `tauri.conf.json` alone moved
  under `Code paths`, by the one hash in `script-src` of `csp` and of `devCsp`
  and by the version, which the cuts of v0.2.3 wrote. The hash is the SHA-256 of
  the forwarder in `mailFrame.ts`, recomputed from its literal, and the two
  policies are still equal. §3 holds as written. Static, but for the forwarder
  itself, which ran in Edge under this policy in the e2e build
  ([CONTENT_RENDERING_AUDIT.md](CONTENT_RENDERING_AUDIT.md) 2.52), not in the
  installed app. Verdict stays **PASS**.

- **1.45** (2026-12-28) — **the message body's forwarder has a new hash again
  ([CONTENT_RENDERING_AUDIT.md](CONTENT_RENDERING_AUDIT.md) 2.51, #1259); drift
  acknowledged, the anchor stays `469ed45f`, verdict stays PASS.**
  `tauri.conf.json` alone moved under `Code paths` by it, by that one hash in
  `script-src` of `csp` and of `devCsp`. `connect-src`, the endpoints, the public
  key, `allowDowngrades` and the bundle settings are untouched (§3). It waits for
  a pass by another session.
- **1.44** (2026-12-23) — **the independent pass over 1.43, re-verified against
  `469ed45f`**, the squash commit of #1196, clearing one acknowledgement, by a
  session that wrote none of it. **No finding.** `tauri.conf.json` alone moved
  under `Code paths`, by two lines: the one hash in `script-src` of `csp` and of
  `devCsp`. It is the SHA-256 of the forwarder in `mailFrame.ts`, recomputed from
  its literal, and the two policies are still equal. §3 holds as written. Static,
  but for the forwarder itself, which ran in WebView2 under this policy
  ([CONTENT_RENDERING_AUDIT.md](CONTENT_RENDERING_AUDIT.md) 2.21, which has a
  functional observation on printing open). Verdict stays **PASS**.

- **1.43** (2026-12-23) — **the message body's forwarder has a new hash again
  ([CONTENT_RENDERING_AUDIT.md](CONTENT_RENDERING_AUDIT.md) 2.20); drift
  acknowledged, the anchor stays `1daae33c`, verdict stays PASS.**
  `tauri.conf.json` alone moved under `Code paths`, by that one hash in
  `script-src` of `csp` and of `devCsp`. `connect-src`, the endpoints, the public
  key, `allowDowngrades` and the bundle settings are untouched (§3). It waits for
  a pass by another session.

- **1.42** (2026-12-23) — **the independent pass over 1.41, re-verified against
  `1daae33c`**, the squash commit of #1190, clearing one acknowledgement, by a
  session that wrote none of it. **No finding.** `tauri.conf.json` alone moved
  under `Code paths`. Compared value by value, it differs from `2a79678f` in
  `script-src` of `csp` and of `devCsp` and nowhere else, and in each by the one
  hash, which is the SHA-256 of the forwarder in `mailFrame.ts`, recomputed from
  its literal. `csp` and `devCsp` are still equal. §3 holds as written. Static,
  but for the forwarder itself, which ran in WebView2 under this policy
  ([CONTENT_RENDERING_AUDIT.md](CONTENT_RENDERING_AUDIT.md) 2.19). Verdict stays
  **PASS**.

- **1.41** (2026-12-22) — **the message body's forwarder has a new hash again
  ([CONTENT_RENDERING_AUDIT.md](CONTENT_RENDERING_AUDIT.md) 2.18); drift
  acknowledged, the anchor stays `2a79678f`, verdict stays PASS.**
  `tauri.conf.json` alone moved under `Code paths`, by that one hash in
  `script-src` of `csp` and of `devCsp`. `connect-src`, the endpoints, the public
  key, `allowDowngrades` and the bundle settings are untouched (§3). It waits for
  a pass by another session.

- **1.40** (2026-12-22) — **the independent pass over 1.39, re-verified against
  `2a79678f`**, the squash commit of #1188, clearing one acknowledgement, by a
  session that wrote none of it. **No finding.** `tauri.conf.json` alone moved
  under `Code paths`. Compared value by value, it differs from `788a2646` in
  `script-src` of `csp` and of `devCsp` and nowhere else, and in each by the one
  hash, which is the SHA-256 of the forwarder in `mailFrame.ts`, recomputed from
  its literal. `csp` and `devCsp` are still equal. §3 holds as written. Static,
  but for the forwarder itself, which ran in WebView2 under this policy
  ([CONTENT_RENDERING_AUDIT.md](CONTENT_RENDERING_AUDIT.md) 2.17). Verdict stays
  **PASS**.

- **1.39** (2026-12-22) — **the message body's forwarder has a new hash
  ([CONTENT_RENDERING_AUDIT.md](CONTENT_RENDERING_AUDIT.md) 2.16); drift
  acknowledged, the anchor stays `788a2646`, verdict stays PASS.**
  `tauri.conf.json` alone moved under `Code paths`, by that one hash in
  `script-src` of `csp` and of `devCsp`. No source was added, and
  `connect-src`, the endpoints, the public key, `allowDowngrades` and the bundle
  settings are untouched (§3). It waits for a pass by another session.

- **1.38** (2026-12-22) — **the independent pass over 1.37, re-verified against
  `788a2646`**, the squash commit of #1186, clearing one acknowledgement, by a
  session that wrote none of it. **No finding.** Of the paths above only `lib.rs`
  moved, by one entry in `--disable-features`, its comment and one test. §1
  holds: the updater's requests are made in Rust, and no command, endpoint,
  capability or bundle setting changed. The comment's claim about wry, written for
  0.55, was read again in the locked 0.58.2 and holds: the default string is built
  only when the app passes none, and it names the same three features. The app opens
  one window, so no other webview runs without the entry. What was measured is in
  [CONTENT_RENDERING_AUDIT.md](CONTENT_RENDERING_AUDIT.md) 2.15. Verdict unchanged:
  **PASS**.

- **1.37** (2026-12-22) — **the webview sends no network error reports (F9 of
  [CONTENT_RENDERING_AUDIT.md](CONTENT_RENDERING_AUDIT.md) 2.14); drift
  acknowledged, the anchor stays `c98c0346`, verdict stays PASS.** `lib.rs` alone
  moved under `Code paths`: one more feature in the `--disable-features` switch of
  `webview_browser_args`, its comment and a test. The commands, the endpoints and
  the updater plugin are untouched (§1).

- **1.36** (2026-12-22) — **the independent pass over 1.35, re-verified against
  `c98c0346`**, the squash commit of #1184, clearing one acknowledgement, by a
  session that wrote none of it. **No finding.** §3 holds: `script-src` gained
  one hash and `img-src` gained `https:`, and `connect-src`, the endpoints, the
  public key, `allowDowngrades` and the bundle settings did not move. An image
  request can neither start an update nor hand one to the updater, which takes no
  URL from the page (§1). **Corrected:** `Applies to` did not count #1184 among
  what v0.2.2 lacks. What the wider policy means for the message body is in
  [CONTENT_RENDERING_AUDIT.md](CONTENT_RENDERING_AUDIT.md) 2.11. Verdict
  unchanged: **PASS**.

- **1.35** (2026-12-22) — **the CSP widened for the message body (F7 of
  [CONTENT_RENDERING_AUDIT.md](CONTENT_RENDERING_AUDIT.md) 2.10); drift
  acknowledged, the anchor stays `f1a1eb08`, verdict stays PASS.** §3 said the
  policy only ever narrowed, which no longer holds. `tauri.conf.json` alone
  moved under `Code paths`, in `script-src` and `img-src` of both policies. The
  updater does not go through the webview, and the `connect-src` this audit
  rests on, the endpoints and the public key are untouched.

- **1.34** (2026-12-22) — **the three test claims of 1.33 confirmed by another
  session (Claude Opus 5.6); nothing under `Code paths` moved, the anchor stays
  `f1a1eb08`, verdict stays PASS.** With the signal taken from the call in
  `bootstrap.ts`, from the readiness request and from the pause between two
  attempts, exactly one test fails each time, the one 1.33 names, over
  `bootstrap.test.ts` and `readiness.test.ts`. For the reader of §3: the CSP it
  calls narrow is also what disables the message body's forwarder in a packaged
  build ([CONTENT_RENDERING_AUDIT.md](CONTENT_RENDERING_AUDIT.md), F7), so the
  fix of that finding will widen it and will show here as drift.

- **1.33** (2026-12-22) — **the readiness tests §6 asked for exist (#1174); no
  code moved, the anchor stays `f1a1eb08`, verdict stays PASS.** Three tests: a
  boot whose readiness check never ends fails with its timeout and reaches the
  startup check (`bootstrap.test.ts`), and the readiness check gives up when the
  signal aborts, on a request that is never answered and in the pause between
  two attempts (`readiness.test.ts`). Each was seen to fail with the signal
  taken away: from the call in `bootstrap.ts`, from the request, and from the
  pause. Of the places §6 lists, `api/session.ts` and the two API wrappers are
  still held by no test, and neither can keep a boot from ending. The
  observation stays open for its other half, the files outside `Code paths`.
- **1.32** (2026-12-22) — **corrects what 1.31 said about its own tests and
  method; no code moved, the anchor stays `f1a1eb08`, verdict stays PASS.** By
  the session that wrote 1.31, on reading its record again after it had landed
  (#1172). Four statements of 1.31 were wrong:
  - "Each layer is held by a test that fails without it, run and seen", and
    §6's "took each layer away in turn". The pass had neutralized three: the
    two calls in `bootstrap.ts`, `unlessAborted`, and the stores' abort
    branch. The other waits it named had not been tried.
  - "Tests hold it instead". Tried now over the whole unit suite, no test fails
    when the readiness check loses the signal, in `bootstrap.ts` or in
    `api/readiness.ts`, nor when `api/session.ts` or the two API wrappers do.
    §6 has the table and says which gap matters.
  - The session load gives up in `api/session.ts`; §6 named `stores/session.ts`,
    which only passes the options on.
  - The stopping rule was not "stated before it began". It was the default of
    AUDIT_GUIDE §5, which the brief did not replace, and it was written down
    with the result.

  §6 and the method are corrected in place; the 1.31 entry below stays as it
  was written. What 1.31 confirmed about the code stands: 1.30's claims rest on
  the code as read, not on the tests. The observation stays Low, and its
  upgrade path now begins with the missing readiness test.

- **1.31** (2026-12-22) — **the pass over 1.30, re-verified against
  `f1a1eb08`, the squash commit of #1171, clearing its one acknowledgement;
  verdict stays PASS.** By a session that wrote none of the code or text it
  read. It did write the 1.29 observation that #1171 closes, and the brief of
  the session that made the change. Under `Code paths` the delta since
  `b228af5f` is #1171 in `bootstrap.ts`, every changed line read, with the code
  behind the two calls read beside it (method above). The stopping rule was
  the default of AUDIT_GUIDE §5, stated before it began. **1.30 is confirmed,
  and no claim is false at `f1a1eb08`:**
  - The two requests take the boot's signal, and `tauri-plugin-http` 2.10.0
    cancels a request on abort.
  - The wait gives up whether or not the request ends.
  - A boot stalled there fails with `BootTimeoutError` and calls
    `checkForUpdateAndPrompt` on its failure path.
  - The sidecar start in front of them awaits only the shell.
  - A client config that fails still falls back and lets the boot go on; one
    given up on rejects and puts the store back as it was.
  - Each layer is held by a test that fails without it, run and seen.

  Nothing in the trust chain moved: apart from `bootstrap.ts`, everything
  under `Code paths` is byte-identical to `b228af5f`. **One observation
  recorded, not chased (§6):** the waits that make the boot end sit outside
  `Code paths`, so `check:audits` would not see a change that stopped one of
  them honouring the signal; tests hold it instead. Low, availability only,
  with an upgrade path.

- **1.30** (2026-12-22) — **the observation of the 1.29 pass is closed: a boot
  that never ends now reaches the startup check; no claim in the trust chain
  moved, verdict stays PASS.** §5, §6. `loadClientConfig` and `loadAccounts`
  take the boot's signal (#1171). Each hands it to its request, which
  `tauri-plugin-http` 2.10.0 cancels on abort (`fetch_send` selects on the
  receiver `fetch_cancel` closes), and gives up on its wait whether or not the
  request ends, so the 60-second timeout reaches every wait in front of the
  check that depends on the backend. A boot stalled there fails with
  `BootTimeoutError` and calls `checkForUpdateAndPrompt` once on its failure
  path, as v1.17 made it, and the boot error view puts the manual check on
  screen. Read against §1: `updates.ts`, the shell commands, the capabilities,
  `tauri.conf.json` and the workflows are untouched, and `bootstrap.ts`
  changes only in passing the signal to the two calls and in the comment
  above them, so the check's egress is what it was: once per process, plus
  what the user asks for. `bootstrap.test.ts` holds it for each request;
  without the two `{ signal }` arguments both cases hang until the test's own
  timeout, run and seen. Written by the session that made the change, so it
  waits for a pass; the anchor stays `b228af5f`, and the change is recorded in
  the ledger.
- **1.29** (2026-12-22) — **re-verified against `b228af5f`, clearing the six
  acknowledgements recorded since 2026-11-30; verdict stays PASS.** By a
  session that wrote none of the delta, #1047 to #1168. It ran at 6 of 8, when
  `check:audits` warned that the cap was near. The delta since `403aaaba` was
  read as one change (method above). The stopping rule was the default of
  AUDIT_GUIDE §5, which the brief did not replace: a claim false at the audited
  commit, or a finding that reaches confidentiality or integrity, blocks the
  record; an availability-only finding, or an observation on code the delta
  did not touch, is recorded and not chased. **No finding, and no claim false
  at the audited commit.** Nothing in the trust chain moved:
  - `check_for_update`, `download_pending_update`, `install_pending_update`,
    `take_expected_update`, `PendingUpdate`, `DownloadedUpdate` and
    `beta_endpoint_override` are byte-identical to the anchor. Under
    `frontend/src-tauri/src` the delta is one browser argument in `lib.rs`
    with its doc comment and test (#1168) and a doc comment in `new_mail.rs`
    (#1089), and `generate_handler!` lists the same commands as at
    `403aaaba`.
  - `capabilities/` is byte-identical: nothing under `updater:` or
    `notification:`, and no `emit`.
  - `tauri.conf.json` moved only its version, with the pinned key still
    `068F68E532BCF6DC`.
  - In `windows-signed-release.yml` only the setup-node pin moved, in both
    jobs, to the commit upstream's `v7.2.0` names. `beta-channel.yml` and the
    six release scripts are byte-identical. No `${{ }}` sits inside a `run:`
    block of either workflow.
  - `updates.ts` and both update dialogs' text paths are unchanged, and
    `{@html}` is still absent from `frontend/src`.

  **Two changes reach §5, and both claims hold.** #1166 put the start
  folder's wait between the account list and the startup check. The wait ends
  when the boot's signal aborts, and an attempt superseded during it returns
  before the check, which the mutation in the method shows a test holding.
  #1055 moved the update prompt's buttons and About's Check for updates from
  `disabled` to `aria-disabled`, on which `Button` refuses the press. The
  prompt's buttons are still unavailable on `installing` alone, and
  `installPromptedUpdate` still refuses a second run by itself. §5 now names
  both.

  **One observation recorded, not chased (§6):** a boot that never ends never
  reaches the startup check, because the boot's timeout does not reach the
  client-config and account-list requests and neither has a timeout of its
  own. Low, availability only, in code the delta did not touch, with an
  upgrade path.

  Made more precise, from the four releases since 1.28: the key-pair gate and
  the tag-on-`main` check passed on `v0.2.2-beta.1` to `v0.2.2`, and all four
  are signed by the new key (§2). All four read `immutable: true` (§2), and
  the update smoke passed on each candidate, updating from `v0.2.1` (§5). §1
  names #1168's browser argument, which registers nothing. The header's
  `Applies to` names `v0.2.2`. The four 1.24 observations stand (§6), and two
  more changes went by them. Static apart from the tests and the reads the
  method lists. The tests named there passed locally at `b228af5f`, and CI on
  `main` at `b228af5f` passed.

- **1.28** (2026-11-29) — **re-verified against `403aaaba`, clearing the six
  acknowledgements recorded since 2026-11-23; verdict stays PASS.** By a
  session that wrote none of the delta, #1002 to #1035. It ran at 6 of 8, when
  `check:audits` warned that the cap was near. The delta since `8e64a7f` was
  read as one change (method above). The stopping rule was the default of
  AUDIT_GUIDE §5, which the brief did not replace: a claim false at the audited
  commit, or a finding that reaches confidentiality or integrity, blocks the
  record; an availability-only finding, or an observation on code the delta
  did not touch, is recorded and not chased. **No finding, and no claim false
  at the audited commit.** Nothing in the trust chain moved:
  - `check_for_update`, `download_pending_update`, `install_pending_update`,
    `take_expected_update`, `PendingUpdate`, `DownloadedUpdate` and
    `beta_endpoint_override` are byte-identical to the anchor. Under
    `frontend/src-tauri/src` the delta is the window builder's title in
    `lib.rs` (#1021) and one test string in `redact.rs` (#1035), and
    `generate_handler!` lists the same commands as at `8e64a7f`.
  - `capabilities/` is byte-identical: nothing under `updater:` or
    `notification:`, and no `emit`.
  - `tauri.conf.json` moved only its version, with the pinned key still
    `068F68E532BCF6DC`.
  - In `windows-signed-release.yml` only the build job's setup-java pin moved,
    to the commit upstream's `v6.3.0` names. That job holds no updater key,
    and `publish-release`, which does, runs no setup-java. `beta-channel.yml`
    and the six release scripts are byte-identical. No `${{ }}` sits inside a
    `run:` block of either workflow.
  - `{@html}` is still absent from `frontend/src`. The failure dialog shows
    the same text as at the anchor, now behind a disclosure.

  **One claim had gone stale with the delta, and it now follows the code.** §4
  placed the failure dialog's message in a `<span>` inside the description.
  Since #1025 it is a `<p>` in a closed bits-ui Collapsible after the buttons,
  still a text node with a constant `lang`. It was true at `8e64a7f`, so it is
  not a false claim under the rule, and the threat model names neither
  element, so no row moves.

  Made more precise, from the four releases since 1.27: the key-pair gate and
  the tag-on-`main` check passed on `v0.2.1-beta.1` to `v0.2.1`, and all four
  are signed by the new key (§2). All four read `immutable: true` (§2), and
  the update smoke passed on each candidate, updating from `v0.2.0` (§5). The
  header's `Applies to` names `v0.2.1`. The four 1.24 observations stand (§6),
  three more changes went by them, and §6 says which of the stale comments a
  change of its own would correct at no cost to the ledger. Static apart from
  the tests and the reads the method lists. The tests named there passed
  locally at `403aaaba`, and CI on `main` at `403aaaba` passed.

- **1.27** (2026-11-18) — **re-verified against `8e64a7f`, clearing the six
  acknowledgements recorded since 2026-11-09; verdict stays PASS.** By a
  session that wrote none of the delta, #886 to #950. It ran at 6 of 8, when
  `check:audits` warned that the cap was near. The delta since `721bc6e` was
  read as one change (method above). The stopping rule was the default of
  AUDIT_GUIDE §5, which the brief did not replace: a claim false at the audited
  commit, or a finding that reaches confidentiality or integrity, blocks the
  record; an availability-only finding, or an observation on code the delta
  did not touch, is recorded and not chased. **No finding.** Nothing in the
  trust chain moved:
  - `check_for_update`, `download_pending_update`, `install_pending_update`,
    `take_expected_update`, `PendingUpdate`, `DownloadedUpdate` and
    `beta_endpoint_override` are byte-identical to the anchor. Under
    `frontend/src-tauri/src` the delta is `new_mail.rs`, four lines of `lib.rs`
    that register it, and doc comments in `tray.rs`.
  - `capabilities/` is byte-identical: nothing under `updater:` or
    `notification:`, and no `emit`.
  - `tauri.conf.json` moved only its version, with the pinned key still
    `068F68E532BCF6DC`.
  - Both workflows and the six release scripts are byte-identical. No `${{ }}`
    sits inside a `run:` block of either workflow.
  - `{@html}` is still absent from `frontend/src`. The failure dialog shows
    the same text as at the anchor.

  **One claim was incomplete at the audited commit, and it is corrected.**
  #886 added `notify_new_mail` to `generate_handler!`, and nothing listed it.
  The B4 **E** row of the threat model named the shell's commands as those
  "listed in that same section", meaning §1, and §1 had no entry for this one.
  §1 now describes it, and the row names it. The command reaches no updater
  state, and the page reaches the notification plugin only through it.

  Made more precise, from the two releases since 1.26: the key-pair gate and
  the tag-on-`main` check passed on `v0.2.0-beta.4` and `v0.2.0`, and both
  are signed by the new key (§2). Both read `immutable: true` (§2), and the
  update smoke passed on both candidates (§5). §4 says what bits-ui's
  Progress writes and where the failure dialog's `lang` comes from. The
  header's `Applies to` names `v0.2.0`. The four 1.24 observations stand
  (§6), and two more changes went by the `beforeunload` comments. Static apart
  from the tests and the reads the method lists. The tests named there passed
  locally at `8e64a7f`, and CI on `main` at `8e64a7f` passed every job except
  Lint. Lint failed in its npm audit step on an accepted advisory that GitHub
  withdrew that day, outside this boundary.

- **1.26** (2026-11-09) — **re-verified against `721bc6e`, clearing the six
  acknowledgements recorded since 2026-11-02; verdict stays PASS.** By a
  session that wrote none of the delta, #833 to #878, at 6 of 8, before the
  cap. The delta since `c8b09a6` was read as one change (method above). The
  stopping rule was the default of AUDIT_GUIDE §5, which the brief did not
  replace: a claim false at the audited commit, or a finding that reaches
  confidentiality or integrity, blocks the record; an availability-only
  finding, or an observation on code the delta did not touch, is recorded and
  not chased. **No finding, and no claim false at the audited commit.**
  Nothing in the trust chain moved: under `frontend/src-tauri/src` the delta is
  one builder call in `lib.rs` (#858), and `generate_handler!` lists the same
  commands as at `c8b09a6`; `capabilities/` grants nothing under `updater:`
  and no `emit`; `tauri.conf.json` moved only its version, with the pinned key
  still `068F68E532BCF6DC`; `{@html}` is still absent from `frontend/src`; no
  `${{ }}` sits inside a `run:` block of either workflow; every `uses:` is
  pinned to the commit its tag names; and the signing key is named by the
  signing step of `publish-release` alone. Made more precise, from what 1.24
  could only predict: the two-job workflow has built and signed
  `v0.2.0-beta.2` and `v0.2.0-beta.3`, whose key-pair gate passed and whose
  signatures are by the new key, so `TAURI_UPDATER_PUBKEY` holds it (§2); both
  releases read `immutable: true` (§2); the update smoke passed on both
  candidates (§5); and §1 names #858's autofill switch, which registers
  nothing. The header's `Applies to` names `v0.2.0-beta.3` for the app and the
  pipeline both. The four 1.24 observations stand (§6). Static apart from the
  tests and the reads the method lists; the tests cited passed in CI on `main`
  at `721bc6e`.
- **1.25** (2026-11-03) — **the build's `npm ci` runs only the dependency
  install scripts `allowScripts` allows; verdict stays PASS.** §2: both the
  tree has (`es5-ext`, a notice, and `esbuild`, whose binary comes from its
  platform package) are denied, and `strict-allow-scripts` fails an install
  that meets one not named; `npm run build` passes with both denied. The
  workflow changes by its header comment only, and U-2's description says what
  `npm ci` ran when it was found. The v0.2.0-beta.2 sheet asked for that
  comment to be corrected on the belief that npm 11.20 already skipped unnamed
  scripts; measured, it does not, which is why the policy is set rather than
  the comment reworded. The `Audited commit` stays `c8b09a6`, the drift
  recorded in [audit-freshness.json](audit-freshness.json).
- **1.24** (2026-11-02) — **re-verified against `c8b09a6`, clearing the seven
  acknowledgements recorded since 2026-10-25; U-3 (Low) found and fixed;
  verdict stays PASS.** By a session that wrote none of the delta, #780 to
  #831, the independent pass AUDIT_GUIDE §5 asks for after the release
  pipeline changed under 1.20 to 1.23. The delta since `246b2ba` was read as
  one change (method above). The stopping rule, stated in the brief before the
  pass: a claim false at the audited commit, or a finding that reaches
  confidentiality or integrity, blocks the record; an availability-only
  finding, or an observation on code the delta did not touch, is recorded with
  severity, reason and upgrade path and not chased. Nothing in the app's trust
  chain moved: under `frontend/src-tauri/src` the delta is `redact.rs` alone,
  `generate_handler!` lists the same commands as at `246b2ba`, `capabilities/` grants
  nothing under `updater:` and no `emit`, `tauri.conf.json` moved only its
  version and pubkey (key id `068F68E532BCF6DC`, decoded from the key itself),
  `{@html}` is still absent from `frontend/src`, and no `${{ }}` sits inside a
  `run:` block of either workflow. The publish job's signing chain was run on a
  throwaway key and the tag-on-`main` reads replayed by hand (method above);
  the repository settings read as §2 states. **U-3 (Low, blocking under the
  rule, fixed):** the `release` environment admits any `v*` tag, and the
  checks of v1.22 live in the workflow a writer would be running, so a
  pushed tag at an edited workflow could reach the key; a tag ruleset now
  restricts `v*` tags to the admin role (§6). Corrected, each false at the
  audited commit: §2 said the tag-on-`main` check ended a writer's route to a
  signed build of their own commit, and that the publish job ran nothing but
  the signer and the repository's own scripts, where pinned GitHub actions run
  there too; §5 said the update smoke had never passed on a candidate, where it
  passed on the `v0.2.0-beta.1` candidate on 2026-11-01, and that the NSIS
  template ended only the shell, where #762 made it end the sidecar too before
  the 1.19 pass. Made more precise: the header's `Applies to` splits the app
  side, which `v0.2.0-beta.1` carries, from the pipeline, which the next
  release is the first to run; §2 records `immutable: false` on the two
  releases published before the setting; U-2's residual says the publish job
  signs what the build hands it. Four observations recorded in §6, none in
  the trust chain. Static apart from what the method lists as run; the tests
  cited passed in CI on `main` at `c8b09a6`.
- **1.23** (2026-11-02) — **published releases are immutable; verdict stays
  PASS.** §2: the repository setting is on, which locks a published release's
  files and tag, and `beta-channel.yml` stops creating the `beta` release, so
  a missing or locked `beta` fails the run instead of freezing the beta
  channel. Its upload step now reads the release's `immutable` field through
  `gh api`, with every outside value still arriving through `env:` (U-1
  holds); the guard, the force path and the manifest are untouched. The
  `Audited commit` stays `246b2ba`, the drift recorded in
  [audit-freshness.json](audit-freshness.json).
- **1.22** (2026-11-02) — **the signed build checks that the tag's commit is
  on `main` with green CI; verdict stays PASS.** §2: a step after the tag gate
  enforces what RELEASE_PROCESS step 3 asked and only `release:status`
  checked, and the build job gains `actions: read` to list the CI runs. Tried
  before merge against the repository: it passes the `v0.2.0-beta.1` commit
  and fails a squashed pull request's head as `diverged`. No other step,
  permission or pin changes, and no `run:` block holds an expression (U-1
  holds). The `Audited commit` stays `246b2ba`, the drift recorded in
  [audit-freshness.json](audit-freshness.json).
- **1.21** (2026-11-02) — **the signing key is replaced and becomes a secret
  of the `release` environment, which admits only `v*` tags; verdict stays
  PASS.** §2: the
  publish job names the environment, the two key secrets leave the repository
  level, and the commands that show the setting are listed, since it lives in
  the repository's settings rather than in a file this audit can hash. The
  workflow changes by that one key and the `release-tag` input's description;
  the tag gate and the jobs' steps are untouched. The key itself is replaced:
  `068F68E532BCF6DC` in place of `AA238C4CC59B9906`, which U-2 had exposed
  and of which no copy existed outside GitHub. The new pubkey goes into the
  base `tauri.conf.json`, the `TAURI_UPDATER_PUBKEY` secret and the gate's
  test; verification itself is unchanged. Installed `0.1.0` and
  `0.2.0-beta.1` trust the retired key and are updated by hand, which the
  maintainer accepted as their only installations. The `Audited commit` stays
  `246b2ba`, the drift recorded in [audit-freshness.json](audit-freshness.json).
- **1.20** (2026-11-02) — **U-2 (Medium) found and fixed; verdict stays
  PASS.** §2 and §6: the updater signing key leaves the job that runs dependency
  code for a publish job of its own on a fresh runner, the build makes no
  updater artifact, checkout persists no token, and every workflow pins its
  actions to commit SHAs. Found in a best-practices review of the release
  process. The trust chain the app enforces did not move: same pubkey, same
  manifest shape, same signature format and version binding, and the key-pair
  gate still judges the generated config and manifest. The `Audited commit`
  stays `246b2ba`; the drift in `windows-signed-release.yml`, `beta-channel.yml`
  (its pins only) and `prepare-tauri-windows-release-config.mjs` is what this
  entry describes, recorded in [audit-freshness.json](audit-freshness.json).
- **1.19** (2026-10-25) — **re-verified against `246b2ba`, clearing the seven
  acknowledgements recorded since 2026-10-12; verdict stays PASS.** By a
  session that wrote none of the delta, at 7 of 8, together with the content
  rendering audit. The delta since `5def679` was read as one change (method
  above), held to the rule of [AUDIT_GUIDE.md](AUDIT_GUIDE.md) §5 stated before
  the pass. **No finding.** Nothing in the trust chain moved: under
  `frontend/src-tauri/src` the delta is `redact.rs`, `logs.rs` and one
  `mod redact;` line in `lib.rs`, so `check_for_update`,
  `download_pending_update`, `install_pending_update`, `PendingUpdate`,
  `DownloadedUpdate` and `beta_endpoint_override` are byte-identical to the
  anchor; `generate_handler!` still lists the three updater, two preference,
  three tray and three log commands and nothing else; `capabilities/` grants
  nothing under `updater:` and no `emit`; `tauri.conf.json` moved only the base
  pubkey (#755), with the CSP, `allowDowngrades` and the endpoint untouched;
  both workflows and the release scripts are byte-identical, and no `${{ }}`
  sits inside a `run:` block of either workflow; `{@html}` is still absent from
  `frontend/src`; the frontend files moved in import specifiers (#721) and, in
  `BootErrorView.svelte`, in the dump's props (#734), with the manual check
  unchanged. Static only; the tests cited passed in CI on `main` at
  `246b2ba`. One claim was false at the audited commit and is corrected: §2
  said the key-pair gate had never run on a real release, where it has passed
  on five builds of `v0.1.0`, the published one among them. Made more precise:
  §1's `export_logs` falls back to the data root when there is no Downloads
  folder, which it has done since #701, and redacts since #704; §5 names the
  update job of Release Candidate Smoke (#761), which has not passed on a
  candidate yet; §6 says the base config's key is the release key since #755.
- **1.18** (2026-10-12) — **re-verified against `5def679`, clearing the seven
  acknowledgements recorded since 2026-09-16; verdict stays PASS.** Done by an
  agent that is not the author of #701, at 7 of 8, one acknowledgement short of
  the cap, together with the API surface audit's re-verification. The delta
  since `a2e6d43` was read as one change (method above), and every claim
  re-checked in the tree. Nothing in the trust chain moved: `check_for_update`,
  `download_pending_update`, `install_pending_update`, `PendingUpdate`,
  `DownloadedUpdate` and `beta_endpoint_override` are byte-identical to the
  anchor; `capabilities/` and `tauri.conf.json` (CSP, `allowDowngrades`,
  `plugins.updater`) are untouched, as are both workflows, the release scripts
  and the two update dialogs; `{@html}` is still absent from `frontend/src`,
  and no `${{ }}` sits inside a `run:` block of either workflow. Corrected: §1
  said
  `generate_handler!` lists the updater, preference and tray commands and
  nothing else; #701 added `export_logs`, `log_sidecar_stderr` and
  `log_sidecar_exit`, which §1 now describes — they take no path, URL, key or
  version and reach no updater state — with the commands that regenerate the
  list. §5 names `hasNativeShell()`, to which #701 moved the Tauri test of
  `updates.ts` unchanged, and `frontend/src/lib/nativeShell.ts` joins
  `Code paths`. The header gains the `Auditor` row the guide requires. What the
  Save logs ZIP of `export_logs` carries is a finding of the API surface audit
  (A4, Low), not of this boundary.
- **1.17** (2026-10-11) — **an update can now reach a build that does not
  start; no claim in the trust chain moved, verdict stays PASS.** §5: the
  startup check also runs when the boot fails, and the boot error view offers
  the manual check. Found in a review of what is hard to change after the first
  release: each version decides for itself whether it can be updated out of a
  failed start, so the version that breaks has to have the path already.
  `bootstrap.ts` and `BootErrorView.svelte` join `Code paths`, since they now
  start an updater request. Read against §1: no command, capability, endpoint
  or pin changed, and both new call sites reach the shell through the same two
  functions in `updates.ts`, which did not change. Egress is unchanged in kind
  and count — once per process at startup, plus what the user asks for — and
  [PRIVACY.md](../PRIVACY.md) names the second place the check can be asked
  for. `bootstrap.test.ts` pins both boot outcomes; reverting the call fails
  the two failure-path tests and nothing else.
- **1.16** (2026-09-16) — **re-verified against `a2e6d43`, clearing all seven
  acknowledgements; verdict stays PASS.** The ledger had reached 7 of 8 with
  every entry written inside three days, which is the run-together shape the cap
  exists to stop, so the audit was read end to end rather than acknowledged an
  eighth time. Four things moved under `Code paths` since `0165149` and none of
  them touches the trust chain. (1) `frontend/src-tauri/src` gained
  `update_preference.rs` (§1, v1.14) and `webview_defaults.rs`, and `lib.rs`
  builds the window with `disable_drag_drop_handler()`; `generate_handler!` is
  unchanged but for the two preference commands §1 already names, and
  `check_for_update`, `download_pending_update`, `install_pending_update`,
  `PendingUpdate`, `DownloadedUpdate` and `beta_endpoint_override` are
  byte-identical to the anchor. (2) `tauri.conf.json` narrowed the CSP, renamed
  `externalBin` and added `bundle.homepage`; `connect-src`, `allowDowngrades`
  and `plugins.updater` are byte-identical (§3). (3) `capabilities` gained the
  event listen/unlisten pair (v1.15), lost the two `fs` watch permissions and
  renamed the shell scopes; nothing under `updater:` is granted, and no `emit`
  accompanies the `listen`. (4) `updates.ts` adopts the installer's recorded
  answer before reading the setting (v1.14); the download → stop-backend →
  install order §5 rests on is unchanged. One sentence of §5 is revised: it named
  the `beforeunload` hook, and the frontend now stops the sidecar on `pagehide`
  — the claim is the same either way, since `std::process::exit(0)` outlives no
  unload event of any name. §§1–4 and 6 stand as written.
- **1.15** (2026-09-15) — the capability set gains `core:event:allow-listen`
  and `core:event:allow-unlisten`, and §1 and §5 say what their absence did:
  `update://download-progress` never reached the dialog in a real build, so the
  bar stayed indeterminate, the coarse percentage announcements never fired and
  only the phase changes reached a screen reader. Found while investigating a tray menu that did nothing, for
  the same reason (`event.listen not allowed` in the startup log). Read against
  §1: the new permissions let the webview receive events the shell emits, never
  emit one, so no renderer gains a route to a command, an endpoint, a version
  pin or the downloaded bytes; the updater permissions are still absent. The
  event carries byte counts only, and §4 already covers them reaching the DOM.
  A new unit test pins both permissions, because the suites that use `listen`
  mock it. Trust chain untouched, verdict unchanged (**PASS**); the drift is
  recorded in [audit-freshness.json](audit-freshness.json).
- **1.14** (2026-09-14) — **no claim in the trust chain moved; verdict stays
  PASS.** Not a re-verification: `Audited commit` stays `0165149`, and the drift
  is acknowledged in [audit-freshness.json](audit-freshness.json). The installer
  gains a privacy page that asks whether the application may check for updates
  when it starts, again for SignPath Foundation's terms. Two changes under
  `Code paths`. (1) `frontend/src-tauri/src` gains `update_preference.rs` and
  registers `get_update_startup_check` / `set_update_startup_check`, which §1
  now names beside the three updater commands: one DWORD under HKCU, a boolean
  or nothing as input, and no route to the pending or downloaded slots, the
  channel map or the pubkey. (2) `updates.ts` adopts the recorded answer after
  the once-per-process guard and before the setting, so §5's gate gains an input
  but never a request: a recorded `false` returns before `check_for_update`
  exactly as the unticked setting did, a recorded `true` restores the default,
  and nothing recorded changes nothing. `AboutSettings.svelte`,
  `capabilities/`, `tauri.conf.json` and both workflows are byte-identical. The
  NSIS template is outside `Code paths`; its page runs before any file is copied
  and has no part in how an update is verified or installed.
- **1.13** (2026-09-13) — **no claim in the trust chain moved; verdict stays
  PASS.** Not a re-verification: `Audited commit` stays `0165149`, and the drift
  is acknowledged in [audit-freshness.json](audit-freshness.json). Two changes
  under `Code paths`, both made to prepare the project for free code signing
  from SignPath Foundation. (1) §5 gains a fourth gate on the startup check, the
  "Check for updates when the application starts" setting in Settings → About
  (`mail.updateStartupCheck`, on by default), so that an installation can make
  no unattended request to GitHub. Only `checkForUpdateAndPrompt` reads it; the
  manual check, the channel map, the pinned pubkey and both `expectedVersion`
  pins are untouched, and the setting can remove a request but never add or
  redirect one. (2) `tauri.conf.json` gains `bundle.publisher` and
  `bundle.copyright`, which feed the Windows version resources and the NSIS
  uninstall entry. The updater plugin reads neither, and `plugins.updater`,
  `allowDowngrades` and the CSP are byte-identical.
- **1.12** (2026-09-07) — **re-verification, no claim moved; verdict stays
  PASS.** Re-anchored from `3e71529` to `0165149`, clearing five standing
  acknowledgements against a cap of eight. Done before the cap forced it: at
  five, the next two acknowledgements would have tripped the warning and the
  eighth would have demanded exactly this work at whatever moment it happened
  to arrive. Nothing here was verified from the ledger notes — the whole drift
  under `Code paths` since the last anchor is seven files, and each claim was
  re-checked in the tree at `0165149`. §1: the handler still registers exactly
  `check_for_update`, `download_pending_update`, `install_pending_update`;
  `capabilities/` grants nothing under `updater:`; `beta_endpoint_override`
  still maps `stable` to `None`, `beta` to the compile-time constant and
  everything else to an error; a check still clears the pending slot **and** the
  downloaded package; both commands still take `expected_version` and compare it
  before anything runs, the install comparing the package's own version a second
  time and dropping it on mismatch; and the bytes still never cross into the
  renderer — `install(&package.bytes)` is Rust-side and the command returns
  `Result<(), String>`. §2: the release still builds with
  `--config src-tauri/tauri.release.conf.json`, "Validate Tauri updater signing
  secrets" still throws on an absent private key, `buildUpdaterPlugin()` still
  requires `TAURI_UPDATER_PUBKEY` and a non-empty endpoint list,
  `dangerousInsecureTransportProtocol` is still opt-in and unset, and the
  manifest generator still takes only a signed artifact, throws on an empty
  signature, requires the version as a whole token in the name and builds the
  URL with `encodeURIComponent`. §3: `allowDowngrades` is still `false` and
  `connect-src` is still loopback + `ipc:` with no `github.com`. §4: `{@html}`
  is still absent from `frontend/src`, count zero. §5: the once-per-process
  gate, the download → stop → install order, the stop flagged before its await
  and the failure dialog raised before the restart are all as v1.11 describes
  them. §6: U-1 re-checked mechanically rather than by eye — no `${{ }}` remains
  inside any `run:` block of either workflow, still true after the two steps
  that changed in this window (an `actions/setup-java` bump and a smoke-step
  rename). The one open item is unchanged and procedural: nothing in code stops
  a bare `npm run tauri:build` from being published, only RELEASE_CHECKLIST §3a.

- **1.11** (2026-08-28) — **four defects on the install and check paths, found
  by a review of the whole updater series; verdict stays PASS.** None of them
  is in the trust chain, which is why the verdict does not move: signature
  verification, the pinned pubkey, the endpoint map, `allowDowngrades`, the
  capability set and the `expectedVersion` pin on both commands are byte-for-byte
  what §1–§3 describe, and no line of this change goes near them. What moved is
  §5. (1) The startup check is now once per process — `bootstrap()` re-runs on
  every boot retry, so the failed-install restart re-raised the prompt over the
  failure dialog, and the extra requests exceeded what `PRIVACY.md` describes;
  the code was corrected rather than the document. (2) A check that finds an
  update no longer overwrites an in-flight install. (3) The stop is flagged
  before the await, so a `kill()` rejection still restores the backend. (4) The
  failure dialog is raised before the restart, not after it. Rust-side,
  `install_pending_update` now **takes** the downloaded package instead of
  borrowing it, so a failed install no longer leaves a JRE-sized installer
  resident in managed state for the rest of the session — a memory property, not
  a security one; the bytes still never cross into the renderer, which is the
  §1 claim.

  Two script fixes under the same `Code paths`, both in gates rather than in the
  shipped app: `nameCarriesVersion` rejected artifact names that put the
  extension straight after the version, which since v1.8 aborts a release rather
  than deranking a candidate; and `parseSignature` split on `\n` only, so a CRLF
  `.sig` would have failed the v1.9 signature gate as a tampered trusted comment
  instead of as a line-ending problem. Neither weakens a check — the first
  stopped a false negative, the second a misleading true one.

- **1.10** (2026-08-28) — **re-anchored to `3e71529` and the ledger emptied.**
  This document went 1.4 → 1.9 in one day while `Audited commit` stayed at
  `c6744a1`, so `docs/audit-freshness.json` had collected six acknowledgements
  (the gate had started warning at 6/8). Each of them was written next to the
  change it described, but the union of six is exactly what the cap exists to
  stop a seventh reviewer from having to hold in their head. No claim moved
  here; what moved is the anchor, so the next drift is measured from the code
  as it actually stands.

  Re-verified in the tree rather than recalled from the day's work: the
  capability set still grants nothing under `updater:`; `invoke_handler` still
  registers exactly the three commands §1 names; `expected_version` is still a
  parameter of both `download_pending_update` and `install_pending_update`;
  `check_for_update` still clears the downloaded package as well as the pending
  slot; the channel map still sends `stable` to `None` and `beta` to the
  compile-time constant; `allowDowngrades` is still `false`;
  `requireEnv('TAURI_UPDATER_PUBKEY')` still throws and an empty endpoint list
  still throws; `dangerousInsecureTransportProtocol` is still env-gated **and
  now asserted** (v1.9); and `{@html}` is still absent from the whole of
  `frontend/src`, which is what §4 rests on for both dialogs.

  Two things this revision deliberately does **not** claim, unchanged since
  v1.5: the signature gate has still never run on a real release, and no test
  shows the installer overwriting `runtime/**` without a file-in-use failure.
  Both need a real release build. Verdict unchanged (**PASS**).

- **1.9** (2026-08-28) — the batch of small items from the operational review,
  and one note closed. **§6's HTTPS-only note is no longer informational**: the
  release now fails if the generated config sets
  `dangerousInsecureTransportProtocol`, asserted in the step that already reads
  that file. It had been open since v1.0 (2026-07-09), and the guarantee held
  only because nothing set the env var behind the flag. `Code paths` loses
  `prepare-tauri-updater-config.mjs`, **deleted as residue**: nothing invoked it,
  and with no Authenticode certificate configured — the repository's actual
  state, recorded as AR-4 — it emitted a file byte-identical to what
  `prepare-tauri-windows-release-config.mjs` emits, verified by running both.
  Also in the batch and touching no claim here: `build.rs` now emits
  `rerun-if-env-changed` for `TAURI_UPDATER_BETA_ENDPOINT`, which `option_env!`
  reads at compile time and cargo does not track on its own, and the unused
  `showMockUpdateFailureForTests` seam is gone from the e2e surface. Verdict
  unchanged (**PASS**).
- **1.8** (2026-08-28) — the manifest generator's version match became a
  **condition** instead of a preference, and §2 says so. Carrying the released
  version in the artifact name was worth +10 in a score, which on a clean runner
  always won and anywhere else lost to a previous release left in `bundle/` —
  producing a `latest.json` that announced this version while pointing at that
  build. §2 also records why nothing else caught it: the signature gate added in
  v1.5 verifies the artifact the manifest **names**, and a stale artifact carries
  its own valid signature, so the two checks answer different questions. Proven
  by a new suite that runs the real script against a throwaway bundle directory
  (the script had none); removing the condition fails four of its eight tests.
  Trust chain untouched, verdict unchanged (**PASS**).
- **1.7** (2026-08-28) — the install now reports what it is doing, which adds the
  **first Rust → webview event** in this boundary and the **first
  remote-influenced number that reaches a style attribute**; both are recorded
  above rather than left to be noticed later. `update://download-progress`
  carries byte counts only, is outbound, throttled to whole percents, and is read
  by nothing in the install path — a renderer that never receives it gets the
  same signature-verified package (§1). The numbers it carries do reach the DOM,
  and §4 now states why that is safe: the shell only emits a total it has checked
  is `> 0`, the dialog divides, rounds and clamps to `0..=100`, and no value is
  interpolated as text into CSS. §5 records the phase labels and the progress bar
  themselves, including the decision to announce phases and coarse steps through
  the app-wide polite region instead of making the bar live. Trust chain
  untouched, verdict unchanged (**PASS**). The `Audited commit` stays `c6744a1`;
  the drift is recorded in [audit-freshness.json](audit-freshness.json).
- **1.6** (2026-08-28) — **U-1 fixed**, the finding v1.5 had raised one revision
  earlier. Both release workflows now take every outside value through a
  step-level `env:` and read it as a variable, so no `${{ }}` remains inside any
  `run:` block in either file — including the two boolean inputs, which could not
  carry a payload but were converted so the property is checkable by looking
  rather than by judging each site. Nothing else moved: same commands, same
  pinned pubkey, same manifest, same verdict (**PASS**). The `Audited commit`
  stays `c6744a1`; the drift these two files now carry is exactly what this entry
  describes, recorded in [audit-freshness.json](audit-freshness.json).
- **1.5** (2026-08-28) — re-verified against `c6744a1` and **corrected**, rather
  than acknowledged for a fourth time. The operational review recorded in
  `todo.md` found nothing in the trust chain but showed three places where this
  document had stopped describing the code: §1 enumerated **two** renderer
  commands where there are three (`download_pending_update`) and said the
  install command takes no arguments, when it has taken `expectedVersion` since
  v1.2; §2 called the pipeline "fail-closed" while it only checked that each
  half of the key pair was **present**, never that they matched; and the
  injection surface of the two release workflows had never been looked at,
  although both have been in `Code paths` since v1.2. §1 now describes all three
  commands, the double version pin and why the verified bytes stay Rust-side;
  §2 records the new key-pair gate together with what it did not cover before;
  §5 covers the download → stop-backend → install ordering; §6 records the
  injection as **U-1** (Low, open — it needs repo write access to reach). Every
  claim kept from v1.4 was re-read in the tree, not inferred from the diff:
  `requireEnv('TAURI_UPDATER_PUBKEY')` still throws on an empty key, the
  endpoint list still throws when empty, `dangerousInsecureTransportProtocol` is
  still env-gated and unset, `capabilities/default.json` still grants the
  WebView no `updater:` permission, `allowDowngrades` is still `false`, the
  channel map still sends `stable` to `None` and `beta` to the compile-time
  constant, and the manifest generator still takes only a signed artifact and
  throws on an empty `.sig`. `Code paths` gained
  `verify-updater-signature.mjs`, `lib/minisign.mjs` and
  `UpdateFailureDialog.svelte`. Verdict unchanged (**PASS**).

- **1.4** (2026-08-08) — re-verified against `5799e8b`, bringing B6 to the same standard as the other five audits re-checked the same day. The three drift commits are non-material (see 1.3), and the §2 pipeline claims were re-checked in code rather than inferred from them: `requireEnv('TAURI_UPDATER_PUBKEY')` still throws on an empty key, the endpoint list still throws when empty, `dangerousInsecureTransportProtocol` is still env-gated and unset so transport stays HTTPS-only, `capabilities/default.json` still grants the WebView no `updater:` permission, and the channel map still sends `stable` to `None` (config endpoints) and `beta` to the compile-time constant. Verdict unchanged (**PASS**).
- **1.3** (2026-08-08) — corrected the audited-commit anchor; no re-audit, no
  verdict change. `e2b8d8d` is not an object in this repository
  (`git cat-file -t` fails) — it was the pre-squash SHA of the branch behind
  #144, so the row pointed at a code state nobody could check out, which is
  the one failure the row exists to prevent. `npm run check:audits` surfaced
  it on its first run. The anchor is `3162e6a`, the squash commit that
  carries every change the v1.2 entry below describes _and_ that revision of
  this document: `beta-channel.yml` and `beta-channel-guard.mjs` added,
  `capabilities/default.json` stripped of updater permissions, the
  `check_for_update` / `install_pending_update` commands added to `lib.rs`,
  and `@tauri-apps/plugin-updater` dropped from `package.json`. The three
  commits touching `Code paths` since then were read and are non-material to
  the trust chain (see `docs/audit-freshness.json`).
- **1.2** (2026-07-11) — re-audited for release channels (stable/beta):
  updater plugin permissions dropped from the WebView capability set entirely;
  check/install moved to app-defined shell commands
  (`check_for_update(channel)` / `install_pending_update`) that accept only
  known channel names, never URLs; beta endpoint recorded as a compile-time
  constant with the same pinned-pubkey trust anchor; beta manifest refresh
  workflow + version-regression guard recorded; `@tauri-apps/plugin-updater`
  npm dependency removed (JS guest bindings no longer used). Verdict unchanged
  (**PASS**).
- **1.1** (2026-07-09) — added the audited-commit header row (`d55b753`,
  claims re-verified during the truing pass). No content change.
- **1.0** (2026-07-09) — initial audit.

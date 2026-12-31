# Working in this repository

Conventions an agent cannot infer from the code alone. Everything here has cost
someone a rework at least once. For the human-facing versions see
[CONTRIBUTING.md](CONTRIBUTING.md) (gates, commit format) and
[docs/AUDIT_GUIDE.md](docs/AUDIT_GUIDE.md) (security audits).

## Language

- **Talk to the maintainer in Czech.** Code, comments, commit messages, PR
  descriptions and log/exception strings are **English only** — enforced by
  `check:translations:strict`, which fails on Czech diacritics outside i18n
  bundles and whitelisted fixtures.
- User-visible strings live in `frontend/src/lib/i18n/messages/{cs,en}.json`
  (keys must match) and `backend/src/main/resources/messages_{cs,en}.properties`.
  Unused base-locale keys fail the gate too. No code names a language: search
  words live in the message files too, and adding a language is adding files
  ([docs/TRANSLATING.md](docs/TRANSLATING.md)). Keep it that way.
- **Docs are English too, with two product exceptions.** No gate covers them —
  `check:translations` scans `frontend/src`, the shell's Rust in
  `frontend/src-tauri/src` and the Java tree only, so this is discipline, not
  a check. Czech survives in exactly two places, and both are
  product, not documentation: `PRIVACY.md` (the Czech half of a bilingual
  policy whose English half is `PRIVACY.en.md`, both published on voxrox.org)
  and `frontend/END_USER_README.md` (what a Czech end user reads). Both stay
  Czech **with diacritics**. Quoted Czech UI strings inside an English doc also
  stay as they are — they are the product's own text, and translating a quote
  makes it stop matching what is on screen.
- GitHub issues are written in English, like PR descriptions.
- `CHANGELOG.md` is **written in English from 2026-09-09 on**. Entries dated
  before that are Czech and stay so — a changelog is a dated record of what was
  written at the time, and the file says this in its own header.

## Build and test

- Use **`mvn`**, not `./mvnw` — `mvnw.cmd` shells out to `powershell.exe` 5.1,
  which is absent on PowerShell-7-only machines. The wrapper is still **not
  dead code**: CodeQL's `autobuild` picks `./mvnw` over the system `mvn` by
  itself, so the pinned version in `backend/.mvn/wrapper/maven-wrapper.properties`
  is what builds a required check's database. Don't delete it, and don't wave
  through its dependabot bumps as no-ops.
- Always **`mvn clean verify`**. Without `clean`, SpotBugs analyses the
  `__BeanDefinitions` classes a previous `-Paot package` left in `target/` and
  fails on generated code.
- Playwright runs against a static `vite preview` on 4173. Use
  `npm run test:e2e` / `npm run test:a11y`, which manage that server — a
  stale reused one silently tests an old build.
- `git push` runs the full pre-push gate (3+ min). Run it in the background,
  never `--no-verify`, and **do not touch the working tree while it runs** —
  the gate reads it. `push | tail` reports exit 0 even when the push failed;
  check the exit code directly.
- A Dependabot pull request lands with a **record commit** on its own branch
  (merge `main`, regenerate inventories and notice, changelog bullet), and a
  red `vuln-scan.yml` is usually a registry that refused the runner, not a
  CVE. Both procedures are in [CONTRIBUTING.md](CONTRIBUTING.md) "Maintaining
  Dependencies"; read it before touching either.

## Documentation is part of the change

- **Every commit gets a bullet in `CHANGELOG.md` under Unreleased**, in the
  same commit — including internal cleanup. A user-visible change goes under
  its artifact and says why, not just what. Internal work (CI, tooling, tests,
  audits, docs) goes under `### Repo` in one to three sentences with the PR
  number; the detail belongs in the commit message.
- Open work is a GitHub issue, not a list in the repo (`todo.md` was retired
  on 2026-11-02). A decision that should outlive its issue or PR goes into
  `docs/DECISIONS.md` in the same PR, with its date, its reason and the
  condition that reopens it.
- Docs are typed: **living** (kept current), **snapshot** (dated record with a
  HISTORICAL SNAPSHOT banner, never updated) or **worksheet** (filled per
  release candidate). Check the type before "fixing" a stale-looking claim in a
  snapshot — it is stale on purpose.
- **Name no machine or account of the maintainer's.** The repository and its
  pull requests are public. A worksheet, a measurement or a PR says "the
  desktop" or "the laptop", never a computer's network name; tests, fixtures
  and examples use placeholders (`C:\Users\Jan`, `jan.novak@`,
  `example.com`), never the maintainer's Windows account or address. This
  one edit is allowed in a snapshot or a published sheet too
  (`docs/DECISIONS.md`, "The repository names no machine or account of the
  maintainer's").
- Changing `PRIVACY*.md` or `SECURITY.md` means resyncing
  [voxrox.org](https://voxrox.org) — a **separate repo** at
  `C:\dev\java\TheVoxRox.github.io`, both CS and EN, plus the version header.
- Don't state a number a machine could recompute unless a gate recomputes it.
  Test counts and file counts rot within a week — delete them rather than
  writing them down. What is checked, all inside `npm run check`:
  - `check:docs` — stack versions, plus computed claims (controller
    enumeration in the B3 audit, CI job count vs `ci.yml`). A claim pattern
    that stops matching **fails**; rewording forces you to re-check the number.
  - `check:audits` — audits vs the code under their `Code paths`, compared by
    git object id rather than by commit range. Acknowledging drift means
    recording the current object ids in `docs/audit-freshness.json`; the check
    prints them ready to paste when it fails. Object ids because the repo
    squash-merges: a commit SHA written during a PR stops existing when the PR
    lands, which used to cost a follow-up commit per acknowledgement.
    Acknowledgements are **dated records, and capped**: 8 of them, or 90 days
    from the oldest, and then only re-verifying the audit clears the gate
    (bump `Audited commit`, change-log entry, delete the ledger entry). Do not
    raise the cap to get a change through — the cap is the point, and the
    ledger grew seven run-together reviews in seventeen days without it.
    A change only to comments and layout is not drift and needs no
    acknowledgement, in the languages `frontend/scripts/lib/comment-only.mjs`
    reads exactly (Java, TS/JS, `.properties`). Do not widen it with a scanner:
    its one forbidden error is calling code a comment, so whatever it cannot
    read exactly must stay drift. Neither is a release version bump: a JSON
    file whose text changed only in its top-level `version` value
    (`frontend/scripts/lib/version-only.mjs`), which is what `bump:version`
    writes into the updater audit's `tauri.conf.json`.
  - `check:migrations` — a migration a release carries never changes again. A
    file under `backend/src/main/resources/db/migration` or
    `backend/src/main/java/db/migration` that a `v*` tag merged into `HEAD`
    carries must be in `HEAD` with the same blob; an edit, a deletion or a
    rename fails, and the fix is a new migration, `V<n+1>`. A migration no tag
    carries yet stays free to change. Flyway guards a released SQL file by
    itself, at startup with exit code 70, but it never compares a Java
    migration recorded without a checksum, so for `V2__Fold_keys_and_strip_text`
    this gate is the only guard (#997). Every `v*` tag counts, a draft's
    included, and with none reachable, as in a shallow clone, the gate fails
    rather than passes; a local tag a re-cut moved needs
    `git fetch --tags --force`. Later Java migrations carry a source-tied
    checksum and no application code (`JavaMigrationRulesTest`;
    docs/DECISIONS.md, "A released migration is frozen by its tag").
  - `check:refs` — every repo path and `npm run` script named in prose or in a
    comment exists.
  - `check:npm-callers` — the other direction of that pair: an entry in
    `frontend/package.json` `scripts` needs something that reaches it, and the
    report says which route does (automation, another script, documentation).
    knip cannot see this — it treats every npm entry as an entry point, so a
    script kept alive by a dead entry is unreportable (#425). **Documentation
    is a route, not an exception**: a good share of the entries are reachable
    only from prose, which holds because `check:refs` guards the other way. A
    changelog
    is not documentation here — it names a script because the script changed.
    An unreachable entry is reported with "document it" ahead of "delete it":
    of the six such entries the repo had, five were working tools and one was
    residue (#426). Deliberate exceptions live in `EXEMPT` in the script, with
    a reason, and expire loudly — the gate fails once one becomes reachable or
    leaves `package.json`. It also fails two entries that run the same
    command: each name of such a pair has its own callers, so reachability
    passes the copy for as long as anything names it (#572, #573).
  - `check:nul` — no NUL byte in a file `.gitattributes` has not declared
    binary. One turns a source file binary for git (no diff, no blame) while
    passing every formatter and test, because it is a legal string character.
    Deliberate NUL goes in as an escape (`"\0"`), never as the byte. Also runs
    on staged files in the pre-commit hook.
  - `check:eol` — an index blob's line endings must match what `.gitattributes`
    declares. git normalizes text blobs to LF on `git add`, so a CRLF blob
    comes from a commit made through the GitHub API, which does not apply
    `.gitattributes` — dependabot commits that way, weekly. The file then reads
    as modified in every clone and `checkout --`/`reset --hard` cannot clear
    it; `git add --renormalize` can. Detection is `git ls-files --eol`, not
    `git status`, which reports a mixed-ending blob as clean.
  - `check:java-imports` — no unused import in a tracked `.java` file. Nothing
    else reports one: Spotless has a `removeUnusedImports` step but it stays
    **off** here because it does not understand `import module` (see the note by
    the plugin in `backend/pom.xml`), and javac has no lint for it, so leftovers
    survive a green `mvn clean verify` indefinitely. A symbol named only in
    prose does not count as used — a `{@link}` or `@throws` does, since those
    need the import to resolve. Only an **unqualified** occurrence counts, in
    code and in javadoc alike: after a `.` or `::` the name is resolved through
    what stands left of it, so `a.b.Name`, `Outer.Name` and `Type::name` keep no
    import of `Name` or `name` alive (#939 kept one that way). Wildcard and
    `import module` lines are skipped, not guessed at. TypeScript is out of
    scope; eslint already covers it.
  - `check:java-callers` — a declaration in `backend/src/main` needs a caller.
    The Java half of what knip does for TypeScript, and it names three cases
    apart because they argue for different fixes: **dead** (nothing anywhere —
    delete), **test-only** (only tests — the test is what makes it look used)
    and **internal** (only its own file — narrow to `private`, do not delete).
    Framework entry points are skipped by annotation; a `@Entity` accessor a
    test calls is exempt from test-only, since production writes through a
    mapper and a test asserts through the getter. Deliberate exceptions carry
    `@callerless <reason>` on the declaration, reason required, in a `//`
    comment — javadoc and block comments each cost an Error Prone warning
    (`InvalidBlockTag`, `AlmostJavadoc`) on every build. A waiver that waives
    nothing fails the gate too.
  - `check:repackage-excludes` — the fat-jar exclude list in `backend/pom.xml`
    is written twice, on `repackage` (what the jar contains) and on
    `process-aot` (what AOT generates `__BeanDefinitions` for), because Maven
    has nowhere to share it. They must match: if `process-aot` sees an artifact
    `repackage` drops, AOT writes bean definitions for classes the jar does not
    carry, `mvn clean verify` stays green on the full compile classpath, and
    the sidecar dies at startup under `spring.aot.enabled=true` — the shape of
    #393. The `openapi` profile resets both filters and must reset **both**;
    resetting one is the same failure by another route.
  - `check:tauri-versions` — the Tauri set moves as one. `@tauri-apps/api`
    and `@tauri-apps/cli` share major.minor with the `tauri` crate, and each
    `@tauri-apps/plugin-*` with its `tauri-plugin-*` crate, read from the two
    lockfiles: `tauri build` and `tauri dev` refuse a split pair, no CI job
    runs either, and Dependabot proposes the halves in different pull requests
    (#1079, #1080). The NSIS template also names, as `(tauri-cli X.Y.Z)`, the
    bundler template it was ported from, and that has to be the installed CLI
    to the patch: the CLI writes its includes beside the template at build
    time. A CLI bump therefore owes the bundler's template diff between the two
    tags, ported or found empty; the failure prints the comparison link.
  - `check:notice` — the bundled `NOTICE.txt` names the same components as
    the three license inventories, by name and version per ecosystem. The
    notice is rendered from SBOMs, the built jar, `cargo tree` and
    `node_modules`, none committed, so the gate cannot render it; it compares
    the committed files. On a failure render the notice again; if a fresh
    render still differs, the notice generator and the inventory's disagree
    about what ships, and the fix is in one of them, never in either file by
    hand. Licences are not compared: each tool spells them its own way. Five
    dependency PRs in a row regenerated an inventory and not the notice before
    the gate existed (#890). It cannot see an inventory nobody regenerated.
  - `check:test-claims` — a test may not repeat its neighbour, and may not be
    switched off in silence. Two tests in **one file** with identical bodies
    assert the same thing under two names (#307: a refactor removed the
    parameter that made them differ). Duplicates across files are fine — the
    Google and Microsoft suites share sixteen bodies on purpose. An
    unconditional `@Disabled` / `it.skip` needs a reason: the annotation
    argument in Java, a `test-skip:` comment above the call in TypeScript.
    `skipIf` states its own condition and passes.
  - `check:e2e-focus` — an e2e test that takes focus itself may not then send a
    key without saying where it landed. The app moves focus in that gap on
    purpose (opening a message parks the reading cursor in the body frame a
    frame later), so the key goes elsewhere and the test fails further down,
    intermittently, on somebody else's PR. Two ways out, both already used
    here: `waitForFocus(target)` between the two when the test is _about_
    focus, or `target.press('Key')` instead of the pair when the key send is
    incidental — Playwright focuses as part of the press, so the gap closes.
    Only a `.focus()` the test performs itself arms it; focus arriving from a
    click or from the app is a question the gate cannot judge and does not try
    to. Exceptions take `// focus-settled: <reason>`. Three occurrences before
    it existed (#284, #293, #412), the last costing four PRs in a day.
  - `check:a11y-ignores` — a `svelte-ignore` of an `a11y_` warning says why,
    in prose after the codes:
    `<!-- svelte-ignore a11y_click_events_have_key_events (the row takes the keys) -->`.
    Svelte reads everything after the last code without a comma as prose, so
    the reason costs nothing. It matters because `svelte-check` runs with
    `--fail-on-warnings`: the compiler's accessibility warnings stop the push,
    and the ignore is the one way past them. Nine ignores carried no reason
    when the gate came in.
  - `check:rename-residue` (CI only) — a symbol the change stopped declaring
    may not still be named in source. It reads the **diff**, not the tree, and
    reports a name only once it is gone from code everywhere (code = the file
    with comments and string literals stripped), so what is left is a comment,
    a `@DisplayName` or a test name — the places a rename rots unseen. A name
    that still exists elsewhere in the codebase is unjudgeable by name alone
    and stays quiet. Deliberate mentions take a `Rename-residue:` trailer.
  - `check:docs-impact` (CI only) — egress/storage-relevant changes must touch
    `PRIVACY*.md` or carry a `Docs-impact:` commit trailer.

  Each of these has a suite in `frontend/scripts/*.test.mjs` that runs the real
  script against a throwaway git repo (`scripts/test-support/gate-repo.mjs`).
  Changing a gate means changing its suite in the same commit.

## Security audits

- A claim lives in exactly **two** places: the audit doc in `docs/` and the
  STRIDE rows in `SECURITY_THREAT_MODEL.md`. `SECURITY_RELEASE_CHECK.md` is an
  index of verdicts and must not restate claims.
- Updating an audit means: (a) the audit itself + version bump + change-log
  entry, (b) a one-line entry in the threat model change log, (c) the verdict
  index row in `backend/SECURITY_RELEASE_CHECK.md`.
- Enumerations must ship with the command that regenerates them. `npm run
check:audits` fails when code under an audit's `Code paths` changed after its
  `Audited commit`.

## Accessibility

- The conformance target is **WCAG 2.2 Level AA** for everything a user sees
  or hears; `frontend/src/routes/a11y-target.ts` holds it for the axe scans. A
  green `npm run test:a11y` is not conformance: a review of the whole frontend
  found four failures the suite had passed (#929). Before committing a UI
  change, ask what no scan answers: does a new value change the context
  (3.2.2; the per-screen sweep covers native selects, radio buttons and
  checkboxes), is all text in the page's language or marked with its own
  (3.1.2; `languageLosses` catches the raw English of an error on every
  screen, its error states included through the `dataFailure` mock flag, but
  not English in general; `czechLosses` catches Czech on the same screens in
  English, told by its diacritics, so a Czech word without one passes), is
  anything told apart by colour alone (1.4.1), does anything move
  on its own for more than five seconds (2.2.2; `check:design` covers
  Tailwind's looping animations).
- The Svelte compiler's accessibility warnings (a click with no key handler,
  an image with no `alt`, a role missing its properties) fail `npm run check`,
  which runs `svelte-check --fail-on-warnings`, and so fail the push. Fix the
  markup; silence one only with its reason (`check:a11y-ignores`).
- The axe scans run axe's best-practice rules beside the WCAG ones, all but
  `region`: the ARIA rules (a role allowed on its element, a named dialog, no
  `role="presentation"` on anything focusable) and the structure rules (one
  `main`, landmarks of one kind told apart by name, an `<h1>` per page). A rule
  that does not fit goes into `BEST_PRACTICE_LEFT_OUT` with its reason, never
  around the scan.
- Every screen is walked for the keyboard contract of its ARIA patterns
  (`apgLosses` in `frontend/src/routes/e2e-helpers.ts`): a grid, treegrid,
  toolbar, tablist, radiogroup or menubar is one Tab stop that the arrow keys
  never leave, and a menu button opens on Enter with focus on an item and
  gives focus back on Escape. A widget in a state the walk does not reach (it
  sees each screen as it loads) gets its own `apgLosses` call in that state.
- Build a widget from the components that exist before writing one: the `ui/`
  wrappers and the bits-ui primitive behind them (DropdownMenu, Dialog,
  Toolbar, Select …), then the grid helpers in
  `frontend/src/lib/components/grid/`. A toolbar is a
  bits-ui `Toolbar.Root` with every control a `Toolbar.Button`, a menu trigger
  through its `child` snippet; a control left outside is a Tab stop of its own.
  The maintainer prefers it, and a hand-written widget is where the keyboard
  contract goes wrong.
- The maintainer uses a screen reader. Data-rich rows are **ARIA grids with
  roving tabindex**, never one button carrying a monolithic `aria-label`.
- Keyboard shortcuts follow Microsoft Outlook. Ctrl+R/F/U collide with the
  webview, so `preventDefault` and respect `defaultPrevented`.
- Sidebars are `region` landmarks named "Podokno …". Never put the role in the
  accessible name.
- Changing a component's behaviour or affordance means finding and updating the
  dependent tests **in the same commit**, then running that suite.

## Claims about tests

Never write "this test would have failed before the fix" without reverting the
fix and watching it fail. Several such claims turned out to be false.

## Desktop, not web

The app runs in a Tauri shell. Middle-click, copy-link-address and other
browser affordances do not exist for internal navigation. Backend data lives in
`%LOCALAPPDATA%\VoxRox\Mail` (dev: `Mail.dev`); `~/.voxrox/mail` is only the
bare-`mvn` fallback.

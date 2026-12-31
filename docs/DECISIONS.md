# Decisions

Standing decisions that shape the code, the release process or the product,
and the reason behind each. This is a **living** document: when a decision
changes, edit its entry in place, keep the original date and add the date of
the change. A decision taken in an issue or a PR is recorded here in the same
PR.

Most entries end with **Revisit when** — the condition that reopens the
question. Until it is met, the question is settled and does not need to be
argued again.

The entries moved here from the retired root `todo.md` on 2026-11-02; its last
state is in git history.

## Standing conventions

- The frontend and the backend are separate artifacts with their own
  versions.
- The frontend version lives in `frontend/package.json`,
  `frontend/src-tauri/tauri.conf.json` and `frontend/src/lib/version.ts`;
  `npm run check:versions` keeps them equal.
- The backend version lives in `backend/pom.xml`; at runtime
  `ApplicationVersion` reads it from Maven's `build-info.properties`.
- Frontend/backend compatibility is not equality of release versions but the
  handshake over `apiVersion` and `minClientVersion`.
- The Tauri desktop bundle carries the frontend and the backend sidecar; after
  a backend change the sidecar is repackaged and copied into the frontend
  (`npm run sidecar:rebuild:windows`).
- Commit messages are Conventional Commits in English; the types and scopes
  are listed in [CONTRIBUTING.md](../CONTRIBUTING.md) "Commit Conventions".
- The changelog is the root `CHANGELOG.md`, for every module.
  `backend/CHANGELOG.md` is a snapshot of the backend's notes up to
  2026-09-17 and is not written to.

## Product and data

### Microsoft accounts sign in through OAuth only

IMAP with a password is not an alternative: Microsoft turned off basic
authentication for personal accounts (outlook.com, hotmail, live, msn) on
2024-09-16. The code matches — the presets in
[providerPresets.ts](../frontend/src/lib/accounts/providerPresets.ts) use
`flow: 'oauth'` and the seed sets `supports_oauth2`.

**Extended 2026-11-16** to work and school accounts, and to the wizard. The
entry above said the code matched while the wizard still offered "Použít IMAP
a heslo aplikace" next to the Microsoft sign-in, and the preset described the
password as a Microsoft app password with a guide to making one. App passwords
are basic authentication too, so they went with it. Work and school accounts
offer no way back either: Exchange Online disabled basic authentication for
IMAP and POP in every tenant from 2022-10-01, and since 2022-12-31 neither an
admin nor Microsoft support can enable it again
([Microsoft Learn](https://learn.microsoft.com/en-us/exchange/clients-and-mobile-in-exchange-online/deprecation-of-basic-authentication-exchange-online)).
The one survivor, SMTP AUTH, turns off by default at the end of December 2026
([Exchange Team blog](https://techcommunity.microsoft.com/blog/exchange/updated-exchange-online-smtp-auth-basic-authentication-deprecation-timeline/4489835))
and could not carry an account anyway, which needs IMAP. The Microsoft preset
therefore says `imapPassword: 'none'`, the wizard shows the IMAP button only
for a preset with a password, and no app-password guide is linked for
Microsoft. An organisation's own Exchange Server is not affected: it answers
under the organisation's host name, which "Vlastní nastavení" takes.

The add-account form follows the same flag: Microsoft picked from its provider
list shows the sign-in in place of the username, the password and the Create
and Test connection buttons. The backend refuses a password for Microsoft as
well, when an account is created on it, tested against it or moved onto it,
with a message that says so rather than a login refused as a wrong password.
Its flag is `passwordSignIn` in
[MailProviderCatalog.java](../backend/src/main/java/org/voxrox/mailbackend/feature/account/service/MailProviderCatalog.java);
the two say the same thing and change together.

**Revisit when** Microsoft offers IMAP sign-in with a password again for
personal or Microsoft 365 accounts, or a user shows a Microsoft-hosted mailbox
that takes one today.

### One address book for the whole application, not one per account

**Decided 2026-08-12**, before the first release, because later it would have
been a V2 migration merging duplicates. `contacts` and `contact_labels` have no
`account_id`, and the endpoints are `/api/v1/contacts` and
`/api/v1/contact-labels`. The account stays only in `/contacts/autocomplete`,
where the per-account correspondence history (`correspondent`) is mixed into
the address book.

### Address book names are searched and sorted folded, not in Czech order

**Decided 2026-11-20.** The names of the address book, its labels and the
correspondence history of the compose suggestions are searched and ordered by
a stored folded key: lower case, without diacritics
([TextFold.java](../backend/src/main/java/org/voxrox/mailbackend/util/TextFold.java)).
`V2__Fold_keys_and_strip_text` added the columns and filled them in; the entity
setters and the harvest keep them current. "cer" finds "Čermák", "novak" finds
"Novák", and "Čermák" sorts among the C names instead of after Z.

Why folded rather than in Czech order: Czech order (Č after every C, Ch after
H) belongs to the language the list is read in. For an English reader
"Chapman" comes before "Hughes", the application switches between Czech and
English while it runs, and a stored key cannot follow it. Applying a collation
per query instead needs a function registered on every SQLite connection in
the pool, which the data source has no hook for, and any connection that
missed it would fail the query. The folded order is what the mail search
already does (FTS5 `unicode61` ignores diacritics), and it keeps every Czech
name findable and beside its letter, which the code point order did not.

Why stored rather than computed per query: SQLite has no function that
removes diacritics, and a Java one registered per connection has the same pool
problem. No index is built on the key: the list is ordered `NULLS LAST`, and
SQLite does not serve that from an ascending index (`EXPLAIN QUERY PLAN`,
2026-11-20), the old `ix_contacts_surname_name` included.

**Revisit when:** a user asks for Czech dictionary order, or the order has to
follow the language of the interface. Either needs a key per language, or a
collation registered on every connection, and a migration that computes it.

### Single-line text is stored without surrounding whitespace, the rest as written

**Decided 2026-11-20** (#980, #981, #982). Text the user types into a
single-line field is stored in its canonical form: without the whitespace
around it, a blank optional value as `null`, and a blank required value
refused. That covers a contact's name and surname, the account name, display
name and username, the server hosts, a label name and the message subject. An
identifier adds its own rule to the strip, as a contact address is also stored
in lower case. A vCard import counts as typing: its names land in the same
fields.

Everything else is stored exactly as it arrives:

- **Secrets**, a password or a token. A space in a password is part of it.
- **Multi-line text**: the message body, a contact's note, the signature.
  Its layout is content: the `text/plain` part goes out as written, and
  stripping a block removes the indentation of its first line alone, which
  puts it out of line with the rest. At most the blank lines at its two ends
  go, and a value of whitespace alone is `null`.
- **What another system sent**: messages, headers and attachment names synced
  over IMAP. The database mirrors the server there. A search or a comparison
  runs over a key derived into a column of its own, as the folded names above
  do, never over a rewritten original.

This is normalization, not sanitizing. Escaping for HTML, SQL or a header
happens where the value is written out, for that context, and the stored value
stays the one the user meant.

How it is applied:

- **One definition of whitespace** in both languages: what JavaScript's
  `String.prototype.trim()` removes, which is every `Zs` space (the no-break
  ones included), tab, vertical tab, form feed, U+FEFF and the line
  terminators. Java's `String.strip()` is not that set: it keeps U+00A0,
  U+2007, U+202F and U+FEFF.
- **The backend is the authority** and normalizes at its boundary, in the
  request record's compact constructor, so Bean Validation and every service
  that compares the value with a stored one see the normalized value. The
  entity setters
  ([StoredText.java](../backend/src/main/java/org/voxrox/mailbackend/util/StoredText.java))
  keep the rule as an idempotent guard for writes that come through no
  request, such as a provider sign-in or a contact merge.
- **The frontend strips the same way** before it validates and sends, and
  shows the stripped value in the field, so the user sees what is stored. That
  is for the user; correctness does not rest on it.
- **Changing the rule** after a release is a migration over the stored rows,
  since a row is rewritten only when it is saved again.
- **One set of vectors** holds both implementations to it:
  `backend/src/test/resources/text/stored-text-vectors.json`, run by
  `StoredTextTest` and by
  [storedText.test.ts](../frontend/src/lib/storedText.test.ts) against the
  frontend's [storedText.ts](../frontend/src/lib/storedText.ts).

**Revisit when:** a single-line field turns out to carry meaning in its
surrounding whitespace, or a multi-line one has to be compared or searched,
which then takes a derived key rather than a rewritten value.

### A reply goes to the message's Reply-To

**Decided 2026-12-26** (#1224). When a message has a `Reply-To` with a valid
address other than the user's own, a reply goes to every address it names and
not to the sender. Without one the reply goes to the sender, as before, or to
every author when the message names several in `From`.

- Reply-all puts the `Reply-To` in the sender's place and adds the other
  recipients. The sender is not added: on a mailing list the list reaches them,
  and Gmail does the same. A sender copied in `To` or `Cc` stays there.
- It holds for a message the user's own address sent. Web forms often send in
  the name of the mailbox they write to and put the customer in `Reply-To`; a
  reply would otherwise go back to the user.
- Without a `Reply-To`, a reply to a message the user sent goes on to the
  addresses in its `To`, as in Gmail and Thunderbird, and to the user only when
  it names nobody else (added 2026-12-29, #1266). It used to go to the user. No
  "Odpověď na:" line says so: the header shows those recipients already, and
  the line would stand on everything the user sent.
- The sync stores the addresses only when they differ from the sender, in
  `message_reply_to` (V8), without the names. A table rather than a column, for
  the reason `message_protection` is one.
- Mail stored before V8 has none and is answered to its sender. Reading the
  header again would mean a server command for each stored message or each
  reply, for mail that is rarely answered; the recipient stands in the form.
- The sender chooses the address, so a message that names a trusted sender can
  draw a reply elsewhere. The form shows the address in "Komu", but focus
  starts in the text, past it. So the header of the message names the address
  too, in a line "Odpověď na:" right after the sender, and only when a reply
  does not go to the sender: on every message it would soon go unread. It is a
  plain line and not a warning, since most such messages are honest (added the
  same day by the maintainer's word, #1225).

**Revisit when** somebody asks for older mail to be answered at its
`Reply-To`.

### An email address is judged by one rule, in the form and in the backend

**Decided 2026-11-21** (#988). An email address the user types — a contact's
address, the account address, a recipient — is an address when it is a bare
`local@domain`: the local part dot-separated runs of letters of any script,
combining marks, decimal digits and the RFC 5322 symbols, at most 64
characters; the domain at least two dot-separated labels of letters and
decimal digits, a hyphen allowed inside a label, each at most 63 characters.
The backend holds it in
[EmailAddresses.java](../backend/src/main/java/org/voxrox/mailbackend/util/EmailAddresses.java),
the frontend in `isValidEmailAddress`
([addresses.ts](../frontend/src/lib/compose/addresses.ts)).

**Amended 2026-11-25** (#1033): the whole address is at most 254 characters,
the most RFC 5321's 256-octet path leaves, checked before the match and
counted in UTF-16 units, so an address that fits the octets always fits. The
domain's repeated group recursed once per label in Java's regex engine, so an
address of a few thousand labels overflowed the stack: a request carrying one
answered 500, and a received message whose sender had one stopped its
folder's sync on every pass, since the correspondent harvest reads headers by
this rule (API surface audit, A8). The frontend counts the same way so the two
answers stay one.

Why one rule: four checks answered the question, each differently — the
compose form's regex, Hibernate's `@Email` on the request records, Jakarta
Mail's strict parse on a send and its per-token `validate()` on a draft and
the correspondent harvest. A typo such as `jan.@seznam.cz` or
`jan..novak@seznam.cz` passed the form, failed the send in the background
after the SMTP connection was open, as an unexpected error recorded on the
account, and was left out of the draft the server kept. `jan@moje_firma.cz`
could be saved as a contact, as `@Email` took it, and never be sent to.

Why this rule: everything it accepts, the send path accepts too — the domain
characters are exactly the ones Jakarta Mail takes, and the vector test sends
every valid vector through it. It refuses what the form never took (a quoted
local part, a comment, an IP literal, a domain without a dot) and the dot and
hyphen mistakes that are almost always typing. Letters of any script stay, as
all four checks took them; whether a server delivers to such an address is a
separate question, since the client does not set `mail.mime.allowutf8`.

How it is applied:

- **The frontend judges before it saves or sends**; the backend is the
  authority. `@EmailAddress` checks the request records where `@Email` did,
  and `@EmailAddressList` a send's To, Cc and Bcc, so a recipient that is not
  an address is a 400 before the send starts.
- **The rest of the backend reads addresses by the same rule**: a send builds
  its recipients through `HeaderAddresses.parseAllValid`, a draft keeps the
  tokens `parseValidTokens` accepts, and the correspondent harvest and the
  reply-all prefill read headers through it as well, so a suggestion or a
  prefilled recipient is one the form takes.
- **What another system sent is not judged**: a synced header is stored as
  it came, and the sender on the remote image allowlist keeps `@Email`, as
  its value comes from a received message, not from typing. The check that a
  draft's server copy names no recipient the user did not
  (`SmtpMessageService.recipientsDiffer`) reads the server's side unfiltered,
  an address the rule refuses included.
- **Nothing stored is rewritten.** A contact or account saved earlier with an
  address the rule refuses keeps it, and the form marks it the next time it
  is edited. Harvested correspondents are a cache the backfill rebuilds.
- **One set of vectors** holds both implementations to it:
  `backend/src/test/resources/text/email-address-vectors.json`, run by
  `EmailAddressesTest` and by
  [addresses.test.ts](../frontend/src/lib/compose/addresses.test.ts).

**Revisit when:** a user needs an address the rule refuses (a quoted local
part, an IP literal, a dotless intranet domain), or the client starts sending
SMTPUTF8 and the non-ASCII half of the rule needs the server's answer.

### `accounts.signature` stays one plain `TEXT` column

**Decided 2026-08-12**, before the first release, because after it a change
means a migration over user data. The original worry — that HTML compose would
need a `signature_html` column or a `signature_format` discriminator — fell
with the shape of the send path: the editor is a plain `textarea` and stays one
(for the screen reader), Markdown is interpreted only on the way out, and the
HTML alternative is derived from it.

A signature is not a separate entity either: the frontend inserts it straight
into the body as `\n\n-- \n{text}`
([signature.ts](../frontend/src/lib/compose/signature.ts)), so it travels the
same path as the rest of the message and its format is already defined: plain
text that may contain Markdown. A second column would introduce state nobody
fills, and a discriminator would tell apart values that behave the same on the
wire. Reinterpreting existing signatures is not a risk either, because a
signature is interpreted again on every send, not once on save.
`MarkdownBodyRendererTest` holds the invariant: a signature block alone does
not turn on the HTML alternative.

### The mail database is not encrypted at rest

**Decided for V0.1.0.** Column encryption collides with FTS5 and with
`ORDER BY` on subject, sender and received time; full-database SQLCipher is
deferred so the audited SQLite core stays stable. The residual risk is offline
access to a powered-off disk (a lost or stolen device, a copied data folder);
credentials stay sealed with DPAPI. The mitigation is BitLocker plus the
profile's ACLs, documented in [PRIVACY.md](../PRIVACY.md),
[END_USER_README.md](../frontend/END_USER_README.md) and as AR-1 in
[SECURITY_THREAT_MODEL.md](../SECURITY_THREAT_MODEL.md). The upgrade path is
SQLCipher through the drop-in `Willena/sqlite-jdbc-crypt` (Apache 2.0), with
the database key sealed by the existing `SecretStore`/DPAPI.

**Revisit when:** the appetite for protecting data at rest changes.

### A database without a migration history is refused

**Decided 2026-11-14** (#908). `spring.flyway.baseline-on-migrate` is off, and
`DatabaseConfig` refuses, before the pre-migration snapshot, a `mail.db` that
holds tables but no Flyway history table: exit code 65 with
`db_without_migration_history` in the audit log, the same way out as a damaged
database ([OPERATIONS.md](../backend/OPERATIONS.md), "Damaged database").

Why: baselining was a leftover from when Hibernate created the schema. Every
database the application creates has the history table from its first start,
so the setting could only ever apply to a file the application did not make,
and there it marked the file "V1 applied" and started over a schema it knew
nothing about, with the errors arriving at run time. Refusing first also keeps
such a file out of the three kept backups, where it would have pushed out a
real one.

**Revisit when:** importing a database made by another tool becomes a feature.
That needs its own path with a schema check, not baselining.

### A transaction that may write takes the write lock first

Decided on 2026-12-27. SQLite lets one connection write at a time, and a writer
that finds the lock taken waits up to `busy_timeout`, five seconds. That does
not hold for a transaction that has read before it writes. Its write is refused
at once when another connection holds the lock at that moment (`SQLITE_BUSY`),
and when one has committed since that read (`SQLITE_BUSY_SNAPSHOT`), because it
would build on a state that is gone. Most
services read first, so any of them could fail beside a sync. A full build
showed it once, where one account's sync finished a move while another stored
its first messages. The failing account reported a sync error and got its mail
one pass later.

`WriteLockFirstTransactionManager` therefore takes the lock as every
transaction begins, unless the transaction is marked `readOnly = true`.
Considered and not taken:

- **Retrying.** It has to be added at each place, every retried step has to be
  safe to run twice, and under a steady stream of short writes it can lose each
  time. `dbWriteRetryTemplate` stays for the user's actions, for the wait that
  runs out.
- **The driver's `transaction_mode=IMMEDIATE`.** It applies to read-only
  transactions too, so reading a list would wait for a sync, and it takes the
  lock again right after every commit. When the wait runs out, the connection
  is left believing it is in a transaction, and its next one cannot commit
  (measured, sqlite-jdbc 3.55.0.0).
- **The driver's `jdbc.explicit_readonly`.** It leaves a connection refusing
  writes after a read-only transaction, which would fail the `VACUUM` that runs
  outside a transaction (measured, the same version).

The price: a transaction holds the lock while it reads, some milliseconds
longer, and one that only reads but does not say so waits for the writers, and
fails when they take longer than `busy_timeout`. The provider catalog compared
at every start was one of those, and would have ended a start-up beside another
program holding the database; it is compared read-only first.
The rule that follows for the code is in `backend/docs/CONCURRENCY.md`, rule 3.

**Revisit when:** the database is no longer SQLite, or the driver can take the
lock for writing transactions alone.

### A released migration is frozen by its tag

**Decided 2026-11-23** (#997). A file under
`backend/src/main/resources/db/migration` or
`backend/src/main/java/db/migration` that a `v*` tag merged into `HEAD`
carries never changes again: no edit, no deletion, no rename. A correction is a
new migration, `V<n+1>`. `npm run check:migrations` compares the file's blob in
`HEAD` with every such tag. Every `v*` tag counts, a draft's included, so the
gate needs no GitHub API and gives the same answer offline; a re-cut deletes
its tag before tagging again. A migration no tag carries yet stays free to
change, as `V2__Fold_keys_and_strip_text` did through #980 to #986.

Why: an installation records each migration it has run and never runs it
again, so an edited released migration leaves two schemas under one version.
For a SQL migration Flyway notices: it recorded a checksum of the file and
refuses to start with exit code 70 ([OPERATIONS.md](../backend/OPERATIONS.md),
"Update troubleshooting"). For a Java migration it does not. A class that does
not override `getChecksum()` is recorded without a checksum, and Flyway
compares two checksums only when neither is null
(`MigrationInfo.isChecksumMatching()`, pinned in
`FlywayAlteredMigrationDetectionTest`). `V2__Fold_keys_and_strip_text` shipped
that way in `v0.2.1-beta.2`. Flyway rewrites a recorded checksum only in
`repair`, which OPERATIONS.md rules out, so those installations hold null for
V2 for good, and a checksum added to V2 now would guard only installations
made after it. A release tag is also a baseline nobody re-pins: a pinned
constant in a test can be updated to make the test pass, and the tag of a
published release cannot be moved. `FlywayBaselineChecksumTest` stays beside
the gate, as it pins Flyway's own checksum of V1, which a comparison of files
cannot see.

Three rules go with it:

- **V3 and later are SQL where SQL can do the job.** A Java migration only
  where it cannot, as V2's folding could not: SQLite folds ASCII only.
- **A Java migration after V2 is self-contained and checksummed.** It names
  nothing in `org.voxrox` and carries its own copy of any logic it needs, so a
  later change to the application cannot change what it does. It declares
  `private static final int CHECKSUM = <n>;` on a line of its own, the CRC32 of
  its source without that line, and returns it from `getChecksum()`. An edit
  then fails the build, or ships a new checksum that Flyway refuses at startup
  like an edited SQL file. Before the first release the value is updated with
  each edit, and a dev database that ran the earlier one is reset.
  `JavaMigrationRulesTest` checks both halves. V2 is the one exception, for the
  reason above, and because it calls `TextFold` and `StoredText` on purpose (its
  javadoc says why).
- **A change to what `TextFold` or `StoredText` returns ships with a migration
  that recomputes the stored values on every installation.** The fold keys and
  the stripped text are derived data: without it, the rows stored before the
  change stop matching the queries made after it. The same migration evens out
  V2, which runs those classes. An installation that updates from a release
  before `v0.2.1-beta.2` after the change gets the new form from V2, while the
  others keep the old one. On a fresh installation V2 rewrites no rows, since
  V1 seeds none. The methods V2 calls keep their signatures, as V2 cannot be
  edited to follow them. The class javadoc of both says so.

**Revisit when:** Flyway computes a checksum of a Java migration's content by
itself, which makes the source checksum redundant; or a refactor needs to touch
a released Java migration, for example to keep V2 compiling against a changed
`TextFold`, which needs a mechanism for an acknowledged exception rather than a
weaker gate.

### A flag the user changes is kept until the server takes it

**Decided 2026-11-30** (#1063). A change to a message's read, flagged or
answered state is written to its row, and in the same transaction marked as
not yet stored by the server (`pending_flag_writes`, migration V3: one row per
message with a flag waiting, deleted with the message). The server write that
follows stores the row's value at the time it runs, not the value of the
click, and clears the mark only while the row still holds what it stored. A
write that fails leaves the mark. The folder's next sync writes every marked
flag before it reads the server's, and its reconciliation does not overwrite a
marked flag. A scheduled pass cycles only the role folders, so it also writes
the marks of the account's other folders that the server still lists; a change
in an archive does not wait for that folder to be opened. A write settles its
marks before it releases the account's lane, so a sync waiting for the lane
never reconciles against a mark the server has just settled.

A mark ends without the server storing the value in three cases only. The
server refuses the STORE for good, or opens the folder read-only. A BAD is a
refusal for good, and so is a NO, unless it carries one of the RFC 5530 codes
that say the refusal passes (`UNAVAILABLE`, `SERVERBUG`, `INUSE`), which keep
the mark. The message is no longer in the folder on the server. Or the folder's
UIDVALIDITY moved, so the UID names another message. In each the server's
answer is final. After a refusal or a read-only folder the row still holds the
user's value and the message did not change on the server, so CHANGEDSINCE and
QRESYNC would never report it: the folder's MODSEQ baseline is dropped, and its
next cycle compares every flag and brings the server's. Every other failure
keeps the mark, however often it repeats.

Why: before, a write that failed was logged and dropped, and what followed
depended on the server. A server without CONDSTORE (Exchange Online, seznam.cz)
reports every flag on every cycle, so the next sync put the old value back and
the user's click was gone. A server with CONDSTORE (Gmail) or QRESYNC reports
only what changed since the folder's MODSEQ, so the message was never reported
again. It stayed read here and unread on the server, in every other client and
in this client's own unread badge, which counts from the server. The mark says
only which flags wait, not their values, because the message row already holds
the value the user wants. A later click replaces it without any ordering to
keep, and a message that is deleted takes its mark with it. A mark kept in
memory would have been lost with the app. On the CONDSTORE path nothing else
would ever correct that, so the mark is durable. Retrying in place, a backoff
inside the write, was the smaller change, but it covers only an outage shorter
than its budget. The mark is a table of its own rather than three columns on
`messages`: `ALTER TABLE ADD COLUMN` puts a column behind the cached body,
where every read walks the body's overflow pages (`MessagesColumnOrderTest`),
and moving it in front means rebuilding the largest table of every
installation.

A move deletes the local row, and the mark with it, before any server write
runs, so the waiting write then finds nothing. The move's record (the next
decision) therefore takes the flags that wait, in the statement that records it
(`PendingServerMoveRepository.recordMove`), and every attempt at the move stores
them on the message before it moves it (`ImapActionService.moveOnServerAsync`).
A refusal of those flags for good does not stop the move; a NO that passes
keeps the record, and the move waits for it. A delete in trash needs no flags.
The local window's eviction is not covered: a marked row past the limit is
deleted like any other. Keeping it would leave a row
below the window, and the cycle's hole scan would then download everything
between it and the window, against the bound the window exists for (IMAP/SMTP
audit, B1-14). The loss needs the replay at the start of a cycle to fail while
the same cycle downloads enough new mail to push the row out, so the server is
reachable for one and not the other.

**Amended 2026-12-01**, after a review of the change before it shipped: the
transient NO codes, the dropped MODSEQ baseline after a refusal, the marks
settled inside the lane, the replay of the folders a pass does not cycle, and
the move that carries the flags that wait. Before it, a NO with
`[UNAVAILABLE]` dropped the change, a refusal on Gmail left the row and the
server apart for good, and a message read and moved at once arrived in the
target folder unread.

**Amended 2026-12-01 again**, when moves and deletes got a durable record of
their own (the next decision), which this decision named as its reason to
revisit. The flags a move takes from the row travel on that record instead of
in memory (`MessageService.deleteTakingWaitingFlags` is gone). Held in memory,
they were lost whenever the move's first attempt failed, and an outage is when
both a flag write and a move have to wait: a message read and moved during one
arrived unread once it ended.

**Revisit when:** a server is found to answer a STORE with a NO that passes but
carries none of those codes, or with `LIMIT` for a limit that passes.

### A move or delete the user makes is kept until the server carries it out

**Decided 2026-12-01** (#1063). A move, a delete (a move to the trash) and a
delete inside the trash remove the message's local row first and ask the server
after it, as before. In the transaction that removes the row, the action is now
also recorded in `pending_server_moves` (migration V3). The record names the
message as the server does: by folder, UIDVALIDITY and UID, plus the target
folder, which is empty for a delete inside the trash. The server write reads the
record while it holds the account's lane and deletes it only on the server's own
answer. A write that fails leaves it. Each folder's sync carries out its own
records before it opens the folder, and the account's pass starts by carrying out
every folder's. No download stores a message whose record waits.

A record ends in four ways only:

- **Carried out**, or the UID is no longer in the folder. That is what the user
  asked for, whoever made it so, and it is also what a retry finds after a MOVE
  whose answer was lost.
- **Dropped unsent**, when the folder's UIDVALIDITY moved, since the UID then
  names another message or none (RFC 3501 §2.3.1.1), or when the folder no
  longer exists.
- **Refused**: the server answers a NO or BAD it will give again, the target
  does not exist, or the folder opens read-only. The record is then kept as
  refused, and the folder's next sync downloads the message back where it
  actually is. The record goes once the message is back, or no longer on the
  server. A NO with one of the codes that say the
  refusal passes (`UNAVAILABLE`, `SERVERBUG`, `INUSE`) keeps the record, as it
  keeps a flag's mark.
- Every other failure **keeps** the record, however often it repeats.

Three choices the maintainer made on 2026-12-01:

- **A refused move brings the message back.** The alternative was to delete the
  record. That would leave a refused move of the folder's newest message missing
  here for good, because the hole scan reaches only the inside of the window. A
  refused message below the oldest row is not downloaded, because a row below a
  gap would make the next hole scan download the whole gap. It is the older tail,
  which the backfill and the lazy page fetch reach. The record stays even past the
  return: without it, emptying the folder deleted a message the user believed moved
  (2026-12-23, IMAP/SMTP audit B1-31; see the emptying below).
- **The account's pass carries out the records of every folder, the user's own
  included.** The pass syncs only the folders with a role, so a move out of any
  other folder would wait until the user opened it again.
- **Without a Message-ID, a retried COPY copies again.** A server without MOVE
  takes COPY + STORE `\Deleted` + an expunge of that message (`UID EXPUNGE`
  where the server has UIDPLUS, #1067), and a COPY whose answer was lost may
  or may not have landed. The first COPY records the target's UIDVALIDITY and
  UIDNEXT beforehand. A retry searches the target for the source's Message-ID
  above that UIDNEXT, and copies only when the search finds nothing. A message
  without a Message-ID cannot be found that way, so it is copied again: a
  possible duplicate in the target rather than a possible loss.

Why: before, a failed server write was logged and dropped, and the message
stayed in its folder on the server. The next sync downloaded it back when it sat
inside the local window, which undid the move or delete without a word. When it
was the folder's newest message, which is the common case of deleting what just
arrived, the next sync never brought it back. It was then gone here, still on
the server and in every other client, and counted in the folder's unread badge,
which comes from the server.

The flag mark of #1066 could not carry this, because it hangs off the row the
action deletes, so the record names the server's message instead. It is
durable for the same reason the flag mark is: a record kept in memory dies with
the app. The guard sits in the batch transaction every download goes through,
not in the hole scan. The backfill and the lazy page fetch would otherwise bring
back the oldest message, and a cycle that read the server before the user's
action committed could bring back any of them. The record also carries the
row's flags that wait for the server, the value where its mark is set and
nothing elsewhere, because the mark goes with the row. Chosen on 2026-12-01,
when this change met the review of the decision above, which had handed those
flags to the move in memory: the record holds everything its replay needs, so a
move that has to wait loses nothing it was given. The MOVE strategy follows
the server's `MOVE` capability, read off the folder's own connection, not the
text of an exception. Angus refuses a MOVE the server does not advertise as a
`BadCommandException`, which reads like the server's own BAD and would have
been taken for a refusal.

**Revisit when:** a server is found to leave a message in both folders after a
MOVE whose answer was lost (RFC 6851 §3.3 says it SHOULD NOT), which would need
the COPY guard on the MOVE path too; or a provider is found without MOVE that
alters the Message-ID of a copy, which would defeat the guard.

### Emptying the trash or the junk folder removes what the user confirmed, before it answers

**Decided 2026-12-07** (maintainer, #1078). The trash and the junk folder can
be emptied as one action on the whole folder. Three choices:

- **What goes is the folder as it was when the user confirmed.** Before the
  dialog opens, the client asks the server for the folder's message count,
  UIDNEXT and UIDVALIDITY in one `STATUS`. The dialog names that count, not the
  list's, which mirrors only part of the folder. The confirmed request sends the
  two bounds back, and the server removes only UIDs below that UIDNEXT, so mail
  arriving while the dialog is open survives. A UIDVALIDITY that moved in
  between is refused with a 409 before anything is removed.
- **It runs in the request, not through the records of #1063.** A move or a
  delete of one message is recorded locally and carried out on the server in
  the background (the decision above). Emptying is not: the server removes the
  messages before the request answers, and the folder's local rows go only once
  it has. A failure therefore reaches the user at once and loses nothing, and
  the moves waiting to leave the folder are carried out first, so emptying
  never destroys a message the user moved out of it before it began. A move still
  being accepted when the emptying takes its message is answered as failed (IMAP/SMTP
  audit B1-32). Neither does it when the server refused that move. The app showed the move as done and says
  nothing of the refusal, so the emptying leaves that message in the folder
  once, also when it is back in the list already, and says so with its result, in
  a message that stays until it is closed; the next emptying takes it (since 2026-12-23; until then the
  emptying deleted it, IMAP/SMTP audit B1-31). A notice at the refusal itself
  would replace this. A move
  out of the folder while it is being emptied is refused, and the user makes
  it once the emptying ends: the audit pass of 2026-12-07 found that a move
  made while a share ran was expunged with the folder, and since
  [IMAP_SMTP_AUDIT.md](IMAP_SMTP_AUDIT.md) 2.3 (§4m) one lock takes the
  record of a move and the start of an emptying. Why the difference: the
  action is rare and explicit, the user waits on it, and a record for "the
  whole folder below this UID" would be a second kind of record for one action,
  failing out of sight.
- **Only the folders with the TRASH or JUNK role.** The server refuses any
  other, the newsletters folder that Seznam tags `\Junk` included. Emptying the
  junk folder deletes for good rather than moving to the trash, and its
  confirmation says so.

On a large folder the server works in shares that fit within the expunge
budget of `BoundedImapProtocol`, each in a selection of its own
([IMAP_SMTP_AUDIT.md](IMAP_SMTP_AUDIT.md) §4m).

**Revisit when:** a server is found that does not report UIDNEXT in `STATUS`,
which leaves the confirmation no bound to send back; or emptying is asked for
another folder.

### An action on the whole folder lives in the list's toolbar

**Decided 2026-12-07** (maintainer, #1078). "Vyprázdnit koš" and "Vyprázdnit
spam" sit at the right end of the toolbar above the list, "Hromadné akce"
([MailBulkToolbar.svelte](../frontend/src/lib/components/mail-list/MailBulkToolbar.svelte)),
only in those two folders and with or without a selection, as Outlook on the
web offers it. The command palette offers the same action; there is no
keyboard shortcut, as Outlook has none. Not a menu button on every folder of
the sidebar, which would add a Tab stop or a menu per folder for two folders'
sake. The button is a `Toolbar.Button` like the rest of the bar, so the
toolbar stays one Tab stop (see "A toolbar is one Tab stop" below).

#973 brought a menu for the open folder ("The folders are changed from one menu
in the mail pane" below). Emptying stayed here: it is one press in the two
folders it is for.

**Revisit when:** emptying is asked for from the menu too.

### The folders are changed from one menu in the mail pane

**Proposed 2026-12-23, decided 2026-12-25** (#973) by the maintainer, after hearing it
with NVDA on Gmail, Seznam and Outlook.com. "Akce se složkou" stands in the mail pane
after the folders, ahead of the Sync button
([FolderActionsMenu.svelte](../frontend/src/lib/components/sidebar/FolderActionsMenu.svelte)).
It makes a new folder, and for the folder on screen a new one inside it, another
name, and deletes it. Each item names its folder. The palette has the same four.

- **After the folders**, not between them and the search, where it was proposed: Tab goes
  from the search straight to the folders, which are used far more often.
- **Under a heading "Akce", in a list** with the Sync button, since 2026-12-25, as the
  contacts pane has its actions: a screen reader jumps to them by heading, and reads each on
  its own. Unlike there the group stays in the pane's footer, so a long folder list does not
  scroll Sync out of sight. In a low window the heading is hidden from the eye alone, to
  leave the folders their room.
- **Not in the list's toolbar.** An empty folder shows no list and so no
  toolbar, and a new folder is empty.
- **Not a menu on each folder**, which would double the pane's Tab stops. A
  context menu on the folder's link is left for later.
- **Only the user's own folders** are renamed and deleted. A folder with a role,
  and Gmail's All Mail, Starred and Important, are refused. The menu offers it for those
  three all the same, since they look like the user's own there; the refusal is enough.
- **A folder with subfolders is not deleted.** Servers differ on what happens to
  them, so the user deletes them first.
- **A refused move stops the delete once.** Nothing says so when the server refuses
  a move, so the answer to the delete does, with how many messages it is about, and
  the next try goes through once they are back in the list. It names the folder and
  stays on screen until closed or until the folder is deleted, since it is said once. Emptying a folder leaves such messages in it once
  instead. A notice at the refusal itself would replace both.
- **A delete is for good**, and the confirmation says how many messages go.
  Moving the folder to the trash, as Outlook does, would leave a folder inside
  the trash, which emptying the trash does not remove. On Gmail the messages stay
  in All Mail and the confirmation says that instead.
- **A new folder is not opened**: focus goes back to the menu, for another one.
- **No Ctrl+Shift+E**, Outlook's shortcut for a new folder. A folder is made rarely and the
  palette has it. Over a message body the shortcut would have to be stopped in the body's
  own script too, which the content rendering audit covers.

**Revisit when:** folders are to be moved, or a deleted folder should be
recoverable.

### An incomplete Let's Encrypt chain is completed from bundled intermediates, not fetched

**Decided 2026-11-18** (#928). The sidecar's JDK trusts ISRG Root X1 and X2
but not Let's Encrypt's Generation Y roots, and fetches no certificate a
server leaves out. A server that sends its leaf alone, or the leaf and a YE/YR
intermediate without the cross-sign, therefore fails path building, and the
account reports `error.mail.cause.tls`. `MailTlsContext` completes the chain
from the intermediates and the Generation Y cross-signs bundled in
`backend/src/main/resources/tls/`. They are path material in a `CertStore`,
never trust anchors, so nothing becomes trusted that the server's full chain
could not already have reached.

Why not AIA fetching (`com.sun.security.enableAIAcaIssuers`): on JDK 25.0.4 it
does nothing without `com.sun.security.allowedAIALocations`, which is deny-all
by default and matches hostnames exactly. It needs the same per-CA list the
bundle is, with both hops allowed, so it is no more general. On top of that it
makes cleartext HTTP requests during the handshake (15 s timeout per hop),
applies to the whole JVM, and is new egress that `PRIVACY.md` would have to
disclose. The allow-all value `any` would let any server certificate make the
client fetch an arbitrary URL, localhost and intranet hosts included. A
per-account "trust this certificate anyway" exception was rejected as well:
the certificate is valid, only its chain is incomplete.

The bundle is two files. `letsencrypt-intermediates.pem` holds what
letsencrypt.org/certificates lists as active or backup (backups because Let's
Encrypt may switch to them without notice) and the two cross-signs;
`LetsEncryptIntermediatesTest` fails six months before one of them expires.
`letsencrypt-retired-intermediates.pem` holds the retired Generation X
intermediates, which still complete the chains of certificates issued before
they were retired. They expire on 2027-03-12, inside any six-month margin, so
they get none: the test fails once one has expired, and the fix is to delete
it.

**Revisit when:** the bundle needs a refresh more often than about once a
year; Let's Encrypt announces an intermediate the bundle lacks (the test sees
only the expiry of the certificates it holds, never a new one); or a server
whose certificate comes from another CA fails the same way.

### The desktop shortcut is always created

**Decided 2026-09-07** while revising the release checklist (#418). The
checklist had claimed an optional checkbox that never existed:
[nsis-installer.nsi](../frontend/src-tauri/windows/nsis-installer.nsi) calls
`CreateOrUpdateDesktopShortcut` unconditionally, and the template has neither a
components page nor `MUI_FINISHPAGE_SHOWREADME`, through which the default
Tauri template offers the choice. Rather than add the checkbox, the behaviour
is confirmed: the shortcut is always created, only `/NS` (NoShortcutMode) or
`/UPDATE` on the command line suppress it, and uninstall removes it.
[RELEASE_CHECKLIST.md](../backend/RELEASE_CHECKLIST.md) §3a therefore checks
that the shortcut exists and points at `${MAINBINARYNAME}.exe`, not that it can
be unticked.

**Revisit when:** testers ask for the option.

### The update check runs only at startup

**Decided 2026-08-28.** `checkForUpdateAndPrompt` is called only from the boot
sequence in [bootstrap.ts](../frontend/src/lib/bootstrap.ts), once per
process, after a boot that succeeded and after one that failed; a running app
does not ask again, and the other route is the manual check in Settings →
About. The argument for a periodic check was that with close-to-tray an
installation could run for weeks without asking — but `mail.closeAction`
defaults to `quit` ([uiLayout.ts](../frontend/src/lib/stores/uiLayout.ts)),
so the tray is opt-in and by default every launch is a check. What is left, a
long-running session, did not justify a new timer with everything it needs
(cleanup, guards against racing an open prompt and a running install).

The cost of the decision was a documentation fix, not code: both privacy
policies had said "periodically" and listed the update check among what keeps
running in the tray, where it does not run at all. Fixed in both languages and
on voxrox.org.

**Revisit when:** the default `closeAction` changes, or users turn out to leave
the app running for days.

### New mail is announced outside the window with a Windows notification

**Decided 2026-11-09** (#886). Until then new mail reached the user as the
in-app toast and its polite live region only, and both are inside the window:
with the window in the tray, or another application in front, nobody saw or
heard it — a screen reader reads the live regions of the foreground window
only. The tray module, the Settings hint and the privacy policy all said the
tray kept announcing new messages.

- **Mechanism:** a Windows toast through `tauri-plugin-notification`, driven
  from Rust only ([new_mail.rs](../frontend/src-tauri/src/new_mail.rs)). The
  page gets no permission for the plugin's own commands, so it cannot post a
  notification of its own; the one route is `notify_new_mail`. Version 2.6 was
  the first to report a click on a desktop notification, which brings the
  window back. Driving `tauri-winrt-notification` directly was the
  alternative; the plugin is that crate behind `notify-rust`, with the dev
  build's app id handled and maintained upstream.
- **When:** only while the main window is hidden, minimized or without the
  focus — Rust asks the window, since only it can. A window with the focus has
  just read the in-app toast out, and the same sentence twice is noise.
- **What counts:** only mail that has arrived, `arrivedMessagesCount` on
  `sync_completed`: downloaded above the folder's existing mirror into a folder
  whose stored role delivers new mail (`FolderRole.deliversNewMail`: Inbox,
  Newsletters). An empty mirror is a mirror too: the first message into a
  folder that had never held one when it was first synced has arrived. Never a
  first sync's window or the rebuild after a UIDVALIDITY change, a mirror of
  Sent, Drafts, Junk or Trash, or holes refilled inside the mirror, and since
  2026-12-25 never a message the user moved there (next decision). The in-app
  toast counted every download until the follow-up the same day, and now
  counts the same: inside the window it said "1 nová zpráva" in Sent for the
  message the user had just sent, and read a first sync out folder by folder.
- **What it says:** the count, the account's name and the folder; no sender,
  no subject. The account's address is added only where another account has
  the same name — the default name is the capitalised domain, so two Gmail
  accounts both start as "Gmail" — or where the name merely repeats the
  address. The toast says the same sentence. Windows keeps a notification in
  its notification centre and may show it on the lock screen, which
  [PRIVACY.md](../PRIVACY.md) now says.
- **Default:** on, switched off in Settings → Appearance next to the close
  action (`mail.newMailNotifications`); Windows' own per-app notification
  setting applies on top. The sound is Windows' default for the app — without
  a named sound the plugin marks the toast silent.

What a screen reader does with it is not yet heard. NVDA reports Windows
notifications while "Report notifications" is on, and it is on in the
maintainer's configuration. On 2026-11-09 seven test toasts, built the way the
plugin builds them, reached the notification centre of the maintainer's
machine, but no banner window appeared for any of them, so neither the
announcement nor the click could be observed there; the installed build is
where to listen. A click is reported only while the banner is on screen; one in
the notification centre would need a COM activator the installer registers.

**Revisit when:** users want the sender or subject in the notification (an
opt-in of its own, given the lock screen), the click from the notification
centre turns out to be needed, or notifications for Newsletters prove
unwanted.

### Mail the user moved is not announced as new

**Decided 2026-12-25.** A message moved into the Inbox gets a new UID there, so
the next sync downloads it above the mirror like any new one, and
`arrivedMessagesCount` counted it. Heard with NVDA on an Outlook.com account: a
message the user had read and then put back into the Inbox was announced as one
new message three seconds later. For a screen-reader user that interrupts the
work for something they did themselves.

- **What is left out:** a message this app moved into a folder whose new mail is
  announced, and nothing else. It still reloads the list. Putting back a deleted
  message, and several messages at once, go the same way, since each is a move of
  one message. The count a manual sync reports leaves it out too.
- **What still counts:** mail another client or a rule on the server put there,
  read or not. `\Seen` was weighed as the rule and turned down in both
  directions: a message read on the phone while the computer slept has still
  arrived here, and one moved back unread has not.
- **How it is known:** the move is noted in `expected_arrivals` (migration V7),
  in the transaction that records it in `pending_server_moves`, with the target
  folder and the Message-ID. The target's sync matches the notes against what it
  has just downloaded, one message per move, and deletes the note it met. The
  note of a move that has ended goes with the first sync after it, met or not: a
  move and a sync hold the same lane, so a sync that starts later has seen the
  message if there was one. It can stay longer when the server refused the move,
  or when the folder was renumbered or is gone (IMAP/SMTP audit §5), but all it
  can ever take out of the count is one message with the same Message-ID. It is
  kept in the database because the sync can come after a restart of the app.
- **Why not the UID from `COPYUID`,** which would be exact. A server does not
  have to send it, and the answer is lost with the connection, while the message
  may be downloaded before the move is known to have happened. Angus 2.0.5 also
  cannot be asked for it safely: `moveUIDMessages` ends in a
  `NullPointerException` when a server with UIDPLUS leaves `COPYUID` out, after
  the move was made, and it expands the UID sets the server names without a bound
  (both read from its bytecode).
- **What it costs:** a message without a Message-ID is announced as before. A
  different message with the same Message-ID that arrives before the moved one is
  met would take its place, so one announcement is missing; the message is in the
  list all the same.

**Revisit when:** a provider is found to change the Message-ID of a message it
moves, or to show a moved message in the target only some time after it has
answered the move; or Angus returns `COPYUID` safely, for the messages without a
Message-ID.

### New Inbox mail is watched over IDLE, beside the scheduled pass

**Decided 2026-12-15** (#971). The notification of #886 came as late as the
five-minute pass behind it, about two and a half minutes after the message
reached the server on average, which someone waiting for a sign-in code
notices, and a screen-reader user hears once they have moved on to something
else.

- **Mechanism:** one more IMAP connection per account, where the server
  advertises IDLE after sign-in, that holds the Inbox open read-only and idles
  on it (`InboxIdleService`). It downloads nothing: on new mail it asks for a
  cycle of the Inbox, the same cycle the pass runs, so what counts as arrived
  and the notification stay on one path. A request that meets that cycle
  running runs once more after it rather than being dropped, since the
  running one may have listed the folder before the message came.
- **The Inbox only.** IDLE watches one selected folder, so each folder would
  cost a connection of its own against the provider's limit, and Newsletters
  receives mail nobody waits for. NOTIFY (RFC 5465) watches several on one
  connection; neither Gmail nor Outlook advertised it (checked 2026-11-19).
- **The pass stays**, every five minutes, for the other folders, servers
  without IDLE, and the time a watch is down.
- **Within about half a minute, not seconds** (measured 2026-12-16 on the
  dev build). Gmail announced each of three test messages over IDLE 24 to 30
  seconds after it received them, always on the minute or the half minute,
  though each was sent from another provider and reached Gmail within a
  second. From that announcement the app took about six seconds to the
  Windows notification: the two-second debounce, the Inbox cycle, and the
  frontend. Gmail's part passes before the announcement leaves the server.
  Seznam does not advertise IDLE even after sign-in, so its mail still
  comes with the pass. Outlook.com, measured the same evening, announced each
  of three test messages over IDLE within a second of receiving it. That run
  also found the cycle the watch asked for syncing a second copy of the Inbox,
  which announces nothing, so Outlook.com mail was announced only by the pass;
  #1140 fixed it, and #1179 for a new account, whose watch can ask before the
  first pass has recorded the Inbox: that request is left to the pass. Measured
  again 2026-12-19 on the dev build with #1140 to #1142, three more test
  messages each reached the Windows notification 3.0 to 3.7 seconds after
  Outlook.com announced it, the two-second debounce included, against 82 to
  293 seconds through the pass before; each went to the Inbox's own mirror and
  nothing to a second one.
- **No read timeout of its own.** The issue expected one longer than the
  re-issue interval; Angus 2.0.5 already ignores a read timeout while an IDLE
  runs (read from its bytecode, held by `InboxIdleGreenMailIT`). So the IDLE
  is ended and sent again every nine minutes, well inside RFC 2177's 29, and
  that is also when a connection that died over sleep or a network change is
  found out; a jump of the wall clock ends every IDLE at once.
  **Amended 2026-12-16** (#1142). This said Angus applies the timeout only
  after `DONE`; the read already running when `DONE` goes out keeps its own
  deadline, and the nine-minute end, nine read timeouts, met it within a
  round trip about every other time on Outlook.com, which ended the
  connection. The longer timeout of its own was weighed again then and kept
  out: it only moves where the end can meet a deadline (after sleep, or a
  timer held up), and Angus keeps the socket private, so the long timeout
  would also bound the answer to `DONE` and a dead connection would be found
  out that much later. A client that owns its socket sets a long timeout for
  the IDLE and the normal one for that answer; here
  `BoundedImapProtocol.readIdleResponse` gets the same by counting the
  timeout from the `DONE`, so the server has one to two read timeouts to
  answer it. Reopen if Angus starts counting the timeout from `DONE` itself,
  lets a live connection's timeout be changed, or stops reading on past a
  timeout during IDLE. On Outlook.com on 2026-12-19, seven ends in a row were
  answered, one of them at 540 seconds, where both of the 2026-12-16 failures
  had fallen.
- **Exchange Online ends the watch about hourly**, measured 2026-12-19 on
  Outlook.com. The account's access token expired at 20:45:14, and
  `* BYE Session invalidated - AccessTokenExpired` came at 20:50:43, the
  moment the watch ended that IDLE for its nine-minute re-issue. A pooled
  connection of the sync met the same `BYE` on 2026-12-16, five minutes after
  that day's expiry. The watch connected again 30 seconds later
  (`reconnect-delay`) with a fresh token and asked for an Inbox cycle, as it
  does on every new connection, so mail from that gap is announced then. The
  `BYE` is handled as any failure of the watch, with a warning in the log
  (IMAP/SMTP audit 2.6 records it, with taking it for an expected end as the
  upgrade path). Not known: whether Exchange still announces new mail between
  ending the session and the client's next command. If it does not, the Inbox
  can go unwatched for up to the rest of one IDLE, nine minutes at most, once
  an hour.
- **A failure waits**, 30 s doubling to 15 min, and the wait starts over only
  after a connection has idled through a whole IDLE. A server that refuses the
  extra connection, at its limit of sessions, leaves the account on the pass
  without an error; one that does not advertise IDLE is not asked again until
  the backend restarts.
- **A budget of its own** for what the watched folder keeps, 4 MB
  (`mail.client.imap.idle.open-folder-budget`): the folder stays open for as
  long as the connection lives, so what it keeps, it keeps for good (IMAP/SMTP
  audit 2.5, §4n).
- **A crash guard of its own** (`IdleCrashGuard`, `accounts.idle_started_at`
  and `idle_crashes`, V5). The sync's guard counts a crash against every
  account whose sync was running, and a watch always runs, so it would pause
  every account's sync at any three crashes. The watch's guard stops only the
  watch, and starts over at every start of the app that is not a restart
  after a crash: a watch stopped by a loop another account caused comes back
  at the next start, and an account whose server ends the process costs the
  shell's three restarts at each start, which the sync's guard costs once
  (audit 2.5, §4v). Kept for good instead, the stop would need a way back the
  user can see, which nothing shows for a watch.
- **No setting in the UI.** `mail.client.imap.idle.enabled` turns it off.
  Kept in the notification area, the app now also holds a connection open,
  which [PRIVACY.md](../PRIVACY.md) says.

**Revisit when:** a provider users have offers NOTIFY, or users want another
folder watched; a provider's session limit makes the extra connection cost
the interactive lane; or the guard's restarts at each start are seen in the
field, in which case the stop is kept across starts with a way back in the
UI; or Exchange is seen to announce nothing on a session it has ended.

### The scheduled pass fills the headers of the folders it syncs

**Decided 2026-12-16** (#1128). Search reads the local mirror, and a folder's
mirror held its newest 100 messages after the first sync and grew only as the
user paged down or opened the folder again, 30 messages an opening. A search
for an older message answered "Žádné zprávy neodpovídají dotazu." while the
message was in a folder the app showed.

- **Headers of the whole folder, bodies on open.** After its folders' cycles,
  the scheduled pass extends each one's mirror by
  `mail.client.sync.header-fill-batch-size` (500) messages below its edge,
  until it holds the folder or `local-window-limit` (10,000). Headers only,
  through the download the page-0 backfill already used: envelope, structure
  and threading headers, as every other message in the mirror. It is the
  descriptor-only synchronization of RFC 4549 §4.4; Thunderbird downloads
  the headers of a whole folder the same way. A body still comes down when
  the message is opened.
- **One step a pass, after every cycle.** New mail in any folder is checked
  before history is filled, and a folder of 10,000 messages is complete
  after some twenty passes rather than in one that holds the sync for
  minutes. Each step is one open folder, charged some 8.5 MB against its
  64 MB budget. The fill stops before the next folder when a user is waiting
  for the pass's report, and a pass the user started fills nothing.
- **The folders the pass syncs, with the archive added to them.** Archiving
  takes a message out of the Inbox and the sync deletes its row, so archived
  mail went unfound until the user opened the archive. Gmail's All Mail stays
  out: its `\All` attribute maps to no role, and it holds a copy of every
  Inbox message, which search would list twice. A folder of the user's own
  is still filled 30 messages an opening, as before.
- **Junk and Trash stay in search.** They are among the folders filled, so
  search lists up to 10,000 of each beside the user's mail, where it listed
  their newest hundred or so; each result names its folder in the Folder
  column. The independent pass of IMAP/SMTP audit 2.8 left this to the owner,
  who kept them in search the same day.
- **The cost it moves to every cycle.** A server without CONDSTORE (Exchange
  Online, seznam.cz) reports the flags of every mirrored message at every
  cycle, and its UIDs, so a folder mirrored whole costs that at every pass:
  at the limit, 10,000 flags in 50 commands of 200, where the first window
  cost one (computed, not measured). The open-folder budget was sized for a
  mirror at the limit already (IMAP/SMTP audit §4n), which the user's own
  paging could reach; the fill makes it the ordinary case.
- **No change to [PRIVACY.md](../PRIVACY.md).** The policy already says the
  database holds message headers and bodies, and nothing new leaves the
  computer; it states no number of messages, and more headers at rest are
  the same kind of data in the same unencrypted database ("The mail database
  is not encrypted at rest").

**Revisit when:** search reaches the server (#972), and a hit outside the
mirror can be opened without it; a user's folders above the limit make
search miss what they look for; All Mail can be filled without its Inbox
copies showing twice in the results; users find Junk or Trash crowding their
results, in which case search gets a way to leave them out; or a pass on a
server without CONDSTORE
is measured slow enough to notice, in which case the older part of the
mirror has its flags compared on a slower cadence, as the UID enumeration
already is on a QRESYNC server.

### Search words may match in the message or in an attachment's name

**2026-12-23** (#1129). Every word of a search has to match, and each may match
in the message or in the name of any of its attachments. So `faktura novak`
finds the message whose attachment is `faktura.pdf` and whose sender is Novák.
Requiring all words in one place would answer "nothing" there, and a wrong
"nothing" is what the search must avoid.

A picture whose name the sender's mail program made up is left out:
`image001.png` from Outlook, `Outlook-x1y2z3w4.png` from Outlook on the web. Nobody
searches for such a name, and it would answer "image" with every signature.
Whether the part was sent as inline does not decide, since Apple Mail sends an
attached photo that way too. The rule stands in the view `attachment_names`
(`V6__Attachment_name_search.sql`). A logo under another name is found; that is
the smaller fault. After `outlook-` only eight letters and digits, both
among them, count as made up, so `outlook-chyba.png` and `outlook-verze2.png` are
found; the prefix alone hid them. Eight is what Outlook on the web wrote in most
of the names the audit pass of 2026-12-23 found in public mail.

**Revisit when:** names of another mail program get in the way, or the search
reads the text inside attachments.

### Remote images: trust is per sender, revocable, and not applied in junk

**Decided 2026-11-10**, after comparing the blocked-images banner with Gmail,
Outlook, Thunderbird and Apple Mail. Remote images stay blocked by default, a
message's images can be loaded once, and a sender can be trusted for good —
that much has shipped since the F2 fix of
[CONTENT_RENDERING_AUDIT.md](CONTENT_RENDERING_AUDIT.md). What changed is what
surrounds it.

- **Trust can be taken back.** The account's settings list its trusted senders
  with a button to remove each. "Always load images from …" was a one-way door
  until then: the backend could list and remove senders from the start, and
  nothing in the app called either. Every client compared has such a list.
- **The button names the address it trusts.** The key is the bare address from
  the `From` header, which a display name can differ from, so the button and
  the announcement both say it. Where there is no address or no account to
  store it under, the button is left out rather than quietly loading once.
- **Not in junk.** The key is `From`, which anyone can write, and a message
  forged in a trusted sender's name is what a server files under junk. Loading
  its images on open would confirm the address to the forger. In a folder the
  sync recorded as `JUNK` the content endpoint answers
  `remoteImagesAllowedForSender: false` and `remoteImageTrustOffered: false`,
  so the list is neither applied nor offered for extension; loading that one
  message's images stays the user's call. The role is read from the local
  record only (`ImapFolderService.isRecordedWithRole`): the question is asked
  on every message open and must not cost a server round trip. A folder with
  no recorded role is treated as not junk.
- **Reachable without the mouse and without a live region.** The banner stays
  silent on its own (#364: as a live region it read itself out on every arrow
  key in the split pane). Ctrl+Shift+W, Outlook's key for the InfoBar, moves
  focus to the banner's first button, or says the message has nothing blocked.
  It goes there rather than loading, because the banner offers two different
  things. The command palette has the entry that loads outright, listed only
  while there is something to load.
- **A deliberate open says so, in one sentence.** Opening a message with Enter
  or a click puts the reading cursor in the body, past the banner, so the app
  says "Obrázky z internetu jsou blokované." through the polite announcer at
  the moment the body takes focus. This is the mention the banner lost with its
  live region, back on the one path it was wanted on: the body now tells a
  deliberate open from a row change that follows focus (`mail/bodyFocus.ts`),
  which the live region could not, so paging through the split pane stays
  quiet. The maintainer asked for it on 2026-11-10, knowing it is one more
  sentence on every newsletter. Not yet heard in a screen reader: whether the
  sentence survives the speech the focus move itself causes is for the
  installed build to show.

Considered and not built:

- **Trusting a whole domain.** Outlook and Thunderbird offer it, and it would
  suit newsletters that rotate addresses. It needs a second kind of entry in
  the list, turns the banner's second button into a menu, and on a shared
  domain (`gmail.com`) trusts everyone.
- **A global "always load".** Gmail and the new Outlook can afford one because
  they fetch through their own proxy, which hides the reader's address. This
  application has no server to put in between, so the setting would hand every
  sender the reader's IP address and the time of each open.

**Revisit when:** users ask for domain trust; the sentence on open proves to be
noise, or is not heard at all; or a mail server is found that files legitimate
mail from trusted senders under junk often enough for the missing auto-load to
be the complaint.

### The app's own policy admits what the message body needs

_Decided 2026-12-22_ by the maintainer.

A message body is a `srcdoc` frame, and such a frame inherits the content policy
of the page that holds it. The app's policy in `tauri.conf.json` allowed only the
app's own scripts and images, so every release up to v0.2.2 blocked the script
that relays keys and links out of the body, and the remote images the user had
asked for. The policy now names that script by its hash and allows `https:` in
`img-src`.

- The price is that the main document may load a remote image too, since a
  page's policy cannot single out one frame. Nothing from a message is rendered
  there as HTML, and the frame's own policy still blocks remote images until the
  user asks.
- The alternative was to fetch the images outside the webview and pass them in
  as `data:`. That needs a downloader for addresses a stranger chose, with its
  own limits and address checks, which is more surface than the one it saves.
- The e2e build is served with this policy, because `tauri dev` on Windows gets
  none from Vite and the fault showed nowhere but in an installed app.

**Revisit when** the main document starts to render HTML or image addresses that
come from a message or a server.

### An image host may recognise a running app by its connection

_Decided 2026-12-22_ by the maintainer, on the pass that found it (content
rendering audit F9).

A remote image the user asked for carries no cookie, and the webview sends no
network error reports, so neither ties one message to the next. The connection
still can. Until the page loads again, which in the app is as a rule the whole
run, images of the next message use the same connection to their host or resume
its TLS session, and the host can tell that both loads came from the same running
app. A port the host names in an `Alt-Svc` header, which the webview tries for the
next message, tells it the same. Both are accepted; the independent pass over the
fix found the second, and the maintainer accepted it the same day.

- It adds little. Nothing loads until the user asks, the request shows the IP
  address and usually an address made for this one recipient, and a reload or a
  restart ends it.
- No switch divides it by message. The `credentialless` frame divides it by page
  load, and WebView2 offers nothing finer that we know of.
- `--disable-quic` would stop the `Alt-Svc` half. It is left out, since the TLS
  session would still say the same.
- The alternative is to fetch the images outside the webview, a downloader for
  addresses a stranger chose ("The app's own policy admits what the message body
  needs").
- The reports were turned off rather than accepted with it, since that is one
  entry in the WebView2 arguments and costs nothing the app uses. They told an
  address the host chose which images of other messages were loaded.

**Revisit when** the webview can divide connections by frame, when the app gets a
downloader for images for another reason, or when remote images load without the
user asking.

### Link-style buttons are underlined at rest

**Decided 2026-11-18** (maintainer). The `link` variant of
[button.svelte](../frontend/src/lib/components/ui/button/button.svelte) carries
`underline`, where it used to underline only on hover. WCAG 1.4.1 asks a link
inside text to differ from that text by more than colour; the variant's
`text-primary` sat at 1.16:1 against the sender line it stood in (1.03:1
dark), and #929 had to underline that one link by hand. Most uses today stand
on their own, where 1.4.1 asks nothing, so the underline there is the price of
one spelling that is right wherever the next link lands.

**Revisit when:** links get another cue that 1.4.1 accepts without an
underline (3:1 against the surrounding text and a non-colour change on hover
and focus), or a standalone link is wanted without the underline, which then
takes a variant of its own so that `link` stays safe inside text.

### A length limit is checked and said, never enforced with `maxlength`

**Decided 2026-11-30** (raised under #1054 and fixed on the maintainer's
go-ahead, after the pattern the Contact us summary already followed). No text
field carries
`maxlength`. A field whose value the backend caps (`@Size`) is checked when the
form is sent, like a required field: the message names the field and the
limit, sits at the field and takes the focus, and nothing is sent. `maxlength`
stopped typing at the limit without a word, cut a pasted value short just as
quietly, and could not catch a value already longer, such as a contact note a
merge had stored. The search box cut a pasted query and then searched for
the cut text.

The limit is stated in advance, as the field's hint ("Nejvýš 60 znaků."),
only where an ordinary value can reach it: a label name (60), a contact note
(1000) and the Contact us summary (120). A generous one (255 for a name, a
username or a host, 100 for an account or display name, 10 000 for a
signature) is not, since it would be read with the field every time for a
case that does not come up; its message says it if a value ever gets there.
An address is capped by its own validation (254 characters), whose message is
the invalid-address one. A search query over `searchQueryMaxLength` is not
searched for, and the results page says why.

The composer's subject (500) follows the same rule, with one addition,
since the composer saves on its own: Send and Save draft refuse it at the
field, and autosave holds off while it is over, the status saying why in
place of the last save's time (`MAX_SUBJECT_LENGTH` in
[request.ts](../frontend/src/lib/compose/request.ts), held to the OpenAPI
snapshot). Every autosave of such a subject used to fail with a message that
named no limit. Amended 2026-11-30.

**Revisit when:** a field gets a limit that people reach often enough to
want a live count.

### A required field carries an asterisk, explained once per form

**Decided 2026-11-30** (maintainer, #1054). A field that must be filled has an
asterisk after its label and `required` on its control, and a form with such a
field opens with the note "Pole označená \* jsou povinná." WCAG 3.3.2 asks
which fields must be filled to be part of the labels or instructions
(techniques H90 and ARIA2). Before this, the account forms marked their
required fields with `required` alone, which a screen reader says and the eye
does not see, and Contact us and the label dialog did not mark them at all.

[Field](../frontend/src/lib/components/ui/field/field.svelte) carries it: its
`required` prop draws the asterisk and hands `required` to the control through
the snippet, with `aria-describedby` and `aria-invalid`, so the mark and what is
heard cannot disagree. A label outside `Field` (a fieldset's legend, the label
dialog's fields) uses `RequiredMark` and sets `required` itself. The asterisk
stands beside the `<label>`, not inside it, so the label's text stays the
field's name: hidden from the accessibility tree, it was still part of the
text a lookup by label reads, and Playwright's `getByLabel` stopped finding
"Heslo". A legend is drawn into its fieldset's border, where a sibling
cannot follow it on the line, so there the asterisk stands inside; the
group's accessible name skips it all the same. The asterisk
and the note are `aria-hidden`: the control's `required` already says
"povinné", a read asterisk would say it a second time, and a note about
asterisks a screen reader does not hear explains nothing. Every such form is
`novalidate`, so the browser's own bubble never shows and the form's message
says what is missing.

Two other ways were weighed. The word "(povinné)" after the label needs no
note, but repeats at most fields of the account form. "(volitelné)" on the
optional fields instead suits a form where most fields are required, and the
contact form is the opposite, where it would stand at nearly every field and
be read aloud there.

The composer is not marked: a draft saves without a recipient, and a mail
client marks no field of its message window.

**Revisit when:** a form appears where nearly every field is required and the
asterisks crowd it, or testers miss the note.

### A busy control is aria-disabled, never disabled

**Decided 2026-11-30** (#1055). A control that is unavailable while the work
it started runs carries `aria-disabled="true"`, not the `disabled` attribute.
Chromium, the WebView's engine, moves the focus of an element that turns
`disabled` to `<body>` without an event, so the user who pressed the button
was nowhere for the whole request, and a failed request left them there,
outside the form or the dialog (WCAG 2.4.3). `aria-disabled` keeps the control
focused and still tells a screen reader it is unavailable.

The rule lives in one place:
[button.svelte](../frontend/src/lib/components/ui/button/button.svelte)
refuses a press while `aria-disabled` is true, and cancelling the click also
cancels the form submission a submit button makes, the one Enter in a field
makes through it included. `SidebarNavItem` does the same with its `disabled`
prop. A call site writes `aria-disabled={busy}` and needs no guard of its own.
A condition that mixes busy with a lasting reason (`busy || !hasChanges`) goes
into `aria-disabled` whole, since ARIA in HTML says not to put `aria-disabled`
beside `disabled`. A control unavailable for a lasting reason alone may stay
`disabled`: WCAG lets an unavailable control leave the Tab order, and the bulk
bar's Move with no target does.

A field of a form that is saving is `readonly`, not `disabled`, so Enter
pressed in it keeps the focus. A checkbox, a radio or a select has no
`readonly`, and stays enabled: Enter on a checkbox or a radio submits its form
in Chromium as well (measured 2026-11-30; a select does not), and the request
already carries the value of all three. A field outside a form cannot start the
work, so it holds no focus to lose when the work starts and may turn
disabled meanwhile, as the checkboxes of the label assignment dialog do.

The composer is the exception. Its fields still turn disabled while it saves
or sends: the token fields act on keys of their own and the attachment input
opens a dialog, neither of which `readonly` stops, and `returnFocusAfterFailure`
in [ComposeForm.svelte](../frontend/src/lib/components/ComposeForm.svelte)
puts the focus back when the send fails. Its buttons follow the rule.

**Revisit when:** the engine keeps the focus on a control that turns disabled,
or the composer's fields get a busy state of their own that keeps the focus.

### The pane toggle stands at the foot of the rail, outside its landmark

**Decided 2026-11-07** (#861), after testers took the toggle at the head of the
rail for part of the workspace switcher a second time: #772 had already given
it its own icon and a rule under it. The rail in
[AppRail.svelte](../frontend/src/lib/components/AppRail.svelte) is a column
holding the `<nav>` "Přepínač prostředí" with the three workspace links and,
below it at the foot, the toggle. Outside the landmark, because it switches
no workspace and a screen reader entering the landmark should meet only what
the name promises; at the foot, because it is then the last thing before the
pane it controls, in the Tab order and in browse mode, as after any disclosure
button.

Two other places were weighed. The pane's own header, where classic Outlook
puts its folder pane's fold: a folded pane is `hidden`, so showing it again
would need a second control elsewhere, two controls for one state with focus
passed between them. The head of the content: every workspace has a different
one, and a control of the window's layout would sit in `<main>`. A palette
command alone is not enough either, since a narrow window needs a visible
trigger for the pointer (WCAG 1.4.10).

Outside a landmark is not a WCAG failure; axe's `region` rule is a best
practice, and the one the suite leaves out (`BEST_PRACTICE_LEFT_OUT` in
[a11y-target.ts](../frontend/src/routes/a11y-target.ts); see "The axe scans
run the best-practice rules too, all but `region`").

**Revisit when:** the app gets a command bar across the top of the window,
which would be a place for the toggle that stays put whether the pane is
shown or not, or the foot of the rail is wanted for something else.

### Feedback goes out by the user's own mail, not to an endpoint of ours

_Decided 2026-11-24; revised 2026-12-19_ by the maintainer: the report is
sent from the page itself, no longer through the composer.

The **Napište nám** page in Settings sends a message to info@voxrox.org from
the user's own mail account, with the send endpoint the composer uses
([FeedbackForm.svelte](../frontend/src/lib/components/settings/FeedbackForm.svelte)).

- VoxRox runs no server for the app, and the privacy policy says so. An
  endpoint that took reports would be the first, with spam protection, a
  processor of personal data and a policy rewrite behind it.
- The user sees what leaves before pressing Send: what they typed, the
  account it goes from (a choice when there are several), and the technical
  lines the body ends with, listed by the same function that writes them.
  The diagnostics go only when the user ticks them, and the hint says what
  the file holds: the promise the diagnostic bundle has always made.
- The backend does what a send needs, whoever asks for it: it delivers in the
  background, reports the outcome as a notification, files the copy in Sent,
  and parks a report whose delivery failed in Drafts. The page needs nothing
  of the composer's own.
- A prefilled GitHub issue was turned down as the main route: it needs a
  GitHub account, it is public, and a URL cannot carry the diagnostics. The
  page links to Issues and Discussions for those who have an account.

Until 2026-12-19 the page prepared the message and opened it in the composer,
where the user sent it. Two screens and two presses for one report was more
than reporting a problem should take, and it cost the composer a mode of its
own: the report reached it through an in-memory handoff, held the only copy,
and needed its draft session started from an empty message so that leaving
did not lose it. What the composer added over the form was editing the
technical lines before sending; they hold the app's versions, update channel
and interface language, nothing personal. The decision record of 2026-11-24
weighed the composer against a server of ours and against GitHub, not against
sending from the page.

The weak spot is the report that matters most: an account that cannot be
added, or cannot send, has nothing to send from. The page then offers to copy
the message and save the diagnostics to a file, for webmail.

**Revisit when** reports show the no-account case is common enough to need a
route of its own, the project comes to run a server for another reason, or
users ask to edit a report before it goes.

### A system language without a translation starts the app in English

_Decided 2026-11-24_ by the maintainer, as the first step before adding
interface languages.

On a first start the app follows the Windows display language, which WebView2
reports as `navigator.language`, when it has a translation for it (Czech or
English today). Any other language starts the app in English; until then it
started in Czech ([index.ts](../frontend/src/lib/i18n/index.ts),
`detectInitialLocale`). A language chosen in Settings is stored and wins over
both.

- English is the language a user without Czech is likeliest to read, and the
  installer already shows it to every system that is not Czech: NSIS carries
  English and Czech and picks the one matching the system, English otherwise.
- Slovak goes to English as well, not to Czech. The rule stays one sentence,
  with no table of related languages to keep, and a Slovak user who prefers
  Czech switches once in Settings.

Czech stays the base locale everywhere else: the source of the translations,
the shell prerendered before the client starts, svelte-i18n's message
fallback, and the backend's default bundle. The backend never sees the system
language; it answers in the interface language the client sends as
`Accept-Language`, so it follows this choice without a change of its own.

**Revisit when** a third language ships, and with it the question of which
languages fall back to which, or users of a language close to Czech or English
ask for the other.

### A language is its files, search words included

_Decided 2026-11-24_ by the maintainer, so that adding an interface language
is adding its files.

A language is its message file in `frontend/src/lib/i18n/messages/` and its
backend bundle, and nothing in the code names it
([TRANSLATING.md](TRANSLATING.md)). Two features had language words in code
until then: the palette's keywords, a Czech and an English list at each
command, and the attachment reminder's Czech and English patterns. Both now
read word lists from the message files, `commandKeywords.<name>` and
`compose.attachmentWords`.

- The words of every language apply at once, not only the interface
  language's: a user types the word they think of, and a message is written in
  its own language. The palette also searches each command's title in every
  language, which covers most of the old keywords, since they were mostly the
  other language's title.
- The lists sit in the message file rather than a file of their own, so a
  translator has one file per language and key parity tells them what is
  missing. The cost is two kinds of entry that are lists among sentences;
  `bundles.test.ts` checks that they are, and TRANSLATING.md says so.
- The translation lint skips the message directory. A language that shares
  letters with Czech needed a whitelist entry before it could be added.
- `command.switchLanguageTo` keeps one title per language in every file, since
  Czech declines the name of the language, and `check:i18n` requires one for
  every language.

**Revisit when** a language needs matching a word list cannot express (a
script written without spaces between words, as Chinese or Japanese), or the
message files come to hold more kinds of data than these two lists.

### A sent message names no computer

_Decided 2026-11-28_ by the maintainer, on finding that every message sent
carried the name of the computer it was sent from (IMAP/SMTP audit B1-29).

Angus Mail takes the computer's name from `InetAddress.getLocalHost()` for
three things a session does not set: the name in `EHLO`, the part after the
`@` of the `Message-ID` it mints, and, with the Windows account name before
the `@`, the `MAIL FROM` of a message that has neither `From` nor `Sender`
(B1-30, found by the pass over B1-29's fix). The backend now sets all three.
`SmtpTransportFactory` gives `mail.smtp.localhost` as `[127.0.0.1]` and
`mail.from` as the account's address, and every message the backend writes is
an `OutgoingMimeMessage`, whose `Message-ID` is a random UUID under
`voxrox.org`, the form a draft's identity already had.

- A loopback address literal rather than the computer's own address: a
  desktop has no name that resolves, so RFC 5321 4.1.4 asks for a literal
  anyway, and the computer's address on its own network would trade one
  identifier for another. The server learns nothing from it it does not
  already have, since it sees the connection's address, and RFC 5321 forbids
  refusing mail because the literal does not match that address.
- `voxrox.org` rather than the sender's domain: one form for drafts and sends,
  and a `Message-ID` that names the application rather than the person or the
  computer. The sender's domain would hide the application too; nobody has
  asked for that.
- The account's address as the envelope fallback rather than refusing to
  send a draft with no sender: every message the backend builds already
  gives that address as `From`, and so as `MAIL FROM`, so the server learns
  nothing new from it, and a draft another client stored that way still goes
  out as it was written. It is not always the name the server authenticated,
  since a password account signs in with its username. A message that has a
  `From` keeps it as `MAIL FROM`, as before.
- Not covered: the address the server sees. That is the network's, as for
  every mail client, and not the application's to hide.

**Revisit when** a server refuses `EHLO [127.0.0.1]`, or a user asks that a
sent message not name the application.

### A server that files sent mail itself gets no copy from the app

_Decided 2026-12-20_ by the maintainer, on a message sent from an Outlook.com
account that showed up in Sent twice (#1145).

After a send the backend appended its own copy to the account's Sent folder,
for every account. Gmail and Exchange Online file every message submitted over
SMTP into Sent themselves, so the backend now appends a copy only where the
servers do not: `MailProviderCatalog` marks Google and Microsoft with
`filesSentCopy`, and `SmtpMessageService` asks before each send, a new
message's and an untouched draft's.

- Per provider rather than a look into Sent after the send: Exchange Online
  replaces the `Message-ID` of a submitted message with one of its own and
  keeps ours in `X-Microsoft-Original-Message-ID`, so a search for ours finds
  nothing on exactly the server that needed it, and a search for the newest
  message races the server's own filing.
- Gmail as well, though it collapses an appended copy into its own by
  `Message-ID` (measured 2026-07-14, which is why the append ran for every
  account until now): there the append uploaded the whole message again,
  attachments included, for nothing.
- Seznam keeps the append, since it files nothing itself (measured
  2026-12-19). So does an account with its own server settings, and a provider
  row the catalog does not list: a server nobody has measured is better shown
  twice in Sent than not at all, which is the other way to be wrong.
- For Exchange the server's copy is the right one as well: it carries the
  `Message-ID` the recipient got, so a reply threads with it, where the
  appended copy carried one nobody had.
- Measured 2026-12-20 in the dev app with the change, a new message and an
  untouched draft from each of Outlook.com and Gmail and a new message from
  Seznam: one copy in Sent each time, and the draft gone from Drafts. The
  Seznam recipient of the Outlook.com messages got the `Message-ID` of
  Exchange's copy in Sent, not ours; Gmail and Seznam keep ours. Gmail would
  collapse an appended copy anyway, so its result shows that nothing is lost;
  that the append is left out is shown by Outlook.com, which takes the same
  route.
- Asked before the send, so a failure to find out fails the send before
  anything goes out, rather than choosing between a duplicate and no copy
  after one.

**Revisit when** a provider joins the catalog (measure whether its server files
sent mail before setting the flag), a Gmail or Microsoft account shows a sent
message missing from Sent, or a user with their own server settings reports
duplicates, which would call for a setting per account.

### Signed mail is labelled, not verified

_Decided 2026-12-08_ by the maintainer, after weighing OpenPGP and S/MIME
support for the app.

A message signed or encrypted in S/MIME or OpenPGP is recognized from its MIME
structure and said to be so; the app verifies no signature and decrypts
nothing. A signed message reads as before, with a sentence in its header that
it is signed and that the app does not verify the signature, and its signature
(`smime.p7s`, `OpenPGP_signature.asc`) is no longer listed as an attachment or
counted for the paperclip. An encrypted one shows a sentence where the body
would be, saying that the app cannot open it; its encrypted part stays an
attachment, so it can be saved and opened elsewhere.
`MimePartExtractor.protectionOf` reads the kind, the sync stores it in
`message_protection` (V4) and `MailDetailResponse.protection` carries it.

- Labelled rather than left alone: the signature showed as a file nobody could
  use, with a paperclip on a message that had nothing attached, and an
  encrypted message as an empty one. S/MIME matters here more than OpenPGP:
  Czech authorities and companies sign mail with qualified certificates
  (PostSignum, I.CA).
- Not verified: a verdict worth showing needs the certificate chain checked
  against trust anchors and revocation checked online (OCSP or CRL), which is
  a new connection out of the app and a change to `PRIVACY.md`, plus a new
  security boundary with its own audit, and a state like "valid signature, key
  not trusted" that a screen reader must be able to say plainly. The sentence
  therefore says the signature is not checked, and sits after the date rather
  than by the sender, where it would read as a vouch for who sent it.
- Not decrypted: search would either miss an encrypted message or store its
  decrypted text in a database that is not encrypted at rest ("The mail
  database is not encrypted at rest"), autosaved drafts would go to the server
  in clear unless they were encrypted too, and finding keys (WKD, keyservers)
  is egress of its own. The users the app is for rarely receive encrypted mail;
  those who do mostly have Thunderbird.
- Only the top level counts as signed. A signed message forwarded as an
  attachment, or a signed part a mailing list wrapped with its footer, does not
  label the message, though a signature part is left out of the attachments at
  any depth.

**Revisit when** someone asks for signatures to be verified (S/MIME first:
the qualified certificates above), or for encrypted mail to be readable.

### A draft whose text the app cannot show is not opened for editing

_Decided 2026-12-08_ by the maintainer, on the fix proposed for #1100
(content-rendering audit F6).

A message of the Drafts folder opens in the composer. When the app cannot show
its text, because the draft is encrypted (as a client that stores drafts
encrypted, Thunderbird among them, leaves it) or its text is over the 8 MiB
cap, the composer opens no form. It says that the draft cannot be edited here
and stays on the server unchanged, and gives the server's sentence on why. The
content endpoint marks that sentence `bodyWithheld`, and the composer reads
the flag, never the text.

- Not opened with the sentence as its body, as it was: the first autosave
  replaced the draft on the server with the app's sentence, and a send carried
  it to the recipients.
- Not opened with an empty body and a notice either, the other path #1100
  offered: the first edit's autosave replaces the draft just the same, now with
  nothing, so an encrypted draft its author meant to finish in the client that
  wrote it is gone, and so is a text the app never read. Whatever the app writes
  over a draft must be something it has read.
- Deleting the draft stays where it is, in the Drafts list.
- The same holds for a draft a part of whose text the app left out as too large
  or damaged, or shows only in its plain form (2026-12-28, #1258), and for one
  with an embedded picture left out that is not among its files (#1260). The content
  endpoint marks it `bodyIncomplete`. A body stored before that release carries
  no mark, and such a draft still opens.

**Revisit when** the app can decrypt a draft or read a body over the cap
("Signed mail is labelled, not verified"); a draft it can then show opens as
any other.

### The webview builds its accessibility tree from the start

_Decided 2026-12-21_ by the maintainer, on the fix heard for #1167.

The shell starts WebView2 with `--force-renderer-accessibility`
(`webview_browser_args` in
[lib.rs](../frontend/src-tauri/src/lib.rs)). Without it, Chromium builds the
page's accessibility tree only once an assistive technology answers the alert
event the webview fires on start. On a start from the installer's finish page,
NVDA looked at the window before that and held the start screen's document
without the tree, reading its address. When the start landed focus on the Inbox
heading, NVDA met the document again as a new one and announced the landing
twice: on the focus, and again when it had finished reading the document. The
app sent one focus event and nothing after it; a passive recorder of the
window's accessibility events showed that. With the switch, the same start
reads the document without its address and the landing once.

- Not left to NVDA or WebView2: the gap is theirs, but the user who hears the
  start twice is ours, and the switch closes it for every screen reader.
- Not only when a screen reader is running at start (Windows'
  `SPI_GETSCREENREADER`), though that would spare the users without one: the
  check adds a Windows API call to the shell for a cost nobody has measured.

**Revisit when** keeping the tree current shows up as a cost for users without
an assistive technology (then: the switch only while `SPI_GETSCREENREADER` is
set), or when WebView2 builds the tree before the first answer by itself.

## Release process

### The release runbook holds steps; the reasons for them live here

**Decided 2026-11-11** (maintainer, #901).
[RELEASE_PROCESS.md](RELEASE_PROCESS.md) says what to do, in order, with the
commands. It does not say why. Why a rule exists is an entry in this section,
how the channels behave is OPERATIONS "Release channels", and what a section
checks is [RELEASE_CHECKLIST.md](../backend/RELEASE_CHECKLIST.md).

Why: the maintainer found the process hard to follow. The runbook had grown to
412 lines, and the history and reasoning of each rule sat beside its step,
mostly a second copy of an entry here. Its steps and the checklist's sections
were so interleaved that it opened with a paragraph on how to read "§"
against "step", and it gave verifying the candidate a step of its own,
because, in its own words, the two documents interleaved there and neither
said so.

Four reasons the runbook held and no entry did, kept here:

- **Tag first, then build from the tag.** A GitHub draft creates its tag only
  when it is published, from its `target_commitish`, and the draft of
  2026-06-17 held `main` there. Publishing it would have tagged whatever `main`
  was at that moment, not the commit its installer was built from, and a
  published tag cannot move. Windows Signed Release now refuses a tag that
  does not exist on origin, names another commit, is not on `main` or has no
  green CI run.
- **§9 on the sheet is the approval record, not the release page**, whose body
  can be edited after publishing without a trace. Merging the pull request
  that writes §9 is the approval.
- **The release notes live in `docs/release-notes/`, and the draft body is a
  copy.** Until 2026-09-13 the body was the only copy. A re-tag that deleted
  the draft had to save the text outside the repository first, and nothing
  reviewed it. `npm run release:status` compares the two.
- **The changelog section is cut before §9 exists.** Its known issues are
  provisional and are reconciled with §9 before approval. The section is
  grouped by artifact for a reader who was not there, and it stays the record
  when the release page is edited.

**Revisit when:** a release goes wrong because a step was followed without its
reason at hand.

### Everything ships through beta

**Decided 2026-08-28.** Every change ships first as a beta and is promoted to
stable after testing. **A beta is not a parking place for unfinished work** —
it carries finished features that have passed the developers' testing, and it
only means a wider circle of users.

Why it belongs here and not only in the runbook: it **voids the finding "the
beta guard rejects a legitimate stable hotfix"**. In this model the need to
ship a stable patch such as `0.2.1` next to a running beta `0.3.0-beta.1` never
arises, because `0.3.0` is releasable by definition. A candidate older than the
current beta manifest is therefore not a legitimate state, and a red
`beta-channel.yml` is the right signal, not noise.

The cost: a fix reaches stable users only after a beta cycle. Accepted for the
closed beta. The escape route for a fix that cannot wait is in
[OPERATIONS.md](../backend/OPERATIONS.md) "The release model", including that
beta testers then do not get the fix until the next beta.

**The one exception was the first ship, `v0.1.0`, straight to stable**
(decided 2026-09-09). There was no second audience to protect: the closed beta
was the whole audience. And a prerelease tag would have left the stable channel
empty, since the `releases/latest` redirect skips prereleases, while `stable`
is every installation's default channel; the startup check on a channel with
no manifest fails silently, by design, so a tester who never switched channels
would never have been told of an update. The "beta" label was carried by the
status badge on voxrox.org and the release title instead. It does not repeat:
from the release after `v0.1.0` on there is a stable channel to protect.

**Revisit when:** the beta opens to a larger audience, where the delay of a
stable fix stops being acceptable.

### A beta's sheet takes no manual section; the promotion carries them from the beta

**Decided 2026-11-10** (maintainer, #892), **revised 2026-11-11** (maintainer,
#899). A beta candidate runs what a machine checks: §0–§2 of
[RELEASE_CHECKLIST.md](../backend/RELEASE_CHECKLIST.md), the signed build,
Release Candidate Smoke with its update job, §8a, §8b, §9, and Release Channel
Check after publishing. Its sheet ticks none of the sections done by hand on
the installed candidate, §3 to §8. The maintainer takes those during
development and at the latest on the beta, once it is published.

The stable candidate that promotes the beta does not take them again. Each
section **carries from the beta**: `npm run release:status` compares the
section's inputs, the same table and the same comparison as the carry rule,
between the beta's sheet and the candidate's, and only what moved since the
beta, which no tester had, is taken by hand on the installed candidate. When
the installer is the beta's code under a new version, as it is for a
promotion, nothing is. The record of a carried section is the beta's sheet and
the `Heard by the maintainer: …` and `Accepted by the maintainer: …` notes on
the pull requests it shipped. The
machine half still runs on the stable candidate as on every candidate,
including the update smoke from the previous stable release. A stable
candidate with no beta of its version, which only `v0.1.0` has been, carries
from the last sheet that ticked each section as before. The updater taken by
hand stays tied to the beta: from an installation of the previous beta on the
beta channel, once the beta is published, and only when it does not carry
(§3b since #895, the next entry). It never carries from the beta, which proves
nothing about the updater by existing.

Why: the manual half is about half a day, and four betas were cut
between 2026-11-01 and 2026-11-10. The carry rule seldom spared any of it,
because §5 rests on the whole UI. The rule was already being worked around:
the 0.2.0-beta.3 sheet took §3a, §4, §5 and §7 after publishing, on the
installation the updater had taken to it, and said so in its §9. A beta reaches
only testers who chose the beta channel in Settings → About; a defect found
there is fixed by the next beta, not repaired in a stable release. What a
roll-forward cannot undo is guarded by the machine on every candidate, beta
included: the update over a running installation and the files it leaves, the
signing key and the manifest, and the frozen V1 migration
(`FlywayBaselineChecksumTest`).

What a beta's sheet still records is what nobody has seen or heard yet, such
as a screen-reader pass that needs an installed build. A pull request's "Not
verified" note says what its author could not check, and an agent cannot
listen with a screen reader, so the note alone is not that list: the
maintainer's own pass during development counts, and is written on the pull
request as `Heard by the maintainer: …` so that a release does not ask for it
again. Only what neither covered is taken by hand: on the beta once it is
published, or at the latest on the installed stable candidate before it is
published. Revised 2026-11-10 (#894): the
0.2.0-beta.4 cut had listed six pull requests' passes as unheard from their
notes alone, and the maintainer had heard every one of them during
development.

Revised 2026-11-19 (#960): a "Not verified" note is also answered by
`Accepted by the maintainer: …`, written when the maintainer does not take the
check and accepts what stands in for it, named in the note with its date: a
check an agent session took at the maintainer's request, as the screenshots of
#943's underlined links in Microsoft Edge, or the automated evidence of a check
the maintainer has no means to take, as a sign-in with a Gmail app password
(#919, #921) or a mail server that sends a leaf-only Let's Encrypt chain
(#952). Why: only the maintainer's own pass counted, so those had no way out
of §9 but to be taken by hand before the promotion, which nobody here could
do; the 0.2.1-beta.1 sheet listed all four. The note keeps the decision on the
pull request, where the release reads the others.

In the same change, a section's inputs that moved only in comments and layout
no longer count as moved, read the way `check:audits` reads audit drift ("A
change only in comments is not audit drift" below).

Why the revision of 2026-11-11: as first written, the promotion took the manual
sections "once, under the carry rule", and the carry rule compares against the
last sheet that ticked each section. No beta ticks one, by this same decision,
so the comparison reached back past every beta since: on the `v0.2.0`
promotion `release:status` reported every section as re-take against the
2026-11-03 sheet of 0.2.0-beta.3, the last cut before #892. That is the half day the decision set out to save, moved to
a candidate whose installer is the beta's code under a new version number.
The maintainer had taken the passes during development and on 0.2.0-beta.4,
and the 2026-11-11 sheet ticked §3 to §8 as carried by the maintainer's
decision, with a finding saying the table could not see where the passes were
taken (#898). The next promotion would have met the same mismatch. What a
version number can change, the new pair of versions, the installer over a
running installation, the manifest and its signature, the machine checks on
every candidate.

**Revisit when:** a beta ships a defect that a manual section would have
caught and that a roll-forward cannot undo (lost or damaged mail, an update
that does not arrive), or when the beta grows beyond the closed beta of about
45 testers, for example once Google sign-in leaves its tester list (#838). For
the revision: a stable release ships a defect in a by-hand item that a pass on
the installed stable candidate would have caught and the beta's testers did
not meet, or the beta cycle grows so short that the beta's testers stop being
a check on the build the promotion ships. For the revision of 2026-11-19: a
release ships a defect in an item that an `Accepted by the maintainer: …` note
let through without a live check.

### The updater is taken by hand only when it changed

**Decided 2026-11-10** (maintainer, #895). The check that an installed release
takes the next one through its updater, finds it on the channel, downloads it,
accepts its signature and hands over to the installer, is
[RELEASE_CHECKLIST.md](../backend/RELEASE_CHECKLIST.md) §3b. It carries like
the manual sections: it is re-taken only when its row moved since the last
sheet that ticked it, that is the updater's configuration in
`tauri.conf.json`, `tauri-plugin-updater` in `Cargo.lock`, or the update code
in `lib.rs`, `updates.ts` and `updateChannel.ts`. Two re-takes the row cannot
compute are stated on the sheet line: a rotation of the signing key, which
lives in the release environment, and the release after a change to the update
code, the first that the new code updates into.

Why: it was asked of every beta, and the maintainer took it as a matter of
course by updating their own installation; what it cost was a record after
each publish. The key it exists to prove changed once, in #829, and was proven
by the update from 0.2.0-beta.2 to 0.2.0-beta.3 (#836). Between changes,
every candidate is still held by the machine to what the hand check would
see break: the build verifies the installer's signature against the shipped
pubkey, Release Candidate Smoke runs the installer over a running
installation, and Release Channel Check fetches the manifest through the
channel and checks the version and the signature it names. The update from
0.2.0-beta.3 to 0.2.0-beta.4 on 2026-11-10 is §3b's first tick.

**Revisit when:** an update through an unchanged updater fails in the field,
or the signing key moves somewhere the release environment does not hold it.

### A manual section carries for 90 days at most, and its libraries are inputs

**Decided 2026-11-11** (maintainer). Two limits on the carry rule of
[RELEASE_CHECKLIST.md](../backend/RELEASE_CHECKLIST.md) (appendix, "A manual
section carries when what it rests on has not moved"):

- **No section carries from a sheet more than 90 days older than the current
  one**, whatever its inputs did. `npm run release:status` reports such a
  section as re-take and says why.
- **The libraries a section's by-hand items rest on are inputs**, read as one
  version each rather than as the whole manifest: `tauri`, `wry` and
  `webview2-com` from `Cargo.lock` for §3, §5 and §6, the plugins a section
  exercises, `@tauri-apps/api`, and from `backend/pom.xml` the Spring Boot
  parent for §4, §5, §6 and §8 with the `jsoup`, `commonmark` and
  `sqlite-jdbc` properties where they reach.

Why: the rule compares paths in the repository, and two kinds of change moved
none of them. A library update edits a manifest, and until this no row named
`backend/pom.xml` at all, nor any audit's `Code paths` ("Dependency manifests
are not part of an audit's `Code paths`" below), nor any Tauri crate but the
updater plugin; a Spring Boot or Tauri update therefore carried every section
it could break. And what the sections rest on outside the repository (the
WebView2 runtime, Windows, NVDA and JAWS, Gmail and Outlook) moves with no
commit at all. Impact analysis is normally paired with a periodic full pass
for that second reason. Reading one version per library, not the manifest,
keeps the noise that decision measured out: in the 90 days before this one the
Spring Boot parent took three values and `tauri` with `wry` six, against
manifests that changed every few days. The 90 days are those of the audit
acknowledgement cap in `docs/audit-freshness.json`.

**Revisit when:** a section re-taken only for its age finds nothing over
several stable releases, which would make the limit ceremony; or a library
outside the rows breaks a by-hand item after its section carried.

### The release after v0.1.0 is 0.2.0: the number follows the content

**Decided 2026-10-20** as `0.1.1`, because everything since v0.1.0 had been
fixes — a patch by SemVer — and a minor was to come with the first new
feature. **Revised 2026-10-26 to `0.2.0`** (maintainer): #797 brought the first
new feature (Ctrl+Shift+A for an attachment, the total attachment size against
the limit, skipping the same file twice) and was wanted in `main` right away.
The release model forbids only a stable patch next to a running beta of a newer
version, and none was running. **The beta step applies here too**
(`0.2.0-beta.N`, then promotion). Its weak spot: the beta channel reaches only
testers who switched to it in Settings → About; the default is `stable`.

### A release candidate is a tag, not a commit on `main`

**Decided 2026-09-09.** Evidence for §0/§1/§2 written against a branch commit
goes stale at the first merge — exactly what happened to the sheet for
`9c51d9d`, several commits behind on the same day. A tag is immutable, so
nothing later can invalidate a ticked item.

**A merge freeze is rejected:** it cannot be enforced and fails silently, while
a tag gives the same for free. One window cannot be closed this way, because
the process itself needs it — §0/§1/§2 run before the version bump and the
changelog cut, and the tag comes after them. That window is kept to minutes.

**A written rule "a docs-only commit does not void §1" is rejected too.** It had
been applied once by hand (a §1 note of 2026-06-26, "code unchanged since
3210e1a — only docs commits since"), so it would promote a human judgement to a
claim nothing recomputes. If a gate against a moving `main` is ever needed, it
should be **computed**: compare the git object ids of the paths §1 rests on, as
`check:audits` does for audits.

**Revisit when:** releases stop going through a tag.

### The overnight run (§8.2) is not a manual gate before publishing

**Decided 2026-09-13.** A manual overnight run before every publish is unusual,
and this one never happened: it delayed publishing by a night for what its
length buys according to [RELEASE_CHECKLIST.md](../backend/RELEASE_CHECKLIST.md)
§8.2 — the machine's daily cycle (sleep, a network change, token expiry), not
the app's timers. The replacement is a deterministic test for each of those and
a scheduled accelerated soak against GreenMail (`soak.yml`); the daily cycle on
real machines is watched by the beta through diagnostic dumps. For v0.1.0 §8.2
did not run and went into §9 as an accepted risk.

**Revisit when:** beta dumps find bugs the overnight run would have caught and
the automation did not.

### The closed beta: Google stays in Testing, without CASA

**Decided 2026-06-25** for v0.1.0: the Google project stays in Testing (at most
100 test users) without CASA verification. **No trigger for starting CASA is
set** (closes #170 finding 2, decided 2026-08-13): the beta stays at its stated
ceiling of ~45 testers, under half the cap, so it does not hit the limit, and a
number fixed in advance would guard a situation that does not occur.

The cap is **100**, not 50 — checked in
[Google's documentation](https://support.google.com/cloud/answer/15549945) on
2026-08-13, since the decision rests on that number. The quota is **consumed by
adding a tester and not returned by removing one**, so rotating people thins
the reserve even without growth — hence the ceiling at half the cap, not at 90.
The second limit of the Testing mode stays known and accepted: a tester's
consent and refresh token expire 7 days after the grant. Publishing the app and
CASA are tracked in #838.

**Revisit when:** the beta ceiling is to rise above ~70 testers. CASA takes
weeks and costs money, so it must not start only when the limit is hit.

### The Windows installer has no Authenticode signature

**Decided 2026-07-18** (closes #170 finding 5): a paid code-signing certificate
is not justified for an open-source project. The repo has no
`WINDOWS_CERTIFICATE_BASE64` secret, and `windows-signed-release.yml` packages
the installer unsigned by design. The updater is covered by an independent
Ed25519 `.sig`; a first install shows SmartScreen's "Unknown publisher" and is
verified by hand through the Sigstore attestation and the `.sha256` (procedure
in [END_USER_README.md](../frontend/END_USER_README.md)). Recorded as AR-4 in
[SECURITY_THREAT_MODEL.md](../SECURITY_THREAT_MODEL.md).

The upgrade path: SignPath Foundation (free for open source, readiness in
[CODE_SIGNING_POLICY.md](../CODE_SIGNING_POLICY.md), the application tracked in
#837), Azure Trusted Signing, or an OV certificate once a legal
entity exists. **The signing workflow picks up only a PFX certificate**
(`WINDOWS_CERTIFICATE_*`). SignPath and Trusted Signing sign through their own
action without a PFX, so the workflow needs two signing steps — the sidecar
before the bundle, the installer after it — and the updater `.sig` must be
computed from the signed installer.

### The backend ships without a JEP 483 AOT class cache

**Decided 2026-11-08** (closes #839). Release builds stopped shipping the cache
on 2026-11-01 (#819): on JDK 25 a cache trained on the build machine stops the
backend from starting on any other machine (JDK-8376576, fixed in JDK 28 with
no JDK 25 update). #839 was to bring it back once the runtime had the fix. It
does not come back, even then.

The reason the cache was built has gone. It cut the start of the executable
jar from 4.1 s to 3.0 s, and the extracted layout that #819 moved to reaches
ready in about 2.7 s without one, on the same desktop machine
([PERFORMANCE_BASELINE.md](../backend/PERFORMANCE_BASELINE.md), 2026-10-17
and 2026-11-01). What a cache would add on top of the extracted layout was not
measured. Against that unmeasured gain stand known costs: a cache file of about
130 MB in the installation and in the installer every update downloads; a
training step in packaging, with file times rounded to the installer's two
seconds and checks that the cache maps; and two failures in two releases that
no green check caught — the 0.1.0 cache never mapped on an installation
(#756), and the first `0.2.0-beta.1` candidate's broke the start everywhere
but the build machine. The fix itself is in JDK 28, which is not an LTS
release, and moving the runtime off JDK 25 for it is not worth it.

What stays: `backend/scripts/generate-aot-cache-windows.ps1`, for measuring
against the system JDK, and `AotTrainingExitListener`, because packaging's
start check uses it to end its run once the backend is ready. What bringing the
cache back would take is in [OPERATIONS.md](../backend/OPERATIONS.md) "JEP 483
AOT class cache".

**Revisit when:** the start is reported as slow and the runtime the sidecar
ships has the JDK-8376576 fix, whether from a JDK 25 update or a move to a
later JDK for reasons of its own. Then measure the extracted layout with and
without a cache on one machine before building anything.

### A local `tauri:build` may go ahead over a stale sidecar, loudly

**Decided 2026-11-09** (#879). `npm run tauri:build` checks the sidecar before
it builds, through the function `npm run tauri:dev` uses (`requireUsableSidecar`
in `frontend/scripts/lib/sidecar-staleness.mjs`), and honours the same opt-out
by the same rule: `MAIL_ALLOW_STALE_SIDECAR=1` waves through a sidecar packaged
from other backend sources, never a missing sidecar or a misnamed launcher.

An installer is not a dev run. It outlives the shell it was built in, and a
mismatched pair inside it surfaces far from the cause, as a list that never
loads. The opt-out is honoured anyway. No installer that reaches a user is
built locally: `windows-signed-release.yml` packages and syncs the sidecar
from the checkout it builds, a few steps before the build, so the digest
matches there and the variable has nothing to do, and §3a of
[RELEASE_CHECKLIST.md](../backend/RELEASE_CHECKLIST.md) refuses a locally
assembled installer. A local one is built to try the installer, the updater or
the shell, where a backend carrying an unrelated edit is the same tradeoff it
is in a dev run. And refusing would not stop such a build, only move it to
`npm run tauri -- build`, which checks nothing. The opt-out costs noise
instead: the whole report before the build, and a warning after it, where the
build's own output has scrolled the first one away.

**Revisit when:** a locally built installer is handed to anyone but the person
who built it, or the release workflow stops packaging the sidecar in the job
that builds the installer. Then the build refuses the opt-out, at least where
`CI` is set.

### The Cargo license list counts what the build compiles, procedural macros included

**Decided 2026-11-03** (#846). `frontend/src-tauri/THIRD_PARTY_LICENSES.md`
and the Cargo part of the bundled `NOTICE.txt` list the crates
`cargo tree --target x86_64-pc-windows-msvc -e normal` shows: what the Windows
build compiles. Two other boundaries were measured on the lockfile of #844 and
rejected:

- **`cargo metadata`'s resolve graph, 303 crates**, which the list used
  before. It is the dependency resolver's graph, not the feature resolver's:
  it keeps an optional crate that a feature names weakly (`dep?/feature`), and
  its features are unified across platforms. 28 of the crates it listed are
  compiled by no build. Listing them was harmless, but it made the list's own
  header untrue.
- **Only what links into `voxrox-mail.exe`, 202 crates**
  (`-e normal,no-proc-macro`). Procedural macros and what they use run inside
  rustc and are not linked, but the code they generate is compiled into the
  binary — `serde_derive`, `thiserror-impl`, `tauri-macros` and what
  `tauri-codegen` writes. Whether that code carries the macro's license is a
  legal question, and leaving the crates out would answer it by omission. It
  would also drop four MPL-2.0 crates (`cssparser`, `cssparser-macros`,
  `selectors`, `dtoa-short`) and two license groups. Listing more than ships
  costs nothing; listing less is the omission a notice exists to prevent.

Two established tools were measured against it and not adopted:

- **cargo-about** 0.9.3, the usual generator of Rust license notices, with
  `targets` and `ignore-build-dependencies` / `ignore-dev-dependencies`. Its
  graph library, krates, re-resolves features and drops the 28 crates too, but
  it listed 273: `indexmap` 1.9.3 and `hashbrown` 0.12.3 are missing although
  the build compiles them. They sit under `schemars` 0.8 in the copy of
  `tauri-utils` that `tauri-codegen` runs, and the feature that pulls them in
  comes from `tauri-build`, a build dependency. Cargo builds that host-side
  copy once for both, while cargo-about drops the build edge before it
  resolves features. Its strength is attribution: it prints each crate's own
  license file, copyright line included, which it found for 240 crates. For
  33 others, every `windows*` and `webview2-com` crate and the six Tauri
  plugins among them, it printed the canonical text with a literal
  `<year> <copyright holders>`, although those crates ship a license file
  naming the holder. Neither its online mode nor a lower `--threshold`
  changed that, so it would need a hand-kept `clarify` entry per such crate.
  It also has no CycloneDX output, so it would be a second source beside the
  SBOM.
- **cargo-auditable**, which embeds the dependency list in the binary for
  `cargo audit bin`, Trivy, Grype and Syft. It records no licenses, and on
  stable it reads `cargo metadata`, so it over-lists the same way; its own
  schema says so. Precise data needs Cargo's unstable `-Z sbom`. It would also
  change the signed release build. It answers a vulnerability-scanning
  question, not this one.

The Cargo SBOM stays wider on purpose. cargo-cyclonedx is given `--target`,
keeps the build-script crates and marks them with the CycloneDX scope
`excluded`, which `generate-bundled-notice.mjs` honours. The 28 crates it
still marks `required` are its open issue
<https://github.com/CycloneDX/cyclonedx-rust-cargo/issues/766>, and the NOTICE
filters them out against `cargo tree`, as it already narrows the Maven SBOM to
the shipped jar.

**Revisit when:** a cargo-cyclonedx release fixes #766 there (then the NOTICE
filter against `cargo tree` goes, and the SBOM's scope alone narrows it); a
legal review says crates used only at build time need no notice (then
`no-proc-macro`); Cargo's SBOM output is stable (then cargo-auditable or
Cargo's own data is the precise source); or the shell ships for a second
target (then the list is the union of each target's `cargo tree`).

### Dependency manifests are not part of an audit's `Code paths`

**Decided 2026-08-31** while analysing the jsoup 1.23.2 bump (#349). The blind
spot is real: `check:audits` compares the object ids of the files under
`Code paths`, and neither `backend/pom.xml` nor `frontend/package.json` is
among them, so a library bump can change the behaviour of an audited component
while the gate stays green. With #349 it happened literally — jsoup is the
parser under `HtmlSanitizer.java`, which is a code path, while that file itself
did not change.

**Adding the manifests does not work, and that is measured:** in the 90 days
before the decision `backend/pom.xml` changed 20 times and
`frontend/package.json` 32 times, against a ledger cap of 8 entries in 90
days. The ledger would overflow in about five weeks, and the only way out of a
full ledger is re-verifying the whole audit — the gate would produce ceremony,
not attention. **The layer below it was strengthened instead:**
`HtmlSanitizerMalformedInputTest` asserts the security invariant over a corpus
of malformed markup, so a change in the parser's behaviour fails a test with a
diff in the log rather than a gate asking for thought. A cheaper shape, should
it be built after all: an `audit → artifacts` allowlist inside
`frontend/scripts/check-audit-freshness.mjs`, not the whole manifest; for jsoup
that comes to two events a quarter.

**Revisit when:** other audits turn out to rest on a library's behaviour as
directly as the content-rendering audit rests on jsoup. The OAuth audit (on
Spring Security) and the IMAP/SMTP audit (on jakarta.mail) do not: their claims
target our configuration, which tests cover directly.

### A change only in comments is not audit drift

**Decided 2026-11-08** (#867). `check:audits` does not count a path as drifted
when every file that changed under it differs from the reviewed state only in
comments and layout, as `frontend/scripts/lib/comment-only.mjs` reads it: Java
with a lexer, TypeScript and JavaScript with the TypeScript parser and printer,
`.properties` line by line. Before this, a javadoc sentence cost a dated
acknowledgement and counted against the caps like a code change. Three of the
twenty acknowledgements standing on the day were that. Replaying `main` from
2026-08-09 to 2026-11-08, 22 of 374 changes to a current `Code paths` entry
were comment-only, all of them in Java.

The library errs one way only. Anything it cannot read exactly counts as
drift: Svelte, Rust, YAML, HTML and JSON, a file added or deleted, a Java file
with a unicode escape that javac decodes into a quote, slash or line break, a
TypeScript file that does not parse or carries a compiler pragma. The scanner
in `frontend/scripts/lib/source-text.mjs` is not used, because it errs the
other way: it reads the `//` inside a regex literal as a comment.

YAML is left out on purpose. The release workflow's header comment cost one
acknowledgement in three months (#847, one of its 11 changes), and telling a
YAML comment from a `#` line inside a `run: |` block takes a YAML parser,
which `frontend/` has only as a transitive dependency.

**Revisit when:** comment-only changes in a language compared byte for byte
keep costing acknowledgements (then add that language with a parser, not a
scanner); or an audit's verdict turns out to rest on what a comment says
rather than on the code.

### A release version bump is not audit drift

**Decided 2026-11-12** (maintainer, #905). `check:audits` does not count a
`Code paths` entry as drifted when it names a JSON file whose text changed
only in the value of its top-level `version`, as
`frontend/scripts/lib/version-only.mjs` reads it: the new text must be the old
one with that single value replaced, byte for byte. The green run names such a
path apart from the comment edits, and the baseline does not move.

Why: `npm run bump:version` writes the version of
`frontend/src-tauri/tauri.conf.json`, which the updater audit claims, so every
release cost that audit an acknowledgement. Two of the four standing on the
day were exactly that, each arguing again that no claim rests on the value:
the signed build compares the tag with it, the update prompt pins the version
it names, and the channels order releases by it. Five releases between
2026-11-01 and 2026-11-11 would have spent five of the cap's eight on a
sentence, and an acknowledgement written by rote is the habit the cap exists
to break.

Narrowing the audit's `Code paths` to the keys that matter was the other way,
and `release:status` already compares inputs by JSON key. It was not taken:
which keys of `tauri.conf.json` the updater rests on is the audit's own claim,
and a narrower scope stops the gate from seeing a key nobody thought to list.
The version rule takes one value out and leaves the rest of the file watched.

**Revisit when:** an audit's verdict comes to rest on the version value
itself, or `bump:version` starts writing a second value into an audited file
(then that is drift until a rule says otherwise).

### Dependency install scripts are denied

**Decided 2026-11-03** (#847). In `frontend/`, an install runs a dependency's
install script (`preinstall`, `install`, `postinstall`) only if `allowScripts`
in `frontend/package.json` allows it, and `strict-allow-scripts=true` in
`frontend/.npmrc` fails the install on a script `allowScripts` does not name.
Install scripts are how the npm worms of 2025 spread: they run by themselves at
install time, on a developer's machine and in CI, for any package in the tree,
one that nothing imports included, before anyone has read the new version.
Deny by default with an allowlist is what pnpm 10 and Bun already do, and where
npm says it is going: in npm 11.20 the field is advisory, and a later release is
to block unreviewed scripts.

Measured on npm 11.20 (2026-11-03):

- Without `strict-allow-scripts`, a script `allowScripts` does not name still
  runs and npm only warns, so the field alone stops nothing new.
- A `false` entry skips the script, although npm's own `deny-scripts`
  documentation says deny entries take effect only in a later release.
- The project's own `prepare` (`svelte-kit sync`) still runs, unlike under
  `--ignore-scripts`.
- `--ignore-scripts` skips the check as well as the scripts, so the release
  workflow's publish job, which installs that way, is not affected. A
  lockfile-only install without it is checked.

Both packages with an install script at the time are denied: `es5-ext`, whose
`postinstall` prints a notice, and `esbuild`, whose `postinstall` checks the
binary that its platform package already provides. With it denied, esbuild's
API, its CLI and `npm run build` work. Denies are name-only (`npm deny-scripts`
writes them that way), so a version bump needs no new entry.

**When an install fails with `ESTRICTALLOWSCRIPTS`:** a dependency, usually
one a bump brought in, has an install script, and on a dependabot PR the
maintainer resolves it with a commit on that PR. Read the script, then run
`npm deny-scripts <pkg>` if the package works without it (most do: the script
builds or fetches what a prebuilt package already carries) or
`npm approve-scripts <pkg>` if it does not. An approval is pinned to the
version, so the next bump of that package asks again.
`--dangerously-allow-all-scripts` is not a way through.

What it does not cover: a compromised package's code still runs wherever the
build or the tests import it (vite and its plugins, vitest), and Maven plugins
and crate build scripts run as before. It closes the path that needs nothing to
import the package. The next entry narrows the other path for the updates
dependabot proposes.

**Revisit when:** npm blocks unnamed scripts by default (then check whether the
default fails the install or skips the script, and whether
`strict-allow-scripts` still adds anything); or a dependency turns out to need
its install script (then it gets a pinned approval, and its reason goes here).

### Dependabot proposes a release only once it is a week old

**Decided 2026-11-12** (maintainer, #903). Every ecosystem in
[dependabot.yml](../.github/dependabot.yml) carries `cooldown` with
`default-days: 7`: a version update is proposed only once the release is seven
days old. Security updates are not held back; the cooldown applies to version
updates only.

Why: the entry above leaves open the code that a build or a test imports, and
a compromised release reaches that path on the first `npm ci` of its dependabot
branch: in CI, and on the maintainer's machine when the branch is checked out
for its record commit. The compromised npm releases of 2025 were found and
pulled within hours to days, so a release that has stood for a week has been
looked at by more people than this repository. The same holds for crates,
Maven artifacts and actions, which run in the build as well.

The cost is a week on every ordinary update: on a weekly schedule a release
was proposed within six days, now within thirteen. An update that cannot wait
is bumped by hand, which the cooldown does not hold back, so that is the moment
to look at how old the release is.

**Revised 2026-12-31** (#1294). Cargo 1.100 can refuse a young release itself
(`registry.global-min-publish-age`), so a hand-run `cargo update` waits the same
seven days, by the command in [CONTRIBUTING.md](../CONTRIBUTING.md) "Refreshing
the crates behind the ones we name". The limit is set for the session, not in a
cargo config file in the repository. Tried on a copy of the shell's manifest and
lockfile with cargo 1.100.1:

- Builds would not mind the setting: `build`, `clippy` and `test` with `--locked`
  accept a lockfile that holds a crate two days old (run on a small crate, not on
  the shell), and `cargo metadata` without `--locked` leaves the shell's lockfile
  alone. Cargo finds the setting from the directory it runs
  in, not from `--manifest-path`. Cargo older than 1.100 ignores it, by its
  documentation.
- **It undoes security fixes.** A plain `cargo update` moves back what the
  lockfile holds and is younger than the limit. On that day it took zbus 6.10.0
  to 6.8.0 and 5.19.2 to 5.19.0, and `cargo audit` then found the advisories
  #1278 had closed. `resolver.incompatible-publish-age` does not help: `deny` is
  the default that does this, and `allow` turns the limit off. As a default in the
  repository this would meet anyone who runs `cargo update`; as a documented
  command it comes with the step that holds those crates.
- **It would hold back Dependabot's security updates.** Dependabot copies the
  repository's cargo config into its run and passes nothing that lifts the limit
  for a security update, as it does for npm. That is read from its source, not
  tried, and it does not bite yet: its image has cargo 1.99.

The cost is that nothing reminds a person who does not read the section.

npm can do the same (`min-release-age` in `.npmrc`, with
`min-release-age-exclude` for single packages). It is not set, and was not tried
here.

**Revisit when:** an update the project needs is held back by the cooldown twice
(then exclude that package or shorten the window); or stable cargo is 1.103 or
newer, which keeps a locked version that is too new instead of moving it back
(rust-lang/cargo#17850), and Dependabot lifts the limit for its security updates
in Cargo. With both, the setting belongs in the repository. For npm, the question
is open.

### The Tauri set moves in one pull request

**Decided 2026-12-07** (maintainer, #1089). The `tauri` crate,
`@tauri-apps/api`, `@tauri-apps/cli` and the plugin pairs move together on one
major.minor, in one pull request that also ports the installer template to the
CLI it brings and builds the installer locally. A Dependabot pull request that
moves only one half holds that half back in its record commit.
`npm run check:tauri-versions` fails a split pair, and fails a template whose
`(tauri-cli X.Y.Z)` marker is not the installed CLI.

Why: the CLI refuses `tauri build` and `tauri dev` on a pair that differs in
major.minor, and no CI job runs either, so a split bump is green in its pull
request and breaks the next local build and the release. Dependabot cannot
avoid proposing one: the crate is a Cargo update and the two npm packages sit
in different npm groups, so 2.13.0 arrived as two npm pull requests and no
Cargo one (#1079, #1080). The template is a copy of the bundler's
`installer.nsi`, and the CLI writes its own includes beside it at build time,
so a copy behind its CLI compiles against includes it was not written for.
2.13.0 split the template into includes and renamed the variables its language
strings read, and the copy had stayed at 2.12.3's while 2.12.6 built it.
Holding the marker to the patch costs a comparison on each CLI bump, usually
an empty one.

**Revisit when:** Dependabot proposes the Cargo and the npm halves here in one
pull request, which would let the set arrive whole, or the app no longer needs
a template of its own, which would leave only the version pairs to hold.

### An npm advisory with no fix can be accepted, for a dated while

**Decided 2026-11-17** (maintainer, #937). `npm run audit:ci` passes when
every advisory at high or above is listed in
[npm-audit-accepted.json](../frontend/npm-audit-accepted.json) with its GHSA
id, its package, a reason and an `until` date no more than 90 days ahead. The
gate had no way to accept anything: on 2026-11-17 GitHub widened
GHSA-fc5q-39xc-vjpf (a ReDoS in picomatch) to cover 4.0.7, the latest
release, and every pull request and `main` went red over a finding nobody
could act on. picomatch runs only in the build and test tooling, and the
globs it compiles are the repository's own.

Each acceptance ends loudly, the way the audit acknowledgements and the
`EXEMPT` entries of `check:npm-callers` do. The day after `until` it no longer
applies. An entry that no finding at high or above matches any more fails the
gate until it is deleted, so it cannot linger and wave a later advisory
through. A date more than 90 days ahead is refused, so an acceptance is
decided again rather than parked. An acceptance covers its advisory on the
package it names only. A finding with a fixed release is moved, not accepted:
the reason has to say why the advisory does not apply here.

**Revisit when:** an acceptance is renewed twice for the same advisory (then
the package is the question, not the date), or npm audit gains a way to
ignore an advisory that the CI runs can read.

### No `distributionSha256Sum` in the Maven wrapper

**Decided 2026-08-17** while reviewing #279; **reasoning rewritten
2026-08-19** — the conclusion stands, but two of the three original premises
were false. The one load-bearing argument: the pin would guard a single
artifact (`apache-maven-*-bin.zip`, which CodeQL's autobuild downloads), and
that comes over HTTPS from `repo.maven.apache.org` — **the same origin as every
other dependency of the pom**, none of which is pinned either. It would protect
a sliver of the surface.

What does not hold from the original reasoning: (1) "it is not verified that
dependabot updates the hash on a bump" — it does: dependabot-core's
`wrapper_updater.rb` removes the checksums before running the wrapper and
recomputes them afterwards, in files that already had them. (2) "the value
would have to be computed from our own download" — true (Maven Central
publishes no `.sha256`, re-checked on 2026-08-19), but that is exactly what
dependabot does for you, so the argument against became one for feasibility.
What remains is a one-off cost for the first value. The premise was false
already when written: Maven Wrapper support landed in dependabot-core on
2026-08-11 (dependabot/dependabot-core#14812), six days before the decision.

**Revisit when:** pinning starts systematically, for the whole pom rather than
this one file.

## Repository

### `main` takes squash merges only, and no push, the maintainer's included

**Decided 2026-11-12** (maintainer, #902). The repository allows only squash
merges, and the `main` ruleset lists only `squash` among its merge methods. The
ruleset's one bypass actor, the admin role, bypasses in `pull_request` mode:
the maintainer can still merge a pull request without waiting for its checks,
but cannot push to `main` directly. The release tag ruleset keeps its bypass,
since tags are pushed, not merged.

Why: the process already rested on both and the settings enforced neither.
Squash is what the audit ledger's object ids, the changelog's "the squash merge
keeps" and the release runbook assume, while merge commits and rebase merges
stayed one click away. [CODE_SIGNING_POLICY.md](../CODE_SIGNING_POLICY.md) says
changes reach `main` through pull requests, which held only by habit: the
bypass was `always`, and the last direct push was on 2026-08-17. A signing
policy that holds by habit is a weak thing to put in front of SignPath.

**Revisit when:** a second maintainer joins (then a required review is the
question), or a workflow has to commit to `main` itself.

### A registry that refuses the vulnerability scan leaves it red

**Decided 2026-09-02** on the scan failure tracked in #368; **recorded
2026-11-16**, when the triage procedure moved into
[CONTRIBUTING.md](../CONTRIBUTING.md) "Maintaining Dependencies". When Maven
Central refuses a runner during [vuln-scan.yml](../.github/workflows/vuln-scan.yml)
with `429`, or `403` in its harder form, the job fails before any CVE is read
and the tracking issue opens. The workflow neither retries the request nor
turns the refusal into a pass.

Why: Central throttles on purpose, so a retry sends the same request to the
service that is refusing it, and backoff is the wrong answer to a rate limit.
The one lever that cuts the requests, `cache: maven` on `setup-java`, is
already pulled. A soft-fail on `403` or `429` would end the job green on a
night when nothing was checked. A red job and an open issue say what happened,
and the next night's run settles it.

The npm side went the other way, and the difference is the reason. `npm audit`
exits non-zero both for a finding and for an advisory registry it could not
reach, and its JSON tells the two apart, so `npm run audit:ci` (#388) retries
only the missing verdict and fails closed on any shape it does not recognise.
There a retry separates two causes; against Central it would only repeat one.
The OWASP job's handling of an NVD outage is a third case: it ends green but
reports that nothing was evaluated, and the tracking issue stays open (#852).

**Revisit when:** Central refuses several nights in a row, so that the scan
stops gating the backend for longer than a night, or the runners gain a route
to Maven artifacts that Central does not throttle, such as an authenticated
mirror.

### The axe scans run the best-practice rules too, all but `region`

**Decided 2026-11-18** (maintainer). Every axe scan runs the WCAG 2.2 A and AA
rules and, beside them, axe's `best-practice` rules, listed by name in
`BEST_PRACTICE_RULES` in
[a11y-target.ts](../frontend/src/routes/a11y-target.ts). The scans had run the
WCAG tags only, and axe says nothing about a rule it does not run: an ARIA
role its element does not allow, a dialog with no name, `role="presentation"`
on something focusable, a second `main`, two landmarks of one kind with one
name, a page with no `<h1>`. These are the ARIA and structure rules the
frontend is meant to keep while it is written, and the first run found one
place that broke them, the command palette's search field named only by its
placeholder.

`region` stays off, with its reason in `BEST_PRACTICE_LEFT_OUT`: the pane
toggle stands outside the rail's landmark on purpose (see "The pane toggle
stands at the foot of the rail"). Experimental and review-item rules are not
run; they report what to check by hand, which a scan cannot answer.
`a11y-target.test.ts` fails an axe-core bump that brings a best-practice rule
neither list names.

**Revisit when:** a best-practice rule fails on a pattern the app uses on
purpose and that meets the WCAG criterion it stands near, which then moves to
`BEST_PRACTICE_LEFT_OUT` with that reason rather than being worked around.

### A toolbar is one Tab stop, with the arrow keys between its controls

**Decided 2026-11-18** (maintainer); built on bits-ui's Toolbar the same day.
The two toolbars of the mail view, "Akce se zprávami" over an open message and
"Hromadné akce" over a selection, follow the WAI-ARIA toolbar pattern through
bits-ui's `Toolbar.Root` and `Toolbar.Button`, in
[MailToolbar.svelte](../frontend/src/lib/components/MailToolbar.svelte) and
[MailBulkToolbar.svelte](../frontend/src/lib/components/mail-list/MailBulkToolbar.svelte):
Tab enters at the control the arrows reached last (the first one before that)
and leaves with the next press, ArrowLeft and ArrowRight move between the
controls and wrap, Home and End go to the first and the last. Every button
used to be a Tab stop of its own, eight over a message, so the role promised
arrow keys that did nothing and the message behind the toolbar was eight
presses away.

The first version was a hand-written attachment; the maintainer prefers the
components that exist, and bits-ui ships this one. A menu trigger joins the
toolbar through its `child` snippet, and the select-all checkbox does too,
with the `role="button"` bits-ui gives every item that is not a `<button>`
taken off it so it stays a checkbox. ArrowUp and ArrowDown stay with the
control, so a menu button in a toolbar still opens its menu on ArrowDown.
`apgLosses` holds every toolbar the per-screen walk reaches to one Tab stop,
and the settings page of keyboard shortcuts lists the keys.

**Revisit when:** a toolbar gains a control that needs ArrowLeft or ArrowRight
itself, such as a slider, which the pattern lets keep them only by ending the
toolbar's arrow movement at it.

### The repository names no machine or account of the maintainer's

_Decided 2026-11-28_ by the maintainer, who counts a computer's name, the
Windows account name and the e-mail address as theirs to keep, in a
repository anyone can read.

The release sheets named the two computers they were taken on by their
network names, the sheet template asked for one, and tests and fixtures used
the maintainer's Windows account (`C:\Users\…`) and the first half of their
address. They now say "the desktop" and "the laptop", the template asks for
the kind, and the tests use `C:\Users\Jan` and `jan.novak@`. Hardware models
stay where a measurement depends on them: they say how fast a machine is, not
whose it is.

- A published sheet and the pre-2026-09-09 Czech changelog are dated records,
  and this edit is made in them anyway: what they record is which kind of
  machine, which the label keeps.
- Git history is not rewritten. The repository is public and squash-merged
  behind a ruleset; a rewrite would reach no clone, fork or archive already
  made, and would cost every open branch a rebase for names that open no
  door by themselves.

**Revisit when** something that does open a door is found in the history (a
credential, a token, a private address): then the history is rewritten and
GitHub is asked to purge its caches, whatever it costs.

# Privacy Policy — VoxRox Mail

_Version: 2026-12-29. This version is preliminary: it has not yet been
reviewed by a lawyer — see "Open items" at the bottom._

_Česká verze: [PRIVACY.md](PRIVACY.md)._

VoxRox Mail is a desktop e-mail client for Windows. The application runs
locally on your computer. Your e-mails, contacts, account credentials and
logs stay on your device and are never sent to any VoxRox server or other
third party — except those you choose yourself by adding an e-mail account
(your e-mail provider, and optionally Google or Microsoft for OAuth login),
except the check for available updates on GitHub, and except remote images in
a message whose loading you explicitly allow (both: see "What data leaves the
device"). Logs leave your computer only if you send a diagnostic bundle
yourself (see "Diagnostic bundle").

VoxRox does not operate a backend server for this application, does not store
your data in the cloud, and does not collect telemetry, analytics or crash
reports against an external endpoint.

## Who is the data controller

Under the GDPR you are the **data controller** for everything stored by the
application — all data lives locally on your device under your operating
system account. VoxRox only supplies software that processes data according
to your instructions and has no access to your data.

If an **organization** deploys the application to its employees (company
machines, company e-mail accounts), the **organization** is the data
controller for the personal data involved, not VoxRox. Even then the
application sends no data to VoxRox — the organization is responsible for
configuration, backups and informing users under its own data processing
policies.

## What data the application stores locally

All persistent data lives in the standard Windows data directory:

```text
%LOCALAPPDATA%\VoxRox\Mail\
```

Contents:

| File / folder              | What it contains                                                                                                                                                                                                             |
| -------------------------- | ---------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `crypto.bin`               | Local encryption key for credentials (created on first start).                                                                                                                                                               |
| `crypto.fingerprint`       | Fingerprint of the key, used to detect swap or corruption of `crypto.bin`.                                                                                                                                                   |
| `session.json`             | Port and internal API key of the currently running backend (rewritten on every start).                                                                                                                                       |
| `db/mail.db`               | SQLite database: accounts, contacts, message headers and bodies, sync state, the list of senders allowed to load remote images, and correspondence history (addresses from sent and received mail) for address autocomplete. |
| `db/mail.db.backup-pre-v*` | DB snapshot taken before every schema migration (3 most recent kept).                                                                                                                                                        |
| `attachments/`             | An empty folder left by version 0.2.3 and older; newer ones do not create it. The application stores nothing in it.                                                                                                          |
| `logs/mail.log`            | Application log (rotates, max 7 files × 10 MB, total ~100 MB).                                                                                                                                                               |
| `logs/audit.log`           | Security / audit log (retention 365 days, max ~500 MB).                                                                                                                                                                      |
| `logs/mail-frontend.log`   | Application window log, including what its service writes to stderr and how it exits (files of at most 1 MB, two older ones kept next to the current one).                                                                   |
| `tmp/`                     | Temporary files: an attachment while it is being downloaded from the server (cleared automatically).                                                                                                                         |

Outside that directory the application writes a single value to the Windows
registry, `HKEY_CURRENT_USER\Software\VoxRox\Mail\UpdateStartupCheck`: your
answer to whether it should check for updates at startup (point 3 below). The
installer writes it, and so does the setting in Settings → About.

### Windows notifications for new mail

While the application's window is not active or is hidden in the notification
area, newly delivered mail (into the Inbox and Newsletters) is announced with
a Windows notification. It holds the number of new messages, the account's
name and the folder's name — **never the sender or the subject**. It adds the
account's address only when another account has the same name, or when the
name merely repeats the address. Windows,
not the application, shows and keeps it: it stays in the Windows notification
centre, in your user profile, until you dismiss it, and depending on your
Windows settings it may also be shown on the lock screen. Windows also keeps
its own record of this application's notification settings in the registry.
Removing an account or uninstalling the application does not delete
notifications already shown; clear them in the notification centre. Turn them
off in **Settings → Appearance → Windows notifications for new mail**, or in
Windows' notification settings.

### What is encrypted

- **IMAP/SMTP passwords** and **OAuth tokens** (Google, Microsoft) are
  encrypted with AES-GCM using a key derived from `crypto.bin`. Without the
  `crypto.bin` stored in your profile they cannot be decrypted.
- **`crypto.bin` itself** is encrypted with Windows data protection (DPAPI)
  for your Windows account on this computer; it cannot be read anywhere else.
  This does not protect it from a program running under your account.
  Recommendation: still, do not back it up to public cloud storage without
  additional encryption.

### What is not encrypted

- E-mail headers and bodies, contacts, message subjects, senders, names of
  attachments, log files and synchronization metadata sit in the SQLite
  database and on disk in plain form, and so do pictures embedded in the text
  of a message. The application does not keep the attachments themselves: it
  downloads them from the server only when you save one, forward a message
  with it or edit a draft, and only what you save yourself stays on disk. If
  you need protection against physical disk access, use full-disk encryption (BitLocker etc.).

## What data leaves the device

The application initiates network traffic only in these cases:

1. **Connection to your e-mail server (IMAP and SMTP)** — fetching mail,
   sending, folder synchronization. Where exactly the application connects
   depends on the account you add (Gmail, Outlook, Seznam, custom server).
   Where the server supports it (IMAP IDLE), the application also keeps one
   connection per account open to that same server, on which the server
   announces new mail in the Inbox, so that it arrives within about half a
   minute rather than at the next synchronization. Nothing else travels over
   it.
2. **OAuth login (Google, Microsoft)** — if you choose this login method
   instead of an app password. The application opens your default browser
   on the provider's login page, receives an access token + refresh token,
   and stores them locally (encrypted, see above). It periodically obtains
   a new access token from the provider using the refresh token.
3. **Application updates** (Tauri updater) — **at startup** the application
   connects to
   `https://github.com/TheVoxRox/mail/releases/latest/download/latest.json`
   (stable channel), or to
   `https://github.com/TheVoxRox/mail/releases/download/beta/latest.json` if
   you opt into the beta channel in Settings → About, to check whether a newer
   signed release exists, and downloads the signed installer if so. **It does
   not ask again while running** — the next request happens at the next
   startup, or when you trigger the check yourself in Settings → About or on
   the screen the application shows when it fails to start. The startup check
   runs even when the start fails, since a new version is usually what fixes
   such a failure. You
   can turn the startup check off in the same place ("Check for updates when
   the application starts"); the application then contacts GitHub only when
   you trigger the check yourself. The installer asks the same question on its
   Privacy page; a silent install asks nothing and keeps an earlier answer, or
   leaves the check on if there is none. During
   this request GitHub (the release host) temporarily sees your **IP address**
   and the version you are querying in its server logs — just like any other
   download from the web. No other data is sent during the update check (the
   channel choice is stored locally only).
4. **Loading remote images in a message — only when you allow it.** Images
   referenced by an HTML message are **not fetched** by default; the
   application blocks them and says so above the message, in the area named
   "Blocked images from the internet". Only when you choose **"Load images"**
   (once, for that message) or **"Always load images from"** followed by the
   sender's address (permanently — the trusted-sender list is stored locally
   in the database) does the application fetch the images directly from the
   servers the message points at. Those servers are **not under VoxRox's
   control** — they belong to the sender or their mailing platform. On such a
   request the operator of that server sees your **IP address** and the time
   of loading, and can infer that you opened the message (a tracking pixel).
   That is exactly why remote images stay blocked until you allow them. You
   can remove a sender from the list at any time in Settings → Accounts → edit
   the account, under "Images from the internet"; that sender's messages then
   open with their images blocked again. In the junk folder (Spam) images
   never load on their own, not even from a sender on the list, because a
   sender's address can be forged, and the permanent option is not offered
   there.

The application **does not send** your e-mails, contacts or activity to any
VoxRox server or third-party analytics platform.

### When that traffic happens

By default closing the window quits the application, and the network traffic
stops with it. If you switch **Settings → Appearance → Closing the window** to
"keep running in the notification area", points 1 and 2 above continue after you
close the window: the application is only hidden, so it can keep fetching mail
and announcing new messages (with a Windows notification, see "Windows
notifications for new mail" above), which means it is still running, still
connecting to your e-mail server at regular intervals, and still holding open
the connection on which the server announces new mail (point 1). **The update check
(point 3) is not among them** — it runs at most once at startup (and not at
all if you turned it off) and does not repeat while the application runs,
whether the window is closed or not. Quit the application
from the notification area icon menu (**Quit**).

### Diagnostic reports from the client

Interface errors that the application did not handle, or could only show you as
an "unexpected error" (JavaScript exceptions), are sent by the frontend to
the **local** backend endpoint `POST /api/internal/client-errors`, which runs
on 127.0.0.1 on your computer, and the backend writes them into
`logs/mail.log`. A record holds the kind and text of the error, its stack
trace, the script it came from and the general shape of the page, such as
`/mail/[accountId]/[folderName]` — without the account number, the folder name
or the message. At most 20 records a minute are written. The records **do not
leave your device** by themselves and are not sent to VoxRox or any third
party.

### Diagnostic bundle

The **Download diagnostics** button (Settings → About, or the screen shown when
the app has trouble starting) saves a ZIP you can send to the developers when
you report a bug. Nothing is sent automatically: the file is saved on your
computer, and who you send it to is your decision.

The bundle contains:

- **the state of the app**: versions, numbers of accounts, folders and
  messages, the names of synchronized folders, synchronization status, each
  account's last error (as a code, not as text), each account's server
  configuration (host, port, SSL), masked e-mail addresses (`j***k@seznam.cz`),
  runtime details (Java and Windows versions, memory, database size, free disk
  space), startup timings and the state of every thread of the app;
- **the logs** from the `logs/` folder (`mail.log`, `audit.log` and
  `mail-frontend.log` including older files, at most 24 MB of text, newest
  first), as they are stored on your computer. They therefore hold folder and
  account names, the paths of the app's files (with your home folder and
  Windows user name) and the technical text of errors as the mail server or a
  library returned it, which can hold, for example, a sender's name from a
  message header. As a safety net, before they go into the ZIP every e-mail
  address the app did not already mask (typically in an error text from a
  server) is masked, and tokens and the internal API key, which a log must not
  hold, are replaced.

The bundle **does not contain** passwords, OAuth tokens, message bodies,
subjects or attachments. You can open the ZIP and read it before you send it:
the logs in it are plain text files. If you attach it to a public report (on
GitHub, for example), anyone can read what is in it.

When the app does not start, the diagnostics cannot be downloaded, because the
app's service prepares them. The screen that reports the failed start
therefore also has a **Save logs** button: it saves a ZIP to your Downloads
folder with every file of the `logs/` folder (at most 64 MB of text, newest
first, older `.gz` files unpacked) and a short note with the app's version.
The logs in it are as they are on disk, with the same safety net as in the
diagnostic bundle: unmasked e-mail addresses are masked, and tokens and the
internal API key are replaced. This ZIP is not sent anywhere by itself either.

### The Contact us form

The **Contact us** form (Settings → Contact us) sends a message to the
developers at **info@voxrox.org** from your own e-mail account through your
provider, and only when you press **Send**. Before that, the form shows which
account the message goes from (you can choose if you have several) and the
technical details added at the end of the text: the app's version, the update
channel and the interface language. The diagnostic bundle is attached only if
you tick it in the form. Like any other message, the sent one stays in your
account's Sent folder. If it cannot be delivered, it is saved in Drafts,
attachment included.

## Third parties

When you add an account, the following providers come into play:

- **Your e-mail provider** (Gmail, Outlook, Seznam, your own server, ...) —
  governed by their own data processing terms.
- **Google** — if you use Gmail with OAuth ([https://policies.google.com/privacy](https://policies.google.com/privacy)).
- **Microsoft** — if you use Outlook / Hotmail / Live with OAuth ([https://privacy.microsoft.com/](https://privacy.microsoft.com/)).
- **GitHub** — updates are distributed via GitHub Releases, so the application
  checks for a new version against GitHub at startup unless you turned that off (see "What data leaves
  the device" above). GitHub sees your IP address and the queried version
  ([https://docs.github.com/en/site-policy/privacy-policies/github-general-privacy-statement](https://docs.github.com/en/site-policy/privacy-policies/github-general-privacy-statement)).
- **Servers hosting remote images in messages** — they only come into play
  when you allow image loading for a particular message or sender (see "What
  data leaves the device" above). Who operates such a server and under what
  policy is determined by the sender of the message; VoxRox has no control
  over it.

VoxRox has no data-sharing agreement with any of these providers regarding
your data. Communication happens directly between your computer and the
respective server.

## Your rights and controls

- **Remove an account from the application** — delete the account in
  Settings. This cascade-deletes the account record, credentials, sync
  state, messages and correspondence history from the local database.
  **Contacts stay** — the address book belongs to the application rather
  than to one account, and disconnecting a mailbox is no reason to lose
  addresses you entered or imported by hand. Delete them individually or in
  bulk under Contacts; removing everything is covered by "Complete data
  removal" below.
- **Revoke OAuth access** at the provider:
  - Google: [https://myaccount.google.com/permissions](https://myaccount.google.com/permissions) → find "VoxRox
    Mail" → Remove access.
  - Microsoft: [https://account.microsoft.com/privacy/app-access](https://account.microsoft.com/privacy/app-access)
    (personal accounts) or [https://myapps.microsoft.com](https://myapps.microsoft.com) (work / school
    accounts) → find the app by Client ID → "Remove permission". Microsoft
    does not implement the standard revoke endpoint (RFC 7009), so the
    revocation has to happen on their side.
- **Complete data removal** — uninstall the application and then **manually
  delete** the `%LOCALAPPDATA%\VoxRox\Mail\` directory. The installer
  deliberately does not delete the data directory (so reinstall does not
  lose your mail). Clear any new-mail notifications Windows still holds in
  its notification centre.
- **Data export** — contacts can be exported to vCard under Contacts with
  the **Export contacts (.vcf)** button. Full database export is not
  available from the UI in the 0.x releases; advanced users may copy `db/mail.db` directly and open it in
  any SQLite browser (e.g. DB Browser for SQLite).
- **Access to logs** — files under `logs/` are plain text readable in any
  editor.

## Your responsibility and backups

Because all data stays on your device and VoxRox has no access to it, **you are
responsible for backing it up and securing it** (or the organization that
deployed the application):

- **Backups** — VoxRox runs no cloud backup. To protect yourself against data
  loss, disk failure or accidental deletion, back up the entire
  `%LOCALAPPDATA%\VoxRox\Mail\` directory (safe procedure in
  [backend/OPERATIONS.md](backend/OPERATIONS.md)). Downloaded mail also remains
  on your provider's server, but local drafts, contacts and settings may not.
- **Device security** — address on-disk sensitivity with a locked Windows
  account and full-disk encryption (BitLocker), see "What is not encrypted"
  above.
- **`crypto.bin`** — without this file your credentials cannot be recovered.
  Do not back it up to unencrypted cloud storage.
- **Restoring on another computer** — `crypto.bin` works only under the same
  Windows account on the same computer. The application opens a backup
  restored elsewhere, or after Windows was reinstalled, only once you delete
  `crypto.bin` from it; you then have to sign in to your accounts again. The
  mail and contacts in it stay (procedure in
  [backend/OPERATIONS.md](backend/OPERATIONS.md)).

The software is provided "AS IS", without any warranty, to the extent
permitted by the MIT License (see [LICENSE](LICENSE)). VoxRox is not liable for
data loss, e-mail service outages or damages arising from use of the
application.

## Children

The application is not specifically aimed at children under 16, but does
not restrict their use either — features depend entirely on the accounts
you add yourself. Recommendation for parents: confirm that your chosen
e-mail provider permits use by a child.

## Security disclosure

If you discover a vulnerability or security issue in the application,
**please do not report it publicly in the issue tracker.** Email
**info@voxrox.org** (the same contact as for ordinary support).

## Changes to this policy

This version is preliminary until it has passed a legal review. On every
material change (e.g. introducing telemetry, changing the list of third
parties) this document is updated. The current version is always available
in the project repository and at [voxrox.org/en/privacy](https://voxrox.org/en/privacy/).

## Open items

These items will be filled in before this document is finalized:

- [x] Support contact — **info@voxrox.org** (unified with the voxrox.org site 2026-06-21).
- [x] Security disclosure contact (responsible disclosure) — **info@voxrox.org**.
- [x] Specific Tauri updater endpoint URL — `https://github.com/TheVoxRox/mail/releases/latest/download/latest.json` (stable channel, [tauri.conf.json](frontend/src-tauri/tauri.conf.json)); beta channel `https://github.com/TheVoxRox/mail/releases/download/beta/latest.json` ([lib.rs](frontend/src-tauri/src/lib.rs)).
- [x] English translation of this document (this file).
- [ ] Support correspondence: what VoxRox uses the messages and diagnostics
      you send it for (through the Contact us form or by e-mail), and how long
      it keeps them.
- [ ] Legal review of the whole document (GDPR). The "data controller"
      phrasing for organizational deployment and the "Your responsibility and
      backups" section are drafted, but need confirmation by a lawyer.

---

_VoxRox Mail is open-source software under the MIT License (see [LICENSE](LICENSE)).
Third-party dependencies are listed in the `THIRD_PARTY_LICENSES.md` files
of each module ([backend](backend/THIRD_PARTY_LICENSES.md), [frontend](frontend/THIRD_PARTY_LICENSES.md),
[Tauri runtime](frontend/src-tauri/THIRD_PARTY_LICENSES.md))._

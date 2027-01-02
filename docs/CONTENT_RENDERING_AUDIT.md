# VoxRox Mail — Content Rendering Security Audit

|                    |                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                              |
| ------------------ | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------ |
| **Version**        | 2.69                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                         |
| **Date**           | 2027-01-02                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                   |
| **Applies to**     | VoxRox Mail at the audited commit. The published `v0.2.3` (`e86ac769`) lacks under `Code paths` #1212, #1216, #1221, #1223, #1225, #1227, #1228, #1245 to #1248, #1255 to #1261, #1270, #1271, #1274 to #1277, #1279, #1280, #1283, #1303 and #1305, so F10, F12 and B1-37 of Boundary 1 hold for it as they were found. `v0.2.2` (`1fae3172`) also lacks #1147, #1178, #1184, #1185, #1188, #1190, #1196 and #1198: F7 holds for every release from `v0.1.0` to it, and F8 and F9 reach none of those, since F7 kept every remote image out                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                 |
| **Audited commit** | `97aad131`, the squash commit of #1305 on `main` (2.68, re-verified 2027-01-02, clearing five acknowledgements; under `Code paths` it differs from `175bf8cc` by #1279, #1280, #1283, #1303 and #1305 alone, by git log on the paths; 2.62–2.67 anchor `175bf8cc`, re-verified 2026-12-30, clearing five acknowledgements; 2.57–2.61 anchor `d2deb0c1`, re-verified 2026-12-29, clearing two acknowledgements; 2.54–2.56 anchor `df37a536`, re-verified 2026-12-28, clearing one acknowledgement; 2.52–2.53 anchor `d1b8f0e5`, re-verified 2026-12-28, clearing two acknowledgements; 2.49–2.51 anchor `3c2569c8`, re-verified 2026-12-28, clearing two acknowledgements; 2.46–2.48 anchor `96596516`, re-verified 2026-12-28, clearing one acknowledgement; 2.44–2.45 anchor `14a84945`, re-verified 2026-12-28, clearing one acknowledgement; 2.42–2.43 anchor `95b1388d`, re-verified 2026-12-27, clearing one acknowledgement; 2.40–2.41 anchor `e464b42c`, re-verified 2026-12-27, clearing one acknowledgement; 2.38–2.39 anchor `823af3d6`, re-verified 2026-12-27, clearing one acknowledgement; 2.36–2.37 anchor `52169c0d`, re-verified 2026-12-26, clearing two acknowledgements; 2.33–2.35 anchor `c7839835`, re-verified 2026-12-26, clearing three acknowledgements; 2.27–2.32 anchor `c50c3f3f`, re-verified 2026-12-26, clearing one; 2.25–2.26 anchor `7d909ab8`, re-verified 2026-12-25, clearing one; 2.23–2.24 anchor `b38bf23a`, re-verified 2026-12-23, clearing one; 2.21–2.22 anchor `469ed45f`, re-verified 2026-12-23, clearing one; 2.19–2.20 anchor `1daae33c`, re-verified 2026-12-23, clearing one; 2.17–2.18 anchor `2a79678f`, re-verified 2026-12-22, clearing one; 2.13–2.16 anchor `ff04bf77`, re-verified 2026-12-22, clearing one; 2.11–2.12 anchor `c98c0346`, re-verified 2026-12-22, clearing one; 2.9–2.10 anchor `d075c991`, re-verified 2026-12-22, clearing two; 2.8 anchor `d8643f71`, re-verified 2026-12-14; 2.5–2.7 anchor `0b141e4d`, re-verified 2026-12-08; 2.3–2.4 anchor `8bef11c`, re-verified 2026-11-18; 2.1–2.2 anchor `246b2ba`, re-verified 2026-10-25; 2.0 anchor `c0ff3b0`, re-verified 2026-09-21; 1.9 anchor `0c1b61b`; 1.7-1.8 anchor `d558098`; 1.4-1.6 anchor `cad05cb`, recorded pre-squash as `5799e8b`; 1.0–1.3 baseline: `d55b753` / `fc71cb4`)                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                        |
| **Code paths**     | `backend/src/main/java/org/voxrox/mailbackend/util/HtmlSanitizer.java`, `backend/src/main/java/org/voxrox/mailbackend/util/MimePartExtractor.java`, `backend/src/main/java/org/voxrox/mailbackend/util/SoftBreakRunInputStream.java`, `backend/src/main/java/org/voxrox/mailbackend/util/BoundedLineInputStream.java`, `backend/src/main/java/org/voxrox/mailbackend/feature/mail/service/MailContentService.java`, `backend/src/main/java/org/voxrox/mailbackend/feature/mail/service/RemoteImageAllowlistService.java`, `frontend/src/lib/mail/content-sanitizer.ts`, `frontend/src/lib/mail/mailFrame.ts`, `frontend/src/lib/mail/bodyFrameFocus.ts`, `frontend/src/lib/externalLinks.ts`, `frontend/src/lib/components/message-detail`, `frontend/src-tauri/tauri.conf.json`                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                             |
| **Auditor**        | 2.68 re-verified by a separate agent, Claude Opus 5.6, that wrote none of the changes it read, #1279, #1280, #1283, #1303 and #1305; 2.63 to 2.67 and 2.69 by Claude Opus 5.6, the sessions that made the changes; 2.62 re-verified by Claude Opus 5.6, a session that wrote none of the changes it read, #1271 and #1274 to #1277; 2.59 to 2.61 by Claude Opus 5.6, the sessions that made the changes; 2.58, the fix of one note of 2.57, by Claude Opus 5.6, a session that wrote neither F12 nor the pass; 2.57 re-verified by Claude Opus 5.6, a session that wrote neither change it read, #1261 and #1270; 2.56, the fix of F12, by Claude Opus 5.6, the session that made it; 2.55, the fix of two notes of 2.54, by Claude Opus 5.6, the session that made it; 2.54 re-verified by Claude Opus 5.6, a session that did not write the change it read, #1260; 2.53, the fix of the four notes of 2.52, by Claude Opus 5.6, the session that made it; 2.52 re-verified by Claude Opus 5.6, a session that wrote neither change it read, #1258 and #1259; 2.51, the focus report of the forwarder, by Claude Opus 5.6, the session that made the change; 2.49 re-verified by Claude Opus 5.6, a session that wrote neither change it read, #1256 and #1257; 2.46 re-verified by Claude Opus 5.6, a session that did not write the change it read, #1255; 2.44 re-verified by Claude Opus 5.6, a session that did not write the change it read, #1248; 2.42 re-verified by Claude Opus 5.6, a session that did not write the change it read, #1247; 2.40 re-verified by Claude Opus 5.6, a session that did not write the change it read, #1246; 2.38 re-verified by Claude Opus 5.6, a session that did not write the change it read, #1245; 2.36 re-verified by Claude Opus 5.6, a session that wrote neither change it read, #1227 and #1228; 2.33 re-verified by Claude Opus 5.6, a session that wrote none of the changes it read, #1221 to #1225; 2.28, the fix of F10, by its author, Claude Opus 5.6, and 2.29, what the pass over it found, by the same author; 2.30 records the pass over 2.29 by the session that made the first, Claude Opus 5.6; 2.27 re-verified by Claude Opus 5.6, a session that wrote none of the change it read, #1216; 2.26, that change, by its author; 2.25 re-verified by Claude Opus 5.6, a session that wrote none of the change it read, #1212; 2.24, that change, by its author; 2.23 re-verified by Claude Opus 5.6, a session that wrote none of the fix it read, #1198; 2.22, the fix of the print observation of 2.21, by Claude Opus 5.6, the session that wrote the fix of 2.20; 2.21 re-verified by Claude Opus 5.6, a session that wrote none of the fix it read, #1196; 2.20, the fix of both printing observations of 2.19, by Claude Opus 5.6, the session that wrote the fix of 2.18; 2.19 re-verified by Claude Opus 5.6, a session that wrote none of the fix it read, #1190; 2.18, the rest of the fix of a print cut short, by Claude Opus 5.6, the session that merged #1188 and wrote neither it nor its pass; 2.17 re-verified by Claude Opus 5.6, a session that wrote none of the fix it read, #1188; 2.16, the fix of a print cut short, by Claude Opus 5.6, a session that wrote none of the code before it; 2.15, the pass over the fix of F9, by Claude Opus 5.6, a session that wrote none of that fix, though it merged it (#1186); 2.14, that fix, by Claude Opus 5.6, the session that found F9; 2.13 re-verified by Claude Opus 5.6, a session that wrote none of the fix it read, #1185; 2.12, that fix, by Claude Opus 5.6, the session that found F8; 2.11 re-verified by Claude Opus 5.6, a session that wrote none of the fix it read, #1184; 2.10, that fix, by Claude Opus 5.6, the session that found F7; 2.9 re-verified by Claude Opus 5.6, a session that wrote none of the delta it read, #1147 and #1178; 2.8 re-verified by Claude Opus 5.5, a session that wrote none of the fix it read, #1101 and #1102; 2.5 likewise by Claude Opus 5.5, #1058 and #1098; 2.3 likewise by Claude Opus 5.5, #804 to #948; 2.1 likewise by Claude Opus 5.5, #555 to #745; the revisions before 2.1 did not record their auditor |
| **Subsystem**      | Untrusted email HTML rendering — Boundary 4 of [SECURITY_THREAT_MODEL.md](../SECURITY_THREAT_MODEL.md)                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                       |
| **Verdict**        | **Security: PASS** (no way past the sanitizer), no security finding of this boundary open; B1-37 of Boundary 1 (Medium, availability), a small message that ended the backend when it was opened, by its pictures or its HTML alone, is fixed in the sanitizer at 2.45 for a message of one text, which the pass of 2.46 confirms, and at 2.47 and 2.48 for one of several, which the pass of 2.49 read for correctness alone, without looking for further messages that exhaust the memory ([IMAP_SMTP_AUDIT.md](IMAP_SMTP_AUDIT.md) §4am); links whose address is no valid URI shown as dead text, and pictures not shown leaving no text (**F12**, Medium, functional), are fixed in 2.56 and confirmed by the independent pass of 2.57, which recorded two Low functional notes, fixed in 2.58 and 2.60 and confirmed by the pass of 2.62; the quote of a reply setting its lines apart by empty lines since 2.31 (**F11**, Medium, functional) is fixed in 2.34 and confirmed by the independent pass of 2.36. F10 (Medium, functional), text and files of a message that were neither shown nor listed, is fixed in 2.28 and 2.29 and confirmed by the pass of 2.30. A ticked message printed late and cut (Low, functional) is fixed in 2.16 and, for the state the pass of 2.17 found left out, in 2.18, confirmed by the independent pass of 2.19. That pass recorded two functional observations, both older than the fix: a long message prints without its end where the paper is narrower than the width it was measured at, which for the open message is A4 in an ordinary window (Medium), and a frame that never gets to measure itself prints cut (Low). 2.20 changed how both are measured, and the independent pass of 2.21 found that a long message of ordinary text **still loses its last lines** on most papers, a ticked one on A4 and Letter too, which printed whole before 2.20 (Medium, functional); **fixed** in 2.22 and confirmed by the independent pass of 2.23, but for a remainder: with large text at a display scale of 125 to 175 percent about one print in eighty has its last line cut into (Low, functional), open. What 2.20 did for messages of large images and of trusted senders is confirmed, and an image that never arrives no longer costs a message most of its text. F9 (Low, privacy), an image host tying messages together until the page loads again, found by the pass of 2.13: by network error reports, **fixed** in 2.14 and confirmed by the independent pass of 2.15, and by a resumed TLS session or a remembered `Alt-Svc`, **accepted** by the maintainer. F8 (Low, privacy), a cookie that a remote image the user asked for could set and get back with the next one, found by the pass of 2.11, **fixed** in 2.12 before any release had it, and confirmed by the independent pass of 2.13. F7 (High, functional), found by the pass of 2.9, **fixed** in 2.10 and confirmed by the independent pass of 2.11: in every release up to `v0.2.2` the app's own CSP reaches into the body frame and blocks the key and link forwarder and every opted-in remote image, so F1 and the opt-in half of F2 work in an installed app only from `v0.2.3` on. F1 (dead links), F2 (embedded images + remote-image opt-in), F3 (plain-text fidelity), F4 (URLs in plain-text bodies were not links), F5 (a link into the message opened the app's own URL) and F6 (functional: a draft reopened for editing took the sentence of a body the app cannot show) all **fixed**, F6 confirmed by the independent pass of 2.8.                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                          |

Per-subsystem release audit of the path **"raw IMAP body → rendered to the
user"**. Every email is 100% attacker-controlled input, so this is the
highest-value untrusted-input boundary in the product. Method: static
data-flow trace across backend and frontend, enumeration of every consumer
and DOM injection sink, plus an empirical browser-engine check of the mail
body sandbox (see §5).

**Method (2.23).** One pass over the fix of the last lines lost in print (#1198) and
the claims of 2.22, by a session that wrote none of it, under the default rule of
[AUDIT_GUIDE.md](AUDIT_GUIDE.md) §5, as for 2.21. Under `Code paths` the delta since
`469ed45f` is `mailFrame.ts` alone. The three hashes were recomputed from the
literal. The end-to-end build of the audited code ran beside one of `469ed45f` as the
control and, where the age of a defect was the question, one of `1daae33c`. The paper
was the engine's own PDF, taken over the DevTools protocol and read glyph by glyph
with the clip in force at each, since a text extractor also returns what is clipped
away. The messages were prose in Czech and English, 3 to 62 paragraphs of 4 to 95
words with a mark at both ends of each and after every seventh word, and messages of
wide tables, long unbreakable words, preformatted lines and an image. They were
printed open, from windows 1000 to 1920 pixels wide, and ticked, on A4, Letter and A5
both ways, A3 and A4 at 125 and 150 percent, at display scales of 100 to 200 percent
and three text sizes, in the headless shell, Edge 159 and WebView2 159 in a throwaway
wry 0.58.2 window, all with their scrollbars shown. New in this pass, the real print
preview: `window.print()` in WebView2, the document read out of the open preview and
the dialog cancelled. `mailFrame.test.ts` and `print.functional.e2e.ts` of the fix ran
against the control. Not run: a printer, the system print dialog, the installed app
and a screen reader.

**Method (2.21).** One pass over the fix of both printing observations (#1196)
and the claims of 2.20, by a session that wrote none of it, under the default
rule of [AUDIT_GUIDE.md](AUDIT_GUIDE.md) §5: a claim that is false at the audited
commit is corrected here, a functional defect is recorded with its severity, and
fixing it is the maintainer's decision. Under `Code paths` the delta since
`1daae33c` is `mailFrame.ts`, `MessageContent.svelte`, `MessagePrintSheet.svelte`
and `tauri.conf.json`; the print rules in `app.css` were read with them. The hash
was recomputed from the literal and both policies compared. The end-to-end build
of the audited code ran beside one of the code before it as the control and, in a
copy outside the tree, one with a candidate fix. The paper was the engine's own
PDF, taken over the DevTools protocol, with every line of the message looked for
in it. The messages were prose, sentences of different lengths in English and
Czech, 8 to 60 paragraphs, and messages of images. The engines were WebView2 159
in a throwaway wry 0.58.2 window that was never shown, full Edge 159 without a
window, and the headless shell, at display scales of 100 to 200 percent and three
text sizes. The frame was also made to post what a hostile body might, remote
images went to local servers that count connections and never answer, and
`print.functional.e2e.ts` ran against the control, with the scrollbars shown and
with prose for its body. Not run: the print dialog, a printer, the installed app
and a screen reader.

**Method (2.19).** One pass over the rest of the fix of a print cut short (#1190)
and the claims of 2.18, by a session that wrote none of it, under the default
rule of [AUDIT_GUIDE.md](AUDIT_GUIDE.md) §5. Under `Code paths` the delta since
`2a79678f` is `mailFrame.ts` and `tauri.conf.json`. The hash was recomputed from
the literal, and both policies were compared value by value with those before the
fix. In copies outside the tree: `mailFrame.test.ts` and
`print.functional.e2e.ts` at the audited commit, with the script of `2a79678f`,
without the timer and without the check of the width; ten messages built to take
the body's width or to stand in for it; a frame kept without a width; a layout
staged to come late; and values posted by the frame. The prints ran in WebView2
159, in throwaway wry 0.58.2 windows with the arguments of
`webview_browser_args`, and in full Edge 159, up to ten windows at once, half of
them on the script of `2a79678f` as the control. They printed the long message of
2.17 and its message of images, `window.print` was replaced as there, and no
debugger was attached to the frame. New in this pass, the paper: the engine's own
PDF, in the headless shell, in WebView2 and, for the open message, in Edge,
searched for the last line of the message. Not run: the print dialog, a printer
and the installed app.

**Method (2.17).** One pass over the fix of a print cut short (#1188) and the
claims it changed, by a session that wrote none of it, under the default rule of
[AUDIT_GUIDE.md](AUDIT_GUIDE.md) §5, as for 2.13. Under `Code paths` the delta
since `ff04bf77` is `mailFrame.ts` and `tauri.conf.json`. The hash was recomputed
from the literal, and both policies were compared value by value with those before
the fix. In copies outside the tree: `mailFrame.test.ts` and
`print.functional.e2e.ts` at the audited commit, with the fix reverted, without
the timer and without the check of the width; messages built to reach the
forwarder; and heights posted by the frame, by the page and by another opaque
frame. The prints ran in WebView2 159, in throwaway wry 0.58.2 windows with the
arguments of `webview_browser_args` around the e2e build, up to twelve at once.
`window.print` was replaced by a function that fires `beforeprint` and records the
height the frame gets, and no debugger was attached to the frame, since one can
pause a new frame's process as it starts. Besides the test message, which is shorter than
its frame, a message of sixty paragraphs and one of four images were printed. Not
run: the print dialog, paper and the installed app.

**Method (2.15).** One pass over the fix of F9 (#1186) and the claims it changed,
by a session that wrote none of it, under the default rule of
[AUDIT_GUIDE.md](AUDIT_GUIDE.md) §5, as for 2.13. Nothing under `Code paths`
moved. A throwaway window on the locked Tauri 2.13.1 and wry 0.58.2, in
WebView2 159, with the app's CSP, the frame's policy and script, and the argument
string read out of `lib.rs` at `788a2646` and at `ff04bf77`, against a TLS
server on the machine whose certificate the engine was told to accept. The
messages were bare images, loaded in two messages, after a reload and after a
restart of the same profile. The server recorded requests, reports and
UDP packets. The headers tried: `NEL`, `Set-Cookie`, `ETag`, `Alt-Svc`,
`Strict-Transport-Security` and `Accept-CH`. A first run, which only ignored
certificate errors, got no report with the old arguments either and was thrown
away: the engine takes no error policy over such a connection. The argument tests
ran in a scratch crate with the entry removed, moved to a second switch and put
outside the switch. Not run: the installed app.

**Method (2.13).** One pass over the fix of F8 (#1185) and the claims it changed,
by a session that wrote none of it. Under `Code paths` the delta since
`c98c0346` is one attribute and a comment in `MessageContent.svelte`. The rule
was the default of [AUDIT_GUIDE.md](AUDIT_GUIDE.md) §5, named in the brief: a
claim false at the audited commit, or a finding that reaches confidentiality or
integrity, blocks the record until it is corrected, fixed or accepted; the rest
is recorded and not chased.

Dynamic, in copies outside the tree, with the attribute and without it: the e2e
build in Chromium 160, Edge 159 and WebView2 159, against a TLS server on the
machine standing in for the image host. WebView2 was a throwaway wry window
around the same build, given the arguments of `webview_browser_args` for the
F9 measurement. The messages carried eleven images of one host, two of them at
addresses all messages share. They were loaded in two messages of different
senders within one page load, in the first again, in the print sheet with two
messages at once, after a reload, after a restart of the same profile, and with
a cookie of the host already there. The server recorded the headers, the
connection and whether its TLS session was resumed; the profile was searched on
disk. The print sheet, the seeded cookie and the first message opened again
without a reload were run in Chromium and Edge only. Then the attribute and the
sandbox apart, on a bare page, and `remote-images.functional.e2e.ts` with the
attribute and without it. Not run: the installed app.

**Method (2.11).** One pass over the fix of F7 (#1184) and the claims it
changed, by a session that wrote none of it. Under `Code paths` the delta since
`d075c991` is `mailFrame.ts` and `tauri.conf.json`; every changed line was
read, with what the fix reaches outside: `packagedCsp` in `vite.config.ts`, the
two CSP scripts, the unit test and the four e2e suites. The rule was the default
of [AUDIT_GUIDE.md](AUDIT_GUIDE.md) §5, which the brief did not replace: a claim
false at the audited commit, or a finding that reaches confidentiality or
integrity, blocks the record; an availability finding, or an observation on code
the fix did not touch, is recorded and not chased. Read outside the repository:
how Tauri 2.13.1 composes the header (`set_csp` in `manager/mod.rs`), which adds
the hash of the bootstrap script to `script-src` and touches `style-src` only for
a page with a `<style>`, which `app.html` is not.

Dynamic, at the audited commit and in copies outside the tree: the forwarder's
hash recomputed from the literal; the six e2e suites that work in the body
(adjacent-message, links, print, remote-images, shortcuts, sanitizer) against
the e2e build, against it with the old policy, with the hash and no `https:`,
with `repeat` always false, and in Edge 159; `mailFrame.test.ts` against the
first two of those policies; a production build searched for a policy; eight keys
held for twenty key-downs in the body and in the list; and a TLS server on the
machine standing in for the image host, recording what the frame sends it. In
Edge two of the 55 e2e tests fail, on where Tab and a cached message put focus;
they fail the same way with no policy, and in full Chromium, so the fix is not
the cause. Not run: the installed app, WebView2 itself, and the backend tests,
whose code has not moved since 2.9.

**Method (2.9).** One pass over the delta since `d8643f71`, by a session that
wrote none of it: #1147 and #1178, under `Code paths` one letter of the
forwarder's list with its hash, one `announcePolite` call and comments. Every
changed line was read, with what it reaches outside: `adjacentMessage.ts`,
`bodyFocus.ts`, `globalShortcuts.ts`, and `MessageDetail.svelte`, which now
mounts one `MessageContent` per message. The §2 sweeps of §4 were run again. The
pass was held to the default rule of [AUDIT_GUIDE.md](AUDIT_GUIDE.md) §5.
Dynamic: `HtmlSanitizerTest`, `HtmlSanitizerMalformedInputTest`,
`MimePartExtractorTest`, `MimePartExtractorProtectionTest` and
`MailContentServiceTest` passed. The e2e build was driven in Chromium and Edge,
counting requests for remote images, first as the suites serve it and then with
the policy of `tauri.conf.json` in the response header. F7 was then measured in
WebView2 itself: a throwaway Tauri 2.13.1 app with the shipped policy, holding
one frame with the shipped forwarder and frame CSP. The installed app was not
driven, since it would have opened real mail.

**Method (2.8).** One pass over the fix of F6, by a session that wrote none
of it: the whole of `d8643f71` (#1101) outside its tests and documents, which
under `Code paths` is `MailContentService` alone and outside them
`MailContentResponse`, `MailFacade.getMessageContentOnly`, `compose/prefill.ts`
and `ComposeForm.svelte`, and the focus change of `c5d9a524` (#1102),
`landingFocus.ts` with its two callers; then every claim about the fix: F6,
§1, the compose row of §2 and the `Applies to` row. Every changed line was
read. `Code paths` and every file the two fixes changed are byte-identical
between `d8643f71`, or `c5d9a524` for #1102's files, and `main` at
`035bd573`. In `ComposeForm` every way to save, send, discard or leave was
followed to its guard: the form's submit; the compose keys Ctrl+Enter,
Ctrl+S, Escape and Ctrl+Shift+D, which answer only inside the form a withheld
draft never draws and pass the same guards besides; the discard button and its
confirmation; the save before leaving; the leave guard; the autosave effect;
the signature swap; and `onDestroy`, whose `detach` stops timers and writes
nothing. The pass was held to the rule of
[AUDIT_GUIDE.md](AUDIT_GUIDE.md) §5, stated before it began: a claim false at
the audited commit, or a finding that reaches integrity, here any way left for
the composer to save, send, delete or move a draft it withholds, blocks the
record; an availability finding within the boundary, or an observation on code
the fix did not touch, is recorded and not chased; one pass over the fix, not
the whole boundary. Dynamic, on `035bd573`: `MailContentServiceTest`,
`MailFacadeTest`, `MailReadControllerTest` and `MailContentGreenMailIT`,
`prefill.test.ts` and `landingFocus.test.ts`, and the four cases of the
withheld-draft block of `compose.functional.e2e.ts`, all passed. Then each
half of the fix switched off in turn, run and seen:

- each of the four returns of `getOrFetch` that serve a sentence, turned into
  a body, fails one, one, two and two cases of `MailContentServiceTest`: the
  six cases F6 names;
- the body's flag forced true fails the five body cases;
- the facade's flag forced false fails `shouldMarkAWithheldBody`;
- the fetched oversize return unflagged fails
  `oversizedBodyServesPlaceholderAndNeverRefetches` of
  `MailContentGreenMailIT`;
- the prefill's check switched off fails the unit case and the three e2e cases
  that open the encrypted draft;
- drawing the form while a draft loads fails the notice's focus case, on the
  send button it finds meanwhile;
- without the landing claim both focus cases fail, on a stop at `<main>`.

The first e2e case's request recorder, set to record the content GET as well,
failed with that request listed, so it sees what the mock service worker
answers and its empty list is not vacuous. Nothing was built into an app or
heard; the listen of 2.7 stands.

**Method (2.5).** The whole delta since `8bef11c`
(`git diff 8bef11c 0b141e4d -- <Code paths>`) read as one change rather than
as the two acknowledgements it had been recorded in: the remote-image trust
button and the Move trigger kept focusable while their work runs (#1058, from
#1055), and signed and encrypted mail labelled (#1098, the subject of 2.4).
Every changed line was read, and what it reaches outside `Code paths` was
followed to its end rather than taken from the notes: `MessageProtection`,
`MessageProtectionRepository` and the V4 migration; both callers of
`MailContentService.getOrFetch` in `MailFacade`; the three consumers of the
content endpoint in the frontend, the reading pane, its plain-text view and the
draft prefill of `compose/prefill.ts`; `Button`'s refusal of a press while
`aria-disabled`; and Angus 2.0.5's `IMAPMessage.getDataHandler`, read from the
bytecode, for what `protectionOf` asks of the server. `HtmlSanitizer`,
`RemoteImageAllowlistService`, `content-sanitizer.ts` and `mailFrame.ts` are
byte-identical to `8bef11c`, and so is `stores/textSize.ts`, so the script hash
and the three style hashes 2.3 recomputed stand. The §2 checklist was re-run
with the commands of §4. The pass was held to the rule of
[AUDIT_GUIDE.md](AUDIT_GUIDE.md) §5, stated before it began: a claim false at
the audited commit, or a finding that reaches confidentiality or integrity,
blocks the record; an availability finding within the boundary, or an
observation on code the delta did not touch, is recorded and not chased; one
pass over the delta, not the whole boundary. Dynamic, on the audited commit
with the test correction of 2.5: the backend command of §4 with
`MimePartExtractorProtectionTest`, `MailContentServiceTest`,
`MessageProtectionMigrationTest`, `MessageFetcherTest` and
`MessageDownloaderTest`, every case of which passed; and `MailContentService`
with each of its four quotable guards switched off, against which the three
quotable cases of the audited commit passed and the four of 2.5 failed, run and
seen. Nothing was built into an app or probed in a browser.

**Method (2.3).** Every file under `Code paths` read in full against the
audited commit, and the whole delta since the previous anchor
(`git diff 246b2ba <audited commit> -- <Code paths>`) read as one change
rather than as the six acknowledgements it had been recorded in: Ctrl+Shift+I
in the forwarder's Shift list (#804); the blocked-images banner saying why the
images are held back (#809); remote-image trust left out where it cannot be
kept, naming the address it trusts, revocable, dropped from the body cache
when it changes, and reachable from outside the banner, with Ctrl+Shift+W in
the same Shift list (#889, the subject of 2.2); an underline on the header
card's address link (#929); one unused lambda parameter in
`MailContentService` renamed to `_` (#942); and the Move menu's trigger
rendered as an item of the message toolbar (#948). What the delta calls
outside `Code paths` was followed to its end rather than taken from the
notes: `mail/remoteImageOffer.ts` and its two consumers, the palette command
in `commands/mailCommands.ts` and Ctrl+Shift+W in
`shortcuts/globalShortcuts.ts` and `routes/+layout.svelte`;
`mail/remoteImageTrust.ts` and `forgetContentFromSender` in
`stores/selectedMessage.ts`; `RemoteImageSenderList.svelte`; and the Junk
decision in `MailFacade.getMessageContentOnly`. The §2 checklist was re-run
with the commands of §4, and the four CSP hashes were recomputed from the
source literals. The pass was held to the rule of
[AUDIT_GUIDE.md](AUDIT_GUIDE.md) §5, stated before it began: a claim false at
the audited commit, or a finding that reaches confidentiality or integrity,
blocks the record; an availability finding within the boundary, or an
observation on code the delta did not touch, is recorded and not chased.
Static, with two exceptions, both run on the audited commit: the backend
command of §4, every case of whose three XML reports passed, and
`mailFrame.test.ts` with `content-sanitizer.test.ts` under vitest, which
passed. Nothing was built into an app or probed in a browser; the e2e suites
cited passed in the CI run of `main` at the audited commit.

## 1. Pipeline — triple-layer defense (confirmed)

```
IMAP raw body
  → [1] backend Jsoup Safelist        (HtmlSanitizer.java)      → stored in DB (mail-content-wrapper)
  → [2] frontend DOM allow-list        (content-sanitizer.ts)
  → [3] opaque-origin sandbox iframe   (mailFrame.ts)           + hash-pinned <meta> CSP
```

1. **Backend — canonical policy.** [HtmlSanitizer.java](../backend/src/main/java/org/voxrox/mailbackend/util/HtmlSanitizer.java):
   `Safelist.relaxed()` minus `style`; a remote `<img>` never keeps a live
   `src` (tracking-pixel defense) — cleartext `http` is dropped entirely,
   `https` is preserved only as the inert `data-voxrox-remote-src` attribute
   consumed by the opt-in flow (§3 F2), and one that is dropped leaves its `alt`
   as text (§3 F12); every safe `<a>` gets
   `rel="nofollow noopener noreferrer"` + `target="_blank"`, and its address is
   a valid URI, with a percent escape for whatever a URI cannot hold; wraps output in
   `<div class="mail-content-wrapper">`. **Fail-closed**: a text
   on which the parser or the sanitizer fails is left out, never shown raw, and
   the body is marked as incomplete (until 2.61 a "content blocked" sentence
   stood for it). Invoked
   from [MailContentService.getOrFetchMessageContent](../backend/src/main/java/org/voxrox/mailbackend/feature/mail/service/MailContentService.java)
   and persisted, so the stored body is already sanitized. Two sentences are
   served _without_ persistence, both first-party localized strings routed
   through the same `escapePlainText` wrapper, never attacker-controlled: the
   B1-1 oversize placeholder (see [IMAP_SMTP_AUDIT.md](IMAP_SMTP_AUDIT.md) §4)
   and, since 2.4, the sentence in place of the body of a message encrypted in
   S/MIME or OpenPGP, which the app cannot open (`MessageProtection.hidesContent`).
   What the sender controls is which of the three sentences is served, through
   the Content-Type headers `protectionOf` reads; no header value is rendered.
   The service persists neither sentence, and reply and forward quote neither
   (§2). Since 2.63 a body of which the server did not send a text is served
   without being stored as well, and so is an incomplete one of which nothing is
   left: what is shown then is the sender's text, sanitized like any other.
   Either sentence comes out of the content endpoint marked `bodyWithheld`,
   and a draft reopened for editing whose body is one is not opened at all
   (F6, fixed at 2.6); before that it took the sentence into the composer.
   Since 2.50 a body with a part left out, as too large, damaged or, since 2.61,
   not sent by the server, or whose
   plain form stands in for such HTML, comes out marked `bodyIncomplete`. The
   reading pane and the print say so in a first-party sentence above the body,
   and a draft like that is not opened for editing either. Since 2.53 an embedded
   picture the HTML names marks the body too, when it is left out as too large,
   damaged or past what is read for one message, and is not listed as a file.
   Not marked are one that is listed, one of a type the app never embeds, such
   as SVG, and one that did not come. One the HTML names in an encoded form, as
   `cid:a%40x`, was not recognized until 2.55 (2.54). A reply and a forward of a marked body
   say above the quote that a part is missing, in a line of the app's own
   (until 2.53 they did not). The composer holds plain text and takes the files of
   a draft and of a forwarded message from the list; since 2.55 it also takes the
   pictures the sanitized body carries as `data:` URIs and the list does not
   have, as attachments, and shows none of them.

2. **Frontend — stricter re-sanitize.** [content-sanitizer.ts](../frontend/src/lib/mail/content-sanitizer.ts):
   independent tag/attribute allow-list; unknown tags are unwrapped (children
   kept, attributes dropped); `style` stripped entirely; `<a href>` limited to
   `http/https/mailto/tel`; `<img src>` limited to inline `data:image/*;base64`
   (a live remote or `cid:` `src` is dropped; the inert `data-voxrox-remote-src`
   carrier is re-validated as remote `https` and kept for the opt-in flow; one
   that is dropped leaves its `alt` as text);
   `colspan/rowspan` coerced to digits. Forces
   `target="_blank"` + `rel="noopener noreferrer nofollow"` on kept links.

3. **Frame — defense in depth.** [mailFrame.ts](../frontend/src/lib/mail/mailFrame.ts)
   renders the sanitized body via `srcdoc` in an iframe with
   `sandbox="allow-scripts"` and **no** `allow-same-origin` (opaque origin: no
   parent/cookie/storage/same-origin-network access), carrying a `<meta>` CSP
   `default-src 'none'; img-src data:; script-src 'sha256-…'; style-src
'sha256-…'; base-uri 'none'; form-action 'none'`. The only executable script
   is the hash-pinned first-party key forwarder; every mail-body script is
   blocked by hash mismatch, and inline event handlers are blocked by
   `script-src` without `'unsafe-inline'`. The base stylesheet comes in one
   variant per text-size step since #689, and a frame's CSP names the hash of
   its own variant only, so it admits that stylesheet and not the other two.
   The frame has one mount point,
   [MessageContent.svelte](../frontend/src/lib/components/message-detail/MessageContent.svelte),
   and since v2.0 two places mount it: the reading pane and
   [MessagePrintSheet.svelte](../frontend/src/lib/components/message-detail/MessagePrintSheet.svelte),
   which renders the messages ticked in a list for paper, one frame per
   message, inside an `inert`, `aria-hidden` container. Same builder, same
   sandbox, same CSP; the sheet adds no sink.

   **What the frame shares with the app** (added in 2.12, corrected in 2.13). The
   iframe is `credentialless`, so its requests carry no cookie of the webview's
   profile and leave none there. With the opaque origin of the sandbox beside it,
   each frame document has its own cookies, so one an image host sets does not
   come back with the next message (F8). It does come back within the message
   that got it. The network stack is not divided per frame: connections and TLS
   sessions are shared until the page loads again, and so is what an `Alt-Svc`
   header names, which is accepted, and network error reports were until 2.14
   turned them off (F9).

   **What the forwarder posts** (added in 2.51, extended in 2.53). Four messages, all to the page
   that holds the frame: a genuine key, the address of a clicked link, the height
   of the document for printing, and, since 2.51, that the focus came to the
   document or left it. The page takes them only from the origin `null` and from
   the window of that very frame. The last does not say which of the two it
   was: the page then looks at its own `document.activeElement` and draws or drops the ring around the frame, so even
   a message somebody else made could not draw one that is wrong. The same message
   says once, 250 ms after the document was parsed, that it is without the focus, in a second
   field, `lost`. An engine that runs the frame in a process of its own often loses the focus
   given to it while it was loading (2.52, counted in 2.54), and the ring then stood around a body the keys did not reach. The page
   gives the focus once more, and only to a frame that is its active element already, so the
   message cannot take the focus from anywhere else.

   **What the frame inherits** (added in 2.9). A `srcdoc` document also takes
   over the CSP of the page that holds it, and both policies must allow a thing.
   In a packaged build that page carries the policy of
   [tauri.conf.json](../frontend/src-tauri/tauri.conf.json), which since
   2.10 admits the forwarder's hash in `script-src` and `https:` in `img-src`.
   Up to `v0.2.2` it admitted neither, and there the forwarder does not run at
   all (F7). The frame's own policy decides what a message may do: its `img-src`
   stays `data:` until the opt-in, whatever the page allows.

## 2. Security verdict: PASS — verified checklist

- [x] **No `{@html}`** anywhere in the frontend → mail content never becomes
      live DOM in the main document.
- [x] **No dangerous DOM sinks** — `.innerHTML =`, `insertAdjacentHTML`,
      `outerHTML =`, `document.write` = 0 occurrences in production code under
      `frontend/src`. The only path from content to live DOM is the sandboxed
      iframe `srcdoc`. (Every occurrence the §4 sweep returns is in a vitest
      file, `*.test.ts`, none in a shipped bundle, and each assigns a
      first-party literal: the constant `''` to `document.body.innerHTML` in a
      teardown, or a markup fixture the test wrote itself — never message
      content. **Corrected in 2.3**: this listed five occurrences in four
      files, which held at `246b2ba`; #848 added a teardown in
      `routes/root-redirect.svelte.test.ts`, and #946 added a fixture and a
      teardown in `ui/toolbar/roving-toolbar.test.ts`, which #948 deleted with
      the file. The list is no longer written down: it had gone stale at 1.4,
      1.7, 2.1 and now 2.3, each time because the files are outside
      `Code paths` and `check:audits` cannot see them. The command in §4
      regenerates it, and what this row claims is the property each hit has.)
- [x] **Sanitizer has no unprotected consumer** — `sanitizeMailHtml` is
      imported only by `mailFrame.ts` (+ its own test), where **two** functions
      call it: `buildMailFrameSrcdoc`, whose output goes into the CSP frame, and
      `countRemoteImages`, which parses into a detached `DOMParser` document and
      returns a node count — an inert document that runs no script and loads no
      resource, and nothing of it reaches live DOM. Both consumers are therefore
      protected, by the frame and by inertness respectively.
- [x] **mXSS (serialize → reparse) neutralized** — even if `doc.body.innerHTML`
      serialization + reparse in the iframe resurrected markup, the frame CSP
      blocks inline scripts (hash mismatch), inline event handlers (no
      `'unsafe-inline'`) and all network (`default-src 'none'`,
      `img-src data:`). The `srcdoc` is built by string concatenation, but HTML
      serialization escapes text/attribute delimiters, so the body cannot break
      out of the `<body>` context.
- [x] **Compose path is plain-text** — reply/forward/draft flatten the body via
      `mailHtmlToPlainText` / backend `HtmlPlainText` into the
      plain-text composer, never HTML. The backend reads the text nodes off the
      parsed tree since 2.31, with script and style removed; until then it was
      `Safelist.none()` over the HTML. Text that spells a tag comes out as text
      either way, and the composer holds it as text. Since 2.34 (**F11**, §3) both walk the tree
      once, by the same rules, held to them by the vectors of
      `backend/src/test/resources/text/html-to-text-vectors.json`.
      Reply and forward take the original through `getOrFetchQuotableContent`,
      which answers an empty body for a message over the byte cap or
      encrypted, never its sentence. **Corrected in 2.5**: the three
      `MailContentServiceTest` cases this rested on could not fail. The
      mocked message source answered `null`, the sentence rendered as `""`,
      and each case passed with its guard switched off (run and seen). They
      now stub the sentence, a fourth covers an encryption found on the
      server, and each of the four fails with its guard switched off. A draft
      reopened for editing is not quoted but prefilled from the content
      endpoint, so it took the sentence (F6); since 2.6 the endpoint marks the
      sentence `bodyWithheld` and the composer opens no form for such a draft.
- [x] **The signed sentence vouches for nothing** (since 2.4) — `protection`
      is read from Content-Type headers the sender writes, so any sender can
      have a message labelled signed. The header card's sentence says the app
      does not verify the signature, sits after the date rather than by the
      sender, and is i18n text interpolated as text (`{$_(signedNotice)}`):
      no markup, and nothing of the message's own
      ([DECISIONS.md](DECISIONS.md), "Signed mail is labelled, not
      verified").
- [x] **The "Odpověď na:" line is text** (since 2.32, #1225) — the header card
      shows the addresses of `Reply-To` when a reply does not go to the sender.
      They are the sender's choice, reduced to valid bare addresses by the sync
      and interpolated as text, without the names the header gave them, so the
      line cannot carry a trusted name beside another address.
- [x] **Tracking pixels** — no remote image loads by default: a live remote
      `src` is dropped at **both** layers (an `https` URL survives only as the
      inert `data-voxrox-remote-src` attribute) and the frame CSP stays
      `img-src data:`. Remote loading happens **only** under the explicit
      per-message / per-sender opt-in gesture (§3 F2), which promotes the inert
      attribute to `src` and relaxes the frame CSP to `img-src data: https:`
      with a `no-referrer` meta — a user-initiated, image-only exposure.
      The request carries no referrer and, since 2.12, no cookie (F8).
      The print sheet for ticked messages seeds each frame from the
      per-sender allow-list only; a per-message opt-in made in the reading
      pane is not carried into it, so a print loads no more than opening the
      message would. Its frames have no banner and publish no offer
      (`printOnly`), so neither the palette entry nor Ctrl+Shift+W of §3 F2
      can reach one of them. Since 2.2 the per-sender half is narrower and can be
      undone: in a Junk folder the backend reports no sender as trusted and
      the banner offers this message's images only
      ([IMAP_SMTP_AUDIT.md](IMAP_SMTP_AUDIT.md) §3), and the account's settings
      list the trusted senders with a button to remove each. A body already
      in the reading pane's cache is dropped when its sender's trust changes
      (`forgetContentFromSender`), so a removed sender's message is not
      reopened with the old answer.
- [x] **Reverse tabnabbing** — `rel="noopener noreferrer nofollow"` at both layers.
- [x] **DoS** — every read in
      [MimePartExtractor.java](../backend/src/main/java/org/voxrox/mailbackend/util/MimePartExtractor.java)
      is bounded: MIME recursion capped at `MAX_DEPTH=20`, inline images at
      2 MiB/image + 8 MiB/message (read; the body they are put into has a bound of its own since 2.45, and since 2.47 its texts share it, B1-37 of Boundary 1), and — since the B1-1 fix (2026-07-10) — the
      body text itself at 8 MiB via a bounded `getInputStream()` read; since F10
      the body can be several texts, for which at most 100 texts and 16 MiB, transfer-decoded, are read (a text that cannot be decoded counts in both since 2.43); an oversized body renders as a localized placeholder
      ([IMAP_SMTP_AUDIT.md](IMAP_SMTP_AUDIT.md) §4).
- [x] **Fail-closed** — a text the sanitizer fails on is left out and told as missing, never shown as raw HTML.

The shipping code matches Boundary 4 of the threat model. No exploitable
finding. This subsystem is **security release-ready**.

## 3. Findings (all functional / fidelity — not security)

### F1 — High (functional): links in HTML emails do not open — **FIXED 2026-07-08**

The sanitizer forces `target="_blank"` on every link, but the body frame is
`sandbox="allow-scripts"` with **no** `allow-popups`, so a `_blank`
navigation is blocked by the browser engine before it reaches Tauri. There was
**no** click/navigation bridge (the forwarder relayed only `keydown`), and
[lib.rs](../frontend/src-tauri/src/lib.rs) registers no navigation handler. Net
effect: clicking a link in a message body did nothing. Empirically confirmed —
see §5.

- **Fix (shipped):** the hash-pinned in-frame forwarder now also `preventDefault`s
  a genuine (`isTrusted`) anchor click and posts the resolved `href` to the
  parent ([mailFrame.ts](../frontend/src/lib/mail/mailFrame.ts)). The parent
  ([MessageContent.svelte](../frontend/src/lib/components/message-detail/MessageContent.svelte))
  validates `event.origin === 'null'` + `event.source` + a protocol allow-list
  (`isOpenableMailLink`: `http/https/mailto/tel`, mirroring the sanitizer) before
  opening the URL in the OS browser via the already-granted `shell:allow-open`
  (since 2.65 `opener:allow-open-url`, for the same four schemes).
  The sandbox is unchanged; the CSP hash was recomputed. This works for
  keyboard/screen-reader activation too (Enter on a focused link fires a trusted
  click).
- **Regression cover:** `isMailFrameLinkMessage` / `isOpenableMailLink` unit
  tests + the trusted-click e2e
  [links.functional.e2e.ts](../frontend/src/routes/mail/links.functional.e2e.ts)
  (asserts the relay fires and the frame does not navigate).

### F2 — Medium (functional): embedded `cid:` images never render — **FIXED 2026-07-08**

[MimePartExtractor.extractText](../backend/src/main/java/org/voxrox/mailbackend/util/MimePartExtractor.java)
returned the `text/html` part verbatim and never walked `multipart/related` to
inline `cid:` references. Combined with the (intentional) dropping of remote
images, HTML mail displayed essentially no images — embedded newsletter
graphics and logos in HTML signatures showed as missing. This is below the
baseline of every mature client: Outlook / Gmail / Apple Mail / Thunderbird
**always render embedded images** (local, no network) and only block _remote_
images by default.

- **Fix (shipped):** `MimePartExtractor.collectInlineImages` walks the MIME tree
  and inlines embedded images as `data:` URIs keyed by normalized Content-ID;
  [HtmlSanitizer](../backend/src/main/java/org/voxrox/mailbackend/util/HtmlSanitizer.java)`.sanitize(html, room)`
  rewrites each `cid:` reference to its data URI (and drops any unmatched one, so
  no dead `cid:` reaches the client). Guards: **raster types only** (gif/png/
  jpeg/webp/bmp — SVG excluded, it can carry script) and **byte caps** (2 MiB per
  image, 8 MiB per message) on what is read. **Corrected at 2.44**: this said that the inlined base64 therefore cannot bloat the SQLite
  `content` column unbounded. It could, and the heap with it (B1-37 of Boundary 1, Medium, availability,
  [IMAP_SMTP_AUDIT.md](IMAP_SMTP_AUDIT.md) §4am). **Fixed at 2.45**: the pictures add 12 Mi characters to one message at most, and an
  `<img>` past that is left out, which the pass of 2.46 confirms. The frontend already accepts `data:image/*` +
  frame CSP `img-src data:`, so no frontend change was needed.
- **Regression cover:** `MimePartExtractorTest` (raster inlined, SVG rejected,
  oversized skipped) + `HtmlSanitizerTest` (cid resolved from map / dropped when
  absent).
- **Remote-image opt-in — FIXED 2026-07-08:** remote images stay **blocked by
  default** (tracking-pixel defense), now with an explicit opt-in matching
  Outlook's model. The backend preserves a remote **https** image inertly in
  `data-voxrox-remote-src` (never a live `src`, so stored content stays inert at
  rest); `http` (cleartext) images are still dropped entirely. A per-message
  banner ([MessageContent.svelte](../frontend/src/lib/components/message-detail/MessageContent.svelte))
  offers **"Load images"** (this message only) and **"Always from this sender"**
  (persisted per-account allow-list — `remote_image_sender` table +
  `/api/v1/remote-images/allowlist`). Only on opt-in does
  [mailFrame.ts](../frontend/src/lib/mail/mailFrame.ts) promote
  `data-voxrox-remote-src` → `src` and relax the frame CSP `img-src` to
  `data: https:`; a `no-referrer` meta keeps the load from leaking a referrer.
  The per-sender auto-load is keyed on the (spoofable) `From` and affects **image
  loading only** — never trust or code execution.
  - **Narrowed 2026-11-10 (2.2):** the second button names the address it
    trusts ("Always load images from …") and is left out where that trust
    cannot be given: with no address or account to key it on, and in a Junk
    folder, where the backend does not apply the list either. Trust is
    revocable from the account's settings
    ([RemoteImageSenderList.svelte](../frontend/src/lib/components/RemoteImageSenderList.svelte)).
    The offer is also reachable from outside the banner — Ctrl+Shift+W moves
    focus to it and a command-palette entry loads the images — and both run
    the banner's own handler, so no new path loads a remote image without a
    deliberate gesture on that message. Re-read at 2.3: the two handlers are
    the banner's own `focus` and `load`, published only while the banner is
    on screen (`mail/remoteImageOffer.ts`) and taken back when it goes, and
    the shortcut runs only `focus`; the palette entry is listed only when the
    published offer is for the open message.
  - **Regression cover:** `HtmlSanitizerTest` (https preserved inertly / http
    dropped), `mailFrame.test.ts` + `content-sanitizer` tests (CSP variants,
    promote, count), `RemoteImageAllowlistService`/`Controller` tests, and the
    trusted-click e2e
    [remote-images.functional.e2e.ts](../frontend/src/routes/mail/remote-images.functional.e2e.ts).

### F3 — Low (fidelity): plain-text bodies routed through an HTML sanitizer — **FIXED 2026-07-08**

A pure `text/plain` body was passed to `HtmlSanitizer.sanitize`, which parses it
as HTML and wraps it in the content div. Literal `<...>` sequences (code
snippets, `a<b and c>d`) could be interpreted as tags and dropped, mangling the
displayed text. No security impact.

- **Fix (shipped):** [MimePartExtractor](../backend/src/main/java/org/voxrox/mailbackend/util/MimePartExtractor.java)`.extractBody`
  now reports whether the selected body was `text/html`;
  [MailContentService](../backend/src/main/java/org/voxrox/mailbackend/feature/mail/service/MailContentService.java)
  routes a genuine `text/plain` body through `HtmlSanitizer.escapePlainText`,
  which HTML-escapes it and wraps it in a `<pre>` — the text is never parsed as
  HTML, so literal markup renders verbatim. Covered by `HtmlSanitizerTest`
  (plain-text) + `MimePartExtractorTest` (`extractBody` content-type).

### F4 — Medium (functional): a URL in a plain-text body was never a link — **FIXED 2026-08-20**

The F3 fix routes a genuine `text/plain` body through `escapePlainText`, which
escapes it and wraps it in `<pre>`. A `text/plain` body carries no markup of its
own, so a bare `https://…` in it stayed inert text: nothing to activate with the
mouse, and — the part that makes this more than cosmetic — nothing a screen
reader ever announces as a link, so it is absent from the links list and from
link-by-link navigation. The F1 bridge was irrelevant here; there was no anchor
for it to relay.

- **Fix (shipped):** `escapePlainText`
  ([HtmlSanitizer.java](../backend/src/main/java/org/voxrox/mailbackend/util/HtmlSanitizer.java))
  linkifies a bare `http(s)` URL into a real `<a href>`, then the existing
  frontend allow-list gives it `target`/`rel` and the F1 bridge opens it. No
  other scheme is linkified, so nothing reaches the body that
  `isOpenableMailLink` would refuse anyway. **The escaping is not relaxed:** the
  URL pattern can match neither a quote nor an angle bracket, so the generated
  anchor is the only markup the method emits and everything else stays escaped —
  the attribute cannot be broken out of.
- **Verdict impact:** none. The linkified anchor is a strict subset of what the
  backend safelist has always allowed HTML bodies to carry (`a[href]` limited to
  `http/https/mailto/tel`), and it passes through the same two downstream layers.
- **Regression cover:** `HtmlSanitizerTest` (linkification, punctuation
  boundary, non-http schemes, attribute break-out attempt), a
  `content-sanitizer` unit test (anchor survives inside `<pre>` with
  `target`/`rel`), and a second case in
  [links.functional.e2e.ts](../frontend/src/routes/mail/links.functional.e2e.ts)
  clicking the link of a plain-text body end to end.
- **Diagnostics gap closed with it:** a body-link click that did not end in an
  open was reported only to `console.warn` — invisible in a packaged build and
  indistinguishable from success for a screen-reader user. Both failure paths
  (refused protocol, failed open) now report to the user. They no longer report
  the same way: **F5** split the tones once it became clear how ordinary the
  refused-protocol path is.

### F5 — Medium (functional): a link into the message opened the app's own URL — **FIXED 2026-08-26**

`isOpenableMailLink` re-validated the forwarded href against the protocol
allow-list, which reads as the mirror of the sanitizer's `allowedUriProtocols`
but is not, because the href arrives **already resolved**. A `srcdoc` document
does not resolve a relative href against `about:srcdoc`: it inherits the base
URL of the container document (HTML, _fallback base URL_). So a body link
written `href="#"` or `href="/x"` — the first is what the decorative half of
marketing mail is built from — reached the parent as
`http://<app-origin>/mail/1/INBOX/msg-01#` and `http://<app-origin>/x`, both
carrying an allowed protocol, and was handed to `shell:allow-open`. Clicking a
placeholder anchor in a newsletter opened the user's default browser at the
app's own URL; for a screen-reader user the app simply lost focus to a window
nothing explained.

- **Verified, not reasoned:** driven in Chromium against a
  `sandbox="allow-scripts"` srcdoc frame whose parent sat on a real https path.
  `document.URL` inside the frame is `about:srcdoc`, but `document.baseURI` —
  and therefore every `a.href` — is the parent's URL. The sandbox does not
  change this; an opaque origin still inherits the container's base URL.
- **Why the sanitizer does not stop it:** `isSafeLink(value, origin)` resolves
  the attribute against the app origin before testing the protocol, so a
  relative or fragment href is "safe" by construction and is kept.
- **Fix (shipped):** `isOpenableMailLink`
  ([mailFrame.ts](../frontend/src/lib/mail/mailFrame.ts)) additionally refuses
  a URL whose origin is the app's own. That is also the honest verdict rather
  than a workaround: an in-message anchor has no target either, because the
  sanitizer keeps no `id` on any element. `mailto:` and `tel:` are unaffected —
  their origin is the opaque `"null"`, which never equals the app's.
- **Verdict impact:** none, and the direction is inward: strictly fewer URLs
  reach `shell:allow-open` than before. Nothing was exploitable — the opened
  URL was always on the app's own origin with a path the message chose, so no
  third-party egress and no credential exposure — which is why this is filed
  functional rather than as a security finding.
- **Tone corrected with it:** the refused-protocol path raised the same _error_
  toast as a genuinely failed open, and `pushToast` routes an error tone to the
  **assertive** live region. A placeholder anchor is not an error, so it now
  reports politely (`detail.linkNotOpenable`, info tone) and only a link that
  should have opened and did not still interrupts.
- **Regression cover:** `mailFrame.test.ts` — the four resolved-onto-app-origin
  shapes the frame actually posts, a same-scheme link to another host that must
  still open, and the window-origin fallback. Watched to fail against the
  pre-fix function before being kept.

### F6 — Low (functional): a draft reopened for editing took the sentence of a body the app cannot show — **FIXED 2026-12-08, confirmed by the independent pass of 2.8**

Found by the pass of 2.5. Opening a message of the Drafts folder in the
composer (`?draft=`) fills its body from the content endpoint
(`compose/prefill.ts`, flattened by `mailHtmlToPlainText`), not from the
quotable path reply and forward use. For a draft whose server copy is
encrypted in S/MIME or OpenPGP, which a client that stores drafts encrypted
leaves there, that endpoint answers since #1098 with the sentence saying the
app cannot open the message, and the composer opens with that sentence as the
draft's body. The B1-1 oversize sentence has reached the composer the same way
since 2026-07-10, for a draft whose text is over 8 MiB. Untouched, the draft is
sent as the server's copy and the sentence goes nowhere (B1-5,
[IMAP_SMTP_AUDIT.md](IMAP_SMTP_AUDIT.md) §4e). Edited, an autosave stores the
sentence as the body of the new revision, which replaces the encrypted draft
on the server, and a send carries it to the recipients unless the user deletes
it.

- **Read, not run:** the prefill, the content endpoint and the autosave were
  traced; no encrypted draft was opened in the app.
- **Why functional, not a finding:** the sentence is first-party text in the
  user's own language, in plain sight in the composer before anything is saved
  or sent, and the draft is the user's own, written by another client of
  theirs. A hostile server that plants an encrypted draft controls the draft
  already, and gains nothing from the sentence. The encrypted body was never
  readable here: before #1098 the same draft opened with an empty body, and an
  edited save replaced it the same way.
- **Accepted** under the rule of the pass, as an observation on code the delta
  did not touch (`prefill.ts`). **Upgrade path:** prefill a reopened draft
  through `getOrFetchQuotableContent`, which answers an empty body for both
  sentences, and say in the composer why the body is empty; or refuse to reopen
  for editing a draft whose `protection` hides its content. Tracked in #1100.
- **Fix (2.6), by the session that wrote it:** the second path, for both
  sentences. The first was set aside because it opens the form: the first
  edit's autosave replaces the draft on the server with an empty body, which
  loses an encrypted draft its author meant to finish in the client that wrote
  it, or a text the app never read, and an encrypted draft's payload would come
  along as an attachment of the send. `MailContentService.getOrFetchMessageContent`
  returns a `ShownContent`, whose `bodyWithheld` is set on the four returns
  that serve one of the two sentences, each from the stored state and from the
  fetch, and on no other, and `MailContentResponse` carries it. The
  flag, not the text, tells the composer: `loadComposePrefill` answers a
  `?draft=` whose content is withheld with a `WithheldDraft` before it fetches
  the attachments, and `ComposeForm` then starts no compose session and leaves
  `prefillDone` false, which every save, send, discard and leave path checks
  first. In place of the form it shows a heading that takes focus, a sentence
  saying the draft stays on the server unchanged, and the server's sentence,
  flattened to text by `mailHtmlToPlainText` and interpolated as text. The
  oversize case needs nothing more on the detail: the flag comes with the
  content of the first open, before the oversize flag is stored.
- **Regression cover:** `MailContentServiceTest` asserts the flag on all six
  sentence-serving cases and its absence on the bodies; `MailFacadeTest`
  (`shouldMarkAWithheldBody`), `MailReadControllerTest` and
  `MailContentGreenMailIT` (the oversize case over the wire) carry it out;
  `prefill.test.ts` holds that the attachments are not fetched, and two
  `compose.functional.e2e.ts` cases open an S/MIME draft, from Drafts in Czech
  and by its address in English: the composer opens no form, the notice's
  heading has focus, and the first case sends no request that saves, sends or
  deletes the draft or fetches its attachments, before or after leaving. The
  unit and e2e cases fail with the prefill's check
  switched off, and the six service cases and the facade case with the flag
  forced false, run and seen. The notice is in the per-screen a11y sweep
  (`Koncept, který nejde upravit`).
- **Heard with NVDA (2.7)** by the maintainer on 2026-12-08, in the dev app,
  on a draft of their own marked encrypted in its database. The first listen
  heard "unknown" before the heading: the composer drew its form while the
  draft loaded, the layout focused the form's heading, and the notice threw it
  away. #1102 draws no form until a `?draft=` has loaded and lets the composer
  place focus itself (`claimLandingFocus`, `lib/landingFocus.ts`), and the
  second listen heard the heading straight after the link, then both
  paragraphs. Two `compose.functional.e2e.ts` cases hold the focus trail, for
  this draft and for one that opens. The first fails without either half of
  #1102, the second without the landing claim.
- **Independent pass (2.8)** over #1101 and #1102, its method above: the fix
  holds, and no way is left for the composer to save, send, delete or move a
  draft it withholds. Two claims were looser than the code and are corrected
  above: the flag is set on four returns, not two, and only the first of the
  two focus cases fails when the form is drawn while the draft loads. The
  `Applies to` row said F6 does not arise in v0.2.2-beta.2. Its oversize half
  does, since that release predates #1101, and the row now says so.

### F7 — High (functional): in a packaged build the app's CSP disables the body frame's forwarder and the remote-image opt-in — **FIXED**

Found by the pass of 2.9. Tauri sends `app.security.csp` as a header with the
packaged `index.html` (`protocol/tauri.rs` in 2.13.1), and the `srcdoc` frame
inherits it beside its own `<meta>` policy. Up to `v0.2.2` the app's policy says
`script-src 'self'` and `img-src 'self' data:`, so the engine refuses the
forwarder in spite of its hash in the frame's policy, and refuses an `https:`
image after the user asked for it.

Measured in WebView2 (Edge 159), the shipped policy against candidates:

| App policy                                       | Forwarder runs | Opted-in `https:` image |
| ------------------------------------------------ | -------------- | ----------------------- |
| as shipped                                       | no             | blocked by CSP          |
| no policy, as in `tauri dev` and the e2e preview | yes            | requested               |
| shipped plus the forwarder's hash                | yes            | blocked by CSP          |
| shipped plus the hash and `https:` in `img-src`  | yes            | requested               |

The whole e2e build under the shipped policy, in Chromium and Edge, agrees:
Ctrl+. pressed in the body does nothing, and Load images takes the banner away
and requests no image. Under the last row's policy both work, with no violation
reported.

- **What it costs in an installed app.** With focus in the body, no key reaches
  the app: Escape, Delete, reply, next message. A link in the body does not
  open, because the relay of F1 is the same script. The frame never reports its
  height, so a long message prints only as far as the pane shows it, and the
  sheet for ticked messages waits out its five seconds. Load images and Always
  load images say they loaded and load nothing. The first and the last were
  measured; the other two follow from the script not running.
- **Since when.** Every release: the policy's two lines are the same in
  `v0.1.0`, `v0.2.0`, `v0.2.1` and `v0.2.2`.
- **Why nothing saw it.** `tauri dev` on Windows loads the page from Vite, which
  sends no policy, and the e2e preview sent none until 2.10; the listens of the body were in
  the dev app. `check-csp-parity.mjs` said a dev run enforces the production
  policy, which does not hold here; 2.10 corrected it. The packaged CSP smoke opens no message, and
  the click in a packaged app that §5 calls the final sign-off has no record.
  `tauri.conf.json` was not under `Code paths`; it is since 2.9.
- **Security impact:** none while it was open. The frame was stricter than
  claimed, and no remote image loaded.
- **Fix** (2.10). Both policies of `tauri.conf.json` name the forwarder's hash
  in `script-src` and `https:` in `img-src`, the last row of the table. The
  hash admits one first-party script and no other. `https:` is wider than the
  frame needs: a page's policy cannot single out one frame, so the main document
  may load a remote image now too. Nothing from a message can put one there (§2,
  no `{@html}` and no sink), and that is no longer backed by the policy
  ([DECISIONS.md](DECISIONS.md), "The app's own policy admits what the message
  body needs").
- **What holds it.** `mailFrame.test.ts` holds both policies to the forwarder's
  hash and to the image sources of the opted-in frame. The e2e build is served
  with the policy of `tauri.conf.json` (`packagedCsp` in `vite.config.ts`), a
  test compares the header with the file, and the remote-image suite counts
  requests instead of reading the markup alone.
- **Measured.** In WebView2, with the policy read from the repository: keys and
  a clicked link are relayed, the height is reported, the image is requested.
  With the shipped policy put back, 26 of the 53 e2e tests on the body, its
  links, images, keys and printing fail, printing and body links among them,
  which 2.9 had only inferred. With the hash and no `https:`, the test that
  counts image requests fails alone. The installed app itself was not driven.
- **Independent pass (2.11):** the fix holds.
  - **The hash grants nothing else.** `script-src` has no `'unsafe-hashes'`, so
    it covers no handler attribute and no `javascript:` URL, only a script with
    these exact bytes, and the frame's own policy still names that one alone.
  - **No message HTML and no address from a message reaches the main document.**
    The frontend has no `<img>`, `{@html}`, `contenteditable` or `style` built
    from message data; contact avatars are initials. Four functions parse message
    HTML in the main document, all with `DOMParser`: a live `src`, a `srcset`, a
    CSS `url()` and a `src` set afterwards on such a document requested nothing
    in Chromium and Edge, while `new Image()` in the page did in Chromium. So the
    absence of a sink is all that holds this, as 2.10 says.
  - **What `https:` costs beyond that.** A script already running in the main
    document could send data out in an image address, where `connect-src` stops a
    fetch. It gains no way out it lacked: it can navigate the window, and
    `opener:allow-open-url` (`shell:allow-open` before 2.65) opens any web
    address in the browser.
  - **A build that ships gets no policy from `vite.config.ts`.** Only the mode
    `e2e` adds one, only `--mode` selects a mode (`NODE_ENV=e2e` does not), and
    `beforeBuildCommand` is a bare `vite build`. The policy is in the server
    output of the e2e build and nowhere in the production one.
  - **`repeat` only ever withholds.** Every place that reads it drops the key,
    and none does more for it. Held for twenty key-downs in the body, Ctrl+. moved
    on by one message and Backspace archived one.
  - **The test claims hold.** 26 of the same 53 tests fail with the old policy,
    the image-request one alone without `https:`, and the held-key one five runs
    of five with `repeat` false. Four cases of `mailFrame.test.ts` fail with the
    old policy, two without `https:`, one with `repeat` not copied into the
    event, and the header test with the policy taken out of `vite.config.ts`.

### F8 — Low (privacy): a remote image can set a cookie that ties messages together — **FIXED**

Found by the pass of 2.11, and described here as it was then. The opaque origin
keeps the frame from reading any cookie, but it does not stop the engine from
storing and sending them. An image host that answers with `SameSite=None; Secure` gets its cookie back with the
next image loaded from it, in another message, from another sender or in
another account, and the webview's profile is kept between runs.

- **Measured** in Chromium 160 and Edge 159 with the message frame as it ships:
  the first load sent no cookie, the second one, after a reload and without one,
  sent the cookie of the first. Neither sent a referrer. Not measured in WebView2,
  which is the same engine as Edge; the pass of 2.13 measured it there.
- **Why Low.** Nothing loads without the user's opt-in, and that request already
  shows the host the IP address and usually an address made for this one
  recipient. The cookie adds the link between messages, across senders and
  accounts that use one mailing platform, and it outlives a change of IP
  address. `PRIVACY.md` names the IP address and the time of loading, not this.
- **No release has it.** Up to `v0.2.2` F7 kept every remote image out, so the
  next release would be the first.
- **Fix** (2.12). The body's iframe carries `credentialless`, in the reading pane
  and in the print sheet, which mount the same component. The engine then loads
  the frame with a storage of its own, so the profile's cookies are not sent and
  a cookie the host sets does not come back with the next message.
- **Measured** in Chromium 160 and Edge 159 against a TLS server that sets one
  cookie for all sites, one partitioned and one plain: four loads, three in one
  run and one after a reload, all without a cookie, and so was a load made with a
  cookie of that host already in the profile. The same server got it back
  without the attribute. The images load as before. Not measured in WebView2 or
  in the installed app.
- **What holds it.** `remote-images.functional.e2e.ts` reads the property off the
  frame before and after the opt-in, and fails without the attribute, run and
  seen. It does not see the header: Playwright adds the context's cookies to a
  request it intercepts whatever the frame is.
- **Residual.** An engine older than Chromium 110 ignores the attribute; WebView2
  updates itself.
- **Independent pass (2.13):** the fix holds, in WebView2 too.
  - **No cookie crosses from one message to another.** Not to another sender's
    message in the same page load, not to the same message opened again, not
    between two messages side by side in the print sheet, not after a reload or a
    restart, and a cookie of the host already in the profile is not sent.
    Without the attribute it came back in every one of
    these in Chromium and Edge, and in the next message in WebView2.
  - **Nothing stays in the profile.** After a restart the cookie store holds
    nothing of the host, and the files name it only in the cached script of the
    test build and, in Edge, in a file of the browser's own that WebView2 did not
    write. **Corrected in 2.15:** a host that sends `Strict-Transport-Security`
    does stay, as a hash of its name in `TransportSecurity`, and WebView2 heeds it
    after a restart. An image cannot read it back: that takes an `http` address,
    which the sanitizer drops and the frame's policy blocks, a redirect to one
    included.
  - **Corrected: within one message the cookie is sent.** A later image, or the
    target of a redirect, carries the cookie an earlier image of the same message
    got. 2.12 loaded one image at a time and could not see it; the threat model
    said that a loaded image sends no cookie. It tells the host nothing, since
    the images of one message arrive together anyway.
  - **Corrected: the attribute does not do it alone.** 2.12 credited it with a
    storage of the frame's own. A `credentialless` frame without a sandbox got the
    cookie of the frame before it, for as long as the page stayed loaded, which in
    the app is as a rule the whole run. It is the opaque origin that divides one
    message from the next, and the attribute that keeps the profile out. The
    sandbox is held by the suites: with `allow-same-origin` added nine tests of the
    link, shortcut and remote-image suites fail.
  - **No referrer and no cache tie.** No image request carried a referrer. An
    image at an address both messages share was fetched anew each time, with no
    `If-None-Match` or `If-Modified-Since`, with the attribute and without it.
  - **The test claim holds.** Without the attribute the one test fails and the
    other fourteen of the file pass.
  - **What still ties messages together** is not a cookie: F9.

### F9 — Low (privacy): until the page loads again, the network stack still ties messages together — **FIXED for the reports, ACCEPTED for the TLS session**

Found by the pass of 2.13, and described here as it was then. The fix of F8
divides cookies by message. Two other
things an image host can leave behind are divided only by page load, and the app
is one page for as long as it runs, reloads aside.

- **Network error reports (NEL).** A response with `Report-To` and `NEL` headers
  asks the engine to report later requests to that host, successful ones too, to
  an address the response names. An image in one message set such a policy, with
  an identifier in the address; the images of the next message, from another
  sender, were then reported to it. In WebView2 with the app's own arguments one
  report listed the image addresses of both messages. That is what F8's cookie
  gave away, and the report can go to a host that neither message names.
- **TLS sessions and connections.** The next message's images use the same open
  connection, or, once it is closed, resume its TLS session. A server can tell
  the client by the session it issued.
- **Measured** in Chromium 160, Edge 159 and WebView2 159, with the attribute.
  After a reload and after a restart neither came back: no report went to the old
  address, and the first connections were new sessions. Without the attribute the
  error policy was stored in the profile, and in Chromium and Edge it still
  reported after a restart, so the fix of F8 already bounds this one.
- **Why Low.** As F8: nothing loads without the user's opt-in, and the request
  already shows the IP address and usually an address made for this one
  recipient. It is narrower than F8 was, since it ends with the page.
- **No release has it,** for the reason given under F8.
- **Fix** (2.14), for the reports. `webview_browser_args` in
  [lib.rs](../frontend/src-tauri/src/lib.rs) names `NetworkErrorLogging` in its
  one `--disable-features` switch, beside the three features it already named.
  The engine then keeps no such policy and sends no report.
- **Measured** in WebView2 159 with the whole argument list read out of
  `lib.rs`: with the entry no report left within the minute the engine waits
  before it sends one, nor with that wait cut short, and every image loaded that
  the frame's policy admits. With the arguments of `ff04bf77` the reports came,
  one of them with images of both messages. Not measured in the installed app.
- **What holds it.** `webview_args_turn_off_network_error_reports` looks for the
  entry inside the switch and fails without it, run and seen;
  `webview_args_repeat_the_defaults_they_replace` holds that there is one switch.
  Both run in the Tauri (Rust) job of CI (#1191). `lib.rs` is
  under the `Code paths` of [UPDATER_AUDIT.md](UPDATER_AUDIT.md), not of this
  audit.
- **Residual, accepted by the maintainer** (2026-12-22): the TLS session and the
  open connection. The server learns that two loads came from the same running
  app, which the IP address mostly tells it already, and it ends with the page.
  No switch divides it per frame, and the way round it is a downloader of the
  app's own ([DECISIONS.md](DECISIONS.md), "An image host may recognise a running
  app by its connection").
- **Independent pass (2.15):** the fix holds.
  - **No report leaves.** With the arguments of `788a2646` none came, neither in
    66 seconds at the engine's own delay nor with the delay cut short, a reload
    and a restart included. With those of `ff04bf77` images of the second message
    were reported to the address the first one had set, in both runs. The images
    loaded alike in all of them.
  - **The tests hold what they claim.** The new one fails with the entry removed,
    in a second switch or outside the switch, and the second switch fails
    `webview_args_repeat_the_defaults_they_replace` too.
  - **Corrected: a third thing is left behind.** An image can answer with
    `Alt-Svc` and name a port of its host for HTTP/3. The webview tried that port
    for an image of the next message, so a port given to one client tells the host
    what a resumed TLS session tells it. It has the same bound: the first image a
    host got after a reload or a restart did not try the port it had named before,
    while without `credentialless` it did after both. A connection begun before the
    reload was still retried just after it. **Accepted** by the maintainer (2026-12-22) with the TLS session.
    `--disable-quic` stops it, measured, and would leave the TLS session, which
    says the same.
  - **Nothing else crossed over.** No cookie, no `If-None-Match` for an address
    both messages share, which was fetched anew, and no client hint.
  - **The privacy policy stays true.** Both halves say that the host sees the IP
    address and the time of loading, and neither says that it cannot connect two
    loads.

### Observations of 2.11 and 2.12 (recorded, not chased)

- **A held Delete deletes message after message** (Low, functional). Twenty
  key-downs at thirty a second in the body deleted twenty messages: the first
  closes the open one, focus goes to the next row, and the row's own handler
  goes on. The list alone does the same, in every release. Backspace and Ctrl+.
  drop a repeat for this reason, and so does Delete in the conversation list and
  the search results; it does not in `globalShortcuts.ts` or in
  `MessageList.svelte`. The fix did not touch either,
  and relaying `repeat` changes nothing here, but until F7 was fixed the key did
  nothing in the body of an installed app. The messages go to the trash, and
  deleting from the trash asks first. **Fixed** with 2.14 (#1186): both places
  drop the repeat, as Backspace does, and with either guard taken out the tests
  that hold the key send more than one delete.

- **A ticked message can print late and cut** (Low, functional; found while 2.12
  was tested). In Edge the frame of the print sheet sometimes never reports its
  height: the forwarder measures 0 on `load`, before the frame has its size, and
  the `ResizeObserver` meant to follow up does not run in a frame off screen. The
  sheet then waits out its five seconds and prints that body at its on-screen
  height. 22 of 120 prints without the fix of F8 and 20 of 120 with it, under
  load; none in the headless shell the suites use. In an installed app F7 made it
  every print. **Fixed** in 2.16 (#1188) but for one state, below. The
  cause was wider than recorded: before the frame has its size its width is 0,
  and the height is then 0 or that of text at no width, 801 pixels against 466
  in the test message. The second was reported and printed: too tall for text,
  and it would be too short for a body made of images. The forwarder now reports
  nothing while its width is 0 and measures again on a timer until it has one, at
  most ten times over about five seconds. It posts the same message as before, the
  parent and the sandbox do not change, and both policies name the new hash. In
  Edge 159, with eight workers: 25 of 120 prints without a height and 23 more
  with the early one before the fix, none of either in 240 after it, nor in 48
  with the display scaled to 125 and 150 percent. Not run: WebView2 and the
  installed app.
  - **Independent pass (2.17): the fix does what it checks for.** In WebView2,
    before it, 3 of 120 prints of the test message had no height and 3 the early
    one, and 17 of 36 prints of eight messages had a wrong or a missing height
    among them. After it there was none in as many, nor in 60 at 150 percent.
  - **One state it leaves out** (Low, functional; fixed in 2.18, below). The frame can have its
    width and the document no layout yet: `innerWidth` is 638, all the text is
    there, `document.body.offsetWidth` is 0, a loaded image measures 0 by 0, and
    `scrollHeight` is the height of the frame's own box. The forwarder posts that
    as the height, the timer stops, and a long message prints as far as the box
    shows it: 518 of 6264 pixels. In WebView2 7 of 809 prints of a long message
    were cut so, 6 of 600 under load and 1 of 209 in one window with nothing else
    running. In 10 more the `ResizeObserver` put it right before the print. The
    state is older than the fix. It is recorded and not chased: it costs the end
    of a printed message, and nothing leaves the boundary.
  - **Corrected: the runs of 2.16 could not see it.** The test message has 85
    pixels of text in a box of 466, so the 466 above is the box and not the
    message, and a cut print of it looks like a whole one. The e2e test prints the
    same message. The 801 is the second message of the test folder; the first, which
    the e2e test prints, is 1361 at no width.
  - **Corrected: ten measurements, not ten more.** The first is on `load` and nine
    follow, after 10 ms and then twice as long each time. The last wait runs from
    2.6 to 5.1 seconds, and the sheet stops waiting at five. A width staged to come
    after 2.7 seconds was measured too late, and the print had no height. No print
    in WebView2 took longer than 1.2 seconds, so this was not seen outside the
    staging.
  - **A message gains nothing from the timer.** The sanitizer keeps no `id` and no
    `name`, so none can stand in for `document.body` or for the forwarder's own
    names, and no style that could take its width. The timer stops by itself, and
    a frame posts each height once.
  - **The parent's check holds.** NaN, infinity, zero, a negative number, a string,
    an array and null leave the frame at its height or at the last valid one; what
    is too large becomes 20,000 pixels; the page and another opaque frame are not
    heard.
  - **The reading pane needs no timer.** With no width for seven seconds, by
    `display: none` or a width of 0, the frame reported nothing, and the right
    height about 20 ms after it was shown, from the `ResizeObserver`. Squeezed to
    nothing later, it keeps the last height, where before the fix a print then got
    20,000 pixels.
  - **The test claims hold.** With the fix reverted, or the timer alone taken out,
    three unit tests and both e2e tests fail; without the check of the width, one
    of each.
  - **Upgrade path, taken in 2.18:** ask `document.body.offsetWidth` instead of `innerWidth`. It
    is 0 in both states, and with it none of 840 prints of the long messages was
    cut in WebView2. Bound the wait as well, so that a measurement falls just
    before the sheet's five seconds, and print a message longer than its frame in
    the test. The hash changes again.
  - **Fixed for that state** (2.18, #1190), confirmed by the pass of 2.19. The
    forwarder asks the width of the body, which is 0 until the document has a
    layout, and measures again at least every 320 ms for about five seconds, 21
    times at most, so that a layout that comes late in that time is measured
    within it. The message it posts, the sandbox and the parent do not change.
    Measured with a message of sixty paragraphs and one of four images, the script
    before and after side by side: in WebView2 159 4 of 812 prints were cut before
    and none of 1966 after, nor any message in 237 prints of eight; in Edge 159
    14 of 97 before and none of 191 after. The e2e test now prints a message
    longer than its frame. Its new case fails with the script of 2.16, and all
    three fail without the timer. Not run: the print dialog, paper and the
    installed app.
  - **Independent pass (2.19): the fix holds.** Every control showed cut prints
    and the fix none. Long messages printed one at a time in WebView2: 84 of 2218
    cut before, 0 of 2216 after, at 100 and at 150 percent; in Edge 29 of 1167
    before, 0 of 1147 after. Prints of eight messages in WebView2: a cut one in 1
    of 301 before, in none of 321 after. After the fix no frame reported a second
    height.
  - **No message can take the body's width.** Forms, images and objects named after
    `body` or `offsetWidth`, styles, a `hidden` or `dir` on a second `<body>`, a
    `<frameset>`, SVG, MathML and `<template>` around a style: the sanitizer leaves
    none of it, and the body kept the width of its frame less its margins. The
    check is a read, so there is nothing else in it to gain.
  - **The timer is bounded and cheap.** A frame without a width asks 21 times in
    about 5.3 seconds and stops. On a table of three cells spanning a thousand
    columns with twenty thousand paragraphs the first ask took 82 ms and the rest
    a fraction of one, since the layout is kept. Shown again, it reports its height
    through the `ResizeObserver`.
  - **Made precise: how late is still in time.** A layout staged 4.7 seconds after
    the document started was measured and printed whole; at 4.9 it was not, because
    the next ask falls past the sheet's five seconds.
  - **The test claims hold.** With the script of `2a79678f` three unit tests and the
    new e2e case fail; without the timer four and all three; without the check of
    the width two and two. In full Edge two of the three new e2e cases fail with the
    fix in place, where their comment says they say nothing: the staging does not
    reach the frame, so the message stays short. The suites do not run there.

### Observations of the pass of 2.19 (recorded, not chased)

Both are older than #1188 and #1190 and the same with the script before. They
cost the end of a printed message and nothing leaves the boundary. 2.20 changed
both; what the pass of 2.21 found left of them, and 2.22 fixed, is below.

- **A message is measured at the width of the screen and printed at the width of
  the paper** (Medium, functional). The frame gets the height its document has on
  screen. Where the paper is narrower the text wraps into more lines, does not fit
  that height, and the end is missing with nothing to say so.
  - **The open message** (Ctrl+P) is measured in the reading pane. With the
    message alone in a window 1280 pixels wide the body is about 890, and on A4
    the last 12 of 60 paragraphs were missing, in WebView2, Edge and the headless
    shell alike, and on Letter in the headless shell. From a window 1900 pixels
    wide 25 were. It came out whole on A4 and A3 landscape. This needs no timing:
    every such print is cut.
  - **The ticked messages** are measured at 180 mm, which app.css calls about the
    printable width. On A4 with margins of 10 to 25 mm and on Letter they came out
    whole. On A5 17 of the 60 paragraphs were missing, and on A4 at a scale of
    125 percent 10.
  - **Up to `v0.2.2`** an installed app cut more than this, at the height of the
    pane, since no height was reported at all (F7).
  - **Why no test saw it.** The e2e test of a long open message counts sheets and
    expects more than one, which a cut print also has.
  - **Upgrade path, taken in 2.20:** measure at the width of the paper, or add to the
    height what the narrower paper can take, and look for the last line in the PDF.
  - **Fixed in part** (2.20, #1196; the pass of 2.21). The body has one of
    three widths on paper, 400, 640 or 960 pixels, by the width of the paper, and
    the forwarder reports the height of its document at each of them. It sets the
    width of its own document for that and takes it off again before anything is
    painted. 2.20 called the height exact, so that neither the end is cut nor blank
    sheets are added. The pass of 2.21 found that false for ordinary text: the
    printed frame gives its lines less width than it measured with.
  - **Found with it: images.** An image as wide as the body grows with the paper
    where text shrinks, so ticked messages of large images, measured at 638 pixels
    and printed at about 677, lost their end on A4 and on Letter. The same fix
    covers it.
  - **Found with it: a trusted sender's message could print cut every time.** The
    choice to load remote images was seeded in an effect after the first render, so
    the frame got the document without images and at once the one with them. In Edge
    the second document then often had no layout for good, and so no height: 8 of 14
    prints were cut. The choice is now made on the first render, from the same
    allow-list value, and the frame gets one document; 14 of 14 printed whole. Since
    `MessageDetail` and `MessagePrintSheet` mount one component per message, a
    choice made for one message cannot reach another.
  - **Measured.** A message of sixty paragraphs and one of five images, open and
    ticked, from windows of 900, 1280 and 1920 pixels, on A4 portrait and landscape,
    A5, Letter and A4 at 150 percent, in two text sizes, with the last line looked
    for in the PDF: 16 of 34 prints were cut before in the headless shell and none of
    34 after, there and in Edge 159. In WebView2 159, in a window never shown and with
    the mock backend, 32 of 32 printed whole. The message of sixty paragraphs was one
    sentence repeated, which breaks at the same places in the narrower frame, so none
    of these prints could show what is left. With the code before the fix, the new
    e2e tests for A4 and A5 find a document taller than its frame from the wide
    window and 1358 blank pixels from the narrow one. Not run: the print dialog,
    paper and the installed app.
  - **What it leaves.** A height is still capped at 20 000 pixels, about twenty
    sheets.
- **A frame that never gets to measure itself prints cut** (Low, functional). The
  forwarder begins on `load` and stops after about five seconds, as the sheet does,
  so two things leave a long message at its height on screen.
  - **A remote image that never answers** holds `load` back for good. The sheet
    waits out its five seconds and prints the first 7 of 60 paragraphs; the open
    message prints the same. Only a message whose images the user allowed can do
    this, and only to its own print.
  - **A window out of sight.** In Edge a minimized window lays nothing out. When it
    came back after eight seconds the print began at once, before the height was
    there, in 4 of 4; after two seconds the height came first. WebView2 in the
    throwaway window kept the page visible when it was minimized and printed it
    whole. Its page can go hidden under other windows, which was seen and could not
    be repeated on purpose.
  - **Upgrade path, taken in part in 2.20:** begin to measure before `load`, count the
    sheet's wait only while the page is visible, and say so when a body prints
    unmeasured.
  - **Fixed for the image** (2.20, #1196), confirmed by the pass of 2.21 but for
    the last lines, which it loses like any other message. The
    forwarder measures from `DOMContentLoaded` on and says whether the document has
    loaded. The sheet still waits for `load` or its five seconds, and then prints the
    message whole without the image. Seen with a server that takes the connection and
    never answers, in the headless shell, Edge and WebView2. **Open:** a window out of
    sight, as before.

### Observations of the pass of 2.21

The first is fixed in 2.22, the others are recorded and not fixed. None of them
reaches confidentiality or integrity: they cost a printed message part of its text or
its shape, and nothing leaves the boundary.

- **A long message still prints without its last lines** (Medium, functional,
  **fixed** in 2.22). The document is measured at 640 pixels with no scrollbar, so its lines
  have 616. The frame comes to the print with the vertical scrollbar it has on
  screen, and keeps it: with the scrollbar's 15 pixels gone the text wraps into more
  lines, which no longer fit the measured height, so the scrollbar stays. The widest
  line that still fitted in print was between 598 and 602 pixels in WebView2, Edge
  and the headless shell, and 616 once the scrollbars were turned off.
  - **How often.** Eight messages of prose, 8 to 60 paragraphs, in WebView2 at display
    scales of 100 and 150 percent. Cut, of 16 prints each:

    | Print              | Before #1196 | #1196 | Candidate |
    | ------------------ | ------------ | ----- | --------- |
    | Ticked, A4         | 0            | 8     | 0         |
    | Ticked, Letter     | 0            | 9     | 0         |
    | Ticked, A5         | 16           | 15    | 0         |
    | Open, A4           | 16           | 11    | 0         |
    | Open, Letter       | 16           | 10    | 0         |
    | Open, A4 landscape | 0            | 6     | 0         |
    | Open, A5           | 16           | 15    | 0         |
    | Open, A4 at 150 %  | 16           | 15    | 0         |

    Edge at 100, 125 and 200 percent gave the same picture: 126 of 192 prints cut,
    118 before and none with the candidate.

  - **How much.** At most 67 words on A4 and 160 on A5, where the open message used to
    lose up to 430 and 1144. So #1196 leaves the open message much better off, and
    the ticked one on A4 and Letter, and the open one on A4 landscape, worse off:
    those printed whole.
  - **Why no test saw it.** The e2e message repeats one sentence, and Playwright hides
    the scrollbars of its headless browser. With the scrollbars shown the suite still
    passes; with them shown and prose for the body, three of its four paper cases
    fail, A4 from both windows and A5. The image in that message is also not "wider
    than any paper", as its comment says: the sanitizer drops `width` and `height`,
    and what is left is one pixel.
  - **Upgrade path, taken in 2.22:** keep the scrollbar out of the print. The candidate adds
    `@media print{html{overflow:hidden}}` to the frame's own style, which moves the
    three style hashes in `mailFrame.ts` and neither policy of `tauri.conf.json`. It
    was tried in a copy only, where a few prints ended with one blank sheet. The e2e message has to become prose, with the
    scrollbars shown.
  - **Fixed** (2.22, #1198) and confirmed by the pass of 2.23, but for a last line at
    some display scales (below). The candidate, as it was
    tried: `@media print{html{overflow:hidden}}` ends the frame's own style, and the
    three style hashes in `mailFrame.ts` follow it. The script, its hash and
    `tauri.conf.json` do not change. Nothing on screen does either.
  - **Measured.** Eight other messages of prose, 8 to 60 paragraphs of 8 to 97 words,
    open and ticked, on A4 both ways, Letter, A5 and A4 at 150 percent, at display
    scales of 100 and 150 percent, with every paragraph looked for in the PDF. With
    the fix none of 160 prints in the headless shell with its scrollbars shown, 224
    in Edge 159 and 171 in WebView2 159, in a window never shown, was cut, though two
    in Edge had a blank body, the third observation below; before it 24 of 32 in the headless shell and 62 of 64 ticked ones in Edge did. In
    WebView2 21 further attempts ended before the app had loaded. A
    blank sheet still follows some messages, about one print in ten, as it did before.
  - **The e2e tests** now show the scrollbars, print prose and an image that is wider
    than the paper by its own size, and cover a ticked message on A4 and A5. Against
    the code before this fix five of their six paper cases fail. Not run: the print
    dialog, paper and the installed app.
- **A long message leaves a sheet empty before it begins** (Low, functional), older
  than #1196 and the same with the code before it. A body that does not fit under
  the header starts on the third sheet: the header is alone on the first and the
  second is empty. A short message gets the same from a tall window, since a body is
  never measured shorter than its frame on screen: two paragraphs take four sheets on
  A4 landscape, two of them empty. A line that falls on a sheet break is printed in
  two halves, one on each sheet.
- **Now and then a ticked message comes out of WebView2 as empty sheets**
  (functional, not weighed yet), older than #1196. Its header prints and the body's
  sheets are blank: 10 of 200 prints with the fix and 6 of 200 before it, none of 120
  in Edge. It looks like a frame that was not painted yet: with one second of waiting
  before the print it was none of 120, against 1 of 120 without. 2.22 saw it in Edge
  too, in 2 of 80 ticked prints while three engines printed at once, and in none of
  64 on a computer left alone. The window was never
  shown, so whether the app on screen does it is not known and has to be tried first.
  **Explained** by the pass of 2.23 (below): not a frame that was not painted yet but one
  taken away too early, and the real print preview does not do it.
- **A huge message with an image that never arrives keeps its frame busy** (Low,
  functional). The timer counts its waits and not the work between them, so "about
  five seconds" holds for a message that lays out quickly. A table of 4000 rows took
  23 seconds of work, against 1.4 before. The app does not stall: the frame has a
  process of its own, and only a message whose images the user allowed can do it.
- **Narrow bands.** A margin of 12.7 mm leaves A4 698 pixels, just under the limit of
  700, so the body gets the 400 of A5 and covers about half of the sheet. Nothing is
  lost by it.
- **A print moves the reading position of the open message** (Low, functional), older
  than #1196. After a print the body stood at 0 before the fix and now stands near
  where it was, 2537 for 2000, in Edge and the headless shell. The reading cursor of
  a screen reader was not tried.

What held:

- **The posted heights.** Too few or too many, strings, objects, negatives, `NaN` and
  the infinities are refused or clamped, and a billion becomes 20 000. One shape gets
  past the check, an array of three holes, which `every` skips: the print then has
  `undefinedpx` for a height and shows less of that one message. It takes a script in
  the frame, which the policy blocks, and such a script could post three small heights
  as well.
- **The width and the scroll position.** The script sets the width of its own document
  and takes it off in the same task. A body scrolled to its end while an image hung
  never moved in any painted frame, eight presses of PageDown and one of End landed
  where they do without the fix, and focus and a selection inside the body stayed.
- **Remote images.** With nobody trusted no host was asked. With one of three ticked
  senders trusted only that one's host was. Load images pressed on one message did not
  carry over to the next, nor to the same one opened again.
- **Images and trusted senders.** Messages of large images, and of a sender whose images
  always load, printed whole on A4 and Letter where the control cut them.

### Observations of the pass of 2.23 (recorded, not chased)

The fix holds. Of 3658 prints of prose with a body on them 12 lost anything at the end,
all of them prints of one message and only its last line. With the code before the fix
it was 3089 of 3665. None of what follows reaches confidentiality or integrity, and none
of it is new with #1198.

- **With large text and a display scale of 125 to 175 percent the last line can be cut
  into** (Low, functional). At those scales the engine gives letters on screen slightly
  other widths than on paper. A word that just fits when the height is measured goes to
  the next line in print, and the message is one line longer than its frame.
  - **How often.** 41 of 3258 prints with the large text size at 125, 150 and 175 percent,
    in all three engines, open and ticked, on A4 both ways and at 150 percent and on A5.
    None of 9988 at any other combination, 100 and 200 percent and the two smaller sizes
    included.
  - **How much.** The line stands two or three pixels too low, so its letters lose their
    lower part. In one message the whole last line was gone. The real preview has it too:
    six messages that the PDF cut were cut there.
  - **The cause was read off the lines.** Between the screen at the print width and the
    paper 14 of 146 lines differed in one of the messages, 12 of 206 and 1 of 48 in two
    others, and none in a message at 100 percent.
  - **Why no test sees it.** The suite runs at a scale of 100 percent.
  - **Upgrade path, not tried:** a line of reserve in the height, for the price of a blank
    sheet now and then, or a frame a few pixels wider on paper than it was measured.
- **A table wider than the paper loses its columns on the right** (Low, functional), the
  same with the code before the fix. On screen the frame scrolls to them. Of a table with
  14 columns A4 showed 8, on its side 12 and A5 5. A body scrolled sideways came out over
  the DevTools protocol from where it stood, without the columns on the left.
- **Why a ticked message can come out with a blank body.** This is the
  cause of what 2.21 and 2.22 saw. The sheet is removed on `afterprint`. A print over the
  DevTools protocol sends that event once the page itself is drawn, while the body's
  frame, which has a process of its own, is still drawing. A heavier message loses that
  race: one with a table of 40 rows came out blank in 40 of 40 prints in Edge and 40 of 40
  in WebView2 with nothing else running, and in none of 80 with the event held back. Thirty
  paragraphs of prose came out whole in 80 of 80 on an idle computer, and up to 40 of 450
  ticked prints were blank with twelve browsers at work, the control alike.
  - **The app is not known to do it.** With the real preview the event comes only after the
    dialog has closed, and 37 of 37 previews had the body, 20 of them of that table. The
    prints of 2.21 went over the protocol. The system print dialog was not tried.
  - **Upgrade path, if it shows there:** keep the sheet a moment longer than `afterprint`.
- **An open message that was scrolled can lose its beginning in the same way of printing.**
  As much is missing at the top as was scrolled past: after two presses of PageDown in 38
  of 48 prints over the protocol in WebView2, in a window on screen 1000 pixels wide at 200
  percent. With the code before #1196 it was none of 24 there, and 1 of 30 at 150 percent
  in a window never shown, so #1196 made it frequent, and #1198 did not change it.
  - **The app is not known to do it.** The real preview had the whole message in 39 of 39,
    20 of them at 200 percent.
  - **Upgrade path, tried in a copy only:** the forwarder scrolls its document to the top on
    `beforeprint`. None of 24 prints lost anything, against 15 of 24 without. It moves the
    script's hash in `mailFrame.ts` and in both policies of `tauri.conf.json`.

What held:

- **The three hashes** match the literal, the script and its hash did not move, and the
  style is the old one with the one rule after it. The app's own policy admits it, since
  its `style-src` allows inline styles.
- **Nothing changes on screen.** 58 pairs of screenshots, with and without the fix, of
  seven messages at three display scales, both scrollbars among them, were the same to the
  byte, and so were the sizes and the scroll range the frame reports.
- **Content wider than the frame** is not lost where it was not before. In no print of a
  table did the fix show fewer cells than the control, scrolled sideways or not; it often
  showed more.
- **The tests.** The suite passes with the fix. Without it five of the six paper cases of
  `print.functional.e2e.ts` and the three new unit tests fail, as 2.22 says.
- **A blank sheet at the end** followed 137 of the 3658 prints, less than the one in ten of
  2.22.

### Observations of the pass of 2.9 (recorded, not chased)

- **A held Ctrl+. in the body runs down the folder** (Low, functional). The
  shortcut drops an auto-repeat, but the relay does not carry `repeat`. Forty
  repeats at thirty a second went from the fourth message to the
  twenty-fifth, and each one opened is marked read. #1178 names the gap. An
  installed app was spared it by F7. **Fixed** in 2.10 with F7: the forwarder
  relays `repeat`, and a test that counts the messages opened failed five runs
  of five with the relay of it taken out.
- **An opt-in no longer touches the next message's frame.** Until #1178 a message
  opened from the cache reused the instance before it, and its first `srcdoc` was
  built with the previous message's Load images still on, replaced by the
  blocked one in the same update. Measured with the per-message mount taken out:
  the live `src` is written once and no request leaves. With it, the live `src`
  is never written.

### F10 — Medium (functional): parts of a message neither shown nor listed — **FIXED 2026-12-26**

The body and the list of attachments are two walks over the same message, and each decided by its
own rule. What neither claimed was lost, and nothing told the user. Found by a review of the whole
project, with raw messages run through both walks:

- the body took the first text of a `multipart/mixed` and stopped, so a text after a picture
  (Apple Mail) or a mailing list's footer was dropped;
- a text or HTML part with a file name and no `Content-Disposition` was skipped by the body for its
  name and by the list for its type;
- an encapsulated message with no name and no disposition, as a bounce returns it, was not listed,
  nor was any other nameless file, nor a `text/calendar` that was the message's only content;
- a nameless text sent with `Content-Disposition: attachment` was taken for the body when it came
  first, and the message's own text was dropped.

- **Fix:** one rule, `MimePartExtractor.isBodyText`, read by both walks. The body is every text it
  names, in order; the list is what is left (`listedAs`), but for a signature, the control parts of
  an encrypted message and of a delivery report, another text form of a text already shown, and a
  nameless picture the HTML of the message may show.
- **The pass over 2.28**, by a session that had not written it, read it before its merge and found
  files the rule still dropped: a nameless file with a `Content-ID` or in a `multipart/related`
  was taken for a picture, a picture was left out of a message with no HTML to show it, an
  invitation was left out beside a blank text, a second text of a `multipart/related` was neither
  read nor listed, and so were the files of a message that is itself a `message/rfc822`. Each is
  listed since 2.29. An invitation is listed beside its text too, since the app shows none; one
  the message attaches as a file as well, as Google does, is listed twice. It also found the text
  of the first message of a mailing list's digest read into the digest's own; an inner message is
  read only when the outer one has no text at any level.
- **Security:** `MailContentService` sanitizes each text by itself and joins the results, so
  markup one part leaves open does not reach into the next, and plain text is still escaped, never
  parsed (F3); the pass confirmed it with eight unclosed constructs. The texts kept share the 8
  MiB of B1-1. One reading of a body reads at most 100 texts and about 16 MiB of them
  transfer-decoded, whatever is kept and however deep they are, which bounds memory and not what
  the server sends: base64 padded with empty lines is fetched whole (20 MB for six characters,
  run). A text in uuencode is the exception, whose decoder holds a line whole (B1-34 of Boundary 1, fixed at 2.39; added at
  2.38), and so was a message the server describes in an unusual form, which was read whole before the bound counted any of it (B1-35 of
  Boundary 1, Medium, availability, fixed at 2.41; added at 2.40). A text that cannot be decoded was not counted in the 16 MiB (Low, corrected at
  2.42, fixed at 2.43); in 2.28 the bound of 100 held neither across nested multiparts nor for a text left out. A
  first text over the cap still withholds the body.
- **Limits.** A later text that does not fit, or whose transfer encoding cannot be decoded, is
  left out and only logged. One whose fetch the server refuses used to be left out too, since Angus reports it as an
  empty text; since 2.43 it keeps the message from opening, and nothing is stored. A nameless picture in a message with HTML is not
  listed even when the HTML does not name it or it is too large to show. Texts past the hundredth
  are neither shown nor listed. When a form of a
  `multipart/alternative` cannot be decoded, another one is shown, and a picture that cannot be is left out, neither shown nor
  listed (since 2.41; each used to cost the whole message, Low, functional). HTML left out so is not listed either, and it still
  counts as HTML for the pictures beside it, so a nameless one of them is neither shown nor listed (read). A fetch the
  server refuses in the middle of base64 looked like damage, so HTML or a picture could be missing from the stored body for that reason
  (Low, added at 2.42, fixed at 2.43, [IMAP_SMTP_AUDIT.md](IMAP_SMTP_AUDIT.md) §5). A
  first text that cannot be decoded and has no other form still keeps the message from opening. The `start` parameter of a
  `multipart/related` is not read, so a text before the root is shown and the root listed; and
  when its first text is blank, the second is both shown and listed. Nameless style sheets and
  fonts are listed as files. Parts below the 20th level are not walked. A text in quoted-printable
  with some 20,000 soft line breaks in a row overflows the stack of Angus's decoder, and the
  message does not open: so it was before for the first text of a body, and is now for a later one
  too (Low, fixed at 2.37). Nothing is fetched again: a body and a list of attachments stored
  before the fix stay as they are.
- **Regression cover:** `MimePartExtractorLeavesNothingOutTest`, and over the wire
  `MailContentGreenMailIT`. Fourteen parts of the 2.29 change were taken out or altered one at a
  time, and each failed a test (run).

### F11 — Medium (functional): the quote of a reply sets every line apart by an empty one — **FIXED 2026-12-26**

Found by the pass of 2.33, in #1222, which is in no release yet. `HtmlSanitizer` returns its result
with jsoup's pretty print, as it has since the first release, so the stored body holds a line break
and an indent of the sanitizer's own before each block and after each `<br>`. Before 2.31 that hid the
fault that change describes; the text nodes it adds now come on top. Both versions run on what
`HtmlSanitizer.sanitize` returns, on jsoup 1.24.1, and the new one also through `prepareReply` over
GreenMail:

- `<div>Hello,</div><div>see you.</div>`, the way Gmail writes lines, gave two lines and gives two
  lines with an empty one between them; so do list items and table rows;
- `First.<br>Second.<br><br>Third.` gave one empty line after the first and two after the second, and
  gives one after each, so the end of a line and the end of a paragraph are no longer told apart;
- a quoted line can begin with the sanitizer's indent, and the cells of a table come one to a line,
  as before 2.31.

So 2.31 is **corrected**: the lines of a stored body did not run together. They did in a `<br>` inside
`<pre>` (run) and between two plain texts that #1221 joins (read), and an own `\n` of the sender's did
break a line; those three are fixed. The tests of #1222 hand the method raw HTML and not a sanitized
body, which is why they pass. On raw HTML a text right before a nested block still runs into it
(`Hello,<div>second`), so the comment that an element which starts a line in the message starts one
in the quote is not exact either. The rules are the frontend's but at the edges, where the two
languages trim different characters; 20,000 random bodies found nothing else (run).

`mailHtmlToPlainText` took quadratic time in a run of blanks, 2 s for 80,000 of them (run; Low, older
than 2.31): its `/[ \t]+\n/g` lacked the guard the backend's pattern has. It runs on a body the user
opened as plain text or as a draft.

**Fix (#1227):** `HtmlPlainText`, a class of its own in the backend, and `mailHtmlToPlainText` walk
the tree once by the same rules. White space of a text outside `<pre>` is one blank, as in a
browser, and none at the start of a line; a block starts a line and ends one, `<br>` ends one, a
paragraph has an empty line around it, and cells stand apart by a blank. Bodies already stored need
nothing, since only what is read off them changes. Turning the pretty print off would not have
helped those.

**Regression cover:** `HtmlPlainTextTest` and `content-sanitizer.test.ts` run the vectors of
`backend/src/test/resources/text/html-to-text-vectors.json`, each on the message and on what
`HtmlSanitizer` makes of it, which the backend's test also compares; 13 of the 18 failed on the old
code of either side (run).

**Confirmed by the pass of 2.36.** 20,009 bodies as `HtmlSanitizer` stores them, 20,000 of them
random and nine written like the mail of Outlook, Gmail, Apple Mail, Seznam and a newsletter, give
the same text on both sides, white space at the ends apart, and 133 differ from what Chromium itself
calls the text of the body; those looked at differ in blanks beside a no-break or a zero-width
character (run). The 13 failures repeat, and hostile shapes of up to a million characters take linear
time: at most 67 ms in the backend and 304 ms in the frontend, and 1.8 s there for 50,000 nested
blocks (run). One statement is narrower than it reads: **cells stand apart by a blank** when their
text stands in them directly. A cell that holds a paragraph, as every table written in Outlook or
Word does, is a paragraph in the quote too, on lines of its own with an empty line between.

### F12 — Medium (functional): links shown as dead text, and pictures that leave nothing behind — **FIXED 2026-12-29**

Found by a check of the whole project on 2026-12-26, on code that every release so far carries.

**Links.** `HtmlSanitizer.isSafeLink` read an address with `URI.create`, which refuses a space, a
bar, a brace, a percent that escapes nothing and a second `#`, and the safelist itself drops an
address that begins with two slashes. Browsers and other mail programs open all of these, and mail
from shops, trackers and forms is full of them. Such a link lost its `href`: it could not be opened,
and a screen reader did not call it a link.

**Pictures.** A picture that is not shown (one over `http`, one that did not come with the message,
one of a type the app does not show) was removed with its `alt`. A link made of that picture alone
was then a link with no name.

**Fix (#1270):** `linkAddress` reads an address the way a browser does before the safelist sees it.
Blanks around it and line breaks inside it go away, two slashes at the beginning mean `https`, a
backslash in the path of a web address is a slash, and what a URI cannot hold is written as its
percent escape. The gate at the end, `isSafeLink`, is what it was: an absolute URI of `http`,
`https`, `mailto` or `tel`, or no `href`. The text of a dropped picture stands in its place in both
sanitizers, escaped as any text; one without a text only goes away. A picture that waits for the
user to load it keeps its text on itself, as before.

**Security:** no scheme is added. The scheme is read after the blanks and line breaks are gone, so
`java\nscript:` is `javascript:` and is refused. More addresses now reach the program that opens
links, but in none of them is there a double quote, an angle bracket, a blank or a control character; an
apostrophe stays, as before. Escapes
make an address at most three times as long in ASCII; the caps on a body (B1-37) hold after them, so a
message with a single address of several megabytes that needs escapes is now refused as too large
where it lost its link before. The time for 100,000 links did not change. **Corrected** in 2.57: that of as many
pictures did; 90,000 in one message take between a third more and twice the time, 5 seconds before
(run). A letter of 300 links made of pictures takes 6 ms.

**What stays:** a body already stored keeps its dead links, since the original address is not in it. An
address with no scheme, as `www.example.com`, is still no link in HTML: a browser would take it for a
page beside the message. **Added** in 2.57 (run): neither is one with a scheme and fewer than two slashes, as `https:example.com`, which a browser opens.

**Notes**, Low, functional, found by the pass of 2.57 (run; the quote and the search read), the first **fixed** in 2.58 (#1271), the second in 2.60 (#1276):

- A `mailto:` address loses what follows a bare `#`: `subject=Order #1234&body=Hello` opens a message with the subject "Order " and no text. The cleaning by jsoup drops it, before F12 too. A `#` escaped by the sender stays. Since 2.58 a bare one after the `?` is escaped, so the subject and the text arrive whole. One right after the address, with no `?` before it, is dropped as before: escaped, it would become a part of the recipient.
- The text of a dropped picture runs into a word right beside it: a logo "Logo" before "Shop" gives "LogoShop", and a picture with the same words as its link gives them twice. Only two pictures side by side are kept apart. It is read so, quoted so in a reply, and a search for "Shop" does not find that word. The way up is a blank where a word stands beside it.

**Regression cover:** `HtmlSanitizerTest` (`LinkAddresses`, `PictureTexts`) and
`content-sanitizer.test.ts`; the new cases that should change fail on the old code of either side (run).

### Note — backend `cid:` allowance — **RESOLVED by the F2 fix**

`Safelist … .addProtocols("img", "src", "cid", "data")` in HtmlSanitizer keeps
`cid:` sources through `clean()`. This now reflects reality: the F2 fix gives
them a real downstream consumer — `HtmlSanitizer.sanitize(html, room)`
rewrites each matching `cid:` to its inlined `data:` URI and drops any unmatched
one, so no dead `cid:` source is ever retained.

## 4. Recommendations

- **Security:** close this subsystem as **PASS**; add a change-log pointer from
  the threat model (Boundary 4) to this audit.
- **Release:** F1 (dead links), F2 (embedded images + remote-image opt-in), F3
  (plain-text fidelity) and F4 (URLs in plain-text bodies were not links) are all
  **fixed**, and so is **F7**, which kept F1 and the
  remote-image opt-in from working in a packaged build up to `v0.2.2`. **F8** is
  fixed before the next release, the first in which a remote image loads, and
  so are the reports of **F9**; what the connection gives away is accepted. The sandbox and default CSP are
  unchanged; the frame CSP `img-src` relaxes to `https:` **only** under the
  explicit per-message "load images" gesture, and stored content stays inert at
  rest (remote URLs held in `data-voxrox-remote-src`, never a live `src`).
- **Regression cover:** [links.functional.e2e.ts](../frontend/src/routes/mail/links.functional.e2e.ts)
  guards the link bridge; `MimePartExtractorTest` + `HtmlSanitizerTest` guard cid
  inlining; keep [sanitizer.functional.e2e.ts](../frontend/src/routes/mail/sanitizer.functional.e2e.ts)
  and [mailFrame.test.ts](../frontend/src/lib/mail/mailFrame.test.ts) as the XSS/CSP guards
- **Parser behaviour belongs to jsoup, and is now asserted rather than assumed.**
  The backend layer is `Jsoup.clean` over a parse, so what the Cleaner is even
  shown depends on how jsoup resolves malformed markup: foreign content,
  unclosed RCDATA, a tag breaking out of a context it should not leave.
  `HtmlSanitizerTest` never reached that input class — every one of its cases
  is markup a parser agrees about. `HtmlSanitizerMalformedInputTest` now runs a
  corpus of malformed payloads through the sanitizer and asserts the
  **invariant** (no script-capable element, no `on*` handler, no executable URL
  scheme, no inline style survives), not a recorded output. A golden string
  would go red when a jsoup release changes rendering without changing safety,
  and re-approving a golden file is how a real regression eventually gets
  approved too; exact output is pinned only for well-formed mail, where it
  should not move.
- **How to re-run the §2 checklist.** Every row is a grep or a run, so a
  re-verification is mechanical rather than a re-read. From the repository root:

  ```
  grep -rn "{@html" frontend/src --include=*.svelte
  grep -rnE '\.innerHTML\s*=|insertAdjacentHTML|\.outerHTML\s*=|document\.write' frontend/src
  grep -rn "sanitizeMailHtml" frontend/src --include=*.ts --include=*.svelte
  grep -rn "mailHtmlToPlainText" frontend/src --include=*.ts --include=*.svelte
  grep -nE 'Safelist|removeProtocols|rel", "nofollow' backend/src/main/java/org/voxrox/mailbackend/util/HtmlSanitizer.java
  grep -nE 'MAX_DEPTH|MAX_INLINE_IMAGE_BYTES|MAX_TOTAL_INLINE_BYTES|MAX_BODY_BYTES' backend/src/main/java/org/voxrox/mailbackend/util/MimePartExtractor.java
  cd backend && mvn -Dtest='HtmlSanitizerTest,HtmlSanitizerMalformedInputTest,MimePartExtractorTest' test
  ```

  **Corrected in 2.1.** Three of these lines had lost their backslashes and
  their `-E`: `.innerHTMLs*=` instead of `\.innerHTML\s*=`, and `|` read as a
  literal character by basic `grep`. Each returned no line at all, so the sink
  sweep reported zero whatever the tree held. Re-run as written above, the
  sweep returns only the vitest occurrences §2 describes; a hit in a file that
  is not a test is a finding.

  The frontend guards run inside the ordinary suites (`npm run test:unit` for
  `mailFrame.test.ts` and `content-sanitizer.test.ts`, `npm run test:e2e` for
  `sanitizer.functional.e2e.ts`, `links.functional.e2e.ts` and
  `remote-images.functional.e2e.ts`).

  **Two traps in reading the result.** Both sanitizer suites use `@Nested`, so
  surefire's per-class `.txt` reports `Tests run: 0` while the cases live in the
  XML — count `<testcase` in `target/surefire-reports/TEST-*.xml`, not the summary
  line. And never read any of this through a pipe to `tail`/`grep`: the pipeline's
  exit code is not the command's.

- **Recompute the CSP hashes, do not compare them to a note.** The frame's
  guarantee is "exactly one script may execute", and it is only as good as
  `MAIL_FRAME_SCRIPT_SHA256` matching `MAIL_FRAME_SCRIPT`. `mailFrame.test.ts`
  pins it, but a re-verification should derive it independently: SHA-256 of the
  string literal, base64. The same holds for `MAIL_FRAME_STYLE_SHA256`, which
  since #689 holds one hash per text-size step: the template with each step's
  root font size from `stores/textSize.ts` substituted. Done on 2026-09-03
  after the forwarder gained its `preventDefault` — both matched — and on
  2026-10-25 and 2026-11-18 over the script and all three styles, which
  matched both times.

- **Method when jsoup moves.** Compile `HtmlSanitizer` against both versions and
  diff the corpus output. The run on 2026-08-31 for 1.23.1 to 1.23.2 found
  exactly one difference across 22 payloads — unclosed `textarea` content stays
  text through EOF and is therefore escaped, inert under both — against a
  release that changed SVG/MathML breakout placement and RCDATA handling.
  `npm run check:audits` cannot stand in for this: it compares object ids of
  the files under `Code paths`, and `backend/pom.xml` is deliberately not one
  (decision recorded in [DECISIONS.md](DECISIONS.md)).

## 5. F1 verification evidence

Run in the production build served by `frontend-e2e-preview` (Chromium engine,
same family as the WebView2 runtime the app ships on).

**Root-cause probe** — an iframe with the exact shipping config
`sandbox="allow-scripts"` (no `allow-popups`), whose in-frame script attempts a
`_blank` navigation:

```
{ windowOpen: "blocked",           // window.open('_blank') returned null
  linkClick: "clicked-no-throw",   // <a target="_blank"> click silently did nothing
  opaqueOrigin: true }             // frame origin === "null"
```

**Real component** — opening message `msg-01` renders the shipping mail frame:

```
sandbox = "allow-scripts"                         // no allow-popups
csp     = "default-src 'none'; img-src data:; script-src 'sha256-…'; … form-action 'none'"
anchor  = <a href="https://example.com/safe" target="_blank" rel="noopener noreferrer nofollow">
```

The real link is `target="_blank"` inside the exact sandbox proven to block
`_blank` navigation, with no bridge to open it → **links do not open. Confirmed.**

> Note: the preview runs in Chromium, not the packaged WebView2 build. Sandbox
> popup-blocking is a web-platform invariant shared by both, but a 30-second
> manual click in the packaged app during release smoke is the final sign-off.

**Fix verified:** [links.functional.e2e.ts](../frontend/src/routes/mail/links.functional.e2e.ts)
drives a trusted click through the opaque frame and asserts the forwarder relays
the href out (`__voxroxMailFrameLink`) while the app does not navigate — the
bridge restores working links without changing the sandbox.

## 6. References

- [SECURITY_THREAT_MODEL.md](../SECURITY_THREAT_MODEL.md) — Boundary 4 (WebView ↔ SPA).
- [backend/SECURITY_RELEASE_CHECK.md](../backend/SECURITY_RELEASE_CHECK.md) — per-release security gate.
- Chokepoints: [HtmlSanitizer.java](../backend/src/main/java/org/voxrox/mailbackend/util/HtmlSanitizer.java),
  [content-sanitizer.ts](../frontend/src/lib/mail/content-sanitizer.ts),
  [mailFrame.ts](../frontend/src/lib/mail/mailFrame.ts).

## 7. Change log

- **2.69** (2027-01-02) — **a message that quotes the old sentence is stored like any other** (#1306), by the session that wrote it (Claude Opus 5.6).
  Versions up to `v0.2.3` stored "Email content was blocked for security reasons." for a text the sanitizer failed on, and since 2.63 such a body is read again. It was told by the sentence and the end of its element, which a sender can write too, so a message quoting it was fetched at every opening and could not be read offline. It is told now by the whole element with its `style`, the same in every release, which the sanitizer leaves on nothing a sender wrote. With the change taken out the new test fails (run). What is shown does not change. No STRIDE row moves. No separate pass has read it. Anchor unchanged, the drift acknowledged. Verdict: **PASS**.
- **2.68** (2027-01-02) — **the independent pass over 2.63 to 2.67, re-verified against `97aad131`**, the squash commit of #1305, clearing five acknowledgements, by a separate agent that wrote none of it (Claude Opus 5.6). Nothing blocks.
  Under `Code paths` the delta is #1279, #1280, #1283, #1303 and #1305, read in full. All five acknowledgements hold as written.
  **Confirmed** (run): nothing outside the tests writes HTML into the page past the sanitizer, and `sanitizeMailHtml` has the one caller, `mailFrame.ts`; the hash of the forwarder, worked out anew, is the one in the frame and in both policies of `tauri.conf.json`; five faults planted in `externalLinks.ts` each make a test fail.
  **Corrected**: §1 and §2 said that a sanitizer error returns a placeholder, which 2.61 had changed and the pass of 2.62 missed; §1 said that no body but two sentences of the app's own is served without being stored, which 2.63 had changed; and the reasons for an incomplete body lacked the part the server did not send. In each the code does the safer thing. 2.67 is simpler than the code: focus moves from a heading or `main`, which no Tab reaches, as well, and when the pictures were asked for in a dialog, from any control but a text field or an open dialog or menu.
  **Added** to `Code paths`: `bodyFrameFocus.ts`, which keeps the frame of a closed message (2.66). A change there would not have turned this audit red.
  **Recorded**, Low, functional (read): a message that quotes the old sentence is never stored (**fixed at 2.69**). Not run: the installed app, WebView2, a screen reader, a real print. The measurements of memory were not repeated ([IMAP_SMTP_AUDIT.md](IMAP_SMTP_AUDIT.md) 2.100). No STRIDE row moves. Verdict: **PASS**.
- **2.67** (2027-01-02) — **loading the pictures leaves the focus to whoever has moved on** (#1305), by the session that wrote it (Claude Opus 5.6).
  Since 2.66 the focus goes to the frame once it has loaded anew, a second later at most, and it went there also from a control the user had moved to meanwhile. `MessageContent` now notes where the focus was at the press and moves it only when it is still there, on the banner or nowhere. What loads the pictures, the opt-in and the frame are unchanged. A separate agent's pass over #1303 on `main` found it, and nothing that blocks; it confirmed 2.66. Accepted: a key pressed in the body of a message that is just closing is lost, for the half a second at most that 2.66 gives the frame. No STRIDE row moves. No separate pass has read this change. Anchor unchanged, the drift acknowledged. Verdict: **PASS**.
- **2.66** (2027-01-01) — **a message that closes leaves its frame alive until the focus has left it, and the printed body starts on the first sheet** (#1303), by the session that wrote it (Claude Opus 5.6).
  `holdFocusedBody` moves the frame that has the focus to a holder of its own, out of sight, for as long as the list takes to claim the focus, half a second at most. `moveBefore` keeps the document that is there: nothing is loaded, and `sandbox`, `credentialless` and the policy in the `srcdoc` stay as they were. The listener of the closed message is gone by then, so what the frame posts in that time reaches nobody: no key is replayed and no link opened. After the images are loaded, the banner stays until the frame's next height message and the focus goes to the frame then; the opt-in and what it loads are unchanged.
  On paper the heights go to a box around the frame, which fills it out of the flow. They are the same clamped numbers, set at `beforeprint` and taken off after it. Run in a real print preview of Chromium: a body of 90 lines starts under the header and none is missing; a line can be cut at the edge of a sheet, as before. The size of an attachment is B1's (IMAP/SMTP audit 2.99). No STRIDE row moves. No separate pass has read it. Anchor unchanged, the drift acknowledged. Verdict: **PASS**.
- **2.65** (2026-12-30) — **a link is opened by tauri-plugin-opener, not by the deprecated `open` of tauri-plugin-shell** (#1283), by the session that wrote it (Claude Opus 5.6). What the frame relays and what `isOpenableMailLink` lets through are unchanged; its set of schemes moved to `externalLinks.ts`, which joins `Code paths`.
  The permission is `opener:allow-open-url` for `http://*`, `https://*`, `mailto:*` and `tel:*` in the default application. `shell:allow-open` is gone. Asked through the real permission check in a temporary test (run), the shell refused the old command, a `file:` address, a path, a web address with a program named for it, and the plugin's commands for a path and a folder. The old command let the page name a browser to use, so that way is closed. Within the four schemes more is opened than before, since the old pattern wanted a letter, a digit or an underscore right after the scheme and one more character: a `tel:` number with its `+`, a `mailto:` without an address before its `?`, a web address with an IPv6 host or one of a single character. The scheme is what bounds the way out, and it is the same.
  The shell plugin injects a click listener of its own into the main document, which had opened the app's own four links to the web. It would now cancel their click and fail, so `installExternalLinkHandler` takes the click before it; it reaches no link of a message, which is in the frame. `externalLinks.test.ts` and `openerCapability.test.ts` cover both. Not run: the installed app, a click in WebView2 and a screen reader. The B4 **T / I** and **E** rows name the new permission.
  **A separate pass** (run in Chromium with the script of the shell plugin itself: mouse, Enter, a nested element, modifier keys, a dialog) found that the new listener takes every such click first, and nothing that blocks. It found two Low notes, fixed here: this entry had named only the `mailto:` of what is wider, and the test of the permissions did not see the old one come back as an object or within `shell:default`. No separate pass has read these fixes. Anchor unchanged, the drift acknowledged. Verdict unchanged.
- **2.64** (2026-12-30) — **the message header breaks a long address or subject** (#1280), by the session that wrote 2.63 (Claude Opus 5.6).
  One style class in `MessageHeaderCard`; the values are still rendered as text. An address of a sender's choice could push the whole message sideways in a narrow window (run at 320 px). No STRIDE row moves. No separate pass has read it. Anchor unchanged, the drift acknowledged. Verdict: **PASS**.
- **2.63** (2026-12-30) — **the notes of 2.62 fixed** (#1279), by the session that wrote 2.61 (Claude Opus 5.6).
  A body of which the server did not send a text is not stored, and the next opening asks for it again ([IMAP_SMTP_AUDIT.md](IMAP_SMTP_AUDIT.md) 2.96). The sentences above the text, in the quote and beside a draft that is not opened name all the reasons: the part could not be loaded, or was too large or damaged. The quote that says nothing came speaks of the content, since a message can have lost only a picture.
  A body stored by a version up to `v0.2.3` with the English sentence that stood for a text the sanitizer failed on is read again, so the sentence is not taken for the sender's, nor for a draft's text.
  Two tests hold what 2.62 found unheld, and each fix taken out makes a test fail (run). What the sanitizer lets through does not change. No STRIDE row moves. No separate pass has read it. Anchor unchanged, the drift acknowledged. Verdict: **PASS**.
- **2.62** (2026-12-30) — **the independent pass over 2.58 to 2.61, re-verified against `175bf8cc`**, the squash commit of #1277, clearing five acknowledgements, by a session that wrote none of it (Claude Opus 5.6), in the pass over `d2deb0c1..175bf8cc` before a release. The rule was the default of [AUDIT_GUIDE.md](AUDIT_GUIDE.md) §5: a false claim or a finding that reaches confidentiality or integrity blocks, the rest is recorded. The scope was correctness; messages that exhaust the memory were not looked for, and no measurement of memory was repeated.
  Under `Code paths` the delta is #1271, #1274, #1275, #1276 and #1277, read in full. Nothing blocks.
  **Confirmed** (run): _links_, 292,308 generated documents over 15 forms of an element with an address, with the code of `d2deb0c1` beside the present one. What differs is the letter case of a scheme, the inert `cite` as the sender wrote it, and the `#` after a `?` in `mailto:` and `tel:`; no scheme and no relative address passes that did not. 20,000 telephone links take 0.1 seconds, where they took 1.8. 50,000 pictures not shown, and 1,000 a hundred elements deep, take as long as before.
  _Drafts_, with the packaged AOT jar, GreenMail and the form's own function in Chromium: 18 texts, with blank lines, indents, tabs, `-- `, CRLF, dots, `From` and long lines, come back as typed after a save, a restart and an opening from the server, less the line ends they close with, and are the same after a second save. A draft of another program in `format=flowed` comes with its soft line ends as line ends, one of HTML flattened.
  _Tests_, 25 faults planted in what these versions changed: 19 make a test fail. Three open one gate of the addresses each, and the next gate still refuses. No test holds a lost plain form with no other form beside it, nor the blanks a draft's text ends with, in the sanitizer and in the form (**both held since 2.63**). The new tests fail with the old `HtmlSanitizer`, `MimePartExtractor`, `content-sanitizer.ts` and `mailFrame.ts`.
  (read): `{@attach mailFrame}` reads no state while it sets up, and the hash is the same in the frame and in both policies, which a test holds.
  **Corrected**: 2.58 on `tel:`. **Recorded**, Low, functional (read): a body of several texts of which the server failed to send one is stored with the mark and is not asked for again, so a failure that passes leaves the part missing for good; before #1277 it was stored without a word. The way up is not to store such a body. The mark's sentence says the part was too large or damaged, which is not so when the server sent nothing (**both fixed at 2.63**).
  Not run: the installed app, WebView2, a screen reader. No code or test changes. No STRIDE row moves. Verdict: **PASS**.
- **2.61** (2026-12-30) — **notes of earlier passes fixed, on what the sanitizer cannot read, on links and on the frame** (#1277), by the
  session that wrote it (Claude Opus 5.6).
  _A text the sanitizer cannot read_ is left out of the message and the message says it is not whole; `HtmlSanitizer` put an English
  sentence in its place, which was stored, shown and quoted as the sender's. When nothing of the message is left, it is not stored
  and the next opening tries again. HTML that jsoup fails on exists (run: 1,000 times `<blockquote><p/><big>`).
  _A text the server says has bytes and sends none of_ is marked as missing, where it was shown as an empty message.
  _Telephone links._ The safelist asked `java.net.URL` about each `tel:` address, twice, and the JDK looked for a handler of the scheme
  each time: 80,000 of them took 3.3 seconds, and 0.2 now (run); `https` takes 0.4 to 0.7. The safelist now takes a `tel:` address in `a[href]` by its first characters, and
  `preserveRelativeLinks` leaves the second question out. No address passes that did not: over 47 addresses in links, and 23 of them in `cite` and `img` too, both
  codes give the same, but that `TEL:` is written in small letters and the inert `cite` as the sender wrote it (run). `linkAddress` drops the fragment
  of a `mailto:` address, which the cleaning did before.
  _The body as a Tab stop._ Edge steps over a document with nothing in it to focus, so Tab did not come back to a message without a link
  (run in Edge). The forwarder gives such a body `tabindex="0"` while the focus is elsewhere and takes it away when it comes. The script has a new hash, in
  the frame's policy and in both of `tauri.conf.json`; it posts nothing new to the parent.
  _A draft's text._ `content-sanitizer.ts` reads the text of a draft written here as it was written, blank lines and runs of blanks included. It gives text, which the
  form shows in a `<textarea>`. The buttons above blocked pictures fit in a window 320 px wide, and the printed header has the `Reply-To` line of the screen.
  `HtmlSanitizerTest`, `MailContentServiceTest`, `MailContentGreenMailIT`, `mailFrame.test.ts`, `content-sanitizer.test.ts` and the browser tests cover it.
  No STRIDE row moves. No separate pass has read it. Anchor unchanged, the drift acknowledged. Verdict: **PASS**.
- **2.60** (2026-12-29) — **the text of a picture not shown stands apart from the word beside it** (#1276), the second
  note of 2.57 under F12, by the session that wrote it (Claude Opus 5.6). `HtmlSanitizer` puts a blank where a letter or a digit would run on, through the
  inline elements around the picture, and leaves the text out where the words beside it, in the same link or outside of
  any, say the same. Only text nodes the sanitizer made itself change, and they are escaped as before, so what may stand
  in a body does not. The search for a neighbour ends after 16 steps: 50,000 pictures side by side and 1,000 nested a
  hundred deep take as long as before (run). No STRIDE row moves. No separate pass has read it. Anchor unchanged, the drift acknowledged. Verdict: **PASS**.

- **2.59** (2026-12-29) — **the listeners of the body frame are attached in Svelte's new
  way** (#1275), by the session that wrote it (Claude Opus 5.6). Svelte 5.62 deprecates
  `use:mailFrame`, so `MessageContent.svelte` says `{@attach mailFrame}`. The listeners,
  the checks of the sender of a message (origin `null` and the frame's own window) and
  their removal are the same lines. An attachment can run again when state it read while
  setting up changes; this one reads none there. The frame's document, its sandbox and
  its CSP do not change. No STRIDE row moves. No separate pass has read it. Anchor
  unchanged, the drift acknowledged. Verdict: **PASS**.

- **2.58** (2026-12-29) — **the `#` of a `mailto:` address kept** (#1271), the first note of 2.57 under F12. After the `?` it is written as its percent escape, where the cleaning dropped it with everything after it. Addresses of `http` and `https` do not change (**corrected in 2.62**: this said `tel` too, whose `#` after a `?` is written as its percent escape as well), nor do the schemes or the gate that checks them.
  The new cases fail on the old code (run). No STRIDE row moves. No separate pass has read it. Anchor unchanged, the drift acknowledged. Verdict: **PASS**.
- **2.57** (2026-12-29) — **the independent pass over 2.55 and 2.56, re-verified against `d2deb0c1`**, the squash commit of #1270, clearing two acknowledgements, by a session that wrote none of it (Claude Opus 5.6), in the closing pass over #1261 to #1270. The rule was the default of [AUDIT_GUIDE.md](AUDIT_GUIDE.md) §5: a false claim or a finding that reaches confidentiality or integrity blocks, the rest is recorded. The scope was correctness; messages that exhaust the memory were not looked for.
  Under `Code paths` the delta since `df37a536` is `HtmlSanitizer`, by #1261 and #1270, and `content-sanitizer.ts`, by #1270, and it was read in full. Nothing blocks.
  **Confirmed** (read): what may stand in a body does not change, and a reference only chooses among the pictures the app has collected from the same message, the name as written first. (run): of 5 changes made to how a reference is read all make a test fail, and so do all of 9 made to how the composer takes a picture over: one that is also a file, or that the text shows twice, is attached once, and a name already taken is not given again.
  **F12, confirmed** (run, the code before and after #1270 beside the URL parser of Node, which follows the standard of the browsers): of 5,954 ordinary addresses none changed. Of 60,000 made of careless pieces none led to another host than in the browser, and none that was a link stopped being one; what else differs is a percent escape for a character the browser leaves bare, a control character now escaped as the browser does, and the `#` of a `mailto:`. The schemes are the four. The text of a picture stays text, tags in it included. Of 23 faults planted in the two sanitizers 18 make a test fail. Three open one gate of the schemes each, and the next gate still refuses the link; no test holds the backslash of a `mailto:` address and half of a surrogate pair.
  **Corrected**: `Applies to` and the verdict stopped at `v0.2.2` and at what #1198 brought, and said that `v0.2.2` lacks nothing more. Of F12: that a browser is followed in every address, that no quote is let through, and that the time for pictures did not change; and 2.56 said that every address that leaves the backend is a valid URI, which holds for HTML and not for the links made in a plain text (F4). **Recorded**, Low, functional: the two notes under F12 (run), and (read): a message with more than 50 files and embedded pictures together is refused by the limit of a send and of a draft until some are taken out, where the pictures used to be left behind without a word.
  No code or test changes. No STRIDE row moves. Verdict: **PASS**.
- **2.56** (2026-12-29) — **F12 fixed** (#1270), by its author. A link whose address is no valid URI keeps it, with percent escapes for what a URI cannot hold, and an address that begins with two slashes is one of `https`. A picture that is not shown leaves its text in its place, in both sanitizers.
  The schemes a link may have do not change, nor does the gate that checks them, and every address that leaves the backend is still a valid URI. No STRIDE row moves. Not run in the installed app and not heard with a screen reader. No separate pass has read it. Anchor unchanged, the drift acknowledged. Verdict: **PASS**.

- **2.55** (2026-12-28) — **two of the notes of 2.54 fixed** (#1261), by the author of 2.53. (1) The composer attaches the embedded pictures of a draft and of a forwarded message that are not among the files, so that the first save of a draft no longer removes one from the server. They are read from the body the content endpoint gives, in a parsed document that is not shown and loads nothing,
  only as `data:` URIs of an image type whose data decodes; the name is the app's own. A picture that is neither shown nor listed, as one of a type never embedded or one the HTML does not name, is still not taken over. (2) `HtmlSanitizer` finds the picture of a `cid:` reference written with percent escapes, character references or a space, the name as written first.
  What may stand in a body does not change: the same `data:` URIs of the same types, made by the app from the parts of the message, within the same limits. A body stored before this keeps what it has. Planted faults in the new conditions are caught (run), and the case 2.54 found missing is added. The third note stays open.
  No STRIDE row moves. No separate pass has read it. Anchor unchanged, the drift acknowledged. Verdict: **PASS**.
- **2.54** (2026-12-28) — **the independent pass over 2.53, re-verified against `df37a536`**, the squash commit of #1260, clearing one acknowledgement, by a session that did not write it (Claude Opus 5.6). The rule was the default of [AUDIT_GUIDE.md](AUDIT_GUIDE.md) §5; the scope was correctness,
  and further messages that exhaust the memory were not looked for. Under `Code paths` the delta since `d1b8f0e5` is #1260 alone. Nothing blocks.
  **Confirmed** (run): 94 messages, ordinary ones and ones with a part missing or withheld whole, give the same HTML as at `d1b8f0e5`, and only the two with a picture left out are marked anew; of 51 made for the pictures alone none that shows or lists every picture it names is marked, but for one shape (IMAP/SMTP audit 2.85, §4am).
  The hash of the forwarder, recomputed from its literal, is the one in `mailFrame.ts` and in both policies of `tauri.conf.json`, which change by nothing else; the sandbox and the frame's policy but for the hash are the same (read).
  In Edge 159, headless, the keys reached the text in 68 of 68 openings, from the list, by address, after a reload, in the split pane, after the images were loaded, with a slow processor and with a very large message; at `d1b8f0e5` in 13 of the same 68, 8 of them opened by address, so from the list the loss is common there and not the exception 2.53 took it for.
  The focus is not taken from a list row that is followed, nor from the palette, and a message opened in a page at the back has it when that page comes forward. The line above a quote stands in a reply, a reply to all and a forward exactly when the body is marked, in Czech and in English, and goes with the draft that is saved.
  Of 12 changes made to the new conditions of the frontend all make a test fail, of 20 in the backend 19; no test holds that a picture of a type never embedded is not marked.
  **Corrected** (§1): the report of the focus carries more than its marker since 2.53, as the **T / I** row of the threat model did not say either; the focus is lost often and not at times; and a picture named in an encoded form is not told. **Three notes, Low or less, functional, recorded and not fixed.** (1) An embedded picture without a name that the app does show is not among the files, so a draft with one opens,
  and the first save removes the picture from the server without a word; a forward leaves it out too. Older than #1260 (the listing run, the composer read). (2) A picture the HTML names in an encoded form is neither shown nor listed nor told (run); older too. (3) A picture over the limit that only a background or a comment of the HTML names is told, though a small one there is not shown either (run).
  Not run in the installed app and not heard: the page gives the focus a second time some 250 ms after the announcement of an opened message, which a screen reader may cut short. No code or test changes. The **T / I** row is corrected; no other row moves. Verdict: **PASS**.
- **2.53** (2026-12-28) — **the four Low notes of 2.52 fixed** (#1260), by the author of 2.50.
  (1) The forwarder says when its document has loaded without the focus, and the page gives it once more (§1). In Edge 159, headless, 42 openings of three messages, from the list and by address, all ended with the focus in the document; 13 of them got it by this. Before the change 2 of 18 did not have it. The hash
  changes in `mailFrame.ts` and in both policies of `tauri.conf.json`, and nothing else of them does. Not run in the installed app.
  (2) A reply and a forward say above the quote that a part is missing. (3) A picture the HTML names that is left out and not listed marks the body. A draft with one is not opened for editing. (4) The page of a draft with a part missing has one explanation of its own.
  Planted faults in the new conditions are caught (run). The cases 2.52 found missing are added: an ordinary message is not announced as incomplete, and the sentence stands in the print of several messages. **The policy is unchanged**: neither the safelist nor the parses were touched.
  No STRIDE row moves. No separate pass has read it. Anchor unchanged, the drift acknowledged. Verdict: **PASS**.
- **2.52** (2026-12-28) — **the independent pass over 2.50 and 2.51, re-verified against `d1b8f0e5`**, the squash commit of #1259, clearing two acknowledgements, by a session that wrote neither #1258 nor #1259 (Claude Opus 5.6). The rule was the default of
  [AUDIT_GUIDE.md](AUDIT_GUIDE.md) §5; the scope was correctness, and further messages that exhaust the memory were not looked for. Under `Code paths` the delta since `3c2569c8` is #1258 and #1259 alone. Nothing blocks.
  **Confirmed** (run): 72 messages of ordinary kinds give the same HTML as at `3c2569c8`. The hash of the forwarder, recomputed from its literal, is the one in `mailFrame.ts` and in both policies of `tauri.conf.json`, and one line of each policy is all that changed; the sandbox and the frame's policy but for the hash
  are the same (read). The report carries its marker only, and the page takes it after the same check of origin and source as the others. In the headless shell the ring follows a click, Tab, the palette, the loading of the images, a message change and forced colours, and it is not printed; in Edge 159, headless, it follows a click, Tab and the palette.
  The sentence stands above the body and is announced once: after the subject and before the blocked images, and not when a row change that follows the focus shows the message. The composer opens no such draft from the list or by its address, and the message view shows it with the sentence. The cases said to fail without the two changes fail on the build of `3c2569c8` (run). Of 19 changes made to the new conditions of the frontend 11 make a test fail; no test holds that an ordinary message is not announced as incomplete, nor the sentence in the print of several messages.
  **Corrected** (§1): a picture left out is not told, and the ring can be wrong. **Four notes, Low, functional, recorded and not fixed.** (1) In Edge the focus set while the frame's document is still loading is lost: on a message opened by its address, and at times on the first one opened from the list, the keys do not reach the text until
  the focus leaves the frame and comes back, and the ring says that it is there. The loss is older than #1259 (run on the build of `3c2569c8`), the headless shell does not have it, and the installed app was not tried. (2) A reply and a forward quote what there is and say nothing of the part that is missing (run). (3) An embedded picture over 2 MiB
  or damaged, and without a name, is neither shown nor listed nor told (run); older than #1258. (4) The page of a draft that is not opened says first that the app cannot show its text and then that it can show a part. No code or test changes. No STRIDE row moves. Verdict: **PASS**.
- **2.51** (2026-12-28) — **the forwarder reports that the focus came or went** (#1259), for the ring the page now draws around a body that has the focus. The page
  sees most of these moves by itself, but not one between the frame and the outside of the page. The message carries only its marker, and the page decides from
  its own `document.activeElement` (§1). The hash changes in `mailFrame.ts` and in both policies of `tauri.conf.json`; the sandbox, the rest of both policies, the
  frame's style and what the frame may load do not change. Run in the headless shell and in Edge 159, not in the installed app. The **T / I** row of the threat model names the
  report. No separate pass has read it. Anchor unchanged, the drift acknowledged. Verdict: **PASS**.
- **2.50** (2026-12-28) — **a body with a part missing says so** (#1258), by the author of 2.47 and 2.48. `MailContentResponse` carries `bodyIncomplete` beside `bodyWithheld` (F6). `MessageContent` shows a sentence of the app's own above the body, outside the frame, prints it, and
  announces a short one when the message is opened on purpose; `loadComposePrefill` answers such a draft with a `WithheldDraft`. Nothing of the message is in either sentence. **Added**: the case 2.49 found missing, that the text before, between and after the links of a plain text is escaped; it fails
  with that escaping removed (run). HTML that only a later parse finds too large gives way to its plain form now, which 2.49 recorded as open ([IMAP_SMTP_AUDIT.md](IMAP_SMTP_AUDIT.md) 2.82, §4am). **The policy is unchanged**: neither the safelist nor the parses were touched.
  No STRIDE row moves. No separate pass has read it. Anchor unchanged, the drift acknowledged. Verdict: **PASS**.
- **2.49** (2026-12-28) — **the independent pass over 2.47 and 2.48, re-verified against `3c2569c8`**, the squash commit of #1257, clearing two acknowledgements, by a session that wrote neither. The rule was the default of
  [AUDIT_GUIDE.md](AUDIT_GUIDE.md) §5. Under `Code paths` the delta since `96596516` is `HtmlSanitizer`, `MimePartExtractor` and `MailContentService`, by #1256 and #1257 alone.
  **Confirmed** (run): the policy is unchanged, since 300,000 generated texts, HTML and plain, and 36 ordinary messages give the same HTML as at `96596516`; the text after the last link of a plain text, and what stays text past the last of the 100,000, is escaped. So is the text before a link, but
  no test holds that (F4, older than #1256): with its escaping removed the unit tests all pass.
  **Corrected**: 2.47 said that HTML of too many elements gives way to the plain text as HTML over 8 MiB does. It does not where only a later parse of the sanitizer finds it too large; the message is then withheld whole, and never shown in part (Low, functional, open).
  **Not in its scope**: further messages that exhaust the memory. That is B1-37 of Boundary 1, whose audit keeps its anchor for that reason; what this audit claims is what the sanitizer lets through and that the limits hold ([IMAP_SMTP_AUDIT.md](IMAP_SMTP_AUDIT.md) 2.81, §4am).
  No code or test changes. No STRIDE row of this boundary moves. Verdict: **PASS**.
- **2.48** (2026-12-28) — **end tags count towards what a message may grow to** (#1257), by the author of 2.47: two tags of any kind are one element, beside the elements the parser makes. **The policy is
  unchanged**, and 100,000 generated documents give the same HTML as before, character by character (run). [IMAP_SMTP_AUDIT.md](IMAP_SMTP_AUDIT.md) 2.80 has the detail. No STRIDE row moves. No separate pass has
  read it. Anchor unchanged, the drift acknowledged. Verdict: **PASS**.
- **2.47** (2026-12-28) — **the texts of a message share what it may grow to** (#1256), the rest of the fix of B1-37 of Boundary 1, by the author of 2.45.
  HTML of too many elements gives way to the plain text sent with it, as HTML over 8 MiB does (F1, F10). An address of a plain text (F4) becomes a link while the message has fewer than 100,000 of
  them, and stays text after that. **The policy is unchanged**: the same safelist, by the same three parses; the parse that is added only counts, and 100,000 generated documents
  give the same HTML as before, character by character (run). [IMAP_SMTP_AUDIT.md](IMAP_SMTP_AUDIT.md) 2.79 has the detail. No STRIDE row of this boundary moves. No separate pass has read
  it. Anchor unchanged, the drift acknowledged. Verdict: **PASS**.
- **2.46** (2026-12-28) — **the independent pass over 2.45, re-verified against `96596516`**, the squash commit of #1255,
  clearing one acknowledgement, by a session that did not write it. The rule was the default of
  [AUDIT_GUIDE.md](AUDIT_GUIDE.md) §5. Under `Code paths` the delta since `14a84945` is `HtmlSanitizer`, `MimePartExtractor` and `MailContentService`, by #1255
  alone. **Confirmed** (run): the policy is unchanged, since 650,000 generated documents give the same HTML as the old code and none of it is unsafe; a body too large is withheld whole and
  never shown in part; the pictures of a message share one limit. The frame opens bodies at the limits in a Chromium. **Corrected** (§2): the limit of 300,000 elements is of each text, not
  of the body, so B1-37 of Boundary 1 (Medium, availability) is open for a message of several texts. Three Low notes, none of them on what the sanitizer lets through, are in
  [IMAP_SMTP_AUDIT.md](IMAP_SMTP_AUDIT.md) §4am. No code or test changes. No STRIDE row of this boundary moves. Verdict: **PASS**.
- **2.45** (2026-12-28) — **the sanitizer bounds what a body may grow to** (#1255), the fix of B1-37 of Boundary 1, by the author of 2.43. It
  parses with jsoup's `StreamParser` and stops at 300,000 elements and attributes; it writes 20 Mi characters at most, 12 Mi of
  them for the pictures. A body past that is withheld with the sentence that it is too large, and never shown in part. The refusal is not caught by
  the barrier that blocks a message as unsafe. **The policy is unchanged**: the same safelist, by the same three parses, and 300,000 generated texts give
  the same HTML as before, character by character (run). [IMAP_SMTP_AUDIT.md](IMAP_SMTP_AUDIT.md) 2.77 has the detail. No STRIDE row of
  this boundary moves. No separate pass has read it. Anchor unchanged, the drift acknowledged. Verdict: **PASS**.
- **2.44** (2026-12-28) — **the independent pass over 2.43, re-verified against `14a84945`**, the squash commit of #1248,
  clearing one acknowledgement, by a session that did not write it. The rule was the default of
  [AUDIT_GUIDE.md](AUDIT_GUIDE.md) §5. Under `Code paths` the delta since `95b1388d` is `MimePartExtractor`, by #1248
  alone. **Confirmed** (run): what is shown and listed is the same as before for 17,000 generated messages; of the forms of a `multipart/alternative` the
  right one is shown in every order and state tried; a refused fetch stores nothing; an oversized body still says so. **Corrected** (§2,
  F2): the caps of embedded pictures bound what is read and not the stored body, which is B1-37 of Boundary 1 (Medium, availability, open), older than #1248 and in every published
  release. [IMAP_SMTP_AUDIT.md](IMAP_SMTP_AUDIT.md) 2.76 has the detail. The sanitizer is untouched by #1248. No code or test changes.
  No STRIDE row of this boundary moves. Verdict: **PASS**.
- **2.43** (2026-12-27) — **a piece of a message the server refuses is an error and not the end of a part** (#1248), the Low finding of
  2.42, by the author of 2.41. HTML, a picture or a text is no longer stored cut short or left out for it; the message does not open and can
  be opened again (F10). What cannot be decoded counts in the 16 MiB of a reading, and the pictures of a message may read 64 MiB. Of two
  plain texts in one `multipart/alternative` the last with something to show is shown. The error of damaged data no longer
  quotes it in the log. What is shown is sanitized as before. [IMAP_SMTP_AUDIT.md](IMAP_SMTP_AUDIT.md) 2.75 has the detail, and
  the fix of B1-36. No STRIDE row of this boundary moves. No separate pass has read it. Anchor unchanged, the drift
  acknowledged. Verdict: **PASS**.
- **2.42** (2026-12-27) — **the independent pass over 2.41, re-verified against `95b1388d`**, the squash commit of #1247,
  clearing one acknowledgement, by a session that did not write it. The rule was the default of
  [AUDIT_GUIDE.md](AUDIT_GUIDE.md) §5. Under `Code paths` the delta since `e464b42c` is `MimePartExtractor`, by #1247
  alone. **Confirmed** (run): what is shown and listed is the same as before for 4,500 messages without damage; a
  damaged picture gives way, and so does a damaged form, whichever of the plain text and the HTML it is and whichever comes first; an oversized body still says so; a lost connection stores
  nothing. **Corrected** (F10): the 16 MiB of a reading do not count what cannot be decoded; a refused fetch is not a lost
  connection, and what it cuts out can be missing from the stored body for good (Low, open).
  [IMAP_SMTP_AUDIT.md](IMAP_SMTP_AUDIT.md) 2.74 has the detail, and B1-36 there. The sanitizer is untouched. No code or test changes.
  No STRIDE row of this boundary moves. Verdict: **PASS**.
- **2.41** (2026-12-27) — **a damaged picture or damaged HTML no longer costs the message its text** (#1247), the Low finding of 2.40, by
  the author of 2.39. `MimePartExtractor` leaves the picture out and takes another form of a `multipart/alternative` (F10). A lost connection
  still fails the read, so the stored body does not go without a part for that reason (test). A message the server describes in an
  unusual form is no longer read whole, B1-35 of Boundary 1; it is a file, and its text is not shown. What is shown is sanitized as
  before. [IMAP_SMTP_AUDIT.md](IMAP_SMTP_AUDIT.md) 2.73 has the detail. No STRIDE row of this boundary moves. No separate
  pass has read it. Anchor unchanged, the drift acknowledged. Verdict: **PASS**.
- **2.40** (2026-12-27) — **the independent pass over 2.39, re-verified against `e464b42c`**, the squash commit of #1246,
  clearing one acknowledgement, by a session that did not write it. The rule was the default of
  [AUDIT_GUIDE.md](AUDIT_GUIDE.md) §5. Under `Code paths` the delta since `823af3d6` is `MimePartExtractor`,
  `BoundedLineInputStream` and the javadoc of `SoftBreakRunInputStream`, by #1246 alone. **Confirmed**: a line over 64 KiB
  is refused before it is kept, and a real text decodes to what it did (run). **Corrected**: 2.39 says that a first text
  that is refused does not open and a later one is left out. A picture, or the HTML beside a plain text, costs the whole message (F10,
  Low, functional, open), for any encoding that is damaged and before #1246 too. And the bound of F10 does not hold memory
  for a message described in an unusual form, B1-35 of Boundary 1 (Medium, availability, open, older than #1246).
  [IMAP_SMTP_AUDIT.md](IMAP_SMTP_AUDIT.md) 2.72 has the detail. The sanitizer is untouched. No code or test changes. No
  STRIDE row of this boundary moves. Verdict: **PASS**.
- **2.39** (2026-12-27) — **a text in uuencode is bounded by the line** (#1246), B1-34 of Boundary 1, by the author of 2.37. A
  line longer than 64 KiB is refused before the decoder has kept it (`BoundedLineInputStream`, new under `Code paths`), so the bound of F10
  holds memory for uuencode too. Such a first text does not open, a later one is left out, as any that cannot be
  decoded. What a real text decodes to is unchanged (test), and it is sanitized as before.
  [IMAP_SMTP_AUDIT.md](IMAP_SMTP_AUDIT.md) 2.71 has the detail. No STRIDE row of this boundary moves. No separate pass has read it. Anchor unchanged,
  the drift acknowledged. Verdict: **PASS**.
- **2.38** (2026-12-27) — **the independent pass over 2.37, re-verified against `823af3d6`**, the squash commit of
  #1245, clearing one acknowledgement, by a session that did not write it. The rule was the default of
  [AUDIT_GUIDE.md](AUDIT_GUIDE.md) §5. Under `Code paths` the delta since `52169c0d` is `MimePartExtractor` and
  `SoftBreakRunInputStream`, by #1245 alone. **Confirmed**: a text with a long run of soft line breaks opens as the
  first text, as a later one and in a message inside another, and a picture in it shows (run over a scripted server);
  the caps count what they counted (run). An ordinary text of 8 MB takes 13 ms more (run). **Corrected**: the text does not
  always decode to the same. One whose data ends in `=` and a lone CR had a stray byte at its end and has none now. And
  F10 said that the bound on a reading bounds memory; a text in uuencode is the exception, B1-34 of Boundary 1
  (Medium, availability, open, older than #1245). [IMAP_SMTP_AUDIT.md](IMAP_SMTP_AUDIT.md) 2.70 has the detail.
  The sanitizer is untouched. No code or test changes. Verdict: **PASS**.
- **2.37** (2026-12-27) — **a text with a long run of soft line breaks opens** (#1245), the Low limit recorded under F10, by the
  author of the fix. `MimePartExtractor.decodedStream` reduces a run of soft line breaks to one before Angus decodes
  the part (`SoftBreakRunInputStream`, new under `Code paths`), so its decoder no longer calls itself once for each. The text decodes to
  the same, on 50,000 random texts (run), and is sanitized as before; the caps of B1-1 count decoded bytes as they
  did. The IMAP/SMTP audit has the detail (2.69). No STRIDE row moves. No separate pass has read it. Anchor
  unchanged, the drift acknowledged. Verdict: **PASS**.
- **2.36** (2026-12-26) — **the independent pass over 2.34 and 2.35, re-verified against
  `52169c0d`**, the squash commit of #1228, clearing two acknowledgements, by a session that wrote
  neither. The rule was the default of [AUDIT_GUIDE.md](AUDIT_GUIDE.md) §5. Under `Code paths` the
  delta since `c7839835` is `content-sanitizer.ts`, by #1227, and `MessageMoveControl`, by #1228.
  **No finding.** **Confirmed**: F11 is fixed, on 20,009 stored bodies (§3; run); `sanitizeMailHtml`
  is untouched (read); a message whose detail failed offers every folder, a refusal of the one it is
  in is shown as an alert and leaves the row, with focus on it, and once the detail loads the
  menu leaves that folder out again (run against the mock backend; that the backend refuses, read).
  **Narrowed**: the cells of a table that hold paragraphs do not stand on one line (F11). No code or
  test changes. No STRIDE row moves. Verdict: **PASS**.
- **2.35** (2026-12-26) — **a message whose detail failed to load can be moved** (#1228), a Low
  functional observation of the pass over #1223. Under `Code paths` only `MessageMoveControl`
  changes: it waits for the open message's folder while the detail is on its way, not after it has
  failed. Every folder is offered then, and the backend refuses a move into the one the message is
  in. Folder names are still text nodes, and nothing of a body is read or rendered. No STRIDE row
  moves. Anchor unchanged, the drift acknowledged. No separate pass has read it. Verdict: **PASS**.
- **2.34** (2026-12-26) — **the quote of a reply has the lines the message is shown with** (#1227),
  the fix of F11, which the pass of 2.33 found, by the author of 2.31. The sanitizer lays its result
  out with line breaks and indents of its own, and both flattenings counted them as lines beside the
  ones they added. Now white space of the source is one blank outside `<pre>`, a block starts a line
  and ends one, a paragraph has an empty line around it, and cells stand apart by a blank. The
  backend's is a class of its own, `HtmlPlainText`. **Run**: of the 18 shared vectors, on the
  message and on what the sanitizer stores of it, 13 fail on the old code of either side; on 20,000
  random bodies, as the sanitizer stores them, the two languages give the same text but for no-break
  spaces at its ends, which only the frontend trims. The quadratic run of blanks in
  `mailHtmlToPlainText` is linear: 300,000 took 60 s. The output is still read off text nodes, with
  script and style removed, and the sanitizer, the frame and the policy are untouched. No STRIDE row
  moves. Anchor unchanged, the drift acknowledged. No separate pass has read it. Verdict: **PASS**.
- **2.33** (2026-12-26) — **the independent pass over 2.31 and 2.32 and #1223, re-verified against
  `c7839835`**, the squash commit of #1225, clearing three acknowledgements, by a session that wrote
  none of them. The rule was the default of [AUDIT_GUIDE.md](AUDIT_GUIDE.md) §5. Under `Code paths`
  the delta since `c50c3f3f` is `MimePartExtractor` and `MailContentService`, by #1221,
  `MessageMoveControl`, by #1223, and `MessageHeaderCard`, by #1225. **No finding on this boundary's
  security.** **Confirmed**: the invitation that is always listed, the one change of 2.30 that had no
  pass (its test fails without it, run); the line of 2.32, on every layout, as text without the names
  (run); and that Move leaves out the folder of the open message (its test, and read). **Corrected**,
  and a finding: what 2.31 says of the lines before it is not true of a stored body, and since 2.31
  the quote sets its lines apart by empty ones (**F11**, Medium, functional, open). Recorded, Low: the
  line can be as long as the sender likes, like `To`, so 2,000 addresses push the body 40,000 px down
  and one of 250 characters makes the card scroll sideways at 320 px (run); the print sheet does not
  have the line (read). No code or test changes. No STRIDE row moves. Verdict: **PASS**.
- **2.32** (2026-12-26) — **the header card names where a reply goes when it is not the sender**
  (#1225), by the author of the change. One conditional line of interpolated text after the
  sender's; the body frame, its policy and the sanitizer are untouched. The STRIDE row it belongs to
  is Boundary 1's. Anchor unchanged, the drift acknowledged. Verdict: **PASS**.
- **2.31** (2026-12-26) — **the quote of a reply or a forward read off the parsed tree** (§3), by the
  author of the change. It marked line breaks inside `<br>`, which jsoup writes out up to 1.23.2 and
  not since 1.24.1 (run on both), so the lines ran together; blocks other than `<p>` were never
  marked, and the marker could be the sender's own text. The rules are now those of the frontend's
  `mailHtmlToPlainText`. The input is the sanitized body as before, and the output plain text.
  Functional; no exploitable defect. `MailDraftService` lies outside `Code paths`. No STRIDE row
  moves, anchor unchanged. Verdict: **PASS**.
- **2.30** (2026-12-26) — **the pass over 2.29, before its merge**, by the session that made the pass
  over 2.28 and wrote neither change. **Confirmed** over GreenMail: the files 2.28 dropped are listed
  and can be saved, and mail shaped as Outlook, a newsletter with an AMP part, Exchange, signed and
  encrypted mail and delivery reports send it lists nothing needless. **Corrected**: the 16 MiB are
  transfer-decoded bytes; and an invitation was left out beside any attached calendar, not only its
  own copy. The structure does not tell the two apart, so the author now lists it always. That last
  change was not in the pass. The limits it named are recorded in F10. No STRIDE row moves, anchor
  unchanged, the drift acknowledged. Verdict: **PASS**.
- **2.29** (2026-12-26) — **the pass over F10, before its merge, and what it found fixed** (§3). The
  pass, by a session that had not written the change, confirmed that each text is sanitized by
  itself and that a lost connection stores nothing, and refuted that nothing was left out. The rule
  is narrowed to what the HTML can show, the reading of a body is bounded as a whole, and a digest's
  messages stay out of its text. The fixes are the author's of 2.28 and wait for their own pass. No
  STRIDE row moves, anchor unchanged, the drift acknowledged. Verdict: **PASS**.
- **2.28** (2026-12-26) — **F10 (Medium, functional) found and fixed**: text and files of a message
  that were neither shown nor listed (§3), by the author of the change. `extractBody` returns every
  text of the body instead of the first, each sanitized or escaped by itself. The sanitizer, the
  frame, the CSP and the placeholders are unchanged. No STRIDE row moves, anchor unchanged, the
  drift acknowledged; the fix waits for its pass. Verdict: **PASS**.

- **2.27** (2026-12-26) — **the independent pass over 2.26, re-verified against `c50c3f3f`**, the
  squash commit of #1218, clearing one acknowledgement, by a session that wrote none of it. The
  rule was the default of [AUDIT_GUIDE.md](AUDIT_GUIDE.md) §5. Under `Code paths` the delta since
  `7d909ab8` is `MailContentService`, by #1216. **No finding on this boundary**: a body goes
  through the same extraction, the same sanitizer and the same stored copy, whichever attempt read
  it, and an attempt that is given up stores nothing (run). Which _message_ the body
  belongs to is Boundary 1's: B1-33 is confirmed fixed there
  ([IMAP_SMTP_AUDIT.md](IMAP_SMTP_AUDIT.md) 2.49, §4ai). No code or test changes. No STRIDE row
  moves. Verdict: **PASS**.

- **2.26** (2026-12-25) — **a body is stored for the message it belongs to also when two
  renames overtake its read**, by the author of the change: B1-33, Boundary 1's
  ([IMAP_SMTP_AUDIT.md](IMAP_SMTP_AUDIT.md) 2.46, §4ai). `MailContentService` opens the
  folder through `MessageFolderReader`. The extraction, the sanitizer, the placeholders and
  the stored copy are unchanged. No STRIDE row moves, anchor unchanged, the drift
  acknowledged. Verdict unchanged.

- **2.25** (2026-12-25) — **the independent pass over 2.24, re-verified against
  `7d909ab8`**, the squash commit of #1212, clearing one acknowledgement, by a session that
  wrote none of it. The rule was the default of [AUDIT_GUIDE.md](AUDIT_GUIDE.md) §5. Under
  `Code paths` the delta since `b38bf23a` is `MailContentService` and the version in
  `tauri.conf.json`. **No finding on this boundary**: whichever connection a body comes over,
  it goes through the same extraction, the same sanitizer and the same stored copy, and a body
  that is withheld is withheld as before (read). Which _message_ the body belongs to is Boundary
  1's: B1-33 (Low, open), a body stored for another message when two renames overtake the
  read, older than this change ([IMAP_SMTP_AUDIT.md](IMAP_SMTP_AUDIT.md) §4ai). Such a body is
  sanitized like any other. No code or test changes. No STRIDE row moves. Verdict: **PASS**.

- **2.24** (2026-12-25) — **a body is fetched over the connection that has just renamed its
  folder** (#973), by the author of the change. `MailContentService` takes the IMAP lane of
  the fetch from `FolderListCache.laneToRead` and names it no longer itself. What is
  fetched, and how it is extracted, sanitized and stored, is unchanged
  ([IMAP_SMTP_AUDIT.md](IMAP_SMTP_AUDIT.md) 2.44). No STRIDE row moves, anchor unchanged,
  the drift acknowledged. Verdict unchanged.

- **2.23** (2026-12-23) — **the independent pass over 2.22, re-verified against
  `b38bf23a`**, the squash commit of #1198, clearing one acknowledgement, by a session
  that wrote none of it. The rule was the default of [AUDIT_GUIDE.md](AUDIT_GUIDE.md) §5
  (the method paragraph of 2.23). **No security finding, and the fix holds:** a long
  message keeps its last lines on every paper, open and ticked, nothing changes on screen,
  and wide content loses nothing it did not lose before. One claim is narrowed: with large
  text at a display scale of 125 to 175 percent the last line can still be cut into (Low,
  functional, open). The blank body of a ticked message has its cause, and like a new
  observation on a scrolled message it was seen only in the PDF over the DevTools
  protocol, not in the real print preview. Verdict: **PASS**.

- **2.22** (2026-12-23) — **a long message keeps its last lines in print** (#1198),
  the defect the pass of 2.21 found in the fix of 2.20, fixed with the candidate of
  that pass. The frame's own style gets one rule for print that takes its scrollbar
  off, so the text has the width it was measured at. The three style hashes move in
  `mailFrame.ts`; the forwarder, the sandbox, the rest of the policy and what the
  frame may load do not. The drift is acknowledged, the anchor stays `469ed45f`, and
  the fix waits for a pass by another session. Verdict: **PASS**, the smaller
  observations of 2.21 open.
- **2.21** (2026-12-23) — **the independent pass over 2.20, re-verified against
  `469ed45f`**, the squash commit of #1196, clearing one acknowledgement, by a
  session that wrote none of it. The rule was the default of
  [AUDIT_GUIDE.md](AUDIT_GUIDE.md) §5 (the method paragraph of 2.21). **No security
  finding.** The hash and both policies are right, the posted heights, the width
  and the scroll position give a hostile body nothing, and no image loads for a
  sender who is not trusted. **The fix holds in part:** the claim that the measured
  height is exact was false and is corrected. A long message of ordinary text still
  loses its last lines, and a ticked one on A4 and Letter does so since #1196
  (Medium, functional, open), with a candidate fix tried in a copy. Five smaller
  observations are recorded beside it. Verdict: **PASS**, one functional
  observation open (Medium).

- **2.20** (2026-12-23) — **a long message prints whole whatever the paper and the pane**
  (#1196), on the maintainer's decision to fix it before the release. Both printing
  observations of 2.19 are fixed, but for a window out of sight, and two more routes
  to the same cut print found on the way. The forwarder posts three heights and
  whether the document has loaded, where it posted one height; the parent checks
  their number and type and clamps each as before. It writes one thing it did not,
  the width of its own document, and may scroll that document back to where it was.
  Its hash changes in `mailFrame.ts` and in both policies of `tauri.conf.json`; the
  sandbox, the rest of both policies and what the frame may load do not. Remote
  images load under the same two choices as before. The drift is acknowledged, the
  anchor stays `1daae33c`, and the fix waits for a pass by another session. Verdict:
  **PASS**, one functional observation open in part (Low).

- **2.19** (2026-12-23) — **the independent pass over the fix of 2.18: re-verified
  against `1daae33c`**, the squash commit of #1190, clearing one acknowledgement,
  by a session that wrote none of it. The rule was the default of
  [AUDIT_GUIDE.md](AUDIT_GUIDE.md) §5 (the method paragraph of 2.19). The fix
  holds: with the script before it beside it as the control, no long message
  printed cut in WebView2 or in Edge. The hash and both policies are right, no
  message can take the body's width, and the timer is bounded. No claim of 2.18
  was false; how late a layout may come is made precise. **Two observations
  recorded**, both older than the fix: a long message loses its end where the
  paper is narrower than the width it was measured at, which includes the open
  message on A4 (Medium, functional), and a frame that never gets to measure
  itself prints cut (Low, functional). Neither is fixed here. Verdict: **PASS**, no
  security finding open.

- **2.18** (2026-12-22) — **a long ticked message no longer prints cut in the state
  2.17 found**, on the maintainer's decision to fix it. The forwarder reports no
  height until the body has a width, where 2.16 asked the window, and measures
  again more often. Its hash changes in `mailFrame.ts` and in both policies of
  `tauri.conf.json`. What it can do does not change: it reads its own size and
  posts the height it posted before. The drift is acknowledged, the anchor stays
  `2a79678f`, and the fix waits for a pass by another session. Verdict: **PASS**,
  no finding open.

- **2.17** (2026-12-22) — **the independent pass over the fix of 2.16: re-verified
  against `2a79678f`**, the squash commit of #1188, clearing one acknowledgement,
  by a session that wrote none of it. The rule was the default of
  [AUDIT_GUIDE.md](AUDIT_GUIDE.md) §5 (the method paragraph of 2.17). The hash and
  both policies are right, a message gains nothing from the timer, and the parent's
  check holds. **Claim corrected:** 2.16 said a ticked message no longer prints cut.
  It still can, in 7 of 809 prints of a long message in WebView2, when the frame has
  its width and its document no layout yet; recorded as open (Low, functional) with
  its upgrade path. What was tried is under the observation. Verdict: **PASS**, no
  security finding open.

- **2.16** (2026-12-22) — **a ticked message no longer prints late and cut**, the
  observation 2.12 recorded, fixed by a session that wrote none of the code
  before it. The forwarder measures the document again until the frame has a
  width, and its hash changes in `mailFrame.ts` and in both policies of
  `tauri.conf.json`. What it can do does not change: it reads its own size and
  posts the height it posted before, which the parent validates and clamps as
  before. Tests run the forwarder against a document that gets its width late,
  and an e2e test prints one; with the timer or the check of the width taken
  out, both suites fail. The drift is acknowledged, the anchor stays
  `ff04bf77`, and the fix waits for a pass by another session. Verdict:
  **PASS**, no finding open.

- **2.15** (2026-12-22) — **the independent pass over the fix of F9: confirmed**,
  by a session that wrote none of it. No network error report leaves WebView2 with
  the app's arguments. Nothing under `Code paths` moved, so the anchor stays
  `ff04bf77`. **Claims corrected:** `Alt-Svc` ties messages together until the
  page loads again, as the TLS session does, and the maintainer accepted it with
  it; and the profile can keep a hash of an image host's name, which 2.13 ruled
  out and no image can read back. What was tried is under F9. Verdict: **PASS**, no
  finding open.

- **2.14** (2026-12-22) — **F9 fixed for the network error reports, accepted for
  the TLS session**, both on the maintainer's decision, by the session that found
  it. One feature more is turned off in the WebView2 arguments; the frame, its
  policy and the forwarder do not change. Nothing under `Code paths` moved, so the
  anchor stays `ff04bf77` with no drift to acknowledge here; the updater audit
  acknowledges it (1.37). The fix waits for a pass by another session. The held
  Delete that 2.11 recorded is fixed in the same change, outside `Code paths`.
  Verdict: **PASS**, no finding open.

- **2.13** (2026-12-22) — **the independent pass over the fix of F8: confirmed,
  re-verified against `ff04bf77`**, the squash commit of #1185, clearing one
  acknowledgement, by a session that wrote none of it. The rule was the default
  of [AUDIT_GUIDE.md](AUDIT_GUIDE.md) §5 (the method paragraph of 2.13). What was
  tried is under F8, in WebView2 as well. **One finding, F9** (Low, privacy),
  open: until the page loads again, network error reports and a resumed TLS
  session tie messages together as the cookie did. It reaches confidentiality, so
  by the rule it blocks until it is fixed or accepted. **Claims corrected:** a
  cookie is sent within the message that got it, where the threat model said none
  is, and the messages are divided by the sandbox together with the attribute, not
  by the attribute alone. Verdict: **PASS**, with F9 open.

- **2.12** (2026-12-22) — **F8 fixed**, by the session that found it, on the
  maintainer's decision to fix rather than accept. The message body's iframe is
  `credentialless`; its sandbox, its policy and the forwarder do not change.
  Under `Code paths` one attribute and a comment in `MessageContent.svelte`
  moved. Anchor `c98c0346` unchanged; the drift is acknowledged and waits for its
  pass. One observation recorded, on the print sheet. Verdict: **PASS**, no
  finding open.

- **2.11** (2026-12-22) — **the independent pass over the fix of F7: confirmed,
  re-verified against `c98c0346`**, the squash commit of #1184, clearing one
  acknowledgement, by a session that wrote none of it. The rule was the default
  of [AUDIT_GUIDE.md](AUDIT_GUIDE.md) §5 (the method paragraph of 2.11). What was
  tried against each claim is under F7. **One finding, F8** (Low, privacy),
  open: a remote image the user asked for can set a cookie that comes back with
  the next one. It reaches confidentiality, so by the rule it blocks until it is
  fixed or accepted. **Recorded:** a held Delete deletes message after message
  (Low, functional), in the list of every release and now in the body too.
  **Claims corrected:** `Applies to` did not count #1184 among what v0.2.2 lacks,
  and F7 spoke of the old policy, the e2e preview and the parity script's comment
  as if 2.10 had not changed them. Verdict: **PASS**, with F8 open.

- **2.10** (2026-12-22) — **F7 fixed**, by the session that found it. The app's
  policy names the forwarder's hash and allows `https:` images, the forwarder
  relays `repeat`, and its hash is new for it. The payload gains that one
  boolean, checked by the guard; the frame's sandbox and its own policy do not
  change. The e2e suites now run under the app's policy, and a unit test holds
  the two policies together. Anchor `d075c991` unchanged; the drift is
  acknowledged and waits for its pass. Verdict: **PASS**, no finding open.

- **2.9** (2026-12-22) — **re-verified against `d075c991`**, the squash commit
  of #1178, clearing the two acknowledgements recorded since `d8643f71` (#1147,
  #1178), by a session that wrote neither. Both notes hold: the forwarder gains
  one cancelled letter and nothing it posts, its hash matches, and the announced
  subject is text in the live region. The §2 checklist, run again, holds: no
  `{@html}`, and the sinks only in vitest files. **No security finding. One
  functional finding, F7 (High), open:** the app's CSP reaches into the body
  frame of a packaged build, so the fixes of F1 and of F2's remote images do not
  work there, though both were recorded as fixed. Two observations recorded.
  `Code paths` gains `frontend/src-tauri/tauri.conf.json`, which decides F7.
  Verdict: **PASS**, with F7 open.

- **2.8** (2026-12-14) — **re-verified against `d8643f71`**, the squash
  commit of #1101, by a session that wrote none of the fix it read (#1101,
  #1102), clearing the one acknowledgement recorded since `0b141e4d`. One pass
  over the fix of F6, held to the rule of [AUDIT_GUIDE.md](AUDIT_GUIDE.md) §5
  stated before it began (the method paragraph of 2.8). **F6 confirmed fixed;
  no security finding.** Every half of the fix fails a named case when
  switched off, run and seen. Corrected: `bodyWithheld` is set on four returns,
  not two; of the two focus cases of #1102 only the notice's fails when the
  form is drawn while the draft loads; and the `Applies to` row said F6 does
  not arise in v0.2.2-beta.2, where its oversize half does. Verdict unchanged:
  **PASS**.
- **2.7** (2026-12-08) — F6's notice **heard with NVDA** by the maintainer.
  The first listen found focus dropped on the way to it, fixed by #1102: the
  composer draws no form until a reopened draft has loaded and places focus
  itself. Recorded in F6. No code under `Code paths` changed; the anchor stays
  `0b141e4d`, and F6 still waits for its independent pass. Verdict unchanged:
  **PASS**.
- **2.6** (2026-12-08) — **F6 fixed** (#1100), by the session that wrote the
  fix and so **waiting for an independent pass**. The content endpoint marks
  the sentence it serves in place of a body it cannot show (`bodyWithheld` on
  `MailContentResponse`, from `MailContentService`'s `ShownContent`), and the
  composer opens no form for a reopened draft whose body is one: it says the
  draft cannot be edited here and stays on the server unchanged, and starts no
  session that could save, send or discard it. The first upgrade path of 2.5,
  an empty body, was set aside because its first autosave would replace the
  draft it cannot show. The cases that fail without the fix are named in F6,
  run and seen. §1 and the compose row of §2 follow. The anchor stays
  `0b141e4d`; the drift under `Code paths`, `MailContentService` alone, is
  acknowledged in the ledger as one record. Verdict unchanged: **PASS**.
- **2.5** (2026-12-08) — re-verified against `0b141e4d`, the squash commit of
  #1098, by a session that wrote none of the delta it read, clearing the two
  acknowledgements recorded since 2026-11-30. The delta since `8bef11c` was
  read as one change (#1058, #1098; the method paragraph names what it
  followed outside `Code paths`), held to the rule of
  [AUDIT_GUIDE.md](AUDIT_GUIDE.md) §5 stated before the pass. **No security
  finding.** 2.4's claims hold: `protectionOf` reads Content-Type headers
  only, which select one of three first-party sentences and are never
  rendered; for a `multipart/signed` it asks for the content the sync's
  attachment walk already builds from the structure, which costs no command
  (Angus's `getDataHandler`, read from the bytecode); the sentence goes
  through `escapePlainText` and is never persisted by the service; and the
  header card's signed sentence is i18n text interpolated as text. #1058
  changes no sink: the trust button is `aria-disabled` while its request
  runs, and `Button` refuses a press then, so the per-sender trust is still
  written once per press and only by a press. The §2 checklist, re-run:
  `{@html}` still 0; the sink sweep returns vitest files only, each assigning
  a first-party literal; `sanitizeMailHtml` still consumed only by
  `mailFrame.ts`; `mailHtmlToPlainText` still only the plain-text view and
  the compose prefill; the safelist and the four caps unchanged; the frame and
  its hashes byte-identical. **One claim was false at the audited commit and
  is corrected** (§2): "never quoted" rested on three `MailContentServiceTest`
  cases, the two of B1-1 and the one of 2.4, that passed with their guards
  switched off, because the mocked message source answered `null` and the
  sentence rendered as `""`; the cases now stub the sentence, a fourth covers
  an encryption found on the server, and all four fail with the guards
  switched off, run and seen. The behaviour itself was right. Made more
  precise: §1 says what the sender chooses and that neither body is quoted.
  **Recorded, not chased: F6** (Low, functional), a draft reopened for
  editing opens with the sentence as its body, encrypted since #1098 and over
  the cap since B1-1, with its upgrade path. `MailFacade`'s javadoc, which
  named the oversize sentence as the content endpoint's one substitution, now
  names both and the draft prefill. A signed message's label is the sender's
  claim, which §2 now states with why it vouches for nothing. No STRIDE row
  moves. Verdict unchanged (**PASS**). Threat model 3.76.
- **2.4** (2026-12-08) — **a second body served without persistence: the
  sentence of an encrypted message** (§1). `MimePartExtractor.protectionOf`
  reads from the Content-Type of the top-level part, and for
  `multipart/signed` of its second part, whether a message is signed or
  encrypted in S/MIME or OpenPGP; it reads no part's bytes and verifies or
  decrypts nothing (docs/DECISIONS.md, "Signed mail is labelled, not
  verified"). For an encrypted message, or S/MIME the app cannot open,
  `MailContentService` serves a localized sentence
  (`mail.message.bodyEncryptedSmime`, `mail.message.bodyEncryptedOpenpgp`,
  `mail.message.bodyOpaqueSmime`) through `escapePlainText`, never persisted,
  never quoted, and without IMAP once the sync stored the protection; before
  this the body was empty. The signature part of a `multipart/signed` is left
  out of the attachment metadata, so it is not listed and gives no paperclip.
  The header card shows a signed message's sentence as text
  from the i18n bundle, no markup. Nothing the sender controls reaches a sink
  that it did not reach before: the sanitizer, the frame's sandbox and CSP,
  the remote-image blocking and the link handling are untouched.
  `MimePartExtractorProtectionTest` and `MailContentServiceTest` cover it.
  **Written by the author of the change**, so the anchor stays at 2.3's and
  the drift is acknowledged in `docs/audit-freshness.json` until a pass
  re-verifies it. Verdict unchanged: **PASS**.
- **2.3** (2026-11-18) — re-verified against `8bef11c`, the squash commit of
  #948, every claim, by a session that wrote none of the delta it read,
  clearing the six acknowledgements recorded since 2026-10-27, two short of
  the ledger's cap. The delta since `246b2ba` was read as one change (#804,
  #809, #889, #929, #942, #948; the method paragraph names what each moved),
  held to the rule of [AUDIT_GUIDE.md](AUDIT_GUIDE.md) §5 stated before the
  pass. **No finding.** `HtmlSanitizer`, `MimePartExtractor`,
  `RemoteImageAllowlistService` and `content-sanitizer.ts` are byte-identical
  to `246b2ba`; `MailContentService` differs by the name of one lambda
  parameter its body never read. The frame's sandbox, its CSP directives and
  its style hashes are as they were; the script differs only in the Shift list
  of the forwarder's `preventDefault` predicate, now `/^[rgiw]$/i`, which
  cancels two more chords the app claims and adds nothing to what the
  forwarder posts. Every new way into the remote-image opt-in — the palette
  entry, Ctrl+Shift+W, the trust button that now names its address — either
  ends in the banner's `revealRemoteImages` or only moves focus, so §2's
  tracking row holds: no remote image loads without a gesture on that message
  or a sender the user trusted, and never on that trust alone in junk. The §2
  checklist, re-run: `{@html}` still 0 across `frontend/src`;
  `sanitizeMailHtml` still consumed only by `mailFrame.ts`
  (`buildMailFrameSrcdoc` and `countRemoteImages`); `mailHtmlToPlainText`
  still only the plain-text view and the compose prefill; the safelist and the
  20 / 2 MiB / 8 MiB / 8 MiB caps unchanged; the `srcdoc` and `sandbox`
  bindings still occur once each. The script hash and all three style hashes
  were **recomputed from the source literals** and match. One claim was false
  at the audited commit and is corrected: §2 listed five `innerHTML`
  occurrences in four test files, where #848 and #946 had added three more
  (two of them gone again with #948), all vitest and all first-party literals,
  so production code is still at 0. The row now states the property each
  occurrence has and leaves the list to the §4 command, since this was the
  fourth time the list went stale. Made more precise: §2 says why the print
  sheet's frames are out of reach of the palette entry and the shortcut, and
  the 2.2 note under F2 says which handler each runs; §4 no longer counts
  `HtmlSanitizerTest`'s cases. `Applies to` moves from V0.1.0 to V0.2.0. No
  STRIDE row moves. Verdict unchanged (**PASS**). Threat model 3.55.
- **2.2** (2026-11-10) — **remote-image trust is narrower, revocable and
  reachable from the keyboard** (§2 tracking pixels, §3 F2). Not a
  re-verification: the anchor stays `246b2ba` and the drift under
  `message-detail` and `mailFrame.ts` is acknowledged in the ledger. What
  moved under `Code paths`: `MessageContent.svelte` takes
  `remoteImageTrustOffered` and renders the second button only where trust can
  be given, names the sender's address in it, routes the allow-list call
  through `mail/remoteImageTrust.ts` (which also drops that sender's cached
  bodies), publishes its two actions for the palette command and the
  shortcut, and on a deliberate open pushes one sentence to the polite
  announcer after the body takes focus; `MessagePrintSheet.svelte` passes the new prop on; and the frame
  forwarder's Shift list in `mailFrame.ts` gains `w`, with the script hash
  recomputed (`MAIL_FRAME_SCRIPT_SHA256`, asserted by `mailFrame.test.ts`).
  The sandbox, the CSP directives and the sanitizer are untouched, and remote
  images still load only on a gesture for that message or for a sender the
  user trusted — now never in junk. Verdict unchanged (**PASS**). Threat model
  3.47.
- **2.1** (2026-10-25) — re-verified against `246b2ba`, every claim, by a
  session that wrote none of the delta it read, clearing the seven
  acknowledgements recorded since 2026-09-22, one short of the ledger's cap.
  The delta since `c0ff3b0` was read as one change (#555, #599, #608, #689,
  #693, #721, #745; the method paragraph names what each moved), held to the
  rule of [AUDIT_GUIDE.md](AUDIT_GUIDE.md) §5 stated before the pass. **No
  finding.** None of the delta touches the sanitizer, the frame's sandbox or
  its CSP beyond the style hash: `HtmlSanitizer`, `MimePartExtractor`,
  `RemoteImageAllowlistService` and `content-sanitizer.ts` are byte-identical
  to the anchor; `MailContentService` refuses a body for a paused account
  before the fetch and leaves the fetch action, the sanitize call, the cid
  collection, the plain-text escape and the oversize flag as they were. The
  §2 checklist, re-run: `{@html}` still 0 across `frontend/src`;
  `sanitizeMailHtml` still consumed only by `mailFrame.ts`
  (`buildMailFrameSrcdoc` and `countRemoteImages`); `mailHtmlToPlainText` still
  only the plain-text view and the compose prefill; the safelist and the
  20 / 2 MiB / 8 MiB / 8 MiB caps unchanged; the `srcdoc` binding still occurs
  once. The script hash and all three style hashes were **recomputed from the
  source literals** and match. Static only; the tests cited passed in CI on
  `main` at `246b2ba`. Two claims were false at the audited commit, each
  corrected here: the §4 commands for the sink sweep, the safelist and the
  caps had lost their backslashes and `-E` when they were written in 1.9 and
  returned no line, so the sweep read as zero whatever the tree held; and §2
  counted two `innerHTML` test occurrences, where #556 and #734 had added three
  more, all vitest and first-party literals, so production code is still at 0.
  In the threat model, the Boundary 4 **T / I** row named a count of the
  frontend sanitizer's unit tests from the initial import, which no gate
  recomputes and which had moved; the count is dropped. Added: the per-step
  style hash of #689 in §1 and §4, and the `Auditor` row the guide requires.
  Verdict unchanged (**PASS**).
- **2.0** (2026-09-21) — re-verified against `c0ff3b0`, closing the six
  acknowledgements the ledger held rather than adding a seventh for the change
  that prompted it: printing the messages ticked in a list (#532) mounts the
  message-body frame a second time. Route 1 of `docs/audit-freshness.json`, so
  the entry for this audit is deleted and `Audited commit` carries the anchor
  again. Drift since `0c1b61b` was four files, each read in full rather than
  taken from the six notes. `MailContentService` names the IMAP lane it fetches
  a missing body on (one argument and its import; still `executeReadOnly`).
  `MessageMoveControl.svelte` moved to the shared menu wrapper and lists folder
  names, never message content. `mailFrame.ts` narrowed the in-frame
  `preventDefault` predicate to the combinations the app claims, added Ctrl+P
  to them, and has the forwarder measure its document and post the height; the
  parent validates that message (`isMailFrameHeightMessage`), clamps it to
  20 000 px, and applies it only between `beforeprint` and `afterprint` and
  only to the document it was measured on (`printHeightFor`), so the number a
  mail authors can stretch its own print and nothing else.
  `MessageContent.svelte` gained that print-height handling, the
  `shouldFocusBody` rule, a per-instance heading id and a `printOnly` mode.
  New in the tree is `MessagePrintSheet.svelte`, which mounts `MessageContent`
  once per ticked message — the same `buildMailFrameSrcdoc`, the same
  `sandbox="allow-scripts"` without `allow-same-origin`, the same CSP — inside
  an `inert`, `aria-hidden` container; its header fields are Svelte text
  interpolation, as in `MessageHeaderCard`. A second mount of the one sink, not
  a second sink: the `srcdoc` binding still occurs exactly once in
  `frontend/src`. `printOnly` removes behaviour (body focus, the remote-image
  banner) and adds a one-shot callback on the height report the parent already
  validates; the sheet seeds remote images from the per-sender allow-list only,
  so a print loads no more than opening the message would, and §2's tracking
  row now says so. The §2 checklist was re-run with the §4 commands: `{@html}`
  still 0 across `frontend/src`; the two `innerHTML` occurrences still both
  vitest, still first-party constants; `sanitizeMailHtml` still consumed only
  by `mailFrame.ts` (`buildMailFrameSrcdoc` and `countRemoteImages`);
  `mailHtmlToPlainText` still only the plain-text view and the compose prefill;
  the safelist and the 20 / 2 MiB / 8 MiB / 8 MiB caps unchanged;
  `HtmlSanitizerTest`, `HtmlSanitizerMalformedInputTest` and
  `MimePartExtractorTest` green, counted in the XML reports. Both CSP hashes
  were **recomputed from the source literals** and match the constants the
  frame CSP is built from. Verdict unchanged (**PASS**).
- **1.9** (2026-09-03) — re-verified against `0c1b61b`, closing the six
  acknowledgements the ledger had reached rather than adding a seventh. Route 1
  of `docs/audit-freshness.json`, so the entry for this audit is deleted and
  `Audited commit` carries the anchor again. Drift since `d558098` was three
  files, each read rather than reasoned from: `HtmlSanitizer` gained a javadoc
  summary and lost a trailing `continue` (control-flow-neutral, the `if`/`else if`
  chain is the whole loop body); `mailFrame.ts` gained an in-frame
  `preventDefault` for the shortcut combinations the app claims; and
  `MessageContent.svelte` moved three assignments of `loadRemoteImages` into one
  helper that also focuses the frame and announces the outcome. None of them
  touches what the verdict rests on. `MimePartExtractor`, `MailContentService`,
  `RemoteImageAllowlistService` and `content-sanitizer.ts` are byte-identical to
  the previous anchor. The §2 checklist was re-run against the tree with the
  commands in §4: `{@html}` still 0 across `frontend/src`; the two `innerHTML`
  occurrences still both vitest, still first-party constants; the frame still
  `sandbox="allow-scripts"` with no `allow-same-origin` and `default-src 'none'`;
  the safelist still `Safelist.relaxed()` minus `style` with `img src` stripped of
  `http`/`https`; the caps still 20 / 2 MiB / 8 MiB / 8 MiB; the compose path
  still flattens through `mailHtmlToPlainText` / `Safelist.none()`. Both CSP
  hashes were **recomputed from the source literals**, not compared to a note:
  script and style each match what the frame declares, so "exactly one script may
  execute" still holds after the forwarder changed. One row was trued rather than
  left technically false: §2 said `sanitizeMailHtml` is imported only by
  `buildMailFrameSrcdoc`, but `countRemoteImages` has called it since the F2
  opt-in shipped (#132). The security half of the row is unchanged — that second
  consumer parses into a detached, inert document and only counts nodes — but the
  claim named the wrong consumer for two months. Verdict unchanged (**PASS**).
- **1.8** (2026-08-31) — no claim changed and the anchor stays `d558098`;
  what changed is that one of them is now tested. The verdict rests on jsoup
  neutralising attacker-controlled HTML, but every case in `HtmlSanitizerTest`
  feeds it markup a parser agrees about, so the malformed-input behaviour the
  Cleaner actually depends on was unasserted. New
  `HtmlSanitizerMalformedInputTest` closes that: 17 malformed payloads against
  a security invariant, three controls proving the checker bites, and two
  exact-output cases for well-formed mail. Written after the jsoup 1.23.2 bump
  (#349), whose parser changes a differential run showed to be safe here — see
  the two new bullets in §4 for the method and why `check:audits` does not
  cover dependency moves.

- **1.7** (2026-08-26) — re-verified against `d558098`, closing the two
  acknowledgements the ledger had accumulated (the 2026-08-08 pre-structure
  record and the 2026-08-26 F5 record) rather than adding a third. Route 1 of
  `docs/audit-freshness.json`, so the entry for this audit is deleted: the
  `Audited commit` now carries the anchor again. The §2 checklist was re-run
  against the tree, not reasoned from the diff: `{@html}` still 0 across
  `frontend/src`; `sanitizeMailHtml` still imported only by `mailFrame.ts`
  (plus its own test); the frame still `sandbox="allow-scripts"` with no
  `allow-same-origin` and `default-src 'none'; img-src data:`; the backend
  safelist still `Safelist.relaxed()` minus `style` with `img src` stripped of
  `http`/`https` and links forced to `target="_blank"` +
  `rel="nofollow noopener noreferrer"`; `MimePartExtractor` still caps depth at
  20 and bytes at 2 MiB/image, 8 MiB/message, 8 MiB/body; the compose path
  still flattens through `mailHtmlToPlainText` / `Safelist.none()`; and
  `isOpenableMailLink` still refuses the app's own origin (the F5 fix). One
  enumeration was trued rather than left technically false: §2 said a single
  `innerHTML` occurrence exists in `stores/palette.test.ts`, but #300 added a
  second in `components/grid/rowActivation.test.ts`. The security half of that
  row is unchanged — both are vitest files taking a first-party constant, so
  production code is still at 0 — but the count in the parenthetical had rotted.
  Verdict unchanged (**PASS**).
- **1.6** (2026-08-26) — new finding **F5** (a body link written `href="#"` or
  `href="/x"` reached the parent already resolved against the app's own base
  URL, passed the protocol allow-list and was opened in the OS browser) and its
  fix: `isOpenableMailLink` also refuses the app's own origin. Verdict
  unchanged (**PASS**) — nothing was exploitable, the opened URL was always on
  our origin with a path the message chose, and the fix lets strictly fewer
  URLs reach `shell:allow-open`. The base-URL behaviour was established in
  Chromium rather than from the spec, and it is the reason the check could not
  stay protocol-only: a `srcdoc` document inherits the container's base URL,
  sandbox or not. Also corrected under F5: the refused-protocol path shared the
  error toast F4 gave the failed-open path, and an error tone is announced
  assertively — a placeholder anchor now reports politely instead of
  interrupting. Drift under `Code paths` acknowledged by object id in
  `docs/audit-freshness.json`.
- **1.5** (2026-08-20) — new finding **F4** (a bare URL in a `text/plain` body
  was inert text, so it was neither clickable nor announced as a link) and its
  fix: `escapePlainText` linkifies `http(s)` URLs. Verdict unchanged (**PASS**)
  — the generated anchor is a subset of what layer [1] already allows HTML
  bodies, it passes through layers [2] and [3] untouched, and the escaping is
  not relaxed (the URL pattern cannot match a quote or an angle bracket, so no
  attribute break-out is possible; covered by a test). Also recorded under F4:
  a body-link click that failed to open reported only to `console.warn`, which
  is invisible in a packaged build — both failure paths now raise an error
  toast. Drift under `Code paths` acknowledged by object id in
  `docs/audit-freshness.json` rather than a bumped `Audited commit`, which
  would point at a pre-squash SHA.
- **1.4** (2026-08-08) — re-verified against `5799e8b` after `check:audits`
  reported four commits of drift, all of them outside the rendering chain:
  #203 edits a comment in `mailFrame.ts` (a key name in prose, no code), #197
  rewrites focus handling in `MessageContent.svelte` without touching how the
  `srcdoc` is built, #226 renames a CSS class in `MessageMoveControl.svelte`,
  and `fc71cb4` is the B1-1 body cap §1 already describes. The §2 checklist
  was re-run mechanically: `{@html}` still 0, `sanitizeMailHtml` still
  imported only by `mailFrame.ts` (plus tests), the frame still
  `sandbox="allow-scripts"` with no `allow-same-origin` and
  `default-src 'none'`. One line was made more precise rather than left
  technically false: the dangerous-sink sweep is 0 in **production** code, but
  `stores/palette.test.ts` now assigns the constant `''` to
  `document.body.innerHTML` in a vitest teardown, so the unqualified "0
  occurrences in `frontend/src`" no longer held literally. Verdict unchanged
  (**PASS**).
- **1.3** (2026-07-10) — claims re-verified against `fc71cb4` after the B1-1
  bounded-body-fetch fix landed upstream of layer [1] (bounded 8 MiB body read,
  order-agnostic `selectAlternative` that also renders `multipart/related`
  alternatives, un-persisted localized oversize placeholder, reply/forward
  quoting oversize as empty). All new content paths flow through the existing
  `sanitize`/`escapePlainText` chokepoint — the verdict and both frontend
  layers are unchanged (re-checked: no `{@html}`/DOM sinks, `sanitizeMailHtml`
  consumed only by the frame builder, `<pre>` allow-listed). §1 notes the
  placeholder nuance; §2 DoS row trued to the full set of byte caps.
- **1.2** (2026-07-09) — added the audited-commit header row (`d55b753`,
  claims re-verified during the truing pass). No content change.
- **1.1** (2026-07-09) — trued §1/§2 to the shipped F2 remote-image opt-in
  (same-day drift): the default posture is unchanged (blocked by default), but
  an `https` URL is preserved inertly in `data-voxrox-remote-src` rather than
  dropped, and the "no load-remote-content toggle" claim no longer held once
  the §3 F2 opt-in shipped. No change to the verdict.
- **1.0** (2026-07-08) — initial audit.

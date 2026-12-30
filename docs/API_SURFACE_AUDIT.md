# VoxRox Mail — Sidecar HTTP API Surface Audit

|                    |                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                         |
| ------------------ | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| **Version**        | 1.80                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                    |
| **Date**           | 2026-12-30                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                              |
| **Applies to**     | VoxRox Mail at or after the audited commit. The published `v0.2.3` (`e86ac769`) predates #1192 and #1194 under `Code paths`: it has none of the four folder endpoints of §2, nor the three codes and the throw site that came with them in §3. It also predates #1221, #1225, #1238 and #1258: the parts of a message that is nothing but another message are numbered as before 1.59, its message detail has no `replyTo` (§2) its conversation listing has no `folderMessageIds` (1.63) and its message content no `bodyIncomplete` (1.70). Nor does it have #1265, #1267 and #1269: a stored credential it cannot decrypt answers 500 (1.74), its dump names an account without a template by a Czech word (1.75), it has a listing endpoint for drafts, and an entry of its `violations` has a message key (1.76). Before #1276 it takes 50 attachments in a send and a draft save, not 500 (1.78). Every other claim holds for it. The published `v0.2.2` (`1fae3172`) predates #1133, #1137, #1181, #1182 and #1201 under `Code paths`, of which the last three alone move a claim: it logs a client error report as sent, an address in it and the query of a URL included (§5, A10), and its emptying of a folder answers with two numbers, not three (§2), as in every release named below that has them. The published `v0.2.2-beta.2` (`91fd131c`) also predates #1098, #1101 and #1118: its message detail has no `protection` and its message content no `bodyWithheld` (§2), and every other claim holds for it. The published `v0.2.1` (`2ee6265`) predates #1012, #1013 and #1028 under `Code paths`: its validation errors name each field by its Java path in `detail` and `messageArgs`, its catch-all answers "An internal server error occurred." (§3), and its nested lists validate each element through `@Valid` on the list rather than on the element type (§2); it also predates A8's fix (#1033, outside `Code paths`), so an address of thousands of domain labels still answers 500 there and stops a folder's sync; it predates the emptying of the trash and the junk folder (#1078) too, so it has neither endpoint of §2 nor the 409 of §3 (1.36 left this out; corrected at 1.37); every other claim holds for it, A9 included. The published `v0.1.0` (`0d84ec6`) also predates #763, #776, #780, #781, #784, #794 and #980 to #1003 under `Code paths`: it has neither the cause for SMTP AUTH turned off (§3), nor the empty attachment of A1, nor the redactors of 1.21 and 1.23 (A4 outside the Basic Multilingual Plane, A5, A6, A7), nor the address rule and the stripping of §2, and so not A8, and every other claim holds for it                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                          |
| **Audited commit** | `175bf8cc`, the squash commit of #1277 on `main` (1.79, re-verified 2026-12-30, clearing two acknowledgements; under `Code paths` it differs from `d2deb0c1` by #1274 and #1276 alone, by git log on the paths); 1.77–1.78 anchor `d2deb0c1`, the squash commit of #1270 on `main` (1.77, re-verified 2026-12-29 by the pass over #1261 to #1270 on `main`, clearing three acknowledgements; under `Code paths` it differs from `0d3bbecc` by #1265, #1267 and #1269 alone, by git log on the paths); 1.71–1.76 anchor `0d3bbecc`, the squash commit of #1258 on `main` (1.71, re-verified 2026-12-28 by the pass over #1258 on `main`, clearing one acknowledgement; under `Code paths` it differs from `95b1388d` by #1258, in `MailContentResponse.java`, alone, by git log on the paths); 1.69–1.70 anchor `95b1388d`, the squash commit of #1247 on `main` (1.69, re-verified 2026-12-27 by the pass over #1247 on `main`, clearing one acknowledgement; under `Code paths` it differs from `823af3d6` by #1247, in `AttachmentService.java`, alone, by git log on the paths); 1.66–1.68 anchor `823af3d6`, the squash commit of #1245 on `main` (1.66, re-verified 2026-12-27 by the pass over #1245 on `main`, clearing one acknowledgement; under `Code paths` it differs from `ac397f84` by #1245, in `AttachmentService.java`, alone, by git log on the paths); 1.64–1.65 anchor `ac397f84`, the squash commit of #1238 on `main` (1.64, re-verified 2026-12-27 by the pass over #1238 on `main`, clearing one acknowledgement; under `Code paths` it differs from `c7839835` by #1238, in `ConversationSummaryResponse.java`, alone, by git log on the paths); 1.62–1.63 anchor `c7839835`, the squash commit of #1225 on `main` (1.62, re-verified 2026-12-26 by the pass over #1220 to #1225 on `main`, clearing two acknowledgements; under `Code paths` it differs from `c50c3f3f` by #1221, in `AttachmentService.java`, and #1225, in `MailDetailResponse.java`, alone, by git log on the paths); 1.58–1.61 anchor `c50c3f3f`, the squash commit of #1218 on `main` (1.58, re-verified 2026-12-26 by the pass over #1217 and #1218 on `main`, clearing two acknowledgements; under `Code paths` it differs from `7d909ab8` by #1216, in `AttachmentService.java`, and #1218, in two descriptions, alone, by git log on the paths); 1.56–1.57 anchor `7d909ab8`, the squash commit of #1212 on `main` (1.56, re-verified 2026-12-25 by the pass over #1212 on `main`, clearing one acknowledgement; under `Code paths` it differs from `0dcd8352` by #1212 alone, in `AttachmentService.java`, by git log on the paths); 1.54–1.55 anchor `0dcd8352`, the squash commit of #1194 on `main` (1.54, re-verified 2026-12-25 by the pass over #1192 and #1194 on `main`, clearing four acknowledgements; under `Code paths` it differs from `b89c28ba` by those two alone, by git log on the paths); 1.46–1.53 anchor `b89c28ba`, the squash commit of #1201 on `main` (1.46, re-verified 2026-12-24 by the pass over #1201 on `main`, clearing one acknowledgement; under `Code paths` it differs from `57bac26f` by #1201 alone, in `EmptyFolderResponse.java`, by git log and object ids on the paths); 1.43–1.45 anchor `57bac26f`, the squash commit of #1182 on `main` (1.43, re-verified 2026-12-22 by the pass over 1.42, clearing one acknowledgement; under `Code paths` it differs from `35c76331` by #1182 alone, in `ClientErrorReportService.java`, by git log on the paths); 1.41–1.42 anchor `35c76331`, the squash commit of #1181 on `main` (1.41, re-verified 2026-12-22 by the pass over 1.40 and the four changes acknowledged beside it, clearing five acknowledgements; under `Code paths` it differs from `0b141e4d` by #1101, #1118, #1133, #1137 and #1181 alone, by git log on the paths); 1.39–1.40 anchor `0b141e4d`, the squash commit of #1098 on `main` (1.39, re-verified 2026-12-08 by the pass over 1.38 and the change acknowledged beside it, clearing two acknowledgements; under `Code paths` it differs from `9bef24fc` by #1087 and #1098 alone, by git log on the paths); 1.37–1.38 anchor `9bef24fc`, the squash commit of #1084 (#1078) on `main` (1.37, re-verified 2026-12-07 by the pass over 1.36 and the two changes acknowledged beside it, clearing three acknowledgements; under `Code paths` it differs from `7446e171` by #1035, #1051 and #1084 alone, by git log on the paths); 1.34–1.36 anchor `7446e171`, the squash commit of #1029 on `main` (1.34, re-verified 2026-11-25 by an independent pass over the whole delta since `a82a5954`, clearing seven acknowledgements; under `Code paths` it differs from `a82a5954` by #980, #985, #988, #1003, #1012, #1013 and #1028); 1.33 anchor `a82a5954`, the squash commit of #978 on `main` (1.33, re-verified 2026-11-20 by the pass over 1.32, clearing two acknowledgements; under `Code paths` it differs from `38dc042` by #978 and two lambda parameters of #942); 1.31–1.32 anchor `38dc042`, the squash commit of #932 on `main` (1.31, re-verified 2026-11-17 by the pass over #930, clearing one acknowledgement; under `Code paths` it differs from `281c9de` by #930 alone); 1.30 anchor `281c9de`, the squash commit of #913 (1.30, re-verified 2026-11-16 by the pass over 1.29, clearing one acknowledgement; under `Code paths` it differs from `41ae063` by #913 alone); 1.28–1.29 anchor `41ae063`, the squash commit of #912 (1.28, re-verified 2026-11-15 by the pass over 1.27, clearing one acknowledgement; under `Code paths` it differs from `22132a8` by #912 alone); 1.26–1.27 anchor `22132a8`, the squash commit of #911 (1.26, re-verified 2026-11-14 by delta in the pass over IMAP/SMTP 1.84 and 1.85, clearing four acknowledgements; under `Code paths` it differs from `2338c31` by three response fields, one springdoc key and comments); 1.25 anchor `2338c31`, the squash commit of #795 (re-verified 2026-10-26 by the pass over IMAP/SMTP 1.79, whose delta under `Code paths` since `f8d07ff` is #794's one line in `DraftController`, clearing one acknowledgement; 1.24 anchor `f8d07ff`, the squash commit of #784, the independent pass over #784, which read the whole delta since `8e00d4e`: #780 as the 1.22 pass confirmed it at `d43358f`, the `application.properties` key of #781, and #784, clearing three acknowledgements; 1.20–1.23 anchor `8e00d4e`, every claim re-verified 2026-10-25, clearing eight acknowledgements at the ledger's cap, where 1.22, the independent pass over #780, left it because a claim of 1.21 did not hold; 1.19 anchor `2d07187`, the independent pass over #705; 1.17 anchor `66a0377`, the independent pass over #704; 1.15 anchor `5def679`, every claim re-verified 2026-10-12, clearing eight acknowledgements at the ledger's cap; 1.14 anchor `55f4afa`, re-verified 2026-10-05; 1.8–1.13 anchor `55fdd1b`, re-verified 2026-09-27) |
| **Code paths**     | `backend/src/main/java/org/voxrox/mailbackend/feature/mail/controller`, `backend/src/main/java/org/voxrox/mailbackend/feature/account/controller`, `backend/src/main/java/org/voxrox/mailbackend/feature/contact/controller`, `backend/src/main/java/org/voxrox/mailbackend/core/clientconfig`, `backend/src/main/java/org/voxrox/mailbackend/core/diagnostic`, `backend/src/main/java/org/voxrox/mailbackend/core/system`, `backend/src/main/java/org/voxrox/mailbackend/core/security`, `backend/src/main/java/org/voxrox/mailbackend/core/config/SecurityConfig.java`, `backend/src/main/java/org/voxrox/mailbackend/core/init/HandshakeService.java`, `backend/src/main/java/org/voxrox/mailbackend/exception`, `backend/src/main/java/org/voxrox/mailbackend/feature/mail/service/AttachmentService.java`, `backend/src/main/java/org/voxrox/mailbackend/feature/mail/dto`, `backend/src/main/java/org/voxrox/mailbackend/feature/contact/dto`, `backend/src/main/java/org/voxrox/mailbackend/feature/account/dto`, `backend/src/main/java/org/voxrox/mailbackend/feature/account/mapper/AccountMapper.java`, `backend/src/main/java/org/voxrox/mailbackend/util/LogMasker.java`, `backend/src/main/resources/application.properties`, `frontend/src/lib/api/clientBootDiagnostics.ts`, `frontend/src-tauri/src/logs.rs`, `frontend/src-tauri/src/redact.rs`                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                       |
| **Auditor**        | Claude (1.0 in #134; 1.8 re-verified by Claude Opus 5.5; 1.14 re-verified by Claude Opus 5.5, a separate agent from the author of 1.9–1.13; 1.15 re-verified by Claude, an independent agent and not the author of #700 or #701; 1.17 the independent pass over #704 by Claude, a session that wrote neither #701 nor #704, which then wrote the 1.18 fix; 1.19 the independent pass over #705 by Claude, an agent separate from the session that wrote #705, which recorded it; 1.20 re-verified by Claude Opus 5.5, a session that wrote none of the delta it read, #708 to #776; 1.21 the fix of A4, A5 and A6 by Claude Opus 5.5; 1.22 its independent pass by Claude Opus 5.5, a session that wrote neither #780 nor 1.21; 1.23 the fix of A7 by Claude Opus 5.5; 1.24 its independent pass by Claude Opus 5.5, a session that wrote neither #784 nor 1.23; 1.25 re-verified by Claude Opus 5.5, in the pass over IMAP/SMTP 1.79 by a session that wrote neither #794 nor 1.79; 1.26 re-verified by Claude Fable 5.2, a session that wrote none of the code in the delta it read; 1.27 the removals of #908 and #909 by that same session; 1.28 a separate agent’s pass over 1.27 with the re-verification against `41ae063`, by Claude Fable 5.2; 1.29 the `threadId` description and the `FolderRole` bound by the session that recorded that pass; 1.30 a separate agent’s pass over 1.29, by Claude Fable 5.2, recorded with the re-verification against `281c9de` by Claude Opus 5.5; 1.31 the pass over #930 with the re-verification against `38dc042`, by Claude Opus 5.5, a session that wrote none of #930 to #932; 1.32 the removal of `PATCH /api/v1/contacts/{contactId}` and the `labelIds` description by Claude Opus 5.5, the session that wrote #974 to #977; 1.33 the pass over 1.32 with the re-verification against `a82a5954`, by Claude Opus 5.5, a session that wrote none of the delta it read; 1.34 the pass over the delta since `a82a5954` by a Claude Opus 5.5 agent that wrote none of it, recorded with the re-verification against `7446e171` by the Claude Opus 5.5 session that wrote #1028 and commissioned the pass; 1.35 the fix of A8 by that same session, with the pass over the fix by a Claude Opus 5.5 agent that wrote none of it; 1.36 the change of #1078 by the session that wrote it, Claude Opus 5.5; 1.37 the pass over 1.36 and the two changes acknowledged beside it, with the re-verification against `9bef24fc`, by Claude Opus 5.5, a session that wrote none of the delta it read; 1.38 the change of #1087 by the session that wrote #1078, Claude Opus 5.5; 1.39 the pass over 1.38 and #1098, with the re-verification against `0b141e4d`, by Claude Opus 5.5, a session that wrote none of the delta it read; 1.40 the masking of #1181 by the session that wrote it; 1.41 the pass over 1.40 and the four changes beside it, with the re-verification against `35c76331`, by Claude Opus 5.6, a session that wrote none of the delta it read; 1.42 the fix of A10 by that same session; 1.43 the pass over 1.42, with the re-verification against `57bac26f`, by Claude Opus 5.6, a session that wrote neither #1182 nor 1.42; 1.44 the third number of the emptying’s answer, by the session that wrote it; 1.45 the pass over it by a separate session, Claude Opus 5.6; 1.46 the pass on `main`, with the re-verification against `b89c28ba`, by Claude Opus 5.6, a session that wrote none of the delta and made neither of those versions; 1.47 the change of #973 by the session that wrote it; 1.48 the pass over 1.47, before it landed, by Claude Opus 5.6, a session that wrote none of it; 1.49 the fix of A11 by the author of the change; 1.50 the pass over that fix by the session of 1.48; 1.51 the number in a refused delete by the author of the change; 1.52 the pass over it by the session of 1.48 and 1.50; 1.53 the description of the refused delete by the author of the change; 1.54 the pass over #1192 and #1194 on `main` with the re-verification against `0dcd8352`, by Claude Opus 5.6, a session that wrote none of them; 1.55 one error of the folder endpoints less, by the author of the change; 1.56 the pass over #1212 on `main` with the re-verification against `7d909ab8`, by Claude Opus 5.6, a session that wrote none of it; 1.57 the attachment of B1-33 by the author of the change; 1.58 the pass over it with the re-verification against `c50c3f3f`, by Claude Opus 5.6, a session that wrote none of it; 1.62 the pass over #1225 with the re-verification against `c7839835`, by Claude Opus 5.6, a session that wrote none of it; 1.64 the pass over #1238 with the re-verification against `ac397f84`, by Claude Opus 5.6, a session that did not write it; 1.66 the pass over #1245 with the re-verification against `823af3d6`, by Claude Opus 5.6, a session that did not write it; 1.67 one claim corrected by the pass over #1246, by Claude Opus 5.6, a session that did not write it; 1.69 the pass over #1247 with the re-verification against `95b1388d`, by Claude Opus 5.6, a session that did not write it; 1.77 the pass over #1265, #1267 and #1269 with the re-verification against `d2deb0c1`, by Claude Opus 5.6, a session that wrote none of them; 1.79 the pass over #1274 and #1276 with the re-verification against `175bf8cc`, by Claude Opus 5.6, a session that wrote neither) + owner review                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                         |
| **Subsystem**      | Sidecar REST API — Boundary 3 of [SECURITY_THREAT_MODEL.md](../SECURITY_THREAT_MODEL.md)                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                |
| **Verdict**        | **Security: PASS** for the HTTP API. **A11** (Low, found by the 1.48 pass: a rename checks the role of the folder and not of those below it, so a system folder inside goes along) is fixed in 1.49 and **confirmed** by the pass of 1.50, with a Low residual accepted (§6). **A4** (Low, raised by the 1.15 pass: the shell's Save logs ZIP carried the logs without the redaction the diagnostic dump applies) was fixed in 1.16, reopened by the independent pass of 1.17 and fixed again in 1.18; the independent pass of 1.19 **confirmed** that fix for text in the Basic Multilingual Plane, and 1.21 fixed the difference on characters outside it (§6). **A5** (Low, raised by the 1.19 pass: the dump's redactor takes quadratic time on a long run of combining marks) and **A6** (Low, found while fixing A5: a domain of two thousand labels overflows the redactor's stack and fails the dump) are fixed in 1.21. The independent pass of 1.22 confirmed the three fixes of 1.21 and found **A7** (Low: the dump's redactor still takes quadratic time on a long run of JWT prefixes, where 1.21 said every line takes time in proportion to it), recorded and not chased, fixed in 1.23 (#784) and **confirmed** by the independent pass of 1.24. **A1** (unbounded JSON write-body) is fixed, its pre-deserialization residual accepted. **A8** (Low, found by the 1.34 pass: an address of thousands of domain labels overflowed the address rule's stack, and the request it arrived in answered 500) was recorded and accepted by 1.34, fixed in 1.35 (#1033) and **confirmed** by the independent pass over the fix. **A9** (Low, found by that pass: a part path of a few thousand segments overflows its pattern's stack, and the attachment request answers 500) is recorded and accepted, with an upgrade path (§6). **A10** (Low, found by the 1.41 pass: an address or a search in the query of a URL reached `mail.log` through a client error report) is fixed in 1.42 (#1182) and **confirmed** by the independent pass of 1.43. **A2** and **A3** (a user-named folder in the dump) were fixed on 2026-09-27 and are **superseded by the owner's decision of 2026-10-12** that what the user's own log holds may go to the developers the user sends the bundle to (§5, §6). Informational notes recorded. The default-deny of §1 was passed by the session an OAuth sign-in leaves in the browser: **B2-1** (High), fixed 2026-10-05 and confirmed by the independent verification pass, recorded in [OAUTH_AUDIT.md](OAUTH_AUDIT.md).                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                  |

Per-subsystem release audit of the **loopback HTTP API** the Tauri WebView calls:
authentication (`X-API-KEY`), request authorization, input validation on every
controller, error-response hygiene, attachment streaming (path traversal), and
the diagnostic/data-exposure endpoints. Method: static trace of the Spring
Security filter chain, enumeration of all 18 `@RestController`s (13 public +
the 5 `/api/internal` ones) and their request DTOs, and a data-flow check of
the two highest-risk paths (attachment download, diagnostic dump). The audit
relies on these tests as dynamic cover: a request without the key answered
302 (`SecurityDispatcherTypeTest`); a wrong key answered 401 with an audit
record before the rest of the chain, and the right one granted the key's
authority (`ApiKeyFilterTest`, since #583); the session an OAuth sign-in leaves
refused without the key, ended by `/success`, and the key still accepted
(`OAuth2SignInSessionTest`, B2-1); the dump's privacy on real data
(`DiagnosticDumpPrivacyIT`, §5; the `~` in the dump's paths is covered by
`DiagnosticDumpServiceTest`, since the IT's data directory need not sit under
the home directory); what the dump's copy of the logs keeps and what it
replaces (`DiagnosticDumpServiceTest`, `DiagnosticLogRedactorTest`, §5); that
the shell's Save logs ZIP replaces the same, line for line, outside the Basic
Multilingual Plane too (the vectors in
`backend/src/test/resources/diagnostic/redaction-vectors.json`, which
`DiagnosticLogRedactorTest` in Backend quality and the tests of `redact.rs` in
the Tauri (Rust) job both run, A4); that the dump's redactor takes linear time
on a long run of combining marks, of letters outside the Basic Multilingual
Plane or of JWT prefixes and masks an address whose domain has a hundred
thousand labels (`DiagnosticLogRedactorTest`, A5, A6, A7); the
bounds on a client error report (`ClientErrorReportServiceTest`, §5); the
statuses of requests Spring MVC rejects (`FrameworkRequestRejectionTest`, §7)
and of a malformed attachment part path (`MailReadControllerTest`, §4); the
regression tests each finding in §6 names; and the throwaway probes the 1.8 and
1.14 change log entries describe. Other claims rest on a static trace, even
where a unit test also covers them (several §2 bounds have one). Nothing
measures the timing of the constant-time comparison, and no test sends a client
error report through the security chain: that it needs the key rests on the
trace of §1.

**Method (1.14).** Every file under `Code paths` read in full against
`55f4afa` (`git ls-files` on the pathspec lists them), and the whole delta
since the previous anchor (`git diff 55fdd1b 55f4afa -- <Code paths>`) read as
one change rather than as the eight acknowledgements it had been recorded in;
the four enumeration commands below and the three of §3 re-run. Measured with
throwaway tests that are not in the tree: a `@SpringBootTest` driving a real
sign-in (provider faked by WireMock, as `OAuth2SignInSessionTest` does) through
MockMvc and over HTTP on the sidecar's own port, then calling the API with the
session it left, with and without the key (§1); and a `@WebMvcTest` of the
attachment download's 404 through the async dispatch the streamed response
takes (§4).

**Method (1.15).** Every file under `Code paths` read in full against
`5def679`, and the whole delta since the previous anchor
(`git diff 55f4afa 5def679 -- <Code paths>`) read as one change rather than as
the eight acknowledgements it had been recorded in: the attachment lookup of
B1-12 (#630, #634), a `SecurityConfig` javadoc (#636), the draft save keeping
its typed recipients before the 202 (#641), two keys added to
`application.properties` (#650, #695), the PBKDF2 iteration count made a
constant (#698), and #700, which turned the diagnostic dump into a support
bundle carrying the logs and added `POST /api/internal/client-errors`. #700
is most of that delta, and its acknowledgement said itself that the audit's
text no longer described it; §1, §2, §5, §6 and §7 are rewritten against it. The Save logs path #701 added to the shell was read
too, because it is the dump's stand-in when the backend does not start (A4).
The four enumeration commands below and the three of §3 were re-run. Static
only: this pass built nothing and ran no test or probe. Where it cites a test,
that test passed in the CI run of `main` at `5def679`, `DiagnosticDumpPrivacyIT`
among them.

**Method (1.17).** The independent pass over A4's fix (#704), by a session
that wrote neither #701 nor #704. The delta under `Code paths` since `5def679`
is #704 alone (`git diff 5def679 66a0377 -- <Code paths>`: `logs.rs`,
`redact.rs` and a javadoc of `DiagnosticLogRedactor`), read in full, and the
anchor moved to `66a0377` on it. That `session.json` sits in the folder above
`logs/` was traced through the three places that name the data root
(`lib.rs`, `data-dir.ts`, `app.data-dir`). Measured, with throwaway probes that
are not in the tree: `redact.rs` and `DiagnosticLogRedactor` run over one file
of lines, 54 written by hand and 50,000 random ones from a fixed seed built of
the characters the two could disagree on, and the outputs diffed, then judged
with the address and token patterns of `log-scan.mjs`; and thirteen
neutralizations of the fix, each a one-line change to `logs.rs` or `redact.rs`,
run against `logs::tests` and `redact::tests`. The tests cited passed locally.
What it found is under A4 (§6), and the fix that followed is 1.18.

**Method (1.19).** The independent pass over 1.18 (#705), by an agent separate
from the session that wrote #705, which records it. The delta under
`Code paths` since `66a0377` is `redact.rs` alone, read in full, and the anchor
moved to `2d07187` on it. Measured with the agent's own throwaway probes, not
in the tree and not shared with the author's: the real `redact.rs` and
`DiagnosticLogRedactor` over seeded corpora (six seeds of 250,000 lines with no
character outside the Basic Multilingual Plane, two seeds with such
characters, and 141 lines by hand) compared byte for byte and count for count;
the Unicode tables of both over every scalar value; 51 neutralizations of
`redact.rs` and four of `DiagnosticLogRedactor`, each run against the tests
and measured against the corpora; and the time and memory of both on single
lines of up to 64 MB in thirteen adversarial shapes. What it found is under A4
and A5 (§6).

**Method (1.20).** Every file under `Code paths` read in full against
`8e00d4e`, and the whole delta since the previous anchor
(`git diff 2d07187 8e00d4e -- <Code paths>`) read as one change rather than as
the eight acknowledgements it had been recorded in: the redactor tests counting
replacements (#708), the test of `logs.rs` on zip 9 (#713), import specifiers
of SvelteKit 3 (#721), `GET /api/v1/accounts/providers/{id}` removed (#736),
`MAIL_ACCOUNT_SYNC_PAUSED` (#745), `DELETE
/api/v1/contacts/autocomplete/history/{historyId}` (#747), the cause for SMTP
AUTH turned off and a provider found by its OAuth registration (#763), and
`base64Data` required but allowed empty, with the forward endpoint's
description (#776). The four enumeration commands below and the three of §3
were re-run. What the list below leaves out of `Code paths` was checked for
change since `2d07187`, and what had changed was read: `ContactService`
(#747), `AccountLastErrorCode` (#740), `clientErrors.ts` (#721),
`AttachmentPicker.svelte` (its attachment-count check, #774), the springdoc
exclusion in `backend/pom.xml`, the OpenAPI snapshot, the message bundles, and
`log-scan.mjs` (#738, which left its token shapes as they were). The pass was
held to the rule of [AUDIT_GUIDE.md](AUDIT_GUIDE.md) §5 (#777), stated before
it began: a claim false at the audited commit, or a finding that reaches
confidentiality or integrity, blocks the record; an availability finding
within the boundary, or an observation on code the delta did not touch, is
recorded and not chased. Static only: this pass built nothing and ran no test
or probe. Where it cites a test, that test passed in the CI run of `main` at
`8e00d4e`, where Backend quality runs `mvn verify` with the integration tests
and Tauri (Rust) runs the tests of `redact.rs`.

**Method (1.22).** The independent pass over 1.21 (#780), by a session that
wrote neither. The delta it read is the fix, in full:
`git diff 8e00d4e d43358f -- <Code paths>` is `DiagnosticLogRedactor.java`,
`LogMasker.java` and `redact.rs`, with the vectors and tests beside them; the
`application.properties` key of #781 stays acknowledged in the ledger and was
not part of it. The pass was held to the rule of
[AUDIT_GUIDE.md](AUDIT_GUIDE.md) §5, stated before it began: a claim of 1.21
false at the code, or a confidentiality finding (an address or token one
redactor keeps and the other replaces, or that both keep against what §5
says), blocks the record; a slow but linear shape, or one of the misses §5
already lists, is recorded and not chased. Measured with the session's own
throwaway probes, not in the tree and not shared with the author's: the
redactor and `LogMasker` of `d43358f` compiled beside those of `8e00d4e`, and
`redact.rs` of both commits built against the `regex` versions of `Cargo.lock`,
run over four seeds of 250,000 random lines (boundary characters, fifteen
characters outside the Basic Multilingual Plane among letters, digits, marks, a
spacing mark, an emoji and a tag character, thirteen kinds of whitespace, marks,
fragments of every token shape and the key, address fragments, and runs of
token characters of every length up to 46), compared byte for byte and count
for count and then judged with the patterns of `log-scan.mjs`; the shared
vectors through all four; 34 hostile shapes of about a million characters in
the dump's redactor and 23 in `redact.rs`; A7's shape at growing lengths on
both commits, and the lines of A5's and A6's tests on both; A6's threshold in a
fresh JVM. Locally, on `main` at `f2780de`, whose redactors are those of
`d43358f`, `mvn clean verify` and `cargo test --lib -- redact::` passed. What
it found is under A4, A5, A6 and A7 (§6).

**Method (1.24).** The independent pass over 1.23 (#784), by a session that
wrote neither. The delta it read is the fix, in full:
`git diff d43358f f8d07ff -- <Code paths>` is `DiagnosticLogRedactor.java` and
`application.properties` (the IMAP key of #781, which no claim here reads), with
the test and the vectors beside them. With #780 confirmed by 1.22, that is the
whole delta since `8e00d4e`, so the anchor moved to `f8d07ff` and the ledger's
three acknowledgements went with it. The pass was held to the rule of
[AUDIT_GUIDE.md](AUDIT_GUIDE.md) §5, stated before it began: a claim of 1.23
false at the code, or a confidentiality finding (a token or address the dump
keeps that `redact.rs` replaces, or the reverse), blocks the record; a slow but
linear shape, or one of the misses §5 already lists, is recorded and not
chased. Measured with the session's own throwaway probes, not in the tree and
not shared with the author's: the redactor of `f8d07ff` compiled beside that of
`d43358f` (with the `LogMasker` both share), and `redact.rs` of `f8d07ff` built
against the `regex` versions of `Cargo.lock`. They ran over three exhaustive
enumerations of short pieces and seven seeds of 500,000 random lines; under
five neutralizations of the new scan; over 43 hostile shapes of about a million
characters, 20 of them grown to eight million; and over the shared vectors. The
dump's redactor of `d43358f` also ran A7's shape at growing lengths.
`DiagnosticLogRedactorTest` was run with `DiagnosticLogRedactor` of `d43358f`
put back, and under seven neutralizations of the new scan, with the vectors of
`f8d07ff` and with the four this pass adds. What it found is under A7 (§6).

**Method (1.26).** A re-verification by delta, in the pass over IMAP/SMTP 1.84
and 1.85. `git diff 2338c31 22132a8 -- <Code paths>` is seven files, read in
full: a nullable `parentRef` on `FolderResponse` (#815), an
`arrivedMessagesCount` on `SyncNotification` (#886), a
`remoteImageTrustOffered` on `MailContentResponse` (#889), the springdoc key in
`application.properties` (#810), and comments in `SecurityConfig`,
`SecretStore` and `NotificationController` (#882, #906). Every code change is a
field added to a response the caller already receives; none adds an endpoint,
a request field, a validation rule, an authentication rule or an error path.
The session wrote none of the four code changes; it did write the comment
edits of #906, which the freshness check does not count as drift. Static only:
nothing was run for this pass beyond the build's own tests. The rule was the
guide's default (§5).

`Code paths` covers the chokepoints the sections trace. What else they cite is
knowingly left out, because it changes often for reasons that rarely touch this
boundary and would run the acknowledgement cap down:

- §1: `backend/pom.xml` (the springdoc exclusion), the committed OpenAPI
  snapshot, and `FileSystemService` (the private permissions on
  `session.json`).
- §2: the service and types behind the named bounds (`ContactService`,
  `EmailLabel`, `SyncProperties`, `ClientConfigProperties`).
- §3: the services that write exception text (the mail and auth services, the
  sync, SMTP send and draft save), `ContactBulkService`, `AccountLastErrorCode`,
  `SyncHealthIndicator`, the message bundles, and the rest of
  `backend/src/main/resources`.
- §4: the error mapping in `ImapFolderExecutor`.
- §5: `StartupTimingService`, `ImapConnectionManager`'s pool statistics,
  `AccountLastErrorCode` (the arguments the dump keeps of a last error),
  `backend/src/main/resources/logback-spring.xml` (the CR/LF guard a client
  error's log line relies on), and the client that sends those reports
  (`frontend/src/lib/api/clientErrors.ts`), whose every field the backend bounds
  again.
- §6: the client caps behind A1's residual (`AttachmentPicker.svelte` and the
  client-config store), and the client's routes (`frontend/src/routes`), which
  A2's residual rests on.

A literal pathspec also sees only the files it names: 1.7's paths named no
resource at all, which is how #574's deletion of one went unseen. Where a claim
rests on a list of such files, §3 gives the command that regenerates the list;
the rest are re-read by each re-verification.

Regenerate the enumeration every count below rests on (the `\b` matters —
without it `@RestControllerAdvice` on `GlobalExceptionHandler` inflates the
total by one; `OAuth2CallbackController` is a plain `@Controller` serving the
redirect pages and is deliberately outside the count):

```sh
C=$(grep -rlE '@RestController\b' backend/src/main/java)
echo "$C" | wc -l                              # 18 controllers
echo "$C" | xargs grep -l '/api/internal' | wc -l   # 5 internal (13 public)
echo "$C" | xargs grep -l '@Validated' | wc -l      # 12 @Validated
echo "$C" | xargs grep -l '@Hidden' | wc -l         # 4 hidden from OpenAPI
```

Scope is Boundary 3 (sidecar ↔ WebView, loopback + `X-API-KEY`). The
WebView↔SPA / mail-content boundary is Boundary 4, covered separately by
[CONTENT_RENDERING_AUDIT.md](CONTENT_RENDERING_AUDIT.md), and the updater
(Boundary 6) by [UPDATER_AUDIT.md](UPDATER_AUDIT.md). OAuth (Boundary 2) and
crypto/filesystem (Boundary 5) have focused verification audits —
[OAUTH_AUDIT.md](OAUTH_AUDIT.md) / [CRYPTO_STORAGE_AUDIT.md](CRYPTO_STORAGE_AUDIT.md);
Boundary 1 by the full audit [IMAP_SMTP_AUDIT.md](IMAP_SMTP_AUDIT.md) (see the
audit map in [AUDIT_GUIDE.md](AUDIT_GUIDE.md)).

## 1. Authentication & authorization (confirmed)

- **Chokepoint.** [ApiKeyFilter](../backend/src/main/java/org/voxrox/mailbackend/core/security/ApiKeyFilter.java)
  runs before `UsernamePasswordAuthenticationFilter`. A present-but-wrong
  `X-API-KEY` on a request that reaches it is rejected **fail-fast** with 401
  and an `AuditLog.failure` entry (logout and CORS preflights are answered by
  filters ahead of it, so a wrong key there changes nothing); a matching key
  populates the `SecurityContext`; a request without the
  header passes through and is left to the default-deny
  below — unauthenticated, unless it carries a session an OAuth sign-in
  authenticated (next bullet). The comparison is
  constant-time (`MessageDigest.isEqual` over SHA-256 digests of both sides — no
  length or timing leak). The key is per-JVM random, in-memory only, written to
  `session.json` (user-profile ACLs), never persisted to the DB.
- **Default-deny.** [SecurityConfig](../backend/src/main/java/org/voxrox/mailbackend/core/config/SecurityConfig.java)
  ends the chain with `anyRequest().hasAuthority(API_CLIENT)`, an authority
  only `ApiKeyFilter` grants, and only for the right key (`authenticated()`
  until #623, see below). The `PUBLIC_ENDPOINTS`
  allow-list is minimal and intentional: the OAuth flow (served by the system
  browser without a key, integrity-protected by state + PKCE), the two static
  `auth-*.html` pages, `/error`, and the springdoc paths, which serve nothing
  in the sidecar: `springdoc.api-docs.enabled` and `springdoc.swagger-ui.enabled`
  default to `false` in `application.properties`, and the `repackage` execution
  in `backend/pom.xml` leaves springdoc out of the jar altogether
  (`excludeGroupIds`). The `ASYNC`/`ERROR` dispatcher types
  are permitted — they are server-internal continuations of an
  already-authorized request and cannot be triggered from outside the container.
  **Corrected in 1.12:** `authenticated()` accepts any authenticated token, and
  the OAuth flow's own session holds one — the `OAuth2AuthenticationToken`
  Spring keeps there after a successful sign-in, for the session's lifetime.
  A request carrying that session's cookie therefore passes the default-deny
  without the key. Recorded once, as **B2-1** (High), in
  [OAUTH_AUDIT.md](OAUTH_AUDIT.md) §3. **Fixed at 1.13:** the rule is now
  `anyRequest().hasAuthority(API_CLIENT)`, an authority only `ApiKeyFilter`
  grants, so the session's token authorizes the keyless paths above and
  nothing else (403), and `/success` ends the session when the flow ends.
  "Behind the key" below holds for every request again. **Confirmed at 1.14**
  by the independent pass, measured: after a sign-in, the session without the
  key was answered 403 on every path outside the allow-list that was tried —
  the account, contact, readiness, client-config and SSE endpoints, the
  account `PUT` and `DELETE`, all four `/api/internal` endpoints including
  `health`, and an unmapped path — over HTTP as through MockMvc; with the right
  key 200, with a wrong one 401. The keyless pages below still answered it. Over
  HTTP, the cookie the callback set redirected to `/login` once `/success` had
  run, the session gone. A request without the key to any other path, and with
  no session, is redirected to `/login` (302), not answered 401; one carrying
  only the sign-in's session is answered 403.
- **Keyless pages Spring Security serves itself.** A few paths are answered by
  the framework's own filters before authorization runs, so they are outside
  the allow-list: because `oauth2Login()` is configured without a login page of
  its own, `GET /login` serves the generated page listing the two providers,
  `/logout` redirects to `/login?logout`, and `/default-ui.css` serves that
  page's stylesheet. A CORS preflight (`OPTIONS`) on any path is answered by
  the CORS filter the same way: 200 with an empty body, or 403 on `/api/**` for
  an origin that is not on the list. They show nothing beyond the provider names the
  OAuth flow exposes anyway, and change no stored data.
- **Internal endpoints are behind the key.** `/api/internal/**`
  (diagnostic-dump, threading recompute, correspondent rebuild, client-boot,
  client-errors, actuator `health`) is not in the allow-list, so it inherits
  the key's authority rule. None of them is in the OpenAPI document:
  `springdoc.paths-to-exclude=/api/internal/**` leaves the whole prefix out,
  as the committed snapshot
  (`backend/src/test/resources/openapi/api-docs.json`) shows. The four
  support/QA hooks — client-boot, client-errors, threading recompute and
  correspondent rebuild — also carry `@Hidden`, which is what the fourth
  enumeration command counts; the diagnostic dump does not, and is left out
  all the same. That client-errors (`POST /api/internal/client-errors`, since
  #700) needs the key rests on this trace alone: its controller test runs
  without the security filters, and the 1.14 probes predate it.
- **IDOR — accepted by design.** A single API key models a single-user desktop
  app; endpoints do not enforce per-account ownership (documented inline in
  `SecurityConfig.PUBLIC_ENDPOINTS`). Bare-`stableId` endpoints (detail,
  content, attachment download, flags, move, delete, reply, forward) are
  reachable without an `accountId`,
  but every account belongs to the same OS user, so there is no cross-tenant
  boundary to cross. The address book is app-wide rather than per-account since
  #265, so the contact endpoints sit at `/api/v1/contacts` and
  `/api/v1/contact-labels` and address a contact by a bare `contactId`, exactly
  as the mail endpoints do with `stableId`; e-mail uniqueness is enforced across
  the whole book. A harvested address is named the same way, by a bare
  `historyId` (`DELETE /api/v1/contacts/autocomplete/history/{historyId}`,
  since #747), which forgets one typeahead suggestion and answers 204 whether
  or not the id names a row. Only `GET /api/v1/contacts/autocomplete` still takes an
  `accountId`, as a `@RequestParam @Positive`, because it suggests
  correspondents seen on one account. That leaves no foreign id to probe for, so
  the 404-rather-than-403 reasoning earlier versions of this section relied on no
  longer applies — and does not need to: authorization here is path-independent
  (`PUBLIC_ENDPOINTS` plus `anyRequest().hasAuthority(API_CLIENT)` behind the key), so
  moving a path changes no posture.

## 2. Input validation (confirmed)

Twelve of the 18 controllers are `@Validated` — every one that declares
constrained parameters. The six without it give bean validation nothing to
enforce: four expose parameterless endpoints (system readiness, client-config,
diagnostic-dump, the SSE notification stream) and the other two take a DTO
without constraints and bound it field by field in the service instead:
client-boot and client-errors (§5, §7). Path/query params
carry `@Positive`, `@NotBlank`, `@Size`, `@Min`, and request bodies are
`@Valid @RequestBody` with per-field constraints on the DTOs. Pagination is capped server-side
(`apiMaxPageSize`), search queries are length-bounded (`searchQueryMaxLength`),
enum params (`EmailLabel`, `MessageFlag`) reject unknown values with 400. Bulk
contact operations are capped at 100 items; contact merge at 9 sources / 10
emails, and its merged note at the 1000 characters create and update allow
(since #977); contact-label assignment at 100 contacts and 50 labels per
direction, label names at 60 chars; compose autocomplete bounds its query
(`contactQueryMaxLength`) and clamps `limit` to
`contactAutocompleteMaxLimit`. The `HandlerMethodValidationException` /
`MethodArgumentNotValidException` / `ConstraintViolationException` handlers all
produce a clean RFC 9457 `ProblemDetail`.

An address is judged by one rule, `EmailAddresses` (since #988), which the
compose form shares through the vectors in
`backend/src/test/resources/text/email-address-vectors.json`: `@EmailAddress`
on the `email` of the account requests and of a contact's addresses, and on the
provider lookup's `email` parameter, in place of Hibernate's `@Email`; and
`@EmailAddressList` on a send's `to`, `cc` and `bcc`, so a recipient that is
not an address is a 400 before the send starts. The remote-image allowlist
keeps `@Email` on its `senderEmail`, a received message's sender. The rule
refuses an address longer than 254 characters before it matches, since one of
a few thousand domain labels overflowed its stack (A8, fixed in 1.35). The nested
lists — a
contact's `emails`, a bulk create's `contacts`, a message's `attachments` —
validate each element through `List<@Valid …>` (the element-type form since
#1012; no `@Valid List<` is left), and a bulk create with one item that fails
bean validation is refused whole with 400 before anything is written. Since
#985 the request records strip the single-line text the user types
(`StoredText`, the set JavaScript's `trim()` removes) before bean validation
runs: account name, display name, address, username and server host; a
contact's names and addresses; a label's name; a send's and a draft's subject;
the contact note and the signature as blocks. Passwords, bodies, recipient
fields, threading headers and attachment data are left as sent. `@NotBlank`
therefore refuses a value of no-break spaces alone, and `@Size` measures the
value as stored: one over its bound by surrounding whitespace alone is accepted
and stored within it (measured by the 1.34 pass: a 60-character label name
with a space and a no-break space around it is accepted and stored as 60
characters, one of 61 inside refused).

The folder controller empties the trash or the junk folder (#1078, 1.36), in
two requests. `GET …/folders/empty-preview` takes the `folderRef` as a
parameter, `@NotBlank` and `@Size(max = 255)` as every other required
folder parameter (the thread view's optional `folderRef` is `@Size` alone;
1.36 said every other; corrected at 1.37), and answers with the server's
count and the folder's UIDVALIDITY and UIDNEXT. `POST …/folders/empty`
answers with the number removed, the unread messages left and, since 1.44, the
messages left because the server had refused to move them, three required integers,
and takes `@Valid @RequestBody EmptyFolderRequest`: the same `folderRef`
bounds and the two numbers `@Positive`: zero or below is a 400
(`VALIDATION_ERROR`), and a body without either, or with a `null`, is an
unreadable body, a 400 too (`BAD_REQUEST`: the request mapper fails on a
missing or null value for a primitive; the missing one is a case of
`MailFolderControllerTest`, the null was seen by the 1.37 pass). Which folder may be
emptied is not a bean constraint: `MailFacade` refuses any folder the sync
has not recorded with the TRASH or JUNK role, with `ValidationException`
and the fixed key `validation.folder.notEmptiable`, before anything reaches
the mail server, and an unknown account is the 404 every account route gives.

The same controller creates, renames and deletes a folder of the user's own
(#973, 1.47), in four requests. `POST …/folders` takes the new folder's name
and, optionally, the `parentRef` it goes under; `POST …/folders/rename` a
`folderRef` and a name; `GET …/folders/delete-preview` a `folderRef`, and
answers with the server's message count, UIDVALIDITY and UIDNEXT;
`POST …/folders/delete` takes the `folderRef` and those three numbers back. A
required name or reference is `@NotBlank` and every one `@Size(max = 255)`,
the count is `@Min(0)` and the other two numbers `@Positive`; what is missing or
out of range is a 400 (`MailFolderControllerTest`). A number written as text or
with a fraction is coerced, and an unknown field ignored (1.48): the numbers are
compared with the server's, so that loosens nothing. What a bean constraint
cannot say is refused by `FolderManagementService` with a fixed key, before a
CREATE, RENAME or DELETE is sent (the listing and the delimiter are asked
first): a name with a control character, with `*` or `%`, with the server's own
hierarchy delimiter, taken whatever its case, or over 255 characters together
with its parents. So a name never moves a folder, and a `folderRef` is accepted
only when the account's own listing holds it. A folder with a role is neither
renamed nor deleted by a request that names it, and neither is one the server
marks `\All`, `\Flagged` or `\Important`, which the listing shows without a role;
a rename of a folder above it is refused as well since 1.49, by a listing up to
30 seconds old (A11). The name reaches the
server as Angus's mailbox argument in modified UTF-7, quoted and escaped wherever
the syntax needs it, never as raw command text. An error does not always mean that nothing
changed: a connection lost before the server's answer to the command leaves the outcome
unknown, and a rename or a delete can fail on the local copy after the server carried it out.
The OpenAPI document does not say so. A listing that fails after a create or a rename is no
longer such an error since 1.55, unless it is the local database that fails under it (1.56;
Boundary 1's, [IMAP_SMTP_AUDIT.md](IMAP_SMTP_AUDIT.md) §5).
What the action does on the server is Boundary 1's, in
[IMAP_SMTP_AUDIT.md](IMAP_SMTP_AUDIT.md) §4m. The controller was already
`@Validated`, so the counts above do not move.

One response field moved with no input (#1098, recorded at 1.39).
`GET /api/v1/messages/{stableId}` answers `MailDetailResponse` with
`protection`, one of six `MessageProtection` constants, which the sync read
from the message's MIME structure and stored in `message_protection`. The
detail is still read from the local database alone, in the read-only
transaction of `MailFacade.getEmailDetailByStableId`. `MailDetailResponse` is
no request body anywhere: its one producer is `MessageMapper.toDto`, its one
endpoint this one. No endpoint, parameter, request field or bound moves. How
the content endpoint answers an encrypted message is Boundary 4's, in
[CONTENT_RENDERING_AUDIT.md](CONTENT_RENDERING_AUDIT.md) §1.

A second one moved the same way (#1225, recorded at 1.61). `MailDetailResponse`
answers `replyTo` too, the addresses a reply goes to when it does not go to the
sender, or null. They come from the `message_reply_to` row of that message,
already reduced to valid bare addresses by the sync, in the same read-only
transaction and from the local database alone. The published description says
that null means a message without a `Reply-To`, or one that names only the
sender; a message without one and with several authors in `From` is not null
(1.62, informational: the answer is right and the description short).

The published description of the emptying's answer says less than the code does
(1.46, informational): `unreadCount` is described as mail that arrived after the
preview, and also counts an unread message the server would not let go (run: 1,
with nothing arrived); `removed` does not name those messages among the reasons to
be below the preview's count; and `refusedLeft` says that the next emptying removes
them, which it does once they are back in the local copy. The app reads none of it
that way. Upgrade path: the three descriptions, with the OpenAPI snapshot and the
client's types.

Another did the same (#1101, recorded at 1.41): `MailContentResponse`, the
answer of `GET /api/v1/messages/{stableId}/content`, gained `bodyWithheld`,
true when `content` is the app's own sentence in place of a body it cannot
show. What the client does with it is Boundary 4's (F6). Since #1258 (recorded at
1.70) it answers `bodyIncomplete` too, true when a part of the message is missing
from `content`; it comes from a table keyed by the message's row and names nothing.
A picture left out as too large, damaged or past what is read for one message is such a
part since #1260 when it is not listed as a file (1.72; until then it was not). One of a
type the app never embeds is not (1.73).

## 3. Error-response hygiene (confirmed, with one informational note)

[GlobalExceptionHandler](../backend/src/main/java/org/voxrox/mailbackend/exception/GlobalExceptionHandler.java)'s
catch-all returns the fixed, localized text of `error.internal` — "The mail
service ran into an unexpected error. Try again." since #1028, "An internal
server error occurred." before it and still the handler's fallback should the
key not resolve — and logs the stack trace server-side only. No handler returns
a stack frame. The text the handlers do return:

- **Validation errors** (the three handlers of §2) carry the constraints'
  messages in `detail` and `messageArgs`, each as a sentence and each once,
  without the field it names (since #1028; until then each was prefixed with
  its Java field name, `imap.host: …`). The field, by its Java path, goes to the
  WARN log line and to the `violations` property, which lists field, message
  and constraint code (since #1269; the message key it also listed repeated the
  problem's own or was null). The messages come from the DTO's annotations
  and the message bundles, not from an exception: no constraint the app
  declares builds one from the value, the two of #988 included. An unreadable
  request body gets a fixed message; the parser's own text goes to the log
  only.
- **Requests Spring MVC rejects before a controller runs** (since #581): a
  parameter of the wrong type is a 400 naming the parameter, not its value; an
  unmapped method, an unsupported body type, an unacceptable `Accept` and any
  other binding failure get 405, 415, 406 or 400 with a fixed bundle text,
  whose only argument is the request's own method on a 405, and with the
  headers the exception carries (`Allow`, `Accept`). The exception's text goes
  to the log, at WARN. A binding failure that is the app's own,
  `MissingPathVariableException`, stays with the catch-all.
- **`AppException`** resolves its message key against the bundles with the
  exception's `messageArgs`, and falls back to the exception's own message when
  there is no key or it does not resolve. Most subclasses put an id, a limit, a
  name or the request's own value (an unknown flag type) into those arguments,
  and the sign-in-again message (`MAIL_ACCOUNT_REQUIRES_REAUTH`) puts the
  account's own address there (since #917), so a user with several accounts
  can tell which one to sign in again; its fallback, which is what the handler
  logs, carries no address. Emptying a folder whose UIDVALIDITY moved since its
  preview is a 409 with the code `FOLDER_CHANGED` and the fixed text of
  `error.folder.changedSinceConfirm`, without arguments; the folder's name
  stays in the fallback the log keeps (#1078). A move of a message out of a
  folder being emptied, by `POST …/messages/{stableId}/move` or a delete that
  moves to the trash, is a 409 with the code `FOLDER_BEING_EMPTIED` and the
  fixed text of `error.folder.beingEmptied`, without arguments, before
  anything is recorded (1.38). A folder that is being synced, or that a waiting
  move would lose its message or its target with, is a 409 `FOLDER_BUSY`; one
  the mail server refuses to create, rename or delete is a 409
  `FOLDER_REFUSED_BY_SERVER`; a folder that changed between the preview and the
  delete is the 409 `FOLDER_CHANGED` above with a text of its own. All three
  texts are fixed; what the server said stays in the fallback the log keeps
  (1.47). A folder with messages the server refused to move out of it is a 409
  `FOLDER_HOLDS_REFUSED_MOVES` until the user has been told of them and they are back
  in the list, whose text has their number as its only argument (1.51, corrected at 1.52). The one other new text with an argument names the character a
  folder name may not hold.
  **The mail layer puts a cause code there** (since 1.9). A
  `MailConnectionException` or `MailOperationException` that wraps a caught
  exception carries a `MailFailureCause` as the `{0}` of
  `error.mail.connectionFailed` / `error.mail.operationFailed` — connection,
  unknown host, timeout, TLS, rejected sign-in, SMTP AUTH turned off by the
  organization (since #763, told apart from a rejected sign-in by a marker in
  the server's reply, which picks the cause and goes no further than the log),
  rejected request, rejected recipients, refused response, local database,
  local file, stored credentials that cannot be read (since 1.74) or unexpected —
  which the message source renders in the request's language and JSON renders
  by name. The caught exception stays the cause, and its text goes to the log
  the handler writes; until 1.9 eight throw sites built the message from it
  instead, so a server's reply, a host name or a TLS error reached `detail`
  and `messageArgs` in English, inside the Czech sentence. An exception thrown
  with no cause carries a message key of its own: in the mail layer since 1.10
  — the OAuth sign-in and token messages, the OAuth-without-TLS guards, a
  missing folder for a role, named as the folder list names it, and since #745
  the refusal to download a body while the account's sync is paused (409) — or, for a
  guard on the app's own state the user cannot act on, the unexpected cause;
  and since 1.11 every `ResourceNotFoundException` and `ValidationException`
  as well. Until then each passed the English sentence the app wrote for its
  log, with ids in it, as the `{0}` of a generic key. The constructors that
  took a message alone are gone, so a throw site that names no key does not
  compile.

One throw site puts the text of a caught exception into its message (corrected at 1.54;
this said none since 1.9): `FolderManagementService.command`, since #973, keeps there what
the server said when it refused to create, rename or delete a folder. It names a message key
that is in all three bundles and passes no argument, so the text stays in the fallback, for
the log, and neither `detail` nor `messageArgs` holds it.

Regenerate the throw sites that build a message from a caught exception (the
`-A2` catches a message built on the line after the constructor call):

```sh
grep -rnE -A2 'new Mail(Connection|Operation)Exception\(' backend/src/main/java \
  | grep 'getMessage()'                        # 1 throw site since 1.47, the one above
```

**An account's last error carries a cause code too.** Every endpoint that
returns an `AccountResponse` carries `lastError` and `lastErrorArgs`. The
sync, SMTP send and draft save store a failure's `MailFailureCause` under
`cause`, never its text, and `AccountMapper` renders it through the
`account.lastError.*` templates in the reader's language; a stored argument
that is not a cause's name renders as the unexpected one. The fallback text
stored beside the code names the cause, and for the sync the exception's class
and a folder as well, never the exception's text (**corrected in 1.20**: it
said the class for all three, which since 1.9 has held for the sync only). The
pause the crash guard records (`MAIL_SYNC_PAUSED_AFTER_CRASHES`, #740) stores
no cause and a sentence of its own. Until 1.9
they stored `getMessage()` as `detail` — for the sync from a
`catch (Exception)`, so Hibernate's text of a failed SQL statement could reach
`GET /api/v1/accounts`. Regenerate the sites that store a cause:

```sh
grep -rn 'AccountLastErrorCode.CAUSE' backend/src/main/java   # 5 sites in 3 services
```

**The health endpoint shows statuses only** (since 1.9).
`GET /api/internal/health` lists its components by name and status
(`management.endpoint.health.show-details=never`,
`show-components=always`). Until 1.9 it showed their details: Spring's
database indicator reports a failure as the exception's class and message, and
the disk-space indicator the absolute working directory, which usually
contains the Windows account name. Nothing read more than the status. The one
mail-layer message that carried a local path of its own, the temp file an
attachment race loses, now reports the local-file cause and keeps the path in
the log.

The bulk contact endpoints also return, per failed item, an `AppException`'s
own message — the English fallback text the app wrote, not a library's.

An error Spring MVC never sees — raised in the filter chain, or sent with
`sendError` — ends at Spring Boot's `/error` instead, and production keeps that
page bare: `spring.web.error.include-message=never` and
`include-stacktrace=never` in `application.properties`. The page's other
switches are not pinned and stay at the framework defaults: `include-exception`
(`false`), `include-binding-errors` (`never`) and `include-path` (`always`,
which returns only the request's own path). `application.properties` is
the only `application*` file among the jar's resources, so no profile can
loosen these settings from inside the jar:

```sh
git ls-files backend/src/main/resources | grep -E '/application[^/]*\.(properties|ya?ml)$'   # 1 file
```

Configuration outside the jar still can — the environment the sidecar
inherits, or a `config/` directory or `application.properties` in its working
directory — and whoever can write those is a same-user actor, whom the threat
model already puts out of scope. Until #574 the jar also carried
`application-dev.properties`, which did loosen them once the `dev` profile was
switched on (change log, 1.7). The published `v0.1.0` (`0d84ec6`) was cut
after #574 (`77abf9b`), so this paragraph holds for it.

## 4. Attachment streaming — no path traversal (confirmed)

[MailReadController.downloadAttachment](../backend/src/main/java/org/voxrox/mailbackend/feature/mail/controller/MailReadController.java)
→ [AttachmentService](../backend/src/main/java/org/voxrox/mailbackend/feature/mail/service/AttachmentService.java):

- `partPath` is a **MIME structure index** (e.g. `"2.1"`), not a filesystem
  path. It must match `AttachmentService.PART_PATH_PATTERN`, positive part
  numbers joined by dots, twice: by `@Pattern` on the endpoint, a 400 before
  the facade is called, and again in the service before the folder executor
  (since #582). `findPartByPath` then `Integer.parseInt`s each segment (one too
  large for an `int` finds no part) and only ever indexes into the children of
  a `jakarta.mail` `Multipart` or descends into an encapsulated message, and a
  message whose body is not multipart has that body as its part 1, and so has
  one whose whole body is another message (since 1.59) — it never touches the
  filesystem. A path that leads nowhere is a
  `ResourceNotFoundException` naming the attachment
  (`error.attachment.partNotFound`), answered 404 through the async dispatch the
  streamed response takes (measured, 1.14). Until #582 a non-numeric segment
  ended in a 500 `MAIL_CONNECTION_ERROR` and a missing part in a 404 naming the
  folder. A path of a few thousand segments overflows the pattern's stack and
  answers 500 (A9, accepted); nothing about it reaches a path or a part.
- The temp file is `Files.createTempFile(privateTempDir, "attach_" + stableId + "_", ".tmp")`,
  created **after** `messageRepository.findByStableId(stableId)` succeeds, so
  `stableId` is a stored, app-generated value; `Files.createTempFile` also
  rejects any path separator in the prefix. No attacker-controlled value reaches
  a path.
- Response headers are safe: the download filename is sanitized to a strict
  ASCII subset (`sanitizeAsciiFileName` replaces `" \ / ;`, control characters
  and anything outside printable ASCII with `_`) plus an RFC 5987 UTF-8 form —
  no header/`Content-Disposition` injection.
- Resource cleanup is correct: `DeleteOnCloseFileInputStream` unlinks the temp
  file on stream close, and an `@Async` `ApplicationReadyEvent` sweep removes
  `attach_*` temp files older than 1 h left by a crash. **Corrected at 1.67**: a download that ended in an unchecked
  exception left its file until that sweep too, one for each attempt; a damaged file in uuencode did it (Low, functional, run). **Fixed at
  1.68**: the partial file is deleted whatever ends the download (test; confirmed by the pass of 1.69).

## 5. Diagnostic dump — no credential, token, key or content; addresses masked (confirmed; policy changed 2026-10-12)

[DiagnosticDumpService](../backend/src/main/java/org/voxrox/mailbackend/core/diagnostic/DiagnosticDumpService.java)
(`GET /api/internal/diagnostic-dump`, behind the key) builds the ZIP the user
downloads and may send to the developers. Since #700 it is a support bundle
rather than a list of counters, and what it may carry was settled by the
owner on 2026-10-12: **what the user's own log holds may go to the developers
the user sends the bundle to**, folder names, account names and paths
included. What may not go is what no log may hold: a password, an OAuth
token, the session API key, a message's body or subject, an unmasked address.
The pseudonyms that fixed A2 and A3 are withdrawn under that decision, as
policy and not as a regression (§6).

What the bundle carries, entry by entry:

- `summary.json`, `accounts.json`, `folder-sync-states.json` and
  `message-counts.json`, read in one read-only transaction: app, API and
  schema versions, counts, IMAP pool stats and the cached-token **count**; per
  account its id, `LogMasker.maskEmail` of its address, provider name, server
  host/port/SSL, auth-type name, last sync time, the booleans `active`,
  `requiresReauth` and `lastErrorPresent`, and since #700 its last error **by
  code and the arguments that code names** (a `MailFailureCause` name, a
  folder, a provider). An argument the code does not name is left out, and so
  is the stored text, which is an exception's. Folders are listed under their
  own names next to their `role`, UIDs and message counts. A database that
  cannot be read costs these four entries only, and the manifest names the
  failure by its exception class.
- `runtime.json`: Java and OS versions, memory, the database and WAL file
  sizes, free disk space, active profiles, the loopback address and port, and
  the data, database and log directories with the user's home directory
  replaced by `~`.
- `client-boot.json` (below) and `startup-timings.json`.
- `threads.txt`: every thread, virtual ones included (`DiagnosticThreadDump`).
  The JDK writes that dump only to a file, so it goes through a temp directory
  of its own, deleted in a `finally`; a crash in between leaves stack frames in
  the system temp folder, which nothing sweeps.
- `logs/`: the logs folder as it is on disk (`DiagnosticLogExport`) —
  `mail.log`, `audit.log` and `mail-frontend*.log` with their rotated files,
  newest first, within a 24 MB budget of text, a rotated `.gz` decompressed.
  They hold what the logs hold: folder and account names, request paths,
  absolute paths with the Windows account name, and the text a server or a
  library wrote into an exception.
- `manifest.json`: whether the database could be read, for each log file its
  size, what was written and whether it was cut or left out, and how many
  replacements of each kind the redactor made.

**The redactor is a safety net, not the control.** The control is log hygiene:
the app's own log sites mask an address and log no token or key (the
log-hygiene records in
[backend/SECURITY_RELEASE_CHECK.md](../backend/SECURITY_RELEASE_CHECK.md)).
`DiagnosticLogRedactor` catches what those sites do not control, chiefly an
address a server or a library wrote into an exception's text — its own
documentation names `550 <someone@example.org> unknown` from an SMTP server.
Every line of `threads.txt` and `logs/` passes through it on the way in, and
it replaces the session's API key (`[api-key]`), the token shapes
`frontend/scripts/lib/log-scan.mjs` scans for (`[token]`), and an address,
masked as `LogMasker` masks one. The JSON entries do not pass through it; they
are built from fields, and the one address field is masked (§7). It matches
shapes, so what it does not recognize passes: an address URL-encoded in a
logged request path (`%40`), a token of another shape, or the key of an
earlier session, which authorizes nothing. Two more were measured at 1.17: an
address that runs on into a `-`, `_` or digit with no shorter domain to fall
back to (`jan.novak@firma.cz-2025`; with one, as in
`jan.novak@mail.firma.cz-2025`, the local part is masked), and an address
that follows the one before it with only a character an address may hold
between them (the second of `a@b.cz'c@d.cz`), because no match starts right
after such a character. The vectors of A4 pin each of these as it is, so
closing one is a change to both redactors. One more was measured at 1.22: a
bearer credential or an OAuth parameter whose separator is whitespace outside
ASCII, such as `Bearer` and a no-break space. Both redactors read the `\s` of
the token shapes as Java does, ASCII only, where `log-scan.mjs` runs in
JavaScript, whose `\s` takes Unicode whitespace too, so its scan reports a line
the redactors kept; a vector has pinned the bearer case since 1.18, and none
pins the OAuth parameter. Both read a line by character. Both take time in proportion to a line on
every shape tried; the dump's does on a long run of combining marks, a domain
of many labels and a long run of JWT prefixes since A5, A6 and A7 were fixed.

**Tested on real data.** `DiagnosticDumpPrivacyIT` fetches the dump over HTTP
with the key after a real sync of `INBOX` and of a folder the user named, with
a cached OAuth token and a client-boot report sent from a route inside that
folder. It finds none of its canaries — the account's address, login and
password, a sender's address, a subject, a body, the token and the session's
API key — in any entry, `logs/` included, and asserts that the folder's name
and the account's name are there and that the boot route kept only `/mail`.
Whether that run writes a canary into the log on disk is not asserted, so the
IT alone does not show the redactor at work; `DiagnosticDumpServiceTest` (a log
holding a server's address, the key and a token) and
`DiagnosticLogRedactorTest` do. The IT sends no client error report. The
release gate `npm run tauri:smoke:sidecar` scans every entry of a packaged
sidecar's dump for the key, its account's address and password, and the log
scan's shapes.

[ClientBootDiagnosticsService](../backend/src/main/java/org/voxrox/mailbackend/core/diagnostic/ClientBootDiagnosticsService.java)
self-defends against its unauthenticated-shaped input: timing keys are
allow-listed, values range-bounded, text (the client version included, since
#700) capped at 512 chars, the route loses its query and fragment and is cut
at its first segment that is not shaped like a route id's, and only the latest
snapshot is retained (no unbounded growth). Under the owner's decision the
route cut is no longer a privacy control, since the logs carry full request
paths; it stays so that one page reads the same in every report.

**Client error reports** (`POST /api/internal/client-errors`, since #700,
behind the key, §1).
[ClientErrorReportService](../backend/src/main/java/org/voxrox/mailbackend/core/diagnostic/ClientErrorReportService.java)
writes one `[CLIENT]` WARN line into `mail.log`, which is how an error in the
webview reaches the bundle; it writes nothing to `audit.log` and keeps nothing
but its rate window. Every field is cut before it is logged — the message to
1000 characters, the stack to 4000 with its frames joined on one line, the
source to 300, the error's name to 100, at most five context entries of 100
characters under keys of letters and digits — the `kind` is allow-listed, an
event id is kept only in its own shape, and the route and a page source are
cut by the same route sanitizer as client-boot's (a script under `/_app/` keeps
its path and loses its query). At most 20 reports a minute are written, and
the dropped ones are counted in one line, which the first report after that
minute writes; with no report after it the count is not written (**corrected
in 1.20**: it said once the minute ends). That bounds what
reaches the log, not what is accepted: a report past the limit is still read
and answered 202. Like every JSON body here, the request is deserialized whole
before anything is cut — a `context` map of any size and strings up to the
limit A1's residual names — which is that residual (§6). The CR/LF guard of
`logback-spring.xml` keeps a field from forging a log line. Since 1.40 the
error's name, message and stack, the source and the context values pass the
redactor before they are cut, so an address in an error's text is masked in
`mail.log` itself and not only on its way into the bundle: the text of an
`ApiError` is the detail the user reads, and four of those name an address. The
route, the event id and the context keys do not pass it (**corrected in 1.41**:
1.40 said each field); each is kept only in a shape no address has. Since 1.42
the same fields first lose the query and fragment of every URL or path in them,
up to the next whitespace, with `?[query]` in their place: a request that fails
on the connection is reported with its whole URL, whose query holds what the
user searched for or an address with its `@` as `%40` (A10). The path stays.
A query is found by the slash before it, so one with none in front stays, as in
`mailto:…?subject=…` or `search?q=…` (**corrected in 1.43**: 1.42 said every
URL); no error the app reports holds such a one (A10).
**One miss is accepted** (1.41, Low): the client cuts the message and the stack
to 4000 characters before it sends them (`clientErrors.ts`), so an address on
that cut arrives without the end the redactor tells it by, and the last
characters of a logged stack can be `jan.novak@ex` (measured). So can those of a
message, which its own cut at 1000 otherwise drops, when what came before them
was a query of some three thousand characters that is now left out (**added in
1.43**, measured). It takes an error whose text or stack puts an address right
there; the four details that name one are a sentence long. Upgrade path: have
the client drop the last, unfinished word of a text it cuts.

## 6. Findings

### A1 (Low) — unbounded JSON write-body — FIXED 2026-07-09

**What.** The send and draft-save endpoints consume
`application/json` (`@RequestBody MailRequest` / `DraftRequest`), **not**
multipart, so `spring.servlet.multipart.max-file-size/​max-request-size=50MB`
does **not** apply to them. Before the fix, `body` had no length cap, the
`attachments` list had no count cap, and the only bound — per-attachment
`@Size(max = 70 MiB)` on `base64Data` — is evaluated by bean-validation **after**
Jackson has already deserialized the whole payload into memory. A caller in
possession of the API key could therefore submit an arbitrarily large JSON body
(large `body`, or many large attachments) and exhaust the sidecar heap.

**Severity: Low.** Boundary 3 rates local DoS `D` as Low: the endpoint is
loopback-only and requires the `X-API-KEY` from `session.json`, so the actor is
a same-user process — already out of scope (§1 of the threat model; such an
actor can read the plaintext DB and crash the JVM by other means). The
legitimate client enforces a 10 MB/attachment and 25 MB/total cap, and since
#774 one on their number, in
[AttachmentPicker.svelte](../frontend/src/lib/components/compose/AttachmentPicker.svelte).
This is a defense-in-depth hardening gap, not an exploitable vulnerability.

**Fix.** Added per-field bounds consistent with the codebase's existing caps
(page size, search query, base64 data): `@Size(max = 10 MiB)` on `body` and
`@Size(max = 50)` on the `attachments` list (500 since #1276), on both
[MailRequest](../backend/src/main/java/org/voxrox/mailbackend/feature/mail/dto/MailRequest.java)
and [DraftRequest](../backend/src/main/java/org/voxrox/mailbackend/feature/mail/dto/DraftRequest.java);
corrected the misleading "aligned with multipart 50 MB" comment. Regression
tests: `MailWriteControllerTest.sendBodyTooLong` and `sendTooManyAttachments`
(both assert 400 + no service call); since #583 also
`DraftControllerTest.saveDraftBodyTooLong` and `saveDraftTooManyAttachments`.
Since #776 `base64Data` is `@NotNull` where it was `@NotBlank`: a zero-length
part is valid MIME and arrives with a forward or a draft written elsewhere, and
an empty string adds nothing to the payload. The 70 MiB cap and both counts
are unchanged.

**Residual (accepted).** The per-field `@Size` caps run post-deserialization, so
the true pre-deserialization aggregate bound is not closed in code. It is not
even 500 × 70 MiB: the address fields (`to`, `cc`, `bcc`) and the threading
headers (`inReplyTo`, `references`) carry no `@Size` on either DTO, and
Jackson's own limits stop only a single string over 100 million characters,
with no limit on the whole document. The two internal diagnostic POSTs have
the same shape (since 1.15): client-boot and client-errors take a DTO without
constraints, which Jackson reads whole before the service cuts each field, and
client-errors' `context` map has no entry limit until that cut (§5). Accepted
for V0.1.0 for the same reason the finding is Low
(loopback + authenticated + same-user out of scope + client-enforced 25 MB
total). **Upgrade path:** a container-level `Content-Length` request-size filter
on the JSON endpoints (rejecting oversize bodies with 413 before Jackson
reads them) if the boundary is ever hardened toward a lower-trust caller.

### A2 (Low) — a user-named folder in the dump's client-boot route — FIXED 2026-09-27, SUPERSEDED 2026-10-12

**What.** The pseudonyms §5 described at the time kept the name of a folder
the user created out of the dump's folder lists, but `client-boot.json`, in
the same dump, carried the route the client reported at its last boot:
`window.location.pathname`, with only the query and fragment cut on the
backend. A boot re-runs from the open page when the user restarts a failed
backend, so a route like
`/mail/<accountId>/<encoded folder>/<stableId>` put the folder name back into
the bundle. Found by the verification pass over 1.8.

**Severity: Low.** No boundary is crossed: the dump is fetched behind the key
and exported by the user, and goes only where the user sends it. The harm is
that it carried a personal value that §5 and the privacy policy say it does
not — the same class of leak #518 closed for the folder lists.

**Fix (#577).** The client reports the SvelteKit route id
(`/mail/[accountId]/[folderName]/[stableId]`) instead of the path, and
[ClientBootDiagnosticsService](../backend/src/main/java/org/voxrox/mailbackend/core/diagnostic/ClientBootDiagnosticsService.java)
keeps a route only up to its first segment that is neither a lowercase static
word nor a `[param]` placeholder, so a path with values keeps its leading
static part (`/mail`). Regression tests: `DiagnosticDumpPrivacyIT` posts a
report from the folder route and finds the folder name, raw or URL-encoded, in
no entry; `ClientBootDiagnosticsServiceTest` and `clientBootDiagnostics.test.ts`
cover each half. The IT fails against the unfixed backend and the frontend test
against the unfixed client.

**Residual (accepted).** The backend guard judges a segment by its shape, so a
lowercase-only value ahead of the first id would pass. No route has one: every
route that carries values starts them with a numeric account or record id.
**Upgrade path:** a server-side list of the static segments, if a route ever
gains a free-text segment before its first id.

**Superseded by the owner's decision of 2026-10-12.** What the user's own log
holds may go to the developers the user sends the bundle to, and since #700 the
bundle carries the logs, which name folders in full, in request paths and sync
lines alike (§5). The value A2 kept out is no longer one the bundle withholds,
so A2 is closed by that decision rather than by its fix: a withdrawal of
policy, not a regression, since nothing the decision forbids leaves this way.
The fix stays in the code for another reason — the client reports the route
id, and the backend cuts a route to route-id shape, a client error's route and
page source as well, so one page reads the same in every report. Its tests
changed with it: `DiagnosticDumpPrivacyIT` still posts a report from the folder
route and asserts the route `/mail`, but asserts that the folder's name **is**
in the dump; `ClientBootDiagnosticsServiceTest` and
`clientBootDiagnostics.test.ts` still cover each half of the cut.

### A3 (Low) — a user-named folder kept by name in the dump's folder lists — FIXED 2026-09-27, WITHDRAWN 2026-10-12

**What.** Since #518 the dump kept the name of a folder with a role, on the
premise that the provider chose it. When a server does not mark a folder with
a special-use attribute, the role comes from the folder's own name instead
(`FolderRole.fromNameFallback`, a substring match until #580 and a whole-name
match since, which a folder the user names exactly as a system folder still
meets): a folder the user called
"Newsletter from Dr Novak" is `NEWSLETTERS` whatever the server says, and one
called "Robinson" is `TRASH` when nothing else claimed Trash. The account pass
syncs such a folder under that role, and it went into
`folder-sync-states.json` and `message-counts.json` under its real name. Found
by the third verification pass over 1.8, shown at runtime.

**Severity: Low**, for the reasons A2 gives: no boundary is crossed, and the
dump carried a personal value that §5 and the privacy policy say it does not.

**Fix (#578).**
[DiagnosticDumpService](../backend/src/main/java/org/voxrox/mailbackend/core/diagnostic/DiagnosticDumpService.java)
keeps only `INBOX`'s name and gives every other folder a pseudonym. The stored
state cannot tell a provider's name from a user's, so this is the rule that
needs no such judgement; the `role` next to each pseudonym still says which
system folder it is. Regression tests: `DiagnosticDumpPrivacyIT` syncs a folder
the user named under the role `ImapFolderService` detects for it and finds the
name in no entry — at #578 a name with a role keyword in it, detected as
`NEWSLETTERS`; since #580, which made such a name a user folder, one named
exactly `Newsletters` (`NEWSLETTERS`, asserted);
`DiagnosticDumpServiceTest` checks the pseudonyms and the roles next to them.
Both fail against the unfixed service.

**Residual.** None in the dump. Support loses the provider's own spelling of a
system folder's name, which the role replaces.

**Withdrawn by the owner's decision of 2026-10-12** (A2, §5). Since #700
`DiagnosticDumpService` writes every folder under its own name in
`folder-sync-states.json` and `message-counts.json`, next to its role, and an
account's last error names its folder in full. A withdrawal of policy, not a
regression of the fix. The tests were turned around with it:
`DiagnosticDumpPrivacyIT` no longer syncs a folder named `Newsletters` and
asserts that the user's folder name is in the dump, and
`DiagnosticDumpServiceTest` checks that folders go in under their own names,
the same in both files, next to their role. The residual above went with the
pseudonyms.

### A4 (Low) — the shell's Save logs ZIP carries the logs without the dump's redaction — FIXED 2026-10-12, REOPENED BY THE 1.17 PASS, FIXED AGAIN IN 1.18, CONFIRMED BY THE 1.19 PASS, FIXED OUTSIDE THE BMP IN 1.21, CONFIRMED BY THE 1.22 PASS

**What.** #701 gave the boot error screen **Save logs** for a backend that does
not start. The Tauri command `export_logs`
([logs.rs](../frontend/src-tauri/src/logs.rs)) copies every regular file of
the logs folder byte for byte, newest first up to 64 MB, into a ZIP in the
user's Downloads folder. It stands in for the dump in the one case the dump
cannot serve and carries the same logs, but none of §5's safety net: no line
passes a redactor. The logs on disk can hold what §5 says no bundle may carry,
chiefly an address a server or a library wrote into an exception's text — the
case `DiagnosticLogRedactor` exists for (a failed send is logged with its
stack, and a server's rejection of a recipient commonly quotes the address).
No test covers the ZIP's content beyond the copy itself. The privacy policy
describes this ZIP accurately ([PRIVACY.en.md](../PRIVACY.en.md): "exactly as
they are on disk", and its Czech twin the same); the owner's rule
of 2026-10-12 that an unmasked address does not leave holds for the bundle and
not for it. Found by the 1.15 pass. The code is the shell's, outside this
audit's subject; it is recorded here because §5 is where the repo states what a
diagnostic artifact may carry, and `logs.rs` joins `Code paths` with it.

**Severity: Low**, for the reasons A2 gives: no boundary is crossed without
the user, who makes the file and decides who gets it, and every value in it is
on the user's own disk already. The harm is that a support artifact can carry
a third party's address unmasked, which the rule for the bundle says it does
not. No token or key is known to reach the logs — the app's own log sites log
none (the log-hygiene records), and the key of an ended session authorizes
nothing — so in practice the missing safety net matters for addresses.

**Fix (1.16, #704).** The owner chose the first of the two ways the 1.15 pass
named. `export_logs` now passes every line through
[redact.rs](../frontend/src-tauri/src/redact.rs), a Rust port of
`DiagnosticLogRedactor` with the same rules: an address not already masked
(the RFC 5322 local part, Unicode-aware, '/' and '*' left out) masked as
`LogMasker` masks one, the token shapes of `log-scan.mjs`, and the current
session's API key read from `session.json` next to the logs folder. Rust's
regex has no lookaround, so the Java pattern's lookbehind and lookahead are
checked on the characters around a match. A rotated `.gz` is unpacked first
(`flate2`) and goes in under its name without `.gz`, as `DiagnosticLogExport`
does; the budget became one of text, and a file over it keeps its newest
lines. `about.txt` says how many replacements of each kind were made. Tests:
`redact::tests` (a line that keeps the rules is unchanged; a server's address,
one with an apostrophe or `=`, and a Gmail Message-ID are masked whole; a
masked address is left; token shapes and the key are replaced) and
`logs::tests` (the ZIP of a folder holding an unmasked address, the key and a
rotated `.gz` with a bearer token carries none of them, folder names kept;
the newest lines survive the budget).

**Independent pass (1.17): reopened.** The mechanism of the fix holds,
measured. Every line of every file reaches the ZIP through `redact.rs`: the
ZIP has two writes, a redacted line and `about.txt`, and making the copy write
the raw line fails `logs::tests`. A rotated `.gz` goes in unpacked under its
name less `.gz`; the key comes from `session.json` in the data root, which
`lib.rs`, `data-dir.ts` and `app.data-dir` agree is the folder above `logs/`;
a file over the budget keeps its newest lines. Eleven of the thirteen
neutralizations failed a test. "The same rules" did not hold. Over the 50,054
lines the two redactors wrote different output for 6,504; judged by the
patterns of `log-scan.mjs`, 4,119 of those kept an address in the ZIP that the
dump masked, 274 the other way round, and 644 a token only the ZIP kept. The
lines were random and built for adjacency, so the counts show the direction,
not a rate. Three causes, each shown on a line of its own:

- **An address whose end runs on** into a `-`, `_` or digit. Java's
  backtracking falls back to the longest shorter domain that does not run on
  and masks the local part; the port dropped the match whole, so
  `jan.novak@mail.firma.cz-2025`, `student@is.cuni.cz2` and a Message-ID
  `<20261012.abc@mail.example.com-1>` stayed whole in the ZIP. Its
  `char::is_alphanumeric` also took a combining mark such as U+0345 for a
  letter, which Java's `[\p{L}\p{N}_-]` does not.
- **Where a match may start.** The port refused a start only right after a
  `*`, where Java's lookbehind refuses one after any character an address may
  hold, and after a refused match it went on from the match's end, where Java
  goes on from after its `@`. Each then masked what the other missed:
  `a@b.cz-c@d.cz`, `a@b.cz'c@d.cz`.
- **Tokens.** Java reads `\w`, `\b` and `\s` as ASCII, Rust as Unicode, so a
  token right after a non-ASCII letter (`éBearer …`) stayed in the ZIP,
  and one holding a non-ASCII letter or after a no-break space went further
  than the dump's.

Two neutralizations went unnoticed: dropping the check after a match, and
dropping four of the seven token shapes (`eyJ`, `Ew`, `dXNlcj`, the OAuth
parameter), which no test exercised. Severity stays Low, for the reasons
above; the finding is reopened because what it is about, the ZIP carrying
what the dump carries, was the fix's claim.

**Fix (1.18, #705).** `redact.rs` writes what `DiagnosticLogRedactor` writes. The
lookbehind, the lookahead and the fallback are done by hand around each match,
in the order Java's backtracking arrives at the same match: an end that runs
on falls back to the top-level domain after an earlier dot, latest first; a
start right after a `*` or a character an address may hold is refused, and so
is an address with no end to fall back to, and the next start tried is the
first after its `@`. The lookahead is the class Java's is,
`[\p{L}\p{N}_-]`. The token patterns spell out Java's ASCII `\w`, `\b` and `\s`,
in one pass and in `log-scan.mjs`'s order; the refresh token's lookbehind is
checked by hand and the search goes on from the next character after it, as
Java's does; and Java's `\b` counts a non-spacing mark on a letter or digit as
part of the word whatever `\w` means, which the port follows too. What keeps the
two in step is
`backend/src/test/resources/diagnostic/redaction-vectors.json`: log lines, each
with what it becomes and why, run by `DiagnosticLogRedactorTest` and by
`redact::tests`, the misses of §5 included, so a rule changed in one
redactor and not the other fails a build. Measured on throwaway probes:
over the 1.17 corpus and two more built the same way from other seeds, 750,162
lines in all, the two write byte-identical output and count the same
replacements; and all thirteen neutralizations of the new code (the two
the 1.17 pass found unnoticed among them) fail a test.

**Independent pass (1.19): confirmed for text in the Basic Multilingual
Plane.** By an agent that wrote neither #704 nor #705, against `2d07187`, with
its own probes. On 1,500,000 lines of six seeds built from boundary characters
(marks, thirteen kinds of whitespace, Unicode 16 letters, numbers of every
category, the key and fragments of it) and with no character outside the Basic
Multilingual Plane, the two redactors wrote byte-identical output and counted
the same replacements line by line. The #704 redactor differed from Java on
52,805 of the first seed's 250,000 lines, so the corpus would have seen a gap.
Over every scalar value, Rust's `\p{L}`, `\p{N}`, `\p{Mn}` and `\p{Nd}` match
Java's `Character.getType`, both on Unicode 16.0. The two misses of §5 are
shared, measured on 25,000 lines of each shape, and the 1.17 mechanism claims
and both ledger notes hold. Three claims of 1.18 did not:

- **A character outside the Basic Multilingual Plane** changes more than the
  mask. Java's lookbehind and its `\b` mark rule read UTF-16 units, so after
  such a character they see a lone low surrogate, which is neither a character
  an address may hold nor a letter; the port reads the whole character. On two
  seeds of 250,000 lines with such characters, about 4% came out differently
  and the counts differed, in both directions: `a\u{1D167}Bearer …` keeps its
  token in the ZIP and loses it in the dump, `a@bb.cz'𝐀c@dd.cz` keeps its
  second address in the ZIP only, and `*𝐀b@cc.dd.ee@ff.gg` leaves each side
  with an address the other masks.
- **"Fails a build"** held for the Java half only. No build ran the Rust
  tests: `cargo test` was in neither CI nor the pre-push hook.
- **"All thirteen neutralizations fail a test"** held for the author's
  thirteen. Of the pass's own 51, eight changes to mechanisms 1.18 added went
  unnoticed: the fallback's check that its own end does not run on, its
  two-letter minimum, `_` and `\p{N}` in the lookahead, and in the mark rule
  the walk through several marks, a digit as a base, decimal digits only and
  non-spacing marks only. The last two kept tokens that Java replaces
  (`²ͅya29…`, `ŽःBearer …`). The same kinds of change to
  `DiagnosticLogRedactor`, and length thresholds and an OAuth name in either
  redactor, passed the vectors too.

**Tests and CI (1.19, #708).** The owner decided on 2026-10-12 to close the last two
and accept the first for 0.1.0. The vectors now pin each mechanism the pass
found unpinned, each token shape at its shortest and one character short of
it, an OAuth name, and the key replaced before the tokens and counted once a
line; and each vector carries the replacements it counts, which both tests
assert. The Tauri (Rust) job of CI runs `cargo test --lib -- redact::`, so a
rule changed in one redactor and not the other fails a build: the Java half in
Backend quality, the Rust half in Tauri (Rust). Measured: each of those
fourteen changes to `redact.rs`, and two of them made to
`DiagnosticLogRedactor` (the lookahead without `\p{N}`, the bearer credential
from 17 characters), fails a test. Neither redactor's code changes.

**Residual.** What §5 says the dump's safety net misses, this one misses too,
on the same lines: an address URL-encoded as `%40`, a token shape outside the
list, a key from an earlier session, and the two shapes 1.17 measured.
Accepted for 0.1.0 (owner, 2026-10-12) and fixed in 1.21: a line holding a
character outside the Basic Multilingual Plane could come out of the two
differently, in the mask (Java's `charAt` split the character), in where an
address may start, and in whether a token right after the character is
replaced, in either direction. Two smaller differences stay, neither a leak:
Java's `readLine` also ends a line at a lone `\r`, which the ZIP does not, so a
token split by one is replaced in the ZIP only; and parity rests on both sides
reading Unicode 16.0, which a JDK or `regex-syntax` bump to another version
would break for newly assigned characters, with no vector to notice.

**Fix (1.21).** Both redactors read a line by character, the reading the
port already had. `DiagnosticLogRedactor` no longer leaves where an address
may start to a lookbehind, which reads one UTF-16 unit back: it scans for an
address by hand, by code point, trying a run of characters an address may hold
only from its first. `LogMasker` keeps the first and last character of a local
part whole. And neither redactor takes a non-spacing mark for part of a word
any more: Java's `\b` in the token pattern became a lookbehind for an ASCII word
character, and `redact.rs` dropped the walk that copied the mark rule. That
changes output on purpose: a token after a mark on a letter or digit is now
replaced by both, as it is after the same letter written as one character,
where before an accent written as a mark kept it whole. The vectors that pinned
the walk were replaced by vectors for the new rule, and the vectors now hold
lines outside the Basic Multilingual Plane (a local part with such a character
at either end, a start refused after one, a mark outside the plane). Seven of
the changed or added vectors failed `DiagnosticLogRedactorTest` on the code of
`8e00d4e`, and `redact::tests` failed on the first changed one (seen; it stops
at the first). Measured on throwaway probes: over 750,000 random lines of three
seeds built from boundary characters, characters outside the plane, marks,
fragments of every token shape and the key among them, the two redactors write
identical output and count the same replacements, and the two of `8e00d4e`
differ on 646 of the same lines. Against the dump's redactor of `8e00d4e` on
those lines, the new one replaces more tokens on 334 (a token after a mark) and
masks fewer addresses on 10. Each of the 10 is a local part that runs on from a
`*` through a character outside the plane, as in `j***k𝐁=x@y.cz`: the old
lookbehind saw half of that character and let a match start after it, which
the port never did. The miss of §5, no match right after a `*` or a character
an address may hold, now holds by character in both.

**Independent pass (1.22): confirmed outside the Basic Multilingual Plane.**
By a session that wrote neither #780 nor 1.21, against `d43358f`, with its own
probes (Method (1.22)). On 1,000,000 random lines of four seeds the two
redactors wrote byte-identical output and counted the same replacements on
every line, and the two of `8e00d4e` differed on 19,411 (this corpus holds more
characters outside the plane than that of 1.21). Against the dump's redactor of
`8e00d4e`, the new one replaced more tokens on 2,199 lines and masked fewer
addresses on 1,188, in three shapes: on 826 a local part running on from a `*`
through a character outside the plane, the shape of 1.21's ten; on 325 an
address after the one before it with only characters an address may hold
between them, one of them outside the plane, which is the second miss of §5
(the vector `a@bb.cz'𝐀c@dd.cz`); and on 37 a token now replaced after a mark,
which takes the local part with it (`id_token :maccess_token@b.cz` becomes
`[token]@b.cz`). Every address the pattern of `log-scan.mjs` still finds in the
new output is one of the misses of §5 or shows nothing the masks do not: its
run of characters an address may hold starts right after a `*`, or it follows
the address before it with only such characters between, or its domain runs on
by the redactor's Unicode classes, which that ASCII pattern does not see; or its
local part is the domain a masked address before it keeps (`b.cz@c.de` in
`a***@b.cz@c.de`), since no match starts inside another. No line kept the key. The only tokens it still finds are a bearer
credential or an OAuth parameter after whitespace outside ASCII, which both
redactors keep and §5 now lists. On the code of `8e00d4e`,
`DiagnosticLogRedactor` fails seven of the eight vectors 1.21 changed or added
and passes the one with a mark outside the plane, and `redact.rs` fails four,
the first of them the first one changed; at `d43358f` both pass every vector.
The old `LogMasker` writes half a character in both cases of `LogMaskerTest`.
The mechanism claims of 1.21 hold at the code: a start tried only from the
first character of a run and the next one after the `@`, the end found by
stepping back over the dots, `LogMasker`'s whole first and last character,
`(?<!\w)` where `\b` was, and the mark walk gone from `redact.rs`.

### A5 (Low) — the dump's redactor takes quadratic time on a long run of combining marks — ACCEPTED FOR 0.1.0, FIXED IN 1.21, CONFIRMED FOR ITS SHAPES BY THE 1.22 PASS

**What.** Found by the 1.19 pass. Java's `\b` decides whether a non-spacing
mark belongs to a word by walking back over the marks before it to their base
(`Pattern`'s `hasBaseCharacter`), and `DiagnosticLogRedactor`'s token pattern
tries `\b` at every position, so on a run of marks each position walks the
whole run before it. Measured on one line of `a` followed by N × U+0345: 1.0 s
for 10,000, 4.1 s for 20,000, 16.6 s for 40,000 and 66.8 s for 80,000 (160 KB);
a run without a base letter costs the same, and pairs of a supplementary letter
and an ASCII letter are quadratic too, through the lookbehind (9.9 s for 40,000
pairs). A line of 8 MB of marks did not finish in two minutes. The dump runs
on the request thread of the user's download, which waits. The shell's Save
logs ZIP is not affected: `redact.rs` took 2.4 ms on the 80,000 marks, and its
worst case on single lines of up to 64 MB was 1.2 s.

**Severity: Low.** The text has to reach a log line as a run of tens of
thousands of marks, which only text a server or a library writes could carry;
the cost is time on a request the user started, behind the key, and nothing
crosses a boundary.

**Decision.** Accepted for 0.1.0 by the owner on 2026-10-12. The upgrade path
named then, a cap on the length of a line or a word-boundary check that does
not walk back from every position, was taken in its second form.

**Fix (1.21).** No `\b` is left in the token pattern (A4's fix of 1.21), and an
address is tried only from the first character of a run, so no position walks
back and no run is scanned once for each of its characters. Measured on lines
of a million characters (throwaway probe, the dump's redactor): a letter and a
million marks 0.2 s, a million marks alone 0.2 s, 500,000 pairs of a
supplementary and an ASCII letter 0.3 s, and fourteen shapes built against the
new scanner (a run with and without an `@` after it, `a@` and `a.@` repeated,
domains of many labels with and without a top-level domain to fall back to, a
long label, repeated token prefixes) under 0.3 s each. The probe caught one
quadratic shape in the first draft of the scanner, a search for the domain's
dots that ran on past the `@` to the start of the line (`a@` repeated, 42 s);
it is fixed here and the shape is in the list above.
`DiagnosticLogRedactorTest` redacts 200,000 marks and 200,000 such pairs under
a five-second limit, which the code of `8e00d4e` ran past (seen).

**Independent pass (1.22): confirmed for A5's shapes, not for every line.**
Measured on the code of `d43358f`, one run each in a fresh JVM: a letter and a
million marks 0.2 s, a million marks 0.06 s, 333,333 pairs of a supplementary
and an ASCII letter (a million UTF-16 units) 0.3 s, and 29 more shapes of about a million characters
against the hand scan and the token pattern, under 0.4 s each: a run with and
without an `@` after it, `a@`, `a.@`, `*a` and `@a` repeated, domains of many
labels with and without a top-level domain to fall back to and with every label
running on, addresses masked one after another and the known miss repeated,
letters and marks outside the plane in a domain, long runs of whitespace after
`Bearer` and after an OAuth name, one `eyJ` before a run with no `.`, and
`ya29.`, `Bearer`, `1//` and the key repeated. `redact.rs` took under 40 ms on
each of the 23 shapes tried on it, A7's among them. `DiagnosticLogRedactorTest`'s
two lines took 77 ms and 167 ms, and the code of `8e00d4e` was still running
on each after five seconds. The claim around the fix does not hold: a long run
of JWT prefixes still costs the dump's redactor time in the square of its
length, so a run is still scanned once for each start in it (A7).

### A6 (Low) — a domain of two thousand labels overflows the dump redactor's stack — FIXED IN 1.21, CONFIRMED BY THE 1.22 PASS

**What.** Found while fixing A5. `DiagnosticLogRedactor`'s address pattern
repeated a group over the domain's labels, `(?:\.[\p{L}\p{N}-]+)*`, and Java's
regex engine takes a stack frame for each repetition of such a group. Measured
on the pattern of `8e00d4e` (throwaway probe): a line of `a@b` and 1,000 labels
(3 KB) matched, 2,000 labels (6 KB) threw `StackOverflowError`, with the default
stack and with 1 MB. Nothing between the redactor and the dump's request
catches an `Error`, so the dump failed whole, and failed again on every try for
as long as the line stayed in the logs it copies. The shell's Save logs ZIP is
not affected: Rust's regex takes no frame a repetition.

**Severity: Low**, for A5's reasons: the text has to come from a server or a
library, and what it costs is the user's diagnostic dump, not data.

**Fix (1.21).** The address is scanned by hand (A4's fix of 1.21): the labels
are walked in a loop, and the end is found by stepping back over the dots that
join them, latest first, to the first whose top-level domain has two letters or
more and does not run on, which is where the pattern's backtracking ended a
match. `DiagnosticLogRedactorTest` masks an address whose domain has 100,000
labels; on the code of `8e00d4e` it threw `StackOverflowError` (seen).

**Independent pass (1.22): confirmed.** On the pattern of `8e00d4e` in a fresh
JVM, 1,500 labels matched and 2,000 threw `StackOverflowError`, with the
default stack and on a thread of 1 MB, as 1.21 measured. In a JVM that had
already run the pattern on a longer line, 2,000 matched and 100,000 still
overflowed: where the threshold lies depends on the state of the JVM, so in a
sidecar that has run for a while it may lie higher, and the overflow stays. Nothing between the
redactor and the request catches an `Error`: `DiagnosticLogExport` catches
`IOException`, `DiagnosticDumpService` a `RuntimeException`. At `d43358f` the
hand scan masks the 100,000 labels of the test, and a million characters of
labels took 0.15 s with a top-level domain to fall back to and without one;
`redact.rs` took 5 ms.

### A7 (Low) — the dump's redactor takes quadratic time on a long run of JWT prefixes — FOUND BY THE 1.22 PASS, FIXED IN 1.23, CONFIRMED BY THE 1.24 PASS

**What.** Found by the independent pass over 1.21. The JSON web token shape of
`DiagnosticLogRedactor`'s token pattern, `(?<!\w)eyJ[\w-]{8,}\.[\w-]{8,}\.[\w-]{8,}`,
takes the run of `[\w-]` after `eyJ` and, when no `.` follows it, Java's
backtracking gives the run up one character at a time looking for one, which
cannot be inside it. An `eyJ` right after a `-` may start a token, a `-` being
no word character, so on a run of `-eyJ` with no `.` every fourth position
starts an attempt that scans the rest of the run. Measured on the code of
`d43358f` (throwaway probe): 20,000 characters 0.19 s, 40,000 0.60 s, 80,000
2.2 s, 160,000 9.0 s. With other work on the machine, 160,000 took 36.5 s and
320,000 152 s, four times as long for twice the length, and a million had not
finished after 28 minutes. The shape is #700's, so `8e00d4e` and the
published `v0.1.0` take the same time (40,000 0.58 s, 160,000 8.9 s at
`8e00d4e`, where `\b` let the same attempts start). The dump runs on the
request thread of the user's download, which waits; `DiagnosticLogExport`'s
budget of 24 MB bounds the text it reads, not the length of a line. The shell's
Save logs ZIP is not affected: `redact.rs` took 2 ms on the million
characters.

This is what 1.21 said no line does, in §5 ("take time in proportion to it,
whatever it holds"), in A5 ("no run is scanned once for each of its
characters"), in the threat model's row for the hostile log line, in
`CHANGELOG.md` ("any line now takes time in proportion to its length") and in
the intro's list of tests; each now says what it holds for. 1.21's probe tried
repeated token prefixes, but not one that a `-` lets start inside a single run
with no `.`.

**Severity: Low**, for A5's reasons: the text has to reach a log line as a run
of tens of thousands of such prefixes, which only text a server or a library
writes could carry (a real token holds `eyJ` only where a segment starts); the
cost is time on a request the user started, behind the key, and nothing
crosses a boundary.

**Decision.** Recorded and not chased, under the rule of
[AUDIT_GUIDE.md](AUDIT_GUIDE.md) §5 this pass stated before it began: an
availability finding within the boundary does not block the record, and the
pass does not wait on its fix. Whether to fix it or accept it, as A5 was for
0.1.0, is the owner's decision.

**Upgrade path.** What costs is the attempts, not only the backtracking: a
possessive or atomic run stops the giving up but still scans the rest of the
run from every start. Every start in one run of `[\w-]` reaches the same end,
so once one start has failed no later start in the same run can match, and one
scan per run is enough. Checking the shape by hand that way, as 1.21 did the
address, is a change to `DiagnosticLogRedactor` alone, since `redact.rs` already
finds the same tokens in linear time, and the vectors keep the two writing the
same. A cap on the length of a line would bound the time too, but changes what
both redactors write.

**Fix (1.23, #784).** The upgrade path above, taken. The JSON web token shape left
`TOKENS`, and `DiagnosticLogRedactor.webToken` finds it by hand. Every `eyJ` of
one `[\w-]` run shares the run's end as the end of its first part, so what
follows that end (a dot, a second part of eight or more, a dot, a third) is
checked once a run, and the match is the run's first `eyJ` that no ASCII word
character precedes and that leaves the first part eight characters or more; a
run without a token is passed whole. The matches of `TOKENS` and of `webToken`
are merged by where they start, which is what one pattern over all the shapes
finds, since no two shapes start with the same character. `redact.rs` is
unchanged. Measured on throwaway probes: over 1,500,000 random lines (four seeds
dense with JWT fragments, dashes, dots and the other shapes, and two of 1.21's),
the new redactor writes the output of the one of `d43358f` on every line, and
that of `redact.rs`, with tokens replaced on 405,068 of them. 18 shapes of a
million characters took under 0.2 s each in the dump's redactor, `-eyJ`
repeated with and without a token's end or a short second part among them; the
million `-eyJ` took 86 ms. `DiagnosticLogRedactorTest` redacts 250,000 `-eyJ`,
with and without a token's end, under a five-second limit, which the code of
`d43358f` ran past (seen). Four shared vectors pin where a token starts in a run
of several `eyJ` (after a `-`, the first of a run, one after a word character,
one after a token that failed at its second part); they pass on both redactors,
before the fix and after it.

**Independent pass (1.24): confirmed.** By a session that wrote neither #784
nor 1.23 (Method (1.24)). Read against the alternative it replaces, the scan
finds what the regex found. A dot is not in `[\w-]`, so each part of a token
ends where its run ends, and only at a dot for the first two; the regex's
leftmost search lands on the first `eyJ` of the run that no ASCII word
character precedes and that leaves eight characters before that end, and its
greedy third part ends where its run does, which is the span `webToken`
returns. The merge tries each position of a line with `TOKENS` once at most,
since the pattern searches again only from past the start of the match it
lost, so the shapes left in it cost what they cost alone. `webToken` searches
again only after a match of `TOKENS` that covers where its token starts, and
from that match's end. Such a match either takes the whole token (`Bearer`, an
OAuth parameter) or ends inside its first part or at the dot after it
(`ya29.`, `1//`, `Ew`, `dXNlcj`, whose runs hold no dot), so what is read
again is the rest of that one token.

Measured with the pass's throwaway probes. Three exhaustive enumerations: every
line of up to seven pieces from `eyJ`, `-`, `.`, `a`, `abcdefg`, `abcdefgh`,
`/`, `ya29.` and `é`; of up to six from a whole token, `-`, `.`, `Bearer `,
`ya29.`, `Ew`, forty letters, `access_token=`, `1//`, `dXNlcj1`, `/` and `eyJ`;
and of up to six from `eyJ`, `-eyJ`, eight and forty letters, `.`, `_`, `+`,
`Ew`, `@` and `b.cz`. On all 9,749,385 lines the dump's redactors of
`d43358f` and `f8d07ff` write the same. The last enumeration and seven seeds of 500,000 random lines (JWT
fragments dense with dashes, dots, underscores and parts of seven to nine
characters; every other shape, address fragments, whitespace, marks and
characters outside ASCII and the plane, and the key; tokens built around the
length of each part) went through both and through `redact.rs`: 4,611,110
lines, identical byte for byte and count for count, with tokens replaced on
579,326. Five neutralizations of the scan and the merge (a first part of
seven, no lookbehind, only the first `eyJ` of a run, `TOKENS` going on from
its own last match, `webToken` from the end of the token it lost to) each
changed the output of the enumerations or threw.

43 shapes of about a million characters, 33 built against the scan (A7's shape
with each ending; long first parts failing at the second or third; many short
runs; tokens back to back, spaced, dashed and touching; `eyJ` after word
characters; the other shapes interleaved with an `eyJ`, covering one, or taking
a whole token; a character outside the plane, a mark or a no-break space before
one; addresses around them) and 10 against the shapes left in `TOKENS`, took
17 to 206 ms each in a fresh JVM. The slowest is `access_token=abcdefg`
repeated, which #784 does not touch and on which `d43358f` took 170 ms. On
every one the output equals `redact.rs`'s (under 16 ms each). Twenty of them,
grown from one million characters to eight, took 6.2 to 8.4 times as long.
`d43358f` did not finish five of them in 20 s; on A7's shape it took 8.8 s at
160,000 characters, 38.5 s at 320,000 and 425 s at a million on a quiet
machine, where 1.22 had seen a million still running after 28 minutes beside
other work. `DiagnosticLogRedactorTest` passed at `f8d07ff`; with the
redactor of `d43358f` put back only A7's test failed, timed out at five seconds
(seen). `cargo test --lib -- redact::` passed.

What the hand scan added was not held by any test. With the vectors of
`f8d07ff`, `DiagnosticLogRedactorTest` passed on four of seven neutralizations
of the scan and the merge, run and seen: a first part of seven, a second part
of seven, `TOKENS` going on from its own last match, and `webToken` from the
end of the token it lost to (the other three, no lookbehind, only the first
`eyJ` of a run and a third part of seven, failed it). The parity of the vectors
cannot see them, since `redact.rs` still finds the shape by regex. Four vectors
are added: a first part and a second part one character short, a token of
another shape that takes the `eyJ` a token would start at before the next
`eyJ` of the run starts one, and a token that takes the starts of two other
shapes inside it. With them the test fails on all seven neutralizations, one
of them by an exception, and passes at `f8d07ff`; all the vectors pass on both
redactors at both commits.

**Residual.** None of its own. That a line takes linear time is a claim about
the shapes tried, as at 1.21: the shapes left in `TOKENS` either match once
their run is long enough or fail within it, and no two starts read the same
run, which is why they stay a regex. A start of `Ew` or `dXNlcj` fails within
the forty or sixteen characters it needs; `Bearer` or an OAuth name reads the
whitespace after it to the end before it fails, a million spaces in 0.17 s,
and no other start reads that whitespace. (1.23 had "fail within a few
characters", which the whitespace does not; the comment above `TOKENS` says
the same and is left for the next change to the file.)

### A8 (Low) — an address of thousands of domain labels overflows the address rule's stack — FOUND BY THE 1.34 PASS, ACCEPTED, FIXED IN 1.35, CONFIRMED BY ITS PASS

**What.** Found by the independent pass of 1.34.
[EmailAddresses](../backend/src/main/java/org/voxrox/mailbackend/util/EmailAddresses.java)
(#988) matched the domain as `(?:LABEL\.)+LABEL`, a group whose body is not
deterministic, so Java's regex engine recursed once per label and threw
`StackOverflowError` on a long enough run. `@Size(max = 255)` on the same field
did not stop it, since bean validation runs every constraint on a field, and
`to`, `cc` and `bcc` carry no size bound at all (A1's residual). Measured by the
pass on the validator alone: no overflow at 1,500 labels or fewer, an
intermittent one from 2,000 on a cold virtual thread, five of five at 8,000 and
16,000. On the running app, `POST /api/v1/contacts` with an address of 20,006
characters (10,000 labels) and `GET /api/v1/accounts/providers/resolve` with
one of 7,006 (3,500 labels, within the 8 KB header limit) answered 500
`INTERNAL_ERROR`; an ordinary create answered 201 right after, later requests
and syncs ran normally, and nothing was persisted. Traced, not run:
`GET …/reply?all=true` on a received message whose To or Cc holds such an
address reaches the same rule through `MailDraftService` and should answer 500
for that message.

**Severity: Low.** Boundary 3 rates local DoS `D` as Low: the actor holds the
key, the same user as for A1, who is out of scope (§1 of the threat model). One
request fails and the process keeps serving; the catch-all logs the error and
answers with no stack frame (§3).

**Residual (1.34, accepted until the fix of 1.35).** As above. **Outside this boundary**, the same rule
runs on received headers inside the sync's batch transaction (`MessageDownloader`
→ `CorrespondentService.harvestFromMessage` → `HeaderAddresses.parseLabel` →
`EmailAddresses.isValid`), so a received From of a few thousand labels stops a
folder's sync on every pass. Measured by the pass on GreenMail over IMAPS: with
3,000 labels each of three passes threw and stored none of the batch's three
messages, with 2,000 all three were stored. That is Boundary 1's, recorded
here for the next pass of [IMAP_SMTP_AUDIT.md](IMAP_SMTP_AUDIT.md);
`EmailAddresses.java` is in neither audit's `Code paths`. Not checked: whether a
real server carries a single 6 KB address token through ENVELOPE, and the
threshold on a production virtual thread.

**Upgrade path (1.34).** Bound the input before the match — an address of at most 254
characters, the longest RFC 5321's 256-octet path leaves — or check the domain
label by label in a loop, as A6 did for the redactor, with a test of 10,000
labels through the validator. In the pass's copy, `address.length() <= 254 &&`
in `isValid` turned both 500s into 400 and let the sync store all three
messages.

**Fix (1.35, #1033).** The first of the two: `EmailAddresses.isValid` refuses
an address longer than 254 UTF-16 units before the match, and the compose
form's `isValidEmailAddress` counts the same units, so the one rule stays one
(the 2026-11-25 amendment in [DECISIONS.md](DECISIONS.md)). 254 units leave
room for 127 labels at most, far below the 1,500 at which no overflow was seen.
The shared vectors gain an address of exactly 254 characters, accepted and
carried through the send path, and one of 255, refused. Tests:
`EmailAddressesTest` passes 20,000 labels through `isValid`, `parseLabel` and
`parseValidTokens`; `addresses.test.ts` the same address through the form's
rule; `ManyLabelSenderGreenMailIT` syncs three messages over IMAPS, the middle
one from a sender of 10,000 labels, and expects all three stored and no error
on the account. The fix is outside `Code paths` (neither audit lists
`util/EmailAddresses.java`), so the anchor stays at `7446e171`.

**Independent pass (1.35): confirmed.** Held to the rule of
[AUDIT_GUIDE.md](AUDIT_GUIDE.md) §5, stated in its brief before it began: the
fix not closing A8 on a path it claims, a false claim in its text, or a finding
in it that reaches confidentiality or integrity blocks the record; an
availability finding within the boundary, and an observation on code the fix
did not touch, is recorded and not chased. Nothing blocks. `ADDRESS` is the
only compiled copy of the domain regex in backend main code, and every caller
reaches it through `isValid`: `EmailAddressValidator`, and
`HeaderAddresses.parseLabel`, `parseValidTokens` and `parseAllValid`, which
serve the harvest, reply-all, the draft and strict send policies of
`MimeMessageBuilder`, `EmailAddressListValidator` and the B1-5 comparison; the
frontend holds the one other copy, `src-tauri/src` none. Measured through
MockMvc in the pass's copy: the provider lookup with 3,500 and 20,000 labels
and a contact create with 10,000 answer 400 `VALIDATION_ERROR`, where the
neutralized copy answered 500 `INTERNAL_ERROR`; 254 characters are accepted and
255 refused on both. Neutralized, `ManyLabelSenderGreenMailIT` threw
`StackOverflowError` from `MessageDownloader.saveMessagesBatchAtomic` through
`CorrespondentService.harvestFromMessage` and `HeaderAddresses.parseLabel` to
`isValid`, the path 1.34 traced, so GreenMail carries the 20,006-character
From to the harvest. Each new test fails with the bound neutralized (seen):
`EmailAddressesTest`'s overflow and its two 255-character vectors, and two of
the 84 cases of `addresses.test.ts`. With the fix the harvest skips such a
sender and stores the message, `parseValidTokens` drops the token and
`parseAllValid` refuses the send with 400 `validation.mail.recipientInvalid`
(traced), as the rule documents for any token it refuses. Found on the way:
**A9**, below, and two shapes for other records, under Residual.

**Residual (1.35).** None of A8. What the bound changes is limited to addresses
SMTP could not deliver: a contact or account saved with an address of exactly
255 characters fails validation on its next update, and a long address of few
labels in a received header is now dropped rather than kept. The bound counts
UTF-16 units, not octets, so a non-ASCII address of up to 254 units can exceed
RFC 5321's 254 octets and still pass (the pass's probe: 252 units, 500 octets);
it refuses no address that fits, and it is A8's bound, not a check of
deliverability. **For the next pass of [IMAP_SMTP_AUDIT.md](IMAP_SMTP_AUDIT.md)**,
both on Boundary 1's code and neither touched by the fix:
`BoundedImapProtocol.CONTENT_SECTION`, `(\d+(\.\d+)*)?(\.?TEXT)?`, has A8's
shape and overflowed on its own at 4,000 segments (its input is the section the
client asks for, from the part numbering; whether a server's BODYSTRUCTURE can
nest that deep through Angus was not checked); and when the server's copy of a
draft names an address the bound refuses, the B1-5 comparison drops it on the
stored side and keeps it on the server's, so the send is refused as
"recipients changed" — closed, but with a message that names the wrong cause
(traced, not run).

### A9 (Low) — a part path of a few thousand segments overflows its pattern's stack — FOUND BY THE 1.35 PASS, ACCEPTED

**What.** Found by the independent pass over A8's fix, on code the fix did not
touch. `AttachmentService.PART_PATH_PATTERN`, `[1-9][0-9]*(\.[1-9][0-9]*)*`,
the `@Pattern` on `partPath` of
[MailReadController.downloadAttachment](../backend/src/main/java/org/voxrox/mailbackend/feature/mail/controller/MailReadController.java)
(§4), repeats a group with a variable body, A8's shape, so Java's regex engine
recurses once per segment. `@Size(max = 64)` on the same parameter does not
stop it, since bean validation runs every constraint on a field. Measured by
the pass through MockMvc: `GET /api/v1/messages/{stableId}/attachments/` with
2,000 segments (4,001 characters) or 3,500 (7,001) answered 500
`INTERNAL_ERROR` from a `StackOverflowError`. Both releases carry the same
pattern on the endpoint.

**Severity: Low**, for A8's reasons: the actor holds the key, one request
fails, the process keeps serving, and the catch-all answers with no stack
frame (§3). No path, part or message is reached.

**Residual (accepted).** As above.

**Upgrade path.** Make the repetition possessive,
`[1-9][0-9]*+(?:\.[1-9][0-9]*+)*+`, which in the pass's probe matched 10,000
segments without overflow and still refused `1..2` and a segment `0`; or check
the length before the match, as A8 does. Either with a test of thousands of
segments through the endpoint. `BoundedImapProtocol.CONTENT_SECTION`, A8's
Boundary 1 residual, takes the same change.

### A10 (Low) — a client error report logs the query of a URL — FOUND BY THE 1.41 PASS, FIXED IN 1.42, CONFIRMED BY THE 1.43 PASS

**What.** Found by the independent pass over 1.40, against the claim that an
address in an error's text is masked in `mail.log` itself. The shell's HTTP
plugin rejects a request that fails on the connection with the text of
`reqwest`'s error, which ends in the whole URL:
`error sending request for url (http://127.0.0.1:…/accounts/providers/resolve?email=jan.novak%40example.com)`.
`toErrorMessage` (`frontend/src/lib/api/errors.ts`) reports every error that is
not an `ApiError` through `POST /api/internal/client-errors`, and the search
and contacts pages show a failed load through it, with what the user typed in
`q`. The redactor does not take `%40` for an `@`, a miss §5 lists and a vector
pins, so the address went into `mail.log` and from there into the bundle as it
was, and so did the words of a search, which the app's own log sites leave out.
Measured in two halves: the plugin's error text with a connection closed under
the request, on `reqwest` 0.13.5, and `ClientErrorReportService` of
`35c76331` run on that text. (**Corrected in 1.43**: 1.42 called 0.13.5 the
version the lockfile resolves. It resolves two, and the HTTP plugin uses the
other, 0.12.28; measured again on that one, the text is the same.) The whole way
in a running app was read, not run. Possible since #700 for an error nothing caught,
and since #929 for one a page shows.

**Severity: Low.** The value stays on the user's own disk until the user sends
the bundle, and it takes a request that fails while the sidecar answers the
report a moment later: a dropped connection, a restart.

**Fix** (1.42, #1182). `ClientErrorReportService` replaces the query and the
fragment of every URL or path in a field, before the redactor and before the
cut (§5). The whole query goes, not only what looks like an address, since a
search is not one. The redactors are unchanged, so `%40` elsewhere in a log
stays the miss §5 lists. `ClientErrorReportServiceTest.queriesAreLeftOut` holds
it for the message, the stack and the context, a URL in parentheses and in the
middle of a sentence included, and fails without the fix;
`longPathIsReadInLinearTime` holds that two million slashes are read in linear
time, and runs out of its ten seconds with the pattern's second group made
required.

**Residual.** What a query loses is lost to whoever reads the log: which search
or page failed no longer shows. A closing parenthesis right after a query goes
with it, and so does anything else up to the next whitespace (**added in 1.43**,
measured): the line and column of a stack frame whose script URL has a query,
which the dev server's have and the built frontend's have not; the rest of an
error thrown as an object, logged as JSON without spaces; the end of a regular
expression an error quotes. Accepted, since it loses text and leaks none.
Upgrade path: keep a trailing `:line:column`. The other way round, a query with
no slash before it stays (§5), and so does one after a line break. The app
builds neither: `buildUrl` (`client.ts`) makes a whole URL, SvelteKit's
`resolve` begins a path with a slash, a page that is not found is named by its
path, and `reqwest` writes a space in a query as `%20` (measured). Upgrade path
if one appears: take the `?` after any run of characters a URL may hold.

### A11 (Low) — a rename takes a system folder below the folder with it — FOUND BY THE 1.48 PASS, FIXED IN 1.49, CONFIRMED BY THE 1.50 PASS

`POST …/folders/rename` refuses a folder with a role, and one the server marks
`\All`, `\Flagged` or `\Important`. It asks that of the folder in the request
only. RENAME moves every folder below it too, so a user's folder that holds a
system folder takes it along: `Work/Trash`, marked `\Trash` by the server,
becomes `Job/Trash` when `Work` is renamed.

**Run** at `86891a6a` with a mocked store: `rename` of `Work` with
`Work/Trash` listed as TRASH sends RENAME and returns the new folder, where a
`ValidationException` is expected. A delete is not affected, since a folder with
subfolders is refused.

**Severity.** Low, though a check is passed, which by the rule of the pass
blocks. No mail is lost, and only the account's own user can ask for it. It
needs a server with a system folder under an ordinary one: Gmail's stand under
`[Gmail]`, which the listing leaves out and a `folderRef` therefore cannot name,
and folders under the Inbox have a parent with a role of its own. Whether a
server keeps the mark over a RENAME is its own matter; one that does not leaves
the account without that role until the folder is named back.

**Proposed fix**, not made here: refuse the rename when any entry of
`withDescendants` has a role other than USER, and ask the attributes of
`requireNoSpecialUse` of each of them as well, with the text the folder itself
gets.

**Fixed in 1.49** as proposed, but for the text, which says that the system
folder is inside (`validation.folder.holdsSystemFolder`). The attributes are read
from one `LIST` of everything below the folder rather than by a command for each.
`FolderManagementServiceTest.refusesToRenameAroundASystemFolder` covers both, a role
of the listing's and an attribute the server alone gives. With the pass's own test
the rename went through before the fix, run and seen.

**Confirmed by the 1.50 pass.** The rename is refused with a role below in the
listing, and with `\All`, `\Flagged` or `\Important` below on the server; each of
the two checks taken out fails the test. **What remains**, Low: the server's own
`LIST` is asked for those three marks only, and the roles come from a listing up
to 30 seconds old. A folder with `\Trash` that another program made below in that
time is taken along (run with a mocked store). Accepted, because it takes another
program within those seconds and loses no mail. Upgrade path: look for every
SPECIAL-USE mark in that same `LIST`.

## 7. Informational notes (no change required)

- **CORS `file://*` origin.** `corsConfigurationSource` allows five origin
  patterns — `http://localhost:[*]`, `http://127.0.0.1:[*]`,
  `http://tauri.localhost`, `tauri://localhost` and `file://*` — with
  `allowCredentials(true)`. `http://tauri.localhost` is the packaged Windows
  webview's origin and is why the installed app is not answered with 403 before
  the key filter runs; `tauri://localhost` is the same origin on macOS and
  Linux, kept for parity; there is no `https://` pattern. **Corrected in
  1.12:** this note called the list unexploitable because API auth is a custom
  `X-API-KEY` **header**, not a cookie, which a cross-origin page cannot obtain
  (random port + key in `session.json`), and "credentials" in the CORS sense
  only gate the OAuth session. That session is the gap: once a sign-in
  completes, its cookie authenticates the API as well (§1, B2-1 in
  [OAUTH_AUDIT.md](OAUTH_AUDIT.md)), and for that cookie the
  `http://localhost:[*]` pattern with credentials is what lets a page on another
  `localhost` port read the answers. Since B2-1's fix (1.13, confirmed at 1.14)
  the API refuses that cookie, so the list is back to gating the OAuth flow
  only; narrowing it and dropping `file://*` remain tightenings of their own.
  The 403 such a request now gets still carries
  `Access-Control-Allow-Origin` for the `localhost` origin (measured at 1.14),
  which shows the page that its request was refused and nothing else.
- **Runtime paths in the dump — closed by #518, allowed again by the owner's
  decision of 2026-10-12.** `runtime.json` used to carry the absolute data,
  database and log paths, which contain the OS username, and this note accepted
  that as the price of a support artifact the user chooses to share. #518
  wrote them relative to `~`, and `runtime.json` still does (§5). Since #700
  the bundle's `logs/` carries absolute paths regardless — the backend logs
  where it wrote `session.json`, the shell its data root — which that decision
  allows. The note stays so the reasoning that accepted it does not get
  re-applied to something the decision does not cover.
- **`ClientBootDiagnosticsController` and `ClientErrorReportController` have no
  `@Valid`.** Cosmetic — neither DTO carries a bean-validation constraint, and
  each service bounds every field (§5), so nothing is unenforced.
- **The JSON entries of the dump are not redacted** (1.15). The redactor of §5
  runs over `threads.txt` and `logs/` only; the JSON entries are built from
  fields, and their one address field is masked. A folder name is a field the
  user chose and goes in as it is under the owner's decision, so a folder named
  after an address carries that address unmasked in `folder-sync-states.json`,
  `message-counts.json` and a last error's `folder`, while the same name comes
  out masked in a log line that names it plainly. Not a finding: the value is the user's own label, and
  the decision lets folder names go. Passing folder names through the redactor
  would make the two agree.
- **Exception text reached the client (§3), until 1.9.** Through the
  mail-layer errors, an account's last error and the health endpoint's
  details. It had at every anchor until 1.9: the throw sites, and the last
  error a failed send stores, were already there at `d55b753`, the first.
  Not a finding, because of who receives it, and closed at 1.9 for the user's
  sake rather than for security: the text was a library's, in English, inside
  a Czech sentence. The recipient is whoever holds the API key — the app's own
  WebView, which shows the first two to the user whose mail server, provider
  or database produced them and never calls the health endpoint, or a
  same-user process, which the threat model puts out of scope and which can
  read the database and `mail.log`, where the handler and the sync log the same
  text, directly. The same holds for the working directory the health endpoint
  returns and the temp-file path of an attachment race. Versions up to 1.7 said the opposite; see 1.8 in the change log.
- **Framework-level request errors reached the catch-all, until #581.** A
  request Spring MVC rejects before the controller runs — a path variable that
  is not a number, an HTTP method the path does not map — had no handler of its
  own, so the catch-all answered it: 500 with the fixed message, and a
  `CRITICAL` log line with the stack trace. Hygiene held, since nothing but the
  fixed text went out; the status was wrong and the log noisy. Since #581 each
  gets its own status (§3), which `FrameworkRequestRejectionTest` covers; the
  attachment path of §4, the same kind of untidiness, was closed by #582. The
  note stays because it was true at every anchor up to `55fdd1b`.

## 8. References

- [SECURITY_THREAT_MODEL.md](../SECURITY_THREAT_MODEL.md) — Boundary 3 STRIDE matrix.
- [CONTENT_RENDERING_AUDIT.md](CONTENT_RENDERING_AUDIT.md) — Boundary 4 companion audit.
- [backend/SECURITY_RELEASE_CHECK.md](../backend/SECURITY_RELEASE_CHECK.md) — per-release security gate.

## 9. Change log

- **1.80** (2026-12-30) — **the description of `bodyIncomplete` names one more reason** (#1279), by the session that wrote it (Claude Opus 5.6): the server did not send the part. The field, its type and the endpoint stay. No STRIDE row moves. No separate pass has read it. Anchor unchanged, the drift acknowledged. Verdict unchanged.
- **1.79** (2026-12-30) — **the independent pass over 1.78 and #1274, re-verified against `175bf8cc`**, the squash commit of #1277, clearing two acknowledgements, by a session that wrote none of it (Claude Opus 5.6). The rule was the default of [AUDIT_GUIDE.md](AUDIT_GUIDE.md) §5: a false claim or a finding that reaches confidentiality or integrity blocks, the rest is recorded. The scope was correctness.
  Under `Code paths` the delta since `d2deb0c1` is the bound of 500 in `MailRequest` and `DraftRequest` and the read-only list of log files in `DiagnosticLogExport`, read in full. Nothing blocks. **Confirmed** (read): the bound is the one of the pictures `MimePartExtractor` reads, the client's constant and both languages say the same, and the one caller of the list iterates over it. **Corrected**: `Applies to` said that every other claim holds for `v0.2.3`, which takes 50 attachments. No code or test changes. No STRIDE row moves. Verdict: **PASS**.
- **1.78** (2026-12-29) — **a message takes 500 attachments, where it took 50** (#1276, A1), by the session that wrote it (Claude Opus 5.6). Pictures inside the text of a forward or an opened draft are attached as files since #1261, and a long thread of picture signatures could not be sent. The bound is now the number of pictures the app reads out of one message. It only bounds the count: the 25 MB total of the client and the caps of a file are unchanged, and the residual of A1 stands. No STRIDE row moves. No separate pass has read it. Anchor unchanged, the drift acknowledged. Verdict: **PASS**.
- **1.77** (2026-12-29) — **the independent pass over 1.74 to 1.76, re-verified against `d2deb0c1`**, the squash commit of #1270, clearing three acknowledgements, by a session that wrote none of it (Claude Opus 5.6). The rule was the default of [AUDIT_GUIDE.md](AUDIT_GUIDE.md) §5: a false claim or a finding that reaches confidentiality or integrity blocks, the rest is recorded. The scope was correctness.
  Under `Code paths` the delta since `0d3bbecc` is #1265, #1267 and #1269, read in full. Nothing blocks. **Confirmed** (read): nothing in the client, the shell, the scripts, the release smoke or the installer names the removed endpoint, the message key of a violation or the `attachments` folder; the 401 carries the account's username and nothing of the crypto failure.
  (run): with `crypto.bin` replaced, the account list of the packaged jar gives the cause `CREDENTIALS_UNREADABLE` with its text, a password account is not flagged, and only a failed tag flags an OAuth2 one, which the tests hold. **Corrected**: `Applies to` said that every other claim holds for `v0.2.3`, which lacks these three too. No code or test changes. No STRIDE row moves. Verdict: **PASS**.
- **1.76** (2026-12-29) — **one endpoint less, and one field less in a validation error** (#1269, §3), by the session that wrote it (Claude Opus 5.6). `GET /api/v1/accounts/{accountId}/drafts` had no caller and is removed; the client lists Drafts as a folder, under the same page size cap. An entry of `violations` no longer carries a message key: a constraint's was null, the two set by hand repeated the problem's own, and nothing read any. Nothing is added to the surface. No STRIDE row moves. No separate pass has read it. Anchor unchanged, the drift acknowledged. Verdict: **PASS**.
- **1.75** (2026-12-29) — **the diagnostic dump calls an account without a provider template `custom`** (#1267), by the session that wrote it (Claude Opus 5.6). It wrote the Czech word for it in an otherwise English file. A fixed word stands for a fixed word: the dump holds nothing it did not. No STRIDE row moves. Anchor unchanged, the drift acknowledged. Verdict: **PASS**.
- **1.74** (2026-12-29) — **a stored credential that cannot be decrypted has an answer of its own** (#1265, §3), by the session that wrote it (Claude Opus 5.6). It was a 500 with the generic text. It is now a 401 `MAIL_ACCOUNT_REQUIRES_REAUTH`, the existing code whose remedy in the client is the link to the accounts, with a text of its own and the account's username as its only argument.
  The username is the user's own and `AccountResponse` carries it already. The crypto failure stays the cause and goes to the log alone. Which of its failures it was, a wrong key or anything else, is not told in the answer. `MailFailureCause` gains `CREDENTIALS_UNREADABLE`. No endpoint and no error code is added.
  No separate pass has read it. No STRIDE row moves. Anchor unchanged, the drift acknowledged. Verdict: **PASS**.
- **1.73** (2026-12-28) — **the pass over 1.72 on `main`**, by a session that did not write it (Claude Opus 5.6), at `df37a536`, for correctness. The rule was the default of [AUDIT_GUIDE.md](AUDIT_GUIDE.md) §5. **Confirmed**: nothing under `Code paths` changes (git log on the paths), and the flag is true for the pictures 1.72 means (run).
  **Corrected** (§2): not every picture left out counts; one of a type the app never embeds, such as SVG, does not. No code or test changes. No STRIDE row moves. Anchor unchanged, with nothing to clear. Verdict: **PASS**.
- **1.72** (2026-12-28) — **`bodyIncomplete` is true for a picture left out too** (#1260, §2), as [CONTENT_RENDERING_AUDIT.md](CONTENT_RENDERING_AUDIT.md) 2.53 has it. Nothing under `Code paths` changes: the field and its description stay, and what they say holds for more messages. No STRIDE row moves. Anchor unchanged. Verdict: **PASS**.
- **1.71** (2026-12-28) — **the pass over #1258 on `main`, re-verified there**, by a session that did not write it (Claude Opus 5.6), at `d1b8f0e5`. The rule was the default of [AUDIT_GUIDE.md](AUDIT_GUIDE.md) §5; the scope was correctness.
  Under `Code paths` the delta since `95b1388d` is `MailContentResponse`, by #1258 alone. **Confirmed**: the answer carries `bodyIncomplete` in every state (run), and no endpoint, error code or log line of this boundary changes (read). **Corrected**: 1.70 called it a required boolean; it is in every answer, and the OpenAPI
  schema marks no property of this answer as required. §2 said that the mark comes from the message's own row. No code or test changes. No STRIDE row moves. `Audited commit` moves to `0d3bbecc`, clearing one acknowledgement. Verdict: **PASS**.
- **1.70** (2026-12-28) — **`MailContentResponse` gained `bodyIncomplete`** (#1258, §2), a required boolean. Under `Code paths` it is the one file changed. No endpoint, error code or log line of
  this boundary changes. By the session that wrote it; no separate pass has read it. No STRIDE row moves. Anchor unchanged, the drift acknowledged. Verdict: **PASS**.
- **1.69** (2026-12-27) — **the pass over #1247 on `main`, re-verified there**, by a session that did not write it
  (Claude Opus 5.6), at `95b1388d`, together with [IMAP_SMTP_AUDIT.md](IMAP_SMTP_AUDIT.md) 2.74. The rule was
  the default of [AUDIT_GUIDE.md](AUDIT_GUIDE.md) §5. Under `Code paths` the delta since `823af3d6` is `AttachmentService`,
  by #1247 alone. **Confirmed** (run): a download that fails, by an unchecked exception too, leaves no temporary file; one that succeeds
  returns its file; a part without described contents downloads by its listed path with the right bytes, as a message, a part
  and below another; the files of 4,500 generated messages download as before. No claim is corrected. No code or
  test changes. No STRIDE row of this boundary moves. `Audited commit` moves to `95b1388d`, clearing one acknowledgement.
  Verdict: **PASS**.
- **1.68** (2026-12-27) — **a failed download leaves no partial file** (#1247), the Low finding of 1.67, by the author of 1.65.
  `AttachmentService` deletes it in a `finally` (§4). Its `holdsParts` moved unchanged to `MimePartExtractor`, which uses it for the
  text and the list of files too: B1-35 of [IMAP_SMTP_AUDIT.md](IMAP_SMTP_AUDIT.md) 2.73. A part the server calls a multipart without describing its parts is
  therefore listed, and downloads as before. The endpoint, its checks and its errors do not change. No STRIDE row of this
  boundary moves. No separate pass has read it. Anchor unchanged, the drift acknowledged. Verdict: **PASS**.
- **1.67** (2026-12-27) — **one claim corrected by the pass over #1246 on `main`**, by a session that did not write it (Claude
  Opus 5.6), with [IMAP_SMTP_AUDIT.md](IMAP_SMTP_AUDIT.md) 2.72. #1246 touches nothing under `Code paths`. The two findings
  1.66 calls open are fixed by it: the shape of file 1.65 left out now downloads, and a file in uuencode that is one
  long line is refused with no temporary file left (run). **Corrected**: §4 said that only a crash leaves a temporary file; an unchecked exception
  of the decoder does too. No code or test changes. No STRIDE row of this boundary moves. Anchor unchanged. Verdict: **PASS**.
- **1.66** (2026-12-27) — **the pass over #1245 on `main`, which it passes**, by a session that did not write it
  (Claude Opus 5.6), at `823af3d6`, together with [IMAP_SMTP_AUDIT.md](IMAP_SMTP_AUDIT.md) 2.70. The rule was the
  default of [AUDIT_GUIDE.md](AUDIT_GUIDE.md) §5. Under `Code paths` the delta since `ac397f84` is the one call in
  `AttachmentService`. **Confirmed**: a file with a long run of soft line breaks downloads, and a lost connection, a
  refusal, an expunged message and an unknown encoding end the download as they did, with no temporary file
  left (run over a scripted server). **Corrected**: 1.65 holds but for one shape. An attached `message/*` or
  `multipart/*` whose Content-Type cannot be parsed still overflows the decoder and leaves its temporary file until
  the sweep (Low, functional, open). **Found**, older than #1245: a file in uuencode that is one line of more than 100 MB
  exhausts the heap during its download (B1-34 of Boundary 1, Medium, availability, open). No code or test
  changes. No STRIDE row of this boundary moves. `Audited commit` moves to `823af3d6`, clearing one acknowledgement.
  Verdict: **PASS**.
- **1.65** (2026-12-27) — **the attachment download reads a file with a long run of soft line breaks** (#1245), by the
  author of the fix. `AttachmentService` takes the part's data from `MimePartExtractor.decodedStream` instead of the
  library's own stream, whose quoted-printable decoder overflowed the stack on such a file, so the download failed (run).
  The endpoint, its checks, the temporary file and the errors do not change.
  [IMAP_SMTP_AUDIT.md](IMAP_SMTP_AUDIT.md) 2.69 has the detail. No STRIDE row moves. No separate pass has read it. Anchor
  unchanged, the drift acknowledged. Verdict: **PASS**.
- **1.64** (2026-12-27) — **the pass over #1238 on `main`, which it passes**, by a session that did
  not write it (Claude Opus 5.6), at `ac397f84`, together with
  [IMAP_SMTP_AUDIT.md](IMAP_SMTP_AUDIT.md) 2.64. The rule was the default of
  [AUDIT_GUIDE.md](AUDIT_GUIDE.md) §5. Under `Code paths` the delta since `c7839835` is
  `ConversationSummaryResponse` alone. **Confirmed**: the field names the messages of the asked account and
  folder only, also when another account has the same thread ids (run, in the packaged AOT build), and it
  grows with the thread, not with the page: about 35 bytes for each message, less than the thread endpoint
  answers for it (run). **Corrected**: the published `v0.2.3` lacks three more changes than the head of this
  audit said. **Found** (Low, description only, open): the field's description says that a message that comes
  later is in neither the ids nor the counts. That holds for `unreadCount`. Outside Trash, Junk, Drafts and
  Sent `messageCount` comes from a later statement with no transaction around the two, so it can count a
  message the ids do not name (read). A client that acts on the ids then takes one too few, the safe side. No
  code or test changes. No STRIDE row moves. `Audited commit` moves to `ac397f84`, clearing one
  acknowledgement. Verdict: **PASS**.
- **1.63** (2026-12-27) — **the conversation listing answers `folderMessageIds`** (#1238), by the author of the
  change. One response field of `ConversationSummaryResponse`: the `stableId` of each message the row stands
  for in the listed folder, so that an action of the client takes no message that came later. The ids are those
  the thread endpoint already answers for the same thread and folder, and those of second copies of one mail in
  the folder, which it leaves out; the account is checked as before. The page size does not bound the field, the
  number of the folder's stored messages in a thread does. The thread endpoint has no cap either and answers a
  whole summary for each message. No endpoint, parameter or request field
  moves. No STRIDE row of Boundary 3 moves, anchor unchanged, the drift acknowledged. No separate pass has read
  it. Verdict: **PASS**.
- **1.62** (2026-12-26) — **the pass over #1225 on `main`, which it passes**, by a session that did
  not write it (Claude Opus 5.6), at `c7839835`, together with
  [IMAP_SMTP_AUDIT.md](IMAP_SMTP_AUDIT.md) 2.57. The rule was the default of
  [AUDIT_GUIDE.md](AUDIT_GUIDE.md) §5. Under `Code paths` the delta since `c50c3f3f` is
  `AttachmentService`, by #1221, and `MailDetailResponse`, by #1225. **Confirmed**: 1.59, by reading,
  since the pass of 1.60 had run it; and 1.61, with `replyTo` read from the row of the asked
  message and equal to where its reply goes (run, over GreenMail and in the packaged AOT build).
  **Corrected**: when it is null (§2). No code or test changes. No STRIDE row moves. `Audited commit`
  moves to `c7839835`, clearing two acknowledgements. Verdict: **PASS**.
- **1.61** (2026-12-26) — **`MailDetailResponse` answers `replyTo`** (#1225), by the author of the
  change. One nullable response field, read from the local database; no endpoint, parameter, request
  field or bound moves. No STRIDE row of Boundary 3 moves, anchor unchanged, the drift acknowledged.
  Verdict: **PASS**.
- **1.60** (2026-12-26) — **the pass over 1.59, before its merge, which it passes**, by a session
  that had not written it. **Confirmed** over GreenMail: part 1 of a message that holds a message
  saves as that message, 1.1 and 1.2 are its parts, and 2 is a 404; no release stored any path but
  `1` for one (read, in every form the listing has had). No STRIDE row moves, anchor unchanged.
  Verdict: **PASS**.
- **1.59** (2026-12-26) — **the part numbers of a message that is nothing but another message
  follow IMAP**, by the author of the change (#1221, F10 of Boundary 4). Its part 1 is that message,
  where the download gave the text inside it, and the parts below are 1.1 and on, where they were
  numbered from 1; no stored row held one. The path is still a list of indexes into the structure,
  checked by the same pattern, and one that leads nowhere is still a 404 (test). No endpoint, field,
  validation or error code changes. No STRIDE row moves, anchor unchanged, the drift acknowledged;
  the change waits for its pass. Verdict: **PASS**.

- **1.58** (2026-12-26) — **the pass over #1217 and #1218 on `main`, which they pass**, by a session
  that wrote none of them (Claude Opus 5.6), at `c50c3f3f`, together with
  [IMAP_SMTP_AUDIT.md](IMAP_SMTP_AUDIT.md) 2.49. The rule was the default of
  [AUDIT_GUIDE.md](AUDIT_GUIDE.md) §5. Under `Code paths` the delta since `7d909ab8` is
  `AttachmentService`, by #1216, and the descriptions of `arrivedMessagesCount` and
  `newMessagesCount`, by #1218. **Confirmed**: 1.57, with an attachment taken from its own
  message's folder also when the folder's name is handed back meanwhile, and no temp file left by
  a download that starts over or fails (run, IMAP/SMTP audit §4ai); the part path is checked as
  before (read); a message the user moved into a folder is in neither count, as the two
  descriptions say (run). No endpoint, field, validation or error code changes. No code or test
  changes. No STRIDE row moves. `Audited commit` moves to `c50c3f3f`, clearing two
  acknowledgements. Verdict: **PASS**.

- **1.57** (2026-12-25) — **an attachment is taken from the message's own folder also when
  two renames overtake the download**, by the author of the change: B1-33
  ([IMAP_SMTP_AUDIT.md](IMAP_SMTP_AUDIT.md) 2.46, §4ai). `AttachmentService` opens the folder
  through `MessageFolderReader`, which asks the message's row again before anything is read.
  The part path, the temp file and its cleanup are as before. The endpoint's answers are the
  same ones; a message deleted meanwhile is answered 404 as not found. No STRIDE row moves,
  anchor unchanged, the drift acknowledged. Verdict: **PASS**.

- **1.56** (2026-12-25) — **the pass over #1212 on `main`, which it passes**, by a session
  that wrote none of it (Claude Opus 5.6), at `7d909ab8`, together with
  [IMAP_SMTP_AUDIT.md](IMAP_SMTP_AUDIT.md) 2.45. The rule was the default of
  [AUDIT_GUIDE.md](AUDIT_GUIDE.md) §5. **Method**: the one file changed under `Code paths`
  read, `AttachmentService`, with the folder endpoints' answers behind it; the controller
  counts of §2 and the two commands of §3 run again, which give what is written. **Confirmed**: the part path is checked, the temp file named and
  cleaned up as before, and only the connection differs (read); a create and a rename whose
  listing fails are answered with the folder (run). **One claim corrected** (§2): 1.55 named two
  ways for an error to follow a change that was carried out. A delete whose local copy cannot
  follow is one more, and so is a local database that fails under the listing (both run). An
  attachment is not stored, but is read by a folder's name in the way of B1-33 (Low, open,
  IMAP/SMTP audit §4ai). No code or test changes. No STRIDE row moves. `Audited commit` moves to
  `7d909ab8`, clearing one acknowledgement. Verdict: **PASS**.

- **1.55** (2026-12-25) — **one error of the folder endpoints less** (§2), by the author of
  the change (#973): a create or a rename that the server carried out is answered with the
  folder also when the listing after it fails ([IMAP_SMTP_AUDIT.md](IMAP_SMTP_AUDIT.md)
  2.44). The two cases in which an error can still follow a change are named instead. Under `Code paths` only
  `AttachmentService` changes, which takes the connection for a download from
  `FolderListCache.laneToRead`. No STRIDE row moves, anchor unchanged, the drift
  acknowledged. Verdict: **PASS**.

- **1.54** (2026-12-25) — **the pass over #1192 and #1194 on `main`, which they pass**, by
  a session that wrote none of them (Claude Opus 5.6), at `0dcd8352`, together with
  [IMAP_SMTP_AUDIT.md](IMAP_SMTP_AUDIT.md) 2.43. The rule was the default of
  [AUDIT_GUIDE.md](AUDIT_GUIDE.md) §5. **Method**: every line changed under `Code paths`
  since `b89c28ba` read; the enumeration commands of §1 to §3 run again; the texts of the
  refused delete compared in both languages with the description, the client and its tests.
  **Confirmed**: the four folder endpoints and the 409s of §3 as 1.47 to 1.53 state them, and
  the description of 1.53, which had no pass of its own (read). The counts of controllers,
  and the two other commands of §3, give what is written.

  **One claim corrected** (§3): the command for messages built from a caught exception finds
  one throw site and not none. 1.47 and the passes after it wrote that the server's text
  stays in the log, which is true, and left the number as it was. **Recorded**,
  informational (§2): the OpenAPI document does not say that a create or a rename can answer
  with an error after the server carried it out. No code or test changes. No STRIDE row
  moves. `Audited commit` moves to `0dcd8352`, clearing four acknowledgements. Verdict:
  **PASS**.

- **1.53** (2026-12-24) — **the 409 of a refused folder delete described** (#973): the
  OpenAPI document names the code `FOLDER_HOLDS_REFUSED_MOVES` and the number in the
  detail, which 1.52 recorded as missing. A description alone, with the types generated
  from it; the texts are reworded and take the same argument. No STRIDE row moves. The entries 1.47 to 1.53 were
  written before 1.46 reached the branch and got their numbers with the merge of
  `main` on 2026-12-25; where they name the anchor `57bac26f`, it is `b89c28ba` since 1.46. The drift
  is acknowledged. Verdict: **PASS**.

- **1.52** (2026-12-24) — **the pass over 1.51, which it passes** (#973), by the session
  of the pass of 1.50, at `decd6e08`. The refusal carries one integer and names no
  message; its code reaches the client, which keeps the text on screen by it. **One claim
  corrected** in §3: the 409 comes until the user has been told and the messages are back,
  not once. The description of the 409 in the OpenAPI document does not name this refusal,
  recorded only. No code changes, no STRIDE row moves; anchor `57bac26f` unchanged.
  Verdict: **PASS**.

- **1.51** (2026-12-23) — **a refused delete of a folder says a number** (#973): the
  409 for messages the server refused to move out of the folder (B1-31 in
  [IMAP_SMTP_AUDIT.md](IMAP_SMTP_AUDIT.md) §4ah) has the code
  `FOLDER_HOLDS_REFUSED_MOVES` instead of `FOLDER_BUSY` and their count as its argument,
  by the session that wrote it. The number names no message. No endpoint, request or
  response body changes. No STRIDE row moves; anchor `57bac26f` unchanged, the drift
  acknowledged. Verdict: **PASS**.

- **1.50** (2026-12-23) — **the pass over the fix of A11** (1.49), by the session of
  1.48, which wrote none of it (Claude Opus 5.6), before the change landed, under
  the default rule of [AUDIT_GUIDE.md](AUDIT_GUIDE.md) §5. **A11 is confirmed
  fixed** (§6), with a Low residual: a system folder made below in the last 30
  seconds. **Read**: the new text of the 409 has no argument and names no folder,
  and no endpoint, request or response changed. Whether what that text says is
  true is Boundary 1's, and it is not always
  ([IMAP_SMTP_AUDIT.md](IMAP_SMTP_AUDIT.md) §4ah, B1-31 reopened). No code or test
  changes. No STRIDE row moves. `Audited commit` and the ledger stay. Verdict:
  **PASS**.

- **1.49** (2026-12-23) — **A11 fixed** (§6), by the author of the change: a folder
  with a system folder below it keeps its name. A refused delete has one more
  fixed text, for a message that is coming back (B1-31 in
  [IMAP_SMTP_AUDIT.md](IMAP_SMTP_AUDIT.md) §4ah), under the code `FOLDER_BUSY`. No
  endpoint, request or response changes. The fix waits for a pass by another
  session, anchor `57bac26f` unchanged. Verdict: **PASS**.

- **1.48** (2026-12-23) — **the pass over 1.47**, the four endpoints that
  create, rename and delete a folder (#973), made before the change landed, by a
  session that wrote none of it (Claude Opus 5.6), under the default rule of
  [AUDIT_GUIDE.md](AUDIT_GUIDE.md) §5, stated before it began. **It does not
  pass: A11 is open** (Low, §6): a rename checks the role of the folder and not
  of those below it, a check that can be passed. The heavier finding on the same
  change is Boundary 1's, B1-31 in [IMAP_SMTP_AUDIT.md](IMAP_SMTP_AUDIT.md)
  §4ah. **Method**: every changed line at `86891a6a` read; throwaway tests, not
  committed, of the controller, of the service with a mocked store and against
  GreenMail; the OpenAPI snapshot compared with the generated types.

  **Confirmed, run**: a missing or null number and one out of range are a 400;
  names with quotes, a backslash, `&`, a literal's `{5}`, `NIL`, characters
  outside ASCII and up to 255 characters are created and deleted exactly as
  given, and a line break, NUL, DEL, a C1 control, a wildcard and the delimiter
  are refused with nothing sent for them; a `folderRef` with a wildcard, with
  another case or with a space after it is not accepted, nor is the Inbox or a
  folder with a role. The error bodies, Czech and English, hold no text of the
  server, no folder's name and no address. **Read**: the default-deny of §1
  covers the four routes.

  **Claims corrected** (§2): a number written as text or with a fraction is
  coerced and an unknown field ignored, not a 400, which costs nothing, since
  the numbers are compared with the server's; the refusals come before the
  CREATE, RENAME or DELETE, not before any command, for the listing and the
  delimiter are asked first; Angus quotes a name only where the syntax needs it.
  Invisible and right-to-left characters are allowed in a name, so two folders
  can sound the same; cosmetic, recorded only here.

  No code or test changes. No STRIDE row moves. `Audited commit` stays
  `57bac26f` and the ledger entry stays: the anchor moves when the pull request
  lands, after the pass over the fix. Verdict: **PASS for `main`; the change of
  #973 waits for the fix of A11**.

- **1.47** (2026-12-23) — **four endpoints that create, rename and delete a
  folder** (§2, §3, #973), by the author of the change. `MailFolderController`
  takes `FolderManagementService` beside `MailFacade`; the other endpoints, the
  authentication and the error handler do not change. The delete is the first
  request that removes a whole folder of the user's, so it is refused unless the
  folder still holds exactly what the preview counted. Two new codes,
  `FOLDER_BUSY` and `FOLDER_REFUSED_BY_SERVER`, both with a fixed text. The
  OpenAPI snapshot follows. No finding. Waits for its pass, anchor `57bac26f`
  unchanged, the drift acknowledged in `docs/audit-freshness.json`. Verdict
  unchanged: **PASS**.

- **1.46** (2026-12-24) — **the pass over 1.44 on `main`, re-verified against
  `b89c28ba`**, the squash commit of #1201, clearing one acknowledgement, by a session
  that wrote none of it. Under `Code paths` the delta since `57bac26f` is one required
  integer in `EmptyFolderResponse`, by git log and object ids. The rule was the default of
  [AUDIT_GUIDE.md](AUDIT_GUIDE.md) §5. **No finding.** The number is what the service
  counted, in the answer of one endpoint alone; the OpenAPI snapshot and the client's types
  carry it as required; no request, bound, error or header moves, and the number names no message
  and no folder. **One claim corrected**: `Applies to` did not say that
  the published `v0.2.2` answers with two numbers. **Recorded**, informational: three
  descriptions in the OpenAPI document say less than the code does (§2). No STRIDE row
  moves. Verdict unchanged: **PASS**.

- **1.45** (2026-12-23) — **the pass over 1.44: confirmed**, at `71a9e3ec`, the
  head of #1201, by a session that wrote none of it, under the default rule of
  [AUDIT_GUIDE.md](AUDIT_GUIDE.md) §5. Every changed line of the answer's type,
  its OpenAPI snapshot and the client's types was read: one more required
  integer in the answer to `POST …/folders/empty`, and no change to the request,
  a bound, an error or a header. The number names no message and no folder.
  Anchor `57bac26f` unchanged until #1201 lands. Verdict: **PASS**.

- **1.44** (2026-12-23) — **the emptying of a folder answers with a third number**
  (#1201), the messages left in it because the server had refused to move them
  (B1-31 in [IMAP_SMTP_AUDIT.md](IMAP_SMTP_AUDIT.md) §4af), by the session that wrote
  it. No request, bound, error or header changes, and the number names no message. No
  STRIDE row moves; anchor `57bac26f` unchanged, the drift acknowledged. Verdict:
  **PASS**.

- **1.43** (2026-12-22) — **the independent pass over 1.42: A10's fix
  confirmed, re-verified against `57bac26f`**, the squash commit of #1182,
  clearing one acknowledgement, by a session that wrote neither. Under
  `Code paths` the delta since `35c76331` is #1182 alone, one file. The rule was
  the default of [AUDIT_GUIDE.md](AUDIT_GUIDE.md) §5, stated before it began: a
  claim false at the code, or a finding that reaches confidentiality or
  integrity, blocks the record; an availability finding within the boundary, or
  an observation on code the change did not touch, is recorded and not chased;
  one pass over the fix and the claims it changed. **No finding.** The fix was
  run on some thirty shapes of URL, path and text: a query stays only with no
  slash before it, after a line break, or past a space inside it, and no error
  the app reports has one of these (§6, A10, read in the client, in SvelteKit's
  and in the plugin's error texts). No path of the API holds an address or a
  search, by the mapping annotations. Time: twelve repeating shapes at half a
  million, one and two million characters grow with the length, the slowest
  under 50 ms for the pattern and 0.4 s with the redactor. **Claims corrected**,
  each reported before it was: the `reqwest` version A10 was measured on is not
  the one the HTTP plugin uses, and the measurement was repeated on that one; "every URL" left out those with no
  slash before the query (§5); the accepted miss at the client's 4000
  characters can end a message too (§5), and stays Low and accepted; the
  residual of A10 named a parenthesis alone. **Neutralized and seen to fail**,
  in copies outside the tree:
  `ClientErrorReportServiceTest.queriesAreLeftOut` with the service of
  `35c76331`, and `longPathIsReadInLinearTime`, out of its ten seconds, with the
  pattern's second group made required. No test holds that the query goes before
  the redactor: with the two swapped all seven pass, and nothing leaks either
  way. The unit tests of `core/diagnostic` were run at `57bac26f` and pass with
  none skipped. No STRIDE row moves. Verdict unchanged: **PASS**.
- **1.42** (2026-12-22) — **A10 fixed** (§5, §6, #1182): a client error report
  loses the query and fragment of every URL in it before it is masked, cut and
  logged. No endpoint, request or response field, validation rule or
  authentication rule changes. By the session that wrote 1.41, on the
  maintainer's decision to fix rather than accept, so it is not verified by an
  independent pass: the drift is acknowledged in `docs/audit-freshness.json`,
  anchor `35c76331` unchanged, until one is made. No STRIDE row moves. Verdict
  unchanged: **PASS**.
- **1.41** (2026-12-22) — **the pass over 1.40 and the four changes
  acknowledged beside it, re-verified against `35c76331`**, the squash commit
  of #1181, clearing five acknowledgements, by a session that wrote none of the
  changes it read. Under `Code paths` the delta since `0b141e4d` is #1101,
  #1118, #1133 (#971), #1137 (#1128) and #1181, by git log on the paths, every
  changed line read as one change. The rule was the default of
  [AUDIT_GUIDE.md](AUDIT_GUIDE.md) §5, stated before it began: a claim false at
  the code, or a finding that reaches confidentiality or integrity, blocks the
  record; an availability finding within the boundary, or an observation on
  code the change did not touch, is recorded and not chased; one pass over the
  delta and the claims it changed, not the whole boundary. **One finding blocked the record,
  A10** (Low, confidentiality, §6), and is fixed in 1.42. **The five
  acknowledgements hold**: #1101 adds one response field, now in §2; #1118
  moves a description and a javadoc; #1133 and #1137 add seven settings and one
  that reach no controller, DTO or client configuration; #1181 moves what is
  logged and nothing else. **Claims corrected**: §5 said each field of a client
  error report passes the redactor, where the route, the event id and the
  context keys do not; and `Applies to` did not say that the published releases
  log such a report as sent. **Recorded** (§5, Low): an address split by the
  client's own cut at 4000 characters. Of 1.40's other claims, `maskEmail` at
  the last `@` changes nothing for the bundle: the redactor's match holds one
  `@`, so `redact.rs`, which cuts at the first, writes the same, and both pass
  the shared vectors. `maskRecipients` was run on groups, quoted local parts,
  semicolons, half-typed and nameless fields: no address comes out whole, and a
  recipient it cannot read is not counted. The four enumeration commands give
  18, 5, 12 and 4, and the three of §3 give 0 throw sites, 5 sites in 3 services
  and 1 file. **Neutralized and seen to fail**, in copies outside the tree:
  `LogMaskerTest.severalAddressesShowNoLocalPart` with `maskEmail` at the first
  `@`; `ClientErrorReportServiceTest.addressesAreMasked` without the redactor,
  and with it after the cut;
  `SmtpMessageServiceTest.severalRecipientsAreMaskedInBothLogs` with
  `maskEmail` back at either of its two log sites;
  `FrameworkRequestRejectionTest.unreadableBodyIsNotLogged` with the body added
  to the log line. The third site of `maskRecipients`, in
  `MailWriteController`, has no test: with
  `maskEmail` put back there, `MailWriteControllerTest` passes. Run at
  `35c76331` and passing with none skipped: those suites,
  `SecurityDispatcherTypeTest`, `ApiKeyFilterTest`, `OAuth2SignInSessionTest`,
  `DiagnosticLogRedactorTest`, `DiagnosticDumpServiceTest`,
  `ClientBootDiagnosticsServiceTest`, `MailReadControllerTest`,
  `MailWriteControllerTest`, `ContactControllerTest` and
  `DiagnosticDumpPrivacyIT`. No STRIDE row moves. Verdict unchanged: **PASS**.
- **1.40** (2026-12-22) — **a client error report is masked before it is
  logged** (§5), finding L3 of the log hygiene re-audit of the same day
  ([SECURITY_RELEASE_CHECK.md](../backend/SECURITY_RELEASE_CHECK.md)). The same
  change logs a send's recipients as the first one masked and a count, and the
  length of a contact search instead of its text; `LogMasker.maskEmail` ends the
  local part at the last `@`, which changes nothing for the bundle, whose
  redactor hands it one address at a time. No endpoint, request or response
  field, validation rule or authentication rule changes. The drift is
  acknowledged in `docs/audit-freshness.json`, anchor `0b141e4d` unchanged,
  pending the change's independent pass. No STRIDE row moves. Verdict unchanged.
- **1.39** (2026-12-08) — **the pass over 1.38 and #1098, re-verified against
  `0b141e4d`**, the squash commit of #1098, clearing two acknowledgements, by
  a session that wrote none of the changes it read. Under `Code paths` the
  delta since `9bef24fc` is #1087 (1.38) and #1098, by git log on the paths:
  one constant of `ErrorCode`, one field of `MailDetailResponse` and the new
  `MessageProtection`. The rule was the default of
  [AUDIT_GUIDE.md](AUDIT_GUIDE.md) §5, read before it began: a claim false at
  the code, or a finding that reaches confidentiality or integrity, blocks the
  record; an availability finding within the boundary, or an observation on
  code the change did not touch, is recorded and not chased; one pass over the
  delta, not the whole boundary. **1.38 is confirmed** (§3): the 409's key
  `error.folder.beingEmptied` is in all three bundles and takes no argument,
  so `resolveMessage` never falls back to the exception's English text with
  the folder's name, which only the log keeps; both routes to a move,
  `POST …/messages/{stableId}/move` and a delete outside the trash, go through
  `executeMove`, the one that records a move. **#1098, acknowledged without a
  version, is written into §2**: a response field with no input, read from the
  local database alone, on a response type no request takes. The four
  enumeration commands give 18, 5, 12 and 4, and the three of §3 give 0
  throw sites that build a message from a caught exception, 5 sites in 3
  services that store a cause, and 1 application properties file. Run at `0b141e4d`: `GlobalExceptionHandlerTest`,
  `MailReadControllerTest`, `MailFacadeTest`, `FolderEmptyingGuardTest` and
  `MessageMapperTest` pass. `Applies to` names the published
  `v0.2.2-beta.2`, which predates #1098 alone. No finding. Verdict unchanged:
  **PASS**.
- **1.38** (2026-12-07) — **a move out of a folder being emptied is a 409**
  (§3). `MailFacade.executeMove` records a move under the lock that marks a
  folder being emptied (`FolderEmptyingGuard`), and refuses a move out of
  such a folder with `FOLDER_BEING_EMPTIED`, a new code, and a fixed text
  without arguments; the folder's name stays in the fallback the log keeps.
  No endpoint, parameter or bound moves, so the enumeration's counts stay.
  `MailFacadeTest` and `FolderEmptyingGuardTest` cover it. **Written by the
  author of the change**; the drift is acknowledged in
  `docs/audit-freshness.json` until a pass re-verifies it. Verdict unchanged:
  **PASS**.
- **1.37** (2026-12-07) — **the pass over 1.36 and the two changes
  acknowledged beside it, re-verified against `9bef24fc`**, the squash commit
  of #1084 (#1078), clearing three acknowledgements, by a session that wrote
  none of the changes it read. Under `Code paths` the delta since `7446e171` is
  #1035, #1051 and #1084, by git log on the paths. The rule was the default of
  [AUDIT_GUIDE.md](AUDIT_GUIDE.md) §5, read before it began: a claim false at
  the code, or a finding that reaches confidentiality or integrity, blocks the
  record; an availability finding within the boundary, or an observation on
  code the change did not touch, is recorded and not chased; one pass over the
  delta, not the whole boundary. Re-derived from `MailFolderController`, the
  three DTOs, `MailFacade.requireEmptiable`,
  `ImapActionService.previewEmptyFolder`, `ErrorCode`,
  `MailOperationException` and `GlobalExceptionHandler`, not from 1.36's text.
  **The delta is confirmed, and two claims are corrected**: §2's
  `@NotBlank` and `@Size(max = 255)` "as every other folder parameter" holds
  for the required ones only, since the thread view's optional `folderRef` is
  `@Size` alone; and the `Applies to` row's "every other claim holds" for the
  published `v0.2.1`, which predates #1078 and has neither endpoint. §2 also
  says now which body fails how: a missing or null bound is `BAD_REQUEST`,
  the missing one a case of `MailFolderControllerTest` and the null seen by
  this pass, and zero `VALIDATION_ERROR`. Holding: the four enumeration
  commands give 18, 5, 12 and 4 (19 files without `\b`); the §3 grep finds no
  throw site that builds a message from a caught exception; every throw site
  the emptying adds carries a fixed key, and the 409's English text with the
  folder's name stays in the log `handleAppException` writes; the role check
  and the unknown account come before any IMAP. Run at `9bef24fc`,
  `MailFolderControllerTest` and `MailFacadeTest` pass; with the role check
  switched off on its own in a throwaway worktree,
  `MailFacadeTest.refusesEveryOtherFolder` and
  `EmptyFolderGreenMailIT.refusesTheInbox` fail, and with `@Positive` taken
  off `uidNext`, `MailFolderControllerTest.emptyFolderInvalidBody` answers
  200 where it expects 400, run and seen. #1035 changes one string in a test
  of `redact.rs`, and #1051 the cause `MailFailureCause.classify` picks for
  one reply text, as their acknowledgements said; neither moves a claim. No
  finding. Verdict unchanged: **PASS**.
- **1.36** (2026-12-07) — **emptying the trash and the junk folder** (#1078),
  §2 and §3. Two endpoints on the folder controller, which was already
  `@Validated`, so the enumeration's counts stay 18, 13 public, 12 and 4: a
  preview (`GET …/folders/empty-preview`, the `folderRef` as a bounded
  parameter) and the emptying (`POST …/folders/empty`, a body whose
  `folderRef` is bounded and whose two bounds are `@Positive`). The role
  check refuses any folder but the trash and the junk folder in the facade,
  before the mail server is asked; a UIDVALIDITY that moved is a 409 with a new
  code, `FOLDER_CHANGED`, and a fixed text. The OpenAPI snapshot follows.
  `MailFolderControllerTest` covers both endpoints and the 400s of a blank
  `folderRef` and of a non-positive or missing bound; `MailFacadeTest` the
  refusal of the inbox, a user folder and the newsletters folder. **Written by
  the author of the change**, so the anchor stays `7446e171` and the drift is
  acknowledged in `docs/audit-freshness.json` until an independent pass
  re-verifies it. Verdict unchanged: **PASS**.
- **1.35** (2026-11-26) — **A8 fixed** (#1033) and **confirmed by the
  independent pass over the fix**, anchor unchanged at `7446e171`: the fix is
  outside `Code paths`, so nothing under them drifted. The fix was written by
  the session that recorded 1.34; the pass by an agent that wrote none of it,
  held to the rule of [AUDIT_GUIDE.md](AUDIT_GUIDE.md) §5 stated in its brief
  before it began: the fix not closing A8 on a path it claims, a false claim in
  its text, or a finding in it that reaches confidentiality or integrity blocks
  the record; an availability finding within the boundary, and an observation
  on code the fix did not touch, is recorded and not chased. The address rule
  refuses an address longer than 254 UTF-16 units before its match, in the
  backend and in the compose form alike. Nothing blocks: every caller of the
  one compiled copy of the domain regex goes through the bound, the requests of
  1.34 answer 400 where the neutralized copy answered 500, the sync stores the
  message whose sender overflowed it, and each new test fails with the bound
  neutralized (seen). Found: **A9** (Low, accepted), the attachment part path's
  pattern of the same shape; and for the IMAP/SMTP audit's next pass, the same
  shape in `BoundedImapProtocol.CONTENT_SECTION` and a misleading refusal in
  the B1-5 comparison for a draft naming an address the bound refuses. §2 and
  §4 state the bound and A9, the `Applies to` row says the published `v0.2.1`
  lacks A8's fix and carries A9, and the verdict, the threat model's rows and
  the verdict index follow. Verdict: **PASS**, A8 fixed and confirmed, A9
  accepted.
- **1.34** (2026-11-25) — **re-verified against `7446e171`**, the squash
  commit of #1029 on `main`, clearing seven acknowledgements, one short of the
  ledger's cap. The pass was made by an agent that wrote none of the delta,
  commissioned and recorded by the session that wrote #1028. The rule was
  stated in its brief before it began: a claim false at the code, or a finding
  that reaches confidentiality or integrity, blocks the record; an
  availability finding within the boundary, and an observation on code the
  change did not touch, is recorded and not chased. Under `Code paths` the
  delta since `a82a5954` is seventeen files from #980, #985, #988, #1003,
  #1012, #1013 and #1028, read as one change and each file in full, with the
  helpers it calls: `EmailAddress`, `EmailAddressList` and their validators,
  `EmailAddresses`, `HeaderAddresses`, `StoredText`, the customizers in
  `OpenApiConfig`, the harvest in `CorrespondentService` and
  `MessageDownloader`, and `AccountService`'s OAuth credential guard, which the
  stripping cannot bypass. No route, request field, response field,
  authentication rule or error path moved; `SecurityConfig`, `core/security`,
  `application.properties`, `AccountMapper` and `LogMasker` are unchanged. Two
  sentences of §3 were false at the code and are rewritten: the catch-all's
  text, which #1028 changed, and validation errors listing each field, which
  #1028 stopped (the field stays in the log line and in `violations`). §2 now
  states the address rule of #988, the element-type `@Valid` of #1012 and the
  stripping of #985, with `@Size` measuring the stripped value, which the
  #985 acknowledgement's "no input is accepted that was refused before" did
  not hold to. `HandshakeService`'s checksums (#997, #1003) add Flyway versions
  and recorded checksums to the `app_started` audit event; no claim of §1 or
  §5 reads that event, and the key, `session.json` and `.ready` are untouched.
  The `Applies to` row names what the published `v0.2.1` lacks. Found: **A8**
  (Low, accepted), the address rule's stack overflow, with its Boundary 1
  counterpart in the sync recorded for the IMAP/SMTP audit. The four
  enumeration commands still give 18, 5, 12 and 4 (19 files without `\b`); the
  §3 regenerations give no throw site built from `getMessage()` and five
  `CAUSE` sites in three services. Outside `Code paths`, `backend/pom.xml`
  moved by the Boot 4.2.0 line (#1011) with its springdoc exclusion unchanged;
  the OpenAPI snapshot by #1013's description alone (51 operations, 38 paths
  and 51 schemas on both sides); the message bundles by #988, #1016, #1020 and
  #1028; `frontend/src/routes` by `settings/feedback`, a route with no value
  segment, so A2's residual holds; and `OAuth2CallbackController` and
  `auth-failed.html` by #1029, whose `finally` still ends the session (§1). The
  rest the note under Method names is unchanged. Run at `7446e171`:
  `GlobalExceptionHandlerTest`, `FrameworkRequestRejectionTest`,
  `ContactControllerTest`, `ContactLabelControllerTest`,
  `AccountControllerTest`, `MailProviderControllerTest`, `HandshakeServiceTest`,
  `OpenApiSnapshotTest`, `AccountCreateRequestSchemaTest`, `StoredTextTest`,
  `EmailAddressesTest`, `HeaderAddressesTest`, `MailWriteControllerTest`,
  `DraftControllerTest`, `SecurityDispatcherTypeTest`, `ApiKeyFilterTest`,
  `OAuth2SignInSessionTest`, `ContactBulkServiceTest`,
  `DiagnosticDumpServiceTest` and `AccountConnectionTestServiceTest`, 300 tests,
  all green. Not checked: Boot 4.2's `/error` defaults, and the client's
  `isValidEmailAddress` on many labels. Verdict **PASS**.

- **1.33** (2026-11-20) — **the pass over 1.32: the removal confirmed,
  re-verified against `a82a5954`**, the squash commit of #978 on `main`,
  clearing two acknowledgements, by a session that wrote none of the delta it
  read. The rule was stated in its brief before it began: a claim false at the
  code, or a finding that reaches confidentiality or integrity, blocks the
  record; an availability finding within the boundary, and an observation on
  code the change did not touch, is recorded and not chased. Under
  `Code paths` the delta since `38dc042` is six files, read in full: #978's
  `PATCH` mapping and its import in `ContactController`, whose twelve other
  mappings, their parameters and constraints and `@Validated` are unchanged;
  the deleted `ContactPatchRequest`; the `labelIds` description of
  `ContactCreateRequest` and one javadoc sentence of `ContactUpdateRequest`;
  and #942's two lambda parameters renamed to `_` in `DiagnosticDumpService`
  and `AttachmentService`, whose bodies never named them, passed to callees
  with one overload each. A structural comparison of the OpenAPI snapshot
  between `38dc042` and `a82a5954` reports nothing added: the `patch`
  operation of `/api/v1/contacts/{contactId}` and the `ContactPatchRequest`
  schema are removed, and one description changed. That description holds:
  `ContactLabelService.resolveLabels` looks the IDs up across the whole book
  and answers an unknown one with `CONTACT_LABEL_NOT_FOUND` (404). The client
  at `38dc042` sent `PATCH` to contact labels and message flags only, never to
  a contact. `SecurityConfig` and `core/security` are byte-identical, and the
  four enumeration commands still give 18, 5, 12 and 4 (19 files name
  `@RestController`, one of them `@RestControllerAdvice`). Also read, outside
  `Code paths`, where the note under Method names it: `ContactService` (#974,
  #976 to #978), whose merge now also refuses a note longer than the 1000
  characters create and update allow, under a key of its own; §2 now says so.
  The executor's error mapping (§4), the pool statistics (§5) and the
  springdoc exclusion in `backend/pom.xml` (§1) are unchanged:
  `ImapFolderExecutor` moved by two lambda parameters, `ImapConnectionManager`
  by one and by the TLS context of #928 (IMAP/SMTP 1.92), the pom by its
  version. The message bundles (§3) gain that key and reword the
  sign-in-again message, which keeps its `{0}`. Run at `a82a5954`:
  `ContactControllerTest`, `ContactLabelControllerTest`, `ContactServiceTest`,
  `ContactMapperTest`, `MailReadControllerTest`, `AttachmentServiceTest`,
  `DiagnosticDumpControllerTest`, `DiagnosticDumpServiceTest` and
  `OpenApiSnapshotTest`, all green. Recorded, not chased: the e2e build's mock
  backend (`frontend/src/test-fixtures/msw/handlers.ts`) still answers the
  three per-address endpoints 1.27 removed; it is test code outside the
  boundary. Under `Code paths` no endpoint, request field, response field or
  error path was added. Verdict **PASS**.

- **1.32** (2026-11-20) — **one endpoint removed, one description corrected**
  (#978),
  by the session that wrote #974 to #977 and so **waiting for an independent
  pass**. Removed: `PATCH /api/v1/contacts/{contactId}`, which the client
  never called — the contact form sends the whole contact through
  `PUT /api/v1/contacts/{contactId}` — with `ContactPatchRequest`,
  `ContactService.patchContact`, `ContactMapper.applyPatch` and their tests.
  It was also the one write path that let a contact lose every address: its
  `emails` took an empty list, where create and update require one.
  `ContactCreateRequest.labelIds` no longer says the IDs must belong to the
  same account (labels are application-wide since 2026-08-12) and names the
  404 of an unknown one. The surface only shrinks: no endpoint, request field
  or response field is added, the security chain and the allow-list are
  untouched, and the 18 controllers stay 18. The OpenAPI snapshot follows. The
  anchor stays `38dc042`; the drift is acknowledged in the ledger as one
  record. Verdict **PASS**.

- **1.31** (2026-11-17) — **the pass over #930, re-verified against
  `38dc042`**, the squash commit of #932, clearing one acknowledgement, in the
  same pass as IMAP/SMTP 1.91, by a session that wrote none of #930 to #932.
  Under `Code paths` the delta since `281c9de` is #930 in `ContactController`
  alone: one import, one field and constructor argument, and
  `GET /api/v1/contacts/autocomplete` calling `ContactAutocompleteService`
  where it called `ContactService`. The rule was stated in its brief before it
  began: a claim false at the code, or a finding that reaches confidentiality
  or integrity, blocks the record; an availability finding within the
  boundary, and an observation on code the change did not touch, is recorded
  and not chased. The ledger record holds: the mapping, its three parameters
  and their constraints, `ensureContactQueryWithinLimit`, the clamp to
  `contactAutocompleteMaxLimit` and the response type are unchanged. The new
  service, outside `Code paths`, is `ContactService`'s text moved — compared
  with whitespace ignored, identical but for `ContactService.DEFAULT_SORT` and
  one javadoc sentence — with its own clamp to 20, its refusal of an empty
  query and `@Transactional(readOnly = true)` as before. §1's `accountId` and
  the query bound and limit clamp of §2 are the controller's; the merge bound,
  for which the `Code paths` note names `ContactService` under §2, stays
  there. Also read, outside `Code paths`: #917 puts the account's own address
  into the sign-in-again message, which reaches the local client in `detail` and `messageArgs`
  through the unchanged handler while the log gets the fallback; §3 now says
  so. Run at `38dc042`: `ContactControllerTest`,
  `ContactAutocompleteServiceTest` and `ContactServiceTest`, all green. No
  endpoint, request field, response field, validation rule or error path
  moved. Verdict **PASS**.

- **1.30** (2026-11-16) — **the pass over 1.29 confirmed, re-verified against
  `281c9de`**, the squash commit of #913, clearing one acknowledgement, in the
  pass over IMAP/SMTP 1.89 (IMAP/SMTP 1.90), by an agent separate from the
  session that wrote 1.29. The `threadId` description holds: no code in the
  client reads `threadId` off a mail summary, only off a conversation summary,
  a `ThreadResponse` or a row it built itself (read). The `FolderRole` bound
  leaves the enum and its JSON form as they were, and a name within it is
  decided as before. No endpoint, request field or response field moved. Docs
  only. Verdict **PASS**.

- **1.29** (2026-11-15) — **`threadId` described as it is used, and a bound in
  `FolderRole`**, by the session that recorded the pass of 1.28 and so
  **waiting for an independent pass**. 1.27 wrote that the desktop client
  groups rows by `MailSummaryResponse.threadId`; it does not — the server
  groups, and the client reads the id from `ConversationSummaryResponse`. The
  description now says so, in the pass's wording, and the OpenAPI snapshot
  follows. `FolderRole.fromNameFallback`, in the same package, no longer
  normalizes a name longer than 128 characters (IMAP/SMTP 1.89, B1-28); the
  enum's values and its JSON form are unchanged. No endpoint, request field,
  response field or validation rule moved. The anchor stays `41ae063`; the
  drift is acknowledged in the ledger as one record. Verdict **PASS**.

- **1.28** (2026-11-15) — **the pass over 1.27: the removals confirmed,
  re-verified against `41ae063`**, the squash commit of #912, clearing one
  acknowledgement, by an agent separate from the session that wrote 1.27
  (IMAP/SMTP 1.88). The `ContactController` diff is the three mappings and two
  imports, and the client at `22132a8` called none of them. A structural
  comparison of the OpenAPI snapshot between `22132a8` and `41ae063` reports
  nothing added: the `ThreadUpdated` schema, its entry in the stream response
  and the three paths are removed, and two descriptions changed.
  `SecurityConfig` and `core/security` are byte-identical, and the controllers
  are 18 (19 files name `@RestController`, one of them
  `@RestControllerAdvice`). Corrected: the `threadId` description of 1.27
  (1.29). Verdict **PASS**.

- **1.27** (2026-11-14) — **three endpoints and one event removed, one
  description corrected** (#908, #909), by the session that ran the pass of
  1.26 and so **waiting for an independent pass**. Removed:
  `POST /api/v1/contacts/{contactId}/emails`,
  `DELETE /api/v1/contacts/{contactId}/emails/{emailId}` and
  `PATCH /api/v1/contacts/{contactId}/emails/{emailId}/primary`, which the
  client never called — it sends a contact's whole address list through
  `PUT /api/v1/contacts/{contactId}` — with their `ContactService` methods,
  the repository query only they used and their tests; and the
  `thread_updated` variant of the SSE stream, which the client discarded.
  `MailSummaryResponse.threadId` no longer says the client ignores it.
  `application.properties` loses `spring.profiles.active=prod` and Flyway's
  baselining (IMAP/SMTP 1.87). The surface only shrinks: no endpoint, request
  field or response field is added, the security chain and the allow-list are
  untouched, and the 18 controllers stay 18. The OpenAPI snapshot follows. The
  anchor stays `22132a8`; the drift is acknowledged in the ledger as one
  record. Verdict **PASS**.

- **1.26** (2026-11-14) — **re-verified against `22132a8`**, the squash commit
  of #911, clearing four acknowledgements, in the pass over IMAP/SMTP 1.84 and
  1.85 (IMAP/SMTP 1.86). Under `Code paths` the delta since `2338c31` is three
  response fields, one springdoc key and comments, read in full (Method, 1.26):
  nothing a caller sends changed, and nothing a caller could not already read
  is returned. Docs only. Verdict **PASS**.

- **1.25** (2026-10-26) — **re-verified against `2338c31`**, the squash commit
  of #795, clearing one acknowledgement, in the independent pass over IMAP/SMTP
  1.79 (B1-25), by a session that wrote neither #794 nor 1.79. Under
  `Code paths` the delta since `f8d07ff` is one line of #794 in
  `DraftController.saveDraft`: `saveDraftAsync` is no longer handed the request
  body, and takes the content `acceptDraftSave` holds instead. The endpoint, its
  path and query parameters, the `DraftRequest` validation of A1, the 202 body
  and the security chain are as before, and `DraftControllerTest` passes (run).
  The content of an accepted save now waits in `WaitingDraftSaves` past the
  request, as the async task held it before, now only the newest waiting save's
  of each draft; what a caller with the key keeps that way is A1's residual,
  whose actor is out of scope. Docs only. Verdict **PASS**.

- **1.24** (2026-10-26) — **the independent pass over #784: A7's fix
  confirmed, re-verified against `f8d07ff`**, the squash commit of #784,
  clearing three acknowledgements, by Claude Opus 5.5, a session that wrote
  neither #784 nor 1.23. The pass was held to the rule of
  [AUDIT_GUIDE.md](AUDIT_GUIDE.md) §5, stated before it began: a claim of 1.23
  false at the code, or a confidentiality finding (a token or address the dump
  keeps that `redact.rs` replaces, or the reverse), blocks the record; a slow
  but linear shape, or one of the misses §5 already lists, is recorded and not
  chased. Under `Code paths` the delta since `8e00d4e` is #780, which 1.22
  confirmed, the `application.properties` key of #781, which no claim here
  reads, and #784. Confirmed with the pass's own probes: the hand scan writes
  what the pattern of `d43358f` wrote on 9,749,385 lines of three exhaustive
  enumerations, and what `redact.rs` writes on 4,611,110 lines, byte for byte
  and count for count; five neutralizations each changed that output; 43
  hostile shapes of a million characters took 17 to 206 ms with `redact.rs`'s
  output, and 20 of them grew linearly to eight million; and A7's test fails on
  `d43358f` (seen).
  No claim about what the code at `f8d07ff` does is false, and nothing reaches
  confidentiality. Three statements are corrected rather than the fix reopened,
  as IMAP/SMTP 1.78 did: the `Applies to` row did not say that `v0.1.0` lacks
  A7's fix too; A7's residual said the shapes left in `TOKENS` fail within a
  few characters, which `Bearer` or an OAuth name before a long run of
  whitespace does not (linear all the same, a million spaces in 0.17 s; the
  same words in the comment above `TOKENS` wait for the next change to the
  file); and `CHANGELOG.md` said a million `-eyJ` did not finish in half an
  hour, where `d43358f` took seven minutes on a quiet machine. Recorded as a gap
  in the tests, not the code: with the vectors of `f8d07ff` the test passed on
  four of seven neutralizations of the scan and the merge (the length of the
  first two parts, both orders in which the two searches meet), so four vectors
  are added, with which it fails on all seven (seen). The verdict, the header,
  A7 and the threat model's change log follow. Verdict:
  **PASS**, A4 to A7 fixed and confirmed.
- **1.23** (2026-10-26) — **A7 fixed** (#784) by Claude Opus 5.5, anchor
  unchanged at `8e00d4e` (the drift is acknowledged in the ledger). The JSON web
  token shape left the dump's token pattern and is scanned by hand, once a run of
  `[\w-]`, its matches merged with the pattern's by where they start; `redact.rs`
  is unchanged. Measured: the dump's output is that of `d43358f` and of
  `redact.rs` on 1,500,000 random lines, and the million `-eyJ` takes 86 ms where
  `d43358f` had not finished after 28 minutes. The verdict, the intro, §5 and the
  threat model's row follow. The independent pass over 1.23 is to come. Verdict:
  **PASS**, A4 to A7 fixed.
- **1.22** (2026-10-25) — **the independent pass over #780**, by Claude Opus 5.5,
  a session that wrote neither #780 nor 1.21; **anchor unchanged at
  `8e00d4e`**, because a claim of 1.21 did not hold. The pass was held to the
  rule of [AUDIT_GUIDE.md](AUDIT_GUIDE.md) §5, stated before it began: a claim
  of 1.21 false at the code, or a confidentiality finding (an address or token
  one redactor keeps and the other replaces, or that both keep against what §5
  says), blocks the record; a slow but linear shape, or one of the misses §5
  already lists, is recorded and not chased. Confirmed, measured at `d43358f`
  with the session's own probes: the two redactors write identical output and
  counts over 1,000,000 random lines with characters outside the Basic
  Multilingual Plane (19,411 differ at `8e00d4e`), the lines where the dump now
  masks fewer addresses are misses §5 lists or a token replaced in their place,
  the vectors fail on `8e00d4e` as 1.21 says and pass on both redactors at
  `d43358f`, A5's shapes take linear time, and A6's overflow is gone. Not
  confirmed: that every line takes time in proportion to it. **A7 (Low)**
  found: the JWT shape of the dump's token pattern takes quadratic time on a
  long run of `-eyJ` (160,000 characters 9 s), at `8e00d4e` and in `v0.1.0` too;
  recorded and not chased, and whether to fix or accept it is the owner's
  decision. The claims of linear time on any line are corrected to the shapes
  they hold for. §5 lists one more miss, a token after whitespace outside
  ASCII, which both redactors keep on purpose and `log-scan.mjs` still reports.
  The verdict, the intro, §5, A4, A5 and A6 follow, and the threat model's row
  for the hostile log line and `CHANGELOG.md`'s entry for #780 are corrected.
  Verdict: **PASS**, A4, A5 and A6 fixed and confirmed, A7 open.
- **1.21** (2026-10-25) — **A4 outside the Basic Multilingual Plane, A5 and A6
  fixed** by Claude Opus 5.5, anchor unchanged at `8e00d4e` (the drift is
  acknowledged in the ledger). Both redactors read a line by character:
  `DiagnosticLogRedactor` scans for an address by hand and its token pattern no
  longer uses `\b`, `redact.rs` drops the mark walk to match, and `LogMasker`
  keeps a character outside the plane whole. A6, a stack overflow on a domain of
  many labels that failed the dump, was found while fixing A5. Measured:
  identical output over 750,000 random lines with characters outside the plane
  (646 differ at `8e00d4e`), and every hostile shape tried, a million
  characters long, under 0.3 s. The verdict, the intro, §5 and A4's residual
  follow. The independent pass over 1.21 is to come. Verdict: **PASS**, A4, A5
  and A6 fixed.
- **1.20** (2026-10-25) — **re-verified against `8e00d4e`**, every claim, by a
  session that wrote none of the delta it read, clearing the eight
  acknowledgements recorded since 2026-10-12 at the ledger's cap. The delta
  since `2d07187` was read as one change: #708, #713, #721, #736, #745, #747,
  #763 and #776, which the 1.20 method names one by one. The pass was held to
  the rule of [AUDIT_GUIDE.md](AUDIT_GUIDE.md) §5 (#777), stated before it
  began: a claim false at the audited commit, or a confidentiality or
  integrity finding, blocks the record; an availability finding within the
  boundary, or an observation on code the delta did not touch, is recorded and
  not chased. **No finding.** The four enumeration commands give 18, 5, 12 and
  4, and §3's three commands 0 throw sites, 5 sites in 3 services and 1 file,
  as at 1.15. Static only: nothing was built, run or probed, and the tests
  cited passed in CI on `main` at `8e00d4e`. Four claims were false at the
  audited commit, each corrected here: §3's list of mail failure causes had no
  cause for SMTP AUTH turned off (#763, which its acknowledgement left to this
  re-verification); §3 said an account's stored fallback text names the
  exception's class, which since 1.9 has held for the sync only; §5 said the
  dropped client error reports are counted once the minute ends, where since
  1.15 the first report after it writes the count; and `Applies to` and §3
  described the draft `v0.1.0` tag, where the published one is `0d84ec6`,
  which under `Code paths` predates #763 and #776. Added: the bare `historyId`
  of #747 in §1, #745's refusal to download a body among §3's keyed errors, the
  crash guard's last error of #740 in §3, and in A1 the empty attachment of
  #776 and the client's 50-attachment check of #774. Verdict unchanged:
  **PASS**, A1 fixed with its residual accepted, A4 confirmed for text in the
  Basic Multilingual Plane, A5 accepted.
- **1.19** (2026-10-12) — **the independent pass over #705** (#708), by an agent
  separate from the session that wrote #705, which records it; **anchor moved
  to `2d07187`**, the delta since `66a0377` being #705's `redact.rs`.
  Confirmed: on 1,500,000 lines with no character outside the Basic
  Multilingual Plane the two redactors write the same output and counts, the
  misses of §5 are shared, and the 1.17 mechanism claims and both ledger notes
  hold. Not confirmed, each corrected under A4: a character outside the Basic
  Multilingual Plane changes more than the mask; no build ran the Rust tests;
  eight changes to 1.18's mechanisms passed the vectors. By the owner's decision
  of 2026-10-12 the last two are closed here: the vectors pin those mechanisms,
  the token thresholds, an OAuth name and the key's order and count, each
  vector carries its counts, and the Tauri (Rust) job runs the Rust half. The
  first is accepted for 0.1.0. **A5 (Low)** found and accepted: the dump's
  redactor takes quadratic time on a long run of combining marks. The intro
  and §5 say both. Verdict: **PASS**, A4 fixed, A5 accepted.
- **1.18** (2026-10-12) — **A4 fixed again** (#705) by the session that ran the 1.17
  pass, anchor unchanged at `66a0377` (the drift is acknowledged in the
  ledger): `redact.rs` does Java's lookbehind, lookahead and backtracking by
  hand and spells out Java's ASCII `\w`, `\b` and `\s`, and
  `backend/src/test/resources/diagnostic/redaction-vectors.json` runs in
  `DiagnosticLogRedactorTest` and in `redact::tests`, so the two redactors are
  held to the same output by a build rather than by hand. Measured: identical
  output over the 1.17 corpus and two more from other seeds, and all thirteen
  neutralizations of the new code fail a test. §5 and A4's residual name the two
  shapes 1.17 found both redactors miss; the intro names the vectors among the
  dynamic cover. The independent pass over 1.18 is to come. Verdict: **PASS**,
  A4 fixed.
- **1.17** (2026-10-12) — **the independent pass over A4's fix (#704)** (#705), by a
  session that wrote neither #701 nor #704; **anchor moved to `66a0377`**, the
  delta since `5def679` being #704 alone. The mechanism holds: every line goes
  through `redact.rs`, `.gz` files are unpacked, the key comes from
  `session.json` above `logs/`, the newest lines survive the budget. "The same
  rules as `DiagnosticLogRedactor`" does not: run over the same 50,054 lines,
  the two wrote different output for 6,504, three causes recorded under A4
  (an address that runs on, where a match may start, ASCII against Unicode
  token classes), and two of thirteen neutralizations went unnoticed by the
  tests. **A4 reopened (Low)**. Verdict: **PASS for the HTTP API, A4 (Low)
  open**.
- **1.16** (2026-10-12) — **A4 fixed** (#704) by the author of #701, anchor
  unchanged at `5def679` (the drift is acknowledged in the ledger): the Save
  logs ZIP now passes every line through `redact.rs`, a Rust port of
  `DiagnosticLogRedactor`, unpacks rotated `.gz` files and keeps a file's
  newest lines when it is over the budget. `frontend/src-tauri/src/redact.rs`
  joins `Code paths`. The independent pass over the fix is to come. Verdict:
  **PASS**, A4 fixed.
- **1.15** (2026-10-12) — **re-verified against `5def679`**, every claim, by an
  agent that is not the author of #700 or #701, clearing the eight
  acknowledgements recorded since 2026-10-05 at the ledger's cap. The delta
  since `55f4afa` was read as one change: the attachment lookup of B1-12
  (#630, #634), a `SecurityConfig` javadoc (#636), the draft save keeping its
  typed recipients before the 202 (#641), two keys in `application.properties`
  (#650, #695), the PBKDF2 iteration count as a constant (#698), and #700,
  which made the dump a support bundle carrying the logs and added
  `POST /api/internal/client-errors`. The four enumeration commands give 18, 5,
  12 and 4 — client-errors is the one more controller, internal and `@Hidden`,
  than at 1.14 — and §3's three commands the same as before (0 throw sites, 5
  sites in 3 services, 1 file). Static only: nothing was built, run or probed,
  and the tests cited passed in CI on `main` at `5def679`. Rewritten against
  #700: §1 names client-errors behind the key and among the `@Hidden` hooks,
  and says that rests on the static trace; §2 counts it with client-boot among
  the controllers that bound their DTO in the service; §5 describes the bundle
  entry by entry, the owner's decision of 2026-10-12 on what it may carry, the
  redactor as a safety net and what it does not catch, what the privacy IT does
  and does not show, and the bounds on a client error report; A1's residual
  names the two diagnostic POSTs; A2 and A3 are marked superseded by that
  decision, their history kept; §7's runtime-paths note says the logs carry
  absolute paths, and a new note says the JSON entries are not redacted. §5
  also described the privacy IT syncing three user folders, one named
  `Newsletters`; since #700 it syncs `INBOX` and one. **A4 (Low, open)**
  found: the shell's Save logs ZIP of #701 carries the logs without the
  redaction (§6), and `frontend/src-tauri/src/logs.rs` joins `Code paths`.
  Verdict: **PASS, with A4 (Low) open**.
- **1.14** (2026-10-05) — **re-verified against `55f4afa`**, every claim, by
  an agent other than the author of 1.9–1.13, clearing the eight
  acknowledgements recorded since 2026-09-27 at the ledger's cap (#628). The
  delta since `55fdd1b` was read as one change: whole-name folder roles (#580),
  the statuses of requests Spring MVC rejects (#581), validated attachment part
  paths (#582) and the content lookup of B1-12 (#592), the cause codes and
  message keys of 1.9–1.11 (#599, #607, #608), and B2-1's fix (#623). The four
  enumeration commands give the same numbers (17, 4, 12, 3), and §3's three
  commands the same (0 throw sites, 5 sites in 3 services, 1 file). **B2-1's
  fix confirmed**, measured with a throwaway sign-in through the real chain,
  over HTTP as well as MockMvc (§1): its session is refused with 403 on every
  path outside the allow-list tried, `/success` ends it, and the key, the SSE
  stream, the internal endpoints and the CORS preflight work as before.
  Corrected, each true at the old anchor and superseded since: §4 still
  described the part path as ending in a 500 or a folder's 404, where since
  #582 a malformed path is a 400 before the facade and a missing part a 404
  naming the attachment (measured through the async dispatch); §7's note on
  framework errors reaching the catch-all, closed by #581, which §3 now
  describes; §5 and A3's regression test named a role-keyword folder detected
  as `NEWSLETTERS`, which #580 made a user folder, so the IT now uses a folder
  named exactly `Newsletters`; and the method statement said nothing tests the
  wrong-key 401 or the `DraftRequest` caps, which #583 covers (A1 gains its
  tests). Added: the 1.14 method, the 403 in §1, and the CORS header on that
  403 (§7). Verdict unchanged: **PASS**.
- **1.13** (2026-10-05) — **B2-1 fixed** (recorded in
  [OAUTH_AUDIT.md](OAUTH_AUDIT.md) 1.4): the default-deny requires the
  authority `ApiKeyFilter` grants instead of any authentication, so the
  session an OAuth sign-in leaves no longer passes it; §1 and §7 follow, and
  the verdict no longer points to an open finding. Under this audit's paths
  `core/security/ApiKeyFilter.java` and `core/config/SecurityConfig.java`
  change; anchor unchanged at `55fdd1b`, the drift acknowledged in
  `docs/audit-freshness.json`.
- **1.12** (2026-10-04) — **§1 and §7 corrected** after the OAuth audit's
  re-verification found B2-1 (High, open) (#621): the session an OAuth
  sign-in leaves in the system browser satisfies the default-deny without
  the key. §1 said a request without the header is unauthenticated, and §7
  called the CORS list unexploitable because API auth is a header, not a
  cookie; neither holds for a request carrying that session. The finding is
  recorded once, in [OAUTH_AUDIT.md](OAUTH_AUDIT.md) §3, and the verdict
  points to it. No code under this audit's paths changed; anchor unchanged
  at `55fdd1b`.

- **1.11** (2026-10-03) — **every not-found and validation error names a key
  of its own** (#608). The message-only constructors of
  `ResourceNotFoundException` and `ValidationException` are removed, and the
  sites that used them name a key: a missing message, draft, conversation,
  folder or contact address, a message gone from the server, the OAuth
  callback outside a login flow, and the drafts page size (§3). The listing
  command 1.10 added is gone with them; it also counted keyed multi-line
  calls. Verdict unchanged; drift acknowledged, anchor unchanged at
  `55fdd1b`.

- **1.10** (2026-10-03) — **the mail layer's own English sentences kept out
  of responses** (#607). A mail exception without a cause carries a message
  key of its own or the unexpected cause, and the constructors that passed the
  app's English sentence as `{0}` are removed; `ResourceNotFoundException` and
  `ValidationException` still pass one, with the command that lists them (§3).
  Verdict unchanged; drift acknowledged, anchor unchanged at `55fdd1b`.

- **1.9** (2026-09-28) — **exception text kept out of responses** (#599).
  The mail layer and an account's last error carry a `MailFailureCause`,
  rendered in the reader's language, instead of a caught exception's text,
  which goes to the log only; the health endpoint shows statuses without
  details; the attachment temp-file race no longer reports its path (§3). §7's
  note says it held until 1.9. Verdict unchanged; drift acknowledged, anchor
  unchanged at `55fdd1b`.

- **1.8** (2026-09-27) — **re-verified against `55fdd1b`**, every claim,
  after the independent pass that [AUDIT_GUIDE.md](AUDIT_GUIDE.md) §5 requires
  found 1.7 wrong. 1.7 went into the verdict index and the threat model in the
  commit that wrote it; the pass, run afterwards, found four things. §3's "no
  exception message ... reaches the client" never held: mail-layer errors carry
  the underlying exception's text into `detail`. 1.7's new sentence,
  "`application.properties` is the only configuration file the jar carries",
  held only from #574 (`77abf9b`), not at the anchor `6365fae` 1.7 kept, and
  overstated twice: the jar carries other resources too, and configuration
  outside the jar can still loosen the error settings. The 1.7 entry below
  names two of the four error settings the dev profile set (it also set
  `include-exception=true` and `include-binding-errors=on_param`), calls a
  standalone `mvn spring-boot:run` its only documented use when the file's own
  header also offered `-Dspring.profiles.active=dev` on any run, and says no
  code under this audit's paths changed, which held for the diff of #574 only.
  And `Code paths` left out what §1, §3 and §4 rest on, which is why
  `check:audits` did not see #574. A first draft of 1.8 fixed those, found
  three more stale claims while re-verifying (§1 called the diagnostic dump
  documented in OpenAPI, which `springdoc.paths-to-exclude=/api/internal/**`
  has prevented since the initial import; §4 said a non-numeric MIME path
  segment ends in 4xx, and it ends in 500; §5 listed the dump's contents as a
  closed list that was not), and went to a second independent pass, which did
  not accept it either. It found a second path for exception text, an
  account's last error, through which SQL can reach the client (§3). It found
  **A2**: the client-boot route put a user-named folder into the dump (§6,
  fixed in #577). It found that the widened `Code paths` still saw only the
  files they name, so a profile file added or removed beside
  `application.properties` — the case of #574 — would still go unseen (the
  method statement now says what is knowingly left out, and §3 regenerates
  those lists), and
  that `Applies to V0.1.0` clashed with a draft tag that predates #574. It also
  found §1's keyless surface incomplete (Spring Security's own `/login`,
  `/logout` and stylesheet), the method statement's dynamic cover overstated,
  draft-send counted among A1's JSON-body endpoints, two endpoints missing from
  the bare-`stableId` list, both Tauri origins called the packaged one, and the
  scope paragraph still naming no audit for Boundary 1. A third pass over the
  result found **A3**: role detection also reads a role from a folder's own
  name, so a folder the user named "Newsletter ..." kept that name in the
  dump's folder lists (§6, fixed in #578). It found a third path for exception
  text, the health endpoint's details (§3), and the list of what `Code paths`
  leaves out still incomplete, which is why that list now goes section by
  section and the paths gain `AccountMapper`, `LogMasker` and the client half
  of A2. Smaller corrections from it: the CORS preflight among the keyless
  paths, the dynamic cover restated, the error page's third default
  (`include-path`), the bulk contact endpoints' own messages, A1's residual
  (the address and threading fields are unbounded, and the cap is 70 MiB),
  and, in the threat model, the B3 **S**, **T**, **I** and **D** rows. All of
  it is fixed here; the **S** row, which said the key filter rejects a request
  without the key, now says the default-deny refuses any request outside the
  public paths without the right key. The header gains the `Auditor` row §2 of
  the guide requires. The four enumeration commands give the same numbers (17,
  4, 12, 3); three new ones regenerate §3's lists. The statuses in §4 and §7
  come from throwaway MockMvc and HTTP probes that are not in the tree. A fourth
  independent pass accepted the result, reproducing the runtime claims and the
  regression tests' failures against the unfixed code; its minor corrections
  are applied here (preflights on any path, the wrong-key 401 only where the
  key filter is reached, an attachment race's temp path in §3, what the privacy
  IT does and does not cover, and more of what `Code paths` leaves out). The
  new anchor clears the acknowledgements recorded since 1.6. The verdict is
  unchanged: **PASS**.
- **1.7** (2026-09-26) — §3 corrected, anchor unchanged. It said the dev-only
  `application-dev.properties` override "never ships", and it did: the file sat
  in `src/main/resources`, so every jar carried it as
  `BOOT-INF/classes/application-dev.properties`, checked in the sidecar built
  from the 2026-09-23 candidate. It was inactive unless the `dev` profile was
  switched on, which the sidecar never does, but switching it on (for instance
  with `SPRING_PROFILES_ACTIVE=dev` in the environment) would have loosened the
  two settings this section rests on (`include-message=always`,
  `include-stacktrace=on_param`) and turned on DEBUG and SQL logging. Its only documented use
  was a standalone `mvn spring-boot:run`, which is not part of any workflow, so
  #574 deleted it rather than exclude it from the jar; `application.properties`
  is now the only configuration file there is. No code under this audit's paths
  changed, and the verdict is unchanged: **PASS**.
- **1.6** (2026-09-19) — **re-verified against `6365fae`**, which clears the
  acknowledgement run in [audit-freshness.json](audit-freshness.json) at 6 of 8
  rather than letting it reach the cap. Every claim was re-checked against the
  code, not only the paths that had drifted; the four enumeration commands were
  re-run and all four numbers are unchanged (17 controllers, 4 internal, 12
  `@Validated`, 3 `@Hidden`), as are §1 authentication, §2 every named bound,
  §3, §4, §5 and the A1 fix and its residual. Two claims had gone stale, and
  both are the kind an acknowledgement is bad at catching, because each one
  reads a diff for whether a verdict moves rather than for whether the prose is
  still true. §1 said the contact endpoints were "still rooted under
  `{accountId}`" and returned 404 for a foreign id; #265 made the address book
  app-wide, so they sit at `/api/v1/contacts` with a bare `contactId` and there
  is no foreign id to probe — the acknowledgement of 2026-08-08 correctly
  judged that authorization is path-independent and therefore that no verdict
  moved, which is why the sentence describing the paths survived anyway. §7
  still accepted the OS username travelling in `runtime.json`, which #518 had
  already closed and §5 had already been updated for. The verdict is unchanged:
  **PASS**.
- **1.5** (2026-09-17) — §5 revised, anchor unchanged (the drift in
  `core/diagnostic` is acknowledged in `audit-freshness.json`). The dump used to
  carry the names of folders the user created and, through the data paths, the
  Windows account name; neither was on the list above, which was written from
  the fields rather than from their values. Both are gone now, and §5 names
  the integration test that checks the claim on real data. The verdict is
  unchanged.
- **1.4** (2026-08-08) — enumeration re-counted against `d45e253`; no verdict
  or mitigation changes. The controller surface grew after v1.3 without the
  audit noticing: `ContactLabelController` (#230) and
  `CorrespondentInternalController` (#232) landed, so **17** controllers
  (13 public + **4** `/api/internal`), **12** `@Validated` (the same five
  without it, unchanged), and **three** `@Hidden` support hooks. This is the
  exact failure mode [AUDIT_GUIDE.md](AUDIT_GUIDE.md) §3 rule 1 exists to
  prevent — a bare number with no way to regenerate it — so §"Method" now
  carries the commands, and they use `@RestController\b` because
  `@RestControllerAdvice` otherwise counts as an 18th. §2 also names the
  bounds on the two new surfaces (label assignment, compose autocomplete).
- **1.3** (2026-07-09) — added the audited-commit header row (`d55b753`,
  claims re-verified during the truing pass); boundary-coverage paragraph now
  points at the new B2/B5 focused audits and the audit map in AUDIT_GUIDE.md.
- **1.2** (2026-07-09) — corrected the boundary-coverage claim: Boundaries 2
  (OAuth) and 5 (crypto/filesystem) do **not** have dedicated audit documents
  (the previous wording said they "each have their own audit pass"); their
  coverage lives in the threat-model STRIDE rows and hardening records. No
  change to any Boundary 3 verdict.
- **1.1** (2026-07-09) — corrected the controller enumeration (15 total: 12
  public + 3 `/api/internal`, previously misstated as 12) and the `@Validated`
  claim (10 of 15 carry it; the five without have no constrained parameters).
  No change to any verdict.
- **1.0** (2026-07-09) — initial audit.

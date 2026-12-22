# VoxRox Mail — OAuth Handshake Audit

|                    |                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                             |
| ------------------ | ----------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| **Version**        | 1.13                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                        |
| **Date**           | 2026-12-22                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                  |
| **Applies to**     | VoxRox Mail at the audited commit. The published `v0.2.2` (`1fae3172`) lacks only #1181 under `Code paths`: its `account_create` event still carries the provider's user id (§2). The published `v0.2.1` (`2ee6265`) lacks #1028, #1029 and #1181: beside that, a `/success` rejection still answers the system browser with the problem document 1.10's change log describes, and the failure page keeps its earlier words; every other claim holds for it, §1's Spring Security reading at 7.1.2, the version it resolves                                                                                                                                                                                                                                 |
| **Audited commit** | `35c76331`, the squash commit of #1181 on `main` (the delta since `4f179326`, #1181 alone, verified 2026-12-22, clearing one acknowledgement); 1.11 and 1.12: `4f179326`, the squash commit of #1048, whose last change under `Code paths` is #1029 (every claim re-verified 2026-11-29, clearing four acknowledgements; 1.8 to 1.10: `0ea4017`, every claim re-verified 2026-11-09, clearing four acknowledgements; 1.5 to 1.7: `55f4afa`, the delta since `64633fe`, B2-1's fix, verified 2026-10-05; 1.3: `64633fe`, every claim re-verified 2026-10-04; 1.1 and 1.2: `cad05cb`, recorded pre-squash as `5799e8b`; 1.0 baseline: `d55b753`)                                                                                                              |
| **Code paths**     | `backend/src/main/java/org/voxrox/mailbackend/feature/auth`, `backend/src/main/java/org/voxrox/mailbackend/core/config/SecurityConfig.java`, `backend/src/main/java/org/voxrox/mailbackend/core/config/OAuth2CompletedStateTracker.java`, `backend/src/main/java/org/voxrox/mailbackend/feature/account/service/ExternalProviderLoginService.java`, `backend/src/main/resources/static`                                                                                                                                                                                                                                                                                                                                                                     |
| **Auditor**        | Claude (Fable 5) + owner review; 1.3 re-verified by Claude Opus 5.5; 1.5 the verification pass over B2-1's fix, by Claude Opus 5.5, a separate agent from the author of 1.4; 1.8 re-verified by Claude Opus 5.5, a session that wrote none of the delta it read (#636, #640, #679, #763); 1.9 the test cover #883 asked for, by Claude Opus 5.5; 1.10 the failure page after the filter (#1029), by Claude Opus 5.5, its author, the drift acknowledged rather than re-verified; 1.11 re-verified by Claude Opus 5.5, a session that wrote none of the delta it read (#917, #942, #1028, #1029); 1.12 the user id left out of the audit log, by the session that wrote #1181; 1.13 its independent pass by Claude Opus 5.6, a session that wrote none of it |
| **Subsystem**      | OAuth handshake — Boundary 2 of [SECURITY_THREAT_MODEL.md](../SECURITY_THREAT_MODEL.md)                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                     |
| **Verdict**        | **Security: PASS** — **B2-1** (High) **fixed** 2026-10-05 and confirmed by the independent verification pass of AUDIT_GUIDE §5 (1.5): the session an OAuth sign-in leaves in the system browser passed the sidecar API's default-deny without the `X-API-KEY`; the API now requires the key's own authority, and `/success` ends the session (§3). Every claim re-verified at 1.11 against `4f179326`, the failure page after the filter (#1029) included (§1), and the change since, #1181, at 1.13 against `35c76331` (§2); 1.8 corrected the claim naming the source of Google's PKCE.                                                                                                                                                                   |

Focused verification audit of the boundary **"OAuth provider ↔ system browser ↔
sidecar"**: every mitigation claimed by the Boundary 2 STRIDE rows was traced to
its code path, plus a data-flow check of the refresh token from callback to
disk. Narrower in scope than the full B3/B4 audits — see
[AUDIT_GUIDE.md](AUDIT_GUIDE.md) for the method tiers.

**Method (1.3).** Static trace of every claim below against `64633fe`: each
file under `Code paths` read in full (`git ls-files` on the pathspec lists
them), and the whole delta since the previous anchor
(`git diff cad05cb 64633fe -- <Code paths>`) read as one change rather than as
the eight acknowledgements it had been recorded in. The Spring Security
behaviour §1 relies on was read from the 7.1.1 jar the build resolves
(`DefaultOAuth2AuthorizationRequestResolver`, `CommonOAuth2Provider`). Dynamic
cover is limited to the claims these tests exercise: `SecurityConfigTest` (the
failure redirect and its encoding, the completed-state gate, PKCE on the
confidential Google client), `OAuth2CompletedStateTrackerTest`,
`OAuth2LoginServiceTest` (the four guards and the scope-less token),
`ExternalProviderLoginServiceTest`, `OAuth2CallbackControllerTest`, and the
Google and Microsoft token-service tests (a permanent refresh rejection marks
`requires_reauth`). B2-1 was confirmed by a throwaway probe, not committed: a
`@SpringBootTest` driving the real filter chain through
`/oauth2/authorization/google`, `/login/oauth2/code/google` and
`/api/v1/auth/oauth2/success` against WireMock token and user-info endpoints
(`openid` dropped from the requested scopes, so no id_token has to be signed),
then calling the API with the session that flow left (§3). Since 1.4 that
probe is committed as `OAuth2SignInSessionTest`. Not done: a sign-in
against a real provider; a real browser — which cookie a browser sends from
which origin is reasoned from the browsers' documented defaults in §3, not
measured; and the provider consoles (redirect-URI registrations, consent-screen
status), which no file in the repository can show.

**Method (1.8).** The same trace against `0ea4017`: every file under
`Code paths` re-read, and the delta since `55f4afa` (#636, #640, #679, #763)
read as one change rather than as its four acknowledgements. The Spring
Security behaviour is read from the 7.1.2 jar the build now resolves, compared
with 7.1.0 and 7.1.1. Re-run rather than read: the tests named above, with
`ApiKeyFilterTest`, `OAuth2SignInSessionTest` and `AccountRepositoryIT`, pass
with none skipped. Then each mitigation was reverted on its own and the suite
watched: `anyRequest().authenticated()` in place of the key's authority fails
`OAuth2SignInSessionTest` with 200 where 403 is expected, a `/success` that
leaves the session valid fails it too, and widening the benign-callback gate
from `&&` to `||` fails three `SecurityConfigTest` cases. That closes the
regression test's unreproduced failure 1.5 left on the author's run (§3).
Removing the PKCE customizer failed nothing, which is what led to the §1
correction: the real Google authorization redirect, driven through the filter
chain without it, still carried `code_challenge_method=S256`.

**Test cover (1.9).** A PIT sweep over `Code paths` on 2026-11-09 (#883) found
mutants no test killed where the code backs a claim here or in the threat
model: the identity a new account is bound to (§2, §4), the 400/401 line of a
refresh rejection (§2), the audit entries (§2, the Boundary 2 **R** row), the
invalidation and the clearing of the last error after a re-login (§2), and
the target of the `/start` redirect (§1). Each now has a test. The two the
issue named were reverted by hand and the tests watched: without
`setExternalId` the second sign-in of the same identity fails in
`ExternalProviderLoginServiceIT` with `AccountAlreadyExistsException`, and with
every 4xx treated as permanent the 403 and 429 cases of `GoogleTokenServiceTest`
fail, and nothing else does. Re-run with the new tests, the sweep kills every
mutant behind a claim but the token-cache invalidation §2 explains. What still
survives backs no claim: the metrics calls, the scope log line, the refresh
client's read timeout, a string `expires_in`, Microsoft's display name, the
boundaries of the default account name, and `setActive(true)` on a new
account, whose field already defaults to true. The sweep needs `mvn clean`
first: a class glob also matches the `__BeanDefinitions` classes an AOT build
leaves in `target/`, and PIT then fails writing their report.

**Method (1.11).** The delta since `0ea4017`
(`git diff 0ea4017 4f179326 -- <Code paths>`) read as one change rather than as
the four acknowledgements it had been recorded in: the address as the argument
of the sign-in-again error (#917), one lambda parameter renamed to `_` (#942),
the failure page's words (#1028), and the failure page after the filter
(#1029), whose 1.10 entry its author wrote. The `SecurityConfig` javadoc and
comment #882 corrected, and one comment of #906, are comment only and were
read against §1. `OAuth2CallbackController`, `auth-failed.html` and the
`getAccessToken` path of `OAuth2TokenService` were read in full at
`4f179326`, together with what the controller's map is keyed by: the message
keys of the four guards in `OAuth2LoginService`, of
`AccountAlreadyExistsException` and of the controller's own two checks, and
the message each of them writes for the log. The rest of `Code paths`,
byte-identical to `0ea4017` apart from those comments, was checked claim by
claim. The build now resolves Spring Security 7.2.0 (Spring Boot 4.2.0,
#1011), outside `Code paths` by the rule in [DECISIONS.md](DECISIONS.md), so
§1's PKCE reading was repeated on its bytecode: `ClientSettings.Builder` sets
`requireProofKey` to true, `DefaultOAuth2AuthorizationRequestResolver` applies
PKCE for `client-authentication-method=none` or that setting, and neither
`CommonOAuth2Provider` nor Spring Boot 4.2.0's `OAuth2ClientPropertiesMapper`
touches client settings. Re-run at `4f179326` and passing with none skipped:
the tests the 1.3 method names, with `ApiKeyFilterTest`,
`OAuth2SignInSessionTest`, `AccountRepositoryIT` and
`ExternalProviderLoginServiceIT`. Then two mutations, each reverted after its
run. With the catch in `/success` rethrowing, which is the controller before
#1029 apart from its log line, the nine rejection cases of
`OAuth2CallbackControllerTest` and both failure-page cases of
`OAuth2SignInSessionTest` fail, and nothing else in those suites does;
dropping #917's argument in the same run fails `GoogleTokenServiceTest`'s
missing-refresh-token case alone. With one message key of the map renamed
(`error.mail.oauth2ScopeNotGranted`), exactly the three tests that reach
`missing_scope` fail. The failure page's script was read, not run: no test
executes it. The pass was held to the default rule of
[AUDIT_GUIDE.md](AUDIT_GUIDE.md) §5, which its brief did not replace: a claim
false at the audited commit, or a finding that reaches confidentiality or
integrity, blocks the record; an availability-only finding, or an observation
on code the delta did not touch, is recorded and not chased. Not done, as at
1.3: a sign-in against a real provider, a real browser, and the provider
consoles.

`Code paths` knowingly leaves out what the sections cite but which changes for
other reasons: `backend/src/main/resources/application.properties` (the
registrations and scopes of §1; it is in B3's `Code paths`, so a change there
trips that gate), `AccountCredentialService` and `CryptoService` (the at-rest
path, Boundary 5), `ApiKeyFilter` (Boundary 3) and the client's
`frontend/src/lib/api/googleAuth.ts`.

## 1. Authorization flow (confirmed, two claims corrected)

- **PKCE (S256) for both providers, twice over (corrected in 1.8).** Spring
  Security 7.1 and 7.2 add PKCE to a registration whose
  `client-authentication-method` is `none` or whose `requireProofKey` client
  setting is on, and that setting defaults to on (`ClientSettings.Builder`, the
  same in 7.1.0, 7.1.1 and 7.1.2, and in 7.2.0, which the build resolves since
  Spring Boot 4.2.0, #1011, read in 1.11). Nothing here turns it off: neither
  `application.properties`, nor Spring Boot's property mapper, nor the `google`
  template of `CommonOAuth2Provider` sets client settings. So both
  registrations get PKCE from Spring itself, the confidential Google client
  (`client_secret_basic`, Spring's default for the `google` registration)
  included.
  [SecurityConfig.pkceAuthorizationRequestResolver](../backend/src/main/java/org/voxrox/mailbackend/core/config/SecurityConfig.java)
  also installs `OAuth2AuthorizationRequestCustomizers.withPkce()` as the
  resolver's customizer, which runs on every authorization request whatever the
  setting, so the Google flow keeps `code_challenge_method=S256` if that default
  changes or a registration turns it off (OAuth 2.1 / Security BCP posture).
  1.3 said Spring's default reached the public Microsoft client only and the
  customizer was what gave Google PKCE; the default was already on at 7.1.1.
  Since 1.8 `SecurityConfigTest` pins the customizer with a confidential
  registration that sets `requireProofKey(false)`, and removing `withPkce()`
  fails it (run and seen); before, it passed without the customizer.
  Microsoft is a public client — no secret exists for it anywhere: not in
  `application.properties`, and `backend/scripts/package-sidecar-windows.ps1`
  maps only its client id into the build.
- **State handling.** Spring's standard `state` nonce protects the callback.
  The custom failure handler treats `authorization_request_not_found` as benign
  **only** when the callback's `state` names a login already completed
  (`OAuth2CompletedStateTracker`, a bounded set filled by the success handler) —
  a deliberately narrow gate: every genuine failure (expired code, denied
  consent, unknown state) still fails, and a different account's failure is
  never mistaken for success.
- **Failure hygiene (corrected).** The failure handler logs at WARN, server-side
  only, the error code, the error description, the exception's type and its
  message, and redirects to the static `auth-failed.html?reason=<code>` with the
  code URL-encoded. The code is the `OAuth2Error` code — Spring's own, or the
  `error` parameter a provider put on the callback; the description never
  reaches the redirect. The page writes the reason with `textContent`, so even
  an unexpected value is shown as text and never parsed as markup. 1.2 named
  the code and description only and said nothing of how the page renders it.
  A rejection **after** the filter does not pass through this handler, and
  since 1.10 it ends on the same page (corrected). `/success` catches whatever
  the four login guards, the persistence (an address another sign-in owns,
  `AccountAlreadyExistsException`, §4) and its own two checks throw, and
  redirects to `auth-failed.html?reason=<code>`, the code taken from a fixed
  list by the rejection's message key: `missing_email`, `missing_external_id`,
  `missing_refresh_token`, `missing_scope`, `account_already_exists`,
  `login_not_completed`, and `login_failed` for anything else, an exception
  with no key or no exception of this app included. So neither an exception's
  text nor the sentence of its message key reaches the URL, and the code needs
  no encoding. `GlobalExceptionHandler` no longer sees these exceptions, so the
  controller logs them itself, server-side only and at the levels that handler
  gave them: an `AppException` at WARN with its error code and the English
  message the code writes for its log, which for the address masks it at the
  source, and anything else at ERROR with its stack trace. The page compares the
  code with the two it has words of its own for (`missing_scope`,
  `account_already_exists`, whose advice is not to sign in again) and never
  uses it as markup or as a selector. Until 1.10 the browser got the problem
  document `GlobalExceptionHandler` writes for the API client, carrying the
  error code and the localized text of the message key (#607, #608).
  `OAuth2SignInSessionTest` drives two such rejections through the real filter
  chain, a token without the mail scope and a `/success` opened outside a
  sign-in (1.10 named the first alone), and `OAuth2CallbackControllerTest` each
  guard through the real `OAuth2LoginService`. `/start` accepts
  a provider only if it matches `^[a-z0-9_-]+$` within 50 characters and names
  a registration, so the value it echoes in `validation.oauth2.unknownProvider`
  is confined to that alphabet, and the redirect it issues goes to Spring's own
  `/oauth2/authorization/{provider}`.
- **Loopback redirect (corrected).** `redirect-uri` is
  `{baseUrl}/login/oauth2/code/{registrationId}` — spelled out for Microsoft,
  Spring's default for the `google` registration — and `{baseUrl}` comes from
  the request that starts the flow: the client opens `/api/v1/auth/oauth2/start`
  on `localhost` (`googleAuth.ts` forces the host name), and the sidecar listens
  on `127.0.0.1` only (`server.address`). That the providers also refuse a
  non-loopback target is a property of the two app registrations, which no
  file in the repository shows; 1.2 stated it as confirmed. The repository's
  own comments disagree about which Azure platform carries the Microsoft
  redirect URI (§4).
- **Scopes are hardcoded** per provider in `application.properties` (Google:
  `https://mail.google.com/` + `openid,email,profile`; Microsoft:
  `openid,email,profile,offline_access` + the IMAP/SMTP resource scopes), and
  the Microsoft refresh repeats exactly that set from a constant
  (`MicrosoftTokenService.REFRESH_SCOPE`), so a refresh cannot widen the grant
  either. No in-app scope escalation path exists.
- **The granted scopes are verified, not assumed.** A provider may return a
  valid token that carries fewer scopes than were requested: Google asks for
  the restricted Gmail scope on a consent screen separate from the sign-in, and
  approving only the sign-in yields a token with the OIDC scopes alone.
  [OAuth2LoginService](../backend/src/main/java/org/voxrox/mailbackend/feature/auth/service/OAuth2LoginService.java)
  compares the token's scopes, case-insensitively, against the mail scopes the
  provider's `OAuth2ClaimsExtractor` declares as required (an abstract method,
  so a new provider cannot opt out by omission) and rejects the login before
  any account is persisted (`MAIL_OAUTH2_SCOPE_NOT_GRANTED`). The check is
  one-directional — it can only refuse a grant that is too narrow, never widen
  one — so it does not weaken the escalation claim above. A token response
  carrying no scope information at all is deliberately allowed through, leaving
  the IMAP connection as the judge; the requested set stays the one in
  `application.properties`.

## 2. Token lifecycle (confirmed, two claims corrected)

- **Refresh token at rest**: encrypted by
  [CryptoService](../backend/src/main/java/org/voxrox/mailbackend/core/security/CryptoService.java)
  (AES/GCM-256, per-account PBKDF2 key, `accountId` bound as AAD) — same path
  and format as IMAP passwords (`AccountCredentialService.saveCredentials`);
  see [CRYPTO_STORAGE_AUDIT.md](CRYPTO_STORAGE_AUDIT.md). Before that it is in
  memory in clear, in the authorized-client store Spring Boot configures
  (`InMemoryOAuth2AuthorizedClientService`), from the callback until `/success`
  removes it after a successful login — and longer after a rejected one (§4).
- **Access tokens live only in memory**:
  [TokenCache](../backend/src/main/java/org/voxrox/mailbackend/feature/auth/service/TokenCache.java)
  is a bounded LRU (256), never persisted. **Corrected:** 1.2 said it is
  invalidated on account deletion and on refresh failure. It is invalidated on
  a permanent refresh rejection (400 or 401) for a persisted account, when IMAP
  or SMTP refuses XOAUTH2 (the auth-retry path), after a successful re-login
  (after commit), and on deletion through `revokeToken` — always for Microsoft,
  but for Google only when the revoke call succeeds. A failed Google revoke
  leaves the entry until LRU eviction or the end of the process; nothing can
  reach it, since account ids are never reused (`AUTOINCREMENT`), and the token
  itself expires within the hour. A transient refresh failure (any 4xx other
  than 400 and 401, a 5xx, network) leaves the stale entry, which `isFresh`
  never returns. The invalidation on a permanent rejection has no effect a
  caller can see: a refresh runs only when the cache holds no fresh entry for
  the account, and under that account's lock, so what it drops is such a stale
  entry. Its only trace is a count one lower in the diagnostic dump
  (`totalCachedTokens`). The PIT sweep of #883 finds that removing it fails no
  test; it stays listed because the code does it, not because anything depends
  on it.
- **Refresh failure → `requires_reauth`**
  ([OAuth2TokenService](../backend/src/main/java/org/voxrox/mailbackend/feature/auth/service/OAuth2TokenService.java)):
  a permanent rejection (400 or 401; any other 4xx, a throttling 429 among
  them, is transient like a 5xx and leaves the account alone) flags the
  account, records the last error and publishes
  `AccountRequiresReauthEvent`, which closes its pooled IMAP connections; the
  sync scheduler stops picking it up (`findByActiveTrueAndRequiresReauthFalse`),
  and the accounts page offers a sign-in-again button that restarts the
  provider's flow (1.2 said "the UI re-runs the OAuth wizard"). Three places set
  the flag (`OAuth2TokenService`, `ImapConnectionManager`,
  `markRequiresReauthIfExists`) and exactly one clears it:
  `processExternalProviderLogin`, reached only after all four guards pass and
  only with a refresh token in hand. The benign-duplicate-callback path
  redirects to `auth-finished.html` and never reaches the account, so a stale
  success cannot resurrect a dead account. A login that returns without a
  refresh token or without the required mail scopes flags the account its
  identity owns, if there is one, rather than clearing it — the failing guards
  run before persistence, so the incomplete grant can neither create an
  account nor revive one. Since 1.6 that account is found by
  `(oauth2_provider, external_id)`, not by the address, so the rejected
  sign-in of another identity leaves an account with the same address alone.
- **`client_secret` is Google-only** and injected via env
  (`GOOGLE_OAUTH_CLIENT_SECRET`, a secret of the signed-release workflow that
  `package-sidecar-windows.ps1` passes to the build, refusing a placeholder
  unless told otherwise); per Google's installed-app guidance it ships in the
  build and is not treated as a secret. The shared refresh body carries no
  secret — the Microsoft path would be rejected by AAD if one were sent (fixed
  boot blocker, see backend CHANGELOG).
- **Log hygiene**: token values are never logged. Refresh logging carries a
  masked email, the expiry and the granted scope; a rejected refresh or revoke
  logs the provider's error response (status and body), which carries no token.
  Audit entries go to the separate `audit.log`, not `mail.log`: `oauth2_login`,
  `token_refresh`, `token_revoke`, `account_requires_reauth`,
  `account_reauth_cleared`, `account_reauth_marking_failed` (missing from this list
  until 1.13) and `account_create`. None carries the provider's
  stable user id (`sub` or `oid`): until 1.12 `account_create` did, beside the
  masked email of the person it names. Cross-checked with the 2026-06-13 log hygiene
  audit. Until 1.9 no test asserted any of these entries, so removing one
  failed nothing (#883); each write under `Code paths` is now asserted by the
  test of the path that writes it, through `AuditLogCapture`.

## 3. Findings

### B2-1 — The sign-in's browser session stood in for the API key (High) — **FIXED**

**What.** The OAuth flow runs in the system browser and needs a session for the
state, the PKCE verifier and the authorized client
(`SessionCreationPolicy.IF_REQUIRED`). When the callback succeeds, Spring keeps
the resulting `OAuth2AuthenticationToken` in that session — which is how
`/api/v1/auth/oauth2/success`, a separate request, receives it. Nothing ends
the session afterwards: `/success` removes the authorized client and
redirects, and its rejections leave the session as it was. The chain ends with
`anyRequest().authenticated()`, which any authenticated token satisfies;
`ApiKeyFilter` only adds one when the header is present. So while the session
lives — the servlet container's default 30 minutes idle, renewed by every
request that uses it — a request to any `/api/**` endpoint that carries the browser's session
cookie for `localhost` is authorized without the `X-API-KEY`. CORS answers
every `http://localhost:*` origin with credentials allowed and CSRF protection
is off, so script on any `http://localhost:<port>` page in that browser — the
same site as the sidecar, so a `SameSite=Lax` default does not hold the cookie
back — can find the port by trying it, then read and change everything the API
exposes. That includes `PUT /api/v1/accounts/{id}`, which takes a new IMAP and
SMTP host without the account's secret (`AccountService.updateAccount`), so the
next sync would present the stored password, or a fresh OAuth access token, to
a server of the caller's choosing.

**Verified** by the probe of the method statement. After the three requests of
a sign-in (provider faked), `GET /api/v1/accounts` with the session, no key and
`Origin: http://localhost:5173` answered 200 with the account, together with
`Access-Control-Allow-Origin: http://localhost:5173` and
`Access-Control-Allow-Credentials: true`; the same request without the session
answered 302; a `DELETE` of an account id that does not exist answered 404,
that is, it passed authorization. Present at every anchor: the session policy,
the default-deny, the CORS list and the disabled CSRF protection are all in the
initial import and in `d55b753`. The B3 audit's §1 and §7 reasoned the API
against a key only and called the CORS list unexploitable for that reason; both
are corrected in [API_SURFACE_AUDIT.md](API_SURFACE_AUDIT.md) 1.12.

**Severity: High** — on the threat model's rubric, credential exposure under
specific preconditions and persistent integrity loss. The preconditions: an
OAuth sign-in in the default browser during this run of the sidecar, and
script executing on a `http://localhost:*` origin in the same browser profile
while the session lives — another local web app with an injection flaw, a
local dev server serving third-party code, a page a local process opens. A
remote site does not get far: Chromium-based browsers keep a cookie without a
`SameSite` attribute off its cross-site fetches, in any browser CORS refuses
to show it a response or let it send JSON, and it does not know the port. The
same-user local process of the threat model's §1 gains nothing it could not
already take from `session.json`. What breaks is the reason the key exists:
keeping requests a browser originates out of the API.

**Recommendation.** Make an OAuth sign-in unable to satisfy the API's rule:
have `ApiKeyFilter` grant an authority of its own and require it outside
`PUBLIC_ENDPOINTS` (`hasAuthority(...)` instead of `authenticated()`), so the
session's `OAuth2AuthenticationToken` authorizes nothing but the OAuth
endpoints. Ending the session when the flow ends — on success and on every
rejection in `/success` — is worth doing too, but alone it leaves the window
between the callback and `/success`, and any path that forgets to end it.
Narrowing CORS's `http://localhost:[*]` and marking the session cookie
`SameSite=Strict` shrink the vector without closing it. The probe is the shape
of the regression test: the same three requests, after which the API call must
be refused.

**Fix** (2026-10-05, 1.4). Both halves of the recommendation.
`ApiKeyFilter` grants the request it authenticates an authority of its own,
`API_CLIENT`, and the chain requires that authority outside
`PUBLIC_ENDPOINTS` (`anyRequest().hasAuthority(...)` in `SecurityConfig`),
so the session's `OAuth2AuthenticationToken` authorizes the OAuth endpoints
and nothing else: a request carrying it and no key is answered 403, a request
with neither is still redirected to `/login` (302). `OAuth2CallbackController.success`
invalidates the session and clears the security context in a `finally`, on
success and on every rejection, so the sign-in no longer lingers for the
container's idle timeout either. The authority closes the window between the
callback and `/success` that ending the session alone would leave.

**Regression test.** `OAuth2SignInSessionTest` is the probe of the method
statement, committed: the authorization redirect and the callback against
WireMock token and user-info endpoints, then `GET /api/v1/accounts` with the
session, no key and `Origin: http://localhost:5173` must be 403; `/success`
must leave the session invalidated; the key must still answer 200. Reverting
the fix in `backend/src/main` turns the first two red (200 instead of 403, a
session still valid). `ApiKeyFilterTest` asserts the granted authority and
`OAuth2CallbackControllerTest` the invalidation on the rejection paths.

**Residual.** CORS still answers every `http://localhost:*` origin with
credentials and CSRF protection stays off; both matter again only for a
request that authenticates by cookie, which the API no longer accepts. The
OAuth endpoints themselves stay keyless by design (§1). Narrowing the CORS
list and dropping `file://*` remain tightenings of their own
([API_SURFACE_AUDIT.md](API_SURFACE_AUDIT.md) §7).

**Verified (1.5)** by the independent pass, against `55f4afa`. Read: the
whole delta since `64633fe` is the fix — `SecurityConfig`'s last rule and
`OAuth2CallbackController.success`, plus `ApiKeyFilter`, outside these paths —
and no other `SecurityFilterChain`, `@PreAuthorize` or authorities mapper
exists in `backend/src/main`, so the authorities an OAuth sign-in's token
carries are Spring's own; the probe below printed them as `OAUTH2_USER`, the
granted scopes prefixed `SCOPE_` and `FACTOR_AUTHORIZATION_CODE` — a provider
cannot name one `API_CLIENT`. Measured with a throwaway copy of
`OAuth2SignInSessionTest` that drove the same sign-in through MockMvc and
also over HTTP on the sidecar's port, with the cookies the container set:
after the callback, the session without the key was answered 403 on every
path outside `PUBLIC_ENDPOINTS` tried (accounts, including `PUT` and `DELETE`,
contacts, readiness, client-config, the SSE stream, all four `/api/internal`
endpoints and `health`, an unmapped path); with the key 200, with a wrong key
401, with neither 302 to `/login`. The OAuth endpoints and Spring's own login
page still answered it, as §1 means them to. Over HTTP the callback changed
the session id, and after `/success` the cookie it had set was anonymous (302
to `/login`; a second `/success` with it, 400 `loginNotCompleted`). What the
desktop client needs is unchanged: with the key alone the SSE stream started,
the diagnostic dump, `health` and `client-boot` answered 200 or 202, and a
CORS preflight from `http://tauri.localhost` 200; every call in
`frontend/src/lib/api` sends the key as a header. `OAuth2SignInSessionTest`,
`ApiKeyFilterTest` and `OAuth2CallbackControllerTest` pass. Not reproduced:
the regression test's failure against the unfixed code, which the pass did
not run, so that sentence above rests on the author's run. **Reproduced at
1.8**, one half at a time: with `anyRequest().authenticated()` back,
`signedInSessionIsRefusedByTheApi` fails with 200 where 403 is expected; with
the session left valid, `successEndsTheSession` fails.

**Status.** Fixed in code, 2026-10-05. Recorded at 1.3, fixed at 1.4,
confirmed at 1.5.

## 4. Informational notes (no change required)

- **Microsoft verified publisher** is deferred (decided 2026-06-20, no legal
  entity yet) — it blocks foreign organizational (B2B) tenants only, not the
  consumer flow. The Google project stays in Testing for the closed beta, so
  its consent screen is unverified as well
  ([RELEASE_CHECKLIST.md](../backend/RELEASE_CHECKLIST.md)). The publisher
  stays deferred in that checklist; Google's publishing and CASA are GitHub
  issue #838, with the decision and its trigger in
  [DECISIONS.md](DECISIONS.md). (1.7 said both were tracked in `todo.md`,
  retired on 2026-11-02.)
- **Placeholder client-ids** (`mail-local-google-client-id`, …) are non-secret
  defaults; real values come from env, and the release packaging refuses a
  missing or placeholder value. The historic placeholder boot trap was fixed:
  a failed start now ends the JVM, with the exit code of a failure the client
  can name (`StartupFailure`) or 1 (1.7 said 1 alone).
- **The authorized client outlives a rejected sign-in** (new in 1.3). The
  in-memory store holds the access and refresh token in clear, and
  `OAuth2CallbackController.success` removes them only after `processLogin`
  returns, so a sign-in that a guard or the persistence rejects leaves them
  until the process ends or the same user signs in again. Memory only — no
  log, response or file sees them, and an adversary who can read the JVM's
  memory is out of the threat model's scope (§1) — so a note, not a finding. A `finally` around
  `processLogin` would make the comment beside the removal true on every path.
  **Done at 1.4**, with B2-1's fix: the removal sits in that `finally`.
- **A refresh-token reason on the scope guard** (new in 1.3).
  `markRequiresReauthIfExists` writes `reason=missing_refresh_token` to
  `audit.log` for both of its callers, the granted-scope guard included, and
  its javadoc names only the refresh-token case. The `oauth2_login` failure
  entry just before it names the real reason, so the trail is complete, but the
  second line misleads. **Done at 1.6**: the caller passes the reason
  (`missing_refresh_token` or `missing_scope`), and the javadoc names both.
- **The e-mail fallback crosses providers** (new in 1.3).
  `findOrCreateExternalAccount` matches on `(oauth2_provider, external_id)` and
  then on the e-mail, whichever provider the matched row belongs to, and
  neither extractor reads an `email_verified` claim; from the multi-tenant
  Microsoft endpoint, `email` (or its fallback `preferred_username`) is not
  guaranteed to be verified. A sign-in to an account whose address equals
  another account's therefore re-binds that row to the new provider and
  identity and replaces its stored token. The user has to complete that
  sign-in themselves, the row keeps its server settings, so the mail server
  refuses the mismatched token, and signing in with the right account restores
  it: one account's availability, no access gained — a note. **Done at 1.6**:
  the address finds only a row no sign-in owns yet, the upgrade from a
  password the fallback was written for. An address held by another identity —
  another provider, or another user at the same one, since `sub` and `oid` are
  stable per user — refuses the sign-in with `AccountAlreadyExistsException`
  (409, `error.account.alreadyExists`) and leaves the row and its token as
  they are; the address is unique across accounts, so there is no second row
  to create. Until 1.7 that held only for the same spelling: `accounts.email`
  compared case-sensitively, so an address in other case missed the row, and
  the sign-in created a second account for the same mailbox instead of being
  refused or upgrading the password row. The column is now `COLLATE NOCASE` in
  `V1__init.sql`, which the unique index and `findByEmail` both follow
  (`AccountRepositoryIT`). The same lookup marked the account `requires_reauth` on a
  rejected sign-in, stopping another identity's account from syncing;
  `markRequiresReauthIfExists` now finds the account by
  `(oauth2_provider, external_id)` (§2). `ExternalProviderLoginServiceTest`
  covers both refusals, which fail against the 1.5 code, where the sign-in goes
  through and takes the row (run and seen), and the mark by identity, whose
  signature changed with it.
  The `email_verified` part stays a note: with the fallback limited to rows on
  a password, an unverified address can reach only an account no sign-in
  owns, and the mail server still decides whether the token opens it.
- **A javadoc names the wrong client authentication** (new in 1.3).
  `SecurityConfig.pkceAuthorizationRequestResolver` describes Google as
  `client_secret_post`; the `google` registration uses Spring's default,
  `client_secret_basic`, which `application.properties` does not override. No
  effect on PKCE. **Done** in #636.
- **Provider-console state is outside a static trace** (new in 1.3). Redirect
  URI registrations and consent-screen status live in the Google Cloud and
  Entra consoles. The repository's comments disagree about Microsoft:
  `application.properties` says the loopback redirect is registered under
  "Mobile and desktop applications", `googleAuth.ts` says the Web platform.
  Either registers only a `localhost` URI, which is what §1 needs, but which
  one holds was not checked.

## 5. References

- [SECURITY_THREAT_MODEL.md](../SECURITY_THREAT_MODEL.md) — Boundary 2 STRIDE matrix.
- [CRYPTO_STORAGE_AUDIT.md](CRYPTO_STORAGE_AUDIT.md) — Boundary 5 (token-at-rest path).
- [API_SURFACE_AUDIT.md](API_SURFACE_AUDIT.md) — Boundary 3 (public OAuth endpoints allow-list; the default-deny B2-1 passed until 1.4).
- [backend/SECURITY_RELEASE_CHECK.md](../backend/SECURITY_RELEASE_CHECK.md) — per-release security gate.

## 6. Change log

- **1.13** (2026-12-22) — **the pass over 1.12, re-verified against
  `35c76331`**, the squash commit of #1181, clearing one acknowledgement, by a
  session that wrote none of the code it read. Under `Code paths` the delta
  since `4f179326` is #1181 alone, by git log on the paths: the detail of one
  audit event in `ExternalProviderLoginService`. The rule was the default of
  [AUDIT_GUIDE.md](AUDIT_GUIDE.md) §5, stated before it began: a claim false at
  the code, or a finding that reaches confidentiality or integrity, blocks the
  record; an availability finding within the boundary, or an observation on code
  the change did not touch, is recorded and not chased; one pass over the delta
  and the claims it changed, not the whole boundary. **1.12 is confirmed**: every
  log statement and audit event under `Code paths` was read with its arguments,
  and none is given `sub`, `oid`, the external id or an object that prints one;
  `account_create` was the only one that was. What a provider writes into an
  error it returns is logged as it came, as §2 says of its error response. The
  sign-in still looks the account up by (`oauth2_provider`, `external_id`) first
  and stores both on a new one. **Two claims corrected**, neither about the
  change's code: §2's list of audit events left out
  `account_reauth_marking_failed`, which `OAuth2TokenService` writes when the
  flag cannot be saved, with the masked address and an exception's class; and
  `Applies to` still said every other claim holds for `v0.2.1`, whose
  `account_create` carries the user id, as does that of the published `v0.2.2`,
  now named beside it. **Neutralized and seen to fail**, in a copy outside the
  tree: with the id put back,
  `ExternalProviderLoginServiceTest.shouldBindTheNewAccountToTheSigningInIdentity`
  and nothing else in that suite. Run at `35c76331` and passing with none
  skipped: the tests the 1.3 method names, `ApiKeyFilterTest`,
  `OAuth2SignInSessionTest`, `AccountRepositoryIT` and
  `ExternalProviderLoginServiceIT`. Not done, as at 1.3: a sign-in against a
  real provider, a real browser, and the provider consoles. No finding. No code
  or test changes. No STRIDE row moves. Verdict stays PASS.
- **1.12** (2026-12-22) — **`account_create` no longer writes the provider's
  user id into `audit.log`** (§2), finding L4 of the log hygiene re-audit of
  the same day
  ([SECURITY_RELEASE_CHECK.md](../backend/SECURITY_RELEASE_CHECK.md)). 1.11 had
  it as an identifier and not a credential, which it is, but it stood beside the
  masked email and named the person the mask hides. The account row keeps it,
  and the sign-in finds the account by it as before.
  `ExternalProviderLoginServiceTest` asserts that no audit entry carries it,
  and fails with the id put back. The drift is acknowledged in
  `docs/audit-freshness.json`, anchor `4f179326` unchanged, pending the
  change's independent pass. Verdict stays PASS.
- **1.11** (2026-11-29) — **re-verified against `4f179326`, clearing the four
  acknowledgements recorded since 2026-11-16 (#917, #942, #1028, #1029);
  verdict stays PASS.** By a session that wrote none of the delta: the
  independent pass over #1029 that 1.10 said it was not. The delta since
  `0ea4017` was read as one change (method above). The stopping rule was the
  default of AUDIT_GUIDE §5, which the brief did not replace: a claim false at
  the audited commit, or a finding that reaches confidentiality or integrity,
  blocks the record; an availability-only finding, or an observation on code
  the delta did not touch, is recorded and not chased. **No finding, and no
  claim false at the audited commit.** §1's account of #1029 holds as 1.10
  wrote it: every exception `/success` meets ends on `auth-failed.html` with a
  code from the fixed list, the URL carries neither exception text nor an
  address, the session invalidation and the authorized-client removal still
  run on every outcome, and the log keeps `GlobalExceptionHandler`'s levels
  with the address masked at the source. Reverting the catch, or renaming a
  key of its map, fails the tests §1 names (method above). #917 gives the
  address to the local client as a message argument; the log line it writes
  is unchanged and carries none. #942 and #1028 move no claim. Made more
  precise: §1's PKCE reading holds for Spring Security 7.2.0, which the build
  resolves since #1011, and the threat model's Boundary 2 **S** row names both
  versions; `OAuth2SignInSessionTest` drives two `/success` rejections, not
  one. The header's `Applies to` names `v0.2.1`, which lacks #1028 and #1029,
  and the Boundary 2 introduction of the threat model names the new anchor.
  Static apart from the tests, the mutations and the bytecode reads the method
  lists; CI on `main` at `4f179326` passed.
- **1.10** (2026-11-25) — **one §1 claim corrected, the code changed to
  match** (#1029): a sign-in `/success` rejects no longer answers the system
  browser with a problem document but redirects to `auth-failed.html` with a
  reason code from a fixed list, as a failure in Spring's filter already did,
  and the page has words of its own for the two codes whose advice is not to
  sign in again. No exception text or message-key sentence reaches the URL;
  the controller logs each rejection at the level `GlobalExceptionHandler`
  gave it. The anchor stays at `0ea4017` and the drift under `feature/auth`
  and `static` is acknowledged in `docs/audit-freshness.json`: the author
  wrote this entry, so it is not the independent pass AUDIT_GUIDE §5 asks of a
  re-verification. No STRIDE row of Boundary 2 names the failure path, so none
  moves. Verdict unchanged (**PASS**).
- **1.9** (2026-11-09) — **test cover for the claims a PIT sweep found no test
  held** (#883); the method is its own paragraph above. Nothing under
  `Code paths` changed, so the anchor stays at `0ea4017`, and no claim was
  false. Two are made precise in §2: only 400 and 401 are a permanent refresh
  rejection, any other 4xx is transient; and the token-cache invalidation on a
  permanent rejection drops only a stale entry, so it has no effect a caller
  can see. The audit entries of §2 are asserted for the first time. Verdict
  unchanged (**PASS**).
- **1.8** (2026-11-09) — **re-verified against `0ea4017`**, clearing the four
  acknowledgements recorded since `55f4afa` (#636, #640, #679, #763) before the
  ledger's 90-day cap, which the oldest would have reached on 2027-01-03. Held
  to the default stopping rule of AUDIT_GUIDE §5: a claim false at the anchor
  blocks the record and is corrected here; nothing else was chased. The method
  is in its own paragraph above: the delta read as one change, every file
  re-read, the suite re-run, and four mitigations reverted one at a time. That
  reproduces B2-1's regression test failing against the unfixed code, which 1.5
  left on the author's run. **One claim was false since 1.3** and is corrected:
  Spring Security 7.1 gives every registration PKCE by default, because
  `requireProofKey` defaults to on, so Google's PKCE comes from Spring and the
  customizer is a second layer, not the only one. Security is unchanged, since
  PKCE was always applied. The `SecurityConfig` javadoc and comment that said
  the same are corrected (comment only), and `SecurityConfigTest` now pins the
  customizer with a registration that turns the setting off. Two §4 notes are
  brought up to date: the trackers are no longer `todo.md`, and a failed start
  exits with a named code or 1. The threat model's Boundary 2 **S** row follows,
  as does its **T** row's "for V0.1.0". Verdict unchanged (**PASS**).
- **1.7** (2026-10-11) — **one §4 claim corrected and made true.** "The address
  is unique across accounts" rested on `ux_accounts_email`, which compared case
  by case, so a provider spelling the address in other case found no row and
  the sign-in created a second account for the mailbox; no row changed hands
  and no access was gained. Found in a review of what is hard to change after
  the first release, where tightening a unique index means merging the
  duplicates it already holds. `accounts.email` is now `COLLATE NOCASE` in
  `V1__init.sql`. Nothing under `Code paths` changed, so the anchor stays at
  `55f4afa`; verdict unchanged (**PASS**).
- **1.6** (2026-10-05) — **two §4 notes acted on** (#640): the e-mail fallback
  of `findOrCreateExternalAccount` takes only a row no sign-in owns yet and
  refuses an address another identity holds, and `markRequiresReauthIfExists`
  finds the account by the signing-in identity and logs the real reason. The
  javadoc note is marked done by #636. One §2 claim follows. Verdict stays
  **PASS**; the anchor stays at `55f4afa` and the drift is acknowledged in
  `docs/audit-freshness.json`.
- **1.5** (2026-10-05) — **B2-1's fix confirmed** by the independent
  verification pass of [AUDIT_GUIDE.md](AUDIT_GUIDE.md) §5 (#628), which read the
  whole delta since `64633fe` — the fix and nothing else — and measured it with
  a throwaway copy of the regression test, through MockMvc and over HTTP: the
  session a sign-in leaves is refused with 403 everywhere outside
  `PUBLIC_ENDPOINTS`, `/success` ends it, and the key, the SSE stream and the
  internal endpoints work as before (§3, "Verified"). The regression test's
  failure against the unfixed code was not reproduced and is marked as the
  author's run. The anchor moves to `55f4afa`, since nothing else under the
  `Code paths` changed, which clears the acknowledgement 1.4 recorded. Verdict
  **PASS**, without the pending caveat. The threat model's B2-1 row and the
  verdict index follow, as does [API_SURFACE_AUDIT.md](API_SURFACE_AUDIT.md)
  1.14, which re-verified its own §1 in the same pass.
- **1.4** (2026-10-05) — **B2-1 fixed** (§3): `ApiKeyFilter` grants an
  authority of its own and the chain requires it outside `PUBLIC_ENDPOINTS`,
  so the session a sign-in leaves authorizes the OAuth endpoints only; `/success`
  ends that session on success and on every rejection, and removes the
  authorized client in a `finally` (the §4 note on a rejected sign-in). The
  probe of the method statement is committed as `OAuth2SignInSessionTest`.
  Verdict **PASS**, pending the independent verification pass; anchor unchanged
  at `64633fe`, the drift acknowledged in `docs/audit-freshness.json`. The
  threat model's B2-1 row and B3's S row follow, as do §1 and §7 of
  [API_SURFACE_AUDIT.md](API_SURFACE_AUDIT.md) (1.13).
- **1.3** (2026-10-04) — **re-verified against `64633fe`**, clearing the eight
  acknowledgements recorded since 2026-08-08 (the scope guard of #273, comment
  and javadoc moves, the `requires_reauth` event of #439, the cache count of
  #518, and the cause codes and message keys of #599, #607 and #608) (#621).
  Every claim was re-derived from the code, not from those notes. **The verdict
  changes to an open finding**, B2-1 (High): the session a sign-in leaves in
  the system browser satisfies `anyRequest().authenticated()` without the API
  key — present at every anchor, confirmed by a throwaway probe through the real
  filter chain (§3). Corrected: PKCE is Spring's default for Microsoft only,
  and `SecurityConfig` forces it for Google (§1; the threat model's S row said
  "Spring Security default"); failure hygiene names everything the WARN line
  logs and how the page renders the reason; the provider-side half of the
  loopback claim was never checkable from the repository; the token cache is
  not cleared when Google's revoke fails, nor on a transient refresh failure
  (§2). Added: the method statement, the rejection path after the filter, the
  Microsoft refresh scope, the `audit.log` destination, the plaintext copy in
  Spring's store, and five informational notes. The threat model's B2 S, T and R
  rows, a new B2 row for B2-1 and B3's S row follow, as do §1 and §7 of
  [API_SURFACE_AUDIT.md](API_SURFACE_AUDIT.md) (1.12).
- **1.2** (2026-08-15) — re-verified after the login flow gained a fourth
  fail-fast guard: `OAuth2LoginService` rejects a login whose access token does
  not carry the mail scopes its provider declares as required
  (`MAIL_OAUTH2_SCOPE_NOT_GRANTED`). Prompted by a real failure rather than a
  review — two Google logins in a row completed carrying `openid email profile`
  alone, so an account was created whose every IMAP connection was then
  refused, and the user-facing advice ("sign in again") could not fix it
  because the narrowed grant is stored at the provider. §1 gained the
  granted-scope claim, §2 the note that the guard flags an existing account
  instead of clearing it. The check is one-directional — it can refuse a grant
  that is too narrow but never widen one — so the **E** mitigation of
  Boundary 2 is strengthened, not moved, and the requested scope set is still
  exactly the one hardcoded in `application.properties`. Verdict unchanged
  (**PASS**).
- **1.1** (2026-08-08) — re-verified against `5799e8b` after `check:audits`
  reported one commit of drift. That commit (#179) is a pure delegation move:
  `OAuth2LoginService` now calls `ExternalProviderLoginService` instead of
  `AccountService` for `processExternalProviderLogin` and
  `markRequiresReauthIfExists`, same names and arguments, no behaviour change.
  Every §1–§2 claim re-checked and still true, including the one the move
  could plausibly have broken: the `requires_reauth` flag is cleared **only**
  on a successful re-login that carries a new refresh token, and the benign
  duplicate callback (`authorization_request_not_found` with a completed
  state) still only redirects — it never reaches the account, so a stale
  success cannot resurrect a dead account. Verdict unchanged (**PASS**).
  `Code paths` gained `ExternalProviderLoginService.java` and
  `OAuth2CompletedStateTracker.java`: the first is where #179 moved the token
  and account persistence this audit reasons about, the second implements the
  narrow state gate §1 describes, and neither was covered by the original
  pathspec — so a future change to either would not have tripped the gate.
- **1.0** (2026-07-09) — initial focused audit; all Boundary 2 STRIDE
  mitigations verified against `d55b753`.

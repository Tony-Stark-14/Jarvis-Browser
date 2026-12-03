# Jarvis — Android Browser Architecture and Build Plan

**Initial architecture draft · Android only · Implementation handoff for GPT 6.2 Sol**

Jarvis is a signed Android APK for deliberately limited browsing and launching privately imported offline web apps. The browser opens approved work sites and default-denies everything else. Pinterest is a timed work exception. Native long-press actions save links to the user's Notion and supported files to Google Drive.

**First usable milestone:** install the APK, import a ZIP, pin its shortcut, open it in airplane mode and tap a YouTube link in another app. Jarvis should display a native blocked screen before loading any YouTube content. Cloud sign-in is optional.

## 1. Product decisions

| Area | Behavior |
|---|---|
| Public web | Approve specific HTTPS work destinations during provisioning. Block unknown sites, YouTube including Shorts and embeds, Reddit, Facebook, X, Instagram, other social sites and adult sites. Block screens offer Back and Home. |
| Pinterest | Allow approved work boards and pins. Start with 15 minutes of active use per phone per day. On expiry, close content and block all Pinterest entry points until the next policy day. |
| Timer controls | Define allowances and reset rules in signed release policy. Show remaining time and next reset. Changes require a freshly signed release. |
| Local projects | Import self-contained HTML/CSS/JS ZIPs, including static build outputs. Preserve identity on updates and pin one shortcut per project. |
| Accounts | Same APK for all users. Connect Notion and Drive independently. Remember authorized accounts and destinations. On a fresh phone, reconnect to existing cloud content or select different accounts. |
| Capture | Save titles and canonical links to Notion. Upload supported downloadable media to Drive, with progress, retry and cancellation. |
| Deferred | LLM decisions, OpenRouter keys, video-description analysis, YouTube playback/downloads, iOS, desktop software and Firebase. |

The browser controls traffic Android sends to it. Verified App Links, standalone apps and embedded browsers can take different paths. An allowlist blocks unapproved origins but cannot classify every image on an approved site. Treat proxies, general-purpose search, user uploads and social aggregators as untrusted destinations. Phone-wide enforcement is a separate deployment milestone. [Android App Links](https://developer.android.com/training/app-links/about)

## 2. Architecture and repository map

Use Kotlin, Compose, AndroidX, Room, one Android application module and a small TypeScript HTTPS backend with transactional SQL. Use Gradle Kotlin DSL and a checked-in version catalog. Propose Android 10/API 29 as minimum, certify the target phone and a current Android release, then pin stable dependencies. Use the target SDK required at release. Initially support Drive sign-in on phones with working Google Play services.

| Location | Responsibility |
|---|---|
| app/shell | Native screens, explicit shortcut intents, browser role, common inbound router. |
| app/policy + policy/ | Compile one release policy for the native router and bundled extension. Return Block(reason), OpenWorkSite, OpenPinterest or OpenLocal(id). |
| app/web | Public browsing with stable GeckoView, native navigation and a bundled request-blocking extension. Test navigation and actual network decisions independently. |
| app/local | Android System WebView and WebViewAssetLoader for imported files. Expose importZip(uri), update(id, uri), launch(id) and remove(id). |
| app/pinterest | Approved board/pin routing, scoped rendering, timer ledger, trusted time and native lock screen. |
| app/capture + app/accounts | Long press, provider authorization, account-bound durable queue, transfer adapter and Drive uploader. |
| backend/ | HTTPS OAuth callback, encrypted Notion grants, per-user destinations, idempotent capture receipts and server time. |
| fixtures/ + tests/ | Safe and invalid ZIPs, controlled HTTPS origins, Pinterest markup fixtures, fake clocks and provider stubs. |

WebView callbacks can omit some requests and later redirects. For public pages, use GeckoView navigation plus a built-in request filter. For private projects, use WebViewAssetLoader with network disabled. This adds APK size and requires shipping GeckoView security updates. Prove filtering at milestone 0 before enabling public rendering. [WebView callbacks](https://developer.android.com/reference/android/webkit/WebViewClient) · [GeckoView](https://mozilla.github.io/geckoview/consumer/docs/geckoview-quick-start) · [Request cancellation](https://developer.mozilla.org/en-US/docs/Mozilla/Add-ons/WebExtensions/API/webRequest/onBeforeRequest) · [Local content](https://developer.android.com/develop/ui/views/layout/webapps/load-local-content)

## 3. Screens and entry points

1. **Welcome:** Make default browser, Import app, optional Connect accounts. Request Android's browser role through RoleManager. Declare browsable VIEW intents for HTTP and HTTPS, then block HTTP under the HTTPS-only policy.
2. **Home:** Project tiles, approved bookmarks, Pinterest Work, Imports, Saved items and Connections. Typed URLs use the same policy as external intents.
3. **Local app:** Name, Back, Home, pin/update/remove. Use opaque project IDs in explicit shortcut intents. An obsolete shortcut shows Project removed. Incoming web URLs cannot launch private projects.
4. **Web:** Actual origin, Back and native long-press actions. One foreground web tab in v1. Recheck before opening a new window or restoring a session after resume.
5. **Pinterest Work:** Remaining allowance above the board/pin content. At expiry show the next reset with no extension action.
6. **Connections and Saves:** Display account or workspace, destination, switch and disconnect. Show queued, transferring, saved, needs sign-in, failed and uncertain outcomes. Offline apps stay available without sign-in.

[Browser role](https://developer.android.com/reference/androidx/core/role/RoleManagerCompat) · [Pinned shortcuts](https://developer.android.com/develop/ui/views/launch/shortcuts/creating-shortcuts)

## 4. Navigation and blocking logic

Apply the same policy to incoming intents, typed links, bookmarks, redirects, windows, history restoration, outward project links and downloads.

1. Parse with a standards-based URL parser. Require HTTPS, canonical hostname and approved port. Reject userinfo, malformed authorities, ambiguous paths, numeric/private/loopback destinations and unknown schemes. Keep typed internal project intents and narrowly scoped, state-bound OAuth callbacks separate.
2. Enforce explicit blocks before allowances. Cover major YouTube entry, short-link, embed and media domains. Match exact hosts or DNS-label boundaries. Default-deny unknown sites and aliases. Never approve from substrings, referrers, titles or page text.
3. Route Pinterest before generic site rules. Provision allowed board paths. Allow canonical pin IDs linked from those boards and persist membership with source and expiry. Deny unknown membership.
4. Give approved sites separate top-level routes and scoped resource permissions. CDN permissions grant no navigation. Recheck every redirect, downloads and off-site links. Apply checks to frames, scripts, media and requests on behalf of the active site.
5. Install the bundled extension and confirm policy readiness/version before loading. Deny traffic while unready. Test subresources, fetch, WebSockets and POST navigations. Disable unnecessary popups, protocols, background media, speculative loads and peer connections. Reject certificate errors. Deny unneeded device permissions.
6. Check cached pages, service workers, history, restored sessions and direct resource URLs. Scope approved hosts to work routes. If the selected engine cannot enforce a required control, leave the route closed.
7. For native fetching, validate actual connection destinations, including redirects, against local-network restrictions. Do not provide arbitrary fetching through the Notion backend.

Example release configuration. Domains and board are test placeholders. Schema validation rejects conflicting rules, wildcard top-level exceptions and invalid budgets. Invalid policy returns a native blocked screen. Match normalized path segments.

```json
{
  "version": 1,
  "defaultNavigation": "deny",
  "workSites": [
    {"host":"work.example","pathPrefixes":["/notes/"],"resourceHosts":["static.work.example"]}
  ],
  "blockedDomainGroups":["youtube","social","adult"],
  "pinterest":{
    "allowedBoards":["https://www.pinterest.com/example/work-references/"],
    "activeSecondsPerDay":900,
    "reservationSeconds":5,
    "resetZone":"Asia/Kolkata",
    "settingsEditableOnPhone":false
  }
}
```

**Pinterest rendering.** Hide the public page by default. Prefer a finite native list of approved board pins and one selected pin. Extract only bounded labels, IDs and approved image/media URLs. Render no scraped HTML, original feed, recommendations or infinite scroll. Allow only bounded paging inside an approved board. A required sign-in route must be narrow and tested. If access fails or markup changes, show Work board unavailable. Test a real board against local fixtures. Never collect provider passwords or bypass provider restrictions.

## 5. Pinterest timer and restart behavior

Use one per-installation budget across sessions, with reset at midnight Asia/Kolkata. Separate phones have separate allowances. Changing device timezone does not change the reset.

- Store one Room row per policy key and day. Reserve up to five seconds in a transaction before revealing content. Measure via elapsed realtime. Extend before expiry only while visible, focused and unlocked. Never render past the committed reservation.
- On pause, lock or navigation away, obscure content immediately and credit the unused reservation in one transaction. An outstanding reservation stays charged after a crash, costing at most five seconds.
- Coordinate one session through rapid taps, rotation, split screen and concurrent intents. Display actual allowance including unused reserved time. At expiry replace the view with a native lock screen, stop media/network and discard the web session. Gate Back, shortcuts, deep links, previews and cached pages.
- Derive rollover from HTTPS server UTC anchored against monotonic time and boot identity. Advance only forward and convert to the policy zone. After reboot or loss of the trusted anchor, require a new time check before granting a new day. Simulate midnight during viewing and outages. Local apps remain usable offline.
- The release exposes no adjustment/reset/debug path or backup restoration for the timer. Ordinary APK enforcement cannot withstand deliberate app-data clearing or reinstallation. See §9 for managed deployment.

## 6. ZIP import, isolation and updates

Accept a UTF-8 index.html at the ZIP root or under one enclosing folder, with relative JS, CSS, fonts and images. Bundle all dependencies. For React/Vite, ZIP the static dist output. Server-side Python or Node code requires a separate backend. Static offline web apps are the compatibility target.

1. Select via Android's document picker. Extract into private staging. Initial limits: 50 MiB compressed, 200 MiB extracted, 5,000 entries. Count actual bytes. Reject escaped paths, absolute paths, symlinks, normalized-name collisions, encrypted archives and missing entry points.
2. Assign stable random project IDs. Apply updates only after the user selects the existing project. Validate in staging then atomically switch the active version. Recover interrupted imports and preserve previous content on error. Preserve project origin, data and shortcut.
3. Serve unique synthetic HTTPS origins pointing only to the active private folder. Use per-project WebView profiles where supported. Deny unmatched requests. Disable internet, file/content access, mixed content and native JS bridges. Give responses a restrictive CSP for connections, framing, forms and workers. Verify projects cannot read each other's files or storage.
4. Pass genuine user-initiated outward links to the public policy. Keep cloud credentials out of projects. Native save actions may capture approved assets or selected links. Any future access to cloud data requires per-project permission and narrow native operations.
5. Pin with stable ID, sanitized icon and launcher approval. Removed projects show a clear missing-project screen. Confirm local data deletion separately. Data and ZIPs require separate export or reimport when moving phones.

[WebView profiles](https://developer.android.com/reference/androidx/webkit/Profile) · [ZIP safety](https://developer.android.com/privacy-and-security/risks/zip-path-traversal)

## 7. Google Drive and Notion

**Google Drive.** Use the native account chooser and AuthorizationClient. Request drive.file. Create/select an app-authorized destination folder, bind its ID to stable Google identity and validate access before saves. Emails are display labels. Renew access silently while consent allows, otherwise pause jobs and ask the user to reconnect in the foreground. Register correct package and signing fingerprints for debug, private APK and Play. Test two unrelated users. [Android authorization](https://developer.android.com/identity/authorization) · [Drive permissions](https://developers.google.com/workspace/drive/api/guides/api-specific-auth)

**Notion.** Use a distributable OAuth integration, registered HTTPS callback, SQL and a backend secret store. Each user authorizes their own workspace and shares their chosen destination. Encrypt provider refresh credentials at rest. Keep the provider secret off phones. Pin a supported API version and validate destination schema. [Notion OAuth](https://developers.notion.com/guides/authorization/overview)

| Exchange | Required behavior |
|---|---|
| Start | Phone generates a one-time verifier and sends a challenge. Backend returns short-lived attempt, state and authorization URL. |
| Consent/return | Open external authorization user agent. Validate callback state and expiry, exchange code on backend, return a one-time completion reference via verified HTTPS App Link. Redeem only with the original verifier. No tokens in URLs. |
| Persist | Issue a scoped, revocable installation session. Protect with Android Keystore-backed encryption. Check ownership on each request, isolate providers/workspaces/installs and serialize refresh rotation. |
| Destination | Select or create Saved Finds under an authorized parent. Validate and remember the data-source/property IDs. A new phone can rediscover or reselect the same destination. Never link identities solely by email or workspace name. |
| Switch/disconnect | Invalidate local session and cached secrets; stop old jobs. Jobs remain bound to their original accounts. Allow separate explicit provider revocation where supported. |

Verify the Notion external authorization flow on the actual phone. With other browsers disabled, a controlled setup can authorize Notion before disabling them. Reauthorization may need the same setup. If unsupported, keep Notion disconnected, retain captured links locally and leave offline apps usable. Keep passwords out of embedded pages. [Native-app OAuth](https://www.rfc-editor.org/rfc/rfc8252)

## 8. Capture, background jobs and data contracts

Inspect the long-pressed element and show the actual link/media target. Resolve relative targets against the approved page. Label any fallback to the current page. Offer Save link to Notion, Save media to Drive, Download to phone and Copy link where applicable. For local assets only allow files from the active project. Save to phone through MediaStore or the document picker. Protected streams, blob URLs, login-only media without an authorized download and blocked platforms have no generic download path.

| Record | Key data |
|---|---|
| Project | Stable ID, title, unique origin, active version, entry path and icon. |
| Budget | Unique policy key/day, charged time, reservation/session, boot/time anchor and policy version. |
| Connection | Provider, stable identity, installation grant, label, destination, status. Secrets stored separately. |
| Capture | UUID, canonical link or staged file, type, title, original account/destination, time, state, remote result, cancellation and retry. |
| Backend | One-time expiring attempts, encrypted grants, hashed sessions and receipts unique per connection/capture UUID. |
| Policy | Version, routes, allowed work/resource destinations, approved boards, reset zone and allowance. |

Write UUID and selected destination to Room before queuing. Acquire one lease transactionally and enqueue unique work per UUID. Remove known tracking parameters while retaining meaningful query parameters. For media, stream to bounded private staging, validate MIME and space, clean up after success/cancel. Never send browser cookies or authorization headers to arbitrary redirect hosts.

Use WorkManager for short retryable actions. For eligible long interactive transfers use Android 14+ user-initiated data transfer jobs started by the user action. Use the supported foreground transfer path on older versions, with notifications and cancellation. Drive uploads are resumable; protect the session URL and reserve file IDs where supported for reconciliation. Notion stores the UUID in each row and an operation receipt on the backend. After an ambiguous result query by UUID, then surface Check save if still uncertain. Never create a blind duplicate. Respect provider retry delays. [Android transfers](https://developer.android.com/develop/background-work/background-tasks/uidt) · [Drive uploads](https://developers.google.com/workspace/drive/api/guides/manage-uploads)

**Queue states.** Queued → Running → Saved. Transient failures get bounded backoff. Expired grants require sign-in. Absent files/unsupported types fail with a reason. Ambiguous saves need reconciliation. Cancellation stops the local job; if already committed remotely, show the link and leave deletion to a separate explicit action. Link saves and file transfers are independent.

**Notion schema.** Title (title), URL (url), Saved at (date), Capture ID (rich text), optional Drive file (url). Keep property and data-source IDs. Resolve renames by ID. For deletion or type changes, pause and ask for a destination. Associate Drive files only by explicit choice, preserving private sharing by default.

**Backend endpoints.** POST /notion/start, GET /notion/callback, POST /sessions/complete, GET /destinations, PUT /destination, POST /captures, GET /captures/{id}, DELETE /session and GET /time. Keep /time uncached. Enforce per-session resource ownership, body limits, rate limits, redacted logs and secret rotation. Backend handles metadata. Media goes from phone to the selected Drive account.

## 9. Security and enforcement scope

| Deployment | Expected result | Remaining limitation |
|---|---|---|
| Personal APK | Restricts browsing and timers inside Jarvis. Disable alternate browsers/social apps where possible and review Open supported links settings. | A device owner can change defaults, reinstall, clear data or use another app's browser. |
| Managed Android device | Trusted administrator uses Android Enterprise device-owner controls and approved-app list to restrict installation and access to alternative browsers/settings. | May require fresh-device enrollment. Retained apps can contain browser surfaces. Validate on a spare device and preserve emergency calling/recovery. |

Discuss managed enrollment and any reset separately. Build agents must not reset, enroll or lock a personal phone. Test on disposable emulators/spare devices. [Android managed devices](https://developer.android.com/work/dpc/dedicated-devices/cookbook)

Minimize app permissions. Use INTERNET and only necessary role, shortcut, transfer and notification APIs. Avoid broad storage, accessibility, device-admin and package-enumeration permissions in ordinary mode. Exclude tokens, OAuth attempts, staging and timer records from backups. Enforce TLS, redact secrets and URL queries from logs, and leave analytics off by default. Maintain GeckoView dependency patches and require a supported Android System WebView. Signing identifies an APK's publisher. Imported JavaScript remains untrusted.

## 10. Implementation sequence for GPT 6.2 Sol

Keep a working APK after each milestone. Record emulator/device, OS, engine version, test results and blockers.

| Step | Build | Exit condition |
|---|---|---|
| 0. Capability spike | Disposable project. Browser role, Gecko filter readiness, local isolation, real Pinterest board, Google consent and Notion external OAuth on target configuration. | Record observed results. Keep unsupported routes closed and continue independent milestones. |
| 1. Shell/blocking | Home, incoming links, native block screen, policy, filtering and restoration. | Incoming links, address entry and redirects agree. Approved fixture loads and blocked fixture receives zero requests. |
| 2. Local projects | Import, stage/update, remove, isolated data and shortcuts. | Real ZIP works from shortcut in airplane mode; failed update preserves it. |
| 3. Pinterest | Approved board and pins, reservations, countdown and expiry. | Foreground, midnight, crash and restart tests pass. Unapproved content never flashes. |
| 4. Google/capture | Account chooser, folder, long press, queue, resume and downloads. | Interrupt large upload, verify final bytes, then switch accounts without misdelivery. |
| 5. Notion | Backend, OAuth, schema, saves and reconciliation. | Two unrelated users save to their own workspaces. New phone reconnects. Revoke/reconnect and resume a pending save once. |
| 6. Release | Signing, migration, dependency audit, target device and distribution review. | Signed APK, checksum, build instructions, test evidence, limitations and setup guide. |
| 7. Optional strict deployment | Separately design managed-device provisioning. | Verify actual retained apps and entry routes on a spare device. Get owner approval before enrolling a personal phone. |

## 11. Release acceptance tests

| ID | Action | Expected evidence |
|---|---|---|
| B1 | Open YouTube watch, Shorts, embed and share URLs and each named social domain by intent, link, shortcut and history. | Native denial before content. No denied origin requests in controlled logs. |
| B2 | Test an approved fixture with redirects, frames, windows, scripts, WebSockets, POST and cached content referencing a blocked origin. | No blocked content. Unready/restarted filter cannot open an unrestricted session. |
| B3 | Send unknown neutral and adult-category fixtures and a lookalike of an allowlisted hostname. | Default deny before network contact. |
| L1 | Import and use a ZIP, write data, update, reboot and open the same shortcut offline. | Code updates, app data persists and another project cannot read it. |
| L2 | Test excessive sizes, invalid archives, duplicate/escaped paths and outbound network from a project. | Reject invalid input, deny request, preserve prior project and protect other files. |
| P1 | Use eight minutes, leave, use seven more, then reopen from a link and icon. | Expiry closes content, every entry locks, background time is uncharged. |
| P2 | Force-stop during reservation, rotate, restart, change device timezone or reboot offline. | No extra allowance. One confirmed new day grants one budget. |
| P3 | Open feed, search, unapproved board/pin and approved pin. Change fixture markup. | Only supported work content appears. Unknown markup fails closed. |
| C1 | Connect Drive only, Notion only, both or neither. Repeat on new phone with different accounts. | Integrations are independent and original cloud content stays with its account. |
| C2 | Queue offline, revoke, retry, switch account, cancel and simulate lost save response. | Correct status and account; recoverable work retained; no silent rerouting or blind duplicates. |
| S1 | Inspect release/logs, reject invalid OAuth state, replay completion and access another test account's capture. | Secrets absent from APK/logs. Invalid, replayed and cross-account requests rejected. |
| D1 | Test default apps, alternatives, verified links and WhatsApp on actual phone. | Document which routes reach Jarvis and which require device controls. |

Run JVM policy/import/timer tests, Android instrumentation for intents/lifecycle/isolation/shortcuts, backend OAuth ownership/rotation/receipt tests, lint, assembleDebug and signed-release smoke tests. Verify release-signing account flows. Use controlled HTTPS fixtures and test provider accounts.

## 12. Setup and handoff

- Inputs when implementing: phone and Android version, approved work domains, a real Pinterest work board, reset timezone if different, Google Cloud and Notion integration ownership, callback domain and hosting. Check in examples only and use fixture accounts before production credentials are available.
- Distribute a private signed test APK first. Back up signing keys offline. Keep package and signing identity stable. Before Play distribution review imported JavaScript policy, privacy, target SDK, signing fingerprints and developer verification. [Play policy](https://support.google.com/googleplay/android-developer/answer/13323374) · [Developer verification](https://developer.android.com/developer-verification)
- Verify offline launch without backend, Drive direct-to-account upload, Notion backend dependency and trusted-time behavior during outages. Provide specific recovery actions. Record backend cost and update owner.

### Prompt to start the implementation agent

> Read this plan end to end. Implement milestone 0 first. Target Android phones only. Record tested versions, capability results and exact failure conditions. Build milestones in order and keep a working APK and test report at each step. Use the release acceptance table as the contract. Fail closed when a site or provider fails. Keep accounts user-authorized. Keep YouTube blocked and defer LLM filtering. Do not use real credentials for fixtures, claim system-wide lockdown from an ordinary APK, or enroll/reset a personal phone during development.
